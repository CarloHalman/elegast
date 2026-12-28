package nl.elegast.app

import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/** The places outside the app that show the recording state: the two widgets and the quick settings tile. */
object HomeWidgets {
    /** Updates them now, at every new recording state and at every change of the wallpaper colours. It never returns. */
    suspend fun follow(context: Context, states: StateFlow<RecordingState>) {
        val wallpaperChanges = MutableStateFlow(0)
        WallpaperManager.getInstance(context)
            .addOnColorsChangedListener({ _, _ -> wallpaperChanges.update { it + 1 } }, Handler(Looper.getMainLooper()))
        states.combine(wallpaperChanges) { state, _ -> state }.collect { update(context, it) }
    }

    fun update(context: Context, state: RecordingState) {
        QuickNoteWidget().update(context, state)
        NoteWidget().update(context, state)
        QuickNoteTileService.refresh(context)
    }
}

/** The shared part of the two widgets: both show the recording state and are redrawn when it changes. */
abstract class RecordWidget : AppWidgetProvider() {
    /** The widget [id] for a recording [state]. */
    protected abstract fun views(context: Context, state: RecordingState, manager: AppWidgetManager, id: Int): RemoteViews

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val state = Elegast.get(context).recordingState.value
        appWidgetIds.forEach { redraw(context, state, manager, it) }
    }

    /** Draws every placed widget of this kind for [state]. */
    fun update(context: Context, state: RecordingState) {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, javaClass)).forEach { redraw(context, state, manager, it) }
    }

    protected fun redraw(context: Context, state: RecordingState, manager: AppWidgetManager, id: Int) {
        manager.updateAppWidget(id, views(context, state, manager, id))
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
