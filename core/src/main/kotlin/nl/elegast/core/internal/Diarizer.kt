package nl.elegast.core.internal

import java.io.File

/** A stretch of audio spoken by one speaker. [speaker] is only an id that tells the speakers apart, see [SpeakerMerge]. */
internal data class SpeakerTurn(val startMs: Long, val endMs: Long, val speaker: String)

internal interface Diarizer {
    /** [samples] are mono floats between -1 and 1. */
    suspend fun diarize(samples: FloatArray, sampleRate: Int): List<SpeakerTurn>
}

/** Tells the speakers apart in a recorded 16 kHz mono PCM file. Fails with a message the note can show. */
internal suspend fun Diarizer.diarizeFile(pcm: File, maxMs: Long = SpeakerTuning.MAX_MEETING_MS): List<SpeakerTurn> {
    val samples = pcm.length() / 2
    val durationMs = AudioFiles.durationMs(samples)
    if (durationMs > maxMs) throw SpeakersUnavailable("The meeting is longer than ${maxMs / 60_000} minutes")
    val floats = FloatArray(samples.toInt())
    var filled = 0
    AudioFiles.readFloats(pcm, SpeakerTuning.READ_BLOCK) { block, n ->
        val room = minOf(n, floats.size - filled)
        System.arraycopy(block, 0, floats, filled, room)
        filled += room
    }
    return diarize(if (filled == floats.size) floats else floats.copyOf(filled), AudioConfig.SAMPLE_RATE)
}

/** Thrown when the speakers cannot be told apart. The note keeps its text without labels and shows this message. */
internal class SpeakersUnavailable(message: String) : Exception(message)
