package nl.elegast.core

import java.io.IOException
import nl.elegast.core.internal.BlockWriter
import nl.elegast.core.internal.PcmSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PcmSinkTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file by lazy { tmp.newFile("recording.pcm") }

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

    /** Syncs handed to the sync thread, run only when the test says so. */
    private val waitingSyncs = ArrayList<Runnable>()

    @Test
    fun theFileIsSyncedEveryFewSecondsAndAtTheEnd() {
        var syncs = 0
        val sink = PcmSink(file, syncEveryBytes = 16_000, sync = { syncs++ }, syncThread = { waitingSyncs.add(it) })
        repeat(3) { sink.write(block, block.size) }
        // The write that asked for the sync did not wait for it: a slow storage cannot hold up the microphone.
        assertEquals(0, syncs)
        assertEquals(1, waitingSyncs.size)

        waitingSyncs.removeAt(0).run()
        assertEquals(1, syncs)
        sink.close()
        assertEquals(2, syncs)
    }

    @Test
    fun aSlowSyncIsNotFollowedByAPileOfOthers() {
        val sink = PcmSink(file, syncEveryBytes = 8_000, sync = {}, syncThread = { waitingSyncs.add(it) })
        repeat(4) { sink.write(block, block.size) }
        assertEquals(1, waitingSyncs.size)

        waitingSyncs.removeAt(0).run()
        sink.write(block, block.size)
        assertEquals(1, waitingSyncs.size)
        sink.close()
        assertEquals(40_000L, file.length())
    }

    @Test
    fun aFailedSyncFailsTheNextWrite() {
        val sink = PcmSink(file, syncEveryBytes = 8_000, sync = { throw IOException("No space left on device") }, syncThread = { waitingSyncs.add(it) })
        sink.write(block, block.size)
        waitingSyncs.removeAt(0).run()

        // The recording then stops and saves what it has, as after a failed write.
        assertThrows(IOException::class.java) { sink.write(block, block.size) }
        assertEquals(8_000L, file.length())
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
