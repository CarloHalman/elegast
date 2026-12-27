package nl.elegast.app

import nl.elegast.core.LiveText
import nl.elegast.core.Note
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.Segment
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
        val lines = recentLines(live, null)
        assertEquals(listOf(1_000_000L, 1_004_500L), lines.map { it.saidAtMillis })
        assertEquals("and", lines[1].tentative)
        assertEquals(listOf(null, null), lines.map { it.speaker })
    }

    @Test fun aReadMeetingGivesItsSavedLinesWithTheirSpeakers() {
        val live = LiveText("m1", NoteMode.MEETING, 1_000_000, listOf(TextLine(0, "live words")))
        val saved = meeting("m1", NoteStatus.DONE)
        val lines = recentLines(live, saved)
        assertEquals(listOf("Shall we start?", "Yes.", "Fine"), lines.map { it.text })
        assertEquals(listOf("Speaker 1", "Speaker 1", "Speaker 2"), lines.map { it.speaker })
        assertEquals(listOf(1, 1, 2), lines.map { it.speakerNumber })
        assertEquals(1_002_000L, lines[1].saidAtMillis)
        // Not read yet, or another note: the live lines stay.
        assertEquals(listOf("live words"), recentLines(live, meeting("m1", NoteStatus.TRANSCRIBING)).map { it.text })
        assertEquals(listOf("live words"), recentLines(live, meeting("other", NoteStatus.DONE)).map { it.text })
    }

    @Test fun aStampIsMinutesAndSecondsOrHoursInALongNote() {
        assertEquals("0:00", lineStamp(0))
        assertEquals("0:05", lineStamp(5_999))
        assertEquals("12:34", lineStamp(754_000))
        assertEquals("1:00:00", lineStamp(3_600_000))
        assertEquals("0:01:05", lineStamp(65_000, withHours = true))
    }

    private fun meeting(id: String, status: NoteStatus) = Note(
        NoteSummary(id, "Standup", 1_000_000, 0, 10_000, NoteMode.MEETING, "en", status, null),
        listOf(
            Segment(0, 0, 3_000, "Speaker 1", "Shall we start? Yes.", listOf(TextLine(0, "Shall we start?"), TextLine(2_000, "Yes."))),
            Segment(1, 4_000, 6_000, "Speaker 2", "Fine"),
        ),
    )
}
