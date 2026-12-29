package nl.elegast.core

import nl.elegast.core.internal.Paragraph
import nl.elegast.core.internal.Splitting
import nl.elegast.core.internal.Word
import nl.elegast.core.internal.splitParagraphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The paragraph rule with made up word timings: a breath never splits, a short gap splits after a sentence, a long gap always. */
class ParagraphRuleTest {
    /** Two words with [gapMs] of silence between them, the first one being [first]. */
    private fun pair(first: String, gapMs: Long): List<Paragraph> =
        splitParagraphs(listOf(Word(first, 0, 400), Word("next", 400 + gapMs, 800 + gapMs)))

    @Test
    fun theTuningHoldsTheDefaultValues() {
        assertEquals(800L, Splitting.BREATH_MS)
        assertEquals(1500L, Splitting.SHORT_GAP_MS)
        assertEquals(3000L, Splitting.LONG_GAP_MS)
    }

    @Test
    fun aBreathNeverSplits() {
        assertEquals(1, pair("done.", 799).size)
        assertEquals(1, pair("done", 799).size)
        assertEquals(1, pair("done.", 0).size)
    }

    @Test
    fun aMediumPauseAfterAnUnfinishedSentenceDoesNotSplit() {
        assertEquals(1, pair("and", 800).size)
        assertEquals(1, pair("and,", 1499).size)
        assertEquals(1, pair("and", 2999).size)
    }

    @Test
    fun aShortGapAfterTheEndOfASentenceSplits() {
        assertEquals(2, pair("done.", 1500).size)
        assertEquals(2, pair("really?", 2000).size)
        assertEquals(2, pair("wow!", 2999).size)
    }

    @Test
    fun aShortGapJustBelowTheLimitDoesNotSplit() {
        assertEquals(1, pair("done.", 1499).size)
    }

    @Test
    fun aLongGapAlwaysSplits() {
        assertEquals(2, pair("and", 3000).size)
        assertEquals(2, pair("done.", 3000).size)
        assertEquals(2, pair("and,", 9000).size)
    }

    @Test
    fun aClosingQuoteOrBracketAfterTheEndStillEndsTheSentence() {
        assertEquals(2, pair("said.\"", 1600).size)
        assertEquals(2, pair("(really?)", 1600).size)
        assertEquals(1, pair("said\"", 1600).size)
    }

    @Test
    fun aCommaOrColonDoesNotEndASentence() {
        assertFalse(Splitting.endsSentence("so,"))
        assertFalse(Splitting.endsSentence("so:"))
        assertFalse(Splitting.endsSentence(""))
        assertTrue(Splitting.endsSentence("so. "))
    }

    @Test
    fun aTrainOfThoughtStaysTogetherOverSeveralSentences() {
        val words = listOf(
            Word("First", 0, 300), Word("thing.", 350, 700),
            Word("Second", 1000, 1300), Word("thing.", 1350, 1700), // 300 ms: a breath
            Word("Then", 3300, 3600), Word("a", 3650, 3800), Word("pause", 3850, 4200), Word("and", 6900, 7100), // 2.7 s, no sentence end
            Word("more.", 7150, 7500),
            Word("A", 10_600, 10_700), Word("new", 10_750, 11_000), Word("thought.", 11_050, 11_500), // 3.1 s
        )
        assertEquals(
            listOf(
                Paragraph(0, 1700, "First thing. Second thing."),
                Paragraph(3300, 7500, "Then a pause and more."),
                Paragraph(10_600, 11_500, "A new thought."),
            ),
            splitParagraphs(words),
        )
    }

    @Test
    fun theLimitsCanBeTuned() {
        val words = listOf(Word("done.", 0, 400), Word("next", 1400, 1800))
        assertEquals(1, splitParagraphs(words).size)
        assertEquals(2, splitParagraphs(words, shortGapMs = 900, longGapMs = 2000).size)
    }
}
