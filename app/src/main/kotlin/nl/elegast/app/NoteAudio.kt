package nl.elegast.app

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.clock
import androidx.compose.ui.res.stringResource

/** Plays the kept audio file of one note. It is prepared when the screen opens and released when the screen goes away. */
internal class NoteAudioPlayer(private val path: String) {
    var ready by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var positionMs by mutableIntStateOf(0)
        private set
    var durationMs by mutableIntStateOf(0)
        private set
    private var player: MediaPlayer? = null

    fun prepare() {
        if (player != null || failed) return
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setOnPreparedListener {
                durationMs = it.duration
                ready = true
            }
            mp.setOnCompletionListener {
                playing = false
                positionMs = 0
            }
            mp.setOnErrorListener { _, _, _ ->
                fail()
                true
            }
            mp.setDataSource(path)
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) {
            mp.release()
            failed = true
        }
    }

    fun toggle() {
        val mp = player?.takeIf { ready } ?: return
        try {
            if (playing) mp.pause() else mp.start()
            playing = !playing
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    fun seekTo(ms: Int) {
        val mp = player?.takeIf { ready } ?: return
        try {
            mp.seekTo(ms)
            positionMs = ms
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    /** Reads the position while it plays. */
    fun tick() {
        val mp = player?.takeIf { playing } ?: return
        try {
            positionMs = mp.currentPosition
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    fun pause() {
        if (!playing) return
        try {
            player?.pause()
        } catch (e: IllegalStateException) {
            fail()
        }
        playing = false
    }

    fun release() {
        player?.release()
        player = null
        playing = false
        ready = false
    }

    private fun fail() {
        release()
        failed = true
    }
}

/** A play and pause button, the place in the audio and the time, one fixed height whatever the state. */
@Composable
fun NoteAudioBar(path: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val player = remember(path) { NoteAudioPlayer(path) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        player.prepare()
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(player, player.playing) {
        while (player.playing) {
            player.tick()
            delay(200)
        }
    }
    Row(
        modifier.fillMaxWidth().clip(m.partShape).background(p.surface).heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconBtn(
            if (player.playing) Icons.Pause else Icons.Play,
            stringResource(if (player.playing) R.string.audio_pause else R.string.audio_play),
            player::toggle,
            tint = p.accentText,
            enabled = player.ready,
        )
        Slider(
            value = player.positionMs.toFloat(),
            onValueChange = { player.seekTo(it.toInt()) },
            valueRange = 0f..maxOf(player.durationMs, 1).toFloat(),
            enabled = player.ready,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.border, disabledThumbColor = p.border, disabledActiveTrackColor = p.border, disabledInactiveTrackColor = p.border),
        )
        AudioTime(if (player.failed) stringResource(R.string.audio_none) else clock(player.positionMs.toLong()) + " / " + clock(player.durationMs.toLong()))
    }
}

/**
 * The time of the audio bar, or its failure text. It is at least 112 dp wide, so the slider does not move when the state
 * changes, and it grows with its text, so a long recording or a large font never clips it. The digits have one width each.
 */
@Composable
internal fun AudioTime(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.widthIn(min = 112.dp).padding(end = 8.dp),
        color = LocalPalette.current.muted,
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
    )
}
