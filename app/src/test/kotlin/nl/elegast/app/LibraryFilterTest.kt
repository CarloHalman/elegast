package nl.elegast.app

import java.time.LocalDate
import java.time.ZoneId
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilterTest {
    private val zone = ZoneId.of("Europe/Amsterdam")

    private fun note(language: String?, created: Long = 0) =
        NoteSummary("id", "t", created, 3600, 1000, NoteMode.QUICK, language, NoteStatus.DONE, null)

    @Test
    fun anEmptyFilterHasNothingActive() {
        val f = LibraryFilter()
        assertEquals(0, f.activeCount)
        assertTrue(f.matches(note("en")))
        assertTrue(f.matches(note(null)))
    }

    @Test
    fun theDateRangeCountsAsOnePart() {
        val f = LibraryFilter(tagIds = setOf("a", "b"), from = LocalDate.of(2026, 12, 1), to = LocalDate.of(2026, 12, 5), language = "nl")
        assertEquals(3, f.activeCount)
        assertEquals(4, f.copy(mode = NoteMode.MEETING).activeCount)
    }

    @Test
    fun theDateRangeCoversWholeDaysInTheLocalZone() {
        val core = LibraryFilter(from = LocalDate.of(2026, 12, 14), to = LocalDate.of(2026, 12, 25)).toCore(zone)
        // 14 Dec 00:00 at +01:00 is 13 Dec 23:00 UTC
        assertEquals(1_797_202_800_000L, core.fromMillis)
        // 25 Dec 23:59:59.999 at +01:00
        assertEquals(1_798_239_599_999L, core.toMillis)
    }

    @Test
    fun openEndedRangesStayOpen() {
        val core = LibraryFilter(from = LocalDate.of(2026, 12, 14)).toCore(zone)
        assertNull(core.toMillis)
        assertNull(LibraryFilter().toCore(zone).fromMillis)
    }

    @Test
    fun tagsAndModeGoToTheCore() {
        val core = LibraryFilter(tagIds = setOf("x"), mode = NoteMode.MEETING).toCore(zone)
        assertEquals(setOf("x"), core.tagIds)
        assertEquals(NoteMode.MEETING, core.mode)
    }

    @Test
    fun languageFiltersTheList() {
        val f = LibraryFilter(language = "nl")
        assertTrue(f.matches(note("nl")))
        assertFalse(f.matches(note("en")))
        assertFalse(f.matches(note(null)))
    }

    @Test
    fun languageNamesAreNative() {
        assertEquals("Nederlands", languageName("nl"))
        assertEquals("English", languageName("en"))
    }

    @Test
    fun dayLabelsSayTodayAndYesterday() {
        // 2026-12-25 12:00 UTC
        val now = 1_798_200_000_000L
        val day = 86_400_000L
        assertEquals("Today", dayLabel(now - 3_600_000, 3600, now, zone))
        assertEquals("Yesterday", dayLabel(now - day, 3600, now, zone))
        assertEquals("Mon 21 Dec", dayLabel(now - 4 * day, 3600, now, zone))
        assertEquals("25 Dec 2025", dayLabel(now - 365 * day, 3600, now, zone))
    }

    @Test
    fun pickerDatesRoundTrip() {
        val d = LocalDate.of(2026, 12, 25)
        assertEquals(d, pickerMillisToDate(d.toPickerMillis()))
    }

    @Test
    fun timeLabelUsesTheNoteOffset() {
        // 2026-12-25T13:07:33Z
        assertEquals("14:07", timeLabel(1_798_204_053_000L, 3600))
        assertEquals("13:07", timeLabel(1_798_204_053_000L, 0))
    }

    @Test
    fun aBackwardRangeSwaps() {
        val a = LocalDate.of(2026, 12, 1)
        val b = LocalDate.of(2026, 12, 9)
        assertEquals(a to b, orderedRange(b, a))
        assertEquals(a to b, orderedRange(a, b))
        assertEquals(null to b, orderedRange(null, b))
    }
}
