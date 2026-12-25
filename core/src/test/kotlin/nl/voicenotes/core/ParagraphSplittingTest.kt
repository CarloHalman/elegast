package nl.voicenotes.core

import nl.voicenotes.core.internal.Paragraph
import nl.voicenotes.core.internal.Splitting
import nl.voicenotes.core.internal.Word
import nl.voicenotes.core.internal.WordTimings
import nl.voicenotes.core.internal.splitParagraphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphSplittingTest {
    private fun word(text: String, start: Long, end: Long) = Word(text, start, end)

    @Test
    fun noWordsGiveNoParagraphs() {
        assertTrue(splitParagraphs(emptyList()).isEmpty())
    }

    @Test
    fun wordsCloseTogetherStayInOneParagraph() {
        val paragraphs = splitParagraphs(listOf(word("Hello", 0, 400), word("there.", 500, 900), word("Friend", 1000, 1500)))
        assertEquals(listOf(Paragraph(0, 1500, "Hello there. Friend")), paragraphs)
    }

    @Test
    fun shortAndMediumPausesDoNotBreakTheParagraph() {
        val paragraphs = splitParagraphs(listOf(word("one", 0, 500), word("two", 1500, 2000), word("three", 2000 + 4000, 7000)))
        assertEquals(listOf(Paragraph(0, 7000, "one two three")), paragraphs)
    }

    @Test
    fun aPauseOverFiveSecondsStartsANewParagraph() {
        val paragraphs = splitParagraphs(listOf(word("one", 0, 500), word("two", 500 + Splitting.PARAGRAPH_GAP_MS + 1, 7000)))
        assertEquals(listOf(Paragraph(0, 500, "one"), Paragraph(5501, 7000, "two")), paragraphs)
    }

    @Test
    fun aPauseOfExactlyFiveSecondsStaysInTheParagraph() {
        assertEquals(5000L, Splitting.PARAGRAPH_GAP_MS)
        val paragraphs = splitParagraphs(listOf(word("one", 0, 500), word("two", 500 + Splitting.PARAGRAPH_GAP_MS, 7000)))
        assertEquals(1, paragraphs.size)
    }

    @Test
    fun theFirstParagraphStartsAtTheFirstWord() {
        val paragraphs = splitParagraphs(listOf(word("late", 10_000, 10_500)))
        assertEquals(10_000, paragraphs.single().startMs)
    }

    @Test
    fun theLimitCanBeTuned() {
        val words = listOf(word("a", 0, 100), word("b", 1400, 1500))
        assertEquals(1, splitParagraphs(words).size)
        assertEquals(2, splitParagraphs(words, paragraphGapMs = 1000).size)
    }

    @Test
    fun tokensWithALeadingSpaceMakeWords() {
        val tokens = listOf(" A", "sk", " not", " co", "un", "tr", "y", ".")
        val times = floatArrayOf(0f, 0.24f, 0.4f, 0.64f, 0.8f, 0.96f, 1.04f, 1.12f)
        val durations = floatArrayOf(0.24f, 0.16f, 0.24f, 0.16f, 0.16f, 0.08f, 0.08f, 0.08f)
        val words = WordTimings.fromTokens(tokens, times, durations, offsetMs = 1000, segmentEndMs = 2300)
        assertEquals(listOf("Ask", "not", "country."), words.map { it.text })
        assertEquals(1000L, words[0].startMs)
        assertEquals(1400L, words[1].startMs)
        assertEquals(1640L, words[2].startMs)
        assertEquals(2200L, words[2].endMs)
    }

    @Test
    fun theWordMarkAlsoStartsAWord() {
        val tokens = listOf("\u2581Hi", "\u2581there")
        val words = WordTimings.fromTokens(tokens, floatArrayOf(0f, 0.5f), floatArrayOf(), 0, 1000)
        assertEquals(listOf("Hi", "there"), words.map { it.text })
    }

    @Test
    fun aLongTokenDoesNotHideAPause() {
        val words = WordTimings.fromTokens(listOf(" so", " then"), floatArrayOf(0f, 8f), floatArrayOf(7f, 0.2f), 0, 9000)
        assertEquals(Splitting.MAX_TOKEN_MS, words[0].endMs)
        assertEquals(2, splitParagraphs(words).size)
    }

    @Test
    fun withoutTimestampsWordsAreSpreadOverTheSegment() {
        val words = WordTimings.fromTokens(listOf(" a", " b"), floatArrayOf(), floatArrayOf(), 1000, 3000)
        assertEquals(listOf(Word("a", 1000, 2000), Word("b", 2000, 3000)), words)
    }

    @Test
    fun wordsNeverOverlapTheNextWord() {
        val words = WordTimings.fromTokens(listOf(" a", " b"), floatArrayOf(0f, 0.1f), floatArrayOf(0.3f, 0.3f), 0, 1000)
        assertEquals(100L, words[0].endMs)
    }
}
