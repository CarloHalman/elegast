package nl.elegast.core.internal

import android.content.Context
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.elegast.core.Note
import nl.elegast.core.NoteStatus
import nl.elegast.core.ShareExport

/** One file that is ready to share: its name, type and content, and what the user should know about it. */
internal class ShareFile(val name: String, val mimeType: String, val bytes: ByteArray, val problems: List<String> = emptyList())

/** Builds the content for the system share sheet. */
internal object ShareBundle {
    private val zipDate = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** For example `voice-notes-2026-12-25.zip`, in the given offset. */
    fun zipName(exportedAtMillis: Long, offsetSeconds: Int): String = "voice-notes-${Export.local(exportedAtMillis, offsetSeconds).format(zipDate)}.zip"

    /**
     * A markdown file for one note, a zip with every markdown file and a JSON index for more. Null for no notes. A note
     * without a finished transcript is exported without text: its file says so with its status and a line in the body,
     * and the problems of the export say so too.
     */
    fun build(notes: List<Note>, exportedAtMillis: Long, offsetSeconds: Int): ShareFile? {
        if (notes.isEmpty()) return null
        val problems = listOfNotNull(untranscribed(notes.count { it.summary.status != NoteStatus.DONE }))
        if (notes.size == 1) {
            val note = notes.single()
            return ShareFile(Export.fileName(note), "text/markdown", Export.markdown(note).toByteArray(Charsets.UTF_8), problems)
        }
        val names = Export.fileNames(notes)
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            fun add(name: String, text: String) {
                val entry = ZipEntry(name)
                entry.time = exportedAtMillis
                zip.putNextEntry(entry)
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            notes.forEachIndexed { i, note -> add(names[i], Export.markdown(note)) }
            add(Export.jsonFileName(exportedAtMillis, offsetSeconds), Export.json(notes, names, exportedAtMillis))
        }
        return ShareFile(zipName(exportedAtMillis, offsetSeconds), "application/zip", buffer.toByteArray(), problems)
    }

    private fun untranscribed(count: Int): String? = when (count) {
        0 -> null
        1 -> "1 note is not transcribed yet: the export marks it and has no text for it"
        else -> "$count notes are not transcribed yet: the export marks them and has no text for them"
    }
}

/** Writes the share file into the app cache and gives out a content URI for it. Only the newest file is kept. */
internal class ShareExporter(private val context: Context) {
    suspend fun export(notes: List<Note>): ShareExport = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val file = ShareBundle.build(notes, now, TimeZone.getDefault().getOffset(now) / 1000)
            ?: return@withContext ShareExport(null, "text/markdown", "", listOf("There are no notes to export"))
        try {
            val folder = File(context.cacheDir, FOLDER)
            folder.deleteRecursively()
            folder.mkdirs()
            val target = File(folder, file.name)
            target.writeBytes(file.bytes)
            val uri = FileProvider.getUriForFile(context, authority(context), target)
            ShareExport(uri.toString(), file.mimeType, file.name, file.problems)
        } catch (e: Exception) {
            ShareExport(null, file.mimeType, file.name, listOf(e.message ?: e.javaClass.simpleName))
        }
    }

    companion object {
        /** The folder in the cache that holds the last shared file. */
        const val FOLDER = "share"

        fun authority(context: Context): String = context.packageName + ".elegast.share"
    }
}
