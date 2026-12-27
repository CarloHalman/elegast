package nl.elegast.app

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusReactionTest {
    private var playing = true
    private var pauses = 0
    private var resumes = 0
    private var ducked = false

    private val reaction = FocusReaction(
        playing = { playing },
        pause = {
            pauses++
            playing = false
        },
        resume = {
            resumes++
            playing = true
        },
        duck = { ducked = it },
    )

    @Test fun aLastingLossPausesAndDoesNotComeBack() {
        reaction.onChange(AudioManager.AUDIOFOCUS_LOSS)
        reaction.onChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals(1, pauses)
        assertEquals(0, resumes)
        assertFalse(playing)
    }

    @Test fun aShortLossPausesAndGoesOnWhenTheFocusIsBack() {
        reaction.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(playing)

        reaction.onChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals(1, resumes)
        assertTrue(playing)
    }

    @Test fun aShortLossWhilePausedByTheUserStaysPaused() {
        playing = false

        reaction.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        reaction.onChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals(0, pauses)
        assertEquals(0, resumes)
    }

    @Test fun aSoundThatMayPlayOverItOnlyMakesItQuieter() {
        reaction.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(ducked)
        assertTrue(playing)

        reaction.onChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(ducked)
        assertEquals(0, pauses)
    }

    @Test fun aUserPauseCancelsTheResume() {
        reaction.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        reaction.forget()
        reaction.onChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals(0, resumes)
    }
}
