package nl.elegast.core

import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.LiveReader
import nl.elegast.core.internal.LiveTuning
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.Word
import nl.elegast.core.internal.WordLocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of the live preview: locked once two reads agree and they are old enough, and then never changed. */
class WordLockerTest {
    private val tuning = LiveTuning(tailMaxMs = 4_000, contextMs = 1_000, marginMs = 600, minTailMs = 1_000)

    /** Words of 300 ms, one every 400 ms from [startMs]. */
    private fun words(startMs: Long, vararg text: String) = text.mapIndexed { i, t -> Word(t, startMs + i * 400L, startMs + i * 400L + 300) }

    private fun locker(): WordLocker = WordLocker(tuning).also { it.begin(0) }

    @Test
    fun aWordFirstSeenIsTentative() {
        val l = locker()
        l.update(words(0, "hello", "there"), 2_000)
        assertEquals("", l.lockedText)
        assertEquals("hello there", l.tentativeText)
    }

    @Test
    fun twoReadsInARowThatAgreeLockTheOldWordsAndKeepTheNewestTentative() {
        val l = locker()
        l.update(words(0, "hello", "there", "my"), 1_800)
        // The audio now ends at 3000: "hello" (ends 300) and "there" (ends 700) are old enough, "my" (ends 1100) is too, "dear" is not.
        l.update(words(0, "hello", "there", "my", "dear"), 3_000)
        assertEquals("hello there my", l.lockedText)
        assertEquals("dear", l.tentativeText)
    }

    @Test
    fun aWordThatTheLastReadChangedIsNotLockedYet() {
        val l = locker()
        l.update(words(0, "hello", "their"), 3_000)
        l.update(words(0, "hello", "there"), 3_000)
        assertEquals("hello", l.lockedText)
        assertEquals("there", l.tentativeText)
        // The third read agrees with the second: now it locks.
        l.update(words(400, "there"), 3_000)
        assertEquals("hello there", l.lockedText)
    }

    @Test
    fun aWordCloseToTheEndOfTheAudioWaitsEvenWhenTheReadsAgree() {
        val l = locker()
        l.update(words(0, "one", "two"), 1_000)
        l.update(words(0, "one", "two"), 1_100)
        // "two" ends at 700, the margin is 600 from 1100: 500. Only "one" (ends 300) is locked.
        assertEquals("one", l.lockedText)
        assertEquals("two", l.tentativeText)
    }

    @Test
    fun lockedWordsNeverChangeWhateverTheLaterReadsSay() {
        val l = locker()
        l.update(words(0, "send", "the", "report"), 3_000)
        l.update(words(0, "send", "the", "report"), 3_200)
        val locked = l.lockedText
        assertEquals("send the report", locked)
        // A read that has the context again, with different words for it, adds nothing before the boundary.
        l.update(listOf(Word("sand", 0, 300), Word("a", 400, 700)) + words(800, "report", "today"), 4_000)
        assertTrue(l.lockedText.startsWith(locked))
        assertFalse(l.lockedText.contains("sand"))
    }

    @Test
    fun differentPunctuationAndCapitalsStillAgree() {
        val l = locker()
        l.update(words(0, "Hello,", "there"), 3_000)
        l.update(words(0, "hello", "there"), 3_000)
        assertEquals("hello there", l.lockedText)
    }

    @Test
    fun wordsOfTheContextThatWasReadAlongAreDropped() {
        val l = locker()
        l.update(words(0, "alpha", "beta"), 3_000)
        l.update(words(0, "alpha", "beta"), 3_000)
        assertEquals("alpha beta", l.lockedText)
        // The next read starts one second before the boundary (700): it hears "beta" again.
        val start = l.prepare(4_500)
        assertEquals(0, start)
        l.update(listOf(Word("beta", 400, 700)) + words(800, "gamma"), 4_500)
        assertEquals("alpha beta", l.lockedText)
        assertEquals("gamma", l.tentativeText)
    }

    @Test
    fun theReadNeverCoversMoreThanTheTailAndTheOldWordsAreLockedAsTheyAre() {
        val l = locker()
        l.update(words(0, "a", "b", "c"), 1_500)
        // Nothing agreed, and the audio has gone on to 9 seconds: the tail starts at 5 seconds.
        val start = l.prepare(9_000)
        assertEquals(4_000, start)
        assertEquals("a b c", l.lockedText)
        assertEquals("", l.tentativeText)
        assertEquals(5_000, l.boundaryMs)
    }

    @Test
    fun theLastReadOfAPieceLocksEverythingItHas() {
        val l = locker()
        l.update(words(0, "one", "two"), 1_000)
        l.finish(words(0, "one", "two", "three"))
        assertEquals("one two three", l.lockedText)
        assertEquals("", l.tentativeText)
    }

    @Test
    fun whenTheLastReadCannotBeMadeTheTentativeWordsAreKept() {
        val l = locker()
        l.update(words(0, "one", "two"), 1_000)
        l.finish(null)
        assertEquals("one two", l.lockedText)
    }

    // The reader around it, with a voice detector that has one open piece.

    /** Has one piece open from sample 0 to the newest window, and closes it when told. */
    private class OpenCutter : SpeechCutter {
        var windows = 0
        var closeNow = false
        private var done: Speech? = null
        private var openPiece = true

        override fun accept(window: FloatArray) {
            windows++
            if (closeNow) {
                done = Speech(0, FloatArray(windows * SpeechCutter.WINDOW))
                openPiece = false
            }
        }

        override fun next(): Speech? = done.also { done = null }

        override fun flush() {
            if (openPiece) done = Speech(0, FloatArray(windows * SpeechCutter.WINDOW))
            openPiece = false
        }

        override val openStartSample: Long? get() = if (openPiece) 0L else null

        override val openEndSample: Long? get() = if (openPiece) windows.toLong() * SpeechCutter.WINDOW else null

        override fun peekOpen(fromSample: Long): Speech? {
            val from = fromSample / SpeechCutter.WINDOW * SpeechCutter.WINDOW
            return if (openPiece) Speech(from, FloatArray((openEndSample!! - from).toInt())) else null
        }

        override fun close() = Unit
    }

    @Test
    fun theReaderShowsWordsWhileThePieceIsOpenAndLocksThemAtThePause() = runBlocking {
        val cutter = OpenCutter()
        var now = 0L
        var tails = 0
        var shown = "" to ""
        val reader = LiveReader(
            tuning = LiveTuning(intervalMs = 1_000, restMs = 0, tailMaxMs = 4_000, contextMs = 1_000, marginMs = 600, minTailMs = 1_000),
            // The "model" hears the whole piece as the same words, one every 400 ms, as far as it has audio.
            read = { s -> said(s) },
            readTail = { s -> tails++; said(s) },
            enabled = { true },
            clock = { now },
            onText = { text, tentative -> shown = text to tentative },
        )

        // A little over 3 seconds of audio at 32 ms a window.
        repeat(100) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            now += 32
            reader.afterWindow(cutter)
        }
        assertTrue("re-read about once a second, not every window: $tails", tails in 2..4)
        assertTrue(shown.first.startsWith("w0 w1"))
        assertTrue("the newest words are still tentative", shown.second.isNotEmpty() && shown.first.endsWith(shown.second))
        assertTrue("older words are settled", shown.first.length > shown.second.length)

        cutter.closeNow = true
        cutter.accept(FloatArray(SpeechCutter.WINDOW))
        reader.afterWindow(cutter)
        assertEquals("", shown.second)
        assertTrue(shown.first.startsWith("w0 w1"))
    }

    @Test
    fun wordsThatChangeBetweenReadsSettleAndThenStay() = runBlocking {
        val cutter = OpenCutter()
        var now = 0L
        // What each re-read hears: the guesses get better as more audio comes.
        val script = listOf(
            listOf("hello", "their"),
            listOf("hello", "there", "world"),
            listOf("hello", "there", "wurld", "and"),
            listOf("hello", "there", "world", "and", "more"),
            listOf("hello", "there", "world", "and", "more", "words"),
        )
        var call = 0
        val shown = ArrayList<String>()
        val reader = LiveReader(
            tuning = LiveTuning(intervalMs = 1_000, restMs = 0, marginMs = 0, minTailMs = 500),
            read = { s -> script.last().mapIndexed { i, t -> Word(t, i * 400L, i * 400L + 300) } },
            readTail = { script[minOf(call++, script.lastIndex)].mapIndexed { i, t -> Word(t, i * 400L, i * 400L + 300) } },
            enabled = { true },
            clock = { now },
            onText = { text, _ -> shown += text },
        )
        repeat(250) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            now += 32
            reader.afterWindow(cutter)
        }
        // "their" was shown first and then corrected while tentative; once settled, nothing before the tentative tail changes.
        assertEquals("hello their", shown.first())
        assertTrue(shown.any { it.startsWith("hello there") })
        var lockedPrefix = ""
        for (text in shown) {
            val words = text.split(" ")
            // The first two words, once they read the same twice in a row, never change again.
            if (lockedPrefix.isNotEmpty()) assertTrue("$text changed the settled words", text.startsWith(lockedPrefix))
            if (words.size >= 4 && words.take(2) == listOf("hello", "there")) lockedPrefix = "hello there"
        }
        assertEquals("hello there world and more words", shown.last())
    }

    @Test
    fun aReadThatIsAlwaysSlowSwitchesTheRereadingOffAndThePauseReadStillWorks() = runBlocking {
        val cutter = OpenCutter()
        var now = 0L
        var tails = 0
        var shown = "" to ""
        val reader = LiveReader(
            tuning = LiveTuning(intervalMs = 1_000, restMs = 0, minTailMs = 1_000, slowReadMs = 2_500, maxSlowReads = 3),
            read = { s -> said(s) },
            readTail = { s -> tails++; now += 3_000; said(s) },
            enabled = { true },
            clock = { now },
            onText = { text, tentative -> shown = text to tentative },
        )
        repeat(600) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            now += 32
            reader.afterWindow(cutter)
        }
        assertEquals(3, tails)
        assertFalse(reader.rereading)

        cutter.closeNow = true
        cutter.accept(FloatArray(SpeechCutter.WINDOW))
        reader.afterWindow(cutter)
        assertTrue(shown.first.isNotEmpty())
        assertEquals("", shown.second)
    }

    @Test
    fun withLiveWordsOffNothingIsReadBeforeThePause() = runBlocking {
        val cutter = OpenCutter()
        var tails = 0
        var texts = 0
        val reader = LiveReader(
            tuning = LiveTuning(minTailMs = 100),
            read = { s -> said(s) },
            readTail = { s -> tails++; said(s) },
            enabled = { false },
            clock = { 1_000_000 },
            onText = { _, _ -> texts++ },
        )
        repeat(200) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            reader.afterWindow(cutter)
        }
        assertEquals(0, tails)
        assertEquals(0, texts)
        cutter.closeNow = true
        cutter.accept(FloatArray(SpeechCutter.WINDOW))
        reader.afterWindow(cutter)
        assertEquals(1, texts)
    }

    @Test
    fun aTailReadThatCannotReadShowsNothingAndStaysAllowed() = runBlocking {
        val cutter = OpenCutter()
        var texts = 0
        val reader = LiveReader(
            tuning = LiveTuning(restMs = 0, minTailMs = 100),
            read = { null },
            readTail = { null },
            enabled = { true },
            clock = { 1_000_000 },
            onText = { _, _ -> texts++ },
        )
        repeat(100) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            reader.afterWindow(cutter)
        }
        assertEquals(0, texts)
        assertTrue(reader.rereading)
    }

    @Test
    fun theLastReadAtTheStopShowsTheNewestWordsAndCoversOnlyTheTail() = runBlocking {
        val cutter = OpenCutter()
        val reads = ArrayList<Speech>()
        var shown = "" to ""
        val reader = LiveReader(
            tuning = tuning,
            read = { s -> reads += s; said(s) },
            readTail = { s -> said(s) },
            // Live words off: nothing of this 10 second piece has been read before the stop.
            enabled = { false },
            clock = { 1_000_000 },
            onText = { text, tentative -> shown = text to tentative },
        )
        repeat(313) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            reader.afterWindow(cutter)
        }
        assertEquals("", shown.first)

        reader.finish(cutter)

        // One read of the last 4 seconds and 1 second of context before them, never the whole piece.
        val last = reads.single()
        val endMs = 313L * SpeechCutter.WINDOW * 1000 / 16_000
        assertTrue("the read starts at ${last.startMs}", last.startMs >= endMs - 5_000 - 32)
        assertEquals(endMs, last.endMs)
        assertTrue("the newest word is shown: ${shown.first}", shown.first.endsWith("w${(endMs - 300) / 400}"))
        assertEquals("", shown.second)
    }

    /** What a model hears in [s]: one word every 400 ms, named by its place in the recording, so every read agrees with the others. */
    private fun said(s: Speech): List<Word> {
        val result = ArrayList<Word>()
        var t = (s.startMs + 399) / 400 * 400
        while (t + 300 <= s.endMs) {
            result += Word("w${t / 400}", t, t + 300)
            t += 400
        }
        return result
    }
}
