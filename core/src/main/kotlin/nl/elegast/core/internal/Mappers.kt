package nl.elegast.core.internal

import nl.elegast.core.Note
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.Segment

/** The value of [NoteStatus] in the database. */
internal val NoteStatus.id: String get() = name.lowercase()

/** The main labels of the tags per note, each list sorted the way the tag list is. */
internal fun List<NoteLabel>.byNote(): Map<String, List<String>> = groupBy({ it.noteId }, { it.label }).mapValues { (_, labels) -> labels.sortedBy { Tags.fold(it) } }

internal fun NoteEntity.toSummary(tags: List<String>?) = NoteSummary(
    id = id,
    title = title,
    createdAtMillis = createdAt,
    utcOffsetSeconds = utcOffsetSeconds,
    durationMs = durationMs,
    mode = NoteMode.fromId(mode),
    language = language,
    status = NoteStatus.entries.firstOrNull { it.id == status } ?: NoteStatus.FAILED,
    error = error,
    audioRemoved = audioRemoved,
    tags = tags.orEmpty(),
)

internal fun NoteEntity.toNote(segments: List<SegmentEntity>, tags: List<String>?) = Note(
    summary = toSummary(tags),
    audioPath = audioPath,
    segments = segments.map { Segment(it.index, it.startMs, it.endMs, it.speaker, it.text) },
)
