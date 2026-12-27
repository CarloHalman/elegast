package nl.elegast.core

import android.content.ContextWrapper
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.elegast.core.internal.DownloadLimits
import nl.elegast.core.internal.DownloadRefused
import nl.elegast.core.internal.EngineKind
import nl.elegast.core.internal.ModelManager
import nl.elegast.core.internal.ModelSpec
import nl.elegast.core.internal.SpeakerFileSpec
import nl.elegast.core.internal.SpeakerModels
import nl.elegast.core.internal.UnpackLimits
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A download stops at the size it may have and never takes the space a recording needs, however the server behaves. */
class DownloadLimitsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Answers a request with [size] bytes: announced up front, or as a stream of unknown length. */
    private fun server(size: Int, announce: Boolean): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/file") { exchange ->
            exchange.sendResponseHeaders(200, if (announce) size.toLong() else 0)
            val sent = runCatching { exchange.responseBody.use { out -> repeat(size / 1_000) { out.write(ByteArray(1_000)) } } }
            // A write fails with an IOException once the client hangs up, as it must when the file is too large.
            sent.exceptionOrNull()?.let { if (it !is IOException) throw it }
            exchange.close()
        }
        start()
    }

    private val servers = ArrayList<HttpServer>()

    private fun url(size: Int, announce: Boolean): String {
        val server = server(size, announce).also { servers += it }
        return "http://127.0.0.1:${server.address.port}/file"
    }

    @After
    fun stop() {
        scope.cancel()
        servers.forEach { it.stop(0) }
    }

    private fun zeros(): InputStream = object : InputStream() {
        override fun read(): Int = 0

        override fun read(b: ByteArray, off: Int, len: Int): Int = len
    }

    private class Counting : OutputStream() {
        var bytes = 0L

        override fun write(b: Int) {
            bytes++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            bytes += len
        }
    }

    // The copy

    @Test
    fun aStreamThatNeverEndsStopsAtTheLimitAndWritesNothingPastIt() {
        val out = Counting()

        val e = assertThrows(DownloadRefused::class.java) { runBlocking { DownloadLimits(100_000, 0) { Long.MAX_VALUE }.copy(zeros(), out, 0) } }

        assertEquals(DownloadLimits.TOO_LARGE, e.message)
        assertTrue("wrote ${out.bytes}", out.bytes <= 100_000)
    }

    @Test
    fun aStreamOfExactlyTheLimitIsKept() {
        val out = ByteArrayOutputStream()

        val total = runBlocking { DownloadLimits(5, 0) { Long.MAX_VALUE }.copy("12345".byteInputStream(), out, 0) }

        assertEquals(5L, total)
        assertEquals("12345", out.toString())
    }

    @Test
    fun theBytesOfAnEarlierAttemptCountAgainstTheLimit() {
        assertThrows(DownloadRefused::class.java) { runBlocking { DownloadLimits(10, 0) { Long.MAX_VALUE }.copy("123456".byteInputStream(), Counting(), 5) } }
    }

    @Test
    fun aDownloadStopsWhenAnotherWriterTakesTheSpaceThatIsLeft() {
        var free = 1_000_000_000L
        val out = object : OutputStream() {
            var bytes = 0L

            override fun write(b: Int) = Unit

            override fun write(b: ByteArray, off: Int, len: Int) {
                bytes += len
                // A recording fills the storage while the download runs.
                if (bytes > 10_000_000) free = 100
            }
        }

        val e = assertThrows(DownloadRefused::class.java) { runBlocking { DownloadLimits(Long.MAX_VALUE, 1_000, { free }).copy(zeros(), out, 0) } }

        assertEquals(DownloadLimits.NO_SPACE, e.message)
        assertTrue("wrote ${out.bytes}", out.bytes < 40_000_000)
    }

    @Test
    fun aFileAnnouncedLargerThanAllowedOrThatLeavesTooLittleSpaceIsRefusedAtOnce() {
        val limits = DownloadLimits(1_000, 500) { 1_400 }

        limits.checkAnnounced(0, 800)
        assertEquals(DownloadLimits.TOO_LARGE, assertThrows(DownloadRefused::class.java) { limits.checkAnnounced(0, 1_001) }.message)
        assertEquals(DownloadLimits.TOO_LARGE, assertThrows(DownloadRefused::class.java) { limits.checkAnnounced(300, 800) }.message)
        assertEquals(DownloadLimits.NO_SPACE, assertThrows(DownloadRefused::class.java) { limits.checkAnnounced(0, 901) }.message)
        // A server that does not say how much comes is held to the limit while it sends.
        limits.checkAnnounced(0, -1)
    }

    // The speech model

    private fun manager(specs: List<ModelSpec>? = null, limits: UnpackLimits = UnpackLimits(), free: () -> Long = { Long.MAX_VALUE }): ModelManager {
        val dir = File(tmp.root, "no-backup").also { it.mkdirs() }
        val context = object : ContextWrapper(null) {
            override fun getNoBackupFilesDir(): File = dir
        }
        return if (specs == null) ModelManager(context, scope, limits = limits, freeBytes = free) else ModelManager(context, scope, specs.first().id, specs, limits, free)
    }

    private fun ModelManager.failure(): String = runBlocking {
        withTimeout(20_000) { (state.first { it is ModelState.Ready || it is ModelState.Failed } as ModelState.Failed).message }
    }

    private fun partFile() = File(tmp.root, "no-backup/models/model-archive.part")

    private val smallLimits = UnpackLimits(entryBytes = 10_000, totalBytes = 10_000, reserveBytes = 0)

    @Test
    fun aCustomLinkToAFileOverTheLimitIsRefusedBeforeAnythingIsWritten() {
        val models = manager(limits = smallLimits)

        models.download(url(100_000, announce = true))

        assertEquals(DownloadLimits.TOO_LARGE, models.failure())
        assertFalse(partFile().exists())
    }

    @Test
    fun aCustomLinkThatKeepsSendingWithoutSayingHowMuchStopsAtTheLimit() {
        val models = manager(limits = smallLimits)

        models.download(url(100_000, announce = false))

        assertEquals(DownloadLimits.TOO_LARGE, models.failure())
        assertFalse(partFile().exists())
    }

    @Test
    fun aPinnedArchiveIsHeldToItsPinnedSize() {
        val link = url(100_000, announce = true)
        val pinned = ModelSpec("pinned", "Pinned", listOf("en"), link, 20_000, "0".repeat(64), setOf("a.bin"), EngineKind.NEMO_TRANSDUCER)
        // The general limit would allow the file: only the pin holds it.
        val models = manager(listOf(pinned), UnpackLimits(totalBytes = 10_000_000, reserveBytes = 0))

        models.download(link)

        assertEquals(DownloadLimits.TOO_LARGE, models.failure())
        assertFalse(partFile().exists())
    }

    @Test
    fun aDownloadThatWouldLeaveTooLittleFreeSpaceDoesNotStart() {
        val models = manager(limits = UnpackLimits(reserveBytes = 256L shl 20), free = { 100L shl 20 })

        models.download(url(50_000, announce = true))

        assertEquals(DownloadLimits.NO_SPACE, models.failure())
        assertFalse(partFile().exists())
    }

    // The speaker models

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun aSpeakerFileLargerThanItsPinIsRefusedAndLeavesNothing() {
        val big = ByteArray(5_000) { 1 }
        val source = File(tmp.root, "embedding.src").apply { writeBytes(big) }
        // The pin says 1,000 bytes: the file at the address has more.
        val spec = SpeakerFileSpec("embedding.onnx", source.toURI().toString(), 1_000, sha(big))
        val models = SpeakerModels(File(tmp.root, "speaker-models"), scope, listOf(spec)) { Long.MAX_VALUE }

        models.download()

        val state = runBlocking { withTimeout(20_000) { models.state.first { it is ModelState.Ready || it is ModelState.Failed } } }
        assertEquals(ModelState.Failed(DownloadLimits.TOO_LARGE, FailureReason.TOO_LARGE), state)
        assertFalse(File(tmp.root, "speaker-models").exists())
        assertFalse(File(tmp.root, "speaker-models.staging").exists())
    }
}
