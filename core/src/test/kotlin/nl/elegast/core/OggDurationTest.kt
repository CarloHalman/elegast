package nl.elegast.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import nl.elegast.core.internal.OggDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The playing time of an Opus file is read from its last Ogg page. */
class OggDurationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun page(granule: Long, payload: ByteArray, seq: Int, type: Int = 0): ByteArray {
        require(payload.size < 255)
        val out = ByteBuffer.allocate(27 + 1 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        out.put("OggS".toByteArray()).put(0).put(type.toByte()).putLong(granule).putInt(1).putInt(seq).putInt(0)
        out.put(1).put(payload.size.toByte()).put(payload)
        return out.array()
    }

    private fun head(preSkip: Int): ByteArray =
        ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).put("OpusHead".toByteArray()).put(1).put(1).putShort(preSkip.toShort()).putInt(16_000).putShort(0).put(0).array()

    private fun ogg(vararg lastGranules: Long, preSkip: Int = 312, tail: ByteArray = ByteArray(0)): File {
        val bytes = ByteArrayOutputStream()
        bytes.write(page(0, head(preSkip), 0, type = 2))
        bytes.write(page(0, "OpusTags".toByteArray(), 1))
        lastGranules.forEachIndexed { i, granule -> bytes.write(page(granule, ByteArray(40) { 7 }, 2 + i)) }
        bytes.write(tail)
        return tmp.newFile().also { it.writeBytes(bytes.toByteArray()) }
    }

    @Test
    fun theTimeIsTheLastPositionMinusThePreSkip() {
        assertEquals(5_000L, OggDuration.millis(ogg(96_000, 312 + 5 * 48_000L)))
    }

    @Test
    fun aFileCutInTheLastPageHasNoTime() {
        val whole = ogg(96_000, 312 + 5 * 48_000L)
        whole.writeBytes(whole.readBytes().copyOf(whole.length().toInt() - 10))

        assertNull(OggDuration.millis(whole))
    }

    @Test
    fun bytesAfterTheLastPageGiveNoTime() {
        assertNull(OggDuration.millis(ogg(312 + 48_000L, tail = ByteArray(5))))
    }

    @Test
    fun aLastPageWithoutAPositionGivesNoTime() {
        assertNull(OggDuration.millis(ogg(-1L)))
    }

    @Test
    fun aFileThatIsNotOggGivesNoTime() {
        assertNull(OggDuration.millis(tmp.newFile().also { it.writeBytes(ByteArray(2_000) { 1 }) }))
        assertNull(OggDuration.millis(tmp.newFile().also { it.writeBytes(ByteArray(0)) }))
    }

    @Test
    fun theSoundBeforeThePreSkipIsNotCounted() {
        assertEquals(0L, OggDuration.millis(ogg(100, preSkip = 312)))
    }
}
