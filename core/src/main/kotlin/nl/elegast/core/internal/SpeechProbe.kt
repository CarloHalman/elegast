package nl.elegast.core.internal

/**
 * One timed reading. [kind] is [NOTE] for a whole recorded file or [PIECE] for one piece of speech read alone, such as the
 * live preview at a pause, or [LIVE] for one re-read of the tail of the piece being spoken. [audioMs] is the audio that was read, [wallMs] the whole time the call took, [decodeMs] the time the
 * model itself decoded (so without the voice detector and without waiting for the model lock) and [modelLoadMs] the time
 * spent loading the model for it, 0 when it was loaded already.
 */
internal class ReadStats(
    val kind: String,
    val modelId: String,
    val audioMs: Long,
    val wallMs: Long,
    val decodeMs: Long,
    val modelLoadMs: Long,
    val threads: Int,
) {
    companion object {
        const val NOTE = "note"
        const val PIECE = "piece"
        const val LIVE = "live"
    }
}

/** Hears every reading. The normal build uses [None]; the bench build records them. */
internal fun interface SpeechProbe {
    fun read(stats: ReadStats)

    object None : SpeechProbe {
        override fun read(stats: ReadStats) = Unit
    }
}
