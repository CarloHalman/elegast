package nl.elegast.app

import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTapTest {
    @Test
    fun aTapWhileTheNoteStillStartsStopsIt() {
        assertTrue(widgetStops(RecordingState.Starting))
    }

    @Test
    fun aTapWhileRecordingStopsIt() {
        assertTrue(widgetStops(RecordingState.Recording("n1", 0, NoteMode.QUICK)))
    }

    @Test
    fun aTapWhileIdleStartsANote() {
        assertFalse(widgetStops(RecordingState.Idle))
    }
}
