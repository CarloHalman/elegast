package nl.elegast.core.internal

/**
 * Every setting that decides how well quiet or distant speech is heard, in one place. The recorder and the readers take
 * the current value when they start a recording or a reading, so a change holds from the next one on.
 */
internal data class AudioTuning(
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
