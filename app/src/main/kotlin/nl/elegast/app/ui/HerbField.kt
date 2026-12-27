package nl.elegast.app.ui

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.PowerManager
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** The free space of the record screen, between the top bar and the voice bars, that the main herb is centred in. */
@Stable
class HerbSpace {
    internal var top by mutableFloatStateOf(Float.NaN)
    internal var bottom by mutableFloatStateOf(Float.NaN)
}

@Composable
fun rememberHerbSpace(): HerbSpace = remember { HerbSpace() }

/** Marks this element as the free space of [space]. */
fun Modifier.herbSpace(space: HerbSpace): Modifier = onGloballyPositioned {
    val b = it.boundsInRoot()
    space.top = b.top
    space.bottom = b.bottom
}

/**
 * The living herb background of the record screen: one still main herb in the middle of [space] and small herbs drifting
 * around it at different depths, see [HerbScene]. While [recording] the small herbs are fainter.
 *
 * One canvas and one frame loop of about 30 frames a second; a frame only redraws, it never recomposes. The loop runs only
 * while the screen is resumed, battery saver is off and animations are on; otherwise the field stands still.
 */
@Composable
fun HerbField(space: HerbSpace, recording: Boolean, modifier: Modifier = Modifier.fillMaxSize(), settings: HerbSettings = HerbSettings()) {
    val p = LocalPalette.current
    val herbColor = p.muted.toArgb()
    val mainColor = lerp(p.bg, p.muted, settings.mainTone).toArgb()
    val strength = if (recording) RECORDING_STRENGTH else 1f
    val density = LocalDensity.current.density
    val scene = remember(settings) { HerbScene(settings) }
    val tick = remember { mutableLongStateOf(0L) }
    var fieldTop by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(0) }
    val art by produceState<HerbArt?>(null, width, settings) {
        if (width > 0) {
            val mainSize = settings.mainWidth * width
            val largestUnitPx = mainSize * min(1f, settings.sizeNear * (1f + settings.sizeVariety)) / HerbShape.UNITS_TALL
            value = withContext(Dispatchers.Default) { HerbArt.build(mainSize, largestUnitPx) }
        }
    }
    val draw = remember { HerbDraw() }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val powerSave by rememberPowerSave(LocalContext.current)
    LaunchedEffect(scene, lifecycle, powerSave) {
        if (powerSave) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // An animator duration scale of 0 means the user asked for less motion.
            if (!ValueAnimator.areAnimatorsEnabled()) return@repeatOnLifecycle
            val frames = FrameStep(scene, tick)
            while (true) {
                withInfiniteAnimationFrameNanos(frames.onFrame)
                delay(FRAME_GAP_MS)
            }
        }
    }

    Canvas(
        modifier
            .onSizeChanged { width = it.width }
            .onGloballyPositioned { fieldTop = it.boundsInRoot().top },
    ) {
        // Reading the tick here redraws the canvas each frame without recomposing.
        val _ = tick.longValue
        val top = space.top - fieldTop
        val bottom = space.bottom - fieldTop
        val hasSpace = !top.isNaN() && !bottom.isNaN() && bottom > top
        scene.resize(size.width, size.height, if (hasSpace) top else 0f, if (hasSpace) bottom else size.height, settings.blurDp * density)
        val pictures = art ?: return@Canvas
        drawIntoCanvas { draw.frame(it.nativeCanvas, scene, pictures, strength, herbColor, mainColor, settings.mainOpacity) }
    }
}

/** While recording the small herbs are drawn at this share of their opacity, so the live words stand out. */
private const val RECORDING_STRENGTH = 0.55f

/**
 * The rest after a frame before waiting for the next one. Herbs move a few pixels a second, so about 30 frames a second
 * looks as smooth as more and costs half: 29 ms lands on the next display frame after 33 ms at 60, 90 and 120 Hz.
 */
private const val FRAME_GAP_MS = 29L

/** One frame of the loop: moves the scene by the time since the last frame and asks the canvas to redraw. */
private class FrameStep(private val scene: HerbScene, private val tick: androidx.compose.runtime.MutableLongState) {
    private var last = 0L

    // Made once, so a frame allocates nothing of its own.
    val onFrame: (Long) -> Unit = { now ->
        val dt = if (last == 0L) 0f else min(MAX_STEP_S, (now - last) / 1e9f)
        last = now
        scene.step(dt)
        tick.longValue = now
    }

    private companion object {
        const val MAX_STEP_S = 0.05f
    }
}

/** The herb pictures: each blur level at a few sizes, cropped to the herb plus room for its blur, and the main herb. */
private class HerbArt(
    val resolutions: Array<FloatArray>,
    val pictures: Array<Array<Bitmap>>,
    val pads: FloatArray,
    val main: Bitmap,
    val mainUnitPx: Float,
) {
    companion object {
        /** Draws every picture. Takes a few milliseconds, so it runs off the main thread. */
        fun build(mainSize: Float, largestUnitPx: Float): HerbArt {
            val levels = HerbScene.BLUR_UNITS
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val resolutions = Array(levels.size) { HerbScene.resolutions(it, largestUnitPx) }
            val pads = FloatArray(levels.size) { ceil(3 * levels[it]) + 1 }
            val pictures = Array(levels.size) { l -> Array(resolutions[l].size) { picture(resolutions[l][it], levels[l], pads[l], paint) } }
            val mainUnitPx = mainSize / HerbShape.UNITS_TALL
            return HerbArt(resolutions, pictures, pads, picture(mainUnitPx, 0f, 1f, paint), mainUnitPx)
        }

        /** The herb at [unitPx] pixels per grid unit, blurred by [blurUnits] grid units, as an alpha only picture. */
        private fun picture(unitPx: Float, blurUnits: Float, pad: Float, paint: Paint): Bitmap {
            val w = ceil((HerbShape.BOX_WIDTH + 2 * pad) * unitPx).toInt().coerceAtLeast(1)
            val h = ceil((HerbShape.BOX_HEIGHT + 2 * pad) * unitPx).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
            val matrix = Matrix().apply {
                setTranslate(pad - HerbShape.BOX_LEFT, pad - HerbShape.BOX_TOP)
                postScale(unitPx, unitPx)
            }
            // The blur is a Gaussian of the design's deviation; Android takes a radius, sigma = 0.57735 radius + 0.5.
            val sigma = blurUnits * unitPx
            paint.maskFilter = if (sigma > 0.6f) BlurMaskFilter((sigma - 0.5f) / 0.57735f, BlurMaskFilter.Blur.NORMAL) else null
            HerbShape.draw(android.graphics.Canvas(bitmap), paint, matrix)
            return bitmap
        }
    }
}

/** Draws one frame: the herbs behind the main herb, the main herb, then the herbs in front of it. Allocates nothing. */
private class HerbDraw {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()

    fun frame(canvas: android.graphics.Canvas, scene: HerbScene, art: HerbArt, strength: Float, herbColor: Int, mainColor: Int, mainOpacity: Float) {
        val ops = scene.layout(strength)
        herbs(canvas, scene, art, ops, front = false, herbColor)
        val scale = scene.mainSize / HerbShape.UNITS_TALL / art.mainUnitPx
        val u = scene.mainSize / HerbShape.UNITS_TALL
        matrix.setScale(scale, scale)
        matrix.postTranslate(scene.mainX + (HerbShape.BOX_LEFT - 1f - HerbShape.CENTER_X) * u, scene.mainY + (HerbShape.BOX_TOP - 1f - HerbShape.CENTER_Y) * u)
        paint.color = mainColor
        paint.alpha = (mainOpacity * 255).roundToInt()
        canvas.drawBitmap(art.main, matrix, paint)
        herbs(canvas, scene, art, ops, front = true, herbColor)
    }

    private fun herbs(canvas: android.graphics.Canvas, scene: HerbScene, art: HerbArt, ops: Int, front: Boolean, color: Int) {
        paint.color = color
        for (k in 0 until ops) {
            if (scene.opInFront(k) != front) continue
            val level = scene.opLevel(k)
            val u = scene.opSize(k) / HerbShape.UNITS_TALL
            val sizes = art.resolutions[level]
            val i = HerbScene.pick(sizes, u)
            val pad = art.pads[level]
            matrix.setScale(u / sizes[i], u / sizes[i])
            matrix.postTranslate((HerbShape.BOX_LEFT - pad - HerbShape.CENTER_X) * u, (HerbShape.BOX_TOP - pad - HerbShape.CENTER_Y) * u)
            matrix.postRotate(scene.opRotation(k))
            matrix.postTranslate(scene.opX(k), scene.opY(k))
            paint.alpha = (scene.opAlpha(k) * 255).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(art.pictures[level][i], matrix, paint)
        }
    }
}

/** True while battery saver is on; follows changes while the screen is shown. */
@Composable
private fun rememberPowerSave(context: Context): State<Boolean> {
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    val state = remember(context) { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                state.value = power?.isPowerSaveMode == true
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        state.value = power?.isPowerSaveMode == true
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state
}
