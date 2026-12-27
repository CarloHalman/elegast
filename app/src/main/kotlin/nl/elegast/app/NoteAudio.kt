package nl.elegast.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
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
import nl.elegast.core.AudioSlot
import androidx.compose.ui.res.stringResource

/** How loud the audio plays while another app talks over it. */
private const val DUCKED_VOLUME = 0.2f

/** How often the position of a playing track is read, in milliseconds. */
private const val POSITION_TICK_MS = 200L

/**
 * What the player does when another app takes the audio focus or gives it back: a call or another player makes it
 * pause (and it stays paused after a lasting loss), a short loss of it pauses it and it goes on when the focus is back,
 * and a sound that may play over it only makes it quieter.
 */
internal class FocusReaction(
    private val playing: () -> Boolean,
    private val pause: () -> Unit,
    private val resume: () -> Unit,
    private val duck: (Boolean) -> Unit,
    /** The focus is gone for good: the request is of no use any more and must be let go, so the next play asks again. */
    private val lost: () -> Unit = {},
) {
    private var resumeOnGain = false

    fun onChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnGain = false
                if (playing()) pause()
                lost()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnGain = playing()
                if (resumeOnGain) pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> duck(true)
            AudioManager.AUDIOFOCUS_GAIN -> {
                duck(false)
                if (resumeOnGain) {
                    resumeOnGain = false
                    resume()
                }
            }
        }
    }

    /** The user paused or the track ended: nothing is resumed when the focus comes back. */
    fun forget() {
        resumeOnGain = false
    }
}

/**
 * Plays one note as one track: the note and the recordings added to it, one after the other ([Note.audioTrack]). The track
 * counts with the length of each recording as saved, a recording without audio included, so the times of the text always
 * point at the right place: a gap is skipped while playing, and a seek into it goes to the next audio. Only the recording
 * that plays and the next one with audio hold a media player, so a note with many parts never runs out of decoders.
 * A file that cannot be played makes the whole player fail. Playing holds the audio focus, see [FocusReaction]. Once
 * ready it goes to [startAtMs], the place it was at before the screen turned: it waits there, paused. [makePlayer] is
 * for the tests.
 */
internal class NoteAudioPlayer(
    track: List<AudioSlot>,
    private val audio: AudioManager? = null,
    private val startAtMs: Int = 0,
    private val makePlayer: () -> MediaPlayer = ::MediaPlayer,
) {
    constructor(path: String) : this(listOf(AudioSlot(path, 0)))

    // Recordings at the end without audio, such as a part still waiting to be written, add no silence to the track.
    private val slots = track.subList(0, track.indexOfLast { it.path != null } + 1)
    private val lengths = IntArray(slots.size) { slots[it].durationMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt() }

    var ready by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var positionMs by mutableIntStateOf(0)
        private set
    var durationMs by mutableIntStateOf(lengths.sum())
        private set
    private val players = arrayOfNulls<MediaPlayer>(slots.size)
    private val prepared = BooleanArray(slots.size)

    /** The recording that plays or plays next: always one with audio once prepared. */
    private var current = 0

    /** Where in [current] to start once its player is prepared. */
    private var startInCurrent = 0

    /** True once the first recording was prepared and the start place was applied. */
    private var started = false

    /** The volume of every player: lower while another app talks over it. */
    private var volume = 1f

    private val reaction = FocusReaction(
        playing = { playing },
        pause = { pause(keepFocus = true) },
        resume = { if (inForeground && requestFocus()) play() },
        duck = { on ->
            volume = if (on) DUCKED_VOLUME else 1f
            players.forEach { it?.setVolume(volume, volume) }
        },
        lost = ::abandonFocus,
    )
    private var focusRequest: AudioFocusRequest? = null

    /** False while the app is out of view: nothing starts then, whatever the focus does. */
    private var inForeground = true

    /** True when the audio focus is ours, or there is no audio manager to ask. */
    private fun requestFocus(): Boolean {
        val manager = audio ?: return true
        if (focusRequest != null) return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener({ change -> reaction.onChange(change) }, Handler(Looper.getMainLooper()))
            .build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focusRequest = request
        return true
    }

    /** The focus changed as [AudioManager] reports it. For the tests. */
    internal fun onFocusChange(change: Int) = reaction.onChange(change)

    private fun abandonFocus() {
        reaction.forget()
        val request = focusRequest ?: return
        focusRequest = null
        audio?.abandonAudioFocusRequest(request)
    }

    private fun startOf(slot: Int): Int = (0 until slot).sumOf { lengths[it] }

    /** The first recording with audio from [slot] on, or null. */
    private fun audioFrom(slot: Int): Int? = (slot until slots.size).firstOrNull { slots[it].path != null }

    fun prepare() {
        if (failed || players.any { it != null }) return
        current = audioFrom(0) ?: return
        startInCurrent = 0
        keepAround()
    }

    /** Opens the player of [current] and of the next recording with audio, and lets go of every other one. */
    private fun keepAround() {
        val next = audioFrom(current + 1)
        for (i in players.indices) if (i != current && i != next) close(i)
        open(current)
        next?.let(::open)
    }

    private fun open(slot: Int) {
        if (players[slot] != null || failed) return
        val path = slots[slot].path ?: return
        val mp = makePlayer()
        players[slot] = mp
        try {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            if (volume != 1f) mp.setVolume(volume, volume)
            mp.setOnPreparedListener { prepared(slot, it) }
            mp.setOnCompletionListener { if (players[slot] === it) next(slot) }
            mp.setOnErrorListener { player, _, _ ->
                if (players[slot] === player) fail()
                true
            }
            mp.setDataSource(path)
            mp.prepareAsync()
        } catch (e: Exception) {
            fail()
        }
    }

    private fun prepared(slot: Int, mp: MediaPlayer) {
        if (players[slot] !== mp) return
        prepared[slot] = true
        // A recording whose length was not saved, such as one recovered from its audio alone, counts as long as its file.
        if (lengths[slot] == 0) {
            lengths[slot] = mp.duration.coerceAtLeast(0)
            durationMs = lengths.sum()
        }
        if (slot != current) return
        try {
            if (startInCurrent > 0) mp.seekTo(startInCurrent)
            if (playing) mp.start()
            ready = true
        } catch (e: IllegalStateException) {
            fail()
            return
        }
        if (!started) {
            started = true
            if (startAtMs > 0) seekTo(startAtMs.coerceAtMost(durationMs))
        }
    }

    private fun close(slot: Int) {
        players[slot]?.release()
        players[slot] = null
        prepared[slot] = false
    }

    /** Recording [slot] ended: the next one with audio plays from its start, or after the last the track goes back to the beginning. */
    private fun next(slot: Int) {
        if (slot != current) return
        val following = audioFrom(slot + 1)
        moveTo(following ?: audioFrom(0) ?: return, 0)
        if (following == null) {
            playing = false
            abandonFocus()
            positionMs = 0
        } else {
            positionMs = startOf(following)
            startPlayingCurrent()
        }
    }

    /** Makes [slot] the current recording, to start at [offsetMs] in it. */
    private fun moveTo(slot: Int, offsetMs: Int) {
        if (slot != current) {
            pauseCurrent()
            current = slot
            keepAround()
        }
        startInCurrent = offsetMs
        if (prepared[current]) {
            try {
                players[current]?.seekTo(offsetMs)
            } catch (e: IllegalStateException) {
                fail()
            }
        }
    }

    private fun startPlayingCurrent() {
        if (!playing || !prepared[current]) return
        try {
            players[current]?.start()
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    private fun pauseCurrent() {
        if (!prepared[current]) return
        try {
            players[current]?.let { if (it.isPlaying) it.pause() }
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    fun toggle() {
        if (!ready) return
        if (playing) pause() else if (requestFocus()) play()
    }

    private fun play() {
        if (!ready) return
        playing = true
        startPlayingCurrent()
    }

    fun seekTo(ms: Int) {
        if (!ready) return
        var slot = 0
        while (slot < slots.size - 1 && ms >= startOf(slot + 1)) slot++
        // A place in a recording without audio goes to the start of the next one that has it.
        val target = audioFrom(slot) ?: return
        val offset = if (target == slot) (ms - startOf(slot)).coerceAtLeast(0) else 0
        moveTo(target, offset)
        positionMs = startOf(target) + offset
        startPlayingCurrent()
    }

    /** Reads the position while it plays. */
    fun tick() {
        if (!playing || !prepared[current]) return
        val mp = players[current] ?: return
        try {
            positionMs = startOf(current) + mp.currentPosition
        } catch (e: IllegalStateException) {
            fail()
        }
    }

    /** Pauses. The audio focus is let go, unless it was only lost for a moment and comes back, see [FocusReaction]. */
    fun pause(keepFocus: Boolean = false) {
        if (!playing) return
        pauseCurrent()
        playing = false
        if (!keepFocus) abandonFocus()
    }

    /**
     * The app went out of view or came back. Going away pauses and forgets a pending resume, also when it is paused already
     * for a short focus loss, so nothing starts later with no controls on screen.
     */
    fun setForeground(on: Boolean) {
        inForeground = on
        if (on) return
        pause()
        abandonFocus()
    }

    fun release() {
        abandonFocus()
        for (i in players.indices) close(i)
        playing = false
        ready = false
        current = 0
    }

    private fun fail() {
        release()
        failed = true
    }

    /** How many media players are open now. For the tests. */
    internal val openPlayers: Int get() = players.count { it != null }
}

/**
 * Keeps one player for [track] while the calling screen shows, so it plays on when its bar scrolls out of a list. It
 * pauses when the app goes to the background and is released when the screen goes away or the files change. The place
 * is kept for the note [noteKey]: a part that arrives changes the track, not the place.
 */
@Composable
internal fun rememberNoteAudioPlayer(noteKey: String, track: List<AudioSlot>): NoteAudioPlayer {
    val context = LocalContext.current
    // The place in the audio outlives the screen turning, so a rotation goes on where it was.
    var savedAt by rememberSaveable(noteKey) { mutableIntStateOf(0) }
    val player = remember(track) { NoteAudioPlayer(track, context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager, savedAt) }
    LaunchedEffect(player, player.positionMs) { if (player.ready) savedAt = player.positionMs }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        player.prepare()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> player.setForeground(false)
                Lifecycle.Event.ON_START -> player.setForeground(true)
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(player, player.playing) {
        while (player.playing) {
            player.tick()
            delay(POSITION_TICK_MS)
        }
    }
    return player
}

/** A play and pause button, the place in the audio and the time, one fixed height whatever the state. */
@Composable
fun NoteAudioBar(path: String, modifier: Modifier = Modifier) {
    NoteAudioBar(rememberNoteAudioPlayer(path, listOf(AudioSlot(path, 0))), modifier)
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
        // Dragging only moves the thumb: the audio jumps once, when the finger lifts.
        var dragTo by remember { mutableStateOf<Float?>(null) }
        Slider(
            value = dragTo ?: player.positionMs.toFloat(),
            onValueChange = { dragTo = it },
            onValueChangeFinished = {
                dragTo?.let { player.seekTo(it.toInt()) }
                dragTo = null
            },
            valueRange = 0f..maxOf(player.durationMs, 1).toFloat(),
            enabled = player.ready,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.border, disabledThumbColor = p.border, disabledActiveTrackColor = p.border, disabledInactiveTrackColor = p.border),
        )
        AudioTime(if (player.failed) stringResource(R.string.audio_none) else clock((dragTo ?: player.positionMs.toFloat()).toLong()) + " / " + clock(player.durationMs.toLong()))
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
