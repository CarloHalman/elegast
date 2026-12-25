package nl.elegast.core

import android.content.ContextWrapper
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.elegast.core.internal.ModelFiles
import nl.elegast.core.internal.ModelManager
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The model download against a local server that answers range requests as a file server does. */
class ModelDownloadTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val archive: ByteArray = ByteArrayOutputStream().also { buffer ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(buffer)).use { tar ->
            for (name in ModelFiles.REQUIRED_NAMES) {
                val bytes = "$name content".toByteArray()
                tar.putArchiveEntry(TarArchiveEntry("parakeet/$name").apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
    }.toByteArray()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/model.tar.bz2") { exchange ->
            val from = exchange.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLong() ?: 0L
            if (from >= archive.size) {
                exchange.responseHeaders.add("Content-Range", "bytes */${archive.size}")
                exchange.sendResponseHeaders(416, -1)
            } else {
                val code = if (from > 0) 206 else 200
                exchange.sendResponseHeaders(code, archive.size - from)
                exchange.responseBody.use { it.write(archive, from.toInt(), archive.size - from.toInt()) }
            }
            exchange.close()
        }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}/model.tar.bz2"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun stop() {
        scope.cancel()
        server.stop(0)
    }

    private fun manager(): ModelManager {
        val dir = tmp.newFolder("no-backup")
        val context = object : ContextWrapper(null) {
            override fun getNoBackupFilesDir(): File = dir
        }
        return ModelManager(context, scope)
    }

    private fun ModelManager.finished(): ModelState = runBlocking {
        withTimeout(20_000) { state.first { it is ModelState.Ready || it is ModelState.Failed } }
    }

    private fun partFile() = File(tmp.root, "no-backup/models/model-archive.part")

    @Test
    fun aDownloadStoppedWhileItWasUnpackedIsUnpackedFromItsPartFile() {
        val models = manager()
        // The app was stopped after the last byte came in, before the archive was unpacked and deleted.
        partFile().apply { parentFile!!.mkdirs() }.writeBytes(archive)

        models.download(url)

        assertTrue(models.finished().toString(), models.state.value is ModelState.Ready)
        assertTrue(models.files.isComplete())
        assertFalse(partFile().exists())
    }

    @Test
    fun aPartFileLongerThanTheServerFileIsDropped() {
        val models = manager()
        partFile().apply { parentFile!!.mkdirs() }.writeBytes(archive + byteArrayOf(1, 2, 3))

        models.download(url)

        assertEquals(
            ModelState.Failed("The partial download no longer fits the server file, try again"),
            models.finished(),
        )
        assertFalse(partFile().exists())
    }
}
