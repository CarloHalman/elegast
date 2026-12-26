package nl.elegast.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import nl.elegast.core.internal.BlockWriter
import nl.elegast.core.internal.LiveTranscript
import nl.elegast.core.internal.PcmSink
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.Word
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The live transcript is a preview: it shows what was said, and nothing about the note depends on it. */
class LiveTranscriptTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @get:Rule
    val tmp = TemporaryFolder()

    /** 50 ms of sound, the block the recorder hands over. */
    private val block = ShortArray(800) { (it % 50).toShort() }

    /** Closes a piece of speech after the window with that number: the start is in seconds. */
    private class FakeCutter(private val plan: Map<Int, Pair<Int, Int>>) : SpeechCutter {
        @Volatile
        var windows = 0
        val closed = CompletableDeferred<Unit>()
        private var ready: Speech? = null

        override fun accept(window: FloatArray) {
            check(window.size == SpeechCutter.WINDOW)
            windows++
            plan[windows]?.let { (startS, seconds) -> ready = Speech(startS * 16_000L, FloatArray(seconds * 16_000)) }
        }

        override fun next(): Speech? = ready.also { ready = null }

        override fun flush() = Unit

        override fun close() {
            closed.complete(Unit)
        }
    }

    /** What a reading of [speech] says: one word that spans the piece. */
    private fun said(text: String?, speech: Speech): List<Word>? = text?.let { listOf(Word(it, speech.startMs, speech.endMs)) }

    @After
    fun tearDown() = scope.cancel()

    private fun feed(session: LiveTranscript.Session, blocks: Int) = repeat(blocks) { session.offer(block, block.size) }

    /** Waits until the text passes [until] and gives it, so a wrong text fails on the assert and not on a timeout. */
    private fun awaitText(live: LiveTranscript, until: (String) -> Boolean): String = runBlocking {
        withTimeout(5_000) { live.text.first(until) }
    }

    @Test
    fun piecesOfSpeechAreAddedAndALongPauseStartsAParagraph() {
        // 800 samples a block: after 16 blocks 25 windows of 512 have gone to the detector.
        val cutter = FakeCutter(mapOf(10 to (0 to 2), 20 to (3 to 1), 25 to (12 to 1)))
        val words = mapOf(0L to "Buy milk", 3L to "and bread.", 12L to "Call the plumber.")
        val live = LiveTranscript(scope, { cutter }, { said(words[it.startSample / 16_000], it) })

        feed(live.start(), 16)

        assertEquals("Buy milk and bread.\n\nCall the plumber.", awaitText(live) { it.endsWith("plumber.") })
    }

    @Test
    fun aNewRecordingStartsWithEmptyText() {
        val live = LiveTranscript(scope, { FakeCutter(mapOf(1 to (0 to 1))) }, { said("Hello", it) })
        feed(live.start(), 1)
        assertEquals("Hello", awaitText(live) { it.isNotEmpty() })
        live.stop()
        assertEquals("Hello", live.text.value)

        live.start()
        assertEquals("", live.text.value)
    }

    @Test
    fun withoutAModelNothingIsShownAndTheDetectorKeepsUp() {
        // 40 blocks are 62 whole windows. The last piece closes at the last window, so its reading comes after every
        // window went through the detector and after the earlier readings were handled.
        val cutter = FakeCutter(mapOf(1 to (0 to 1), 2 to (1 to 1), 62 to (3 to 1)))
        val lastReading = CompletableDeferred<Unit>()
        val live = LiveTranscript(scope, { cutter }, {
            if (it.startSample == 3 * 16_000L) lastReading.complete(Unit)
            null
        })
        feed(live.start(), 40)
        runBlocking { withTimeout(5_000) { lastReading.await() } }
        assertEquals(62, cutter.windows)
        assertEquals("", live.text.value)
    }

    @Test
    fun aFailedReadingEndsThePreviewAndKeepsWhatWasShown() {
        val cutter = FakeCutter(mapOf(1 to (0 to 1), 3 to (1 to 1)))
        var calls = 0
        val live = LiveTranscript(scope, { cutter }, {
            if (++calls == 2) throw OutOfMemoryError("Failed to allocate")
            said("First words", it)
        })
        val session = live.start()
        feed(session, 3)
        runBlocking { withTimeout(5_000) { cutter.closed.await() } }

        // Later blocks are refused at once and nothing more is read.
        feed(session, 100)
        assertEquals("First words", live.text.value)
        assertEquals(2, calls)
    }

    @Test
    fun aDetectorThatCannotStartLeavesTheRecordingAlone() {
        val live = LiveTranscript(scope, { throw IllegalStateException("The voice detector asset is missing") }, { said("never", it) })
        val session = live.start()
        feed(session, 50)
        assertEquals("", live.text.value)
    }

    @Test
    fun aReadingThatFallsBehindNeverHoldsUpTheRecorder() {
        val gate = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        val cutter = FakeCutter((1..1000).associateWith { it to 1 })
        val live = LiveTranscript(scope, { cutter }, {
            reading.complete(Unit)
            gate.await()
            said("words", it)
        }, bufferBlocks = 4)
        val session = live.start()
        feed(session, 1)
        runBlocking { withTimeout(5_000) { reading.await() } }

        // The reading is held up the whole time: getting past this line shows that offering never waits for it.
        feed(session, 2_000)

        gate.complete(Unit)
        runBlocking { withTimeout(5_000) { cutter.closed.await() } }
        // Only what fitted in the buffer was read: the rest of the recording is not in the preview.
        assertTrue(cutter.windows < 20)
    }

    @Test
    fun aReadingThatEndsAfterTheStopAddsNothing() {
        val gate = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        val first = FakeCutter(mapOf(1 to (0 to 1)))
        val live = LiveTranscript(scope, { if (first.windows == 0) first else FakeCutter(emptyMap()) }, {
            reading.complete(Unit)
            // Like the native reading, it cannot be stopped half way.
            withContext(NonCancellable) { gate.await() }
            said("Late words", it)
        })
        feed(live.start(), 1)
        runBlocking { withTimeout(5_000) { reading.await() } }

        live.stop()
        live.start()
        gate.complete(Unit)
        // The old session closes its detector only after the late reading came back and was offered.
        runBlocking { withTimeout(5_000) { first.closed.await() } }

        assertEquals("", live.text.value)
    }

    @Test
    fun aFailingPreviewDoesNotTouchTheRecordingOrTheNote() = runBlocking {
        val f = PipelineFixture(root = tmp.root)
        val pcm = f.pipeline.startNote("n1", PipelineFixture.NOW, 0, NoteMode.QUICK)
        val cutter = FakeCutter(mapOf(1 to (0 to 1)))
        val live = LiveTranscript(scope, { cutter }, { throw IllegalStateException("The model could not be loaded") })
        val session = live.start()

        PcmSink(pcm).use { sink ->
            val writer = BlockWriter(sink) { samples, n -> session.offer(samples, n) }
            repeat(40) { writer.write(block, block.size) }
        }
        withTimeout(5_000) { cutter.closed.await() }
        live.stop()

        assertEquals(40L * 1600, pcm.length())
        assertTrue(f.pipeline.finishRecording("n1", null))
        assertEquals(2000L, f.dao.note("n1").durationMs)
        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SPEECH }
        assertEquals("done", f.status("n1"))
        assertEquals("Buy milk today", f.dao.getSegments("n1").single().text)
        assertEquals("", live.text.value)
    }

    @Test
    fun joinFollowsTheParagraphRuleOfTheSavedNote() {
        assertEquals("a", LiveTranscript.join("", 0, 9_000, "a"))
        // A breath never splits, not even after a sentence end.
        assertEquals("a. b", LiveTranscript.join("a.", 1_000, 1_700, "b"))
        // A short gap splits only after a sentence end.
        assertEquals("a b", LiveTranscript.join("a", 1_000, 2_600, "b"))
        assertEquals("a.\n\nb", LiveTranscript.join("a.", 1_000, 2_500, "b"))
        // A long gap always splits.
        assertEquals("a\n\nb", LiveTranscript.join("a", 1_000, 4_000, "b"))
    }
}
