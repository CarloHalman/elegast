package nl.elegast.core.internal

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import nl.elegast.core.ExportResult
import nl.elegast.core.Note
import nl.elegast.core.NoteStatus
import nl.elegast.core.Segment

internal object Export {
    private const val SLUG_MAX_CHARS = 40
    private const val SLUG_MAX_WORDS = 6
    private val fileDate = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")
    private val isoFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    fun isoWithOffset(millis: Long, offsetSeconds: Int): String {
        val offset = ZoneOffset.ofTotalSeconds(offsetSeconds)
        return Instant.ofEpochMilli(millis).atOffset(offset).format(isoFormat)
    }

    fun slug(title: String): String {
        val plain = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val words = Regex("[a-z0-9]+").findAll(plain.lowercase()).map { it.value }.take(SLUG_MAX_WORDS).toList()
        val joined = words.joinToString("-")
        return joined.take(SLUG_MAX_CHARS).trim('-').ifEmpty { "note" }
    }

    /** For example `2026-12-25_1407_quick_first-words.md`, in the time zone the note was made in. */
    fun fileName(note: Note): String {
        val summary = note.summary
        val local = Instant.ofEpochMilli(summary.createdAtMillis).atOffset(ZoneOffset.ofTotalSeconds(summary.utcOffsetSeconds))
        return "${local.format(fileDate)}_${summary.mode.id}_${slug(summary.title)}.md"
    }

    /** For example `notes-2026-12-25_1432.json`: one file per export, in the given offset. */
    fun jsonFileName(exportedAtMillis: Long, offsetSeconds: Int): String {
        val local = Instant.ofEpochMilli(exportedAtMillis).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds))
        return "notes-${local.format(fileDate)}.json"
    }

    /** [name], or the name with a number before the extension when [taken] already holds it. */
    fun freeName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        var n = 2
        while (numberedName(name, n) in taken) n++
        return numberedName(name, n)
    }

    /** [name] with [n] before the extension, for example `a-2.md`. */
    fun numberedName(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        val stem = if (dot < 0) name else name.substring(0, dot)
        val extension = if (dot < 0) "" else name.substring(dot)
        return "$stem-$n$extension"
    }

    /** Gives every note a different file name: a repeat gets a number before the extension. */
    fun fileNames(notes: List<Note>): List<String> {
        val used = HashSet<String>()
        return notes.map { note ->
            val base = fileName(note)
            var name = base
            var n = 2
            while (!used.add(name)) {
                name = base.removeSuffix(".md") + "-$n.md"
                n++
            }
            name
        }
    }

    fun clock(ms: Long, withHours: Boolean): String {
        val total = ms / 1000
        val seconds = total % 60
        val minutes = (total / 60) % 60
        val hours = total / 3600
        return if (withHours) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds) else "%02d:%02d".format(Locale.ROOT, total / 60, seconds)
    }

    private fun seconds(ms: Long): String = "%.1f".format(Locale.ROOT, ms / 1000.0)

    private val yamlPlain = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val yamlReserved = setOf("null", "true", "false", "yes", "no", "on", "off", "~")

    /** A YAML scalar: plain when that is safe, else in double quotes. */
    fun yamlScalar(value: String?): String {
        if (value == null) return "null"
        if (yamlPlain.matches(value) && value.lowercase() !in yamlReserved && value.toDoubleOrNull() == null) return value
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
    }

    fun markdown(note: Note): String {
        val summary = note.summary
        val speakers = note.segments.mapNotNull { it.speaker }.distinct()
        val withHours = summary.durationMs >= 3_600_000L
        val out = StringBuilder()
        out.append("---\n")
        out.append("id: ").append(yamlScalar(summary.id)).append('\n')
        out.append("created: ").append(yamlScalar(isoWithOffset(summary.createdAtMillis, summary.utcOffsetSeconds))).append('\n')
        out.append("mode: ").append(yamlScalar(summary.mode.id)).append('\n')
        out.append("language: ").append(yamlScalar(summary.language)).append('\n')
        out.append("duration_seconds: ").append(seconds(summary.durationMs)).append('\n')
        if (speakers.isEmpty()) {
            out.append("speakers: []\n")
        } else {
            out.append("speakers:\n")
            speakers.forEach { out.append("  - ").append(yamlScalar(it)).append('\n') }
        }
        if (summary.tags.isEmpty()) {
            out.append("tags: []\n")
        } else {
            out.append("tags:\n")
            summary.tags.forEach { out.append("  - ").append(yamlScalar(it)).append('\n') }
        }
        out.append("---\n")
        out.append('\n')
        for (segment in note.segments) {
            out.append("##### ").append(clock(segment.startMs, withHours))
            segment.speaker?.let { out.append(" \u00b7 ").append(oneLine(it)) }
            out.append('\n').append(oneLine(segment.text)).append("\n\n")
        }
        return out.toString()
    }

    private fun oneLine(text: String): String = text.replace(Regex("\\s*[\\r\\n]+\\s*"), " ").trim()

    fun jsonString(value: String): String {
        val out = StringBuilder("\"")
        for (c in value) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }

    private fun jsonNullable(value: String?): String = if (value == null) "null" else jsonString(value)

    private fun segmentJson(segment: Segment): String =
        "{\"index\":${segment.index},\"start_ms\":${segment.startMs},\"end_ms\":${segment.endMs}," +
            "\"speaker\":${jsonNullable(segment.speaker)}," +
            "\"text\":${jsonString(segment.text)}}"

    /** One JSON file for machines: every exported note with its paragraphs as segments and the name of its markdown file. */
    fun json(notes: List<Note>, fileNames: List<String>, exportedAtMillis: Long): String {
        require(notes.size == fileNames.size)
        val out = StringBuilder()
        out.append("{\n  \"format\": \"elegast-export\",\n  \"version\": 2,\n")
        out.append("  \"exported\": ").append(jsonString(isoWithOffset(exportedAtMillis, 0))).append(",\n")
        out.append("  \"notes\": [")
        notes.forEachIndexed { i, note ->
            val s = note.summary
            out.append(if (i == 0) "\n" else ",\n")
            out.append("    {\"id\":").append(jsonString(s.id))
            out.append(",\"file\":").append(jsonString(fileNames[i]))
            out.append(",\"created\":").append(jsonString(isoWithOffset(s.createdAtMillis, s.utcOffsetSeconds)))
            out.append(",\"mode\":").append(jsonString(s.mode.id))
            out.append(",\"language\":").append(jsonNullable(s.language))
            out.append(",\"duration_seconds\":").append(seconds(s.durationMs))
            out.append(",\"title\":").append(jsonString(s.title))
            out.append(",\"speakers\":[").append(note.segments.mapNotNull { it.speaker }.distinct().joinToString(",") { jsonString(it) }).append(']')
            out.append(",\"tags\":[").append(s.tags.joinToString(",") { jsonString(it) }).append(']')
            out.append(",\"segments\":[").append(note.segments.joinToString(",") { segmentJson(it) }).append("]}")
        }
        out.append(if (notes.isEmpty()) "]\n}\n" else "\n  ]\n}\n")
        return out.toString()
    }
}

/** A folder to export into: the system folder picker in the app, a plain folder in the tests. */
internal interface ExportFolder {
    /** The names of the files in the folder now, including the ones this export wrote. */
    fun names(): Set<String>

    /** The text of the file [name], or null when there is no such file. */
    fun read(name: String): String?

    /** Writes [text] to the file [name] and makes the file when it is missing. */
    fun write(name: String, mime: String, text: String)

    fun delete(name: String)
}

/**
 * Writes the markdown file of every note and one JSON file of the export into a folder. It never overwrites a file: a
 * file with the same name and other text, perhaps edited by the user, stays and the note gets a numbered name. A file
 * with the same text is left as it is. A write that fails is removed and reported, and so is a note without text yet.
 */
internal object ExportWriter {
    fun export(notes: List<Note>, folder: ExportFolder, nowMillis: Long, offsetSeconds: Int): ExportResult {
        val errors = ArrayList<String>()
        var written = 0
        var notesWritten = 0

        fun write(name: String, mime: String, text: String): Boolean = try {
            folder.write(name, mime, text)
            true
        } catch (e: Exception) {
            errors.add("$name: ${e.message ?: e.javaClass.simpleName}")
            // The name was free before, so whatever is there now is the half written file.
            runCatching { folder.delete(name) }
            false
        }

        val planned = Export.fileNames(notes)
        val unclaimed = planned.toHashSet()
        val names = notes.mapIndexed { i, note ->
            val text = Export.markdown(note)
            unclaimed.remove(planned[i])
            val taken = folder.names()
            var n = 1
            var name = planned[i]
            while (name in unclaimed || (name in taken && folder.read(name) != text)) name = Export.numberedName(planned[i], ++n)
            if (name in taken || write(name, "text/markdown", text)) {
                written++
                notesWritten++
                if (note.summary.status != NoteStatus.DONE) errors.add("$name: the note is not transcribed yet, so the file has no text")
            }
            name
        }
        if (notes.isNotEmpty()) {
            val jsonName = Export.freeName(Export.jsonFileName(nowMillis, offsetSeconds), folder.names())
            if (write(jsonName, "application/json", Export.json(notes, names, nowMillis))) written++
        }
        return ExportResult(notesWritten, written, errors)
    }
}
