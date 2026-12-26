package nl.elegast.core

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import nl.elegast.core.internal.Export
import nl.elegast.core.internal.ShareBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareBundleTest {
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
        assertNull(ShareBundle.build(emptyList(), created, 0))
    }

    @Test
    fun oneNoteIsOneMarkdownFileWithTheFolderExportText() {
        val n = note("a", "Call the plumber", "Call the plumber today.", listOf("home"))
        val file = ShareBundle.build(listOf(n), created, 3600)!!
        assertEquals("text/markdown", file.mimeType)
        assertEquals(Export.fileName(n), file.name)
        assertEquals(Export.markdown(n), String(file.bytes, Charsets.UTF_8))
        assertEquals(emptyList<String>(), file.problems)
    }

    @Test
    fun aNoteWithoutTranscriptIsReported() {
        val one = ShareBundle.build(listOf(waiting("a")), created, 3600)!!
        assertEquals(listOf("1 note is not transcribed yet: the export marks it and has no text for it"), one.problems)

        val zip = ShareBundle.build(listOf(note("a", "Done", "Text."), waiting("b"), waiting("c")), created, 3600)!!
        assertEquals(listOf("2 notes are not transcribed yet: the export marks them and has no text for them"), zip.problems)
    }

    @Test
    fun severalNotesGoInOneZipWithAnIndex() {
        val a = note("a", "Same title", "First note.")
        val b = note("b", "Same title", "Second note.")
        val file = ShareBundle.build(listOf(a, b), created, 3600)!!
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
}
