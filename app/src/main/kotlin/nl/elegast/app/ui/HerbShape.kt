package nl.elegast.app.ui

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser

/**
 * Herb D, leaves as the cradle: the stem with four side leaves, and the microphone capsule held by two cradle leaves, on the
 * 108 unit grid of the launcher icon. Values: capsule x 0, y 11, size 1, cradle gap 4, stem curve 2, stem reach 2,
 * leaf angle 6, leaf size 1.1. The transforms of the design drawing are worked into the points, so every part is a plain path.
 * Kept in this one place, so the icon and the widgets can draw the same points.
 */
object HerbShape {
    /** The stem, drawn as a line [STEM_WIDTH] units wide with flat ends. */
    const val STEM = "M54,82 C56,65 56,48 54,31"
    const val STEM_WIDTH = 3f

    /** The filled parts: the round foot of the stem, its tip, the four side leaves, the capsule and the two cradle leaves. */
    val FILLS = listOf(
        "M54,80.5 A1.5,1.5 0 1,1 54,83.5 A1.5,1.5 0 1,1 54,80.5 Z",
        "M52.62,32 C52.5,31 52.92,30.2 52.92,29 C52.92,27.56 55.08,27.56 55.08,29 C55.08,30.2 55.5,31 55.62,32 Z",
        "M55.01,71 C47.01,71 40.01,67 37.01,59 C46.01,58 53.01,63 55.01,71 Z",
        "M55.4,63 C63.4,64 70.4,60 73.4,52 C65.4,51 57.4,55 55.4,63 Z",
        "M55.47,53 C48.07,52 43.07,48 41.07,41 C49.07,41 54.07,46 55.47,53 Z",
        "M55.19,45 C62.19,45 67.19,41 69.19,34 C62.19,33 57.19,37 55.19,45 Z",
        "M49.5,15.5 A4.5,4.5 0 0,1 58.5,15.5 L58.5,22.5 A4.5,4.5 0 0,1 49.5,22.5 Z",
        "M54.5,31 C61.51,31.63 65.96,27.23 67.25,19.18 C62.42,20.88 58.87,25.16 54.5,31 Z",
        "M53.5,31 C46.49,31.63 42.04,27.23 40.75,19.18 C45.58,20.88 49.13,25.16 53.5,31 Z",
    )

    /** The box around the whole herb, with 1.6 units of room, in grid units. A herb is placed and turned around its centre. */
    const val BOX_LEFT = 35.41f
    const val BOX_TOP = 9.4f
    const val BOX_WIDTH = 39.59f
    const val BOX_HEIGHT = 75.7f
    const val CENTER_X = BOX_LEFT + BOX_WIDTH / 2
    const val CENTER_Y = BOX_TOP + BOX_HEIGHT / 2

    /** A herb of height h pixels has h / UNITS_TALL pixels per grid unit, as on the design page. */
    const val UNITS_TALL = 70f

    private val stemPath: Path by lazy { parse(STEM) }
    private val fillPaths: List<Path> by lazy { FILLS.map(::parse) }

    private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()

    /**
     * Draws the herb in one colour on [canvas], its grid units mapped to pixels by [matrix], which may only scale and move.
     * The paths are mapped, not the canvas, so a blur mask filter on [paint] works in pixels. Each part is drawn opaque, so
     * where parts overlap the herb stays one shade. Allocates, so it is meant for drawing a picture once.
     */
    fun draw(canvas: Canvas, paint: Paint, matrix: Matrix) {
        val mapped = android.graphics.Path()
        paint.style = Paint.Style.FILL
        for (p in fillPaths) {
            p.asAndroidPath().transform(matrix, mapped)
            canvas.drawPath(mapped, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = STEM_WIDTH * matrix.mapRadius(1f)
        paint.strokeCap = Paint.Cap.BUTT
        stemPath.asAndroidPath().transform(matrix, mapped)
        canvas.drawPath(mapped, paint)
        paint.style = Paint.Style.FILL
    }
}
