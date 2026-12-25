package nl.elegast.app

import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetTapTest {
    private val recording = RecordingState.Recording("n1", 0, NoteMode.QUICK)

    @Test
    fun aTapWhileTheNoteStillStartsStopsIt() {
        assertEquals(WidgetTap.STOP, widgetTap(shownRecording = true, RecordingState.Starting))
    }

    @Test
    fun aTapWhileRecordingStopsIt() {
        assertEquals(WidgetTap.STOP, widgetTap(shownRecording = true, recording))
        assertEquals(WidgetTap.STOP, widgetTap(shownRecording = false, recording))
    }

    @Test
    fun aTapWhileIdleStartsANote() {
        assertEquals(WidgetTap.START, widgetTap(shownRecording = false, RecordingState.Idle))
    }

    @Test
    fun aTapOnAWidgetStillShowingAStoppedRecordingOnlyShowsIdle() {
        assertEquals(WidgetTap.SHOW_IDLE, widgetTap(shownRecording = true, RecordingState.Idle))
    }
}
