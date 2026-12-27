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

/**
 * Plays the kept audio files of one note, the note and the recordings added to it, one after the other as one track.
 * They are prepared when the screen opens and released when the screen goes away. A file that cannot be played makes
 * the whole player fail, so the times of the text never point into the wrong part.
 */
internal class NoteAudioPlayer(private val paths: List<String>) {
    constructor(path: String) : this(listOf(path))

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
    private var players: List<MediaPlayer> = emptyList()
    private var durations = IntArray(0)
    private var prepared = 0

    /** The part that plays or plays next. */
    private var current = 0

    private fun startOf(part: Int): Int = (0 until part).sumOf { durations[it] }

    fun prepare() {
        if (players.isNotEmpty() || failed || paths.isEmpty()) return
        durations = IntArray(paths.size)
        prepared = 0
        val made = ArrayList<MediaPlayer>()
        try {
            paths.forEachIndexed { i, path ->
                val mp = MediaPlayer()
                made += mp
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                mp.setOnPreparedListener {
                    durations[i] = it.duration
                    if (++prepared == paths.size) {
                        durationMs = durations.sum()
                        ready = true
                    }
                }
                mp.setOnCompletionListener { next(i) }
                mp.setOnErrorListener { _, _, _ ->
                    fail()
                    true
                }
                mp.setDataSource(path)
                mp.prepareAsync()
            }
            players = made
        } catch (e: Exception) {
            made.forEach { it.release() }
            failed = true
        }
    }

    /** Part [i] ended: the next one plays from its start, or after the last the track goes back to the beginning. */
    private fun next(i: Int) {
        if (i != current) return
        try {
            if (i + 1 < players.size) {
                current = i + 1
                players[current].seekTo(0)
                if (playing) players[current].start()
            } else {
                playing = false
                current = 0
                players.forEach { it.seekTo(0) }
                positionMs = 0
            }
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    fun toggle() {
        if (!ready) return
        val mp = players.getOrNull(current) ?: return
        try {
            if (playing) mp.pause() else mp.start()
            playing = !playing
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    fun seekTo(ms: Int) {
        if (!ready) return
        try {
            var part = 0
            while (part < players.size - 1 && ms >= startOf(part + 1)) part++
            if (part != current) {
                if (playing) players[current].pause()
                current = part
                if (playing) players[current].start()
            }
            players[current].seekTo(ms - startOf(current))
            positionMs = ms
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    /** Reads the position while it plays. */
    fun tick() {
        if (!playing) return
        val mp = players.getOrNull(current) ?: return
        try {
            positionMs = startOf(current) + mp.currentPosition
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    fun pause() {
        if (!playing) return
        try {
            players.getOrNull(current)?.pause()
        } catch (e: IllegalStateException) {
            fail()
        }
        playing = false
    }

    fun release() {
        players.forEach { it.release() }
        players = emptyList()
        playing = false
        ready = false
        current = 0
    }

    private fun fail() {
        release()
        failed = true
    }
}

/**
 * Keeps one player for [paths] while the calling screen shows, so it plays on when its bar scrolls out of a list. It
 * pauses when the app goes to the background and is released when the screen goes away or the files change.
 */
@Composable
internal fun rememberNoteAudioPlayer(paths: List<String>): NoteAudioPlayer {
    val player = remember(paths) { NoteAudioPlayer(paths) }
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
    return player
}

/** A play and pause button, the place in the audio and the time, one fixed height whatever the state. */
@Composable
fun NoteAudioBar(path: String, modifier: Modifier = Modifier) {
    NoteAudioBar(rememberNoteAudioPlayer(listOf(path)), modifier)
}

/** The bar of a [player] that the screen keeps, see [rememberNoteAudioPlayer]. */
@Composable
internal fun NoteAudioBar(player: NoteAudioPlayer, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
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
