package nl.elegast.core.internal

import android.util.Log
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A piece of speech the voice detector closed: where it starts in the recording, in samples, and its samples. */
internal class Speech(val startSample: Long, val samples: FloatArray) {
    val startMs: Long get() = AudioFiles.durationMs(startSample)
    val endMs: Long get() = startMs + AudioFiles.durationMs(samples.size.toLong())
}

/** A voice detector: it takes windows of [WINDOW] samples and hands out each piece of speech once it is closed. */
internal interface SpeechCutter : Closeable {
    fun accept(window: FloatArray)

    fun next(): Speech?

    /** Closes the piece of speech still open at the end of a file. */
    fun flush()

    companion object {
        /** The voice detector needs exactly this many samples at a time: larger blocks make it miss pauses. */
        const val WINDOW = 512
    }
}

/**
 * The words of the running recording, shown while it records. It is a preview only: the saved note never reads it, its
 * transcript comes from the recorded file as before. Each piece of speech the voice detector closes is read with
 * [read] and added. When the detector or the reading fails, or the reading falls so far behind that [bufferBlocks]
 * blocks wait, the preview stops for this recording and the recording goes on. [read] returns null when it cannot read
 * now, for example while no model is there.
 */
internal class LiveTranscript(
    private val scope: CoroutineScope,
    private val newCutter: () -> SpeechCutter,
    private val read: suspend (Speech) -> String?,
    private val bufferBlocks: Int = BUFFER_BLOCKS,
) {
    private val mutableText = MutableStateFlow("")
    val text: StateFlow<String> = mutableText

    /** Guarded by this. */
    private var current: Session? = null

    /** True between [start] and [stop]. */
    val running: Boolean get() = synchronized(this) { current != null }

    /** Clears the text and starts the preview of a new recording. The recorder hands its blocks to the session. */
    fun start(): Session = synchronized(this) {
        current?.close()
        mutableText.value = ""
        Session().also {
            current = it
            it.launch()
        }
    }

    /** Ends the preview at once, also a reading that is still running. The text stays until the next [start]. */
    fun stop() = synchronized(this) {
        current?.close()
        current = null
    }

    inner class Session internal constructor() {
        private val blocks = Channel<FloatArray>(bufferBlocks)
        private var job: Job? = null

        /** Guarded by the [LiveTranscript]: a session that is closed adds nothing, also not a reading that ends late. */
        private var open = true
        private var lastEndMs = 0L

        /** Called on the recorder thread with each block once it is in the file. Never waits: a full buffer ends the preview. */
        fun offer(samples: ShortArray, n: Int) {
            val floats = FloatArray(n) { samples[it] / 32768f }
            if (blocks.trySend(floats).isFailure) blocks.close()
        }

        internal fun launch() {
            job = scope.launch { run() }
        }

        private suspend fun run() {
            var cutter: SpeechCutter? = null
            try {
                val detector = newCutter().also { cutter = it }
                val window = FloatArray(SpeechCutter.WINDOW)
                var filled = 0
                for (block in blocks) {
                    var i = 0
                    while (i < block.size) {
                        val take = minOf(window.size - filled, block.size - i)
                        block.copyInto(window, filled, i, i + take)
                        filled += take
                        i += take
                        if (filled < window.size) continue
                        filled = 0
                        detector.accept(window)
                        while (true) {
                            val speech = detector.next() ?: break
                            read(speech)?.let { add(speech, it) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.d(LOG_TAG, "The preview ends here. The recording and its note never depend on it.", e)
            } finally {
                blocks.cancel()
                try {
                    cutter?.close()
                } catch (e: Throwable) {
                    Log.d(LOG_TAG, "The preview is over; a failing close cannot touch the recording or its note.", e)
                }
            }
        }

        private fun add(speech: Speech, words: String) {
            val clean = words.trim()
            if (clean.isEmpty()) return
            synchronized(this@LiveTranscript) {
                if (!open) return
                mutableText.value = join(mutableText.value, lastEndMs, speech.startMs, clean)
                lastEndMs = speech.endMs
            }
        }

        /** Called with the [LiveTranscript] locked. */
        internal fun close() {
            open = false
            blocks.cancel()
            job?.cancel()
        }
    }

    companion object {
        /** 30 seconds of 50 ms blocks, about 2 MB. */
        const val BUFFER_BLOCKS = 600

        /** Adds [words] to [text]: a pause that [Splitting.startsParagraph] accepts starts a new paragraph, as in the saved note. */
        fun join(text: String, previousEndMs: Long, startMs: Long, words: String): String = when {
            text.isEmpty() -> words
            Splitting.startsParagraph(startMs - previousEndMs, text) -> "$text\n\n$words"
            else -> "$text $words"
        }
    }
}
