package nl.elegast.app

import android.app.PendingIntent
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/**
 * The 1 wide home screen widget: the herb with a label, straight on the wallpaper, in light colours on a dark wallpaper and in dark colours on a light one.
 * One tap starts a note, the next tap stops it. A running note shows a stop square in place of the microphone and its time on a still dark box, inside a
 * fading ember outline that is the outer edge, so the state does not rest on colour alone.
 */
class QuickNoteWidget : RecordWidget() {
    override fun views(context: Context, state: RecordingState, manager: AppWidgetManager, id: Int): RemoteViews = views(context, state)

    companion object {
        internal fun views(context: Context, state: RecordingState): RemoteViews {
            val recording = state != RecordingState.Idle
            val lightWallpaper = if (recording) null else isHomeWallpaperLight(context)
            val layout = when (lightWallpaper) {
                null -> R.layout.widget_quick_note
                true -> R.layout.widget_quick_note_on_light
                false -> R.layout.widget_quick_note_on_dark
            }
            val views = RemoteViews(context.packageName, layout)
            if (lightWallpaper == null) {
                views.setImageViewResource(R.id.widget_icon, if (recording) R.drawable.ic_widget_herb_rec else R.drawable.ic_widget_herb)
            } else {
                // A launcher that knows its wallpaper is light takes this layout by itself.
                views.setLightBackgroundLayoutId(R.layout.widget_quick_note_on_light)
            }
            // Idle nothing stands behind the herb. While a note records a dark box sits inside the outline, which is the outer edge.
            views.setInt(R.id.widget_root, "setBackgroundResource", if (recording) R.drawable.widget_rec_fill else 0)
            views.setViewVisibility(R.id.widget_pulse, if (recording) View.VISIBLE else View.GONE)
            views.showTimer(state, R.id.widget_label, R.id.widget_timer, context.getString(R.string.widget_note_label), context.getString(R.string.widget_starting))
            views.setOnClickPendingIntent(R.id.widget_root, tapIntent(context, REQUEST_CODE, NoteMode.NOTE, recording))
            return views
        }
    }
}

/** Whether the wallpaper of the home screen is light, or null when Android does not tell its colours. */
private fun isHomeWallpaperLight(context: Context): Boolean? {
    val colors = WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return null
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
    } else {
        colors.primaryColor.luminance() > DARK_INK_LUMINANCE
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

/** Above this luminance the dark ink has more contrast than the light ink. */
private const val DARK_INK_LUMINANCE = 0.18f
