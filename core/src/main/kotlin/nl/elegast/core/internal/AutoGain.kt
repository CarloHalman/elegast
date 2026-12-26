package nl.elegast.core.internal

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * A smooth automatic gain for quiet speech, such as a phone held at arm's length. It follows the speech level in blocks
 * and lifts it toward [AudioTuning.gainTargetDb]. The gain never goes below 1 and never above [AudioTuning.gainMaxDb],
 * falls at once when the sound gets louder, rises over a few blocks, and holds through pauses so the first word after a
 * pause is lifted too. A block that is nothing but noise never moves the gain. Every sample stays below full scale.
 *
 * Feed it the blocks of one recording in order, one instance per recording. It changes the blocks it is given.
 */
internal class AutoGain(tuning: AudioTuning = AudioTuning()) {
    private val target = dbToLinear(tuning.gainTargetDb)
    private val maxGain = dbToLinear(tuning.gainMaxDb).coerceAtLeast(1f)

    /** The speech level, as an RMS value. Zero until the first block above the noise gate. */
    private var envelope = 0f
    private var gain = 1f

    /** The gain now, as a factor. */
    val currentGain: Float get() = gain

    /** Lifts the first [n] samples in place. */
    fun process(block: FloatArray, n: Int = block.size) {
        if (n <= 0) return
        var sum = 0.0
        var peak = 0f
        for (i in 0 until n) {
            sum += block[i] * block[i]
            peak = max(peak, abs(block[i]))
        }
        val rms = sqrt(sum / n).toFloat()
        val before = gain
        if (rms >= GATE) {
            val first = envelope == 0f
            envelope = when {
                first -> rms
                rms > envelope -> envelope + (rms - envelope) * ATTACK
                else -> max(rms, envelope * RELEASE)
            }
            var wanted = (target / envelope).coerceIn(1f, maxGain)
            // A loud block must not be lifted into clipping.
            wanted = minOf(wanted, max(1f, CEILING / peak))
            gain = when {
                first || wanted < gain -> wanted
                else -> gain + (wanted - gain) * RISE
            }
        }
        // The gain moves in a straight line over the block, so a change never makes a click.
        for (i in 0 until n) {
            val g = before + (gain - before) * (i + 1) / n
            block[i] = limit(block[i] * g)
        }
    }

    private fun limit(value: Float): Float {
        val size = abs(value)
        if (size <= CEILING) return value
        val limited = CEILING + (1f - CEILING) * 0.98f * tanh((size - CEILING) / (1f - CEILING))
        return if (value < 0) -limited else limited
    }

    companion object {
        /** About 58 dB below full scale: quieter blocks are room noise and leave the gain alone. */
        const val GATE = 0.00126f

        /** Up to here the samples pass as they are. Above it a soft limit keeps them below full scale. */
        private const val CEILING = 0.95f

        /** How fast the level estimate follows a louder block. */
        private const val ATTACK = 0.7f

        /** The level estimate falls by this factor per block, about 1.6 seconds for 32 ms blocks. */
        private const val RELEASE = 0.98f

        /** The share of the missing gain taken per block. */
        private const val RISE = 0.2f

        fun dbToLinear(db: Float): Float = 10f.pow(db / 20f)
    }
}

/**
 * Puts [AutoGain] in front of a voice detector: the detector and the pieces of speech it hands out both hold the lifted
 * sound. The file the blocks come from is not changed.
 */
internal class GainedCutter(private val inner: SpeechCutter, private val gain: AutoGain) : SpeechCutter by inner {
    override fun accept(window: FloatArray) {
        val lifted = window.copyOf()
        gain.process(lifted)
        inner.accept(lifted)
    }
}
