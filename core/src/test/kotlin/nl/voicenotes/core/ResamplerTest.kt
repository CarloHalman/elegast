package nl.voicenotes.core

import nl.voicenotes.core.internal.LinearResampler
import nl.voicenotes.core.internal.mixToMono
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResamplerTest {
    @Test
    fun threeToOneKeepsAConstantSignal() {
        val out = LinearResampler(48_000, 16_000).process(ShortArray(300) { 1000 })
        assertEquals(100, out.size)
        assertTrue(out.all { it == 1000.toShort() })
    }

    @Test
    fun blocksGiveTheSameResultAsOneBlock() {
        val signal = ShortArray(1000) { (it * 7 % 300).toShort() }
        val whole = LinearResampler(44_100, 16_000).process(signal)
        val resampler = LinearResampler(44_100, 16_000)
        val parts = signal.toList().chunked(137).flatMap { resampler.process(it.toShortArray()).toList() }
        assertArrayEquals(whole, parts.toShortArray())
    }

    @Test
    fun equalRatesPassThrough() {
        val signal = shortArrayOf(1, 2, 3)
        assertArrayEquals(signal, LinearResampler(16_000, 16_000).process(signal))
    }

    @Test
    fun stereoIsAveraged() {
        assertArrayEquals(shortArrayOf(15, 35), mixToMono(shortArrayOf(10, 20, 30, 40), 4, 2))
        assertArrayEquals(shortArrayOf(1, 2), mixToMono(shortArrayOf(1, 2, 9), 2, 1))
    }
}
