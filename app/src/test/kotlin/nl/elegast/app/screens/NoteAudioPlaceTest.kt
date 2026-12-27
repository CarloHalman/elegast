package nl.elegast.app.screens

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.NoteAudioPlayer
import nl.elegast.app.rememberNoteAudioPlayer
import nl.elegast.core.AudioSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** The place in the audio of a note when its track grows or the note changes (#135). */
@RunWith(AndroidJUnit4::class)
class NoteAudioPlaceTest {
    @get:Rule val rule = createComposeRule()

    private fun media(path: String, ms: Int): AudioSlot {
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path), ShadowMediaPlayer.MediaInfo(ms, 0))
        return AudioSlot(path, ms.toLong())
    }

    private fun settle() {
        rule.runOnIdle { shadowOf(Looper.getMainLooper()).idle() }
        rule.waitForIdle()
    }

    @Test fun anAddedPartKeepsThePlaceAndAnotherNoteStartsAtTheBeginning() {
        val first = media("/n/a1.ogg", 10_000)
        val part = media("/n/a2.ogg", 5_000)
        val other = media("/n/b1.ogg", 8_000)
        var key by mutableStateOf("a")
        var track by mutableStateOf(listOf(first))
        lateinit var player: NoteAudioPlayer
        rule.setScreen { player = rememberNoteAudioPlayer(key, track) }
        settle()
        assertTrue(player.ready)
        rule.runOnIdle { player.seekTo(4_000) }
        settle()
        assertEquals(4_000, player.positionMs)
        val before = player

        track = listOf(first, part)
        settle()

        assertNotSame(before, player)
        assertTrue(player.ready)
        assertEquals(15_000, player.durationMs)
        assertEquals(4_000, player.positionMs)

        key = "b"
        track = listOf(other)
        settle()

        assertTrue(player.ready)
        assertEquals(0, player.positionMs)
    }
}
