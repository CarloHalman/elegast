package nl.elegast.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/**
 * The 1 wide home screen widget: a round record button. One tap starts a quick note, the next tap stops it. A running note
 * shows an orange button with a stop square and its time, so the state does not rest on colour alone.
 */
class QuickNoteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val state = Elegast.get(context).recordingState.value
        appWidgetIds.forEach { manager.updateAppWidget(it, views(context, state)) }
    }

    companion object {
        fun update(context: Context, state: RecordingState) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickNoteWidget::class.java))
            if (ids.isEmpty()) return
            val views = views(context, state)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        internal fun views(context: Context, state: RecordingState): RemoteViews {
            val recording = state != RecordingState.Idle
            val views = RemoteViews(context.packageName, R.layout.widget_quick_note)
            views.setInt(R.id.widget_button, "setBackgroundResource", if (recording) R.drawable.widget_button_orange else R.drawable.widget_button_white)
            views.setImageViewResource(R.id.widget_button_icon, if (recording) R.drawable.ic_widget_stop_ink else R.drawable.ic_widget_mic)
            views.showTimer(state, R.id.widget_label, R.id.widget_timer, context.getString(R.string.widget_quick_label), context.getString(R.string.widget_starting))
            views.setOnClickPendingIntent(R.id.widget_root, tapIntent(context, REQUEST_CODE, NoteMode.QUICK, recording))
            return views
        }
    }
}

/** The tap on a widget: opens the transparent screen that starts or stops a note of [mode]. Every tap target has its own [requestCode]. */
internal fun tapIntent(context: Context, requestCode: Int, mode: NoteMode, shownRecording: Boolean): PendingIntent = PendingIntent.getActivity(
    context,
    requestCode,
    Intent(context, QuickNoteActivity::class.java)
        .putExtra(QuickNoteActivity.EXTRA_SHOWN_RECORDING, shownRecording)
        .putExtra(QuickNoteActivity.EXTRA_MODE, mode.id),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

private const val REQUEST_CODE = 10
