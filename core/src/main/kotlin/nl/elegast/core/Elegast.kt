package nl.elegast.core

import android.content.Context
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.elegast.core.internal.Engine

/** The one entry point of the core module. The app talks to the core only through this interface. */
interface Elegast {
    val recordingState: StateFlow<RecordingState>
    val modelState: StateFlow<ModelState>
    val settings: StateFlow<Settings>

    /**
     * The words heard so far in the running recording. Empty when nothing is shown. The words said last arrive a moment
     * after the stop, when the preview has read them, and stay until the next recording starts.
     */
    val liveTranscript: StateFlow<String>

    /**
     * The words at the end of [liveTranscript] that the next reading may still change, or empty. While the speaker talks
     * they are shown differently from the settled words before them. Always empty when [Settings.liveWords] is off.
     */
    val liveTentative: StateFlow<String> get() = NO_WORDS

    /**
     * The words of the running or last recording as lines, about one sentence each, each with its own time. A line is
     * there only once its words are settled, so a line break once shown never goes away; the words still open grow the
     * last line, see [TextLine.tentative]. Empty until the first recording; it stays after the stop until the next one.
     */
    val liveText: StateFlow<LiveText> get() = NO_LIVE_TEXT

    /** How loud the microphone is, from 0 for silence to 1 for full scale. About 20 updates a second while recording, 0 when idle. */
    val inputLevel: StateFlow<Float>

    /**
     * The speaker models that meeting mode needs. They are fetched when the first meeting starts, see
     * [downloadSpeakerModels]; a meeting stopped before they are there waits for them, and one they could not be fetched
     * for is saved without speaker labels, with the reason in [NoteSummary.error].
     */
    val speakerModelState: StateFlow<ModelState> get() = NO_SPEAKER_MODELS

    /** Fetches the speaker models, about 34 MB. Does nothing when they are there or on their way. Starting a meeting does it too. */
    fun downloadSpeakerModels() {}

    fun cancelSpeakerModelDownload() {}

    /** Starts a note of this [mode]. The result says why nothing started, for example when the microphone permission is missing. */
    fun start(mode: NoteMode): StartResult

    /** Stops the running recording. The note is saved and then transcribed in the background. */
    fun stop()

    /** Notes newest first. An empty [query] matches every note. The query searches the transcript text. */
    fun notes(query: String = "", filter: NoteFilter = NoteFilter()): Flow<List<NoteSummary>>

    fun note(id: String): Flow<Note?>

    /**
     * What the link to the last note picks from: the newest note that is not being recorded, and note [alsoId] when it
     * exists. It may give more notes; the core gives only these, so a long list is not read for one link.
     */
    fun latestNotes(alsoId: String?): Flow<List<NoteSummary>> = notes()

    /**
     * Rewrites paragraphs of a note by hand. [paragraphs] maps a [Segment.index] to its new text; a blank text removes
     * that paragraph, the others keep their time and speaker. The changes are saved in one step, all or none. The note
     * keeps the text as a hand edit: a later transcription of the note never replaces it, and search and export use it.
     * It returns false and changes nothing when the note is gone, is not done yet, has no paragraph for one of the
     * indexes, or the storage failed, such as when it is full: the screen keeps the draft then. The save finishes also
     * when the calling screen is gone.
     */
    suspend fun editText(noteId: String, paragraphs: Map<Int, String>): Boolean

    /** The language codes of all notes, sorted, each once. */
    fun languages(): Flow<List<String>>

    /** Puts a failed note back in the transcription queue. */
    fun retry(id: String)

    fun delete(ids: List<String>)

    /**
     * Writes the notes of [selection] into the app cache as one file that can be handed to the system share sheet. The
     * [options] say what goes in: markdown, audio or both. Without audio, one note gives a markdown file and more give a
     * zip of markdown files and a JSON index. With audio the result is a zip: the audio files stand next to the markdown
     * files, and the front matter and the JSON name each audio file. A note whose audio was deleted has none in the zip,
     * and [ShareExport.errors] says so. The file is readable through [ShareExport.uri] until the next call.
     */
    suspend fun export(selection: ExportSelection, options: ExportOptions = ExportOptions()): ShareExport

    /**
     * Sets the address the active model is downloaded from. An empty [url] means the address of the active model.
     * Returns false and changes nothing when the address is not an https link: only those are used.
     */
    fun setModelUrl(url: String): Boolean

    /** Every model the app knows, with its state, the active one marked. It follows downloads and deletes. */
    val modelList: StateFlow<List<ModelInfo>>

    /** Downloads the model with this id from its own address. An unknown id does nothing. */
    fun downloadModel(id: String)

    /** Unpacks an archive (tar.bz2) the user already has, given as a content or file URI, into the model with this id. An unknown id does nothing. */
    fun importModel(id: String, archiveUri: String)

    /** Stops the download of the model with this id, if it is the one downloading. */
    fun cancelModelDownload(id: String)

    /** Deletes the model with this id from the phone. The notes stay. */
    fun deleteModel(id: String)

    /**
     * Makes this model the one that reads new notes. It also becomes the model of [modelState]. An unknown id does
     * nothing. A model that is not on the phone can be made active: notes then wait until it is downloaded, or until
     * another model is on the phone. While the active model is not on the phone, a model that is takes over by itself
     * after its download and when a note waits; a model that is on the phone is never switched away from.
     */
    fun setActiveModel(id: String)

    /** Sets the audio limits. A null value means no limit. Audio past a limit is deleted, oldest first. [maxAgeMonths] is at least 1. */
    fun setAudioLimits(maxBytes: Long?, maxAgeMonths: Int?)

    /** The total size in bytes of the kept audio files, the size the audio limit counts. It follows every change. */
    fun keptAudioBytes(): Flow<Long>

    /** When true, the audio file of a note is deleted once the note is transcribed. The note then shows its audio is gone. */
    fun setKeepNoAudio(keepNoAudio: Boolean)

    // Note limits

    /**
     * Sets the note limits. A note older than [maxAgeMonths] months is deleted, and while all notes together take more
     * than [maxBytes] the oldest go first. A note goes as with [delete]: its audio and added parts go with it. A
     * null value means no limit, and both are off unless the user sets them. A note is never deleted while it is
     * recorded, waits for or is in its reading, has an added part that is not done, or ended less
     * than a minute ago. [maxAgeMonths] is at least 1.
     */
    fun setNoteLimits(maxBytes: Long?, maxAgeMonths: Int?)

    /**
     * The size in bytes of all notes in the database, the size the note size limit counts: their text and data, not
     * their audio. It follows every change.
     */
    fun noteBytes(): Flow<Long>

    /** How many notes [setNoteLimits] with these limits would delete now. */
    suspend fun notesOverLimits(maxBytes: Long?, maxAgeMonths: Int?): Int

    /** Turns the live words on or off. Off, the preview shows words only after a pause. */
    fun setLiveWords(on: Boolean)

    /**
     * Sets the language the speech model is told to read, as a code such as `nl`, or null for the phone's language. It
     * counts for the notes started after the change; a note that is being read keeps its language. It matters only for a
     * model with [ModelInfo.takesLanguage]; a code the active model does not read counts as null.
     */
    fun setSpeechLanguage(code: String?)

    // Recording more into a note

    /**
     * Starts a recording whose text is added to the end of note [noteId], after a paragraph break, instead of making a
     * new note. Stop it with [stop]: there is no speaker step for it. Its audio stays a file of its own,
     * listed in [Note.parts], so the note plays and exports every part in order. Only a note that is done can take more;
     * for any other note, or one that is itself an added part, the recording does not start.
     */
    fun startAppend(noteId: String): StartResult

    companion object {
        /** 10 GB, a gigabyte being 1,000,000,000 bytes as the phone shows it. */
        const val DEFAULT_MAX_AUDIO_BYTES = 10_000_000_000L
        const val DEFAULT_MAX_AUDIO_AGE_MONTHS = 6

        /** The [liveTentative] of an implementation without live words. */
        val NO_WORDS: StateFlow<String> = MutableStateFlow("")

        /** The [liveText] of an implementation without live lines. */
        val NO_LIVE_TEXT: StateFlow<LiveText> = MutableStateFlow(LiveText())

        /** The [speakerModelState] of an implementation without meeting mode. */
        val NO_SPEAKER_MODELS: StateFlow<ModelState> = MutableStateFlow(ModelState.Missing)

        /** The id of Parakeet TDT 0.6B v3, the model every install starts with. Also the name of its folder. */
        const val DEFAULT_MODEL_ID = "parakeet-tdt-0.6b-v3-int8"

        const val DEFAULT_MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"

        fun get(context: Context): Elegast = Engine.get(context.applicationContext)
    }
}

/** What kind of note a recording is: a [NOTE], or a [MEETING] that is split by speaker after it is read. */
enum class NoteMode(val id: String) {
    NOTE("note"),
    MEETING("meeting");

    companion object {
        fun fromId(id: String): NoteMode = entries.firstOrNull { it.id == id } ?: NOTE
    }
}

enum class NoteStatus { RECORDING, PENDING, TRANSCRIBING, DONE, FAILED }

enum class StartResult {
    STARTED,
    NEEDS_MICROPHONE_PERMISSION,
    ALREADY_RECORDING,
    NOT_ALLOWED,

    /** Too little free storage to record safely. Deleting or exporting notes still works. */
    STORAGE_FULL,
}

sealed interface RecordingState {
    data object Idle : RecordingState
    data object Starting : RecordingState
    /** [appendTo] is the note this recording is added to, see [Elegast.startAppend], or null for a new note. */
    data class Recording(val noteId: String, val startedAtMillis: Long, val mode: NoteMode, val appendTo: String? = null) : RecordingState
}

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val bytesDone: Long, val bytesTotal: Long) : ModelState
    data class Unpacking(val bytesDone: Long, val bytesTotal: Long) : ModelState
    data class Ready(val sizeBytes: Long) : ModelState
    /** [message] is the raw English text for the log, never shown: screens show [reason]. */
    data class Failed(val message: String, val reason: FailureReason = FailureReason.UNKNOWN) : ModelState

    /** True while a download or an unpack runs. */
    val isBusy: Boolean get() = this is Downloading || this is Unpacking
}

data class Settings(
    /** The address the active model is downloaded from: its own address unless one was typed. */
    val modelUrl: String = Elegast.DEFAULT_MODEL_URL,
    /** The id of the model that reads new notes. */
    val activeModelId: String = Elegast.DEFAULT_MODEL_ID,
    /** Null means no limit. */
    val maxAudioBytes: Long? = Elegast.DEFAULT_MAX_AUDIO_BYTES,
    /** Null means no limit. */
    val maxAudioAgeMonths: Int? = Elegast.DEFAULT_MAX_AUDIO_AGE_MONTHS,
    /** Delete the audio of every note as soon as it is transcribed. */
    val keepNoAudio: Boolean = false,
    /** Show words while the speaker talks, by re-reading the last seconds. Off, they show only after a pause. */
    val liveWords: Boolean = true,
    /** The language code the speech model is told to read, or null for the phone's language. */
    val speechLanguage: String? = null,
    /** The most all notes together may take, see [Elegast.setNoteLimits]. Null, the default, means no limit. */
    val maxNoteBytes: Long? = null,
    /** How many months a note is kept, see [Elegast.setNoteLimits]. Null, the default, means no limit. */
    val maxNoteAgeMonths: Int? = null,
)

/** One model the app can use. */
data class ModelInfo(
    val id: String,
    val name: String,
    /** Language codes the model reads. */
    val languages: List<String>,
    /** The size of the download in bytes. */
    val archiveBytes: Long,
    val state: ModelState,
    /** True for the model that reads new notes. */
    val active: Boolean,
    /** One line about the model. */
    val description: String = "",
    /** The https address of the archive the download starts from. */
    val url: String = "",
    /** True when the model can be told its language, so [Settings.speechLanguage] counts for it. False when it finds the language itself. */
    val takesLanguage: Boolean = false,
)

/**
 * A range of days, both ends inclusive and optional, modes and languages. A note matches when it is of any of the modes
 * and is in any of the languages; an empty set means no narrowing. The day of a note is its
 * date in the time zone it was made in, the date the screens show.
 */
data class NoteFilter(
    val fromDate: LocalDate? = null,
    val toDate: LocalDate? = null,
    val modes: Set<NoteMode> = emptySet(),
    /** Language codes such as `en`. */
    val languages: Set<String> = emptySet(),
)

data class NoteSummary(
    val id: String,
    /** The first words of the note. Empty while it has no words, also when no speech was heard: a screen shows its own text, in its language. */
    val title: String,
    val createdAtMillis: Long,
    val utcOffsetSeconds: Int,
    val durationMs: Long,
    val mode: NoteMode,
    val language: String?,
    val status: NoteStatus,
    /** The raw English text of what went wrong, for the log. Screens show [errorReason]. */
    val error: String?,
    /** True when the audio file was deleted to keep within the audio limits. */
    val audioRemoved: Boolean = false,
    /** The absolute path of the kept audio file, or null when there is none (not saved yet, or deleted, see [audioRemoved]). */
    val audioPath: String? = null,
    /** Why the note failed or lacks speaker labels: null when [error] is null, [FailureReason.UNKNOWN] for an error saved without a code. */
    val errorReason: FailureReason? = null,
    /** The number the text of [errorReason] names, such as how many times the transcription stopped the app. 0 for none. */
    val errorCount: Int = 0,
    /** The length of the note with every recording added to it. */
    val totalDurationMs: Long = durationMs,
)

/**
 * One paragraph of a transcript: one train of thought that starts at [startMs]. A silence under about 0.8 seconds
 * (a breath) never starts the next one, a silence of 1.5 seconds starts it when the sentence before it is finished
 * (. ? !), and a silence of 3 seconds always does. The values are in `Splitting`.
 */
data class Segment(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val speaker: String?,
    val text: String,
    /**
     * The paragraph as lines, each with its own time. One line with the whole text when the word times are not known,
     * such as after a hand edit that changed the number of words.
     */
    val lines: List<TextLine> = listOf(TextLine(startMs, text)),
) {
    /** The number of a speaker the core named "Speaker N", so the screen can write the name in its own language. Null for another name. */
    val speakerNumber: Int? get() = speaker?.removePrefix("Speaker ")?.takeIf { it != speaker }?.toIntOrNull()
}

/**
 * One line of text: a sentence or a short group of words, cut by the pauses and by . ? ! only, so it works the same for
 * every speech model. [startMs] is when its first word starts, counted from the start of the note. In the live text the
 * last line may end in [tentative] words that the next reading can still change; they are not part of [text].
 */
data class TextLine(val startMs: Long, val text: String, val tentative: String = "")

/**
 * The live lines of one recording: note [noteId] of [mode], started at [startedAtMillis] on the wall clock, so a screen
 * can tell how old each line is from its [TextLine.startMs]. Empty before the first recording.
 */
data class LiveText(
    val noteId: String? = null,
    val mode: NoteMode = NoteMode.NOTE,
    val startedAtMillis: Long = 0,
    val lines: List<TextLine> = emptyList(),
)

data class Note(
    val summary: NoteSummary,
    val segments: List<Segment>,
    /** The recordings added later with [Elegast.startAppend], oldest first. Their text is in [segments] once read. */
    val parts: List<NotePart> = emptyList(),
) {
    /** The kept audio files of the note and its parts, in the order they were recorded. */
    val audioPaths: List<String> get() = listOfNotNull(summary.audioPath?.takeIf { !summary.audioRemoved }) + parts.mapNotNull { it.audioPath }

    /**
     * The note and each added part in the order they were recorded, each with its kept file or null when it has none, and
     * its length. The times of [segments] count over all of them, one without audio included, so a player keeps its place.
     */
    val audioTrack: List<AudioSlot>
        get() = listOf(AudioSlot(summary.audioPath?.takeIf { !summary.audioRemoved }, summary.durationMs)) + parts.map { AudioSlot(it.audioPath, it.durationMs) }

    /** The length of the note with every added part. */
    val totalDurationMs: Long get() = summary.durationMs + parts.sumOf { it.durationMs }

    /** True while an added part is recorded or waits for its text. */
    val adding: Boolean get() = parts.any { it.status in ADDING }

    private companion object {
        val ADDING = setOf(NoteStatus.RECORDING, NoteStatus.PENDING, NoteStatus.TRANSCRIBING)
    }
}

/**
 * One recording added to a note. While it waits its text is not in the note yet. A [NoteStatus.FAILED] part keeps its
 * audio and says why in [error]: [Elegast.retry] with its [id] reads it again.
 */
data class NotePart(
    val id: String,
    val status: NoteStatus,
    val error: String?,
    val durationMs: Long,
    /** The kept audio file, or null while it is not written yet or after it was deleted. */
    val audioPath: String?,
    /** Why the part failed, see [NoteSummary.errorReason]. */
    val errorReason: FailureReason? = null,
    /** See [NoteSummary.errorCount]. */
    val errorCount: Int = 0,
)

/** One recording of a note in [Note.audioTrack]: its kept audio file, or null when it has none, and its length. */
data class AudioSlot(val path: String?, val durationMs: Long)

/** Which notes an export takes. */
sealed interface ExportSelection {
    /** The notes with these ids. One id exports one note. */
    data class Notes(val ids: List<String>) : ExportSelection

    /** The notes the list would show for this [query] and [filter]: a date range, a mode and a language. */
    data class Matching(val filter: NoteFilter, val query: String = "") : ExportSelection

    data object Everything : ExportSelection
}

/** What an export contains. At least one of the two must be on. */
data class ExportOptions(
    val markdown: Boolean = true,
    /** The audio files that are still kept. A note whose audio was deleted has none. */
    val audio: Boolean = false,
)

/**
 * A file ready to share. [uri] is a content URI, null when nothing could be written, see [errors]. With a file, [errors]
 * says what the user should know about it, such as notes that are not transcribed yet.
 */
data class ShareExport(
    val uri: String?,
    val mimeType: String,
    val fileName: String,
    val errors: List<String>,
    /** The same things as [errors], with a code each for the screen to translate. */
    val problems: List<ShareProblem> = emptyList(),
)

/** One thing the user should know about an export file. [text] is the raw English text, [count] the notes it is about. */
data class ShareProblem(val reason: FailureReason, val count: Int, val text: String)

/**
 * Why something failed, as a code the screens translate. Everything that shows a failure carries one next to its raw
 * English text, which is for the log only. [UNKNOWN] is any cause the core cannot tell apart, and what an error saved
 * by an older build reads as.
 */
enum class FailureReason {
    UNKNOWN,

    /** A download could not reach the server. */
    NO_NETWORK,

    /** The server answered, but not with the file. */
    SERVER_ERROR,
    NO_SPACE,

    /** A download or an archive is larger than it should be. */
    TOO_LARGE,

    /** A download is incomplete or is not the file it should be. */
    BAD_DOWNLOAD,

    /** A model file could not be unpacked or put in place. */
    CANNOT_INSTALL,

    /** The speech model is not on the phone. */
    MODEL_MISSING,
    RECORDING_STOPPED,
    RECORDING_NOT_STARTED,

    /** The audio of a note to read is gone. */
    AUDIO_MISSING,

    /** The note was read, but its text has no speaker labels. */
    NO_SPEAKER_LABELS,

    /** The transcription stopped the app several times, see [NoteSummary.errorCount]. */
    TRANSCRIPTION_CRASHED,

    /** A database write failed. */
    SAVE_FAILED,
    EXPORT_NO_NOTES,
    EXPORT_NOTHING_CHOSEN,
    EXPORT_NO_AUDIO,

    /** Notes the export marks as not transcribed, see [ShareProblem.count]. */
    EXPORT_NOT_TRANSCRIBED,

    /** Notes with no audio file left, see [ShareProblem.count]. */
    EXPORT_AUDIO_MISSING,

    /** Audio files left out of an export for want of free space, see [ShareProblem.count]. */
    EXPORT_AUDIO_NO_SPACE,
}
