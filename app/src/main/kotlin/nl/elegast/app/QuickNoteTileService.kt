package nl.elegast.app

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.elegast.core.Elegast
import nl.elegast.core.RecordingState

/**
 * The quick settings tile: a toggle for a note. It shows the herb and its label, with the hint "Tap to record" or
 * "Tap to stop"; the tile colours come from the system.
 *
 * A tap that starts a note opens the app on the record screen with a record request, and the note starts there at once: a
 * microphone service may only be started from a visible screen, the screen closes the quick settings panel, and the app also
 * asks for the microphone permission. The request goes to the screen inside the process ([TileRequests]) and never in the
 * intent, as the launcher screen is open to every app and must not act on what an intent says. A tap that stops a running note stops it right here, as the notification button does.
 */
class QuickNoteTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    /**
     * Every time the panel shows the tile, and for as long as it stays in view, the tile follows the recording state itself. It does
     * not wait for [refresh]: a tile that only changed when the app asked for it kept its idle text while a note recorded.
     */
    override fun onStartListening() {
        watching?.cancel()
        watching = scope.launch { Elegast.get(this@QuickNoteTileService).recordingState.collect { refreshTile(this@QuickNoteTileService, qsTile, it) } }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        val elegast = Elegast.get(this)
        val state = elegast.recordingState.value
        when (tileTap(state)) {
            TileTap.STOP_HERE -> {
                elegast.stop()
                refreshTile(this, qsTile, RecordingState.Idle)
            }
            TileTap.OPEN_SCREEN -> if (isLocked) unlockAndRun { openScreen(state) } else openScreen(state)
        }
    }

    private fun openScreen(state: RecordingState) {
        val intent = tileLaunch(this, state)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Asks the system to show the tile again, for when the recording state changed. */
        fun refresh(context: Context) {
            requestListeningState(context, ComponentName(context, QuickNoteTileService::class.java))
        }
    }
}

/**
 * The tap that opens the app on the record screen with a request to start a note, or to stop the running one. It posts
 * the request and gives the plain intent that opens the screen: the intent carries nothing.
 */
internal fun tileLaunch(context: Context, state: RecordingState): Intent {
    TileRequests.post(TileRequest(shownRecording = state != RecordingState.Idle))
    return Intent(context, MainActivity::class.java)
        .setAction(TileRequests.ACTION)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}

/** What a tap on the tile asks of the app screen: a note, or the stop of the note the tile showed as running. */
internal data class TileRequest(val shownRecording: Boolean)

/**
 * The request of the tile for the app screen. The launcher screen is exported, so an intent from any app could carry a
 * request: this hands it over inside the process instead, where no other app reaches it. The screen takes it only from
 * the start the tile asked for ([ACTION]); any other start, such as from the launcher, drops it ([drop]). A screen made
 * again from its saved state takes only a request posted after that state was saved ([postedAfter]). A request nobody
 * took within [MAX_AGE_MS], as when the system did not open the screen, is dropped too, so opening the app later never
 * starts a note by surprise. The age and the saved time are on [AppClock.elapsed], so setting the clock of the phone
 * changes neither.
 */
internal object TileRequests {
    const val MAX_AGE_MS = 3_000L

    /** The action of the tile's own start of the screen. It carries nothing: the request itself waits here. */
    const val ACTION = "nl.elegast.app.action.TILE"

    private var pending: Pair<TileRequest, Long>? = null

    @Synchronized
    fun post(request: TileRequest) {
        pending = request to AppClock.elapsed()
    }

    /** The request that waits, once. Null when there is none, or when it is too old. */
    @Synchronized
    fun take(): TileRequest? {
        val (request, postedAt) = pending ?: return null
        pending = null
        return request.takeIf { AppClock.elapsed() - postedAt <= MAX_AGE_MS }
    }

    /** Whether a request waits that was posted after [time], read on the [AppClock.elapsed] clock. */
    @Synchronized
    fun postedAfter(time: Long): Boolean = pending?.let { it.second > time } ?: false

    /** Forgets a request that waits. */
    @Synchronized
    fun drop() {
        pending = null
    }
}

internal enum class TileTap { OPEN_SCREEN, STOP_HERE }

/** A running note stops without a screen. Everything else opens the app: to start, or to ask for the microphone. */
internal fun tileTap(state: RecordingState): TileTap =
    if (state is RecordingState.Recording) TileTap.STOP_HERE else TileTap.OPEN_SCREEN

/** What the tile shows for a recording [state]: its colour state, its label, its hint and its glyph. */
internal data class TileLook(val tileState: Int, val label: Int, val hint: Int, val icon: Int)

internal fun tileLook(state: RecordingState): TileLook {
    val running = state != RecordingState.Idle
    return TileLook(
        tileState = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
        label = if (running) R.string.tile_label_recording else R.string.tile_label,
        hint = if (running) R.string.tile_recording else R.string.tile_idle,
        // The herb holds a stop square for a running note, so the state does not rest on the tile colour alone.
        icon = tileIcon(running),
    )
}

/** The tile glyph: the herb, with a stop square in place of the microphone while a note runs. */
internal fun tileIcon(running: Boolean): Int = if (running) R.drawable.ic_tile_herb_rec else R.drawable.ic_tile_herb

internal fun refreshTile(context: Context, tile: Tile?, state: RecordingState) {
    tile ?: return
    val look = tileLook(state)
    tile.state = look.tileState
    tile.label = context.getString(look.label)
    tile.subtitle = context.getString(look.hint)
    tile.icon = Icon.createWithResource(context, look.icon)
    tile.updateTile()
}
