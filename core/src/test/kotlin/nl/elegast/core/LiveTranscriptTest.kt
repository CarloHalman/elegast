package nl.elegast.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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

    private companion object {
        val COUNT = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
    }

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
        val pcm = f.pipeline.startNote("n1", PipelineFixture.NOW, 0, NoteMode.NOTE)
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

    /** Has one piece open from sample 0 to the newest window, as long as the speaker talks; [flush] closes it. */
    private class TalkingCutter : SpeechCutter {
        @Volatile
        var windows = 0
        private var done: Speech? = null
        private var openPiece = false

        override fun accept(window: FloatArray) {
            windows++
            openPiece = true
        }

        override fun next(): Speech? = done.also { done = null }

        override fun flush() {
            if (openPiece) done = Speech(0, FloatArray(windows * SpeechCutter.WINDOW))
            openPiece = false
        }

        override val openStartSample: Long? get() = if (openPiece) 0L else null

        override val openEndSample: Long? get() = if (openPiece) windows.toLong() * SpeechCutter.WINDOW else null

        override fun peekOpen(fromSample: Long): Speech? = if (openPiece) Speech(fromSample, FloatArray((openEndSample!! - fromSample).toInt())) else null

        override fun close() = Unit
    }

    /** What the model hears in [speech]: one word every 400 ms of 300 ms each, as far as the audio goes. */
    private fun counted(speech: Speech): List<Word> = COUNT.mapIndexedNotNull { i, text ->
        Word(text, i * 400L, i * 400L + 300).takeIf { it.startMs >= speech.startMs && it.endMs <= speech.endMs }
    }

    /**
     * A recording whose speaker talks until the stop: one re-read early on shows the first words, and the clock then stands
     * still, as on a phone where the stop comes before the next re-read.
     */
    private fun talkUntilTheStop(live: LiveTranscript): LiveTranscript.Session {
        val session = live.start()
        // 1.5 s: enough for one re-read.
        feed(session, 30)
        assertEquals("one two three", awaitText(live) { it.isNotEmpty() })
        // Then 1.5 s more that no re-read sees before the stop.
        feed(session, 30)
        return session
    }

    @Test
    fun theWordsSaidRightBeforeTheStopAreShownAfterIt() {
        var idle = 0
        val live = LiveTranscript(scope, { TalkingCutter() }, { counted(it) }, clock = { 10_000L }, finishMs = 60_000, onIdle = { idle++ })
        talkUntilTheStop(live)

        live.stop()

        assertEquals("one two three four five six seven", awaitText(live) { it.endsWith("seven") })
        assertEquals("", live.tentative.value)
        runBlocking { withTimeout(5_000) { while (live.running) delay(10) } }
        assertEquals(1, idle)
    }

    @Test
    fun theModelIsKeptUntilTheLastWordsAreRead() {
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        var idle = 0
        val live = LiveTranscript(scope, { TalkingCutter() }, {
            if (++reads == 2) gate.await()
            counted(it)
        }, clock = { 10_000L }, finishMs = 60_000, onIdle = { idle++ })
        talkUntilTheStop(live)

        live.stop()
        assertTrue("the queue must not let go of the model while the last read waits for it", live.running)
        assertEquals(0, idle)

        gate.complete(Unit)
        awaitText(live) { it.endsWith("seven") }
        runBlocking { withTimeout(5_000) { while (live.running) delay(10) } }
        assertEquals(1, idle)
    }

    @Test
    fun aLastReadThatTakesTooLongEndsWithTheWordsShownSoFar() {
        var reads = 0
        var idle = 0
        val live = LiveTranscript(scope, { TalkingCutter() }, {
            if (++reads == 2) awaitCancellation()
            counted(it)
        }, clock = { 10_000L }, finishMs = 20, onIdle = { idle++ })
        talkUntilTheStop(live)

        live.stop()

        runBlocking { withTimeout(5_000) { while (live.running) delay(10) } }
        assertEquals("one two three", live.text.value)
        assertEquals("", live.tentative.value)
        assertEquals(1, idle)
    }

    @Test
    fun aNewRecordingRightAfterTheStopDropsTheLastRead() {
        val gate = CompletableDeferred<Unit>()
        val lastRead = CompletableDeferred<Unit>()
        val lastReadBack = CompletableDeferred<Unit>()
        var reads = 0
        var idle = 0
        val live = LiveTranscript(scope, { TalkingCutter() }, {
            if (++reads == 2) {
                lastRead.complete(Unit)
                // Like the native reading, it cannot be stopped half way.
                withContext(NonCancellable) { gate.await() }
                lastReadBack.complete(Unit)
            }
            counted(it)
        }, clock = { 10_000L }, finishMs = 60_000, onIdle = { idle++ })
        talkUntilTheStop(live)
        live.stop()
        runBlocking { withTimeout(5_000) { lastRead.await() } }

        // Stop, start, stop and start again while the first stop still reads.
        val short = live.start()
        live.stop()
        runBlocking { withTimeout(5_000) { while (live.running) delay(10) } }
        assertEquals("the short recording ended by itself", 1, idle)
        val again = live.start()
        gate.complete(Unit)
        feed(again, 30)

        assertEquals("one two three", awaitText(live) { it.isNotEmpty() })
        // The late read of the first recording never shows, nor ends the new one or lets go of its model. Its words would
        // be added on another thread just after the read returns, so the check waits a moment after that.
        runBlocking {
            withTimeout(5_000) { lastReadBack.await() }
            delay(100)
        }
        assertEquals("one two three", live.text.value)
        assertTrue(live.running)
        feed(short, 5)
        assertEquals(1, idle)
    }

    @Test
    fun theAppStoppingWhileTheLastWordsAreReadLeavesNothingRunning() {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reading = CompletableDeferred<Unit>()
        var reads = 0
        val live = LiveTranscript(appScope, { TalkingCutter() }, {
            if (++reads == 2) {
                reading.complete(Unit)
                awaitCancellation()
            }
            counted(it)
        }, clock = { 10_000L }, finishMs = 60_000)
        talkUntilTheStop(live)
        live.stop()
        runBlocking { withTimeout(5_000) { reading.await() } }

        appScope.cancel()

        runBlocking { withTimeout(5_000) { while (live.running) delay(10) } }
        assertEquals("one two three", live.text.value)
    }

    @Test
    fun aPreviewThatFellBehindReadsNothingMoreAtTheStop() {
        val gate = CompletableDeferred<Unit>()
        var lastReads = 0
        val live = LiveTranscript(scope, { TalkingCutter() }, {
            lastReads++
            counted(it)
        }, readTail = {
            gate.await()
            counted(it)
        }, clock = { 10_000L }, bufferBlocks = 4)
        val session = live.start()
        // The re-read is held up and the buffer overflows: the preview ends for this recording.
        feed(session, 2_000)
        gate.complete(Unit)
        live.stop()

        runBlocking { withTimeout(5_000) { while (live.running) delay(10) } }
        assertEquals("its open speech is old, so the stop reads nothing", 0, lastReads)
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
