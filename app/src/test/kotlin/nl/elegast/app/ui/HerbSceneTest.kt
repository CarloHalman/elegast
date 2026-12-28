package nl.elegast.app.ui

import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HerbSceneTest {
    private companion object {
        const val W = 1080f
        const val H = 2424f
        const val FPS = 30
        const val DT = 1f / FPS
    }

    /** A phone sized scene with the free space from 240 to 1800 pixels and a fixed seed. */
    private fun scene(seed: Int = 1, settings: HerbSettings = HerbSettings()) =
        HerbScene(settings, Random(seed)).apply { resize(W, H, 240f, 1800f, 3f * 2.625f) }

    private fun HerbScene.run(seconds: Float, each: (HerbScene) -> Unit = {}) {
        repeat((seconds * FPS).toInt()) {
            step(DT)
            each(this)
        }
    }

    @Test fun theSwellGoesFromTheMiddleUpToMostAndDownToFewest() {
        val s = scene()
        assertEquals(24, s.swellTarget(0.0))
        assertEquals(32, s.swellTarget(15.0))
        assertEquals(16, s.swellTarget(45.0))
        assertEquals(24, s.alive)
    }

    @Test fun theHerbCountFollowsTheSwellWithAShortLag() {
        val s = scene()
        var worst = 0
        s.run(300f) {
            // A leaving herb fades for 4 seconds, so allow the count the swell asked for up to 5 seconds ago.
            val lagged = it.swellTarget(it.time - 5.0)
            val now = it.swellTarget(it.time)
            val off = minOf(abs(it.alive - lagged), abs(it.alive - now))
            if (it.time > 5) worst = maxOf(worst, off)
        }
        assertTrue("count strays $worst from the swell", worst <= 3)
    }

    @Test fun theMainHerbIsCentredInTheFreeSpaceAndAsTallAsTheWidthSays() {
        val s = scene()
        assertEquals(1020f, s.mainY, 0.01f)
        assertEquals(W / 2, s.mainX, 0.01f)
        assertEquals(1.02f * W, s.mainSize, 0.01f)
    }

    @Test fun noSmallHerbGrowsPastItsDepthSizeRangeOrTheMainHerb() {
        val s = scene()
        s.run(120f) {
            for (h in it.herbs) {
                if (h.dead) continue
                it.place(h)
                assertTrue(h.size <= it.mainSize)
                assertTrue(h.size >= 0.10f * 0.6f * it.mainSize - 0.5f)
                assertTrue(h.size <= 0.50f * 1.4f * it.mainSize + 0.5f)
            }
        }
    }

    @Test fun aThirdHerbInOneSpotSteersAwayAndTheFirstTwoStay() {
        val s = scene()
        for (h in s.herbs) h.dead = true
        for (i in 0..2) {
            val h = s.herbs[i]
            s.spawn(h, false)
            h.dead = false
            h.out = 1f
            h.dir = 1
            h.z0 = 0f
            h.z = 0.5f
            h.x = if (i == 2) 0.02f else 0f
            h.y = 0f
            h.rot = 0f
        }
        s.herbs[0].joined = 0.001
        s.herbs[1].joined = 0.002
        s.step(DT)
        assertEquals(0f, s.herbs[0].pvx, 0f)
        assertEquals(0f, s.herbs[1].pvx, 0f)
        assertTrue("the third is pushed away to the right", s.herbs[2].pvx > 0f)
    }

    @Test fun twoHerbsInOneSpotAreLeftAlone() {
        val s = scene()
        for (h in s.herbs) h.dead = true
        for (i in 0..1) {
            val h = s.herbs[i]
            s.spawn(h, false)
            h.dead = false
            h.out = 1f
            h.dir = 1
            h.z0 = 0f
            h.z = 0.5f
            h.x = 0.01f * i
            h.y = 0f
        }
        s.step(DT)
        assertEquals(0f, s.herbs[0].pvx, 0f)
        assertEquals(0f, s.herbs[1].pvx, 0f)
    }

    @Test fun aHerbIsInFrontOfTheMainHerbAboutATenthOfTheTime() {
        // One passage lasts long with slow drift, so a single run swings a lot. The design page gives 0 to 13% per half hour
        // at these settings, about 7% on average: below the setting of 10%, as a slow herb often leaves before it gets there.
        var over = 0L
        var frames = 0L
        for (seed in 1..4) {
            scene(seed).run(1800f) { s ->
                frames++
                if (s.herbs.any { !it.dead && it.front && s.overMain(it) && s.envelope(it) > 0.05f }) over++
            }
        }
        val share = over.toFloat() / frames
        println("herb in front of the main herb: %.3f of the time".format(share))
        assertTrue("front share $share", share in 0.03f..0.15f)
    }

    @Test fun theLayoutDrawsBackToFrontWithinTheBlurLevels() {
        val s = scene()
        s.run(30f)
        val ops = s.layout(1f)
        assertTrue(ops > 0)
        var lastZ = -1f
        for (k in 0 until ops) {
            assertTrue(s.opLevel(k) in HerbScene.BLUR_UNITS.indices)
            assertTrue(s.opAlpha(k) in 0f..0.5f)
            assertTrue(s.opSize(k) > 0f)
            assertTrue(s.opDepth(k) >= lastZ)
            lastZ = s.opDepth(k)
        }
    }

    @Test fun aSharpBigHerbPicksAPictureAtLeastItsSize() {
        val sizes = HerbScene.resolutions(0, 11f)
        assertEquals(12f, sizes.last(), 0f)
        assertEquals(4, HerbScene.pick(sizes, 7.5f))
        assertEquals(sizes.size - 1, HerbScene.pick(sizes, 50f))
        assertEquals(2f, HerbScene.resolutions(5, 11f).last(), 0f)
    }

    @Test fun aFrameAllocatesNothingAndTakesWellUnderAMillisecond() {
        val s = scene()
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val thread = Thread.currentThread().threadId()
        repeat(20_000) {
            s.step(DT)
            s.layout(1f)
        }
        val frames = 20_000
        val before = bean.getThreadAllocatedBytes(thread)
        val start = bean.currentThreadCpuTime
        repeat(frames) {
            s.step(DT)
            s.layout(1f)
        }
        val nanos = bean.currentThreadCpuTime - start
        val bytes = bean.getThreadAllocatedBytes(thread) - before
        val perFrameUs = nanos / 1000.0 / frames
        println("herb frame: %.1f us, %d bytes over %d frames, %d herbs on screen".format(perFrameUs, bytes, frames, s.alive))
        // The two readings of the allocation counter may themselves allocate a few hundred bytes.
        assertTrue("allocated $bytes bytes over $frames frames", bytes < 1024)
        assertTrue("a frame took $perFrameUs us", perFrameUs < 1000.0)
    }
}
