package nl.elegast.app

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/** The places outside the app that show the recording state: the two widgets and the quick settings tile. */
object HomeWidgets {
    fun update(context: Context, state: RecordingState) {
        QuickNoteWidget.update(context, state)
        NoteWidget.update(context, state)
        QuickNoteTileService.refresh(context)
    }
}

/**
 * Shows the time of a running note in a [android.widget.Chronometer], which counts by itself, so the widget needs no update
 * every second. Without a running note the timer is hidden and [label] shows [idleText], or [startingText] while the note starts.
 */
internal fun RemoteViews.showTimer(
    state: RecordingState,
    labelId: Int,
    timerId: Int,
    idleText: String,
    startingText: String,
    now: Long = System.currentTimeMillis(),
    elapsedRealtime: Long = SystemClock.elapsedRealtime(),
) {
    val recording = state as? RecordingState.Recording
    setViewVisibility(timerId, if (recording != null) View.VISIBLE else View.GONE)
    setViewVisibility(labelId, if (recording != null) View.GONE else View.VISIBLE)
    if (recording != null) {
        setChronometer(timerId, elapsedRealtime - (now - recording.startedAtMillis).coerceAtLeast(0), null, true)
    } else {
        setTextViewText(labelId, if (state == RecordingState.Idle) idleText else startingText)
    }
}

/** The kind of note the 2 wide widget starts: the one last picked in its chooser. */
internal object WidgetMode {
    /** The modes the chooser lets the owner pick. Meeting joins when the core can record it. */
    val pickable: List<NoteMode> = listOf(NoteMode.NOTE)

    private const val FILE = "widget"
    private const val KEY = "mode"

    fun get(context: Context): NoteMode {
        val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        return NoteMode.fromId(saved ?: "").takeIf { it in pickable } ?: NoteMode.NOTE
    }

    fun set(context: Context, mode: NoteMode) {
        if (mode in pickable) context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, mode.id).apply()
    }
}
