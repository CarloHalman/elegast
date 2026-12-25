package nl.elegast.core

import nl.elegast.core.internal.SoundLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundLevelTest {
    private fun block(amplitude: Int, n: Int = 800) = ShortArray(n) { i -> if (i % 2 == 0) amplitude.toShort() else (-amplitude).toShort() }

    @Test
    fun silenceIsZero() {
        assertEquals(0f, SoundLevel.of(ShortArray(800), 800))
    }

    @Test
    fun fullScaleIsOne() {
        assertEquals(1f, SoundLevel.of(block(Short.MAX_VALUE.toInt()), 800), 0.001f)
    }

    @Test
    fun theLevelFollowsTheLoudnessOnADecibelScale() {
        // -30 dB below full scale sits half way.
        val quiet = SoundLevel.of(block(1036), 800)
        val loud = SoundLevel.of(block(10362), 800)
        assertEquals(0.5f, quiet, 0.01f)
        assertEquals(0.83f, loud, 0.01f)
        assertTrue(loud > quiet)
    }

    @Test
    fun onlyTheGivenSamplesCount() {
        val samples = block(Short.MAX_VALUE.toInt())
        samples.fill(0, 400, 800)
        assertEquals(1f, SoundLevel.of(samples, 400), 0.001f)
        assertEquals(0f, SoundLevel.of(samples, 0))
    }
}
