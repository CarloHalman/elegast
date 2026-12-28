package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** What the 2 wide widget looks like: the big herb behind it is one flat shape, and the arrow sits in the middle of the height. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class WidgetLookTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun themed(night: Boolean): Context {
        val config = Configuration(app.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        return app.createConfigurationContext(config)
    }

    private fun Context.density() = resources.displayMetrics.density

    private fun draw(view: View, widthDp: Float, heightDp: Float): Bitmap {
        val density = view.resources.displayMetrics.density
        val w = (widthDp * density).toInt()
        val h = (heightDp * density).toInt()
        val exactly = View.MeasureSpec.EXACTLY
        view.measure(View.MeasureSpec.makeMeasureSpec(w, exactly), View.MeasureSpec.makeMeasureSpec(h, exactly))
        view.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    /** The widget as a launcher draws it at [widthDp] x 80 dp. */
    private fun widget(context: Context, state: RecordingState, widthDp: Int): Bitmap {
        val view = NoteWidget.views(context, state, widthDp).apply(context, FrameLayout(context))
        return draw(view, widthDp.toFloat(), 80f)
    }

    private fun save(name: String, bitmap: Bitmap) {
        val dir = System.getenv("ELEGAST_RENDER_DIR") ?: return
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val running = RecordingState.Recording("n", System.currentTimeMillis() - 12_000, NoteMode.NOTE)

    @Test fun theWideWidgetsAreDrawnLightAndDarkIdleAndRecording() {
        for (night in listOf(false, true)) {
            val theme = if (night) "dark" else "light"
            val context = themed(night)
            for (width in listOf(176, 150, 110)) {
                for ((name, state) in listOf("idle" to RecordingState.Idle, "recording" to running)) {
                    val bitmap = widget(context, state, width)
                    assertTrue("$theme $name at $width dp is drawn", bitmap.hasPaint())
                    save("widget-$theme-$name-$width", bitmap)
                }
            }
        }
    }

    @Test fun theTimerShowsAllItsDigitsAtEveryWidthTheWidgetAllows() {
        for (night in listOf(false, true)) {
            val theme = if (night) "dark" else "light"
            val context = themed(night)
            for ((seconds, name) in listOf(12L to "short", 3_600L to "hour", 21_600L to "six-hours")) {
                val state = RecordingState.Recording("n", System.currentTimeMillis() - seconds * 1000, NoteMode.NOTE)
                for (width in listOf(110, 130, 150, 169, 170, 176, 250)) {
                    val view = NoteWidget.views(context, state, width).apply(context, FrameLayout(context))
                    save("widget-$theme-recording-$name-$width", draw(view, width.toFloat(), 80f))
                    val timer = view.findViewById<android.widget.TextView>(R.id.widget_timer)
                    val layout = timer.layout!!
                    val available = timer.width - timer.paddingLeft - timer.paddingRight
                    assertEquals("one line at $width dp, $name", 1, layout.lineCount)
                    assertEquals("not cut at $width dp, $name", 0, layout.getEllipsisCount(0))
                    val used = layout.getLineWidth(0)
                    assertTrue("'${timer.text}' is $used px wide at $width dp, room $available", used <= available)
                    assertTrue("the time is shown at $width dp", timer.visibility == View.VISIBLE && timer.width > 0)
                }
            }
        }
    }

    @Test fun theBigHerbIsOneShapeWithNoDarkerSpotsWhereItsPartsMeet() {
        for (night in listOf(false, true)) {
            val backgrounds = listOf(
                R.drawable.widget_note_bg,
                R.drawable.widget_note_bg_rec,
                R.drawable.widget_note_bg_narrow,
                R.drawable.widget_note_bg_narrow_rec,
            )
            for (name in backgrounds) {
                val context = themed(night)
                val drawable = context.getDrawable(name)!!
                val density = context.density()
                val bitmap = Bitmap.createBitmap((176 * density).toInt(), (84 * density).toInt(), Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, bitmap.width, bitmap.height)
                drawable.draw(Canvas(bitmap))
                val paper = context.getColor(R.color.icon_paper)
                val herb = context.getColor(R.color.widget_herb_70)
                val limit = distance(herb, paper) + 2
                var herbPixels = 0
                // The part of the pill the big herb covers, away from the rounded corners and the other herbs of the texture.
                for (x in (140 * density).toInt() until (160 * density).toInt()) {
                    for (y in (14 * density).toInt() until (56 * density).toInt()) {
                        val d = distance(bitmap.getPixel(x, y), paper)
                        val where = "$x,$y in ${context.resources.getResourceName(name)} night=$night"
                        assertTrue("a spot stronger than the herb at $where", d <= limit)
                        if (d >= limit - 2) herbPixels++
                    }
                }
                assertTrue("the herb is drawn", herbPixels > 1000)
                save("bg-${if (night) "dark" else "light"}-${context.resources.getResourceEntryName(name)}", bitmap)
            }
        }
    }

    @Test fun theArrowIsInTheMiddleOfTheHeightAndSixteenDpFromTheRightEdge() {
        val view = NoteWidget.views(app, RecordingState.Idle, 176).apply(app, FrameLayout(app))
        draw(view, 176f, 80f)
        val chevron = view.findViewById<View>(R.id.widget_chevron)
        val density = app.resources.displayMetrics.density
        val box = android.graphics.Rect()
        chevron.getDrawingRect(box)
        (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(chevron, box)
        assertEquals(22 * density, box.width().toFloat(), 1f)
        assertEquals(40f * density, box.exactCenterY(), 1f)
        assertEquals(16 * density, view.width - box.right.toFloat(), 1f)
        assertEquals(0, (chevron.layoutParams as FrameLayout.LayoutParams).bottomMargin)
    }

    private fun Bitmap.hasPaint() = (0 until width).any { x -> (0 until height).any { y -> android.graphics.Color.alpha(getPixel(x, y)) != 0 } }

    private fun distance(a: Int, b: Int): Int =
        abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
            abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) +
            abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
}
