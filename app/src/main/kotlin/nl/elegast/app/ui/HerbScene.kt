package nl.elegast.app.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * The tuned values of the herb field, in the units of the herb design page. Shares are fractions (0.12 for 12%).
 * Sizes of the small herbs are shares of the main herb; the main herb's height is a share of the screen width.
 */
data class HerbSettings(
    /** The herb count at the top and at the bottom of the swell, and the seconds of one round from fewest to most and back. */
    val most: Int = 32,
    val fewest: Int = 16,
    val swellSeconds: Float = 60f,
    val mainWidth: Float = 1.02f,
    /** How much of the herb colour is mixed into the background for the main herb. */
    val mainTone: Float = 0.12f,
    val mainOpacity: Float = 0.85f,
    /** Up from the middle of the free space, as a share of its height. 0 is centred. */
    val mainHeight: Float = 0f,
    /** Share of the time a herb drifts in front of the main herb. */
    val inFront: Float = 0.10f,
    val sizeFar: Float = 0.10f,
    val sizeNear: Float = 0.50f,
    /** Each herb gets its own scale from 1 minus this to 1 plus this. */
    val sizeVariety: Float = 0.40f,
    val opacityLow: Float = 0.06f,
    val opacityHigh: Float = 0.50f,
    val fog: Float = 0.50f,
    val blurDp: Float = 3f,
    val drift: Float = 1f,
    val depth: Float = 3f,
    val spin: Float = 2f,
    /** Share of new herbs that come forward; the rest drift away into the distance. */
    val forward: Float = 0.30f,
    /** How many herbs may overlap in one spot, and how firmly one more steers away (0 is off, 50 the design's middle). */
    val crowdLimit: Int = 2,
    val avoid: Float = 50f,
)

/** One small herb. Positions are shares of the screen around its middle; the placed values are pixels. */
internal class Herb {
    var dir = 1
    var z0 = 0f
    var z = 0f
    var x = 0f
    var y = 0f
    var sp = 1f
    var vx = 0f
    var vy = 0f
    var rot = 0f
    var vr = 0f
    var bq = 0f
    var ph = 0f
    var oq = 0f
    var front = false
    var pvx = 0f
    var pvy = 0f
    var joined = 0.0
    var dead = false
    var leaving = false
    var out = 0f
    var clear = false

    // Where it is drawn, from place().
    var sx = 0f
    var sy = 0f
    var size = 0f

    // Its turned box and the push of this frame, for the crowding.
    var hw = 0f
    var hh = 0f
    var c = 1f
    var s = 0f
    var ax = 0f
    var ay = 0f
}

/**
 * The moving herb field of the record screen: the motion rules of the herb design page. Herbs drift, turn and come forward
 * or go into the distance; their number swells slowly between fewest and most; a herb only now and then passes in front of
 * the still main herb; and when more herbs than the crowding limit overlap in one spot, the latest ones steer softly away.
 *
 * Plain Kotlin and no allocation per frame: [step] moves the field, [layout] lists what to draw, back to front.
 */
class HerbScene(val settings: HerbSettings = HerbSettings(), private val random: Random = Random.Default) {
    internal val herbs = Array(settings.most) { Herb() }

    /** Seconds of motion so far. */
    var time = 0.0
        private set

    var width = 0f
        private set
    var height = 0f
        private set
    private var freeTop = 0f
    private var freeBottom = 0f
    private var blurPx = 0f
    private var frontShare = -1f

    // Scratch space, sized once.
    private val n = herbs.size
    private val vis = IntArray(n)
    private val nbCount = IntArray(n)
    private val nb = IntArray(n * n)
    private val group = IntArray(n + 1)
    private val order = IntArray(n)
    private val opHerb = IntArray(2 * n)
    private val opLevel = IntArray(2 * n)
    private val opAlpha = FloatArray(2 * n)

    init {
        val want = swellTarget(0.0)
        for (i in herbs.indices) {
            val h = spawn(herbs[i], true)
            h.dead = i >= want
            h.out = if (h.dead) 0f else 1f
        }
    }

    /**
     * Sets the field size in pixels, the free space between the top bar and the voice bars (its top and bottom in pixels from
     * the field's top) and the farthest blur in pixels. Cheap, so it may run on every draw.
     */
    fun resize(width: Float, height: Float, freeTop: Float, freeBottom: Float, blurPx: Float) {
        this.width = width
        this.height = height
        this.freeTop = freeTop
        this.freeBottom = freeBottom
        this.blurPx = blurPx
    }

    /** The main herb: its height in pixels and its centre, in the middle of the free space. */
    val mainSize: Float get() = settings.mainWidth * width
    val mainX: Float get() = width / 2
    val mainY: Float get() = (freeTop + freeBottom) / 2 - settings.mainHeight * (freeBottom - freeTop)

    /** The herbs on screen now, those fading out included. */
    val alive: Int get() = herbs.count { !it.dead }

    /** The count the swell asks for at [t] seconds. */
    fun swellTarget(t: Double): Int {
        val lo = min(settings.fewest, settings.most)
        val hi = settings.most
        return (lo + (hi - lo) * (0.5 + 0.5 * sin(t * 2 * PI / settings.swellSeconds))).roundToInt()
    }

    /** Moves the field on by [dt] seconds. Does nothing before the first [resize]. */
    fun step(dt: Float) {
        if (width <= 0f || height <= 0f) return
        time += dt
        swell(dt)
        crowding(dt)
        val vz = settings.depth / 50f / 24f
        val vd = settings.drift / 50f * 0.03f
        val vr = settings.spin / 50f * 6f
        for (h in herbs) {
            if (h.dead) continue
            h.z += h.dir * vz * h.sp * dt
            h.x += (h.vx * vd * h.sp + h.pvx) * dt
            h.y += (h.vy * vd * h.sp + h.pvy) * dt
            h.rot += h.vr * vr * dt
            var gone = progress(h) >= 1f || h.z < 0f || h.z > 1f
            if (!gone) {
                place(h)
                val m = h.size * 0.7f
                gone = h.sx < -m || h.sx > width + m || h.sy < -m || h.sy > height + m
            }
            if (gone) {
                spawn(h, false)
                if (h.leaving) {
                    h.dead = true
                    h.leaving = false
                    h.out = 0f
                }
            }
        }
        steerFront(dt)
    }

    /**
     * Lists the herbs to draw, back to front, and returns how many draws there are. A herb is drawn from one or two blur
     * levels of its picture, mixed by their opacities. [strength] scales every small herb's opacity.
     */
    fun layout(strength: Float): Int {
        var count = 0
        for (h in herbs.indices) if (!herbs[h].dead) order[count++] = h
        // Insertion sort by depth: the order hardly changes between frames, so this is close to one pass.
        for (i in 1 until count) {
            val v = order[i]
            val z = herbs[v].z
            var j = i - 1
            while (j >= 0 && herbs[order[j]].z > z) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = v
        }
        val lo = min(settings.opacityLow, settings.opacityHigh)
        val hi = max(settings.opacityLow, settings.opacityHigh)
        val last = BLUR_UNITS[BLUR_UNITS.size - 1]
        var ops = 0
        for (k in 0 until count) {
            val i = order[k]
            val h = herbs[i]
            place(h)
            val far = 1f - h.z
            val u = h.size / HerbShape.UNITS_TALL
            val a = (lo + (hi - lo) * h.oq) * (1f - settings.fog * far) * (1f - mistAt(h.sx, h.sy)) * envelope(h) * h.out * strength
            if (a <= 0.003f) continue
            val bu = min(last, blurPx * far.pow(1.2f) / max(0.05f, u))
            var level = 0
            while (level < BLUR_UNITS.size - 2 && bu > BLUR_UNITS[level + 1]) level++
            val fr = ((bu - BLUR_UNITS[level]) / (BLUR_UNITS[level + 1] - BLUR_UNITS[level])).coerceIn(0f, 1f)
            if (fr < 0.92f) ops = addOp(ops, i, level, a * (if (fr < 0.08f) 1f else 1f - fr))
            if (fr > 0.08f) ops = addOp(ops, i, level + 1, a * (if (fr > 0.92f) 1f else fr))
        }
        return ops
    }

    private fun addOp(at: Int, herb: Int, level: Int, alpha: Float): Int {
        opHerb[at] = herb
        opLevel[at] = level
        opAlpha[at] = alpha
        return at + 1
    }

    /** One draw of [layout]: centre in pixels, height in pixels, turn in degrees, blur level, opacity, and its layer. */
    internal fun opX(k: Int): Float = herbs[opHerb[k]].sx
    internal fun opY(k: Int): Float = herbs[opHerb[k]].sy
    internal fun opSize(k: Int): Float = herbs[opHerb[k]].size
    internal fun opRotation(k: Int): Float = herbs[opHerb[k]].rot
    internal fun opDepth(k: Int): Float = herbs[opHerb[k]].z
    internal fun opLevel(k: Int): Int = opLevel[k]
    internal fun opAlpha(k: Int): Float = opAlpha[k]
    internal fun opInFront(k: Int): Boolean = herbs[opHerb[k]].front

    private fun rnd(a: Float, b: Float): Float = a + random.nextFloat() * (b - a)

    internal fun spawn(h: Herb, initial: Boolean): Herb {
        h.dir = if (random.nextFloat() < settings.forward) 1 else -1
        h.z0 = if (h.dir > 0) rnd(0f, 0.06f) else rnd(0.55f, 1f)
        h.z = if (initial) (if (h.dir > 0) rnd(h.z0, 1f) else rnd(0f, h.z0)) else h.z0
        h.x = rnd(-0.62f, 0.62f)
        h.y = rnd(-0.5f, 0.62f)
        h.sp = rnd(0.6f, 1.4f)
        val a = rnd(0f, 2f * PI.toFloat())
        h.vx = cos(a)
        h.vy = sin(a) * 0.7f
        h.rot = rnd(-45f, 45f)
        h.vr = rnd(-1f, 1f)
        h.bq = rnd(-1f, 1f)
        h.ph = rnd(0f, 6.283f)
        h.oq = random.nextFloat()
        h.front = false
        h.pvx = 0f
        h.pvy = 0f
        h.joined = 0.0
        return h
    }

    private fun swell(dt: Float) {
        val want = swellTarget(time)
        var alive = 0
        for (h in herbs) if (!h.dead && !h.leaving) alive++
        if (alive > want) {
            // The farthest, faintest herb leaves first, never one in front of the main herb.
            var pick: Herb? = null
            var best = Float.MAX_VALUE
            for (h in herbs) {
                if (h.dead || h.leaving || h.front) continue
                val v = h.z * envelope(h)
                if (v < best) {
                    best = v
                    pick = h
                }
            }
            pick?.leaving = true
        } else if (alive < want) {
            val back = herbs.firstOrNull { it.leaving }
            if (back != null) {
                back.leaving = false
            } else {
                val d = herbs.firstOrNull { it.dead }
                if (d != null) {
                    spawn(d, false)
                    d.dir = 1
                    d.z0 = rnd(0f, 0.06f)
                    d.z = d.z0
                    d.dead = false
                    d.out = 1f
                }
            }
        }
        for (h in herbs) {
            if (h.dead) continue
            h.out = (h.out + (if (h.leaving) -dt else dt) / FADE_S).coerceIn(0f, 1f)
            if (h.leaving) {
                h.z = max(0f, h.z - 0.04f * dt)
                if (h.out <= 0f) {
                    h.dead = true
                    h.leaving = false
                    h.front = false
                }
            }
        }
    }

    private fun progress(h: Herb): Float =
        if (h.dir > 0) (h.z - h.z0) / max(0.001f, 1f - h.z0) else (h.z0 - h.z) / max(0.001f, h.z0)

    /** Fades a herb in as it starts its way and out before it ends. */
    internal fun envelope(h: Herb): Float {
        val pr = progress(h)
        return smooth(0f, 0.14f, pr) * (1f - smooth(0.84f, 1f, pr))
    }

    internal fun place(h: Herb) {
        val persp = 0.5f + 0.9f * h.z
        val t = time
        val wob = sin(t * 0.25 + h.ph).toFloat()
        h.sx = width / 2 + (h.x + wob * 0.012f) * width * persp
        h.sy = height / 2 + (h.y + cos(t * 0.2 + h.ph).toFloat() * 0.01f) * height * persp
        val lo = min(settings.sizeFar, settings.sizeNear)
        val hi = max(settings.sizeFar, settings.sizeNear)
        // Depth size times its own scale, never bigger than the main herb.
        h.size = mainSize * min(1f, (lo + (hi - lo) * h.z) * (1f + h.bq * settings.sizeVariety))
    }

    /** Does a placed herb cover part of the main herb? Both as boxes, the herb's turned box taken as a circle. */
    internal fun overMain(h: Herb): Boolean {
        val u = mainSize / HerbShape.UNITS_TALL
        val hw = HerbShape.BOX_WIDTH * u / 2
        val hh = HerbShape.BOX_HEIGHT * u / 2
        val r = h.size * 0.42f
        return abs(h.sx - mainX) < hw * 0.8f + r && abs(h.sy - mainY) < hh * 0.9f + r
    }

    /**
     * In front of the main herb: a herb only changes layer while it is clear of the main herb, so it never pops. The share of
     * time with a herb in front is measured over about ten minutes and kept near the setting.
     */
    private fun steerFront(dt: Float) {
        val want = settings.inFront
        if (frontShare < 0f) frontShare = want
        var over = false
        var any = false
        for (h in herbs) {
            if (h.dead) continue
            place(h)
            val on = overMain(h) && envelope(h) > 0.05f
            h.clear = !on
            if (h.front) {
                any = true
                if (on) over = true
            }
        }
        frontShare += ((if (over) 1f else 0f) - frontShare) * min(1f, dt / FRONT_WINDOW_S)
        for (h in herbs) if (!h.dead && h.clear && h.front && (frontShare > want || want == 0f)) h.front = false
        if (!any && want > 0f && frontShare < want) {
            // Pick a clear herb that is heading towards the main herb.
            var toward = 0
            for (h in herbs) if (headsToMain(h)) toward++
            if (toward > 0) {
                var k = random.nextInt(toward)
                for (h in herbs) if (headsToMain(h) && k-- == 0) {
                    h.front = true
                    break
                }
            }
        }
    }

    private fun headsToMain(h: Herb): Boolean =
        !h.dead && h.clear && !h.leaving && (mainX - h.sx) * h.vx + (mainY - h.sy) * h.vy > 0f && envelope(h) > 0.3f

    /**
     * Crowding: two herbs may pass over each other. When more than the limit overlap in one spot, the ones that came last
     * steer softly away from the others. Two herbs overlap when their turned boxes do, trimmed a little, since the herb does
     * not fill its corners.
     */
    private fun crowding(dt: Float) {
        var nv = 0
        for (i in herbs.indices) {
            val h = herbs[i]
            if (h.dead || h.out * envelope(h) < 0.15f) {
                h.joined = 0.0
                continue
            }
            place(h)
            val u = h.size / HerbShape.UNITS_TALL
            val r = h.rot * PI.toFloat() / 180f
            h.hw = HerbShape.BOX_WIDTH * u / 2 * BOX_TRIM
            h.hh = HerbShape.BOX_HEIGHT * u / 2 * BOX_TRIM
            h.c = cos(r)
            h.s = sin(r)
            nbCount[i] = 0
            vis[nv++] = i
        }
        for (p in 0 until nv) for (q in p + 1 until nv) {
            val a = vis[p]
            val b = vis[q]
            if (boxesMeet(herbs[a], herbs[b])) {
                nb[a * n + nbCount[a]++] = b
                nb[b * n + nbCount[b]++] = a
            }
        }
        for (p in 0 until nv) {
            val i = vis[p]
            val h = herbs[i]
            h.ax = 0f
            h.ay = 0f
            if (nbCount[i] == 0) h.joined = 0.0 else if (h.joined == 0.0) h.joined = time
        }
        val speed = settings.avoid / 50f * AVOID_SPEED
        val limit = settings.crowdLimit
        // Every spot with more herbs than the limit: the limit's worth that were there first stay, each later one is pushed
        // away from the others in that spot.
        if (speed > 0f) for (p in 0 until nv) {
            val i = vis[p]
            if (nbCount[i] < limit) continue
            var size = 0
            group[size++] = i
            for (k in 0 until nbCount[i]) group[size++] = nb[i * n + k]
            for (a in 1 until size) {
                val v = group[a]
                val j = herbs[v].joined
                var b = a - 1
                while (b >= 0 && herbs[group[b]].joined > j) {
                    group[b + 1] = group[b]
                    b--
                }
                group[b + 1] = v
            }
            var sumX = 0f
            var sumY = 0f
            for (g in 0 until size) {
                sumX += herbs[group[g]].sx
                sumY += herbs[group[g]].sy
            }
            for (g in limit until size) {
                val m = herbs[group[g]]
                val others = size - 1
                var dx = m.sx - (sumX - m.sx) / others
                var dy = m.sy - (sumY - m.sy) / others
                var d = hypot(dx, dy)
                if (d < 0.5f) {
                    dx = cos(m.ph)
                    dy = sin(m.ph)
                    d = 1f
                }
                m.ax += dx / d
                m.ay += dy / d
            }
        }
        val e = min(1f, dt / CROWD_EASE_S)
        for (p in 0 until nv) {
            val h = herbs[vis[p]]
            val persp = 0.5f + 0.9f * h.z
            val d = hypot(h.ax, h.ay)
            val k = if (d > 1f) speed / d else speed
            val tx = h.ax * k / persp
            val ty = h.ay * k * width / height / persp
            h.pvx += (tx - h.pvx) * e
            h.pvy += (ty - h.pvy) * e
        }
    }

    /** The fog of a far herb and the mist in the middle of the screen, where the text sits, both make it fainter. */
    private fun mistAt(x: Float, y: Float): Float {
        val d = hypot(x - width / 2, y - height * 0.46f) / (height * 0.62f)
        val f = settings.fog
        return f * when {
            d < 0.6f -> 0.5f - 0.32f * d / 0.6f
            d < 1f -> 0.18f * (1f - d) / 0.4f
            else -> 0f
        }
    }

    companion object {
        /** The blur levels of the herb pictures, in grid units (a herb is about 70 units tall). */
        val BLUR_UNITS = floatArrayOf(0f, 0.35f, 0.7f, 1.1f, 1.6f, 2.3f, 3.2f, 4.5f, 6.3f)

        /** Pixels per grid unit of the pictures of a blur level: sharp ones come larger, as they show more detail. */
        fun resolutions(level: Int, largestUnitPx: Float): FloatArray = when (level) {
            0 -> sizesUpTo(largestUnitPx)
            1, 2 -> floatArrayOf(0.5f, 1f, 2f, 4f)
            else -> floatArrayOf(0.5f, 1f, 2f)
        }

        private fun sizesUpTo(largest: Float): FloatArray {
            val all = floatArrayOf(0.5f, 1f, 2f, 4f, 8f, 12f, 16f)
            var k = 5
            while (k < all.size && all[k - 1] < largest) k++
            return all.copyOf(k)
        }

        /** The first picture with at least [unitPx] pixels per grid unit, else the largest. */
        fun pick(resolutions: FloatArray, unitPx: Float): Int {
            for (i in resolutions.indices) if (resolutions[i] >= unitPx) return i
            return resolutions.size - 1
        }

        private const val FADE_S = 4f
        private const val FRONT_WINDOW_S = 600f
        private const val CROWD_EASE_S = 1.5f
        private const val BOX_TRIM = 0.85f

        /** Push speed at strength 50, in screen widths per second. */
        private const val AVOID_SPEED = 0.02f

        private fun smooth(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3 - 2 * t)
        }

        /** Two turned boxes overlap unless one of their four side directions separates them. */
        private fun boxesMeet(a: Herb, b: Herb): Boolean {
            val dx = b.sx - a.sx
            val dy = b.sy - a.sy
            return !(apart(a, b, dx, dy, a.c, a.s) || apart(a, b, dx, dy, -a.s, a.c) ||
                apart(a, b, dx, dy, b.c, b.s) || apart(a, b, dx, dy, -b.s, b.c))
        }

        private fun apart(a: Herb, b: Herb, dx: Float, dy: Float, lx: Float, ly: Float): Boolean {
            val ra = a.hw * abs(a.c * lx + a.s * ly) + a.hh * abs(-a.s * lx + a.c * ly)
            val rb = b.hw * abs(b.c * lx + b.s * ly) + b.hh * abs(-b.s * lx + b.c * ly)
            return abs(dx * lx + dy * ly) > ra + rb
        }
    }
}
