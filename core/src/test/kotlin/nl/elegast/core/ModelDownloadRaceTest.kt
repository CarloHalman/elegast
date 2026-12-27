package nl.elegast.core

import android.content.ContextWrapper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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

/** Taps on download, cancel and delete that come quickly after each other leave one clear model state. */
class ModelDownloadRaceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val work = SupervisorJob()
    private val scope = CoroutineScope(work + Dispatchers.Default)
    private val server = ArchiveServer(archive())

    private fun models() = ModelManager(FilesContext(tmp.root), scope)

    @After
    fun stop() {
        server.close()
        scope.cancel()
    }

    @Test
    fun aCancelledDownloadShowsNoProgressAfterwards() {
        val models = models()
        val held = server.holdNext()
        models.download(server.url)
        awaitReading(models)

        models.cancel()
        held.countDown()
        awaitWorkDone()

        assertEquals(ModelState.Missing, models.state.value)
    }

    @Test
    fun aDownloadAfterACancelWaitsUntilTheCancelledOneStopped() {
        val models = models()
        val held = server.holdNext()
        models.download(server.url)
        awaitReading(models)

        models.cancel()
        models.download(server.url)
        // Both would write the same part file and unpack into the same folder, so no second request may come while the
        // first one is held. The wait ends when a request arrives, so a wrong order fails at once.
        assertFalse(server.awaitArrival(NO_SECOND_REQUEST_MS))
        assertEquals(1, server.requests.get())

        held.countDown()
        awaitWorkDone()
        assertEquals(2, server.requests.get())
        assertTrue(models.state.value is ModelState.Ready)
    }

    @Test
    fun aDownloadRightAfterADeleteRunsOnceTheModelIsGone() {
        installModel()
        val models = models()
        assertTrue(models.state.value is ModelState.Ready)
        // The speech engine lets go of the loaded model only after the piece of speech it is reading.
        val unloaded = CompletableDeferred<Unit>()

        models.delete { deleteFiles ->
            unloaded.await()
            deleteFiles()
        }
        models.download(server.url)
        unloaded.complete(Unit)
        awaitWorkDone()

        assertEquals(1, server.requests.get())
        assertTrue(models.state.value is ModelState.Ready)
        assertTrue(ModelFiles(modelDir()).isComplete())
    }

    private companion object {
        /** How long a second request is waited for, to show that it does not come. */
        const val NO_SECOND_REQUEST_MS = 500L
    }

    private fun modelDir() = File(tmp.root, "models/parakeet-tdt-0.6b-v3-int8")

    private fun installModel() {
        modelDir().mkdirs()
        ModelFiles.REQUIRED_NAMES.forEach { File(modelDir(), it).writeText("old $it") }
    }

    /** Waits until the download got its headers and now waits in its read for the body. */
    private fun awaitReading(models: ModelManager) {
        runBlocking {
            withTimeout(10_000) {
                while (models.state.value.let { it !is ModelState.Downloading || it.bytesTotal == 0L }) delay(10)
            }
        }
        // The server saw the request and has sent its headers: the download now waits for the body.
        assertTrue(server.awaitArrival(10_000))
    }

    private fun awaitWorkDone() = runBlocking {
        withTimeout(10_000) {
            while (work.children.any { !it.isCompleted }) delay(20)
        }
    }

    private fun archive(): ByteArray {
        val buffer = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(buffer)).use { tar ->
            for (name in ModelFiles.REQUIRED_NAMES) {
                val bytes = "new $name".toByteArray()
                tar.putArchiveEntry(TarArchiveEntry("parakeet/$name").apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return buffer.toByteArray()
    }

    private class FilesContext(private val dir: File) : ContextWrapper(null) {
        override fun getNoBackupFilesDir(): File = dir
    }

    /** Serves the archive on the loopback address. A held request sends its headers and waits with the body. */
    private class ArchiveServer(private val body: ByteArray) {
        val requests = AtomicInteger()
        private val arrivals = Semaphore(0)
        private val holds = ConcurrentLinkedQueue<CountDownLatch>()
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val threads = Executors.newCachedThreadPool()

        init {
            threads.execute {
                while (!socket.isClosed) {
                    val client = try { socket.accept() } catch (e: IOException) { break }
                    threads.execute { answer(client) }
                }
            }
        }

        private fun answer(client: Socket) = client.use {
            try {
                val input = client.getInputStream().bufferedReader()
                do {
                    val line = input.readLine()
                } while (!line.isNullOrEmpty())
                requests.incrementAndGet()
                arrivals.release()
                val hold = holds.poll()
                val out = client.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                hold?.await(10, TimeUnit.SECONDS)
                out.write(body)
                out.flush()
            } catch (e: IOException) {
                println("test server: the client went away: ${e.message}")
            }
        }

        val url: String get() = "http://127.0.0.1:${socket.localPort}/model.tar.bz2"

        /** Waits for the next request that nobody counted yet. False when none comes within [millis]. */
        fun awaitArrival(millis: Long): Boolean = arrivals.tryAcquire(millis, TimeUnit.MILLISECONDS)

        fun holdNext(): CountDownLatch = CountDownLatch(1).also { holds.add(it) }

        fun close() {
            holds.forEach { it.countDown() }
            socket.close()
            threads.shutdownNow()
        }
    }
}
