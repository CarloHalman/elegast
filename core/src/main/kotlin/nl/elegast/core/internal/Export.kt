package nl.elegast.core.internal

import java.io.File
import java.text.Normalizer
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import nl.elegast.core.Note
import nl.elegast.core.NoteStatus
import nl.elegast.core.Segment

internal object Export {
    private const val SLUG_MAX_CHARS = 40
    private const val SLUG_MAX_WORDS = 6
    private val fileDate = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")
    private val isoFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    /** The local date and time of [millis] at a UTC offset of [offsetSeconds]. */
    fun local(millis: Long, offsetSeconds: Int): OffsetDateTime = Instant.ofEpochMilli(millis).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds))

    fun isoWithOffset(millis: Long, offsetSeconds: Int): String = local(millis, offsetSeconds).format(isoFormat)

    /** Letters that have no accent to strip and would otherwise vanish from a file name. */
    private val plainLetters = mapOf(
        '\u00df' to "ss", '\u00e6' to "ae", '\u0153' to "oe", '\u00f8' to "o", '\u0142' to "l",
        '\u0111' to "d", '\u00f0' to "d", '\u00fe' to "th", '\u0131' to "i",
    )

    fun slug(title: String): String {
        val unaccented = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        val plain = buildString { for (c in unaccented) append(plainLetters[c] ?: c) }
        val words = Regex("[a-z0-9]+").findAll(plain).map { it.value }.take(SLUG_MAX_WORDS).toList()
        val joined = words.joinToString("-")
        return joined.take(SLUG_MAX_CHARS).trim('-').ifEmpty { "note" }
    }

    /** For example `2026-12-25_1407_quick_first-words.md`, in the time zone the note was made in. */
    fun fileName(note: Note): String {
        val summary = note.summary
        return "${local(summary.createdAtMillis, summary.utcOffsetSeconds).format(fileDate)}_${summary.mode.id}_${slug(summary.title)}.md"
    }

    /** For example `notes-2026-12-25_1432.json`: one file per export, in the given offset. */
    fun jsonFileName(exportedAtMillis: Long, offsetSeconds: Int): String = "notes-${local(exportedAtMillis, offsetSeconds).format(fileDate)}.json"

    /** Gives every note a different file name: a repeat gets a number before the extension, for example `a-2.md`. */
    fun fileNames(notes: List<Note>): List<String> {
        val used = HashSet<String>()
        return notes.map { note ->
            val base = fileName(note).removeSuffix(".md")
            var name = "$base.md"
            var n = 2
            while (!used.add(name)) name = "$base-${n++}.md"
            name
        }
    }

    /**
     * The name of the audio file of a note in an export: the name of its markdown file with the extension of the audio
     * file. A recording added to the note later, its [part] 2 and up, gets `_part2` and so on: no markdown name has an
     * underscore in its last part, so it never meets the audio of another note.
     */
    fun audioName(markdownName: String, audio: File, part: Int = 1): String =
        markdownName.removeSuffix(".md") + (if (part > 1) "_part$part" else "") + "." + audio.extension.lowercase().ifEmpty { "audio" }

    fun clock(ms: Long, withHours: Boolean): String {
        val total = ms / 1000
        val seconds = total % 60
        val minutes = (total / 60) % 60
        val hours = total / 3600
        return if (withHours) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds) else "%02d:%02d".format(Locale.ROOT, total / 60, seconds)
    }

    private fun seconds(ms: Long): String = "%.1f".format(Locale.ROOT, ms / 1000.0)

    private val yamlPlain = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val yamlReserved = setOf("null", "true", "false", "yes", "no", "y", "n", "on", "off", "~")

    /** What a YAML reader takes for a number or a date: decimal, hex, octal and binary numbers, and `2026-12-25`. */
    private val yamlNumberOrDate = Regex("[0-9][0-9_]*(\\.[0-9_]*)?([eE][-+]?[0-9]+)?|0[xX][0-9a-fA-F_]+|0[oO][0-7_]+|0[bB][01_]+|[0-9]{4}-[0-9]{1,2}-[0-9]{1,2}")

    /** A YAML scalar: plain when that is safe, else in double quotes. */
    fun yamlScalar(value: String?): String {
        if (value == null) return "null"
        if (yamlPlain.matches(value) && value.lowercase() !in yamlReserved && !yamlNumberOrDate.matches(value) && value.toDoubleOrNull() == null) return value
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
    }

    /**
     * The markdown of [note]. [audioFile] is the name of its audio file in the same export, null when there is none, and
     * [addedAudio] the files of the recordings added to it later, in order, listed as `audio_added` when there are any.
     */
    fun markdown(note: Note, audioFile: String? = null, addedAudio: List<String> = emptyList()): String {
        val summary = note.summary
        val speakers = note.segments.mapNotNull { it.speaker }.distinct()
        val withHours = note.totalDurationMs >= 3_600_000L
        val out = StringBuilder()
        out.append("---\n")
        out.append("id: ").append(yamlScalar(summary.id)).append('\n')
        out.append("created: ").append(yamlScalar(isoWithOffset(summary.createdAtMillis, summary.utcOffsetSeconds))).append('\n')
        out.append("mode: ").append(yamlScalar(summary.mode.id)).append('\n')
        out.append("status: ").append(yamlScalar(summary.status.id)).append('\n')
        out.append("language: ").append(yamlScalar(summary.language)).append('\n')
        out.append("duration_seconds: ").append(seconds(note.totalDurationMs)).append('\n')
        audioFile?.let { out.append("audio: ").append(yamlScalar(it)).append('\n') }
        if (addedAudio.isNotEmpty()) yamlList(out, "audio_added", addedAudio)
        yamlList(out, "speakers", speakers)
        yamlList(out, "tags", summary.tags)
        out.append("---\n")
        out.append('\n')
        untranscribedLine(summary.status)?.let { out.append(it).append("\n\n") }
        for (segment in note.segments) {
            out.append("##### ").append(clock(segment.startMs, withHours))
            segment.speaker?.let { out.append(" \u00b7 ").append(oneLine(it)) }
            out.append('\n').append(oneLine(segment.text)).append("\n\n")
        }
        return out.toString()
    }

    /** The line that stands in the body of a note that has no finished transcript, or null for a finished one. */
    fun untranscribedLine(status: NoteStatus): String? = when (status) {
        NoteStatus.DONE -> null
        NoteStatus.FAILED -> "Transcription failed"
        NoteStatus.RECORDING, NoteStatus.PENDING, NoteStatus.TRANSCRIBING -> "Not transcribed yet"
    }

    private fun yamlList(out: StringBuilder, key: String, values: List<String>) {
        if (values.isEmpty()) {
            out.append(key).append(": []\n")
        } else {
            out.append(key).append(":\n")
            values.forEach { out.append("  - ").append(yamlScalar(it)).append('\n') }
        }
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

    /**
     * One JSON file for machines: every exported note with its paragraphs as segments, the name of its markdown file and
     * the name of its audio file. A name is null when that file is not in the export. A note with recordings added later
     * also has `audio_added`, their files in order.
     */
    fun json(
        notes: List<Note>,
        fileNames: List<String?>,
        exportedAtMillis: Long,
        audioNames: List<String?> = notes.map { null },
        addedAudioNames: List<List<String>> = notes.map { emptyList() },
    ): String {
        require(notes.size == fileNames.size && notes.size == audioNames.size && notes.size == addedAudioNames.size)
        val out = StringBuilder()
        out.append("{\n  \"format\": \"elegast-export\",\n  \"version\": 2,\n")
        out.append("  \"exported\": ").append(jsonString(isoWithOffset(exportedAtMillis, 0))).append(",\n")
        out.append("  \"notes\": [")
        notes.forEachIndexed { i, note ->
            val s = note.summary
            out.append(if (i == 0) "\n" else ",\n")
            out.append("    {\"id\":").append(jsonString(s.id))
            out.append(",\"file\":").append(jsonNullable(fileNames[i]))
            out.append(",\"audio\":").append(jsonNullable(audioNames[i]))
            if (addedAudioNames[i].isNotEmpty()) out.append(",\"audio_added\":[").append(addedAudioNames[i].joinToString(",") { jsonString(it) }).append(']')
            out.append(",\"created\":").append(jsonString(isoWithOffset(s.createdAtMillis, s.utcOffsetSeconds)))
            out.append(",\"mode\":").append(jsonString(s.mode.id))
            out.append(",\"status\":").append(jsonString(s.status.id))
            out.append(",\"error\":").append(jsonNullable(s.error))
            out.append(",\"language\":").append(jsonNullable(s.language))
            out.append(",\"duration_seconds\":").append(seconds(note.totalDurationMs))
            out.append(",\"title\":").append(jsonString(s.title))
            out.append(",\"speakers\":[").append(note.segments.mapNotNull { it.speaker }.distinct().joinToString(",") { jsonString(it) }).append(']')
            out.append(",\"tags\":[").append(s.tags.joinToString(",") { jsonString(it) }).append(']')
            out.append(",\"segments\":[").append(note.segments.joinToString(",") { segmentJson(it) }).append("]}")
        }
        out.append(if (notes.isEmpty()) "]\n}\n" else "\n  ]\n}\n")
        return out.toString()
    }
}
