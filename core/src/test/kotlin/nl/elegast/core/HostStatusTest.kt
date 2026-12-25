package nl.elegast.core

import nl.elegast.core.internal.HostStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostStatusTest {
    @Test
    fun queuedNotesKeepTheServiceOnlyWhileTheyCanBeTranscribed() {
        assertTrue(HostStatus(RecordingState.Idle, 2, ModelState.Ready(1)).busy)
        // Without a model the notes wait. A service kept in the foreground for them would run for days.
        assertFalse(HostStatus(RecordingState.Idle, 2, ModelState.Missing).busy)
        assertFalse(HostStatus(RecordingState.Idle, 2, ModelState.Failed("broken")).busy)
        assertTrue(HostStatus(RecordingState.Idle, 2, ModelState.Downloading(1, 2)).busy)
    }

    @Test
    fun aRecordingAlwaysKeepsTheService() {
        assertTrue(HostStatus(RecordingState.Starting, 0, ModelState.Missing).busy)
        assertTrue(HostStatus(RecordingState.Recording("n1", 0), 0, ModelState.Missing).busy)
        assertFalse(HostStatus(RecordingState.Idle, 0, ModelState.Ready(1)).busy)
    }
}
