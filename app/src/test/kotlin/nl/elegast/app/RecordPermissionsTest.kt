package nl.elegast.app

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordPermissionsTest {
    private val mic = Manifest.permission.RECORD_AUDIO

    @Test
    fun theMicrophoneIsAskedForWhileItIsMissing() {
        assertTrue(microphoneMissing { false })
    }

    @Test
    fun nothingIsAskedForOnceTheMicrophoneIsGiven() {
        assertFalse(microphoneMissing { it == mic })
    }

    @Test
    fun onlyTheMicrophoneIsLookedAt() {
        // A note needs no notification permission: it must not wait for one, not even by looking at it.
        val looked = mutableListOf<String>()
        microphoneMissing { looked += it; true }
        assertEquals(listOf(mic), looked)
    }
}
