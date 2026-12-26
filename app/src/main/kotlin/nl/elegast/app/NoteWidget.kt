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
 * The 2 wide home screen widget: a blue pill. The big part starts the note of the "Default record action" setting (a quick note at first) and stops a running note again. The arrow
 * part opens a small floating chooser with the other kinds of note, as a widget cannot hold a dropdown, and a pick starts that
 * note at once. A running note turns it orange with a stop square and its time, and the arrow part fades.
 */
class NoteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val state = Elegast.get(context).recordingState.value
        appWidgetIds.forEach { manager.updateAppWidget(it, views(context, state)) }
    }

    companion object {
        fun update(context: Context, state: RecordingState) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NoteWidget::class.java))
            if (ids.isEmpty()) return
            val views = views(context, state)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        internal fun views(context: Context, state: RecordingState): RemoteViews {
            val recording = state != RecordingState.Idle
            val mode = defaultRecordAction(context)
            val views = RemoteViews(context.packageName, R.layout.widget_note)
            views.setInt(R.id.widget_root, "setBackgroundResource", if (recording) R.drawable.widget_bg_orange else R.drawable.widget_bg_blue)
            // The herb is an opaque colour blended to the background, so it has no see through setting to show an overlap.
            views.setImageViewResource(R.id.widget_watermark, if (recording) R.drawable.ic_widget_herb_orange else R.drawable.ic_widget_herb_blue)
            views.setInt(R.id.widget_button, "setBackgroundResource", if (recording) R.drawable.widget_button_ink else R.drawable.widget_button_white)
            views.setImageViewResource(R.id.widget_button_icon, if (recording) R.drawable.ic_widget_stop_orange else R.drawable.ic_widget_mic)
            val ink = context.getColor(R.color.widget_ink)
            views.setTextViewText(R.id.widget_title, if (recording) context.getString(R.string.widget_stop) else context.getString(mode.buttonLabel()))
            views.setTextColor(R.id.widget_title, if (recording) ink else context.getColor(R.color.widget_white))
            views.setTextColor(R.id.widget_sub, if (recording) ink else context.getColor(R.color.widget_white))
            views.showTimer(state, R.id.widget_sub, R.id.widget_timer, context.getString(R.string.widget_note_sub), context.getString(R.string.widget_starting))
            views.setImageViewResource(R.id.widget_chevron, if (recording) R.drawable.ic_widget_chevron_ink else R.drawable.ic_widget_chevron)
            views.setInt(R.id.widget_chevron, "setImageAlpha", if (recording) 115 else 255)
            views.setInt(R.id.widget_divider, "setBackgroundColor", if (recording) ink else context.getColor(R.color.widget_white))
            views.setOnClickPendingIntent(R.id.widget_start, tapIntent(context, START_CODE, mode, recording))
            // While a note runs the arrow does nothing: the kind cannot change then.
            if (!recording) {
                val chooser = PendingIntent.getActivity(
                    context,
                    CHOOSER_CODE,
                    Intent(context, WidgetChooserActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                views.setOnClickPendingIntent(R.id.widget_more, chooser)
            }
            return views
        }

        private const val START_CODE = 11
        private const val CHOOSER_CODE = 12
    }
}
