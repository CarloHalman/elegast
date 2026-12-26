package nl.elegast.core.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RereadTest {
    @Test
    fun theWindowsAreThreeFiveAndTenSeconds() {
        assertEquals(listOf(3, 5, 10), Reread.WINDOWS_SECONDS)
    }

    @Test
    fun aShortRecordingIsReadOncePerSecondFromTheFirstFullWindow() {
        assertEquals(listOf(3, 4, 5, 6, 7, 8), Reread.points(8, 3))
        assertEquals(listOf(10), Reread.points(10, 10))
    }

    @Test
    fun aRecordingShorterThanTheWindowIsReadOnceInFull() {
        assertEquals(listOf(4), Reread.points(4, 10))
        assertTrue(Reread.points(0, 3).isEmpty())
    }

    @Test
    fun aLongRecordingIsSpreadOverAtMostTheMaximumKeepingBothEnds() {
        val points = Reread.points(300, 5, maxPoints = 24)
        assertEquals(24, points.size)
        assertEquals(5, points.first())
        assertEquals(300, points.last())
        assertEquals(points.sorted(), points)
        assertEquals(points.distinct(), points)
    }

    @Test
    fun theSummaryHasMeanMedianAndNearestRankPercentile() {
        val stat = Reread.summarize(5, (1..20).map { it * 50L })
        assertEquals(20, stat.points)
        assertEquals(525.0, stat.meanMs, 0.001)
        assertEquals(525.0, stat.medianMs, 0.001)
        // The 95th percentile by nearest rank of 20 readings is the 19th.
        assertEquals(950.0, stat.p95Ms, 0.001)
        assertEquals(1000.0, stat.maxMs, 0.001)
        assertEquals(0.105, stat.realTimeFactor, 0.0001)
        assertEquals(0.525, stat.dutyCycle, 0.0001)
        assertTrue(stat.keepsUp)
    }

    @Test
    fun readingsSlowerThanASecondDoNotKeepUp() {
        val stat = Reread.summarize(10, listOf(900L, 1300L, 1500L, 1400L))
        assertFalse(stat.keepsUp)
        assertTrue(stat.dutyCycle > 1.0)
    }

    @Test
    fun oneSlowReadingInTwentyStillKeepsUp() {
        val times = List(19) { 400L } + 3000L
        assertTrue(Reread.summarize(3, times).keepsUp)
    }

    @Test
    fun anOddCountTakesTheMiddleReading() {
        assertEquals(300.0, Reread.summarize(3, listOf(900L, 100L, 300L)).medianMs, 0.001)
    }
}
