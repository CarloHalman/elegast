package nl.elegast.app

import android.app.AlarmManager
import android.app.Application
import android.app.job.JobScheduler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.Elegast
import nl.elegast.app.screens.resetAppGlobals
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPowerManager

/**
 * An app that is open or in the background with no recording and nothing to read costs the phone nothing: no alarm, no
 * job, no wake lock and no service. This runs the real core, which has no model here, so nothing waits to be read.
 */
@RunWith(AndroidJUnit4::class)
class IdleTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    // The activity gets the real core, not the fake an earlier test left behind.
    @Before fun useTheRealCore() = resetAppGlobals()

    @Test fun anIdleAppSchedulesNothing() {
        val elegast = Elegast.get(app)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        // The first queue run waits for an idle main thread; give it and the core's background start time to finish.
        repeat(10) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        activity.pause().stop()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(RecordingState.Idle, elegast.recordingState.value)
        assertEquals(0, shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)
        assertEquals(0, app.getSystemService(JobScheduler::class.java).allPendingJobs.size)
        assertNull(ShadowPowerManager.getLatestWakeLock())
        assertNull(shadowOf(app).nextStartedService)
        activity.destroy()
    }
}
