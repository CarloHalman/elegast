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
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.elegast.core.internal.EngineKind
import nl.elegast.core.internal.ModelManager
import nl.elegast.core.internal.ModelSpec
import nl.elegast.core.internal.NoteModel
import nl.elegast.core.internal.TranscriptionStopped
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Two models next to each other: each has its own folder, and one can be downloaded, deleted or made active without the other. */
class SeveralModelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val archive: ByteArray = ByteArrayOutputStream().also { buffer ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(buffer)).use { tar ->
            for (name in listOf("a.bin", "b.bin", "readme.txt")) {
                val bytes = "$name content".toByteArray()
                tar.putArchiveEntry(TarArchiveEntry("model/$name").apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
    }.toByteArray()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/m.tar.bz2") { exchange ->
            exchange.sendResponseHeaders(200, archive.size.toLong())
            exchange.responseBody.use { it.write(archive) }
            exchange.close()
        }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}/m.tar.bz2"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun spec(id: String, file: String) =
        ModelSpec(id, "Model $id", listOf("en"), url, archive.size.toLong(), null, setOf(file), EngineKind.NEMO_TRANSDUCER)

    private val a = spec("model-a", "a.bin")
    private val b = spec("model-b", "b.bin")

    @After
    fun stop() {
        scope.cancel()
        server.stop(0)
    }

    private val noBackup get() = File(tmp.root, "no-backup").also { it.mkdirs() }

    private fun manager(active: String = "model-a", onActivated: (String) -> Unit = {}): ModelManager {
        val dir = noBackup
        val context = object : ContextWrapper(null) {
            override fun getNoBackupFilesDir(): File = dir
        }
        return ModelManager(context, scope, active, listOf(a, b), onActivated = onActivated)
    }

    /** Puts the files of model [spec] on the storage, as an earlier download left them. */
    private fun installed(spec: ModelSpec) {
        val dir = File(noBackup, "models/${spec.id}").also { it.mkdirs() }
        spec.files.forEach { File(dir, it).writeText("$it content") }
    }

    private fun until(what: String, condition: () -> Boolean) = runBlocking {
        withTimeout(20_000) { while (!condition()) delay(20) }
    }

    private fun ModelManager.ready(id: String) = states.value[id] is ModelState.Ready

    @Test
    fun eachModelHasItsOwnFolderWithOnlyItsOwnFiles() {
        val models = manager()
        models.download(url, "model-a")
        until("a") { models.ready("model-a") }
        models.download(url, "model-b")
        until("b") { models.ready("model-b") }

        assertEquals(listOf("a.bin"), models.dirOf("model-a").list()!!.toList())
        assertEquals(listOf("b.bin"), models.dirOf("model-b").list()!!.toList())
        assertEquals(listOf("model-a", "model-b"), models.installed())
    }

    @Test
    fun theStateFollowsTheActiveModel() {
        installed(b)
        val models = manager()
        // The active model is a, which is not there.
        assertEquals(ModelState.Missing, models.state.value)
        assertEquals(listOf("model-b"), models.installed())

        models.activate("model-b")
        assertTrue(models.state.value is ModelState.Ready)
        assertEquals("model-b", models.spec.id)
        assertEquals(models.dirOf("model-b"), models.files.dir)

        models.activate("unknown")
        assertEquals("model-b", models.activeId)
    }

    @Test
    fun aDownloadedModelTakesOverWhenTheActiveOneIsNotOnThePhone() {
        val activated = mutableListOf<String>()
        val models = manager(onActivated = { activated += it })
        models.download(url, "model-b")
        until("b active") { models.activeId == "model-b" }

        assertTrue(models.state.value is ModelState.Ready)
        assertEquals(listOf("model-b"), activated)
    }

    @Test
    fun aWaitingNoteGetsAModelThatIsOnThePhone() {
        installed(b)
        val activated = mutableListOf<String>()
        val models = manager(onActivated = { activated += it })

        assertEquals("model-b", models.activatePresent())
        assertEquals("model-b", models.activeId)
        assertTrue(models.state.value is ModelState.Ready)
        assertEquals(listOf("model-b"), activated)
    }

    @Test
    fun aModelOnThePhoneIsNeverSwitchedAwayFrom() {
        installed(a)
        installed(b)
        val activated = mutableListOf<String>()
        val models = manager(onActivated = { activated += it })

        assertEquals(null, models.activatePresent(preferred = "model-b"))
        models.download(url, "model-b")
        until("b") { models.ready("model-b") }
        assertEquals(null, models.activatePresent())

        assertEquals("model-a", models.activeId)
        assertEquals(emptyList<String>(), activated)
    }

    @Test
    fun withoutAnyModelOnThePhoneTheActiveOneStays() {
        val models = manager()
        assertEquals(null, models.activatePresent())
        assertEquals("model-a", models.activeId)
    }

    @Test
    fun deletingOneModelLeavesTheOther() {
        val models = manager()
        models.download(url, "model-a")
        until("a") { models.ready("model-a") }
        models.download(url, "model-b")
        until("b") { models.ready("model-b") }

        models.delete("model-a") { deleteFiles -> deleteFiles() }
        until("deleted") { !models.dirOf("model-a").exists() }

        assertEquals(ModelState.Missing, models.states.value["model-a"])
        assertTrue(models.ready("model-b"))
        assertTrue(models.files.dir.name == "model-a" && !models.files.isComplete())
        assertTrue(models.filesOf("model-b").isComplete())
        assertEquals(listOf("model-b"), models.installed())
    }

    @Test
    fun aDownloadOfAnotherModelDoesNotChangeTheStateOfTheActiveOne() {
        val models = manager()
        models.download(url, "model-a")
        until("a") { models.ready("model-a") }
        val before = models.state.value
        models.download(url, "model-b")
        until("b") { models.ready("model-b") }
        assertEquals(before, models.state.value)
    }

    @Test
    fun aNoteIsReadByTheModelItStartedWithAndStopsWhenTheActiveModelChanges() {
        val models = manager()
        val note = NoteModel(models)
        assertEquals("model-a", note.id)
        note.check()

        models.activate("model-b")
        assertThrows(TranscriptionStopped::class.java) { note.check() }
        // A note that starts now is read by the new model.
        val next = NoteModel(models)
        assertEquals("model-b", next.id)
        next.check()

        // Switching back before the next piece leaves the first note with its own model throughout.
        models.activate("model-a")
        note.check()
        assertEquals("model-a", models.specOf(note.id).id)
    }

    @Test
    fun anUnknownIdIsNotDownloaded() {
        val models = manager()
        models.download(url, "nothing")
        assertFalse(File(tmp.root, "no-backup/models/nothing").exists())
        assertEquals(ModelState.Missing, models.state.value)
    }
}
