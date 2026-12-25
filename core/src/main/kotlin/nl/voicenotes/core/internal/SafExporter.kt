package nl.voicenotes.core.internal

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.voicenotes.core.ExportResult
import nl.voicenotes.core.Note

/** Writes the markdown files and a notes JSON file into a folder the user picked with the system folder picker. */
internal class SafExporter(private val context: Context) {
    suspend fun export(notes: List<Note>, treeUri: String): ExportResult = withContext(Dispatchers.IO) {
        val folder = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
        if (folder == null || !folder.isDirectory || !folder.canWrite()) {
            return@withContext ExportResult(0, 0, listOf("The export folder cannot be written to"))
        }
        val existing = folder.listFiles().mapNotNull { file -> file.name?.let { it to file } }.toMap(HashMap())
        val errors = ArrayList<String>()
        var written = 0
        var notesWritten = 0

        fun write(name: String, mime: String, text: String): Boolean = try {
            val target = existing[name] ?: folder.createFile(mime, name)?.also { existing[name] = it }
                ?: throw IllegalStateException("The file could not be created")
            val out = context.contentResolver.openOutputStream(target.uri, "wt") ?: throw IllegalStateException("The file could not be opened")
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            true
        } catch (e: Exception) {
            errors.add("$name: ${e.message ?: e.javaClass.simpleName}")
            false
        }

        val names = Export.fileNames(notes)
        notes.forEachIndexed { i, note ->
            if (write(names[i], "text/markdown", Export.markdown(note))) {
                written++
                notesWritten++
            }
        }
        if (notes.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val jsonName = Export.freeName(Export.jsonFileName(now, TimeZone.getDefault().getOffset(now) / 1000), existing.keys)
            if (write(jsonName, "application/json", Export.json(notes, names, now))) written++
        }
        ExportResult(notesWritten, written, errors)
    }
}
