package nl.elegast.core.internal

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.elegast.core.ExportResult
import nl.elegast.core.Note

/** Writes the markdown files and a notes JSON file into a folder the user picked with the system folder picker. */
internal class SafExporter(private val context: Context) {
    suspend fun export(notes: List<Note>, treeUri: String): ExportResult = withContext(Dispatchers.IO) {
        val folder = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
        if (folder == null || !folder.isDirectory || !folder.canWrite()) {
            return@withContext ExportResult(0, 0, listOf("The export folder cannot be written to"))
        }
        val now = System.currentTimeMillis()
        ExportWriter.export(notes, SafFolder(context, folder), now, TimeZone.getDefault().getOffset(now) / 1000)
    }
}

/** A folder from the system folder picker. */
private class SafFolder(private val context: Context, private val folder: DocumentFile) : ExportFolder {
    private val files = folder.listFiles().mapNotNull { file -> file.name?.let { it to file } }.toMap(HashMap())

    override fun names(): Set<String> = files.keys

    override fun read(name: String): String? {
        val file = files[name]?.takeIf { it.isFile } ?: return null
        return context.contentResolver.openInputStream(file.uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    override fun write(name: String, mime: String, text: String) {
        val target = files[name] ?: folder.createFile(mime, name)?.also { files[name] = it }
            ?: throw IllegalStateException("The file could not be created")
        val out = context.contentResolver.openOutputStream(target.uri, "wt") ?: throw IllegalStateException("The file could not be opened")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    override fun delete(name: String) {
        files.remove(name)?.delete()
    }
}
