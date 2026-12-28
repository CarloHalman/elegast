package nl.elegast.core.internal

import nl.elegast.core.Note
import nl.elegast.core.NoteMode
import nl.elegast.core.NotePart
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.Segment

/** The value of [NoteStatus] in the database. */
internal val NoteStatus.id: String get() = name.lowercase()

/** The English title that notes without words were once stored with. It reads as no title, like an empty one. */
internal const val OLD_NO_SPEECH_TITLE = "(no speech)"

internal fun NoteEntity.toSummary(partsDurationMs: Long = 0) = NoteSummary(
    id = id,
    title = if (title == OLD_NO_SPEECH_TITLE) "" else title,
    createdAtMillis = createdAt,
    utcOffsetSeconds = utcOffsetSeconds,
    durationMs = durationMs,
    mode = NoteMode.fromId(mode),
    language = language,
    status = NoteStatus.entries.firstOrNull { it.id == status } ?: NoteStatus.FAILED,
    error = Failures.rawOfStored(error),
    audioRemoved = audioRemoved,
    audioPath = audioPath,
    errorReason = Failures.reasonOfStored(error),
    errorCount = Failures.countOfStored(error),
    totalDurationMs = durationMs + partsDurationMs,
)

internal fun NoteEntity.toNote(segments: List<SegmentEntity>, parts: List<NoteEntity> = emptyList()) = Note(
    summary = toSummary(parts.sumOf { it.durationMs }),
    segments = segments.zip(WordTimes.lines(segments)) { it, lines -> Segment(it.index, it.startMs, it.endMs, it.speaker, it.text, lines) },
    parts = parts.map { NotePart(it.id, it.toSummary().status, Failures.rawOfStored(it.error), it.durationMs, it.audioPath, Failures.reasonOfStored(it.error), Failures.countOfStored(it.error)) },
)
