package nl.elegast.core.internal

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.elegast.core.Elegast
import nl.elegast.core.ExportOptions
import nl.elegast.core.ExportSelection
import nl.elegast.core.LiveText
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.core.Note
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteSummary
import nl.elegast.core.RecordingState
import nl.elegast.core.Settings
import nl.elegast.core.ShareExport
import nl.elegast.core.ShareProblem
import nl.elegast.core.StartResult

/** The tag of every log line of the core. Log lines carry errors only, never note text. */
internal const val LOG_TAG = "Elegast"

private const val DB_NAME = "elegast.db"

/**
 * The front of the core: it wires the parts together and hands each call to the part that owns it.
 * Lock order: the queue lock in [QueueRunner], the recording lock in [Recorder], then the model lock in the
 * [SpeechEngine]. Never wait for one while holding one later in that order.
 */
internal class Engine private constructor(private val context: Context) : Elegast {
    // A failure in background work, such as a full storage, is logged and never stops the app: the app must still open
    // to record, export or delete notes. The queue tries again later.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e(LOG_TAG, "Background work failed", e) })
    private val db = Room.databaseBuilder(context, ElegastDb::class.java, DB_NAME)
        // A damaged file is moved aside, never deleted: the default of Android would take all text and edits with it.
        .openHelperFactory(SetAsideOpenHelperFactory)
        .addCallback(ElegastDb.WriteSettings)
        .build()
    private val dao = db.notes()
    private val store = SettingsStore(context.getSharedPreferences("voice_notes", Context.MODE_PRIVATE))
    // When the active model is not on the phone, a model that is takes over after its download and when a note waits.
    private val models = ModelManager(context, scope, store.value.activeModelId, onActivated = store::setActiveModel)
    private val speech: SpeechEngine = SherpaEngine(context, models, createSpeechProbe(context), language = { store.value.speechLanguage })
    private val shareExporter = ShareExporter(context)
    private val pipeline = NotePipeline(
        dao, File(context.filesDir, "recordings").also { it.mkdirs() }, context.cacheDir, SystemAudioCodec,
        database = context.getDatabasePath(DB_NAME),
    )
    // The model stays loaded while a stopped preview reads its last words; once it is done and no recording is starting,
    // it is let go like after a queue run.
    private val live: LiveTranscript = LiveTranscript(
        scope, { newSpeechCutter(context) }, ::readLive, ::readLiveTail, liveWords = { store.value.liveWords },
        onIdle = { if (recorder.state.value == RecordingState.Idle) queue.releaseWhenIdle() },
    )
    private val recordLock = RecordLock()
    private val speakerModels = SpeakerModels(File(context.noBackupFilesDir, "speaker-models"), scope)
    private val queue: QueueRunner = QueueRunner(
        { RecordingService.ensureRunning(context) }, recordLock, scope, pipeline, speech, store, live, speakerModels, SherpaDiarizer(speakerModels),
        pickModel = { models.activatePresent() }, afterNotesDeleted = ::afterDelete,
    )
    private val recorder: Recorder = Recorder(context, recordLock, scope, pipeline, speech, live, queue)

    /** For the bench build, which measures the reading on the phone. */
    internal val benchSpeech: SpeechEngine get() = speech
    internal val benchNotes: NoteDao get() = dao
    internal val benchModels: ModelManager get() = models

    override val liveTranscript: StateFlow<String> = live.text
    override val liveTentative: StateFlow<String> = live.tentative
    override val liveText: StateFlow<LiveText> = live.lines
    override val inputLevel: StateFlow<Float> = recorder.level
    override val recordingState: StateFlow<RecordingState> = recorder.state
    override val modelState: StateFlow<ModelState> = models.state
    override val settings: StateFlow<Settings> = store.state
    override val modelList: StateFlow<List<ModelInfo>> = combine(models.states, store.state) { states, settings -> modelInfos(states, settings.activeModelId) }
        .stateIn(scope, SharingStarted.Eagerly, modelInfos(models.states.value, store.value.activeModelId))

    override val speakerModelState: StateFlow<ModelState> = speakerModels.state

    val hostStatus: Flow<HostStatus> = combine(recorder.state, dao.observeQueueSize(), models.state, queue.paused, speakerModels.state, ::HostStatus)

    init {
        (context as Application).registerActivityLifecycleCallbacks(ScreenCallbacks(onVisible = queue::goOnIfPaused))
        // The first queue run, which also brings back what a stopped process left, waits until the main thread has nothing
        // to do, so it does not compete with the first frame of the app. It still runs at every start.
        whenMainIdle {
            queue.kick()
            scope.launch {
                models.state.collect { state ->
                    if (state is ModelState.Ready) queue.kick() else speech.release()
                }
            }
            // A meeting waits while the speaker models download, and is read once they are there or the download failed.
            scope.launch {
                speakerModels.state.collect { state -> if (state is ModelState.Ready || state is ModelState.Failed) queue.kick() }
            }
        }
    }

    /** Runs [block] on the main thread once its queue is empty. The post wakes a main thread that already waits. */
    private fun whenMainIdle(block: () -> Unit) {
        Handler(Looper.getMainLooper()).post {
            Looper.myQueue().addIdleHandler {
                block()
                false
            }
        }
    }

    /** Reads a piece of the live transcript with the one loaded model, or gives null while no model is ready. */
    private suspend fun readLive(piece: Speech): List<Word>? {
        if (!speech.ready()) return null
        return speech.transcribe(piece).words
    }

    /** Re-reads the tail of the piece being spoken. It is timed apart in the bench build. */
    private suspend fun readLiveTail(piece: Speech): List<Word>? {
        if (!speech.ready()) return null
        return speech.transcribeLive(piece).words
    }

    // Recording

    override fun start(mode: NoteMode): StartResult =
        recorder.start(mode).also { if (it == StartResult.STARTED && mode == NoteMode.MEETING) downloadSpeakerModels() }

    override fun stop() = recorder.stop()

    /** Called by the service once it is in the foreground. */
    fun beginRecording() = recorder.begin()

    /** Called by the service when Android refuses it the microphone: the recording cannot start. */
    fun cancelStart() = recorder.cancelStart()

    /**
     * Called by the service when Android ends or refuses the time for background work. The queue goes on once a screen
     * of the app becomes visible. A download stays cancelled and resumes from its part file next time.
     */
    fun pauseBackgroundWork() {
        queue.pause()
        if (models.state.value.isBusy) models.cancel()
    }

    // Queue and audio retention

    override fun retry(id: String) = queue.retry(id)

    override fun keptAudioBytes(): Flow<Long> = dao.observeAudioPaths().map(Retention::totalBytes).flowOn(Dispatchers.IO)

    // Reading

    override fun notes(query: String, filter: NoteFilter): Flow<List<NoteSummary>> {
        val built = SearchQuery.notes(query, filter)
        return summaries(dao.observeNotes(SimpleSQLiteQuery(built.sql, built.args.toTypedArray())))
    }

    override fun note(id: String): Flow<Note?> =
        combine(dao.observeNote(id), dao.observeSegments(id), dao.observeParts(id)) { note, segments, parts ->
            note?.toNote(segments, parts)
        }.flowOn(Dispatchers.Default)

    override fun latestNotes(alsoId: String?): Flow<List<NoteSummary>> {
        val built = SearchQuery.latest(alsoId)
        return summaries(dao.observeNotes(SimpleSQLiteQuery(built.sql, built.args.toTypedArray())))
    }

    /** The summaries of [notes], each with the length of its added recordings in its total. */
    private fun summaries(notes: Flow<List<NoteEntity>>): Flow<List<NoteSummary>> =
        combine(notes, dao.observePartsLengths()) { list, parts ->
            val partsMs = parts.associate { it.noteId to it.durationMs }
            list.map { it.toSummary(partsMs[it.id] ?: 0) }
        }.flowOn(Dispatchers.Default)

    /** Runs in the engine scope, so a screen that goes away does not cancel the save halfway. */
    override suspend fun editText(noteId: String, paragraphs: Map<Int, String>): Boolean =
        scope.async { pipeline.editText(noteId, paragraphs) }.await()

    override fun languages(): Flow<List<String>> = dao.observeLanguages()

    /**
     * Holds the recording lock, so the restart recovery never sees a deleted row whose files are still there, and the
     * note being recorded is known and left out.
     */
    override fun delete(ids: List<String>) {
        scope.launch {
            recordLock.holding { activeId -> pipeline.delete(ids, activeId) }
            afterDelete(ids)
            // The space freed may let a queue that stopped on a full storage go on.
            queue.kick()
        }
    }

    /** What follows every delete of notes, by hand or by the note limits. */
    private suspend fun afterDelete(ids: List<String>) {
        // Only tidies the search index: the notes are already gone when it fails.
        withContext(Dispatchers.IO) {
            try {
                db.optimizeSearch()
            } catch (e: Exception) {
                Log.d(LOG_TAG, "The notes are gone already; a failed optimize only leaves the index a little larger.", e)
            }
        }
    }

    override suspend fun export(selection: ExportSelection, options: ExportOptions): ShareExport = try {
        exportNotes(selection, options)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A failure before the file is written, such as a failing query, is an answer for the screen, never an uncaught error.
        Log.w(LOG_TAG, "The export could not start", e)
        ShareExport(null, "text/markdown", "", listOf(Failures.rawOf(e)), listOf(ShareProblem(Failures.reasonOf(e), 0, Failures.rawOf(e))))
    }

    private suspend fun exportNotes(selection: ExportSelection, options: ExportOptions): ShareExport {
        val entities = when (selection) {
            ExportSelection.Everything -> dao.getMainNotes()
            is ExportSelection.Notes -> dao.getNotes(selection.ids)
            is ExportSelection.Matching -> {
                val built = SearchQuery.notes(selection.query, selection.filter)
                dao.observeNotes(SimpleSQLiteQuery(built.sql, built.args.toTypedArray())).first()
            }
        }
        val exportAudio = pipeline.startExportAudio()
        try {
            val items = entities.map { entity ->
                val audio = if (options.audio) exportAudio.withParts(entity) else emptyList()
                ExportItem(entity.toNote(dao.getSegments(entity.id)), audio.firstOrNull(), audio.drop(1))
            }
            return shareExporter.export(items, options).let { it.copy(errors = it.errors + exportAudio.problems.map { p -> p.text }, problems = it.problems + exportAudio.problems) }
        } finally {
            // The export file is written by now, and holds its own copy of the WAVs.
            exportAudio.close()
        }
    }

    // Recording more into a note

    override fun startAppend(noteId: String): StartResult = recorder.start(NoteMode.NOTE, appendTo = noteId)

    // Model and settings

    override fun setModelUrl(url: String): Boolean = store.setModelUrl(url)

    override fun downloadModel(id: String) {
        val spec = ModelRegistry.find(id) ?: return
        queue.resume()
        // The address typed for the active model replaces its own, as before.
        models.download(if (id == models.activeId) store.value.modelUrl else spec.url, id)
        RecordingService.ensureRunning(context)
    }

    override fun importModel(id: String, archiveUri: String) {
        if (ModelRegistry.find(id) == null) return
        queue.resume()
        models.import(archiveUri, id)
        RecordingService.ensureRunning(context)
    }

    override fun cancelModelDownload(id: String) = models.cancel(id)

    override fun deleteModel(id: String) {
        if (ModelRegistry.find(id) == null) return
        // A model that is not loaded can go without letting go of the loaded one.
        models.delete(id) { deleteFiles -> if (id == models.activeId) speech.release(deleteFiles) else deleteFiles() }
    }

    override fun setActiveModel(id: String) {
        if (ModelRegistry.find(id) == null || id == models.activeId) return
        store.setActiveModel(id)
        models.activate(id)
        // The next piece of speech loads the new model. The old one is let go now, so its memory is free.
        scope.launch { speech.release() }
    }

    override fun setAudioLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        store.setAudioLimits(maxBytes, maxAgeMonths)
        scope.launch { queue.cleanup() }
    }

    // Note limits

    override fun setNoteLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        store.setNoteLimits(maxBytes, maxAgeMonths)
        scope.launch { queue.cleanup() }
    }

    override fun noteBytes(): Flow<Long> = dao.observeStoredNotes().map { notes -> notes.sumOf(NoteSize::of) }.flowOn(Dispatchers.Default)

    override suspend fun notesOverLimits(maxBytes: Long?, maxAgeMonths: Int?): Int =
        pipeline.notesOverLimits(maxBytes?.coerceAtLeast(0), maxAgeMonths?.coerceAtLeast(1)).size

    override fun setLiveWords(on: Boolean) = store.setLiveWords(on)

    override fun setSpeechLanguage(code: String?) = store.setSpeechLanguage(code)

    // Meeting mode

    override fun downloadSpeakerModels() {
        if (speakerModels.state.value is ModelState.Ready) return
        queue.resume()
        speakerModels.download()
        RecordingService.ensureRunning(context)
    }

    override fun cancelSpeakerModelDownload() = speakerModels.cancel()

    override fun setKeepNoAudio(keepNoAudio: Boolean) {
        store.setKeepNoAudio(keepNoAudio)
        scope.launch { queue.cleanup() }
    }

    private fun modelInfos(states: Map<String, ModelState>, activeId: String): List<ModelInfo> = ModelRegistry.all.map {
        ModelInfo(it.id, it.displayName, it.languages, it.archiveBytes, states[it.id] ?: ModelState.Missing, it.id == activeId, it.description, it.url, it.engine.takesLanguage)
    }

    companion object {
        @Volatile
        private var instance: Engine? = null

        fun get(context: Context): Engine = instance ?: synchronized(this) { instance ?: Engine(context).also { instance = it } }
    }
}

/** Calls [onVisible] each time a screen of the app becomes visible. */
private class ScreenCallbacks(private val onVisible: () -> Unit) : Application.ActivityLifecycleCallbacks {
    override fun onActivityStarted(activity: Activity) = onVisible()

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}
