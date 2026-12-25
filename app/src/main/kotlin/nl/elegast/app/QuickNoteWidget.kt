package nl.elegast.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import nl.elegast.core.RecordingState
import nl.elegast.core.Elegast

/** The home screen widget: one tap starts a quick note, the next tap stops it. */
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

        private fun views(context: Context, state: RecordingState): RemoteViews {
            val recording = state != RecordingState.Idle
            val views = RemoteViews(context.packageName, R.layout.widget_quick_note)
            views.setTextViewText(R.id.widget_label, context.getString(if (recording) R.string.widget_recording else R.string.widget_idle))
            views.setInt(R.id.widget_root, "setBackgroundResource", if (recording) R.drawable.widget_background_recording else R.drawable.widget_background_idle)
            val tap = PendingIntent.getActivity(
                context,
                0,
                Intent(context, QuickNoteActivity::class.java).putExtra(QuickNoteActivity.EXTRA_SHOWN_RECORDING, recording),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, tap)
            return views
        }
    }
}
