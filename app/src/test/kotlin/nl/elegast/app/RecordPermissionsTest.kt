package nl.elegast.app

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordPermissionsTest {
    private val mic = Manifest.permission.RECORD_AUDIO
    private val notifications = Manifest.permission.POST_NOTIFICATIONS

    @Test
    fun aFreshInstallAsksForBothInOneRequest() {
        assertEquals(listOf(mic, notifications), missingRecordPermissions(36) { false })
    }

    @Test
    fun onlyTheMissingOnesAreAsked() {
        assertEquals(listOf(notifications), missingRecordPermissions(36) { it == mic })
        assertEquals(listOf(mic), missingRecordPermissions(36) { it == notifications })
        assertEquals(emptyList<String>(), missingRecordPermissions(36) { true })
    }

    @Test
    fun beforeAndroid13NotificationsNeedNoPermission() {
        assertEquals(listOf(mic), missingRecordPermissions(32) { false })
    }
}
