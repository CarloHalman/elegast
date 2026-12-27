package nl.elegast.core.internal

import android.util.Log
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import nl.elegast.core.LiveText
import nl.elegast.core.NoteMode
import nl.elegast.core.TextLine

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

    /** Where the piece of speech that is open now starts, in samples, or null when none is open. */
    val openStartSample: Long? get() = null

    /** Where the newest audio of the open piece ends, in samples, or null when none is open. */
    val openEndSample: Long? get() = null

    /**
     * The audio of the open piece from the block that holds [fromSample] to the newest block, without closing it, or null
     * when none is open. The live words re-read this tail.
     */
    fun peekOpen(fromSample: Long): Speech? = null

    companion object {
        /** The voice detector needs exactly this many samples at a time: larger blocks make it miss pauses. */
        const val WINDOW = 512
    }
}

/**
 * The words of the running recording, shown while it records. It is a preview only: the saved note never reads it, its
 * transcript comes from the recorded file as before. A [LiveReader] reads the speech as it comes: while a piece of speech is
 * open it re-reads the newest seconds and shows the words, the ones that are settled in [text] and the ones that may still
 * change also in [tentative]; when the voice detector closes a piece, [read] reads what is left of it. When the detector or
 * the reading fails, or the reading falls so far behind that [bufferBlocks] blocks wait, the preview stops for this recording
 * and the recording goes on. [read] and [readTail] return null when they cannot read now, for example while no model is
 * there. [liveWords] says whether the re-reading is on; when it is off, the preview reads at pauses only.
 *
 * At [stop] the words said last are still open speech: the session reads that tail one last time and shows it, so the
 * screen ends with the same last words as the note. That read is one piece of at most [LiveTuning.tailMaxMs] plus context,
 * and the session ends after [finishMs] whatever it is doing, so it never holds up the reading of the note for long.
 * [onIdle] is called once a stopped session has ended, so the model can be let go.
 */
internal class LiveTranscript(
    private val scope: CoroutineScope,
    private val newCutter: () -> SpeechCutter,
    private val read: suspend (Speech) -> List<Word>?,
    private val readTail: suspend (Speech) -> List<Word>? = read,
    private val bufferBlocks: Int = BUFFER_BLOCKS,
    private val tuning: LiveTuning = LiveTuning.DEFAULT,
    private val liveWords: () -> Boolean = { true },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val finishMs: Long = FINISH_MS,
    private val onIdle: () -> Unit = {},
) {
    private val mutableText = MutableStateFlow("")

    /** All the words so far: the settled ones, then the tentative ones. */
    val text: StateFlow<String> = mutableText

    private val mutableTentative = MutableStateFlow("")

    /** The words at the end of [text] that the next reading may still change, or empty. */
    val tentative: StateFlow<String> = mutableTentative

    private val mutableLines = MutableStateFlow(LiveText())

    /** The same words as lines with their times, see [LineRule]. */
    val lines: StateFlow<LiveText> = mutableLines

    /** Guarded by this. */
    private var current: Session? = null

    /** True from [start] until the session ended after [stop], or until [cancel]. */
    val running: Boolean get() = synchronized(this) { current != null }

    /**
     * Clears the text and starts the preview of a new recording, note [noteId] of [mode] started at [startedAtMillis] on
     * the wall clock. The recorder hands its blocks to the session.
     */
    fun start(noteId: String? = null, mode: NoteMode = NoteMode.NOTE, startedAtMillis: Long = 0): Session = synchronized(this) {
        current?.close()
        mutableTentative.value = ""
        mutableText.value = ""
        mutableLines.value = LiveText(noteId, mode, startedAtMillis)
        Session().also {
            current = it
            it.launch()
        }
    }

    /**
     * The recording stopped and every block of it was offered: the session reads the open speech one last time and then
     * ends, within [finishMs]. The text stays until the next [start], which also ends a session that is still finishing.
     */
    fun stop() {
        val idle = synchronized(this) {
            val session = current ?: return
            session.finish().also { if (it) current = null }
        }
        if (idle) onIdle()
    }

    /** Ends the preview at once, also a reading that is still running. The text stays until the next [start]. */
    fun cancel() = synchronized(this) {
        current?.close()
        current = null
    }

    inner class Session internal constructor() {
        private val blocks = Channel<FloatArray>(bufferBlocks)
        private var job: Job? = null

        /** Guarded by the [LiveTranscript]: ends a stopped session that is not done in time. */
        private var deadline: Job? = null

        /** Guarded by the [LiveTranscript]: a session that is closed adds nothing, also not a reading that ends late. */
        private var open = true

        /** Set with the [LiveTranscript] locked once the recording stopped: no block comes any more. */
        @Volatile
        private var finishing = false

        /** Guarded by the [LiveTranscript]: [run] has ended. */
        private var done = false

        /** A full buffer ended the preview: its open speech is old and is not read at the stop. */
        @Volatile
        private var fellBehind = false

        /** Called on the recorder thread with each block once it is in the file. Never waits: a full buffer ends the preview. */
        fun offer(samples: ShortArray, n: Int) {
            val floats = FloatArray(n) { samples[it] / 32768f }
            if (blocks.trySend(floats).isFailure) {
                if (!finishing) fellBehind = true
                blocks.close()
            }
        }

        internal fun launch() {
            job = scope.launch { run() }
        }

        private suspend fun run() {
            var cutter: SpeechCutter? = null
            try {
                val detector = newCutter().also { cutter = it }
                val reader = LiveReader(tuning, read, readTail, liveWords, clock, ::show, ::showWords)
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
                        // After the stop the blocks that wait are only cut; the last read below covers their words.
                        reader.afterWindow(detector, reread = !finishing)
                    }
                }
                if (finishing && !fellBehind) reader.finish(detector)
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
                ended()
            }
        }

        /** Called with the [LiveTranscript] locked. Gives true when the session has ended already. */
        internal fun finish(): Boolean {
            if (finishing) return done
            finishing = true
            blocks.close()
            if (done) return true
            deadline = scope.launch {
                delay(finishMs)
                timeUp()
            }
            return false
        }

        /** The last read did not end in time: the session ends with the words it showed, none of them tentative any more. */
        private fun timeUp() {
            synchronized(this@LiveTranscript) {
                if (current !== this) return
                close()
                current = null
                mutableTentative.value = ""
                mutableLines.value = mutableLines.value.let { live -> live.copy(lines = live.lines.map(TextLine::settled)) }
            }
            onIdle()
        }

        private fun ended() {
            val idle = synchronized(this@LiveTranscript) {
                done = true
                deadline?.cancel()
                (finishing && current === this).also { if (it) current = null }
            }
            if (idle) onIdle()
        }

        private fun show(words: String, tentativeWords: String) {
            synchronized(this@LiveTranscript) {
                if (!open) return
                mutableTentative.value = tentativeWords
                mutableText.value = words
            }
        }

        private fun showWords(locked: List<Word>, tentativeWords: List<Word>) {
            val lines = LineRule.liveLines(locked, tentativeWords)
            synchronized(this@LiveTranscript) {
                if (!open) return
                mutableLines.value = mutableLines.value.copy(lines = lines)
            }
        }

        /** Called with the [LiveTranscript] locked. */
        internal fun close() {
            open = false
            blocks.cancel()
            job?.cancel()
            deadline?.cancel()
        }
    }

    companion object {
        /** 30 seconds of 50 ms blocks, about 2 MB. */
        const val BUFFER_BLOCKS = 600

        /**
         * How long a stopped session may take to read its last words. One read of the tail takes up to about 0.6 s on a
         * Pixel 9a; the rest is room for the blocks that still wait and for the engine to come free.
         */
        const val FINISH_MS = 1_500L

        /** Adds [words] to [text]: a pause that [Splitting.startsParagraph] accepts starts a new paragraph, as in the saved note. */
        fun join(text: String, previousEndMs: Long, startMs: Long, words: String): String = when {
            text.isEmpty() -> words
            Splitting.startsParagraph(startMs - previousEndMs, text) -> "$text\n\n$words"
            else -> "$text $words"
        }
    }
}
