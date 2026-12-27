package nl.elegast.app

import nl.elegast.core.TextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LiveLinesTest {
    @Test fun aLineIsFullForAWhileThenFadesToNothing() {
        assertEquals(1f, LineFade.alpha(0), 0f)
        assertEquals(1f, LineFade.alpha(LineFade.HOLD_MS), 0f)
        assertEquals(0.5f, LineFade.alpha(LineFade.HOLD_MS + LineFade.FADE_MS / 2), 0.001f)
        assertEquals(0f, LineFade.alpha(LineFade.HOLD_MS + LineFade.FADE_MS), 0f)
        assertEquals(0f, LineFade.alpha(10 * (LineFade.HOLD_MS + LineFade.FADE_MS)), 0f)
    }

    @Test fun aTimeBeforeTheChangeCountsAsNew() {
        assertEquals(1f, LineFade.alpha(-500), 0f)
    }

    @Test fun aLineKeepsItsTimeWhileItsTextIsTheSame() {
        val lines = LiveLines()
        val first = lines.update(listOf(TextLine(0, "one")), 100)
        val second = lines.update(listOf(TextLine(0, "one"), TextLine(3_000, "two")), 5_000)
        assertEquals(100L, second[0].changedAtMillis)
        assertEquals(5_000L, second[1].changedAtMillis)
        assertSame(first[0], second[0])
    }

    @Test fun aLineThatGrowsStartsAgain() {
        val lines = LiveLines()
        lines.update(listOf(TextLine(0, "one")), 100)
        val grown = lines.update(listOf(TextLine(0, "one two")), 4_000)
        assertEquals(4_000L, grown.single().changedAtMillis)
    }

    @Test fun aStampIsMinutesAndSecondsOrHoursInALongNote() {
        assertEquals("0:00", lineStamp(0))
        assertEquals("0:05", lineStamp(5_999))
        assertEquals("12:34", lineStamp(754_000))
        assertEquals("1:00:00", lineStamp(3_600_000))
        assertEquals("0:01:05", lineStamp(65_000, withHours = true))
    }

    @Test fun clearForgetsEveryLine() {
        val lines = LiveLines()
        lines.update(listOf(TextLine(0, "one")), 100)
        lines.clear()
        assertEquals(7L, lines.update(listOf(TextLine(0, "one")), 7).single().changedAtMillis)
    }
}
