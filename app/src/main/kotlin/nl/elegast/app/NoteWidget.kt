package nl.elegast.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/**
 * The 2 wide home screen widget: a leaf pill with the herb. The big part starts a note and stops a running note again. The arrow
 * part opens a small floating chooser with the kinds of note, a note or a meeting, as a widget cannot hold a dropdown, and a pick starts that
 * note at once. A running note shows a stop square in place of the microphone and its time in place of the label, the arrow fades and an ember
 * outline fades around the pill, as on the 1 wide widget.
 */
class NoteWidget : RecordWidget() {
    override fun views(context: Context, state: RecordingState, manager: AppWidgetManager, id: Int): RemoteViews =
        views(context, state, widthDp(manager, id))

    /** A resize or a change of the grid gives the widget another width, so its text is shown or hidden again. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        redraw(context, Elegast.get(context).recordingState.value, manager, appWidgetId)
    }

    companion object {
        /** Below this width, in dp, there is no room for the label next to the herb and the arrow: the widget shows only the herb. */
        internal const val LABEL_MIN_WIDTH_DP = 170

        private fun widthDp(manager: AppWidgetManager, id: Int): Int? =
            manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 }

        /** The widget for a recording [state]. [widthDp] is the width the launcher gave it, or null when it is not known. */
        internal fun views(context: Context, state: RecordingState, widthDp: Int? = null): RemoteViews {
            val recording = state != RecordingState.Idle
            val mode = NoteMode.NOTE
            val views = RemoteViews(context.packageName, R.layout.widget_note)
            views.setImageViewResource(R.id.widget_icon, if (recording) R.drawable.ic_widget_herb_rec else R.drawable.ic_widget_herb)
            views.showTimer(state, R.id.widget_title, R.id.widget_timer, context.getString(mode.buttonLabel()), context.getString(R.string.widget_starting))
            views.setInt(R.id.widget_chevron, "setImageAlpha", if (recording) 102 else 255)
            // The pill stops at the inner edge of the outline while a note records, so the outline is the outer edge. At the narrowest
            // widths the big herb of its texture sits a little further left.
            val narrow = widthDp != null && widthDp < LABEL_MIN_WIDTH_DP
            views.setInt(R.id.widget_root, "setBackgroundResource", background(recording, narrow))
            views.setViewVisibility(R.id.widget_pulse, if (recording) View.VISIBLE else View.GONE)
            // The time of a running note stays: a recording is never shown by the stop square alone.
            if (narrow && state !is RecordingState.Recording) views.setViewVisibility(R.id.widget_title, View.GONE)
            // Narrow, the arrow part would leave the time less than 30 dp. It does nothing while a note runs, so it makes room for the time.
            if (narrow && recording) views.setViewVisibility(R.id.widget_more, View.GONE)
            // Without the label the icon still says what it does to a screen reader.
            views.setContentDescription(R.id.widget_start, if (recording) context.getString(R.string.widget_stop) else context.getString(mode.buttonLabel()))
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

        private fun background(recording: Boolean, narrow: Boolean): Int = when {
            recording && narrow -> R.drawable.widget_note_bg_narrow_rec
            recording -> R.drawable.widget_note_bg_rec
            narrow -> R.drawable.widget_note_bg_narrow
            else -> R.drawable.widget_note_bg
        }

        private const val START_CODE = 11
        private const val CHOOSER_CODE = 12
    }
}
