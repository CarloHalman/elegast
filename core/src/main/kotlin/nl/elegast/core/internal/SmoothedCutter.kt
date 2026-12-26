package nl.elegast.core.internal

import java.io.Closeable

/** A raw voice detector: one yes or no for each block of [SpeechCutter.WINDOW] samples. */
internal interface SpeechFlag : Closeable {
    fun isSpeech(window: FloatArray): Boolean
}

/**
 * Cuts a recording into pieces of speech from the raw answers of a [SpeechFlag]. Three rules keep the start and end of
 * words: the sound from [AudioTuning.preRollMs] before the first confirmed speech block belongs to the piece, speech is
 * confirmed after [AudioTuning.onsetMs] of it in a row, and a piece ends only after [AudioTuning.hangoverMs] of silence.
 * A piece is never longer than [MAX_SPEECH_MS]: a longer one is cut and goes on in the next piece.
 */
internal class SmoothedCutter(private val raw: SpeechFlag, tuning: AudioTuning = AudioTuning()) : SpeechCutter {
    private val preRollWindows = windows(tuning.preRollMs)
    private val onsetWindows = maxOf(1, windows(tuning.onsetMs))
    private val hangoverWindows = maxOf(1, windows(tuning.hangoverMs))

    private class Block(val startSample: Long, val samples: FloatArray)

    /** The newest blocks while no piece is open: the pre-roll and the blocks that confirmed the speech. */
    private val recent = ArrayDeque<Block>()
    private val open = ArrayList<Block>()
    private val closed = ArrayDeque<Speech>()
    private var samplesSeen = 0L
    private var inSpeech = false
    private var speechRun = 0
    private var silenceRun = 0
    private var openSamples = 0

    override fun accept(window: FloatArray) {
        val block = Block(samplesSeen, window.copyOf())
        samplesSeen += window.size
        val speech = raw.isSpeech(window)
        if (!inSpeech) {
            recent.addLast(block)
            if (recent.size > preRollWindows + onsetWindows) recent.removeFirst()
            speechRun = if (speech) speechRun + 1 else 0
            if (speechRun >= onsetWindows) {
                inSpeech = true
                silenceRun = 0
                open.addAll(recent)
                openSamples = open.sumOf { it.samples.size }
                recent.clear()
            }
            return
        }
        open.add(block)
        openSamples += block.samples.size
        silenceRun = if (speech) 0 else silenceRun + 1
        if (silenceRun >= hangoverWindows) {
            finishPiece()
            inSpeech = false
            speechRun = 0
        } else if (openSamples >= MAX_SPEECH_MS * AudioConfig.SAMPLE_RATE / 1000) {
            // A very long piece is cut here and speech goes on in a new one.
            finishPiece()
        }
    }

    override fun next(): Speech? = closed.removeFirstOrNull()

    override fun flush() {
        if (inSpeech) finishPiece()
        inSpeech = false
        speechRun = 0
        recent.clear()
    }

    override val openStartSample: Long? get() = open.firstOrNull()?.startSample

    override val openEndSample: Long? get() = open.lastOrNull()?.let { it.startSample + it.samples.size }

    override fun peekOpen(fromSample: Long): Speech? {
        val first = open.indexOfLast { it.startSample <= fromSample }.coerceAtLeast(0)
        if (open.isEmpty()) return null
        val blocks = open.subList(first, open.size)
        val samples = FloatArray(blocks.sumOf { it.samples.size })
        var at = 0
        for (block in blocks) {
            block.samples.copyInto(samples, at)
            at += block.samples.size
        }
        return Speech(blocks.first().startSample, samples)
    }

    override fun close() = raw.close()

    /** Hands the open blocks out as one piece of speech. */
    private fun finishPiece() {
        if (open.isEmpty()) return
        val samples = FloatArray(openSamples)
        var at = 0
        for (block in open) {
            block.samples.copyInto(samples, at)
            at += block.samples.size
        }
        closed.addLast(Speech(open.first().startSample, samples))
        open.clear()
        openSamples = 0
    }

    private fun windows(ms: Int): Int = Math.ceilDiv(ms.toLong() * AudioConfig.SAMPLE_RATE, 1000L * SpeechCutter.WINDOW).toInt()

    companion object {
        const val MAX_SPEECH_MS = 20_000
    }
}
