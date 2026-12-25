package nl.elegast.core

import java.io.File
import nl.elegast.core.internal.PcmSink
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmSinkTest {
    private val file = File.createTempFile("recording", ".pcm").also { it.deleteOnExit() }

    /** One read of the recorder: a quarter second of 16 kHz mono PCM. */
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
}
