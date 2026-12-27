package nl.elegast.core.internal

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DeleteTable
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import nl.elegast.core.NoteStatus

@Entity(tableName = "notes", indices = [Index("created_at")])
internal data class NoteEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "utc_offset_seconds") val utcOffsetSeconds: Int,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    val mode: String,
    val language: String?,
    val title: String,
    @ColumnInfo(name = "audio_path") val audioPath: String?,
    @ColumnInfo(name = "pcm_path") val pcmPath: String?,
    val status: String,
    val error: String?,
    @ColumnInfo(name = "audio_removed", defaultValue = "0") val audioRemoved: Boolean = false,
    /** Transcriptions started since the last success or retry. One that is still running at start was cut off. */
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    /** True once the text was rewritten by hand. A transcription that finishes later keeps that text. */
    @ColumnInfo(name = "text_edited", defaultValue = "0") val textEdited: Boolean = false,
    /**
     * The note this row is a later recording of, or null for a note of its own. Such a part is no note in the list: its
     * text goes to the end of that note once read, and its audio stays its own file. See [NoteDao.appendTranscript].
     * It has no index on purpose: a new index makes the automatic migration rebuild the notes table, and dropping the old
     * table takes the text and tags with it through their foreign keys. Notes are few, so a scan is cheap.
     */
    @ColumnInfo(name = "append_to", defaultValue = "NULL") val appendTo: String? = null,
)

@Entity(
    tableName = "segments",
    foreignKeys = [ForeignKey(NoteEntity::class, ["id"], ["note_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("note_id", "idx")],
)
internal data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "idx") val index: Int,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "end_ms") val endMs: Long,
    val speaker: String?,
    @ColumnInfo(name = "paragraph_break") val paragraphBreak: Boolean,
    val text: String,
)

/**
 * A kept audio file, whether its note has text and whether it was rewritten by hand, for the audio limits. Listed in
 * recording order. An added part ([NoteEntity.appendTo]) counts as its [owner] note: the time, text and hand edit are
 * the owner's, and the status is the owner's once the part itself is done.
 */
internal data class KeptAudio(
    val id: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "audio_path") val audioPath: String,
    val status: String,
    @ColumnInfo(name = "has_text") val hasText: Boolean,
    @ColumnInfo(name = "text_edited") val textEdited: Boolean,
    val owner: String = id,
)

/**
 * A note of its own for the note limits, listed in recording order, with what its size is made of (see [NoteSize]). Its
 * added parts count with it: their rows, and the end of the newest recording.
 */
internal data class StoredNoteRow(
    val id: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val status: String,
    /** When the newest recording of the note or of a part added to it ended. */
    @ColumnInfo(name = "last_end") val lastEnd: Long,
    /** Added parts that are not done: being recorded, waiting, being read or failed. */
    @ColumnInfo(name = "open_parts") val openParts: Int,
    /** The note row and the rows of its parts. */
    @ColumnInfo(name = "row_count") val rowCount: Int,
    /** The title, paragraph texts and speaker names in UTF-8 bytes. */
    @ColumnInfo(name = "text_bytes") val textBytes: Long,
    val paragraphs: Int,
    val tags: Int,
)

@Fts4(contentEntity = SegmentEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "segments_fts")
internal data class SegmentFts(val text: String)

@Entity(tableName = "tags")
internal data class TagEntity(
    @PrimaryKey val id: String,
    val label: String,
    val about: String,
)

/** Every label and alias of a tag, with the folded form that must be unique over all tags. */
@Entity(
    tableName = "tag_aliases",
    foreignKeys = [ForeignKey(TagEntity::class, ["id"], ["tag_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("tag_id")],
)
internal data class TagAliasEntity(
    @PrimaryKey @ColumnInfo(name = "alias_fold") val aliasFold: String,
    val alias: String,
    @ColumnInfo(name = "tag_id") val tagId: String,
)

@Entity(
    tableName = "note_tags",
    primaryKeys = ["note_id", "tag_id"],
    foreignKeys = [
        ForeignKey(NoteEntity::class, ["id"], ["note_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(TagEntity::class, ["id"], ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tag_id")],
)
internal data class NoteTagEntity(
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "tag_id") val tagId: String,
)

internal data class NoteLabel(val noteId: String, val label: String)

internal data class TagCount(val tagId: String, val count: Int)

/** The notes of their own with their parts and sizes, for the note limits. See [StoredNoteRow]. */
internal const val STORED_NOTES =
    "SELECT n.id AS id, n.created_at AS created_at, n.status AS status, " +
        "MAX(n.created_at + n.duration_ms, COALESCE((SELECT MAX(p.created_at + p.duration_ms) FROM notes p WHERE p.append_to = n.id), 0)) AS last_end, " +
        "(SELECT COUNT(*) FROM notes p WHERE p.append_to = n.id AND p.status != 'done') AS open_parts, " +
        "1 + (SELECT COUNT(*) FROM notes p WHERE p.append_to = n.id) AS row_count, " +
        "LENGTH(CAST(n.title AS BLOB)) + COALESCE((SELECT SUM(LENGTH(CAST(s.text AS BLOB)) + COALESCE(LENGTH(CAST(s.speaker AS BLOB)), 0)) FROM segments s WHERE s.note_id = n.id), 0) AS text_bytes, " +
        "(SELECT COUNT(*) FROM segments s WHERE s.note_id = n.id) AS paragraphs, " +
        "(SELECT COUNT(*) FROM note_tags t WHERE t.note_id = n.id) AS tags " +
        "FROM notes n WHERE n.append_to IS NULL ORDER BY n.rowid"

@Dao
internal interface NoteDao {
    @RawQuery(observedEntities = [NoteEntity::class, SegmentEntity::class, NoteTagEntity::class])
    fun observeNotes(query: SupportSQLiteQuery): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE id = :id")
    fun observeNote(id: String): Flow<NoteEntity?>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNote(id: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE id IN (:ids) ORDER BY created_at DESC")
    suspend fun getNotes(ids: List<String>): List<NoteEntity>

    @Query("SELECT * FROM notes ORDER BY created_at DESC")
    suspend fun getAllNotes(): List<NoteEntity>

    /**
     * The oldest waiting note that may be read now. An added part waits while its note is there and not done, such as
     * when a power loss undid the note's done write: its text must come after the note's own, and the note's transcript
     * save would replace it. A part whose note failed is marked failed with it first ([failPartsOfFailedNotes]).
     */
    @Query("SELECT * FROM notes n WHERE n.status = 'pending' AND NOT EXISTS (SELECT 1 FROM notes o WHERE o.id = n.append_to AND o.status != 'done') ORDER BY n.created_at ASC LIMIT 1")
    suspend fun nextToRead(): NoteEntity?

    @Query("SELECT * FROM notes WHERE status IN (:statuses)")
    suspend fun withStatus(statuses: List<String>): List<NoteEntity>

    /** Zero when the note is gone or no longer pending. */
    @Query("UPDATE notes SET status = 'transcribing', error = NULL, attempts = attempts + 1 WHERE id = :id AND status = 'pending'")
    suspend fun startTranscribing(id: String): Int

    /** Puts a note that was being read back in the queue without counting the attempt: it was stopped, not cut off. */
    @Query("UPDATE notes SET status = 'pending', error = NULL, attempts = MAX(attempts - 1, 0) WHERE id = :id AND status = 'transcribing'")
    suspend fun requeue(id: String): Int

    /** Zero when the note is gone or not failed. */
    @Query("UPDATE notes SET status = 'pending', error = NULL, attempts = 0 WHERE id = :id AND status = 'failed'")
    suspend fun retryFailed(id: String): Int

    /** Puts back the failed rows that belong with [id]: its added parts, and the note it is a part of. */
    @Query("UPDATE notes SET status = 'pending', error = NULL, attempts = 0 WHERE status = 'failed' AND (append_to = :id OR id = (SELECT append_to FROM notes WHERE id = :id))")
    suspend fun retryFailedRelatives(id: String): Int

    /**
     * Puts failed note [id] back in the queue with what belongs with it, one transaction: a retried note takes its failed
     * parts along, and a retried part its failed note, as a part is read only after its note. Zero when [id] is gone or
     * not failed.
     */
    @Transaction
    suspend fun retryWithRelatives(id: String): Int {
        val retried = retryFailed(id)
        if (retried > 0) retryFailedRelatives(id)
        return retried
    }

    /**
     * Marks failed, with the error of their note, the added parts that wait for a note that failed: nothing reads them
     * until the note is retried, so they show as failed with it instead of waiting unseen. Their audio stays.
     */
    @Query("UPDATE notes SET status = 'failed', error = (SELECT o.error FROM notes o WHERE o.id = notes.append_to) WHERE status = 'pending' AND append_to IN (SELECT id FROM notes WHERE status = 'failed')")
    suspend fun failPartsOfFailedNotes(): Int

    /** A part that waits for its note to be done does not count: it is not read until then. */
    @Query("SELECT COUNT(*) FROM notes n WHERE n.status IN ('pending', 'transcribing') AND NOT EXISTS (SELECT 1 FROM notes o WHERE o.id = n.append_to AND o.status != 'done')")
    fun observeQueueSize(): Flow<Int>

    @Query("SELECT * FROM segments WHERE note_id = :noteId ORDER BY idx")
    fun observeSegments(noteId: String): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE note_id = :noteId ORDER BY idx")
    suspend fun getSegments(noteId: String): List<SegmentEntity>

    @Insert
    suspend fun insertNote(note: NoteEntity)

    @Insert
    suspend fun insertSegments(segments: List<SegmentEntity>)

    @Query("UPDATE notes SET status = :status, error = :error WHERE id = :id")
    suspend fun setStatus(id: String, status: String, error: String?)

    @Query("UPDATE notes SET duration_ms = :durationMs, status = :status WHERE id = :id")
    suspend fun finishRecording(id: String, durationMs: Long, status: String)

    @Query("UPDATE notes SET duration_ms = :durationMs WHERE id = :id")
    suspend fun setDuration(id: String, durationMs: Long)

    /** Zero when the note is gone. */
    @Query("UPDATE notes SET audio_path = :audioPath WHERE id = :id")
    suspend fun setAudioPath(id: String, audioPath: String?): Int

    @Query(
        "SELECT n.id AS id, COALESCE(o.id, n.id) AS owner, COALESCE(o.created_at, n.created_at) AS created_at, n.audio_path AS audio_path, " +
            "CASE WHEN n.status = 'done' THEN COALESCE(o.status, n.status) ELSE n.status END AS status, " +
            "COALESCE(o.text_edited, n.text_edited) AS text_edited, " +
            "EXISTS (SELECT 1 FROM segments WHERE segments.note_id = COALESCE(o.id, n.id) AND segments.text <> '') AS has_text " +
            "FROM notes n LEFT JOIN notes o ON o.id = n.append_to WHERE n.audio_path IS NOT NULL ORDER BY n.rowid",
    )
    suspend fun keptAudio(): List<KeptAudio>

    @Query(STORED_NOTES)
    suspend fun storedNotes(): List<StoredNoteRow>

    @Query(STORED_NOTES)
    fun observeStoredNotes(): Flow<List<StoredNoteRow>>

    @Query("SELECT DISTINCT language FROM notes WHERE language IS NOT NULL ORDER BY language")
    fun observeLanguages(): Flow<List<String>>

    @Query("SELECT audio_path FROM notes WHERE audio_path IS NOT NULL")
    fun observeAudioPaths(): Flow<List<String>>

    @Query("UPDATE notes SET audio_path = NULL, audio_removed = 1 WHERE id = :id")
    suspend fun markAudioRemoved(id: String)

    @Query("UPDATE notes SET pcm_path = NULL WHERE id = :id")
    suspend fun clearPcmPath(id: String)

    /** Zero when the note is gone. */
    @Query("UPDATE notes SET language = :language, title = :title, status = 'done', error = NULL, attempts = 0 WHERE id = :id")
    suspend fun markDone(id: String, language: String?, title: String): Int

    /** Keeps the text a hand edit left: only the state changes. Zero when the note is gone. */
    @Query("UPDATE notes SET status = 'done', error = NULL, attempts = 0 WHERE id = :id")
    suspend fun markDoneKeepingText(id: String): Int

    @Query("UPDATE segments SET text = :text WHERE note_id = :noteId AND idx = :idx")
    suspend fun setSegmentText(noteId: String, idx: Int, text: String): Int

    @Query("DELETE FROM segments WHERE note_id = :noteId AND idx = :idx")
    suspend fun deleteSegment(noteId: String, idx: Int): Int

    @Query("UPDATE notes SET title = :title, text_edited = 1 WHERE id = :id")
    suspend fun markEdited(id: String, title: String): Int

    @Query("DELETE FROM segments WHERE note_id = :id")
    suspend fun deleteSegments(id: String)

    @Query("DELETE FROM segments WHERE note_id IN (:ids)")
    suspend fun deleteSegmentsOf(ids: List<String>)

    @Query("DELETE FROM notes WHERE id IN (:ids)")
    suspend fun deleteNotesOnly(ids: List<String>)

    @Transaction
    suspend fun deleteNotes(ids: List<String>) {
        deleteSegmentsOf(ids)
        deleteNotesOnly(ids)
    }

    // Recordings added to a note.

    @Query("SELECT * FROM notes WHERE append_to = :id ORDER BY created_at, rowid")
    fun observeParts(id: String): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE append_to = :id ORDER BY created_at, rowid")
    suspend fun getParts(id: String): List<NoteEntity>

    @Query("SELECT id FROM notes WHERE append_to IN (:ids)")
    suspend fun partIds(ids: List<String>): List<String>

    /** Every note of its own, without the added parts, newest first. */
    @Query("SELECT * FROM notes WHERE append_to IS NULL ORDER BY created_at DESC")
    suspend fun getMainNotes(): List<NoteEntity>

    @Query("UPDATE notes SET append_to = :appendTo WHERE id = :id")
    suspend fun setAppendTo(id: String, appendTo: String?): Int

    @Query("UPDATE notes SET language = :language WHERE id = :id AND language IS NULL")
    suspend fun setLanguageIfUnknown(id: String, language: String)

    @Query("UPDATE notes SET title = :title WHERE id = :id")
    suspend fun setTitle(id: String, title: String)

    /**
     * Adds the text of part [partId] to the end of its note [NoteEntity.appendTo], one transaction. The paragraphs come
     * after the note's own ones, a hand edit included, in the order the parts were recorded, also when an earlier part is
     * read later, such as after a retry (see [partFirstIndex]). Their times count on from the end of the note and its
     * earlier parts, so they match the audio played in order. Earlier text, its title and a hand edit stay as they are:
     * only a note without text gets its title from the new words. The part is marked done without text of its own. A part
     * whose note was deleted meanwhile becomes a note of its own with this text, so no words are lost. False, with
     * nothing changed, when the part itself is gone, or when its note is not done: then the part goes back to wait.
     */
    @Transaction
    suspend fun appendTranscript(partId: String, language: String?, segments: List<SegmentEntity>): Boolean {
        val part = getNote(partId) ?: return false
        val parent = part.appendTo?.let { getNote(it) }
        if (parent == null) {
            setAppendTo(partId, null)
            return saveTranscript(partId, language, noteTitle(segments.map { it.text }), segments.map { it.copy(noteId = partId) })
        }
        if (parent.status != NoteStatus.DONE.id || markDone(partId, null, "") == 0) return false
        val earlier = getSegments(parent.id)
        val parts = getParts(parent.id)
        val first = partFirstIndex(earlier.map { it.index }, parts.indexOfFirst { it.id == partId } + 1, segments.size)
        val offset = parent.durationMs + parts.takeWhile { it.id != partId }.sumOf { it.durationMs }
        insertSegments(
            segments.mapIndexed { i, s -> s.copy(id = 0, noteId = parent.id, index = first + i, startMs = s.startMs + offset, endMs = s.endMs + offset, speaker = null) },
        )
        if (language != null) setLanguageIfUnknown(parent.id, language)
        if (!parent.textEdited && earlier.none { it.text.isNotBlank() } && segments.isNotEmpty()) setTitle(parent.id, noteTitle(segments.map { it.text }))
        return true
    }

    @Query("SELECT * FROM notes WHERE pcm_path IS NOT NULL AND audio_path IS NULL AND status != 'recording'")
    suspend fun needingEncoding(): List<NoteEntity>

    /**
     * Saves nothing and gives false when the note was deleted while it was read. One transaction, as the delete is, so
     * the two never mix: either the delete comes later and removes the text, or the note is gone and no text is saved.
     */
    @Transaction
    suspend fun saveTranscript(id: String, language: String?, title: String, segments: List<SegmentEntity>): Boolean {
        // A hand edit wins: the new reading leaves the text, the title and the language as the user has them.
        if (getNote(id)?.textEdited == true) return markDoneKeepingText(id) > 0
        if (markDone(id, language, title) == 0) return false
        deleteSegments(id)
        insertSegments(segments)
        return true
    }

    /**
     * Stores a hand edit of paragraphs, one transaction so a failed step leaves the old text. False, with nothing changed,
     * when the note is gone or not done, or an index names no paragraph. A blank text removes its paragraph. The title
     * is made again from the new text, and the note is marked so that no transcription replaces it.
     */
    @Transaction
    suspend fun saveEdit(id: String, texts: Map<Int, String>): Boolean {
        val note = getNote(id) ?: return false
        if (note.status != "done") return false
        val have = getSegments(id).map { it.index }.toSet()
        if (!have.containsAll(texts.keys)) return false
        for ((idx, text) in texts) {
            if (text.isBlank()) deleteSegment(id, idx) else setSegmentText(id, idx, text.trim())
        }
        return markEdited(id, noteTitle(getSegments(id).map { it.text })) > 0
    }
}

/**
 * The paragraphs of an added part are numbered from a block of their own, part [position] (1 for the first part) from
 * `position * PART_INDEX_BLOCK`, so a part read late, such as after a retry, still sorts before the parts recorded after
 * it, and no paragraph that is there already changes its number: a hand edit in progress keeps pointing at its paragraph.
 * A block that already holds paragraphs, as when recovery brought back a part between two others, continues after them.
 * Should the block not fit, the paragraphs go after the last one, so they are never lost or doubled.
 */
internal fun partFirstIndex(taken: List<Int>, position: Int, count: Int): Int {
    val last = taken.maxOrNull() ?: -1
    val blockStart = position.toLong() * PART_INDEX_BLOCK
    if (position < 1 || blockStart + 2L * PART_INDEX_BLOCK > Int.MAX_VALUE) return last + 1
    val blockEnd = blockStart + PART_INDEX_BLOCK
    val first = (taken.filter { it in blockStart until blockEnd }.maxOrNull()?.let { it + 1L } ?: blockStart)
    val end = first + count
    return if (end > blockEnd || taken.any { it in first until end }) last + 1 else first.toInt()
}

/** The paragraph numbers each added part has, see [partFirstIndex]. A part never gets near this many paragraphs. */
internal const val PART_INDEX_BLOCK = 1 shl 16

/** The tag queries run on the calling thread, inside a transaction where they change data. */
@Dao
internal interface TagDao {
    @Query("SELECT * FROM tags")
    fun allTags(): List<TagEntity>

    @Query("SELECT * FROM tags")
    fun observeTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tag_aliases")
    fun observeAliases(): Flow<List<TagAliasEntity>>

    @Query("SELECT tag_id AS tagId, COUNT(*) AS count FROM note_tags GROUP BY tag_id")
    fun observeCounts(): Flow<List<TagCount>>

    @Query("SELECT note_tags.note_id AS noteId, tags.label AS label FROM note_tags JOIN tags ON tags.id = note_tags.tag_id")
    fun observeNoteLabels(): Flow<List<NoteLabel>>

    @Query("SELECT note_tags.note_id AS noteId, tags.label AS label FROM note_tags JOIN tags ON tags.id = note_tags.tag_id")
    fun allNoteLabels(): List<NoteLabel>

    @Query("SELECT * FROM tags WHERE id = :id")
    fun tag(id: String): TagEntity?

    @Query("SELECT tag_id FROM tag_aliases WHERE alias_fold = :fold")
    fun aliasOwner(fold: String): String?

    @Query("SELECT alias FROM tag_aliases WHERE tag_id = :id")
    fun aliases(id: String): List<String>

    @Insert
    fun insertTag(tag: TagEntity)

    @Insert
    fun insertAlias(alias: TagAliasEntity)

    @Query("DELETE FROM tag_aliases WHERE tag_id = :id AND alias_fold = :fold")
    fun deleteAlias(id: String, fold: String)

    @Query("UPDATE tags SET label = :label WHERE id = :id")
    fun updateLabel(id: String, label: String)

    @Query("UPDATE tags SET about = :about WHERE id = :id")
    fun updateAbout(id: String, about: String)

    @Query("INSERT OR IGNORE INTO note_tags (note_id, tag_id) VALUES (:noteId, :tagId)")
    fun addNoteTag(noteId: String, tagId: String)

    @Query("DELETE FROM tags WHERE id = :id")
    fun deleteTag(id: String)
}

@DeleteTable(tableName = "tag_links")
internal class DropTagLinks : AutoMigrationSpec

@Database(
    entities = [
        NoteEntity::class, SegmentEntity::class, SegmentFts::class,
        TagEntity::class, TagAliasEntity::class, NoteTagEntity::class,
    ],
    version = 6,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = DropTagLinks::class),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
    ],
)
internal abstract class ElegastDb : RoomDatabase() {
    abstract fun notes(): NoteDao

    abstract fun tags(): TagDao

    /** Merges the search index, so the words of deleted notes do not stay in its older parts. */
    fun optimizeSearch() = openHelper.writableDatabase.execSQL("INSERT INTO segments_fts(segments_fts) VALUES('optimize')")

    /**
     * Set on the write connection. secure_delete overwrites deleted text in the database file instead of only marking
     * its space free. synchronous FULL makes a commit reach the storage before it returns: Android opens a WAL database
     * with NORMAL, and then a power loss can undo a saved transcript after its raw recording was already deleted.
     */
    object WriteSettings : Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            db.query("PRAGMA secure_delete = ON").close()
            db.query("PRAGMA synchronous = FULL").close()
        }
    }
}
