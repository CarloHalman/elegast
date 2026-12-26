package nl.elegast.app

/** How long a line of the live transcript stays, in one place so it can be tuned. */
internal object LineFade {
    /** A line is fully visible this long after it last changed. */
    const val HOLD_MS = 6_000L

    /** Then it fades to nothing over this long. */
    const val FADE_MS = 6_000L

    /** How often the fade is redrawn. */
    const val TICK_MS = 200L

    /** How visible a line is, from 1 down to 0, when it last changed [ageMs] ago. */
    fun alpha(ageMs: Long): Float = when {
        ageMs <= HOLD_MS -> 1f
        ageMs >= HOLD_MS + FADE_MS -> 0f
        else -> 1f - (ageMs - HOLD_MS).toFloat() / FADE_MS
    }
}

/** A paragraph of the live transcript and the time it last changed. */
internal data class LiveLine(val text: String, val changedAtMillis: Long)

/**
 * Remembers when each paragraph of the live transcript last changed, so a paragraph fades by its own age and not by its
 * place in the list. It lives as long as the app, so leaving the screen and coming back does not bring faded lines back.
 */
internal class LiveLines {
    private var lines: List<LiveLine> = emptyList()

    /** The paragraphs as they are now: one that is the same as before keeps its time, a new or changed one gets [now]. */
    @Synchronized
    fun update(paragraphs: List<String>, now: Long): List<LiveLine> {
        lines = paragraphs.mapIndexed { i, text -> lines.getOrNull(i)?.takeIf { it.text == text } ?: LiveLine(text, now) }
        return lines
    }

    @Synchronized
    fun clear() {
        lines = emptyList()
    }

    companion object {
        val shared = LiveLines()
    }
}
