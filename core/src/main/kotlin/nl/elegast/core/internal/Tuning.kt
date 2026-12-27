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

    /** The threads the speech model reads with. A change applies from the next piece of speech on. */
    @Volatile
    var speechThreads = DEFAULT_SPEECH_THREADS

    const val DEFAULT_SPEECH_THREADS = 4
}

/** The values of meeting mode, in one place. */
internal object SpeakerTuning {
    /**
     * The longest meeting that gets speaker labels. The reader needs the whole recording as floats at once (4 bytes a
     * sample, 154 MB at this length), so a longer one is saved without labels.
     */
    const val MAX_MEETING_MS = 40L * 60_000

    /** How well two voices must match to count as one speaker, from 0 to 1. Lower finds more speakers. */
    const val CLUSTER_THRESHOLD = 0.5f

    /** Threads of the two speaker models. The rest of the phone keeps the others. */
    const val THREADS = 2

    /** Samples read from the file at a time. */
    const val READ_BLOCK = 1 shl 15
}
