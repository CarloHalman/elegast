package nl.elegast.core

import android.content.pm.ServiceInfo
import nl.elegast.core.internal.HostStatus
import org.junit.Assert.assertEquals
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
        assertTrue(HostStatus(RecordingState.Recording("n1", 0, NoteMode.QUICK), 0, ModelState.Missing).busy)
        assertFalse(HostStatus(RecordingState.Idle, 0, ModelState.Ready(1)).busy)
    }

    @Test
    fun pausedBackgroundWorkLetsTheServiceStopButNotDuringARecording() {
        // Android 15 wants a data sync service stopped once its daily time is up: entering the foreground again would crash.
        assertFalse(HostStatus(RecordingState.Idle, 2, ModelState.Ready(1), paused = true).busy)
        assertFalse(HostStatus(RecordingState.Idle, 0, ModelState.Downloading(1, 2), paused = true).busy)
        assertTrue(HostStatus(RecordingState.Recording("n1", 0, NoteMode.QUICK), 2, ModelState.Ready(1), paused = true).busy)
    }

    @Test
    fun aRecordingKeepsTheMicrophoneTypeWhileNotesWaitOrTheModelLoads() {
        // Background work that starts during a recording must not switch the service to data sync: the microphone would go silent.
        val microphone = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(microphone, HostStatus(RecordingState.Recording("n1", 0, NoteMode.QUICK), 3, ModelState.Ready(1)).foregroundType)
        assertEquals(microphone, HostStatus(RecordingState.Starting, 1, ModelState.Downloading(1, 2)).foregroundType)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, HostStatus(RecordingState.Idle, 3, ModelState.Ready(1)).foregroundType)
    }

    @Test
    fun theSpeakerModelsKeepTheServiceOnWhileTheyDownload() {
        assertTrue(HostStatus(RecordingState.Idle, 0, ModelState.Missing, speakers = ModelState.Downloading(1, 2)).busy)
        assertFalse(HostStatus(RecordingState.Idle, 0, ModelState.Missing, speakers = ModelState.Ready(1)).busy)
        assertFalse(HostStatus(RecordingState.Idle, 0, ModelState.Missing, paused = true, speakers = ModelState.Downloading(1, 2)).busy)
    }
}
