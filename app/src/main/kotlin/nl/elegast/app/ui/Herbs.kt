package nl.elegast.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/** The herb sprig of the launcher icon, as paths on its 108 unit grid. */
private object Sprig {
    val stem: Path = parse("M54,82 C54,70 53,52 56,31")
    val leaves: List<Path> = listOf(
        "M54,71 C46,71 39,67 36,59 C45,58 52,63 54,71 Z",
        "M54,63 C62,64 69,60 72,52 C64,51 56,55 54,63 Z",
        "M54.4,53 C47,52 42,48 40,41 C48,41 53,46 54.4,53 Z",
        "M55,45 C62,45 67,41 69,34 C62,33 57,37 55,45 Z",
        "M56,33 C53,28 54,24 57,20 C60,24 59,29 56,33 Z",
    ).map(::parse)

    private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()
}

/** Draws one sprig with its middle at [center], [size] pixels high, turned by [degrees]. */
fun DrawScope.drawHerb(center: Offset, size: Float, degrees: Float, color: Color) {
    val unit = size / 70f
    // The sprig fills about 70 of the 108 units, from y 17 to y 84, around x 54.
    translate(center.x - 54f * unit, center.y - 50f * unit) {
        scale(unit, unit, pivot = Offset.Zero) {
            rotate(degrees, pivot = Offset(54f, 50f)) {
                drawPath(Sprig.stem, color, style = Stroke(width = 3f, cap = StrokeCap.Round))
                Sprig.leaves.forEach { drawPath(it, color) }
            }
        }
    }
}

private class Fog(val x: Float, val y: Float, val size: Float, val degrees: Float, val alpha: Float)

/** Positions are fractions of the width and height. They are fixed, so the fog does not jump between screens. */
private val fog = listOf(
    Fog(0.12f, 0.08f, 0.10f, -20f, 0.07f), Fog(0.50f, 0.05f, 0.07f, 12f, 0.05f), Fog(0.88f, 0.10f, 0.11f, 28f, 0.09f),
    Fog(0.30f, 0.20f, 0.08f, 40f, 0.06f), Fog(0.76f, 0.26f, 0.07f, -35f, 0.05f), Fog(0.08f, 0.34f, 0.09f, 18f, 0.08f),
    Fog(0.92f, 0.42f, 0.08f, -12f, 0.06f), Fog(0.20f, 0.58f, 0.11f, -28f, 0.09f), Fog(0.82f, 0.60f, 0.10f, 35f, 0.07f),
    Fog(0.06f, 0.76f, 0.07f, 22f, 0.05f), Fog(0.40f, 0.82f, 0.08f, -18f, 0.06f), Fog(0.66f, 0.74f, 0.07f, 8f, 0.05f),
    Fog(0.94f, 0.80f, 0.10f, -30f, 0.08f), Fog(0.55f, 0.93f, 0.07f, 25f, 0.05f), Fog(0.15f, 0.94f, 0.08f, -8f, 0.06f),
)

/** A faint herb fog: one big herb in the middle and small herbs around it at different low strengths. */
@Composable
fun HerbFog(modifier: Modifier = Modifier.fillMaxSize(), strength: Float = 1f) {
    val color = LocalPalette.current.muted
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawHerb(Offset(w / 2, h * 0.42f), w * 0.95f, 0f, color.copy(alpha = 0.10f * strength))
        fog.forEach { drawHerb(Offset(it.x * w, it.y * h), it.size * h * 1.2f, it.degrees, color.copy(alpha = it.alpha * strength)) }
    }
}
