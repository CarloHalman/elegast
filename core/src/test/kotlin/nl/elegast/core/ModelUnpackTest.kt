package nl.elegast.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.ArchivePin
import nl.elegast.core.internal.ModelArchive
import nl.elegast.core.internal.ModelFiles
import nl.elegast.core.internal.UnpackLimits
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A model archive is checked and held to limits before it replaces the model, and a failed step keeps the old one. */
class ModelUnpackTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val model = ModelFiles.REQUIRED_NAMES.associate { "parakeet/$it" to "$it content".toByteArray() }
    private val plenty = { Long.MAX_VALUE }

    private fun archive(entries: Map<String, ByteArray>): ByteArray {
        val buffer = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(buffer)).use { tar ->
            for ((name, bytes) in entries) {
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun extract(entries: Map<String, ByteArray>, limits: UnpackLimits = UnpackLimits(), free: () -> Long = plenty): File {
        val staging = File(tmp.root, "staging").apply { deleteRecursively(); mkdirs() }
        runBlocking { ModelArchive.extract(ByteArrayInputStream(archive(entries)), staging, free, limits) }
        return staging
    }

    @Test
    fun aDownloadIsCheckedAgainstItsSizeAndHash() {
        val file = tmp.newFile("model-archive.part").apply { writeText("abc") }
        // The SHA-256 of "abc" as sha256sum prints it.
        val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

        ModelArchive.verify(file, ArchivePin(3, abc))
        assertThrows(IOException::class.java) { ModelArchive.verify(file, ArchivePin(3, abc.replace('b', 'c'))) }
        assertThrows(IOException::class.java) { ModelArchive.verify(file, ArchivePin(4, abc)) }
    }

    @Test
    fun onlyTheModelFilesAreWrittenUnderTheirOwnName() {
        val entries = model + mapOf(
            "../escape.txt" to "x".toByteArray(),
            "parakeet/README.md" to "x".toByteArray(),
            "parakeet/test_wavs/../../tokens.txt.sh" to "x".toByteArray(),
        )
        val staging = extract(entries)

        assertEquals(ModelFiles.REQUIRED_NAMES, staging.list()!!.toSet())
        assertEquals(listOf("staging"), tmp.root.list()!!.toList())
        assertEquals("tokens.txt content", File(staging, "tokens.txt").readText())
    }

    @Test
    fun progressCountsTheArchiveAlsoWhileSkippingFilesItDoesNotKeep() {
        // A large file the model does not use comes first, as the full size weights do in a Whisper archive.
        val unused = ByteArray(1 shl 20).also { java.util.Random(7).nextBytes(it) }
        val bytes = archive(mapOf("parakeet/encoder.fp32.onnx" to unused) + model)
        val staging = File(tmp.root, "staging").apply { mkdirs() }
        val beforeFirstFile = ArrayList<Long>()
        var last = 0L

        runBlocking {
            ModelArchive.extract(ByteArrayInputStream(bytes), staging, plenty) { read ->
                if (staging.list()!!.isEmpty()) beforeFirstFile += read
                last = read
            }
        }

        assertTrue(beforeFirstFile.toString(), beforeFirstFile.size > 4 && beforeFirstFile.last() > unused.size / 2)
        assertTrue("$last of ${bytes.size}", last > bytes.size * 9L / 10)
    }

    @Test
    fun anArchiveWithoutTheModelFilesIsRefused() {
        assertThrows(IOException::class.java) { extract(model - "parakeet/tokens.txt") }
    }

    @Test
    fun anEntryOrATotalOverTheLimitIsRefused() {
        val big = model + ("parakeet/encoder.int8.weights" to ByteArray(5_000))
        assertThrows(IOException::class.java) { extract(big, UnpackLimits(entryBytes = 4_000, totalBytes = 1_000_000, reserveBytes = 0)) }
        assertThrows(IOException::class.java) { extract(big, UnpackLimits(entryBytes = 1_000_000, totalBytes = 5_050, reserveBytes = 0)) }
    }

    @Test
    fun anArchiveThatWouldLeaveTooLittleFreeSpaceIsRefused() {
        assertThrows(IOException::class.java) { extract(model, UnpackLimits(reserveBytes = 1_000), free = { 1_010 }) }
    }

    @Test
    fun theSpaceIsCheckedWhileAnEntryIsWrittenNotOnlyFromItsClaimedSize() {
        // The first check, before the entry, sees plenty. By the time the bytes are written another writer took it all.
        var calls = 0
        val shrinking = { if (calls++ == 0) Long.MAX_VALUE else 0L }
        val one = archive(mapOf("parakeet/tokens.txt" to "tokens".toByteArray()))
        val staging = File(tmp.root, "staging").apply { mkdirs() }

        val e = assertThrows(IOException::class.java) {
            runBlocking { ModelArchive.extract(ByteArrayInputStream(one), staging, shrinking, UnpackLimits(), names = setOf("tokens.txt")) }
        }

        assertTrue(e.message!!.contains("free space"))
        assertFalse(File(staging, "tokens.txt").length() > 0)
    }

    @Test
    fun theNewModelReplacesTheOldOne() {
        val target = modelDir("model", "old")
        val staging = modelDir("staging", "new")

        ModelArchive.install(staging, target)

        assertEquals("new", File(target, "tokens.txt").readText())
        assertFalse(staging.exists())
        assertEquals(setOf("model"), tmp.root.list()!!.toSet())
    }

    @Test
    fun aFailedMoveKeepsTheOldModel() {
        val target = modelDir("model", "old")
        val staging = modelDir("staging", "new")
        val refuseNew: (File, File) -> Boolean = { from, to -> from != staging && from.renameTo(to) }

        assertThrows(IOException::class.java) { ModelArchive.install(staging, target, refuseNew) }

        assertTrue(ModelFiles(target).isComplete())
        assertEquals("old", File(target, "tokens.txt").readText())
    }

    @Test
    fun aStopBetweenTheMovesBringsTheOldModelBack() {
        val target = File(tmp.root, "model")
        modelDir("model.old", "old")

        ModelArchive.restore(target)

        assertEquals("old", File(target, "tokens.txt").readText())
        assertEquals(setOf("model"), tmp.root.list()!!.toSet())
    }

    private fun modelDir(name: String, content: String): File {
        val dir = tmp.newFolder(name)
        ModelFiles.REQUIRED_NAMES.forEach { File(dir, it).writeText(content) }
        return dir
    }
}
