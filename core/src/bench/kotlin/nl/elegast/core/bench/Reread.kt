package nl.elegast.core.bench

import kotlin.math.ceil
import kotlin.math.roundToInt

/** The result of re-reading the last [windowSeconds] seconds [points] times. */
data class RereadStat(
    val windowSeconds: Int,
    val points: Int,
    val meanMs: Double,
    val medianMs: Double,
    val p95Ms: Double,
    val maxMs: Double,
    /** Mean decode time divided by the audio it read. Under 1 is faster than real time. */
    val realTimeFactor: Double,
    /** The share of every second the reading takes when it runs once a second. Over 1 it falls behind. */
    val dutyCycle: Double,
    /** True when 95 of 100 readings end within the second, so reading every second keeps up. */
    val keepsUp: Boolean,
)

/** The plan and the numbers of the re-read test: re-reading the end of a recording as if once a second while it records. */
object Reread {
    val WINDOWS_SECONDS = listOf(3, 5, 10)

    /** A live re-read comes once a second. */
    const val STEP_MS = 1000.0

    /**
     * The seconds into the recording at which the last [windowSeconds] seconds are read, one per second as in a live
     * re-read, from the first moment the window is full. At most [maxPoints], spread evenly over the recording, so a long
     * recording does not run for minutes. A recording shorter than the window gets one reading of all of it.
     */
    fun points(totalSeconds: Int, windowSeconds: Int, maxPoints: Int = 24): List<Int> {
        if (totalSeconds < 1) return emptyList()
        if (totalSeconds < windowSeconds) return listOf(totalSeconds)
        val all = (windowSeconds..totalSeconds).toList()
        if (all.size <= maxPoints || maxPoints < 2) return if (all.size <= maxPoints) all else listOf(all.last())
        return (0 until maxPoints).map { all[(it * (all.size - 1).toDouble() / (maxPoints - 1)).roundToInt()] }.distinct()
    }

    /** The kind of the records that hold the re-reads of a real recording, see `ReadStats.LIVE`. */
    const val LIVE_KIND = "live"

    /**
     * The numbers of the live re-reads that real recordings made, from the records: the wall time of each one (waiting for
     * the engine included) against the one second step. The window is the mean audio of a re-read. Null when none was made.
     */
    fun summarizeLive(records: List<BenchRecord>): RereadStat? {
        val live = records.filter { it.kind == LIVE_KIND }
        if (live.isEmpty()) return null
        return summarize(live.map { it.audioSeconds }.average().roundToInt().coerceAtLeast(1), live.map { it.wallMs })
    }

    /** The numbers of one window size from the time of each reading. [timesMs] must not be empty. */
    fun summarize(windowSeconds: Int, timesMs: List<Long>): RereadStat {
        require(timesMs.isNotEmpty()) { "No readings" }
        val sorted = timesMs.sorted().map { it.toDouble() }
        val mean = sorted.average()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        val p95 = sorted[ceil(0.95 * sorted.size).toInt().coerceIn(1, sorted.size) - 1]
        return RereadStat(
            windowSeconds = windowSeconds,
            points = sorted.size,
            meanMs = mean,
            medianMs = median,
            p95Ms = p95,
            maxMs = sorted.last(),
            realTimeFactor = mean / (windowSeconds * 1000.0),
            dutyCycle = mean / STEP_MS,
            keepsUp = p95 <= STEP_MS,
        )
    }
}
