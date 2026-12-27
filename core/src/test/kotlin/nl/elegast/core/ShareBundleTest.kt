package nl.elegast.core

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import nl.elegast.core.internal.Export
import nl.elegast.core.internal.ExportItem
import nl.elegast.core.internal.ShareBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShareBundleTest {
    @get:Rule
    val folder = TemporaryFolder()

    // 2026-12-25T13:07:33Z
    private val created = 1_798_204_053_000L

    private fun note(id: String, title: String, text: String, tags: List<String> = emptyList()) = Note(
        NoteSummary(id, title, created, 3600, 63_400, NoteMode.QUICK, "en", NoteStatus.DONE, null, tags = tags),
        listOf(Segment(0, 0, 5_000, null, text)),
    )

    private fun waiting(id: String) = Note(NoteSummary(id, "", created, 3600, 63_400, NoteMode.QUICK, null, NoteStatus.PENDING, null), emptyList())

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                out[entry.name] = String(zip.readBytes(), Charsets.UTF_8)
            }
        }
        return out
    }

    @Test
    fun noNotesGiveNoFile() {
        assertNull(ShareBundle.build(emptyList(), ExportOptions(), created, 0))
    }

    @Test
    fun oneNoteIsOneMarkdownFileWithTheFolderExportText() {
        val n = note("a", "Call the plumber", "Call the plumber today.", listOf("home"))
        val file = ShareBundle.build(listOf(ExportItem(n)), ExportOptions(), created, 3600)!!
        assertEquals("text/markdown", file.mimeType)
        assertEquals(Export.fileName(n), file.name)
        assertEquals(Export.markdown(n), String(file.bytes, Charsets.UTF_8))
        assertEquals(emptyList<String>(), file.problems.map { it.text })
    }

    @Test
    fun aNoteWithoutTranscriptIsReported() {
        val one = ShareBundle.build(listOf(ExportItem(waiting("a"))), ExportOptions(), created, 3600)!!
        assertEquals(listOf("1 note is not transcribed yet: the export marks it and has no text for it"), one.problems.map { it.text })

        val zip = ShareBundle.build(listOf(note("a", "Done", "Text."), waiting("b"), waiting("c")).map { ExportItem(it) }, ExportOptions(), created, 3600)!!
        assertEquals(listOf("2 notes are not transcribed yet: the export marks them and has no text for them"), zip.problems.map { it.text })
    }

    @Test
    fun severalNotesGoInOneZipWithAnIndex() {
        val a = note("a", "Same title", "First note.")
        val b = note("b", "Same title", "Second note.")
        val file = ShareBundle.build(listOf(ExportItem(a), ExportItem(b)), ExportOptions(), created, 3600)!!
        assertEquals("application/zip", file.mimeType)
        assertEquals("voice-notes-2026-12-25.zip", file.name)
        val entries = unzip(file.bytes)
        val names = Export.fileNames(listOf(a, b))
        assertEquals(names[0] to Export.markdown(a), names[0] to entries[names[0]])
        assertEquals(Export.markdown(b), entries[names[1]])
        assertEquals(3, entries.size)
        assertTrue(entries.keys.any { it.startsWith("notes-") && it.endsWith(".json") })
        assertTrue(entries.keys.first { it.endsWith(".json") }.let { entries.getValue(it).contains(names[1]) })
    }

    @Test
    fun zipNameUsesTheLocalDay() {
        // 23:30 UTC on the 25th is already the 26th at +02:00
        val late = 1_798_241_400_000L
        assertEquals("voice-notes-2026-12-25.zip", ShareBundle.zipName(late, 0))
        assertEquals("voice-notes-2026-12-26.zip", ShareBundle.zipName(late, 2 * 3600))
    }

    private fun audio(name: String, content: String): java.io.File = folder.newFile(name).also { it.writeText(content) }

    @Test
    fun audioGoesInTheZipNextToTheMarkdownAndBothAreNamedInTheFrontMatterAndTheJson() {
        val a = note("a", "Call the plumber", "Call the plumber today.")
        val b = note("b", "Buy milk", "Buy milk.")
        val file = ShareBundle.build(listOf(ExportItem(a, audio("a.ogg", "AAA")), ExportItem(b, audio("b.ogg", "BBB"))), ExportOptions(markdown = true, audio = true), created, 3600)!!
        val entries = unzip(file.bytes)
        val names = Export.fileNames(listOf(a, b))
        val audioA = names[0].removeSuffix(".md") + ".ogg"
        val audioB = names[1].removeSuffix(".md") + ".ogg"
        assertEquals("AAA", entries[audioA])
        assertEquals("BBB", entries[audioB])
        assertEquals(Export.markdown(a, audioA), entries[names[0]])
        assertTrue(entries.getValue(names[0]).contains("\naudio: $audioA\n"))
        val json = entries.getValue(entries.keys.first { it.endsWith(".json") })
        assertTrue(json.contains("\"file\":\"${names[0]}\",\"audio\":\"$audioA\""))
        assertEquals(5, entries.size)
        assertEquals(emptyList<String>(), file.problems.map { it.text })
    }

    @Test
    fun oneNoteWithAudioIsAZipToo() {
        val n = note("a", "Call the plumber", "Call the plumber today.")
        val file = ShareBundle.build(listOf(ExportItem(n, audio("a.ogg", "AAA"))), ExportOptions(markdown = true, audio = true), created, 3600)!!
        assertEquals("application/zip", file.mimeType)
        assertEquals(3, unzip(file.bytes).size)
    }

    @Test
    fun audioOnlyLeavesOutTheMarkdownButKeepsTheJsonIndex() {
        val a = note("a", "Call the plumber", "Call the plumber today.")
        val file = ShareBundle.build(listOf(ExportItem(a, audio("a.ogg", "AAA"))), ExportOptions(markdown = false, audio = true), created, 3600)!!
        val entries = unzip(file.bytes)
        assertEquals(2, entries.size)
        assertTrue(entries.keys.none { it.endsWith(".md") })
        val json = entries.getValue(entries.keys.first { it.endsWith(".json") })
        assertTrue(json.contains("\"file\":null,\"audio\":\"" + Export.fileName(a).removeSuffix(".md") + ".ogg\""))
        assertTrue(json.contains("Call the plumber today."))
    }

    @Test
    fun aNoteWhoseAudioIsGoneHasNoneInTheExportAndTheFileSaysSo() {
        val a = note("a", "Call the plumber", "Call the plumber today.")
        val b = note("b", "Buy milk", "Buy milk.")
        val file = ShareBundle.build(listOf(ExportItem(a, audio("a.ogg", "AAA")), ExportItem(b, null)), ExportOptions(markdown = true, audio = true), created, 3600)!!
        val entries = unzip(file.bytes)
        val names = Export.fileNames(listOf(a, b))
        assertEquals(4, entries.size)
        assertTrue(!entries.getValue(names[1]).contains("audio:"))
        assertEquals(listOf("1 note has no audio file left, so it has none in the export"), file.problems.map { it.text })
        val json = entries.getValue(entries.keys.first { it.endsWith(".json") })
        assertTrue(json.contains("\"file\":\"${names[1]}\",\"audio\":null"))
    }

    @Test
    fun withoutAudioOptionTheZipHasNoAudio() {
        val a = note("a", "Call the plumber", "Call the plumber today.")
        val b = note("b", "Buy milk", "Buy milk.")
        val file = ShareBundle.build(listOf(ExportItem(a), ExportItem(b)), ExportOptions(markdown = true, audio = false), created, 3600)!!
        assertEquals(3, unzip(file.bytes).size)
        assertEquals(emptyList<String>(), file.problems.map { it.text })
    }

    @Test
    fun nothingIsBuiltWhenThereIsNothingToPut() {
        val a = note("a", "Call the plumber", "Call the plumber today.")
        assertEquals("There are no notes to export", ShareBundle.nothingToExport(emptyList(), ExportOptions()))
        assertEquals("Choose markdown, audio or both", ShareBundle.nothingToExport(listOf(ExportItem(a)), ExportOptions(markdown = false, audio = false)))
        assertEquals("None of these notes has an audio file left", ShareBundle.nothingToExport(listOf(ExportItem(a)), ExportOptions(markdown = false, audio = true)))
        assertNull(ShareBundle.build(listOf(ExportItem(a)), ExportOptions(markdown = false, audio = true), created, 0))
        assertNull(ShareBundle.nothingToExport(listOf(ExportItem(a)), ExportOptions()))
    }

    @Test
    fun anUntranscribedNoteStillGetsItsAudioAndAMarker() {
        val w = waiting("w")
        val file = ShareBundle.build(listOf(ExportItem(w, audio("w.ogg", "WWW"))), ExportOptions(markdown = true, audio = true), created, 3600)!!
        val entries = unzip(file.bytes)
        val md = entries.getValue(entries.keys.first { it.endsWith(".md") })
        assertTrue(md.contains("status: pending"))
        assertTrue(md.endsWith("Not transcribed yet\n\n"))
        assertTrue(entries.keys.any { it.endsWith(".ogg") })
    }
}
