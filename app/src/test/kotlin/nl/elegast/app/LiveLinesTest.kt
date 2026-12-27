package nl.elegast.app

import nl.elegast.core.LiveText
import nl.elegast.core.NoteMode
import nl.elegast.core.TextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveLinesTest {
    @Test fun aLineIsFullForAWhileThenFadesOldestFaintestUntilItIsGone() {
        assertEquals(1f, LineAge.alpha(0), 0f)
        assertEquals(1f, LineAge.alpha(LineAge.FULL_MS), 0f)
        assertEquals(0.5f, LineAge.alpha((LineAge.FULL_MS + LineAge.SHOWN_MS) / 2), 0.001f)
        assertTrue(LineAge.alpha(LineAge.SHOWN_MS - 10_000) < LineAge.alpha(LineAge.SHOWN_MS - 20_000))
        assertEquals(0f, LineAge.alpha(LineAge.SHOWN_MS), 0f)
        assertEquals(0f, LineAge.alpha(10 * LineAge.SHOWN_MS), 0f)
    }

    @Test fun aTimeBeforeTheLineCountsAsNew() {
        assertEquals(1f, LineAge.alpha(-500), 0f)
    }

    @Test fun aLiveLineIsSaidAtTheRecordingStartPlusItsTime() {
        val live = LiveText("n1", NoteMode.NOTE, 1_000_000, listOf(TextLine(0, "One."), TextLine(4_500, "Two", "and")))
        val lines = recentLines(live)
        assertEquals(listOf(1_000_000L, 1_004_500L), lines.map { it.saidAtMillis })
        assertEquals("and", lines[1].tentative)
    }

    @Test fun aStampIsMinutesAndSecondsOrHoursInALongNote() {
        assertEquals("0:00", lineStamp(0))
        assertEquals("0:05", lineStamp(5_999))
        assertEquals("12:34", lineStamp(754_000))
        assertEquals("1:00:00", lineStamp(3_600_000))
        assertEquals("0:01:05", lineStamp(65_000, withHours = true))
    }
}
