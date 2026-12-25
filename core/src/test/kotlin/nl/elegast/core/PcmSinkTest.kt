package nl.elegast.core

import java.io.File
import nl.elegast.core.internal.BlockWriter
import nl.elegast.core.internal.PcmSink
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmSinkTest {
    private val file = File.createTempFile("recording", ".pcm").also { it.deleteOnExit() }

    /** A quarter second of 16 kHz mono PCM. */
    private val block = ByteArray(8000) { (it % 11).toByte() }

    @Test
    fun everyBlockIsInTheFileBeforeItIsClosed() {
        // A killed app never closes the file: what sat in a memory buffer then is gone.
        val sink = PcmSink(file)
        repeat(3) { sink.write(block, block.size) }

        assertEquals(24_000L, file.length())
        sink.close()
        assertEquals(24_000L, file.length())
    }

    @Test
    fun theFileIsSyncedEveryFewSecondsAndAtTheEnd() {
        var syncs = 0
        val sink = PcmSink(file, syncEveryBytes = 16_000) { syncs++ }
        repeat(3) { sink.write(block, block.size) }
        assertEquals(1, syncs)
        sink.close()
        assertEquals(2, syncs)
    }

    @Test
    fun aFailingListenerNeverCostsABlock() {
        var calls = 0
        val samples = ShortArray(800) { (it % 13).toShort() }
        PcmSink(file).use { sink ->
            val writer = BlockWriter(sink) { _, _ ->
                calls++
                throw OutOfMemoryError("live transcript")
            }
            repeat(4) { writer.write(samples, samples.size) }
        }

        assertEquals(4L * 1600, file.length())
        // After its first failure the listener is left out, so it cannot slow the recording down either.
        assertEquals(1, calls)
    }

    @Test
    fun theListenerSeesABlockOnlyOnceItIsInTheFile() {
        val samples = ShortArray(800) { 7 }
        val seenLengths = ArrayList<Long>()
        PcmSink(file).use { sink ->
            val writer = BlockWriter(sink) { _, n ->
                assertEquals(800, n)
                seenLengths.add(file.length())
            }
            repeat(2) { writer.write(samples, samples.size) }
        }

        assertEquals(listOf(1600L, 3200L), seenLengths)
    }
}
