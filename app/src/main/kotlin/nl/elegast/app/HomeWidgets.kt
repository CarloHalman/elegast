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

/** The kinds of note the arrow of the 2 wide widget can start. Meeting joins when the core can record it. */
internal val WIDGET_PICKABLE_MODES: List<NoteMode> = listOf(NoteMode.NOTE)
