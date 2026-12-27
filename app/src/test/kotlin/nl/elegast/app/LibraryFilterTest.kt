package nl.elegast.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryFilterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Europe/Amsterdam")

    @Test
    fun anEmptyFilterHasNothingActive() {
        val f = LibraryFilter()
        assertEquals(0, f.activeCount)
    }

    @Test
    fun theDateRangeCountsAsOnePart() {
        val f = LibraryFilter(tagIds = setOf("a", "b"), from = LocalDate.of(2026, 12, 1), to = LocalDate.of(2026, 12, 5), languages = setOf("nl"))
        assertEquals(3, f.activeCount)
        assertEquals(4, f.copy(modes = setOf(NoteMode.MEETING)).activeCount)
    }

    @Test
    fun theDateRangeGoesToTheCoreAsDays() {
        val core = LibraryFilter(from = LocalDate.of(2026, 12, 14), to = LocalDate.of(2026, 12, 25)).toCore()
        assertEquals(LocalDate.of(2026, 12, 14), core.fromDate)
        assertEquals(LocalDate.of(2026, 12, 25), core.toDate)
    }

    @Test
    fun openEndedRangesStayOpen() {
        val core = LibraryFilter(from = LocalDate.of(2026, 12, 14)).toCore()
        assertNull(core.toDate)
        assertNull(LibraryFilter().toCore().fromDate)
    }

    @Test
    fun tagsAndModeGoToTheCore() {
        val core = LibraryFilter(tagIds = setOf("x"), modes = setOf(NoteMode.MEETING)).toCore()
        assertEquals(setOf("x"), core.tagIds)
        assertEquals(setOf(NoteMode.MEETING), core.modes)
    }

    @Test
    fun languageGoesToTheCore() {
        assertEquals(setOf("nl"), LibraryFilter(languages = setOf("nl")).toCore().languages)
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
        assertEquals("Today", dayLabel(context, now - 3_600_000, 3600, now, zone))
        assertEquals("Yesterday", dayLabel(context, now - day, 3600, now, zone))
        assertEquals("Mon 21 Dec", dayLabel(context, now - 4 * day, 3600, now, zone))
        assertEquals("25 Dec 2025", dayLabel(context, now - 365 * day, 3600, now, zone))
    }

    @Test
    fun oneNoteIsSingular() {
        assertEquals("0 notes", noteCount(context, 0))
        assertEquals("1 note", noteCount(context, 1))
        assertEquals("2 notes", noteCount(context, 2))
    }

    @Test
    fun aNoteWithoutTitleSaysWhatItWaitsFor() {
        assertEquals("Plan for the week", listTitle(context, "Plan for the week", NoteStatus.PENDING))
        assertEquals("(recording)", listTitle(context, "", NoteStatus.RECORDING))
        assertEquals("(not transcribed yet)", listTitle(context, "", NoteStatus.PENDING))
        assertEquals("(not transcribed yet)", listTitle(context, "", NoteStatus.TRANSCRIBING))
        assertEquals("(not transcribed yet)", listTitle(context, "", NoteStatus.FAILED))
        assertEquals("(no speech)", listTitle(context, "", NoteStatus.DONE))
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

    @Test
    fun aRotationKeepsEveryPartOfTheFilter() {
        val filter = LibraryFilter(setOf("t1", "t2"), LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 9), setOf(NoteMode.QUICK), setOf("nl"))

        assertEquals(filter, LibraryFilter.fromSaved(filter.toSaved()))
    }

    @Test
    fun aRotationKeepsAnEmptyFilterEmpty() {
        assertEquals(LibraryFilter(), LibraryFilter.fromSaved(LibraryFilter().toSaved()))
    }
}
