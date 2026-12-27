package nl.elegast.app

import nl.elegast.core.LiveText

/**
 * How long the lines of recent notes stay on the record screen, in one place so it can be tuned. A line counts its age
 * from its own time stamp on the wall clock, also while another screen is open: it is fully visible at first, then fades,
 * the oldest faintest, and is gone after [SHOWN_MS].
 */
internal object LineAge {
    /** A line is fully visible this long after it was said. */
    const val FULL_MS = 15_000L

    /** Then it fades, and from this age on it is not shown. */
    const val SHOWN_MS = 120_000L

    /** How often the fade is redrawn. A step is under 1% of the fade, too small to see. */
    const val TICK_MS = 1_000L

    /** How visible a line is, from 1 down to 0, when it was said [ageMs] ago. */
    fun alpha(ageMs: Long): Float = when {
        ageMs <= FULL_MS -> 1f
        ageMs >= SHOWN_MS -> 0f
        else -> 1f - (ageMs - FULL_MS).toFloat() / (SHOWN_MS - FULL_MS)
    }
}

/**
 * One line on the record screen: said at [saidAtMillis] on the wall clock, [startMs] into its note, with the words the
 * next reading may still change in [tentative].
 */
internal data class RecentLine(
    val saidAtMillis: Long,
    val startMs: Long,
    val text: String,
    val tentative: String = "",
)

/** The lines the record screen shows for the last recording, each with the time it was said. */
internal fun recentLines(live: LiveText): List<RecentLine> =
    live.lines.map { RecentLine(live.startedAtMillis + it.startMs, it.startMs, it.text, it.tentative) }
