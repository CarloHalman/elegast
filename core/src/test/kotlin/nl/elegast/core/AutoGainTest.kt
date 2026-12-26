package nl.elegast.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import nl.elegast.core.internal.AudioTuning
import nl.elegast.core.internal.AutoGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoGainTest {
    private val window = 512

    /** A 220 Hz tone whose RMS is [db] below full scale, as the blocks of one second. */
    private fun tone(db: Float, windows: Int, startWindow: Int = 0): List<FloatArray> {
        val rms = AutoGain.dbToLinear(db)
        val amplitude = rms * sqrt(2f)
        return List(windows) { w ->
            FloatArray(window) { i -> (amplitude * sin(2 * PI * 220 * ((startWindow + w) * window + i) / 16_000)).toFloat() }
        }
    }

    private fun db(block: FloatArray): Float {
        var sum = 0.0
        for (v in block) sum += v * v
        return (20 * log10(sqrt(sum / block.size))).toFloat()
    }

    private fun run(gain: AutoGain, blocks: List<FloatArray>): List<FloatArray> = blocks.map { it.copyOf().also(gain::process) }

    @Test
    fun quietSpeechIsLiftedToTheTarget() {
        val out = run(AutoGain(), tone(-40f, 40))
        assertEquals(-22f, db(out.last()), 1f)
    }

    @Test
    fun theLiftIsCappedAtTheMaximumGain() {
        val out = run(AutoGain(AudioTuning(gainMaxDb = 12f)), tone(-40f, 40))
        assertEquals(-28f, db(out.last()), 0.5f)
    }

    @Test
    fun loudSpeechIsNotChanged() {
        val input = tone(-10f, 20)
        val out = run(AutoGain(), input)
        input.zip(out).forEach { (a, b) -> assertTrue(a.contentEquals(b)) }
    }

    @Test
    fun noiseBelowTheGateIsNeverLifted() {
        val input = tone(-70f, 20)
        val gain = AutoGain()
        val out = run(gain, input)
        assertEquals(1f, gain.currentGain, 0f)
        input.zip(out).forEach { (a, b) -> assertTrue(a.contentEquals(b)) }
    }

    @Test
    fun silenceStaysSilent() {
        val out = run(AutoGain(), listOf(FloatArray(window)))
        assertTrue(out.single().all { it == 0f })
    }

    @Test
    fun aLoudSoundAfterQuietSpeechNeverClips() {
        val quiet = tone(-42f, 30)
        val loud = tone(-3f, 10, startWindow = 30).map { block -> FloatArray(window) { (block[it] * 1.4f).coerceIn(-1f, 1f) } }
        val out = run(AutoGain(), quiet + loud)
        val peak = out.maxOf { block -> block.maxOf { abs(it) } }
        assertTrue("peak $peak", peak < 1f)
    }

    @Test
    fun theGainHoldsThroughAPauseSoTheNextWordIsLiftedAtOnce() {
        val gain = AutoGain()
        run(gain, tone(-40f, 40))
        val lifted = gain.currentGain
        run(gain, List(60) { FloatArray(window) })
        assertEquals(lifted, gain.currentGain, 0.001f)
        val next = run(gain, tone(-40f, 1, startWindow = 100)).single()
        assertEquals(-22f, db(next), 1.5f)
    }

    @Test
    fun theGainRisesOverSeveralBlocksAndFallsAtOnce() {
        val gain = AutoGain()
        run(gain, tone(-20f, 5))
        assertEquals(1f, gain.currentGain, 0f)
        run(gain, tone(-45f, 1, startWindow = 5))
        assertTrue("first quiet block ${gain.currentGain}", gain.currentGain < 2f)
        run(gain, tone(-45f, 150, startWindow = 6))
        assertTrue("settled ${gain.currentGain}", gain.currentGain > 8f)
        run(gain, tone(-20f, 1, startWindow = 200))
        assertTrue("after the loud block ${gain.currentGain}", gain.currentGain < 1.3f)
    }

    @Test
    fun theGainStepsWithinABlockAreSmooth() {
        val gain = AutoGain()
        run(gain, tone(-20f, 3))
        val block = FloatArray(window) { 0.002f }
        gain.process(block)
        var biggest = 0f
        for (i in 1 until block.size) biggest = max(biggest, abs(block[i] - block[i - 1]))
        // A constant input with a gain that moves in a line has tiny steps from sample to sample.
        assertTrue("step $biggest", biggest < 0.0005f)
    }
}
