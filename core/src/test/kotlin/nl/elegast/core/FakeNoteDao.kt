package nl.elegast.core

import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import nl.elegast.core.internal.KeptAudio
import nl.elegast.core.internal.NoteDao
import nl.elegast.core.internal.NoteEntity
import nl.elegast.core.internal.PartsLength
import nl.elegast.core.internal.SegmentEntity
import nl.elegast.core.internal.StoredNoteRow

/** The note queries in memory, with the same meaning as the SQL in NoteDao. [copy] is the state a new process would find. */
internal class FakeNoteDao : NoteDao {
    val notes = LinkedHashMap<String, NoteEntity>()
    val segments = ArrayList<SegmentEntity>()

    fun copy(): FakeNoteDao = FakeNoteDao().also {
        it.notes.putAll(notes)
        it.segments.addAll(segments)
    }

    fun note(id: String): NoteEntity = notes.getValue(id)

    /** Refuses a list of ids too long for one query, as SQLite on Android 10 and 11 does. */
    private fun checkIds(ids: List<String>): List<String> {
        if (ids.size > 999) throw IllegalArgumentException("too many SQL variables")
        return ids
    }

    /** Room runs each call through withContext, so a change asked for in a cancelled coroutine throws before it is made. */
    private suspend fun update(id: String, change: (NoteEntity) -> NoteEntity): Int {
        currentCoroutineContext().ensureActive()
        val note = notes[id] ?: return 0
        notes[id] = change(note)
        return 1
    }

    override fun observeNotes(query: SupportSQLiteQuery): Flow<List<NoteEntity>> = throw UnsupportedOperationException()

    override fun observeNote(id: String): Flow<NoteEntity?> = throw UnsupportedOperationException()

    override suspend fun getNote(id: String): NoteEntity? = notes[id]

    override suspend fun getNotesIn(ids: List<String>): List<NoteEntity> = notes.values.filter { it.id in checkIds(ids) }

    override suspend fun getAllNotes(): List<NoteEntity> = notes.values.sortedByDescending { it.createdAt }

    /** An added part waits while its note is there and not done. */
    private fun waitsForItsNote(n: NoteEntity): Boolean = n.appendTo?.let { notes[it] }?.let { it.status != "done" } ?: false

    override suspend fun nextToRead(): NoteEntity? = notes.values.filter { it.status == "pending" && !waitsForItsNote(it) }.minByOrNull { it.createdAt }

    override suspend fun withStatus(statuses: List<String>): List<NoteEntity> = notes.values.filter { it.status in statuses }

    override suspend fun startTranscribing(id: String): Int =
        if (notes[id]?.status == "pending") update(id) { it.copy(status = "transcribing", error = null, attempts = it.attempts + 1) } else 0

    override suspend fun requeue(id: String): Int =
        if (notes[id]?.status == "transcribing") update(id) { it.copy(status = "pending", error = null, attempts = maxOf(it.attempts - 1, 0)) } else 0

    override suspend fun retryFailed(id: String): Int =
        if (notes[id]?.status == "failed") update(id) { it.copy(status = "pending", error = null, attempts = 0) } else 0

    override suspend fun retryFailedRelatives(id: String): Int {
        val owner = notes[id]?.appendTo
        val ids = notes.values.filter { it.status == "failed" && (it.appendTo == id || it.id == owner) }.map { it.id }
        return ids.sumOf { update(it) { n -> n.copy(status = "pending", error = null, attempts = 0) } }
    }

    override suspend fun failPartsOfFailedNotes(): Int {
        val ids = notes.values.filter { n -> n.status == "pending" && n.appendTo?.let { notes[it] }?.status == "failed" }.map { it.id }
        return ids.sumOf { update(it) { n -> n.copy(status = "failed", error = notes[n.appendTo!!]?.error) } }
    }

    override fun observeQueueSize(): Flow<Int> = throw UnsupportedOperationException()

    override fun observeAudioPaths(): Flow<List<String>> = throw UnsupportedOperationException()

    override fun observeLanguages(): Flow<List<String>> = throw UnsupportedOperationException()

    override fun observePartsLengths(): Flow<List<PartsLength>> = throw UnsupportedOperationException()

    override fun observeSegments(noteId: String): Flow<List<SegmentEntity>> = throw UnsupportedOperationException()

    override suspend fun getSegments(noteId: String): List<SegmentEntity> = segments.filter { it.noteId == noteId }.sortedBy { it.index }

    override suspend fun insertNote(note: NoteEntity) {
        check(note.id !in notes) { "UNIQUE constraint failed: notes.id" }
        notes[note.id] = note
    }

    override suspend fun insertSegments(segments: List<SegmentEntity>) {
        for (segment in segments) check(segment.noteId in notes) { "FOREIGN KEY constraint failed" }
        this.segments.addAll(segments)
    }

    override suspend fun setStatus(id: String, status: String, error: String?) {
        update(id) { it.copy(status = status, error = error) }
    }

    override suspend fun finishRecording(id: String, durationMs: Long, status: String) {
        update(id) { it.copy(durationMs = durationMs, status = status) }
    }

    override suspend fun setDuration(id: String, durationMs: Long) {
        update(id) { it.copy(durationMs = durationMs) }
    }

    override suspend fun setAudioPath(id: String, audioPath: String?): Int = update(id) { it.copy(audioPath = audioPath) }

    /** In recording order, as the rows were inserted. An added part counts as its owner note, as in the SQL. */
    override suspend fun keptAudio(): List<KeptAudio> = notes.values.filter { it.audioPath != null }.map { n ->
        val o = n.appendTo?.let { notes[it] } ?: n
        val status = if (n.status == "done") o.status else n.status
        KeptAudio(n.id, o.createdAt, n.audioPath!!, status, segments.any { it.noteId == o.id && it.text.isNotEmpty() }, o.textEdited, maxOf(n.readAt, o.readAt), o.id)
    }

    /** In recording order, as the rows were inserted, with the same sums as the SQL. */
    override suspend fun storedNotes(): List<StoredNoteRow> = notes.values.filter { it.appendTo == null }.map { n ->
        val parts = notes.values.filter { it.appendTo == n.id }
        val paragraphs = segments.filter { it.noteId == n.id }
        StoredNoteRow(
            id = n.id,
            createdAt = n.createdAt,
            status = n.status,
            lastEnd = (parts + n).maxOf { it.createdAt + it.durationMs },
            lastRead = (parts + n).maxOf { it.readAt },
            openParts = parts.count { it.status != "done" },
            rowCount = 1 + parts.size,
            textBytes = n.title.toByteArray().size + paragraphs.sumOf { it.text.toByteArray().size + (it.speaker?.toByteArray()?.size ?: 0) }.toLong(),
            paragraphs = paragraphs.size,
        )
    }

    override fun observeStoredNotes(): Flow<List<StoredNoteRow>> = throw UnsupportedOperationException()

    override fun observeParts(id: String): Flow<List<NoteEntity>> = throw UnsupportedOperationException()

    override suspend fun getParts(id: String): List<NoteEntity> = notes.values.filter { it.appendTo == id }.sortedBy { it.createdAt }

    override suspend fun partIdsIn(ids: List<String>): List<String> = notes.values.filter { it.appendTo in checkIds(ids) }.map { it.id }

    override suspend fun getMainNotes(): List<NoteEntity> = getAllNotes().filter { it.appendTo == null }

    override suspend fun setAppendTo(id: String, appendTo: String?): Int = update(id) { it.copy(appendTo = appendTo) }

    override suspend fun setLanguageIfUnknown(id: String, language: String) {
        update(id) { if (it.language == null) it.copy(language = language) else it }
    }

    override suspend fun setTitle(id: String, title: String) {
        update(id) { it.copy(title = title) }
    }

    /** Like the Room transaction: nothing of it stays when a step fails. */
    override suspend fun appendTranscript(partId: String, language: String?, segments: List<SegmentEntity>, readAt: Long): Boolean {
        val notesBefore = LinkedHashMap(notes)
        val segmentsBefore = ArrayList(this.segments)
        try {
            return super.appendTranscript(partId, language, segments, readAt)
        } catch (e: Throwable) {
            notes.clear()
            notes.putAll(notesBefore)
            this.segments.clear()
            this.segments.addAll(segmentsBefore)
            throw e
        }
    }

    /** Runs right after a row loses its audio, to stand for a stop of the worker. */
    var afterAudioRemoved: () -> Unit = {}

    override suspend fun markAudioRemoved(id: String) {
        update(id) { it.copy(audioPath = null, audioRemoved = true) }
        afterAudioRemoved()
    }

    override suspend fun clearPcmPath(id: String) {
        update(id) { it.copy(pcmPath = null) }
    }

    override suspend fun markDone(id: String, language: String?, title: String, readAt: Long): Int =
        update(id) { it.copy(language = language, title = title, status = "done", error = null, attempts = 0, readAt = readAt) }

    override suspend fun markDoneKeepingText(id: String, readAt: Long): Int =
        update(id) { it.copy(status = "done", error = null, attempts = 0, readAt = readAt) }

    /** When set, writing the text of a paragraph fails with it, as a full storage does. */
    var failTextWrites: Throwable? = null

    override suspend fun setSegmentText(noteId: String, idx: Int, text: String): Int {
        failTextWrites?.let { throw it }
        val at = segments.indexOfFirst { it.noteId == noteId && it.index == idx }
        if (at < 0) return 0
        segments[at] = segments[at].copy(text = text)
        return 1
    }

    override suspend fun deleteSegment(noteId: String, idx: Int): Int = if (segments.removeAll { it.noteId == noteId && it.index == idx }) 1 else 0

    override suspend fun markEdited(id: String, title: String): Int = update(id) { it.copy(title = title, textEdited = true) }

    override suspend fun deleteSegments(id: String) {
        segments.removeAll { it.noteId == id }
    }

    override suspend fun deleteSegmentsOf(ids: List<String>) {
        segments.removeAll { it.noteId in checkIds(ids) }
    }

    /** Runs right after note rows are deleted, to stand for what happens next or for a kill. */
    var afterDeleteNotes: () -> Unit = {}

    override suspend fun deleteNotesOnly(ids: List<String>) {
        checkIds(ids).forEach { notes.remove(it) }
        afterDeleteNotes()
    }

    override suspend fun needingEncoding(): List<NoteEntity> =
        notes.values.filter { it.pcmPath != null && it.audioPath == null && it.status != "recording" }

    /** Like the Room transaction: nothing of it stays when a step fails. */
    override suspend fun saveEdit(id: String, texts: Map<Int, String>): Boolean {
        val notesBefore = LinkedHashMap(notes)
        val segmentsBefore = ArrayList(this.segments)
        try {
            return super.saveEdit(id, texts)
        } catch (e: Throwable) {
            notes.clear()
            notes.putAll(notesBefore)
            this.segments.clear()
            this.segments.addAll(segmentsBefore)
            throw e
        }
    }

    /** Like the Room transaction: nothing of it stays when a step fails. */
    override suspend fun saveTranscript(id: String, language: String?, title: String, segments: List<SegmentEntity>, readAt: Long): Boolean {
        val notesBefore = LinkedHashMap(notes)
        val segmentsBefore = ArrayList(this.segments)
        try {
            return super.saveTranscript(id, language, title, segments, readAt)
        } catch (e: Throwable) {
            notes.clear()
            notes.putAll(notesBefore)
            this.segments.clear()
            this.segments.addAll(segmentsBefore)
            throw e
        }
    }
}
