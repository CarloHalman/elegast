package nl.elegast.core.internal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.io.File
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.elegast.core.FailureReason
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import nl.elegast.core.TAG_CLIP_MAX_MS
import nl.elegast.core.TagClipResult

/**
 * The recording lock, first in the lock order, and the note being recorded under it. The recorder and the queue share
 * it, so each can be built without the other.
 */
internal class RecordLock {
    @PublishedApi
    internal val mutex = Mutex()

    /** The note being recorded, if any. Read and changed with the lock held. */
    var activeId: String? = null

    /** Runs [block] with the lock held, giving it the id of the note being recorded, if any. */
    suspend inline fun <T> holding(block: (activeId: String?) -> T): T = mutex.withLock { block(activeId) }
}

/**
 * Starts and stops the recording of a note and the short spoken clip of tag words. [recordLock] guards the recorder and
 * the note it records.
 */
internal class Recorder(
    private val context: Context,
    private val recordLock: RecordLock,
    private val scope: CoroutineScope,
    private val pipeline: NotePipeline,
    private val speech: SpeechEngine,
    private val live: LiveTranscript,
    private val tagStep: TagStep,
    private val queue: QueueRunner,
) {
    private val clipFile = File(context.cacheDir, "tag-clip.pcm")
    private var clipRecorder: PcmRecorder? = null
    private var recorder: PcmRecorder? = null

    /** The mode of the recording that is starting. Set with this object locked, before the service begins it. */
    @Volatile
    private var startingMode = NoteMode.QUICK

    /** The note the starting recording is added to, or null for a new note. Set with [startingMode]. */
    @Volatile
    private var startingAppendTo: String? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var tagAfterStop = false

    private val mutableLevel = MutableStateFlow(0f)
    val level: StateFlow<Float> = mutableLevel

    private val mutableState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = mutableState

    init {
        // A voice clip an earlier process left behind holds speech.
        clipFile.delete()
    }

    private fun hasMicrophone() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts a recording of [mode], or one added to note [appendTo]: such a part is kept as a quick note, so it never
     * gets a tag step or speakers, and its text goes to that note once read.
     */
    fun start(mode: NoteMode, appendTo: String? = null): StartResult {
        if (!hasMicrophone()) return StartResult.NEEDS_MICROPHONE_PERMISSION
        // Below this the recording, its kept audio and the database writes may not fit.
        if (context.filesDir.usableSpace < MIN_FREE_BYTES) return StartResult.STORAGE_FULL
        val clip = synchronized(this) {
            if (mutableState.value != RecordingState.Idle) return StartResult.ALREADY_RECORDING
            mutableState.value = RecordingState.Starting
            startingMode = if (appendTo != null) NoteMode.QUICK else mode
            startingAppendTo = appendTo
            queue.resume()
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
            // The model loads while the recording starts, so the first live words do not wait for it. The recording never
            // waits for the model, and a start that fails lets it go again (releaseAfterFailedStart).
            scope.launch { speech.warmUp { mutableState.value != RecordingState.Idle } }
            StartResult.STARTED
        } catch (e: Exception) {
            mutableState.value = RecordingState.Idle
            StartResult.NOT_ALLOWED
        }
    }

    /** Called by the service when Android refuses it the microphone: the recording cannot start. */
    fun cancelStart() {
        synchronized(this) {
            if (mutableState.value != RecordingState.Starting) return
            mutableState.value = RecordingState.Idle
        }
        releaseAfterFailedStart()
    }

    /** Lets go of the model the start loaded ahead, as no queue run follows a recording that never started. */
    private fun releaseAfterFailedStart() = queue.releaseWhenIdle()

    /**
     * Called by the service once it is in the foreground. When the microphone or the storage fails during the recording,
     * the recording stops by itself, so what was recorded is saved and the screen no longer says it is recording.
     */
    fun begin() {
        scope.launch {
            var stopNow = false
            recordLock.holding {
                if (recorder != null) return@holding
                val id = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val mode = startingMode
                val appendTo = startingAppendTo
                val pcm = try {
                    // A note that cannot take more, such as one deleted meanwhile, gets nothing: the recording does not start.
                    if (appendTo != null && !pipeline.canAppendTo(appendTo)) throw IllegalStateException("The note cannot take more")
                    pipeline.startNote(id, now, TimeZone.getDefault().getOffset(now) / 1000, mode, appendTo)
                } catch (e: Exception) {
                    mutableState.value = RecordingState.Idle
                    releaseAfterFailedStart()
                    return@holding
                }
                val preview = live.start()
                val newRecorder = PcmRecorder(
                    pcm,
                    onFailure = { scope.launch { finish(onlyId = id) } },
                    onBlock = { samples, n ->
                        mutableLevel.value = SoundLevel.of(samples, n)
                        preview.offer(samples, n)
                    },
                )
                try {
                    newRecorder.start()
                } catch (e: Throwable) {
                    live.cancel()
                    pcm.delete()
                    // Idle first: a failing database write must not leave the screen saying it is starting.
                    mutableState.value = RecordingState.Idle
                    releaseAfterFailedStart()
                    pipeline.markFailed(id, Failures.reasonOf(e, FailureReason.RECORDING_NOT_STARTED), e.message ?: "The recording could not start")
                    return@holding
                }
                recorder = newRecorder
                recordLock.activeId = id
                synchronized(this@Recorder) {
                    mutableState.value = RecordingState.Recording(id, now, mode, appendTo)
                    stopNow = stopRequested
                }
            }
            if (stopNow) stop(withTagStep = false)
        }
    }

    fun stop(withTagStep: Boolean) {
        synchronized(this) {
            if (withTagStep) tagAfterStop = true
            if (mutableState.value == RecordingState.Starting) {
                stopRequested = true
                return
            }
        }
        scope.launch { finish() }
    }

    /** Stops the recording, or only the recording of note [onlyId] when given. */
    private suspend fun finish(onlyId: String? = null) {
        var saved = true
        recordLock.holding { activeId ->
            val active = recorder ?: return
            val id = activeId ?: return
            if (onlyId != null && onlyId != id) return
            recorder = null
            recordLock.activeId = null
            val withTags = tagAfterStop && startingMode.asksForTags
            tagAfterStop = false
            try {
                withContext(Dispatchers.IO) { active.stop() }
                if (pipeline.finishRecording(id, active.failure) && withTags) tagStep.open(id)
            } catch (e: Exception) {
                // The row stays in the recording state with its file, and the next queue run puts it back.
                saved = false
            } finally {
                // Every block is in the preview now: it reads the words said last and then ends by itself.
                live.stop()
                mutableLevel.value = 0f
                mutableState.value = RecordingState.Idle
            }
        }
        if (saved) queue.kick() else queue.kickAfterFailedStop()
    }

    fun startTagClip(): StartResult {
        if (!hasMicrophone()) return StartResult.NEEDS_MICROPHONE_PERMISSION
        synchronized(this) {
            if (mutableState.value != RecordingState.Idle || clipRecorder != null) return StartResult.ALREADY_RECORDING
            val recorder = PcmRecorder(clipFile, maxSamples = TAG_CLIP_MAX_MS * AudioConfig.SAMPLE_RATE / 1000)
            return try {
                recorder.start()
                clipRecorder = recorder
                StartResult.STARTED
            } catch (e: Throwable) {
                StartResult.NOT_ALLOWED
            }
        }
    }

    suspend fun finishTagClip(): TagClipResult {
        val recorder = synchronized(this) { clipRecorder.also { clipRecorder = null } } ?: return TagClipResult(emptyList())
        return readTagClip(clipFile, speech, recorder::stop, queue::releaseWhenIdle)
    }

    fun cancelTagClip() {
        val recorder = synchronized(this) { clipRecorder.also { clipRecorder = null } } ?: return
        scope.launch(Dispatchers.IO) {
            recorder.stop()
            clipFile.delete()
        }
    }

    private companion object {
        /** About 25 minutes of raw recording. */
        const val MIN_FREE_BYTES = 50L * 1024 * 1024
    }
}

private const val CLIP_MIN_SAMPLES = AudioConfig.SAMPLE_RATE / 4

/**
 * Stops the spoken tag clip with [stopClip], reads [clipFile] and gives its words. The file is deleted and
 * [releaseEngine] runs in every case, also when the caller is cancelled while the clip stops.
 */
internal suspend fun readTagClip(clipFile: File, speech: SpeechEngine, stopClip: () -> Long, releaseEngine: () -> Unit): TagClipResult {
    try {
        val samples = withContext(Dispatchers.IO) { stopClip() }
        if (samples < CLIP_MIN_SAMPLES) return TagClipResult(emptyList())
        if (!speech.ready()) return TagClipResult(emptyList(), "The transcription model is not on this phone yet", FailureReason.MODEL_MISSING)
        val result = speech.transcribe(clipFile)
        return TagClipResult(Tags.spokenWords(result.words.joinToString(" ") { it.text }))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        return TagClipResult(emptyList(), Failures.rawOf(e), Failures.reasonOf(e))
    } finally {
        clipFile.delete()
        releaseEngine()
    }
}
