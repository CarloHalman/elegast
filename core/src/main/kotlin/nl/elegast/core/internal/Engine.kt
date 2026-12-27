package nl.elegast.core.internal

import android.content.Context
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
import nl.elegast.core.Tag
import nl.elegast.core.TagClipResult
import nl.elegast.core.TagResult
import nl.elegast.core.TagSaveFailure

/** The tag of every log line of the core. Log lines carry errors only, never note text. */
internal const val LOG_TAG = "Elegast"

/**
 * The front of the core: it wires the parts together and hands each call to the part that owns it.
 * Lock order: the recording lock in [Recorder], the queue lock in [QueueRunner], then the model lock in the
 * [SpeechEngine]. Never wait for one while holding one later in that order.
 */
internal class Engine private constructor(private val context: Context) : Elegast {
    // A failure in background work, such as a full storage, is logged and never stops the app: the app must still open
    // to record, export or delete notes. The queue tries again later.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e(LOG_TAG, "Background work failed", e) })
    private val db = Room.databaseBuilder(context, ElegastDb::class.java, "elegast.db")
        // A damaged file is moved aside, never deleted: the default of Android would take all text, tags and edits with it.
        .openHelperFactory(SetAsideOpenHelperFactory)
        .addCallback(ElegastDb.WriteSettings)
        .build()
    private val dao = db.notes()
    private val tagDao = db.tags()
    private val tagService = TagService(RoomTagStore(db))
    private val store = SettingsStore(context.getSharedPreferences("voice_notes", Context.MODE_PRIVATE))
    // When the active model is not on the phone, a model that is takes over after its download and when a note waits.
    private val models = ModelManager(context, scope, store.value.activeModelId, onActivated = store::setActiveModel)
    private val speech: SpeechEngine = SherpaEngine(context, models, createSpeechProbe(context), language = { store.value.speechLanguage })
    private val shareExporter = ShareExporter(context)
    private val pipeline = NotePipeline(dao, File(context.filesDir, "recordings").also { it.mkdirs() }, context.cacheDir, SystemAudioCodec)
    private val tagStep = TagStep(scope, tagService::tagNote, store = File(context.filesDir, "tag-save-failures"), noteExists = { dao.getNote(it) != null })
    // The model stays loaded while a stopped preview reads its last words; once it is done and no recording is starting,
    // it is let go like after a queue run.
    private val live: LiveTranscript = LiveTranscript(
        scope, { newSpeechCutter(context) }, ::readLive, ::readLiveTail, liveWords = { store.value.liveWords },
        onIdle = { if (recorder.state.value == RecordingState.Idle) queue.releaseWhenIdle() },
    )
    private val recordLock = RecordLock()
    private val speakerModels = SpeakerModels(File(context.noBackupFilesDir, "speaker-models"), scope)
    private val queue: QueueRunner = QueueRunner(
        context, recordLock, scope, pipeline, speech, store, live, speakerModels, SherpaDiarizer(speakerModels),
        pickModel = { models.activatePresent() }, tagPrompt = { tagStep.prompt.value }, afterNotesDeleted = ::afterDelete,
    )
    private val recorder: Recorder = Recorder(context, recordLock, scope, pipeline, speech, live, tagStep, queue)

    /** For the bench build, which measures the reading on the phone. */
    internal val benchSpeech: SpeechEngine get() = speech
    internal val benchNotes: NoteDao get() = dao
    internal val benchModels: ModelManager get() = models

    override val tagPrompt: StateFlow<String?> = tagStep.prompt
    override val liveTranscript: StateFlow<String> = live.text
    override val liveTentative: StateFlow<String> = live.tentative
    override val inputLevel: StateFlow<Float> = recorder.level
    override val recordingState: StateFlow<RecordingState> = recorder.state
    override val modelState: StateFlow<ModelState> = models.state
    override val settings: StateFlow<Settings> = store.state
    override val modelList: StateFlow<List<ModelInfo>> = combine(models.states, store.state) { states, settings -> modelInfos(states, settings.activeModelId) }
        .stateIn(scope, SharingStarted.Eagerly, modelInfos(models.states.value, store.value.activeModelId))

    override val speakerModelState: StateFlow<ModelState> = speakerModels.state
    override val tagSaveFailure: StateFlow<TagSaveFailure?> = tagStep.failure
    override val tagSaveFailures: StateFlow<List<TagSaveFailure>> = tagStep.failures

    val hostStatus: Flow<HostStatus> = combine(recorder.state, dao.observeQueueSize(), models.state, queue.paused, speakerModels.state, ::HostStatus)

    init {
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

    override fun stop(withTagStep: Boolean) = recorder.stop(withTagStep)

    /** Called by the service once it is in the foreground. */
    fun beginRecording() = recorder.begin()

    /** Called by the service when Android refuses it the microphone: the recording cannot start. */
    fun cancelStart() = recorder.cancelStart()

    /** Called by the service when Android ends or refuses the time for background work. A download resumes from its part file next time. */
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
        val notes = dao.observeNotes(SimpleSQLiteQuery(built.sql, built.args.toTypedArray()))
        return combine(notes, tagDao.observeNoteLabels()) { list, labels ->
            val byNote = labels.byNote()
            list.map { it.toSummary(byNote[it.id]) }
        }.flowOn(Dispatchers.Default)
    }

    override fun note(id: String): Flow<Note?> =
        combine(dao.observeNote(id), dao.observeSegments(id), tagDao.observeNoteLabels(), dao.observeParts(id)) { note, segments, labels, parts ->
            note?.toNote(segments, labels.filter { it.noteId == id }.byNote()[id], parts)
        }.flowOn(Dispatchers.Default)

    override fun latestNotes(alsoId: String?): Flow<List<NoteSummary>> {
        val built = SearchQuery.latest(alsoId)
        val notes = dao.observeNotes(SimpleSQLiteQuery(built.sql, built.args.toTypedArray()))
        return combine(notes, tagDao.observeNoteLabels()) { list, labels ->
            val byNote = labels.byNote()
            list.map { it.toSummary(byNote[it.id]) }
        }.flowOn(Dispatchers.Default)
    }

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
        // The tags that failed to save for a deleted note can never be saved: the typed words go with the note.
        tagStep.forgetDeleted(ids)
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
        val labels = withContext(Dispatchers.IO) { tagDao.allNoteLabels() }.byNote()
        val exportAudio = pipeline.startExportAudio()
        try {
            val items = entities.map { entity ->
                val audio = if (options.audio) exportAudio.withParts(entity) else emptyList()
                ExportItem(entity.toNote(dao.getSegments(entity.id), labels[entity.id]), audio.firstOrNull(), audio.drop(1))
            }
            return shareExporter.export(items, options).let { it.copy(errors = it.errors + exportAudio.problems.map { p -> p.text }, problems = it.problems + exportAudio.problems) }
        } finally {
            // The export file is written by now, and holds its own copy of the WAVs.
            exportAudio.close()
        }
    }

    // Tags

    override fun tags(): Flow<List<Tag>> =
        combine(tagDao.observeTags(), tagDao.observeAliases(), tagDao.observeCounts(), Tags::listing).flowOn(Dispatchers.Default)

    override fun finishTagging(noteId: String, typed: String, pickedTagIds: List<String>) {
        tagStep.finish(noteId, typed, pickedTagIds)
    }

    override fun dismissTagPrompt(noteId: String) = tagStep.close(noteId)

    override fun retryTagSave() {
        tagStep.retry()
    }

    override fun dismissTagSaveFailure() = tagStep.dismissFailure()

    override fun dismissTagSaveFailure(noteId: String) = tagStep.dismissFailure(noteId)

    override fun startTagClip(): StartResult = recorder.startTagClip()

    override suspend fun finishTagClip(): TagClipResult = recorder.finishTagClip()

    override fun cancelTagClip() = recorder.cancelTagClip()

    override suspend fun createTag(label: String): TagResult = tagService.add(label)

    override suspend fun renameTag(id: String, label: String): TagResult = tagService.rename(id, label)

    override suspend fun setTagAbout(id: String, about: String): TagResult = tagService.setAbout(id, about)

    override suspend fun addTagAlias(id: String, alias: String): TagResult = tagService.addAlias(id, alias)

    override suspend fun removeTagAlias(id: String, alias: String): TagResult = tagService.removeAlias(id, alias)

    override suspend fun deleteTag(id: String): TagResult = tagService.delete(id)

    // Recording more into a note

    override fun startAppend(noteId: String): StartResult = recorder.start(NoteMode.QUICK, appendTo = noteId)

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
        pipeline.notesOverLimits(maxBytes?.coerceAtLeast(0), maxAgeMonths?.coerceAtLeast(1), setOfNotNull(tagStep.prompt.value)).size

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
