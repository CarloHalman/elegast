package nl.elegast.core.internal

/** A stretch of audio spoken by one speaker. Meeting mode will fill in the speaker labels with an implementation. */
internal data class SpeakerTurn(val startMs: Long, val endMs: Long, val speaker: String)

internal interface Diarizer {
    /** [samples] are mono floats between -1 and 1. */
    suspend fun diarize(samples: FloatArray, sampleRate: Int): List<SpeakerTurn>
}
