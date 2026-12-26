package nl.elegast.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.elegast.core.internal.SpeakerFileSpec
import nl.elegast.core.internal.SpeakerModelRegistry
import nl.elegast.core.internal.SpeakerModels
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

/** The speaker models are fetched and checked like the speech model, and a failed fetch leaves nothing half done. */
class SpeakerModelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun stop() = scope.cancel()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun archive(name: String, content: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(buffer)).use { tar ->
            tar.putArchiveEntry(TarArchiveEntry("pack/$name").apply { size = content.size.toLong() })
            tar.write(content)
            tar.closeArchiveEntry()
        }
        return buffer.toByteArray()
    }

    private val segmentation = "segmentation bytes".toByteArray()
    private val embedding = "embedding bytes".toByteArray()

    private fun specs(embeddingHash: String = sha(embedding)): List<SpeakerFileSpec> {
        val packed = archive("model.int8.onnx", segmentation)
        val packedFile = File(tmp.root, "pack.tar.bz2").apply { writeBytes(packed) }
        val embeddingFile = File(tmp.root, "embedding.src").apply { writeBytes(embedding) }
        return listOf(
            SpeakerFileSpec("segmentation.int8.onnx", packedFile.toURI().toString(), packed.size.toLong(), sha(packed), inArchive = "model.int8.onnx"),
            SpeakerFileSpec("embedding.onnx", embeddingFile.toURI().toString(), embedding.size.toLong(), embeddingHash),
        )
    }

    private fun models(specs: List<SpeakerFileSpec>, free: Long = Long.MAX_VALUE) =
        SpeakerModels(File(tmp.root, "speaker-models"), scope, specs) { free }

    private fun SpeakerModels.finish(): ModelState = runBlocking {
        withTimeout(20_000) { state.first { it is ModelState.Ready || it is ModelState.Failed } }
    }

    @Test
    fun theModelsAreMissingUntilFetched() {
        assertEquals(ModelState.Missing, models(specs()).state.value)
    }

    @Test
    fun bothFilesAreFetchedCheckedAndPutInPlace() {
        val m = models(specs())
        m.download()

        assertTrue(m.finish() is ModelState.Ready)
        assertEquals("segmentation bytes", File(tmp.root, "speaker-models/segmentation.int8.onnx").readText())
        assertEquals("embedding bytes", File(tmp.root, "speaker-models/embedding.onnx").readText())
        assertFalse(File(tmp.root, "speaker-models.staging").exists())
        assertFalse(File(tmp.root, "speaker-models.part").exists())
        // A new process finds them without a download.
        assertTrue(models(specs()).state.value is ModelState.Ready)
    }

    @Test
    fun aFileThatDoesNotMatchItsHashFailsAndLeavesNothing() {
        val m = models(specs(embeddingHash = "0".repeat(64)))
        m.download()

        val state = m.finish()
        assertTrue(state is ModelState.Failed)
        assertTrue((state as ModelState.Failed).message.contains("not the expected"))
        assertFalse(File(tmp.root, "speaker-models").exists())
        assertFalse(File(tmp.root, "speaker-models.staging").exists())
        assertFalse(m.busy)
    }

    @Test
    fun tooLittleFreeSpaceFailsBeforeAnyDownload() {
        val m = models(specs(), free = 1_000)
        m.download()

        val state = m.finish()
        assertTrue(state is ModelState.Failed)
        assertTrue((state as ModelState.Failed).message.contains("free space"))
    }

    @Test
    fun aFailedFetchCanBeTriedAgain() {
        val broken = specs(embeddingHash = "0".repeat(64))
        val m = models(broken)
        m.download()
        assertTrue(m.finish() is ModelState.Failed)

        val again = SpeakerModels(File(tmp.root, "speaker-models"), scope, specs()) { Long.MAX_VALUE }
        again.download()
        assertTrue(again.finish() is ModelState.Ready)
    }

    @Test
    fun theRegistryPinsHttpsFilesByHash() {
        SpeakerModelRegistry.all.forEach {
            assertTrue(it.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"))
            assertEquals(64, it.sha256.length)
            assertTrue(it.bytes > 0)
        }
        assertEquals(SpeakerModelRegistry.SEGMENTATION.bytes + SpeakerModelRegistry.EMBEDDING.bytes, SpeakerModelRegistry.totalBytes)
    }
}
