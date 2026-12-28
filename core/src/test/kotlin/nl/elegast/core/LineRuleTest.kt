package nl.elegast.core

import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.LineRule
import nl.elegast.core.internal.LineTuning
import nl.elegast.core.internal.LiveReader
import nl.elegast.core.internal.LiveTuning
import nl.elegast.core.internal.SegmentEntity
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.TranscriptResult
import nl.elegast.core.internal.Word
import nl.elegast.core.internal.WordTimes
import nl.elegast.core.internal.toNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The line rule: one line per sentence, cut by timing and . ? ! only, and in the live text never taken back. */
class LineRuleTest {
    @get:Rule
    internal val f = PipelineFixture()

    /** Fixed values, so the tests of the rule itself do not move when the default tuning is changed. */
    private val FIXED = LineTuning(pauseMs = 2_000, stopSilenceMs = 250, stopMinLineMs = 4_000, islandMaxMs = 600, islandSilenceMs = 450)

    @Test
    fun theDefaultTuningHoldsTheChosenValues() {
        assertEquals(LineTuning(pauseMs = 1_500, stopSilenceMs = 200, stopMinLineMs = 2_000, islandMaxMs = 800, islandSilenceMs = 450), LineTuning.DEFAULT)
    }

    /**
     * Words from a script: each entry is a word of 300 ms, or a number for the silence in milliseconds before the next
     * word. Words without a silence between them follow each other 100 ms apart.
     */
    private fun said(vararg script: Any): List<Word> {
        val words = ArrayList<Word>()
        var t = 0L
        var gap = 0L
        for (item in script) {
            when (item) {
                is Number -> gap = item.toLong()
                else -> {
                    if (words.isNotEmpty()) t += if (gap > 0) gap else 100
                    words += Word(item.toString(), t, t + 300)
                    t += 300
                    gap = 0
                }
            }
        }
        return words
    }

    /** Words of [count] times "w", 300 ms each with 100 ms between them: a line that runs on. */
    private fun run(count: Int, last: String = "w") = Array(count) { if (it == count - 1) last else "w" }

    private fun lines(words: List<Word>, breaks: Set<Int>) = LineRule.spans(words.size, breaks).map { span -> span.joinToString(" ") { words[it].text } }

    @Test
    fun aPauseOfTwoSecondsAlwaysStartsALine() {
        val words = said("so", "then", 2_000, "next", "part", 1_999, "goes", "on")
        assertEquals(setOf(1), LineRule.breaks(words, tuning = FIXED))
        assertEquals(listOf("so then", "next part goes on"), lines(words, LineRule.breaks(words, tuning = FIXED)))
    }

    @Test
    fun aFullStopWithAQuarterSecondOfSilenceStartsALineOnceTheLineIsFourSecondsLong() {
        // Ten words of 300 ms with 100 ms between them: 3.9 s. Eleven: 4.3 s.
        val short = said(*run(10, "done."), 250, "next")
        assertEquals("a line under 4 s keeps going", emptySet<Int>(), LineRule.breaks(short, tuning = FIXED))
        val long = said(*run(11, "done."), 250, "next")
        assertEquals(setOf(10), LineRule.breaks(long, tuning = FIXED))
        val tooQuick = said(*run(11, "done."), 249, "next")
        assertEquals("a stop said straight through does not break", emptySet<Int>(), LineRule.breaks(tooQuick, tuning = FIXED))
    }

    @Test
    fun questionAndExclamationMarksAndClosingQuotesEndASentenceButDotsDoNot() {
        for (end in listOf("why?", "now!", "said.\"", "end.)", "so.\u201d")) {
            assertEquals(end, setOf(10), LineRule.breaks(said(*run(11, end), 300, "next")))
        }
        for (end in listOf("well...", "well\u2026", "well,", "e.g", "word")) {
            assertEquals(end, emptySet<Int>(), LineRule.breaks(said(*run(11, end), 300, "next")))
        }
    }

    @Test
    fun theLineLengthCountsFromTheLastBreak() {
        // A 2 s pause starts a line, so the stop four words later has a short line behind it and does not break.
        val words = said(*run(12), 2_000, "a", "b", "c", "stop.", 300, "more")
        assertEquals(setOf(11), LineRule.breaks(words))
    }

    @Test
    fun aShortWordWithSilenceOnBothSidesGetsItsOwnLine() {
        val words = said("so", "we", "go", 450, "um", 450, "and", "then")
        assertEquals(listOf("so we go", "um", "and then"), lines(words, LineRule.breaks(words)))
    }

    @Test
    fun anIslandNeedsEnoughSilenceOnBothSidesAndMustBeShort() {
        assertEquals(emptySet<Int>(), LineRule.breaks(said("so", "we", 449, "um", 450, "and"), tuning = FIXED))
        assertEquals(emptySet<Int>(), LineRule.breaks(said("so", "we", 450, "um", 449, "and"), tuning = FIXED))
        // Two words of 300 ms with 100 ms between them last 700 ms: too long to be an island.
        assertEquals(emptySet<Int>(), LineRule.breaks(said("so", "we", 450, "uh", "um", 450, "and"), tuning = FIXED))
        // One that lasts 500 ms is short enough.
        val short = listOf(Word("so", 0, 300), Word("uh", 800, 1000), Word("um", 1050, 1300), Word("and", 1800, 2100))
        assertEquals(setOf(0, 2), LineRule.breaks(short, tuning = FIXED))
    }

    @Test
    fun theFirstAndLastWordsOfANoteAreNoIsland() {
        assertEquals(emptySet<Int>(), LineRule.breaks(said("um", 600, "so", "we", "go")))
        assertEquals(emptySet<Int>(), LineRule.breaks(said("so", "we", "go", 600, "um")))
    }

    @Test
    fun theNumbersComeFromTheTuning() {
        val words = said("so", "then", 1_000, "next")
        assertEquals(emptySet<Int>(), LineRule.breaks(words))
        assertEquals(setOf(1), LineRule.breaks(words, tuning = LineTuning(pauseMs = 1_000)))
    }

    @Test
    fun aForcedBreakEndsALineAndTheNextCountsFromThere() {
        val words = said(*run(6), *run(6, "stop."), 300, "next")
        assertEquals(setOf(11), LineRule.breaks(words, tuning = FIXED))
        // From the forced break on, the line before the stop is too short.
        assertEquals(setOf(5), LineRule.breaks(words, forced = setOf(5), tuning = FIXED))
    }

    @Test
    fun liveOnlyLockedWordsBreakAndTheTentativeOnesGrowTheLastLine() {
        val words = said("so", "then", 2_500, "next", "part", 2_500, "more")
        // The word after the pause is still tentative: no line yet, it grows the last line.
        assertEquals(emptySet<Int>(), LineRule.breaks(words.take(4), lockedCount = 2))
        // Once it is locked, the line is there, also while the words after it are tentative.
        assertEquals(setOf(1), LineRule.breaks(words.take(4), lockedCount = 3))
        // The silence after the last locked word does not count until a word after it is locked.
        assertEquals(setOf(1), LineRule.breaks(words, lockedCount = 4))
        assertEquals(setOf(1, 3), LineRule.breaks(words, lockedCount = 5))
        val lines = LineRule.liveLines(words.take(4), words.drop(4))
        assertEquals(listOf(TextLine(0, "so then"), TextLine(words[2].startMs, "next part", "more")), lines)
    }

    @Test
    fun liveAllTentativeWordsAreOneLine() {
        val words = said("so", 3_000, "then")
        assertEquals(listOf(TextLine(0, "", "so then")), LineRule.liveLines(emptyList(), words))
    }

    /**
     * A recording replayed in re-read steps, as the preview shows it: at each step more words are locked, and the
     * tentative words after them are guesses that change, here with full stops that the next read takes away. A break
     * shown once is there in every later step.
     */
    @Test
    fun aReplayInReReadStepsNeverTakesABreakBack() {
        val final = said(
            "we", "start", "with", "the", "plan", "for", "the", "week", "and", "then", "we", "go.", 300,
            "Um", 500, "next", "thing", "is", "the", "budget.", 2_200, "Okay", "so", "um", 500, "yes", 450, "right.", 300, "done",
        )
        val shown = ArrayList<Set<Long>>()
        for (locked in 0..final.size) {
            // The tentative tail: up to three more words, with a stop the later reads drop and times a little off.
            val tail = final.drop(locked).take(3).mapIndexed { i, w -> Word(if (i == 0) w.text.trimEnd('.') + "." else w.text, w.startMs + 40, w.endMs + 40) }
            val words = final.take(locked) + tail
            val breaks = LineRule.breaks(words, lockedCount = locked)
            // A break is named by the end of its word: the same word keeps its time once locked.
            shown += breaks.map { words[it].endMs }.toSet()
        }
        for (k in 1 until shown.size) {
            assertTrue("step $k took back ${shown[k - 1] - shown[k]}", shown[k].containsAll(shown[k - 1]))
        }
        assertTrue("the replay shows lines at all", shown.last().size >= 3)
    }

    /** The same through the reader: the lines it hands out, all but the growing last one, only ever grow. */
    @Test
    fun theReaderHandsOutLinesThatAreNeverTakenBack() = runBlocking {
        val cutter = OpenCutter()
        var now = 0L
        val shown = ArrayList<List<TextLine>>()
        val reader = LiveReader(
            tuning = LiveTuning(intervalMs = 1_000, restMs = 0, tailMaxMs = 4_000, contextMs = 1_000, marginMs = 600, minTailMs = 1_000),
            read = { s -> heard(s, final = true) },
            readTail = { s -> heard(s, final = false) },
            enabled = { true },
            clock = { now },
            onText = { _, _ -> },
            onWords = { locked, tentative -> shown += LineRule.liveLines(locked, tentative) },
        )
        repeat(600) {
            cutter.accept(FloatArray(SpeechCutter.WINDOW))
            now += 32
            reader.afterWindow(cutter)
        }
        cutter.closeNow = true
        cutter.accept(FloatArray(SpeechCutter.WINDOW))
        reader.afterWindow(cutter)
        assertTrue(shown.size > 5)
        for (k in 1 until shown.size) {
            val before = shown[k - 1].dropLast(1)
            assertEquals("step $k", before, shown[k].take(before.size))
        }
        assertTrue("the pauses gave lines: ${shown.last()}", shown.last().size >= 3)
        assertTrue(shown.last().all { it.tentative.isEmpty() })
    }

    @Test
    fun wordTimesComeBackOnlyWhileTheTextHasAsManyWords() {
        val paragraph = nl.elegast.core.internal.splitParagraphs(said("so", "then", "next")).single()
        val times = WordTimes.encode(paragraph)!!
        assertEquals(said("so", "then", "next"), WordTimes.decode(0, paragraph.text, times))
        assertEquals(listOf(Word("so", 5_000, 5_300)), WordTimes.decode(5_000, "so", "0,300"))
        assertNull("a hand edit added a word", WordTimes.decode(0, "so then the next", times))
        assertEquals("a fixed spelling keeps the times", "thin", WordTimes.decode(0, "so thin next", times)!![1].text)
        assertNull(WordTimes.decode(0, "so", null))
        assertNull(WordTimes.decode(0, "so", "x,1"))
    }

    @Test
    fun aSavedNoteGivesEachParagraphItsLinesWithTheirTimes() = runBlocking {
        val pcm = f.pcm("n1", 30)
        val note = f.row("n1", NoteStatus.PENDING, pcm = pcm, audio = f.opus("n1", 30)).also { f.dao.notes["n1"] = it }
        val words = said(*run(11, "done."), 300, "next", "thing", 2_200, "and", "more", 3_500, "new", "thought")
        f.pipeline.transcribe(note, keepNoAudio = false, speakers = null) { TranscriptResult(words, "en") }

        val segments = f.dao.getSegments("n1")
        assertTrue(segments.all { it.wordTimes != null })
        val shown = f.dao.note("n1").toNote(segments).segments
        assertEquals(2, shown.size)
        assertEquals(listOf("w w w w w w w w w w done.", "next thing", "and more"), shown[0].lines.map { it.text })
        assertEquals(listOf(0L, words[11].startMs, words[13].startMs), shown[0].lines.map { it.startMs })
        assertEquals(listOf(TextLine(words[15].startMs, "new thought")), shown[1].lines)
    }

    @Test
    fun aParagraphWithoutWordTimesIsOneLine() {
        val entity = SegmentEntity(noteId = "n1", index = 0, startMs = 1_000, endMs = 2_000, speaker = null, paragraphBreak = true, text = "so then")
        assertEquals(listOf(listOf(TextLine(1_000, "so then"))), WordTimes.lines(listOf(entity)))
        assertFalse(WordTimes.lines(emptyList()).any())
    }

    // A voice detector with one open piece from sample 0, and a "model" that hears a script of words with pauses.

    private class OpenCutter : SpeechCutter {
        var windows = 0
        var closeNow = false
        private var done: Speech? = null
        private var openPiece = true

        override fun accept(window: FloatArray) {
            windows++
            if (closeNow && openPiece) {
                done = Speech(0, FloatArray(windows * SpeechCutter.WINDOW))
                openPiece = false
            }
        }

        override fun next(): Speech? = done.also { done = null }

        override fun flush() = Unit

        override val openStartSample: Long? get() = if (openPiece) 0L else null

        override val openEndSample: Long? get() = if (openPiece) windows.toLong() * SpeechCutter.WINDOW else null

        override fun peekOpen(fromSample: Long): Speech? {
            val from = fromSample / SpeechCutter.WINDOW * SpeechCutter.WINDOW
            return if (openPiece) Speech(from, FloatArray((openEndSample!! - from).toInt())) else null
        }

        override fun close() = Unit
    }

    private val script = said(
        "we", "start", "with", "the", "plan", "for", "the", "week", "and", "then", "we", "go.", 300,
        "um", 500, "next", "thing", "is", "the", "budget.", 2_200, "okay", "so", 2_500, "yes", "right.", 300, "done", "now",
    )

    /** The words of the script in [s]. A tail read guesses a stop after its last word, which the next read drops again. */
    private fun heard(s: Speech, final: Boolean): List<Word> {
        val words = script.filter { it.startMs >= s.startMs && it.endMs <= s.endMs }
        return if (final || words.isEmpty()) words else words.dropLast(1) + words.last().let { it.copy(text = it.text.trimEnd('.') + ".") }
    }
}
