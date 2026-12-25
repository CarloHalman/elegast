package nl.elegast.core

import java.io.IOException
import nl.elegast.core.internal.Export
import nl.elegast.core.internal.ExportFolder
import nl.elegast.core.internal.ExportWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportWriterTest {
    // 2026-12-25T13:07:33Z
    private val created = 1_798_204_053_000L
    private val exportedAt = created + 3_600_000

    private fun note(id: String = "n1", title: String = "Buy milk", status: NoteStatus = NoteStatus.DONE, text: String = "Buy milk today.") = Note(
        NoteSummary(id, title, created, 0, 5000, NoteMode.QUICK, "en", status, null),
        null,
        if (status == NoteStatus.DONE) listOf(Segment(0, 0, 5000, null, text)) else emptyList(),
    )

    /** A folder in memory. A write of a name in [failOn] stops half way, like a full disk. */
    private class Folder(val files: MutableMap<String, String> = LinkedHashMap(), val failOn: Set<String> = emptySet()) : ExportFolder {
        override fun names(): Set<String> = files.keys

        override fun read(name: String): String? = files[name]

        override fun write(name: String, mime: String, text: String) {
            if (name in failOn) {
                files[name] = text.take(text.length / 2)
                throw IOException("No space left on device")
            }
            files[name] = text
        }

        override fun delete(name: String) {
            files.remove(name)
        }
    }

    private val mdName = "2026-12-25_1307_quick_buy-milk.md"

    @Test
    fun anExistingFileWithOtherTextIsNotOverwritten() {
        // The user may have edited the exported file, or it is an older export of the note.
        val folder = Folder(mutableMapOf(mdName to "my own edits"))

        val result = ExportWriter.export(listOf(note()), folder, exportedAt, 0)

        assertEquals("my own edits", folder.files[mdName])
        assertEquals(Export.markdown(note()), folder.files["2026-12-25_1307_quick_buy-milk-2.md"])
        assertEquals(1, result.notesExported)
        assertEquals(emptyList<String>(), result.errors)
        assertTrue(folder.files.getValue("notes-2026-12-25_1407.json").contains("\"file\":\"2026-12-25_1307_quick_buy-milk-2.md\""))
    }

    @Test
    fun anExistingFileWithTheSameTextIsLeftAsItIs() {
        val folder = Folder(mutableMapOf(mdName to Export.markdown(note())))

        val result = ExportWriter.export(listOf(note()), folder, exportedAt, 0)

        assertEquals(setOf(mdName, "notes-2026-12-25_1407.json"), folder.files.keys)
        assertEquals(1, result.notesExported)
        assertEquals(2, result.filesWritten)
    }

    @Test
    fun aFailedWriteIsReportedAndLeavesNoHalfFile() {
        val folder = Folder(failOn = setOf(mdName))

        val result = ExportWriter.export(listOf(note(), note("n2", "Call mum", text = "Call mum.")), folder, exportedAt, 0)

        assertEquals(1, result.notesExported)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single(), result.errors.single().startsWith("$mdName: No space left on device"))
        assertEquals(setOf("2026-12-25_1307_quick_call-mum.md", "notes-2026-12-25_1407.json"), folder.files.keys)
    }

    @Test
    fun aNoteWithoutTranscriptIsReported() {
        // Exported before its transcription, the file holds no text: the export would look complete but is not.
        val folder = Folder()

        val result = ExportWriter.export(listOf(note(status = NoteStatus.PENDING, title = ""), note("n2")), folder, exportedAt, 0)

        assertEquals(2, result.notesExported)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single(), result.errors.single().contains("not transcribed"))
    }
}
