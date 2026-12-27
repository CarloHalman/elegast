package nl.elegast.core

import nl.elegast.core.internal.SpeakerMerge
import nl.elegast.core.internal.SpeakerTurn
import nl.elegast.core.internal.Word
import org.junit.Assert.assertEquals
import org.junit.Test

/** Words go to the speaker whose turn they overlap most, and a change of speaker starts a paragraph. */
class SpeakerMergeTest {
    /** Alternating text and time span: words("Hi", 0L..300L, "there", 300L..600L). */
    private fun words(vararg parts: Any): List<Word> = parts.toList().chunked(2).map { (text, span) -> Word(text as String, (span as LongRange).first, span.last) }

    private val hello = words("Hello", 0L..400L, "there", 450L..900L, "Hi", 1000L..1300L, "how", 1350L..1600L, "are", 1650L..1800L, "you", 1850L..2100L)

    @Test
    fun theSpeakerWithTheLongestOverlapGetsTheWord() {
        val turns = listOf(SpeakerTurn(0, 950, "a"), SpeakerTurn(950, 2200, "b"))
        assertEquals(
            listOf("Speaker 1", "Speaker 1", "Speaker 2", "Speaker 2", "Speaker 2", "Speaker 2"),
            SpeakerMerge.labelWords(hello, turns),
        )
    }

    @Test
    fun speakersAreNumberedInTheOrderTheyFirstSpeakNotByTheirId() {
        val turns = listOf(SpeakerTurn(0, 950, "7"), SpeakerTurn(950, 2200, "2"))
        assertEquals("Speaker 1", SpeakerMerge.labelWords(hello, turns).first())
        assertEquals("Speaker 2", SpeakerMerge.labelWords(hello, turns).last())
    }

    @Test
    fun aSpeakerChangeStartsAParagraphEvenWithoutAPause() {
        val turns = listOf(SpeakerTurn(0, 950, "a"), SpeakerTurn(950, 2200, "b"))
        val paragraphs = SpeakerMerge.paragraphs(hello, turns)
        assertEquals(listOf("Hello there", "Hi how are you"), paragraphs.map { it.paragraph.text })
        assertEquals(listOf("Speaker 1", "Speaker 2"), paragraphs.map { it.speaker })
        assertEquals(1000L, paragraphs[1].paragraph.startMs)
        assertEquals(2100L, paragraphs[1].paragraph.endMs)
    }

    @Test
    fun theSameSpeakerKeepsOneParagraphAndKeepsEveryWord() {
        val turns = listOf(SpeakerTurn(0, 2200, "a"))
        val paragraphs = SpeakerMerge.paragraphs(hello, turns)
        assertEquals(listOf("Hello there Hi how are you"), paragraphs.map { it.paragraph.text })
        assertEquals(listOf("Speaker 1"), paragraphs.map { it.speaker })
    }

    @Test
    fun aLongSilenceStillSplitsTheSameSpeaker() {
        val spaced = words("One.", 0L..500L, "Two.", 6000L..6500L)
        val paragraphs = SpeakerMerge.paragraphs(spaced, listOf(SpeakerTurn(0, 7000, "a")))
        assertEquals(listOf("One.", "Two."), paragraphs.map { it.paragraph.text })
        assertEquals(listOf("Speaker 1", "Speaker 1"), paragraphs.map { it.speaker })
    }

    @Test
    fun aSingleWordThatSlippedToAnotherSpeakerGoesBack() {
        val turns = listOf(SpeakerTurn(0, 1900, "a"), SpeakerTurn(1900, 2100, "b"))
        // "are" ends at 1800 but its turn says b for a moment in the middle.
        val slip = listOf(SpeakerTurn(0, 1600, "a"), SpeakerTurn(1650, 1800, "b"), SpeakerTurn(1850, 2200, "a"))
        assertEquals(setOf("Speaker 1"), SpeakerMerge.labelWords(hello, slip).toSet())
        assertEquals(2, SpeakerMerge.labelWords(hello, turns).toSet().size)
    }

    @Test
    fun aWordBetweenTwoTurnsTakesTheNearestOneAndAFarWordTheOneBefore() {
        val turns = listOf(SpeakerTurn(0, 300, "a"), SpeakerTurn(2000, 2500, "b"))
        val spoken = words("near", 310L..330L, "gap", 1000L..1100L, "late", 2000L..2400L)
        assertEquals(listOf("Speaker 1", "Speaker 1", "Speaker 2"), SpeakerMerge.labelWords(spoken, turns))
    }

    @Test
    fun withoutTurnsThereAreNoLabelsAndTheParagraphsAreTheOrdinaryOnes() {
        val paragraphs = SpeakerMerge.paragraphs(hello, emptyList())
        assertEquals(listOf("Hello there Hi how are you"), paragraphs.map { it.paragraph.text })
        assertEquals(listOf(null), paragraphs.map { it.speaker })
    }

    @Test
    fun noWordsGiveNoParagraphs() {
        assertEquals(emptyList<Any>(), SpeakerMerge.paragraphs(emptyList(), listOf(SpeakerTurn(0, 1000, "a"))))
    }

    @Test
    fun aSegmentGivesTheNumberOfItsSpeakerForTheScreen() {
        fun segment(speaker: String?) = Segment(0, 0, 1000, speaker, "Hi")
        assertEquals(3, segment(SpeakerMerge.label(3)).speakerNumber)
        assertEquals(12, segment("Speaker 12").speakerNumber)
        // A name that is not the core's own numbering has no number: the screen shows it as it is.
        assertEquals(null, segment("Anna").speakerNumber)
        assertEquals(null, segment("Speaker x").speakerNumber)
        assertEquals(null, segment(null).speakerNumber)
    }
}
