package nl.elegast.core

import nl.elegast.core.internal.AudioTuning
import nl.elegast.core.internal.SmoothedCutter
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.SpeechFlag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothedCutterTest {
    private val w = SpeechCutter.WINDOW

    /** Answers from a script, one per block. Blocks hold their own index, so the pieces can be checked. */
    private class Script(private val answers: BooleanArray) : SpeechFlag {
        var next = 0
        var closed = false
        override fun isSpeech(window: FloatArray) = answers[next++]
        override fun close() {
            closed = true
        }
    }

    /** [pattern] has one character per block: `s` for speech, `.` for silence. */
    private fun cut(pattern: String, tuning: AudioTuning = AudioTuning()): List<Speech> {
        val cutter = SmoothedCutter(Script(BooleanArray(pattern.length) { pattern[it] == 's' }), tuning)
        val pieces = ArrayList<Speech>()
        for (i in pattern.indices) {
            cutter.accept(FloatArray(w) { i.toFloat() })
            generateSequence { cutter.next() }.forEach(pieces::add)
        }
        cutter.flush()
        generateSequence { cutter.next() }.forEach(pieces::add)
        return pieces
    }

    private fun Speech.firstBlock() = startSample / w

    private fun Speech.blocks() = samples.size / w

    @Test
    fun silenceMakesNoPiece() {
        assertTrue(cut(".".repeat(100)).isEmpty())
    }

    @Test
    fun aPieceStartsFifteenBlocksBeforeTheSpeechAndEndsFifteenAfter() {
        val pieces = cut(".".repeat(40) + "s".repeat(20) + ".".repeat(40))
        val piece = pieces.single()
        // 450 ms is 15 blocks of 32 ms, before the first speech block and after the last one.
        assertEquals(25L, piece.firstBlock())
        assertEquals(15 + 20 + 15, piece.blocks())
    }

    @Test
    fun theSamplesOfAPieceAreTheOnesOfTheRecordingInOrder() {
        val piece = cut(".".repeat(30) + "s".repeat(5) + ".".repeat(30)).single()
        val firstIndex = piece.firstBlock().toInt()
        for (b in 0 until piece.blocks()) assertEquals((firstIndex + b).toFloat(), piece.samples[b * w], 0f)
    }

    @Test
    fun theStartIsClampedAtTheStartOfTheRecording() {
        val piece = cut("...s" + "s".repeat(10) + ".".repeat(30)).single()
        assertEquals(0L, piece.firstBlock())
    }

    @Test
    fun aSingleBlockOfSoundIsTooShortToStartAPiece() {
        assertTrue(cut(".".repeat(30) + "s" + ".".repeat(30)).isEmpty())
    }

    @Test
    fun twoBlocksInARowAreEnough() {
        assertEquals(1, cut(".".repeat(30) + "ss" + ".".repeat(30)).size)
    }

    @Test
    fun aPauseShorterThanTheHangoverStaysInOnePiece() {
        val pieces = cut(".".repeat(20) + "s".repeat(10) + ".".repeat(14) + "s".repeat(10) + ".".repeat(30))
        assertEquals(1, pieces.size)
    }

    @Test
    fun aPauseAsLongAsTheHangoverEndsThePiece() {
        val pieces = cut(".".repeat(20) + "s".repeat(10) + ".".repeat(40) + "s".repeat(10) + ".".repeat(30))
        assertEquals(2, pieces.size)
        assertTrue(pieces[0].firstBlock() + pieces[0].blocks() <= pieces[1].firstBlock() + 1)
    }

    @Test
    fun aPieceOpenAtTheEndOfTheRecordingIsClosedByFlush() {
        val piece = cut(".".repeat(20) + "s".repeat(10)).single()
        assertEquals(15 + 10, piece.blocks())
    }

    @Test
    fun aVeryLongPieceIsCutAtTwentySecondsAndGoesOn() {
        val pieces = cut(".".repeat(5) + "s".repeat(1500) + ".".repeat(30))
        assertTrue(pieces.size >= 2)
        pieces.forEach { assertTrue(it.blocks() * w <= 20 * 16_000 + w) }
        // Nothing is lost between the pieces.
        val covered = pieces.sumOf { it.blocks() }
        assertTrue(covered >= 1500)
    }

    @Test
    fun theTuningChangesTheEdges() {
        val tuning = AudioTuning(preRollMs = 96, onsetMs = 32, hangoverMs = 96)
        val piece = cut(".".repeat(40) + "s".repeat(20) + ".".repeat(40), tuning).single()
        assertEquals(37L, piece.firstBlock())
        assertEquals(3 + 20 + 3, piece.blocks())
    }

    @Test
    fun noPieceIsHandedOutTwice() {
        val cutter = SmoothedCutter(Script(BooleanArray(100) { it in 20..30 }))
        for (i in 0 until 100) cutter.accept(FloatArray(w))
        assertTrue(cutter.next() != null)
        assertNull(cutter.next())
    }

    @Test
    fun closeClosesTheRawDetector() {
        val raw = Script(BooleanArray(1))
        SmoothedCutter(raw).close()
        assertTrue(raw.closed)
    }

    @Test
    fun theOpenPieceCanBePeekedAtWithoutClosingIt() {
        val pattern = ".".repeat(40) + "s".repeat(20)
        val cutter = nl.elegast.core.internal.GainedCutter(
            SmoothedCutter(Script(BooleanArray(pattern.length) { pattern[it] == 's' })),
            nl.elegast.core.internal.AutoGain(),
        )
        assertNull(cutter.openStartSample)
        assertNull(cutter.peekOpen(0))
        for (i in pattern.indices) cutter.accept(FloatArray(w) { i.toFloat() })
        // The piece started 15 blocks before the speech, which is at block 40 (the pre-roll), and is still open.
        assertNull(cutter.next())
        assertEquals(25L * w, cutter.openStartSample)
        assertEquals(60L * w, cutter.openEndSample)
        // From the middle on: starts at the block that holds the sample.
        val tail = cutter.peekOpen(50L * w + 7)!!
        assertEquals(50L * w, tail.startSample)
        assertEquals(10 * w, tail.samples.size)
        // From before the piece: the whole piece.
        assertEquals(35 * w, cutter.peekOpen(0)!!.samples.size)
    }
}
