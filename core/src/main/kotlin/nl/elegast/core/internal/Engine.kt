package nl.elegast.core.internal

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import java.io.File
import java.util.UUID
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.elegast.core.ExportResult
import nl.elegast.core.ModelState
import nl.elegast.core.Note
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.RecordingState
import nl.elegast.core.Segment
import nl.elegast.core.Settings
import nl.elegast.core.ShareExport
import nl.elegast.core.StartResult
import nl.elegast.core.Tag
import nl.elegast.core.TagClipResult
import nl.elegast.core.TagResult
import nl.elegast.core.Elegast

/**
 * What the foreground service shows: it keeps running while any of this is going on. Queued notes count only while a
 * model is there or on its way: without one they wait in the database, and a service kept for them would run for days
 * until the system stops it, which can also block the next recording from starting.
 */
internal data class HostStatus(
    val recording: RecordingState,
    val queued: Int,
    val model: ModelState,
    /** Android ended the time for background work: queued notes and the model wait, a recording still runs. */
    val paused: Boolean = false,
) {
    private val modelBusy get() = model is ModelState.Downloading || model is ModelState.Unpacking

    val busy: Boolean
        get() = recording != RecordingState.Idle || (!paused && (modelBusy || (queued > 0 && model is ModelState.Ready)))

    /** A recording holds the microphone type whatever else runs: without it the microphone records silence once the screen is off. */
    val foregroundType: Int
        get() = if (recording != RecordingState.Idle) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
}

internal class Engine private constructor(private val context: Context) : Elegast {
    // A failure in background work, such as a full storage, is logged and never stops the app: the app must still open
    // to record, export or delete notes. The queue tries again later.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e(TAG, "Background work failed", e) })
    private val db = Room.databaseBuilder(context, ElegastDb::class.java, "elegast.db").addCallback(ElegastDb.SecureDelete).build()
    private val dao = db.notes()
    private val tagDao = db.tags()
    private val tagService = TagService(RoomTagStore(db))
    private val prefs = context.getSharedPreferences("voice_notes", Context.MODE_PRIVATE)
    private val models = ModelManager(context, scope)
    private val exporter = SafExporter(context)
    private val shareExporter = ShareExporter(context)
    private val recordingsDir = File(context.filesDir, "recordings").also { it.mkdirs() }
    private val pipeline = NotePipeline(dao, recordingsDir, context.cacheDir, SystemAudioCodec)
    // Lock order: recordLock, queueLock, recognizerLock. Never wait for one while holding one later in that order.
    private val queueLock = Mutex()
    private val recordLock = Mutex()

    /** Guards the one loaded model. Held for one piece of speech at a time, so nothing waits for a whole note. */
    private val recognizerLock = Mutex()
    private val retentionLock = Mutex()
    private val clipFile = File(context.cacheDir, "tag-clip.pcm")
    private var clipRecorder: PcmRecorder? = null
    private var transcriber: Transcriber? = null
    private var recorder: PcmRecorder? = null
    private var recordingNoteId: String? = null

    /** True once the notes an earlier process left behind are put back in order. Changed with the queue lock held. */
    @Volatile
    private var recovered = false

    @Volatile
    private var stopRequested = false

    @Volatile
    private var tagAfterStop = false

    private val tagStep = TagStep(scope, tagService::tagNote)
    override val tagPrompt: StateFlow<String?> = tagStep.prompt

    private val live = LiveTranscript(scope, { SileroCutter(context) }, ::readLive)
    override val liveTranscript: StateFlow<String> = live.text

    private val mutableLevel = MutableStateFlow(0f)
    override val inputLevel: StateFlow<Float> = mutableLevel

    private val mutableRecording = MutableStateFlow<RecordingState>(RecordingState.Idle)
    override val recordingState: StateFlow<RecordingState> = mutableRecording
    override val modelState: StateFlow<ModelState> = models.state

    private val mutableSettings = MutableStateFlow(
        Settings(
            modelUrl = prefs.getString(KEY_MODEL_URL, null) ?: Elegast.DEFAULT_MODEL_URL,
            exportFolderUri = prefs.getString(KEY_EXPORT_FOLDER, null),
            maxAudioBytes = if (prefs.contains(KEY_MAX_BYTES)) prefs.getLong(KEY_MAX_BYTES, -1).takeIf { it >= 0 } else Elegast.DEFAULT_MAX_AUDIO_BYTES,
            maxAudioAgeMonths = if (prefs.contains(KEY_MAX_MONTHS)) prefs.getInt(KEY_MAX_MONTHS, -1).takeIf { it >= 0 } else Elegast.DEFAULT_MAX_AUDIO_AGE_MONTHS,
            keepNoAudio = prefs.getBoolean(KEY_KEEP_NO_AUDIO, false),
        ),
    )
    override val settings: StateFlow<Settings> = mutableSettings

    /**
     * True once Android ended the time for background work (the data sync limit of Android 15). The note being read goes
     * back to the queue and the queue waits until the user starts something: a recording, a retry or a model download.
     */
    private val paused = MutableStateFlow(false)

    val hostStatus: Flow<HostStatus> = combine(mutableRecording, dao.observeQueueSize(), models.state, paused, ::HostStatus)

    init {
        // A voice clip an earlier process left behind holds speech.
        clipFile.delete()
        AudioCleanupWorker.schedule(context)
        kickQueue()
        scope.launch {
            models.state.collect { state ->
                if (state is ModelState.Ready) kickQueue() else releaseTranscriber()
            }
        }
    }

    // Recording

    override fun startQuickNote(): StartResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return StartResult.NEEDS_MICROPHONE_PERMISSION
        }
        // Below this the recording, its kept audio and the database writes may not fit.
        if (context.filesDir.usableSpace < MIN_FREE_BYTES) return StartResult.STORAGE_FULL
        val clip = synchronized(this) {
            if (mutableRecording.value != RecordingState.Idle) return StartResult.ALREADY_RECORDING
            mutableRecording.value = RecordingState.Starting
            paused.value = false
            tagStep.close()
            stopRequested = false
            tagAfterStop = false
            clipRecorder.also { clipRecorder = null }
        }
        // A tag voice clip lets go of the microphone before the recording takes it.
        clip?.let {
            it.stop()
            clipFile.delete()
        }
        return try {
            ContextCompat.startForegroundService(context, RecordingService.recordIntent(context))
            StartResult.STARTED
        } catch (e: Exception) {
            mutableRecording.value = RecordingState.Idle
            StartResult.NOT_ALLOWED
        }
    }

    /** Called by the service when Android refuses it the microphone: the recording cannot start. */
    fun cancelStart() = synchronized(this) {
        if (mutableRecording.value == RecordingState.Starting) mutableRecording.value = RecordingState.Idle
    }

    /** Called by the service when Android ends or refuses the time for background work. A download resumes from its part file next time. */
    fun pauseBackgroundWork() {
        paused.value = true
        if (models.state.value.let { it is ModelState.Downloading || it is ModelState.Unpacking }) models.cancel()
    }

    /**
     * Called by the service once it is in the foreground. When the microphone or the storage fails during the recording,
     * the recording stops by itself, so what was recorded is saved and the screen no longer says it is recording.
     */
    fun beginRecording() {
        scope.launch {
            var stopNow = false
            recordLock.withLock {
                if (recorder != null) return@withLock
                val id = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val pcm = try {
                    pipeline.startNote(id, now, TimeZone.getDefault().getOffset(now) / 1000)
                } catch (e: Exception) {
                    mutableRecording.value = RecordingState.Idle
                    return@withLock
                }
                val preview = live.start()
                val newRecorder = PcmRecorder(
                    pcm,
                    onFailure = { scope.launch { finishRecording(onlyId = id) } },
                    onBlock = { samples, n ->
                        mutableLevel.value = SoundLevel.of(samples, n)
                        preview.offer(samples, n)
                    },
                )
                try {
                    newRecorder.start()
                } catch (e: Throwable) {
                    live.stop()
                    pcm.delete()
                    // Idle first: a failing database write must not leave the screen saying it is starting.
                    mutableRecording.value = RecordingState.Idle
                    dao.setStatus(id, NoteStatus.FAILED.id, e.message ?: "The recording could not start")
                    return@withLock
                }
                recorder = newRecorder
                recordingNoteId = id
                synchronized(this@Engine) {
                    mutableRecording.value = RecordingState.Recording(id, now)
                    stopNow = stopRequested
                }
            }
            if (stopNow) stop()
        }
    }

    override fun stop(withTagStep: Boolean) {
        synchronized(this) {
            if (withTagStep) tagAfterStop = true
            if (mutableRecording.value == RecordingState.Starting) {
                stopRequested = true
                return
            }
        }
        scope.launch { finishRecording() }
    }

    /** Stops the recording, or only the recording of note [onlyId] when given. */
    private suspend fun finishRecording(onlyId: String? = null) {
        recordLock.withLock {
            val active = recorder ?: return
            val id = recordingNoteId ?: return
            if (onlyId != null && onlyId != id) return
            recorder = null
            recordingNoteId = null
            val withTags = tagAfterStop
            tagAfterStop = false
            try {
                withContext(Dispatchers.IO) { active.stop() }
                if (pipeline.finishRecording(id, active.failure) && withTags) tagStep.open(id)
            } catch (e: Exception) {
                // The row stays in the recording state with its file, and the next start queues it.
            } finally {
                live.stop()
                mutableLevel.value = 0f
                mutableRecording.value = RecordingState.Idle
            }
        }
        kickQueue()
    }

    // Queue: encoding to Opus and transcribing

    /**
     * Runs once per process, before the first queue run. It holds the recording lock, so a recording that starts
     * meanwhile is either not there yet or known as the active one, and the queue lock, so no transcription of this
     * process is mistaken for a dead one.
     */
    private suspend fun recoverAfterRestart() = recordLock.withLock {
        queueLock.withLock {
            if (!recovered) {
                pipeline.recover(recordingNoteId)
                recovered = true
            }
        }
    }

    private fun kickQueue() {
        scope.launch { runQueue() }
    }

    /**
     * Recovers once, then encodes and transcribes the waiting notes. A failure, such as a full storage, is logged and
     * the whole run, recovery included, is tried again at the next kick: a stop, retry, delete, model download or start.
     */
    private suspend fun runQueue() {
        try {
            if (!recovered) recoverAfterRestart()
            queueLock.withLock {
                try {
                    if (!paused.value && (pipeline.needsEncoding() || (models.isReady && pipeline.nextPending() != null))) {
                        RecordingService.ensureRunning(context)
                    }
                    // A note stopped while another one is read is encoded before it is read too.
                    while (true) {
                        pipeline.encodeAll()
                        if (!models.isReady || paused.value) break
                        val note = pipeline.nextPending() ?: break
                        pipeline.transcribe(note, mutableSettings.value.keepNoAudio) { readFile(it, stopWhenPaused = true) }
                    }
                } finally {
                    // A running live transcript keeps the model; the queue run after the recording stops releases it.
                    if (!live.running) releaseTranscriber()
                }
            }
            cleanupAudio()
        } catch (e: CancellationException) {
            throw e
        } catch (_: TranscriptionStopped) {
            // The note waits in the queue for the model.
        } catch (e: Exception) {
            Log.w(TAG, "The queue stopped and runs again at the next kick", e)
        }
    }

    // Audio retention

    /** Deletes the oldest audio files until the size and age limits hold, or all of them when no audio is kept. The notes keep their text and tags. */
    suspend fun cleanupAudio() = retentionLock.withLock {
        val limits = mutableSettings.value
        pipeline.cleanupAudio(limits.maxAudioBytes, limits.maxAudioAgeMonths, limits.keepNoAudio)
    }

    private suspend fun <T> withTranscriber(block: (Transcriber) -> T): T = recognizerLock.withLock {
        val engine = transcriber ?: run {
            // The model can be deleted between two pieces of a note, and loading missing files can stop the app.
            if (!models.isReady) throw TranscriptionStopped("The transcription model is not on this phone")
            Transcriber(context, models.files).also { transcriber = it }
        }
        block(engine)
    }

    /**
     * Reads a recorded file with the one loaded model, holding it one piece of speech at a time. With [stopWhenPaused]
     * it stops between two pieces once background work is paused, and the note goes back to the queue.
     */
    private suspend fun readFile(pcm: File, stopWhenPaused: Boolean = false): TranscriptResult = withContext(Dispatchers.Default) {
        SileroCutter(context).use { cutter ->
            transcribeSpeech(pcm, cutter) { speech ->
                if (stopWhenPaused && paused.value) throw TranscriptionStopped("Android paused the background work")
                withTranscriber { it.read(speech) }
            }
        }
    }

    private suspend fun releaseTranscriber() = recognizerLock.withLock {
        transcriber?.close()
        transcriber = null
    }

    /** Reads a piece of the live transcript with the one loaded model, or gives null while no model is ready. */
    private suspend fun readLive(speech: Speech): String? {
        if (!models.isReady) return null
        return withTranscriber { it.read(speech) }.words.joinToString(" ") { it.text }
    }

    override fun retry(id: String) {
        paused.value = false
        scope.launch {
            if (pipeline.retry(id)) kickQueue()
        }
    }

    // Reading

    override fun notes(query: String, filter: NoteFilter): Flow<List<NoteSummary>> {
        val built = SearchQuery.notes(query, filter)
        val notes = dao.observeNotes(SimpleSQLiteQuery(built.sql, built.args.toTypedArray()))
        return combine(notes, tagDao.observeNoteLabels()) { list, labels ->
            val byNote = labels.groupBy({ it.noteId }, { it.label })
            list.map { it.toSummary(sortedLabels(byNote[it.id])) }
        }
    }

    override fun note(id: String): Flow<Note?> =
        combine(dao.observeNote(id), dao.observeSegments(id), tagDao.observeNoteLabels()) { note, segments, labels ->
            note?.toNote(segments, sortedLabels(labels.filter { it.noteId == id }.map { it.label }))
        }

    private fun sortedLabels(labels: List<String>?): List<String> = labels.orEmpty().sortedBy { Tags.fold(it) }

    /**
     * Holds the recording lock, so the restart recovery never sees a deleted row whose files are still there, and the
     * note being recorded is known and left out.
     */
    override fun delete(ids: List<String>) {
        scope.launch {
            recordLock.withLock { pipeline.delete(ids, recordingNoteId) }
            // Only tidies the search index: the notes are already gone when it fails.
            withContext(Dispatchers.IO) {
                try {
                    db.optimizeSearch()
                } catch (_: Exception) {
                }
            }
            // The space freed may let a queue that stopped on a full storage go on.
            kickQueue()
        }
    }

    // Export

    override suspend fun export(ids: List<String>?, treeUri: String): ExportResult {
        val entities = if (ids == null) dao.getAllNotes() else dao.getNotes(ids)
        val labels = withContext(Dispatchers.IO) { tagDao.allNoteLabels() }.groupBy({ it.noteId }, { it.label })
        val notes = entities.map { it.toNote(dao.getSegments(it.id), sortedLabels(labels[it.id])) }
        return exporter.export(notes, treeUri)
    }

    override suspend fun exportForShare(ids: List<String>?): ShareExport {
        val entities = if (ids == null) dao.getAllNotes() else dao.getNotes(ids)
        val labels = withContext(Dispatchers.IO) { tagDao.allNoteLabels() }.groupBy({ it.noteId }, { it.label })
        val notes = entities.map { it.toNote(dao.getSegments(it.id), sortedLabels(labels[it.id])) }
        return shareExporter.export(notes)
    }

    // Tags

    override fun tags(): Flow<List<Tag>> =
        combine(tagDao.observeTags(), tagDao.observeAliases(), tagDao.observeCounts(), Tags::listing)

    override suspend fun finishTagging(noteId: String, typed: String, pickedTagIds: List<String>) = tagStep.finish(noteId, typed, pickedTagIds)

    override fun dismissTagPrompt() = tagStep.close()

    override fun startTagClip(): StartResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return StartResult.NEEDS_MICROPHONE_PERMISSION
        }
        synchronized(this) {
            if (mutableRecording.value != RecordingState.Idle || clipRecorder != null) return StartResult.ALREADY_RECORDING
            val recorder = PcmRecorder(clipFile)
            return try {
                recorder.start()
                clipRecorder = recorder
                StartResult.STARTED
            } catch (e: Throwable) {
                StartResult.NOT_ALLOWED
            }
        }
    }

    override suspend fun finishTagClip(): TagClipResult {
        val recorder = synchronized(this) { clipRecorder.also { clipRecorder = null } } ?: return TagClipResult(emptyList())
        val samples = withContext(Dispatchers.IO) { recorder.stop() }
        try {
            if (samples < CLIP_MIN_SAMPLES) return TagClipResult(emptyList())
            if (!models.isReady) return TagClipResult(emptyList(), "The transcription model is not on this phone yet")
            val result = readFile(clipFile)
            return TagClipResult(Tags.spokenWords(result.words.joinToString(" ") { it.text }))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return TagClipResult(emptyList(), e.message ?: e.javaClass.simpleName)
        } finally {
            clipFile.delete()
            releaseWhenIdle()
        }
    }

    override fun cancelTagClip() {
        val recorder = synchronized(this) { clipRecorder.also { clipRecorder = null } } ?: return
        scope.launch(Dispatchers.IO) {
            recorder.stop()
            clipFile.delete()
        }
    }

    private fun releaseWhenIdle() {
        scope.launch { queueLock.withLock { if (!live.running) releaseTranscriber() } }
    }

    override suspend fun createTag(label: String): TagResult = withContext(Dispatchers.IO) { tagService.add(label) }

    override suspend fun renameTag(id: String, label: String): TagResult = withContext(Dispatchers.IO) { tagService.rename(id, label) }

    override suspend fun setTagAbout(id: String, about: String) = withContext(Dispatchers.IO) { tagService.setAbout(id, about) }

    override suspend fun addTagAlias(id: String, alias: String): TagResult = withContext(Dispatchers.IO) { tagService.addAlias(id, alias) }

    override suspend fun removeTagAlias(id: String, alias: String): TagResult = withContext(Dispatchers.IO) { tagService.removeAlias(id, alias) }

    override suspend fun mergeTags(keepId: String, mergedId: String): TagResult = withContext(Dispatchers.IO) { tagService.merge(keepId, mergedId) }

    override suspend fun deleteTag(id: String): TagResult = withContext(Dispatchers.IO) { tagService.delete(id) }

    // Model and settings

    override fun downloadModel() {
        paused.value = false
        models.download(mutableSettings.value.modelUrl)
        RecordingService.ensureRunning(context)
    }

    override fun cancelModelDownload() = models.cancel()

    override fun importModel(archiveUri: String) {
        paused.value = false
        models.import(archiveUri)
        RecordingService.ensureRunning(context)
    }

    override fun deleteModel() = models.delete()

    override fun setModelUrl(url: String) {
        val clean = url.trim().ifEmpty { Elegast.DEFAULT_MODEL_URL }
        prefs.edit().putString(KEY_MODEL_URL, clean).apply()
        mutableSettings.value = mutableSettings.value.copy(modelUrl = clean)
    }

    override fun setAudioLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        val bytes = maxBytes?.coerceAtLeast(0)
        val months = maxAgeMonths?.coerceAtLeast(1)
        prefs.edit().putLong(KEY_MAX_BYTES, bytes ?: -1).putInt(KEY_MAX_MONTHS, months ?: -1).apply()
        mutableSettings.value = mutableSettings.value.copy(maxAudioBytes = bytes, maxAudioAgeMonths = months)
        scope.launch { cleanupAudio() }
    }

    override fun keptAudioBytes(): Flow<Long> = dao.observeAudioPaths().map(Retention::totalBytes).flowOn(Dispatchers.IO)

    override fun setKeepNoAudio(keepNoAudio: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_NO_AUDIO, keepNoAudio).apply()
        mutableSettings.value = mutableSettings.value.copy(keepNoAudio = keepNoAudio)
        scope.launch { cleanupAudio() }
    }

    override fun setExportFolder(treeUri: String?) {
        val previous = mutableSettings.value.exportFolderUri
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            if (treeUri != null) context.contentResolver.takePersistableUriPermission(Uri.parse(treeUri), flags)
            if (previous != null && previous != treeUri) context.contentResolver.releasePersistableUriPermission(Uri.parse(previous), flags)
        } catch (_: SecurityException) {
        }
        prefs.edit().putString(KEY_EXPORT_FOLDER, treeUri).apply()
        mutableSettings.value = mutableSettings.value.copy(exportFolderUri = treeUri)
    }

    private fun NoteEntity.toSummary(tags: List<String>) = NoteSummary(
        id = id,
        title = title,
        createdAtMillis = createdAt,
        utcOffsetSeconds = utcOffsetSeconds,
        durationMs = durationMs,
        mode = NoteMode.fromId(mode),
        language = language,
        status = NoteStatus.entries.firstOrNull { it.id == status } ?: NoteStatus.FAILED,
        error = error,
        audioRemoved = audioRemoved,
        tags = tags,
    )

    private fun NoteEntity.toNote(segments: List<SegmentEntity>, tags: List<String>) = Note(
        summary = toSummary(tags),
        audioPath = audioPath,
        segments = segments.map { Segment(it.index, it.startMs, it.endMs, it.speaker, it.text) },
    )

    companion object {
        private const val KEY_MODEL_URL = "model_url"
        private const val KEY_EXPORT_FOLDER = "export_folder"
        private const val KEY_MAX_BYTES = "max_audio_bytes"
        private const val KEY_MAX_MONTHS = "max_audio_age_months"
        private const val KEY_KEEP_NO_AUDIO = "keep_no_audio"
        private const val CLIP_MIN_SAMPLES = AudioConfig.SAMPLE_RATE / 4
        private const val TAG = "Elegast"

        /** About 25 minutes of raw recording. */
        private const val MIN_FREE_BYTES = 50L * 1024 * 1024

        @Volatile
        private var instance: Engine? = null

        fun get(context: Context): Engine = instance ?: synchronized(this) { instance ?: Engine(context).also { instance = it } }
    }
}
