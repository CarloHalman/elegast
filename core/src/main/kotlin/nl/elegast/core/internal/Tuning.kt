package nl.elegast.core.internal

/**
 * Every setting that decides how well quiet or distant speech is heard, in one place. The recorder and the readers take
 * the current value when they start a recording or a reading, so a change holds from the next one on.
 */
internal data class AudioTuning(
    /** How sure the voice detector must be, from 0 to 1, before a block counts as speech. Lower hears quieter speech. */
    val vadThreshold: Float = 0.3f,
    /** Sound kept from before the speech was confirmed, so the start of a word is not cut off. */
    val preRollMs: Int = 450,
    /** Speech must last this long before a piece starts, so a click does not start one. */
    val onsetMs: Int = 60,
    /** Silence that must last this long after speech before the piece ends, so the end of a word is not cut off. */
    val hangoverMs: Int = 450,
    /** Lifts quiet speech before the voice detector and the speech model see it. The saved audio file is never changed. */
    val gainOn: Boolean = true,
    /** The speech level the gain aims at, in decibels below full scale. */
    val gainTargetDb: Float = -22f,
    /** The most the gain may lift, in decibels. Noise is lifted too, so this stays modest. */
    val gainMaxDb: Float = 24f,
)

/** The tuning in use. Only the bench build changes it. */
internal object Tuning {
    @Volatile
    var current = AudioTuning()
}
