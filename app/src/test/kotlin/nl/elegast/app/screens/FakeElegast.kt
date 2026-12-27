package nl.elegast.app.screens

import nl.elegast.app.*

import java.text.Normalizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import nl.elegast.core.Elegast
import nl.elegast.core.ExportOptions
import nl.elegast.core.ExportSelection
import nl.elegast.core.FailureReason
import nl.elegast.core.LiveText
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.core.Note
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NotePart
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.RecordingState
import nl.elegast.core.Segment
import nl.elegast.core.Settings
import nl.elegast.core.ShareExport
import nl.elegast.core.ShareProblem
import nl.elegast.core.StartResult
import nl.elegast.core.TextLine

/**
 * An in memory [Elegast] for the screen tests. It follows the rules of the interface that the screens lean on: one
 * recording at a time, and a stopped note waits in the list for its text. Every call is kept in a list so a test can
 * see what the screens asked for.
 */
class FakeElegast : Elegast {
    // The widgets and the tile ask the source for the core, so the newest fake is what the app gets.
    init {
        ElegastSource.override = this
    }

    private val _recording = MutableStateFlow<RecordingState>(RecordingState.Idle)
    private val _model = MutableStateFlow<ModelState>(ModelState.Missing)
    private val _settings = MutableStateFlow(Settings())
    private val _live = MutableStateFlow("")
    private val _liveTentative = MutableStateFlow("")
    private val _level = MutableStateFlow(0f)
    private val _notes = MutableStateFlow<List<Note>>(emptyList())
    private val _kept = MutableStateFlow(0L)

    override val recordingState: StateFlow<RecordingState> = _recording
    override val modelState: StateFlow<ModelState> = _model
    override val settings: StateFlow<Settings> = _settings
    override val liveTranscript: StateFlow<String> = _live
    override val liveTentative: StateFlow<String> = _liveTentative
    override val inputLevel: StateFlow<Float> = _level
    private val _liveText = MutableStateFlow(LiveText())
    override val liveText: StateFlow<LiveText> = _liveText

    /** What the next [start] answers when nothing is recording. */
    var nextStartResult: StartResult = StartResult.STARTED

    /** The time the next recording reports as its start. */
    var clockMillis: () -> Long = { AppClock.now() }

    private var counter = 0

    val startCalls = mutableListOf<NoteMode>()
    val startResults = mutableListOf<StartResult>()
    var stopCalls = 0
    val noteQueries = mutableListOf<Pair<String, NoteFilter>>()
    val retried = mutableListOf<String>()
    val deleted = mutableListOf<List<String>>()
    val exports = mutableListOf<List<String>?>()
    val exportCalls = mutableListOf<Pair<ExportSelection, ExportOptions>>()
    var exportResult = ShareExport(null, "text/markdown", "note.md", listOf("Nothing to export"), listOf(ShareProblem(FailureReason.EXPORT_NO_NOTES, 0, "Nothing to export")))
    val modelCalls = mutableListOf<String>()
    val modelUrls = mutableListOf<String>()
    val audioLimitCalls = mutableListOf<Pair<Long?, Int?>>()
    val keepNoAudioCalls = mutableListOf<Boolean>()

    // Setup helpers for the tests.

    fun setModel(state: ModelState) { _model.value = state }
    fun setSettings(settings: Settings) { _settings.value = settings }
    /**
     * The live words as lines, one per line of [text], the last one ending in [tentative]. A line that is new or grew
     * since the last call is said now, so it fades from now on.
     */
    fun setLive(text: String, tentative: String = "") {
        _liveTentative.value = tentative
        _live.value = text
        val live = _liveText.value
        val texts = text.split(Regex("\\n\\s*\\n|\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val sinceStart = AppClock.now() - live.startedAtMillis
        val lines = texts.mapIndexed { i, line ->
            val open = if (i == texts.lastIndex && tentative.isNotBlank() && line.endsWith(tentative.trim())) tentative.trim() else ""
            val settled = line.dropLast(open.length).trim()
            val startMs = live.lines.getOrNull(i)?.takeIf { line.startsWith(it.text) }?.startMs ?: sinceStart
            TextLine(startMs, settled, open)
        }
        _liveText.value = live.copy(lines = lines)
    }
    fun setLiveText(live: LiveText) { _liveText.value = live }
    fun setLevel(level: Float) { _level.value = level }
    fun setKeptBytes(bytes: Long) { _kept.value = bytes }
    fun setNotes(vararg notes: Note) { _notes.value = notes.toList() }
    fun setRecording(state: RecordingState) { _recording.value = state }
    fun noteList(): List<Note> = _notes.value

    /** How many recordings were really started. */
    val recordingsStarted get() = startResults.count { it == StartResult.STARTED }

    override fun start(mode: NoteMode): StartResult {
        startCalls += mode
        val result = when {
            _recording.value != RecordingState.Idle -> StartResult.ALREADY_RECORDING
            else -> nextStartResult
        }
        startResults += result
        if (result == StartResult.STARTED) {
            counter++
            _recording.value = RecordingState.Recording("note-$counter", clockMillis(), mode)
            _liveText.value = LiveText("note-$counter", mode, clockMillis())
        }
        return result
    }

    override fun stop() {
        stopCalls++
        val state = _recording.value as? RecordingState.Recording ?: return
        val appendTo = state.appendTo
        if (appendTo != null) partStopped(appendTo, state.noteId)
        else _notes.value = listOf(testNote(state.noteId, "", NoteStatus.PENDING, mode = state.mode)) + _notes.value
        _recording.value = RecordingState.Idle
    }

    /** While set, [notes] gives nothing until it is completed, so a test sees the first frame of a list before it loads. */
    var notesGate: CompletableDeferred<Unit>? = null

    override fun notes(query: String, filter: NoteFilter): Flow<List<NoteSummary>> {
        noteQueries += query to filter
        return flow {
            notesGate?.await()
            emitAll(_notes.map { all -> all.filter { matches(it, query, filter) }.map { it.summary } })
        }
    }

    private fun matches(note: Note, query: String, filter: NoteFilter): Boolean {
        val s = note.summary
        if (query.isNotEmpty() && note.segments.none { fold(it.text).contains(fold(query)) } && !fold(s.title).contains(fold(query))) return false
        val day = java.time.Instant.ofEpochMilli(s.createdAtMillis).atOffset(java.time.ZoneOffset.ofTotalSeconds(s.utcOffsetSeconds)).toLocalDate()
        if (filter.fromDate != null && day < filter.fromDate) return false
        if (filter.toDate != null && day > filter.toDate) return false
        if (filter.modes.isNotEmpty() && s.mode !in filter.modes) return false
        if (filter.languages.isNotEmpty() && s.language !in filter.languages) return false
        return true
    }

    private fun fold(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()

    /** While set, [note] gives nothing until it is completed, so a test sees the loading state of the note screen. */
    var noteGate: CompletableDeferred<Unit>? = null

    override fun note(id: String): Flow<Note?> = flow {
        noteGate?.await()
        emitAll(_notes.map { all -> all.firstOrNull { it.summary.id == id } })
    }

    /** The calls of [editText], and what it answers: false stands for a note that cannot be saved, [editThrows] for an error. */
    val edits = mutableListOf<Pair<String, Map<Int, String>>>()
    var editResult = true
    var editThrows = false

    override suspend fun editText(noteId: String, paragraphs: Map<Int, String>): Boolean {
        edits += noteId to paragraphs
        if (editThrows) throw java.io.IOException("No space left on device")
        if (!editResult) return false
        _notes.value = _notes.value.map { n ->
            if (n.summary.id != noteId) n else n.copy(segments = n.segments.mapNotNull { seg -> if (seg.index !in paragraphs) seg else paragraphs.getValue(seg.index).trim().takeIf { it.isNotEmpty() }?.let { seg.copy(text = it, lines = listOf(TextLine(seg.startMs, it))) } })
        }
        return true
    }

    override fun languages(): Flow<List<String>> = _notes.map { all -> all.mapNotNull { it.summary.language }.distinct().sorted() }

    override fun retry(id: String) {
        retried += id
    }

    override fun delete(ids: List<String>) {
        deleted += listOf(ids)
        _notes.value = _notes.value.filter { it.summary.id !in ids }
    }

    /** While set, [export] waits for it, so a test sees the screen while the export runs. */
    var exportGate: CompletableDeferred<Unit>? = null

    /** When set, [export] throws it, as the core does for a failure it could not turn into a problem. */
    var exportThrows: Throwable? = null

    override suspend fun export(selection: ExportSelection, options: ExportOptions): ShareExport {
        exportCalls += selection to options
        exportGate?.await()
        exportThrows?.let { throw it }
        exports += (selection as? ExportSelection.Notes)?.ids
        return exportResult
    }

    private val _models = MutableStateFlow<List<ModelInfo>>(emptyList())
    override val modelList: StateFlow<List<ModelInfo>> = _models
    fun setModels(vararg models: ModelInfo) { _models.value = models.toList() }
    override fun downloadModel(id: String) { modelCalls += "download:$id" }
    override fun importModel(id: String, archiveUri: String) { modelCalls += "import:$id:$archiveUri" }
    override fun cancelModelDownload(id: String) { modelCalls += "cancel:$id" }
    override fun deleteModel(id: String) { modelCalls += "delete:$id" }
    override fun setActiveModel(id: String) {
        modelCalls += "active:$id"
        _settings.value = _settings.value.copy(activeModelId = id)
        _models.value = _models.value.map { it.copy(active = it.id == id) }
    }

    override fun setModelUrl(url: String): Boolean {
        modelUrls += url
        // Like the core: only an https link is kept.
        if (url.isNotBlank() && !url.trim().startsWith("https://")) return false
        _settings.value = _settings.value.copy(modelUrl = url.trim().ifEmpty { Elegast.DEFAULT_MODEL_URL })
        return true
    }

    override fun setAudioLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        audioLimitCalls += maxBytes to maxAgeMonths
        _settings.value = _settings.value.copy(maxAudioBytes = maxBytes, maxAudioAgeMonths = maxAgeMonths)
    }

    override fun keptAudioBytes(): Flow<Long> = _kept

    override fun setKeepNoAudio(keepNoAudio: Boolean) {
        keepNoAudioCalls += keepNoAudio
        _settings.value = _settings.value.copy(keepNoAudio = keepNoAudio)
    }

    // Note limits: the calls made, the size the notes take, and how many notes a limit deletes now.
    val noteLimitCalls = mutableListOf<Pair<Long?, Int?>>()
    val notesOverCalls = mutableListOf<Pair<Long?, Int?>>()
    var notesOver = 0
    private val _noteBytes = MutableStateFlow(0L)

    fun setNoteBytes(bytes: Long) { _noteBytes.value = bytes }

    override fun setNoteLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        noteLimitCalls += maxBytes to maxAgeMonths
        _settings.value = _settings.value.copy(maxNoteBytes = maxBytes, maxNoteAgeMonths = maxAgeMonths)
    }

    override fun noteBytes(): Flow<Long> = _noteBytes

    override suspend fun notesOverLimits(maxBytes: Long?, maxAgeMonths: Int?): Int {
        notesOverCalls += maxBytes to maxAgeMonths
        return notesOver
    }

    val liveWordsCalls = mutableListOf<Boolean>()

    private val _speakerModels = MutableStateFlow<ModelState>(ModelState.Missing)
    override val speakerModelState: StateFlow<ModelState> = _speakerModels
    var speakerDownloads = 0

    fun setSpeakerModels(state: ModelState) { _speakerModels.value = state }

    override fun downloadSpeakerModels() {
        speakerDownloads++
    }

    val speechLanguageCalls = mutableListOf<String?>()

    override fun setSpeechLanguage(code: String?) {
        speechLanguageCalls += code
        _settings.value = _settings.value.copy(speechLanguage = code)
    }

    override fun setLiveWords(on: Boolean) {
        liveWordsCalls += on
        _settings.value = _settings.value.copy(liveWords = on)
    }

    // Recording more into a note: like the core, only a done note takes more, and the part shows in Note.parts.

    val appendCalls = mutableListOf<String>()

    override fun startAppend(noteId: String): StartResult {
        appendCalls += noteId
        val note = _notes.value.firstOrNull { it.summary.id == noteId }
        val result = when {
            _recording.value != RecordingState.Idle -> StartResult.ALREADY_RECORDING
            nextStartResult != StartResult.STARTED -> nextStartResult
            note == null || note.summary.status != NoteStatus.DONE -> StartResult.NOT_ALLOWED
            else -> StartResult.STARTED
        }
        startResults += result
        if (result == StartResult.STARTED) {
            counter++
            val partId = "part-$counter"
            _recording.value = RecordingState.Recording(partId, clockMillis(), NoteMode.NOTE, appendTo = noteId)
            setParts(noteId, note!!.parts + NotePart(partId, NoteStatus.RECORDING, null, 0, null))
        }
        return result
    }

    /** A stopped part waits for its text. */
    private fun partStopped(noteId: String, partId: String) {
        val note = _notes.value.firstOrNull { it.summary.id == noteId } ?: return
        setParts(noteId, note.parts.map { if (it.id == partId) it.copy(status = NoteStatus.PENDING) else it })
    }

    /** Sets the added recordings of note [noteId]. */
    fun setParts(noteId: String, parts: List<NotePart>) {
        _notes.value = _notes.value.map { if (it.summary.id == noteId) it.copy(parts = parts) else it }
    }
}

/** A note for the tests. A done note without [text] has no paragraphs. */
fun testNote(
    id: String,
    title: String,
    status: NoteStatus = NoteStatus.DONE,
    text: String = title,
    createdAtMillis: Long = 1_700_000_000_000L,
    mode: NoteMode = NoteMode.NOTE,
    language: String? = "en",
    durationMs: Long = 12_000,
    error: String? = null,
    audioRemoved: Boolean = false,
    audioPath: String? = null,
    errorReason: FailureReason? = error?.let { FailureReason.UNKNOWN },
    errorCount: Int = 0,
): Note = Note(
    NoteSummary(id, title, createdAtMillis, 0, durationMs, mode, language, status, error, audioRemoved, audioPath, errorReason, errorCount),
    if (text.isEmpty()) emptyList() else listOf(Segment(0, 0, durationMs, null, text)),
)

