package nl.elegast.app.screens

import nl.elegast.app.*

import android.media.MediaPlayer
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.AudioSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** The player of a note with its added parts, over the media player of Robolectric. */
@RunWith(AndroidJUnit4::class)
class NoteAudioPlayerTest {
    private val made = ArrayList<MediaPlayer>()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun media(path: String, ms: Int): String {
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path), ShadowMediaPlayer.MediaInfo(ms, 0))
        return path
    }

    private fun player(track: List<AudioSlot>) = NoteAudioPlayer(track) { MediaPlayer().also { made += it } }

    @Test fun aRecordingWithoutAudioKeepsItsPlaceSoTheTimesOfTheTextStayRight() {
        // The note's own audio went with the audio limits; the part recorded later kept its file.
        val p = player(listOf(AudioSlot(null, 5000), AudioSlot(media("/a/p1.ogg", 3000), 3000), AudioSlot(null, 2000)))
        p.prepare()
        idle()

        assertTrue(p.ready)
        // A recording at the end without audio adds no silence.
        assertEquals(8000, p.durationMs)
        p.seekTo(6000)
        idle()
        assertEquals(6000, p.positionMs)
        assertEquals(1000, made.single().currentPosition)
        // A place in the missing audio goes to the start of the audio after it.
        p.seekTo(2000)
        idle()
        assertEquals(5000, p.positionMs)
        assertEquals(0, made.single().currentPosition)
    }

    @Test fun aNoteWithManyPartsHoldsOnlyThePlayingAndTheNextRecordingOpen() {
        val track = (1..12).map { AudioSlot(media("/a/p$it.ogg", 1000), 1000) }
        val p = player(track)
        p.prepare()
        idle()

        assertTrue(p.ready)
        assertEquals(12_000, p.durationMs)
        assertEquals(2, p.openPlayers)
        p.seekTo(7_500)
        idle()
        assertEquals(2, p.openPlayers)
        assertEquals(7_500, p.positionMs)
        p.toggle()
        idle()
        assertTrue(p.playing)
        assertEquals(2, p.openPlayers)
    }
}
