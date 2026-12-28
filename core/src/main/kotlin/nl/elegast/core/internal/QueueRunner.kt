package nl.elegast.core.internal

import android.util.Log
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode

/**
 * Encodes and transcribes the waiting notes, after putting back in order what an earlier process left behind, and then
 * applies the note and audio limits. [queueLock] is first in the lock order: [recordLock] and the speech engine's model
 * lock come after it, and nothing that holds one of those waits for it. It is held while notes are read, [recordLock] only
 * while rows are put back. The retention lock of the limits is taken with no other lock held and comes before [recordLock]:
 * nothing that holds the recording lock or the queue lock waits for it.
 */
internal class QueueRunner(
    /** Puts the app in the foreground for the reading. False when Android refuses it. */
    private val ensureRunning: () -> Boolean,
    private val recordLock: RecordLock,
    private val scope: CoroutineScope,
    private val pipeline: NotePipeline,
    private val speech: SpeechEngine,
    private val settings: SettingsStore,
    private val live: LiveTranscript,
    private val speakerModels: SpeakerModels,
    private val diarizer: Diarizer,
    /** Called when a note waits and the model cannot read: it may make a model that is on the phone active. */
    private val pickModel: () -> Unit = {},
    /** Called with the ids the note limits deleted, for what follows a delete by hand. */
    private val afterNotesDeleted: suspend (List<String>) -> Unit = {},
) {
    private val queueLock = Mutex()
    private val retentionLock = Mutex()

    /** True once the notes an earlier process left behind are put back in order. Changed with the queue lock held. */
    @Volatile
    private var recovered = false

    /**
     * True after a failed queue run or stop, which may have left rows of this process stuck as recording or transcribing.
     * The next run puts them back.
     */
    @Volatile
    private var stuckRows = false

    private val mutablePaused = MutableStateFlow(false)

    /**
     * True once Android ended the time for background work (the data sync limit of Android 15) or refused the foreground,
     * as it does when the process starts in the background. The note being read goes back to the queue and the queue waits
     * until a screen of the app becomes visible or the user starts something: a recording, a retry or a model download.
     */
    val paused: StateFlow<Boolean> = mutablePaused

    fun pause() {
        mutablePaused.value = true
    }

    fun resume() {
        mutablePaused.value = false
    }

    /** Lifts a pause and runs the queue. Does nothing when the queue is not paused. */
    fun goOnIfPaused() {
        if (mutablePaused.compareAndSet(expect = true, update = false)) kick()
    }

    fun kick() {
        scope.launch { run() }
    }

    /** Kicks the queue after a stop that could not save its note, so the next run puts the row back. */
    fun kickAfterFailedStop() {
        stuckRows = true
        kick()
    }

    /**
     * Runs once per process, before the first queue run, and again after a failure left rows stuck. Call it with the
     * queue lock held, so no transcription of this process is mistaken for a dead or stuck one. It holds the recording
     * lock, so a recording that starts meanwhile is either not there yet or known as the active one.
     */
    private suspend fun recoverAfterRestart() = recordLock.holding { activeId ->
        // Cleared first: a failure that comes in meanwhile sets it again for the next run.
        stuckRows = false
        if (!recovered) {
            pipeline.recover(activeId)
            recovered = true
        } else {
            pipeline.putBackStuck(activeId)
        }
    }

    /**
     * Recovers once, then encodes and transcribes the waiting notes. A failure, such as a full storage, is logged and
     * the whole run, recovery or the putting back of stuck rows included, is tried again at the next kick: a stop,
     * retry, delete, model download or start.
     */
    private suspend fun run() {
        try {
            queueLock.withLock {
                if (!recovered || stuckRows) recoverAfterRestart()
                try {
                    if (!speech.ready() && pipeline.nextPending() != null) pickModel()
                    if (!paused.value && (pipeline.needsEncoding() || (speech.ready() && pipeline.nextPending() != null))) {
                        // Without the foreground the process may be killed while it reads, and two kills mark a healthy
                        // note failed. So the queue pauses as when the service is refused the foreground.
                        if (!ensureRunning()) pause()
                    }
                    // The next note is read while the waiting audio is encoded, a note stopped meanwhile included, so its text
                    // does not wait for the encoding. Its raw recording goes only once both are saved (dropRawRecording).
                    do {
                        val more = readWhileEncoding({ pipeline.encodeAll() }) { readNext() }
                    } while (more)
                } finally {
                    // A running live transcript keeps the model; the queue run after the recording stops releases it.
                    if (!live.running) speech.release()
                }
            }
            cleanup()
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranscriptionStopped) {
            Log.d(LOG_TAG, "The note waits in the queue for the model.", e)
        } catch (e: Exception) {
            stuckRows = true
            Log.w(LOG_TAG, "The queue stopped and runs again at the next kick", e)
        }
    }

    /** Reads the next waiting note, or gives false when there is none to read now. Runs with the queue lock held. */
    private suspend fun readNext(): Boolean {
        if (!speech.ready() || paused.value) return false
        val note = pipeline.nextPending() ?: return false
        val meeting = note.mode == NoteMode.MEETING.id
        // A meeting waits for the speaker models, and the next kick reads it once they are there or failed.
        if (meeting && speakerModels.state.value is ModelState.Missing) speakerModels.download()
        if (meeting && speakerModels.busy) return false
        val speakers: (suspend (File) -> List<SpeakerTurn>)? = if (meeting) diarizer::diarizeFile else null
        pipeline.transcribe(note, settings.value.keepNoAudio, speakers) { pcm ->
            speech.transcribe(pcm) { if (paused.value) throw TranscriptionStopped("Android paused the background work") }
        }
        return true
    }

    /** Lets go of the model once nothing reads with it, such as after a live preview. */
    fun releaseWhenIdle() {
        scope.launch { queueLock.withLock { if (!live.running) speech.release() } }
    }

    fun retry(id: String) {
        resume()
        scope.launch {
            if (pipeline.retry(id)) kick()
        }
    }

    /**
     * Applies the storage limits. The note limits come first and delete whole notes, see [NotePipeline.cleanupNotes].
     * Then the audio limits delete the oldest audio files until they hold, or all of them when no audio is kept; those
     * notes keep their text.
     */
    suspend fun cleanup() = retentionLock.withLock {
        val limits = settings.value
        cleanupNotes(limits.maxNoteBytes, limits.maxNoteAgeMonths)
        pipeline.cleanupAudio(limits.maxAudioBytes, limits.maxAudioAgeMonths, limits.keepNoAudio)
    }

    /**
     * Deletes the notes over the note limits. It waits for the first recovery, as until then a row may still miss its
     * parts or its state; the queue run after the recovery applies the limits. The recording lock is held, so no
     * recording or added part starts meanwhile.
     */
    private suspend fun cleanupNotes(maxBytes: Long?, maxAgeMonths: Int?) {
        if (maxBytes == null && maxAgeMonths == null) return
        // Read under the recording lock, which the recovery holds when it sets it.
        val gone = recordLock.holding { activeId ->
            if (recovered) pipeline.cleanupNotes(maxBytes, maxAgeMonths, activeId) else emptyList()
        }
        if (gone.isNotEmpty()) afterNotesDeleted(gone)
    }
}

/**
 * Runs [read] while [encode] runs beside it, and gives what [read] gives. A failure of the encoding, such as a database
 * write on a full storage, is logged and never stops the reading: the audio is encoded at a later run, and the raw
 * recording stays until both the text and the kept audio are saved. A reading that stops lets the encoding finish, so no
 * audio file is left half way.
 */
internal suspend fun <T> readWhileEncoding(encode: suspend () -> Unit, read: suspend () -> T): T = coroutineScope {
    val encoding = async {
        try {
            encode()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "The audio could not be encoded and is tried again at the next run; the reading goes on", e)
        }
    }
    try {
        read()
    } finally {
        withContext(NonCancellable) { encoding.join() }
    }
}
