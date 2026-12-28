package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.Application
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWallpaperManager
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** The colours of the 1 wide widget on a dark and on a light wallpaper, in both phone themes. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi", shadows = [WallpaperColorsShadow::class])
class WidgetWallpaperTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun noWallpaperYet() {
        WallpaperColorsShadow.home = null
        WallpaperColorsShadow.lock = null
    }

    @After fun tearDown() {
        noWallpaperYet()
        WallpaperColorsShadow.listeners.clear()
        resetAppGlobals()
    }

    private fun themed(night: Boolean): Context {
        val config = Configuration(app.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        return app.createConfigurationContext(config)
    }

    /** What Android 12 and later report for a plain wallpaper of [color]. */
    private fun wallpaper(color: Int) = WallpaperColors(
        Color.valueOf(color),
        null,
        null,
        if (color == LIGHT_WALLPAPER) WallpaperColors.HINT_SUPPORTS_DARK_TEXT else WallpaperColors.HINT_SUPPORTS_DARK_THEME,
    )

    private fun widget(context: Context, state: RecordingState = RecordingState.Idle): View =
        QuickNoteWidget.views(context, state).apply(context, FrameLayout(context))

    /** The widget as AppWidgetHostView picks it after the launcher called setOnLightBackground. Robolectric replaces that view. */
    private fun RemoteViews.onLightBackground(): RemoteViews = ReflectionHelpers.callInstanceMethod(this, "getDarkTextViews")

    private fun draw(view: View): Bitmap {
        val density = view.resources.displayMetrics.density
        val w = (WIDTH_DP * density).toInt()
        val h = (HEIGHT_DP * density).toInt()
        val exactly = View.MeasureSpec.EXACTLY
        view.measure(View.MeasureSpec.makeMeasureSpec(w, exactly), View.MeasureSpec.makeMeasureSpec(h, exactly))
        view.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun Bitmap.count(color: Int): Int {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels.count { it == color }
    }

    private fun label(view: View): Int = view.findViewById<TextView>(R.id.widget_label).currentTextColor

    /** The label and the herb are drawn in one set of colours and nothing in the other. */
    private fun assertColours(where: String, light: Boolean, view: View) {
        val (ink, back, ember) = if (light) LIGHT_COLOURS else DARK_COLOURS
        val others = if (light) DARK_COLOURS else LIGHT_COLOURS
        assertEquals("the label, $where", ink, label(view))
        val bitmap = draw(view)
        for (color in listOf(ink, back, ember)) assertTrue("${Integer.toHexString(color)} is drawn, $where", bitmap.count(color) > 50)
        for (color in others.toList()) assertEquals("${Integer.toHexString(color)} is not drawn, $where", 0, bitmap.count(color))
    }

    @Test fun onADarkWallpaperTheColoursAreLightInBothPhoneThemes() {
        WallpaperColorsShadow.home = wallpaper(DARK_WALLPAPER)
        for (night in listOf(false, true)) assertColours("night=$night", light = true, widget(themed(night)))
    }

    @Test fun onALightWallpaperTheColoursAreDarkInBothPhoneThemes() {
        WallpaperColorsShadow.home = wallpaper(LIGHT_WALLPAPER)
        for (night in listOf(false, true)) assertColours("night=$night", light = false, widget(themed(night)))
    }

    @Test fun theWallpaperOfTheLockScreenDoesNotCount() {
        WallpaperColorsShadow.home = wallpaper(DARK_WALLPAPER)
        WallpaperColorsShadow.lock = wallpaper(LIGHT_WALLPAPER)
        assertColours("light lock screen", light = true, widget(themed(night = false)))
    }

    @Test fun withoutWallpaperColoursTheWidgetFollowsThePhoneTheme() {
        for (night in listOf(false, true)) assertColours("night=$night", light = night, widget(themed(night)))
    }

    @Test fun beforeAndroid12TheMainColourOfTheWallpaperDecides() {
        val sdk = Build.VERSION.SDK_INT
        for ((color, light) in listOf(DARK_WALLPAPER to true, LIGHT_WALLPAPER to false)) {
            // Android 10 and 11 have no public hints, so these say nothing.
            WallpaperColorsShadow.home = WallpaperColors(Color.valueOf(color), null, null, 0)
            for (night in listOf(false, true)) {
                val context = themed(night)
                ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.R)
                val views = try {
                    QuickNoteWidget.views(context, RecordingState.Idle)
                } finally {
                    ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
                }
                assertColours("night=$night", light, views.apply(context, FrameLayout(context)))
            }
        }
    }

    @Test fun aLauncherThatSaysItsWallpaperIsLightGetsDarkColoursWithoutAnUpdate() {
        WallpaperColorsShadow.home = wallpaper(DARK_WALLPAPER)
        for (night in listOf(false, true)) {
            val context = themed(night)
            val views = QuickNoteWidget.views(context, RecordingState.Idle).onLightBackground()
            assertColours("night=$night", light = false, views.apply(context, FrameLayout(context)))
        }
    }

    @Test fun aRunningNoteKeepsItsOwnBoxAndStaysReadableOnEveryWallpaper() {
        val running = RecordingState.Recording("n", System.currentTimeMillis() - 12_000, NoteMode.NOTE)
        for (color in listOf(DARK_WALLPAPER, LIGHT_WALLPAPER)) {
            WallpaperColorsShadow.home = wallpaper(color)
            for (night in listOf(false, true)) {
                val context = themed(night)
                for (onLight in listOf(false, true)) {
                    val views = QuickNoteWidget.views(context, running)
                    val view = (if (onLight) views.onLightBackground() else views).apply(context, FrameLayout(context))
                    val where = "wallpaper ${Integer.toHexString(color)} night=$night onLight=$onLight"
                    val timer = view.findViewById<TextView>(R.id.widget_timer)
                    assertEquals(where, View.VISIBLE, timer.visibility)
                    assertEquals(where, context.getColor(R.color.icon_ink), timer.currentTextColor)
                    val paper = context.getColor(R.color.icon_paper)
                    assertTrue("the box is drawn, $where", draw(view).count(paper) > 1000)
                    assertTrue("the time is readable, $where", contrast(timer.currentTextColor, paper) > 7)
                }
            }
        }
    }

    @Test fun aPlacedWidgetTurnsWhenTheWallpaperChangesWhileTheAppRuns() {
        WallpaperColorsShadow.home = wallpaper(DARK_WALLPAPER)
        val manager = shadowOf(AppWidgetManager.getInstance(app))
        val id = manager.createWidget(QuickNoteWidget::class.java, R.layout.widget_quick_note)
        val following = CoroutineScope(Dispatchers.Unconfined).launch { HomeWidgets.follow(app, MutableStateFlow(RecordingState.Idle)) }
        assertEquals(LIGHT_COLOURS.first, label(manager.getViewFor(id)))
        WallpaperColorsShadow.home = wallpaper(LIGHT_WALLPAPER)
        WallpaperColorsShadow.listeners.single().onColorsChanged(WallpaperColorsShadow.home, WallpaperManager.FLAG_SYSTEM)
        assertEquals(DARK_COLOURS.first, label(manager.getViewFor(id)))
        following.cancel()
    }

    @Test fun androidRefreshesTheWidgetEveryHalfHour() {
        val xml = app.resources.getXml(R.xml.quick_note_widget_info)
        while (xml.next() != org.xmlpull.v1.XmlPullParser.START_TAG) Unit
        val period = xml.getAttributeIntValue("http://schemas.android.com/apk/res/android", "updatePeriodMillis", 0)
        assertEquals(30 * 60_000, period)
    }

    /** One picture of the idle widget on both wallpapers in both phone themes, saved when a folder for it is set. */
    @Test fun theIdleWidgetIsDrawnOnBothWallpapersInBothPhoneThemes() {
        val density = app.resources.displayMetrics.density
        val cellWidth = 190 * density
        val cellHeight = 150 * density
        val picture = Bitmap.createBitmap((2 * cellWidth).toInt(), (2 * cellHeight).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12 * density
            textAlign = Paint.Align.CENTER
        }
        for ((row, night) in listOf(false, true).withIndex()) {
            for ((column, color) in listOf(DARK_WALLPAPER, LIGHT_WALLPAPER).withIndex()) {
                WallpaperColorsShadow.home = wallpaper(color)
                val bitmap = draw(widget(themed(night)))
                assertTrue(bitmap.count(Color.TRANSPARENT) < bitmap.width * bitmap.height)
                val left = column * cellWidth
                val top = row * cellHeight
                val dark = color == DARK_WALLPAPER
                canvas.drawRect(left, top, left + cellWidth, top + cellHeight, Paint().apply { this.color = color })
                canvas.drawBitmap(bitmap, left + (cellWidth - bitmap.width) / 2, top + 14 * density, null)
                text.color = if (dark) Color.WHITE else Color.BLACK
                val label = "${if (night) "Dark" else "Light"} theme, ${if (dark) "dark" else "light"} wallpaper"
                canvas.drawText(label, left + cellWidth / 2, top + cellHeight - 16 * density, text)
            }
        }
        val dir = System.getenv("ELEGAST_RENDER_DIR") ?: return
        File(dir).mkdirs()
        File(dir, "widget-wallpaper.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun contrast(a: Int, b: Int): Float {
        val (low, high) = listOf(Color.luminance(a), Color.luminance(b)).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }

    private companion object {
        const val WIDTH_DP = 74
        const val HEIGHT_DP = 90
        val DARK_WALLPAPER = 0xFF1D2733.toInt()
        val LIGHT_WALLPAPER = 0xFFE9E3D6.toInt()

        /** Ink, back and ember of each set of colours. */
        val LIGHT_COLOURS = Triple(0xFFF3EFE8.toInt(), 0xFF41454D.toInt(), 0xFFF29A3A.toInt())
        val DARK_COLOURS = Triple(0xFF16181C.toInt(), 0xFFCBC5BA.toInt(), 0xFFD9700F.toInt())
    }
}

/** A wallpaper manager with set colours for the home and the lock screen. */
@Implements(WallpaperManager::class)
class WallpaperColorsShadow : ShadowWallpaperManager() {
    @Implementation
    fun getWallpaperColors(which: Int): WallpaperColors? = if (which == WallpaperManager.FLAG_SYSTEM) home else lock

    @Implementation
    fun addOnColorsChangedListener(listener: WallpaperManager.OnColorsChangedListener, @Suppress("UNUSED_PARAMETER") handler: Handler?) {
        listeners += listener
    }

    companion object {
        @Volatile var home: WallpaperColors? = null
        @Volatile var lock: WallpaperColors? = null
        val listeners = java.util.concurrent.CopyOnWriteArrayList<WallpaperManager.OnColorsChangedListener>()
    }
}
