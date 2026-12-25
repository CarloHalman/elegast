package nl.voicenotes.core.internal

import kotlin.math.floor

/** Averages interleaved channels into one. */
internal fun mixToMono(samples: ShortArray, count: Int, channels: Int): ShortArray {
    if (channels <= 1) return samples.copyOf(count)
    val frames = count / channels
    return ShortArray(frames) { f ->
        var sum = 0
        for (c in 0 until channels) sum += samples[f * channels + c]
        (sum / channels).toShort()
    }
}

/** Converts mono samples from one rate to another by linear interpolation, one block after another. */
internal class LinearResampler(inRate: Int, outRate: Int) {
    private val step = inRate.toDouble() / outRate
    private var nextPosition = 0.0
    private var consumed = 0L
    private var previous = 0

    fun process(input: ShortArray): ShortArray {
        if (input.isEmpty()) return input
        if (step == 1.0) return input
        val out = ArrayList<Short>((input.size / step).toInt() + 2)
        val last = consumed + input.size - 1
        fun at(i: Long): Int = if (i < consumed) previous else input[(i - consumed).toInt()].toInt()
        while (true) {
            val i = floor(nextPosition).toLong()
            if (i + 1 > last) break
            val a = at(i)
            val b = at(i + 1)
            out.add((a + (b - a) * (nextPosition - i)).toInt().toShort())
            nextPosition += step
        }
        previous = input.last().toInt()
        consumed += input.size
        return out.toShortArray()
    }
}
