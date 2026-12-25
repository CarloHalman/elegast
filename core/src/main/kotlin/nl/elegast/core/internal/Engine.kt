package nl.elegast.core.internal

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import java.io.File
import java.time.ZoneId
import java.util.UUID
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

/** What the foreground service shows: it keeps running while any of this is going on. */
internal data class HostStatus(
    val recording: RecordingState,
    val queued: Int,
    val model: ModelState,
) {
    val busy: Boolean
        get() = recording != RecordingState.Idle || queued > 0 || model is ModelState.Downloading || model is ModelState.Unpacking
}

internal class Engine private constructor(private val context: Context) : Elegast {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.databaseBuilder(context, ElegastDb::class.java, "elegast.db").build()
    private val dao = db.notes()
    private val tagDao = db.tags()
    private val tagService = TagService(RoomTagStore(db))
    private val prefs = context.getSharedPreferences("voice_notes", Context.MODE_PRIVATE)
    private val models = ModelManager(context, scope)
    private val exporter = SafExporter(context)
    private val shareExporter = ShareExporter(context)
    private val recordingsDir = File(context.filesDir, "recordings").also { it.mkdirs() }
    private val queueLock = Mutex()
    private val recordLock = Mutex()
    private val recognizerLock = Mutex()
    private val retentionLock = Mutex()
    private val clipFile = File(context.cacheDir, "tag-clip.pcm")
    private var clipRecorder: PcmRecorder? = null
    private var transcriber: Transcriber? = null
    private var recorder: PcmRecorder? = null
    private var recordingNoteId: String? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var tagAfterStop = false

    private val mutableTagPrompt = MutableStateFlow<String?>(null)
    override val tagPrompt: StateFlow<String?> = mutableTagPrompt

    private val mutableLiveTranscript = MutableStateFlow("")
    override val liveTranscript: StateFlow<String> = mutableLiveTranscript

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

    val hostStatus: Flow<HostStatus> = combine(mutableRecording, dao.observeQueueSize(), models.state, ::HostStatus)

    init {
        AudioCleanupWorker.schedule(context)
        scope.launch {
            recoverAfterRestart()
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
        synchronized(this) {
            if (mutableRecording.value != RecordingState.Idle) return StartResult.ALREADY_RECORDING
            mutableRecording.value = RecordingState.Starting
            mutableTagPrompt.value = null
        }
        stopRequested = false
        tagAfterStop = false
        return try {
            ContextCompat.startForegroundService(context, RecordingService.recordIntent(context))
            StartResult.STARTED
        } catch (e: Exception) {
            mutableRecording.value = RecordingState.Idle
            StartResult.NOT_ALLOWED
        }
    }

    /** Called by the service once it is in the foreground. */
    fun beginRecording() {
        scope.launch {
            recordLock.withLock {
                val id = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val pcm = File(recordingsDir, "$id.pcm")
                dao.insertNote(
                    NoteEntity(
                        id = id,
                        createdAt = now,
                        utcOffsetSeconds = TimeZone.getDefault().getOffset(now) / 1000,
                        durationMs = 0,
                        mode = NoteMode.QUICK.id,
                        language = null,
                        title = "",
                        audioPath = null,
                        pcmPath = pcm.path,
                        status = NoteStatus.RECORDING.name.lowercase(),
                        error = null,
                    ),
                )
                val newRecorder = PcmRecorder(pcm)
                try {
                    newRecorder.start()
                } catch (e: Throwable) {
                    pcm.delete()
                    dao.setStatus(id, NoteStatus.FAILED.name.lowercase(), e.message ?: "The recording could not start")
                    mutableRecording.value = RecordingState.Idle
                    return@withLock
                }
                recorder = newRecorder
                recordingNoteId = id
                mutableRecording.value = RecordingState.Recording(id, now)
            }
            if (stopRequested) stop()
        }
    }

    override fun stop(withTagStep: Boolean) {
        if (withTagStep) tagAfterStop = true
        if (mutableRecording.value == RecordingState.Starting) {
            stopRequested = true
            return
        }
        scope.launch { finishRecording() }
    }

    private suspend fun finishRecording() {
        recordLock.withLock {
            val active = recorder ?: return
            val id = recordingNoteId ?: return
            recorder = null
            recordingNoteId = null
            val tagStep = tagAfterStop
            tagAfterStop = false
            val samples = withContext(Dispatchers.IO) { active.stop() }
            val failure = active.failure
            val pending = NoteStatus.PENDING.name.lowercase()
            when {
                samples == 0L -> {
                    dao.deleteNotes(listOf(id))
                    File(recordingsDir, "$id.pcm").delete()
                }
                failure != null && samples < AudioConfig.SAMPLE_RATE ->
                    dao.setStatus(id, NoteStatus.FAILED.name.lowercase(), failure.message ?: "The recording stopped")
                else -> {
                    dao.finishRecording(id, AudioFiles.durationMs(samples), pending)
                    if (tagStep) mutableTagPrompt.value = id
                }
            }
            mutableRecording.value = RecordingState.Idle
        }
        kickQueue()
    }

    // Queue: encoding to Opus and transcribing

    private suspend fun recoverAfterRestart() {
        val recording = NoteStatus.RECORDING.name.lowercase()
        for (note in dao.withStatus(listOf(recording))) {
            val pcm = note.pcmPath?.let(::File)
            if (pcm != null && pcm.length() > 0) {
                dao.finishRecording(note.id, AudioFiles.durationMs(pcm.length() / 2), NoteStatus.PENDING.name.lowercase())
            } else {
                dao.setStatus(note.id, NoteStatus.FAILED.name.lowercase(), "The recording was lost when the app stopped")
            }
        }
        dao.moveStatus(NoteStatus.TRANSCRIBING.name.lowercase(), NoteStatus.PENDING.name.lowercase())
        kickQueue()
    }

    private fun kickQueue() {
        scope.launch { runQueue() }
    }

    private suspend fun runQueue() {
        queueLock.withLock {
            val pending = NoteStatus.PENDING.name.lowercase()
            if (dao.needingEncoding().isNotEmpty() || (models.isReady && dao.firstWithStatus(pending) != null)) {
                RecordingService.ensureRunning(context)
            }
            for (note in dao.needingEncoding()) encodeAudio(note)
            while (models.isReady) {
                val note = dao.firstWithStatus(pending) ?: break
                transcribe(note)
            }
            releaseTranscriber()
        }
        cleanupAudio()
    }

    private suspend fun encodeAudio(note: NoteEntity) = withContext(Dispatchers.IO) {
        val pcm = File(note.pcmPath ?: return@withContext)
        if (!pcm.isFile) return@withContext
        val opus = File(recordingsDir, "${note.id}.ogg")
        val audio = try {
            OpusEncoder.encode(pcm, opus)
            opus
        } catch (e: Throwable) {
            opus.delete()
            val wav = File(recordingsDir, "${note.id}.wav")
            try {
                AudioFiles.writeWav(pcm, wav)
                wav
            } catch (e2: Throwable) {
                wav.delete()
                null
            }
        }
        if (audio != null) dao.setAudioPath(note.id, audio.path)
    }

    // Audio retention

    /** Deletes the oldest audio files until the size and age limits hold, or all of them when no audio is kept. The notes keep their text and tags. */
    suspend fun cleanupAudio() = retentionLock.withLock {
        val limits = mutableSettings.value
        if (limits.maxAudioBytes == null && limits.maxAudioAgeMonths == null && !limits.keepNoAudio) return@withLock
        val finished = NoteStatus.DONE.name.lowercase()
        val notes = dao.withAudio().associateBy { it.id }
        val files = withContext(Dispatchers.IO) {
            notes.values.map { AudioFile(it.id, it.createdAt, File(it.audioPath!!).length(), it.status == finished) }
        }
        val cutoff = limits.maxAudioAgeMonths?.let { Retention.cutoff(System.currentTimeMillis(), it, ZoneId.systemDefault()) }
        for (id in Retention.select(files, limits.maxAudioBytes, cutoff, limits.keepNoAudio)) {
            withContext(Dispatchers.IO) { File(notes.getValue(id).audioPath!!).delete() }
            dao.markAudioRemoved(id)
        }
    }


    private suspend fun transcribe(note: NoteEntity) {
        dao.setStatus(note.id, NoteStatus.TRANSCRIBING.name.lowercase(), null)
        var decoded: File? = null
        try {
            val source = note.pcmPath?.let(::File)?.takeIf { it.isFile }
                ?: withContext(Dispatchers.IO) { decodeKeptAudio(note) }?.also { decoded = it }
                ?: throw IllegalStateException("The audio to read is missing")
            val result = withContext(Dispatchers.Default) { withTranscriber { it.transcribe(source) } }
            val paragraphs = splitParagraphs(result.words)
            val segments = paragraphs.mapIndexed { i, paragraph ->
                SegmentEntity(noteId = note.id, index = i, startMs = paragraph.startMs, endMs = paragraph.endMs, speaker = null, paragraphBreak = true, text = paragraph.text)
            }
            val language = result.language ?: LanguageCheck.detect(paragraphs.joinToString(" ") { it.text })
            dao.saveTranscript(note.id, language, titleFrom(paragraphs), segments)
            deleteRawRecording(note.id, always = true)
        } catch (e: CancellationException) {
            dao.setStatus(note.id, NoteStatus.PENDING.name.lowercase(), null)
            throw e
        } catch (e: Throwable) {
            dao.setStatus(note.id, NoteStatus.FAILED.name.lowercase(), e.message ?: e.javaClass.simpleName)
            deleteRawRecording(note.id, always = false)
        } finally {
            decoded?.delete()
        }
    }

    /** Turns the kept audio file back into PCM in the cache folder, or null when the note has no audio file. */
    private fun decodeKeptAudio(note: NoteEntity): File? {
        val audio = note.audioPath?.let(::File)?.takeIf { it.isFile } ?: return null
        val target = File(context.cacheDir, "decoded-${note.id}.pcm")
        try {
            AudioFiles.toPcm(audio, target)
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        return target
    }

    /**
     * Deletes the raw recording of a note once its audio is kept. After a failed transcription this happens only for
     * Opus, which can be decoded again for a retry.
     */
    private suspend fun deleteRawRecording(id: String, always: Boolean) {
        val note = dao.getNote(id) ?: return
        val audio = note.audioPath ?: return
        if (!always && !audio.endsWith(OPUS_EXTENSION)) return
        withContext(Dispatchers.IO) { note.pcmPath?.let { File(it).delete() } }
        dao.clearPcmPath(id)
    }

    private suspend fun <T> withTranscriber(block: (Transcriber) -> T): T = recognizerLock.withLock {
        val engine = transcriber ?: Transcriber(context, models.files).also { transcriber = it }
        block(engine)
    }

    private fun titleFrom(paragraphs: List<Paragraph>): String {
        val words = paragraphs.joinToString(" ") { it.text }.split(' ').filter { it.isNotEmpty() }.take(TITLE_WORDS)
        return words.joinToString(" ").take(TITLE_MAX_CHARS).ifEmpty { NO_SPEECH_TITLE }
    }

    private suspend fun releaseTranscriber() = recognizerLock.withLock {
        transcriber?.close()
        transcriber = null
    }

    override fun retry(id: String) {
        scope.launch {
            val note = dao.getNote(id) ?: return@launch
            if (note.status == NoteStatus.FAILED.name.lowercase()) {
                dao.setStatus(id, NoteStatus.PENDING.name.lowercase(), null)
                kickQueue()
            }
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

    override fun delete(ids: List<String>) {
        scope.launch {
            val notes = dao.getNotes(ids)
            dao.deleteNotes(ids)
            withContext(Dispatchers.IO) {
                notes.forEach { n ->
                    n.audioPath?.let { File(it).delete() }
                    n.pcmPath?.let { File(it).delete() }
                }
            }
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

    override suspend fun finishTagging(noteId: String, typed: String, pickedTagIds: List<String>) {
        withContext(Dispatchers.IO) { tagService.tagNote(noteId, Tags.typedWords(typed), pickedTagIds) }
        if (mutableTagPrompt.value == noteId) mutableTagPrompt.value = null
    }

    override fun dismissTagPrompt() {
        mutableTagPrompt.value = null
    }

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
            val result = withContext(Dispatchers.Default) { withTranscriber { it.transcribe(clipFile) } }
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
        scope.launch { queueLock.withLock { releaseTranscriber() } }
    }

    override suspend fun renameTag(id: String, label: String): TagResult = withContext(Dispatchers.IO) { tagService.rename(id, label) }

    override suspend fun setTagAbout(id: String, about: String) = withContext(Dispatchers.IO) { tagService.setAbout(id, about) }

    override suspend fun addTagAlias(id: String, alias: String): TagResult = withContext(Dispatchers.IO) { tagService.addAlias(id, alias) }

    override suspend fun removeTagAlias(id: String, alias: String): TagResult = withContext(Dispatchers.IO) { tagService.removeAlias(id, alias) }

    override suspend fun mergeTags(keepId: String, mergedId: String): TagResult = withContext(Dispatchers.IO) { tagService.merge(keepId, mergedId) }

    // Model and settings

    override fun downloadModel() {
        models.download(mutableSettings.value.modelUrl)
        RecordingService.ensureRunning(context)
    }

    override fun cancelModelDownload() = models.cancel()

    override fun importModel(archiveUri: String) {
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
        status = NoteStatus.entries.firstOrNull { it.name.lowercase() == status } ?: NoteStatus.FAILED,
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
        private const val OPUS_EXTENSION = ".ogg"
        private const val CLIP_MIN_SAMPLES = AudioConfig.SAMPLE_RATE / 4
        private const val TITLE_WORDS = 6
        private const val TITLE_MAX_CHARS = 50
        private const val NO_SPEECH_TITLE = "(no speech)"

        @Volatile
        private var instance: Engine? = null

        fun get(context: Context): Engine = instance ?: synchronized(this) { instance ?: Engine(context).also { instance = it } }
    }
}
