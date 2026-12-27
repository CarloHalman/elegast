package nl.elegast.core.internal

import nl.elegast.core.Note
import nl.elegast.core.NoteMode
import nl.elegast.core.NotePart
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.Segment

/** The value of [NoteStatus] in the database. */
internal val NoteStatus.id: String get() = name.lowercase()

/** The main labels of the tags per note, each list sorted the way the tag list is. */
internal fun List<NoteLabel>.byNote(): Map<String, List<String>> = groupBy({ it.noteId }, { it.label }).mapValues { (_, labels) -> labels.sortedBy { Tags.fold(it) } }

/** The English title that notes without words were once stored with. It reads as no title, like an empty one. */
internal const val OLD_NO_SPEECH_TITLE = "(no speech)"

internal fun NoteEntity.toSummary(tags: List<String>?) = NoteSummary(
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
    tags = tags.orEmpty(),
    audioPath = audioPath,
    errorReason = Failures.reasonOfStored(error),
    errorCount = Failures.countOfStored(error),
)

internal fun NoteEntity.toNote(segments: List<SegmentEntity>, tags: List<String>?, parts: List<NoteEntity> = emptyList()) = Note(
    summary = toSummary(tags),
    segments = segments.map { Segment(it.index, it.startMs, it.endMs, it.speaker, it.text) },
    parts = parts.map { NotePart(it.id, it.toSummary(null).status, Failures.rawOfStored(it.error), it.durationMs, it.audioPath, Failures.reasonOfStored(it.error), Failures.countOfStored(it.error)) },
)
