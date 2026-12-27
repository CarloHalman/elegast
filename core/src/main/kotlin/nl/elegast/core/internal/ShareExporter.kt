package nl.elegast.core.internal

import android.content.Context
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.elegast.core.ExportOptions
import nl.elegast.core.FailureReason
import nl.elegast.core.Note
import nl.elegast.core.NoteStatus
import nl.elegast.core.ShareExport
import nl.elegast.core.ShareProblem

/**
 * A note to export and its own audio file, or null when the export has none for it, then the files of the recordings
 * added to it later, in their order, with null for one that has none: part 2 is always the first added recording.
 */
internal class ExportItem(val note: Note, val audio: File? = null, val addedAudio: List<File?> = emptyList()) {
    val hasAudio: Boolean get() = audio != null || addedAudio.any { it != null }
}

/**
 * One file that is ready to share: its name, type and what the user should know about it. [write] gives the content,
 * to a stream, as audio can be large.
 */
internal class ShareFile(val name: String, val mimeType: String, val problems: List<ShareProblem> = emptyList(), val write: (OutputStream) -> Unit) {
    /** The whole content in memory. For small files and tests. */
    val bytes: ByteArray get() = ByteArrayOutputStream().also(write).toByteArray()
}

/** Builds the content for the system share sheet. */
internal object ShareBundle {
    private val zipDate = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** For example `voice-notes-2026-12-25.zip`, in the given offset. */
    fun zipName(exportedAtMillis: Long, offsetSeconds: Int): String = "voice-notes-${Export.local(exportedAtMillis, offsetSeconds).format(zipDate)}.zip"

    /**
     * Why there is nothing to build for [items] and [options], or null when there is something. A message for the user.
     */
    fun nothingToExport(items: List<ExportItem>, options: ExportOptions): String? = nothingProblem(items, options)?.text

    /** [nothingToExport] with its code. */
    fun nothingProblem(items: List<ExportItem>, options: ExportOptions): ShareProblem? = when {
        items.isEmpty() -> ShareProblem(FailureReason.EXPORT_NO_NOTES, 0, "There are no notes to export")
        !options.markdown && !options.audio -> ShareProblem(FailureReason.EXPORT_NOTHING_CHOSEN, 0, "Choose markdown, audio or both")
        !options.markdown && items.none { it.hasAudio } -> ShareProblem(FailureReason.EXPORT_NO_AUDIO, 0, "None of these notes has an audio file left")
        else -> null
    }

    /**
     * Markdown only: a markdown file for one note, a zip with every markdown file and a JSON index for more. With audio
     * the result is always a zip with the audio files next to the markdown files. Null when [nothingToExport] says so.
     * A note without a finished transcript is exported with its status and a line in the body, and the problems of the
     * file say so too. Audio is taken from [ExportItem.audio], so the caller gives it only when [ExportOptions.audio] is on.
     */
    fun build(items: List<ExportItem>, options: ExportOptions, exportedAtMillis: Long, offsetSeconds: Int): ShareFile? {
        if (nothingToExport(items, options) != null) return null
        val notes = items.map { it.note }
        val problems = listOfNotNull(
            untranscribed(notes.count { it.summary.status != NoteStatus.DONE }),
            missingAudio(if (options.audio) items.count { !it.hasAudio } else 0),
        )
        val withAudio = items.any { it.hasAudio }
        if (notes.size == 1 && options.markdown && !withAudio) {
            val note = notes.single()
            return ShareFile(Export.fileName(note), "text/markdown", problems) { it.write(Export.markdown(note).toByteArray(Charsets.UTF_8)) }
        }
        val names = Export.fileNames(notes)
        val audioNames = items.mapIndexed { i, item -> item.audio?.let { Export.audioName(names[i], it) } }
        // A part is named after its place among the parts, also when one before it has no audio.
        val addedNames = items.mapIndexed { i, item -> item.addedAudio.mapIndexedNotNull { k, file -> file?.let { Export.audioName(names[i], it, part = k + 2) } } }
        return ShareFile(zipName(exportedAtMillis, offsetSeconds), "application/zip", problems) { out ->
            ZipOutputStream(out).use { zip ->
                fun add(name: String, level: Int, content: (OutputStream) -> Unit) {
                    val entry = ZipEntry(name)
                    entry.time = exportedAtMillis
                    zip.setLevel(level)
                    zip.putNextEntry(entry)
                    content(zip)
                    zip.closeEntry()
                }
                if (options.markdown) {
                    notes.forEachIndexed { i, note -> add(names[i], Deflater.DEFAULT_COMPRESSION) { it.write(Export.markdown(note, audioNames[i], addedNames[i]).toByteArray(Charsets.UTF_8)) } }
                }
                // Audio is compressed already: it is stored as it is.
                items.forEachIndexed { i, item ->
                    item.audio?.let { file -> add(audioNames[i]!!, Deflater.NO_COMPRESSION) { out -> file.inputStream().use { it.copyTo(out) } } }
                    item.addedAudio.filterNotNull().forEachIndexed { k, file -> add(addedNames[i][k], Deflater.NO_COMPRESSION) { out -> file.inputStream().use { it.copyTo(out) } } }
                }
                val fileNames = names.map { if (options.markdown) it else null }
                add(Export.jsonFileName(exportedAtMillis, offsetSeconds), Deflater.DEFAULT_COMPRESSION) {
                    it.write(Export.json(notes, fileNames, exportedAtMillis, audioNames, addedNames).toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    private fun untranscribed(count: Int): ShareProblem? = when (count) {
        0 -> null
        1 -> ShareProblem(FailureReason.EXPORT_NOT_TRANSCRIBED, 1, "1 note is not transcribed yet: the export marks it and has no text for it")
        else -> ShareProblem(FailureReason.EXPORT_NOT_TRANSCRIBED, count, "$count notes are not transcribed yet: the export marks them and has no text for them")
    }

    private fun missingAudio(count: Int): ShareProblem? = when (count) {
        0 -> null
        1 -> ShareProblem(FailureReason.EXPORT_AUDIO_MISSING, 1, "1 note has no audio file left, so it has none in the export")
        else -> ShareProblem(FailureReason.EXPORT_AUDIO_MISSING, count, "$count notes have no audio file left, so they have none in the export")
    }
}

/** Writes the share file into the app cache and gives out a content URI for it. Only the newest file is kept. */
internal class ShareExporter(private val context: Context) {
    suspend fun export(items: List<ExportItem>, options: ExportOptions): ShareExport = withContext(Dispatchers.IO) {
        ShareBundle.nothingProblem(items, options)?.let { return@withContext ShareExport(null, "text/markdown", "", listOf(it.text), listOf(it)) }
        val now = System.currentTimeMillis()
        val file = ShareBundle.build(items, options, now, TimeZone.getDefault().getOffset(now) / 1000)
            ?: return@withContext ShareExport(null, "text/markdown", "", listOf("There are no notes to export"), listOf(ShareProblem(FailureReason.EXPORT_NO_NOTES, 0, "There are no notes to export")))
        try {
            val folder = File(context.cacheDir, FOLDER)
            folder.deleteRecursively()
            folder.mkdirs()
            val target = File(folder, file.name)
            target.outputStream().buffered().use(file.write)
            val uri = FileProvider.getUriForFile(context, authority(context), target)
            ShareExport(uri.toString(), file.mimeType, file.name, file.problems.map { it.text }, file.problems)
        } catch (e: Exception) {
            File(context.cacheDir, FOLDER).deleteRecursively()
            ShareExport(null, file.mimeType, file.name, listOf(Failures.rawOf(e)), listOf(ShareProblem(Failures.reasonOf(e), 0, Failures.rawOf(e))))
        }
    }

    companion object {
        /** The folder in the cache that holds the last shared file. */
        const val FOLDER = "share"

        fun authority(context: Context): String = context.packageName + ".elegast.share"
    }
}
