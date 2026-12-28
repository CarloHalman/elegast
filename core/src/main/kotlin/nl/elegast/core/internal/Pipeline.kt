package nl.elegast.core.internal

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import java.time.ZoneId
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import nl.elegast.core.FailureReason
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.ShareProblem

/** Encoding and decoding of the kept audio: the system codecs in the app, a fake in the tests. */
internal interface AudioCodec {
    /** Compresses a 16 kHz mono PCM file to Opus in an Ogg file. */
    fun encodeOpus(pcm: File, target: File)

    /** Wraps a PCM file in a WAV header. */
    fun writeWav(pcm: File, target: File)

    /** Turns a kept audio file back into a 16 kHz mono PCM file. */
    fun toPcm(audio: File, target: File)

    /** The playing time of an Opus file in milliseconds, or null when it is not a whole file. */
    fun opusMillis(audio: File): Long?
}

internal object SystemAudioCodec : AudioCodec {
    override fun encodeOpus(pcm: File, target: File) = OpusEncoder.encode(pcm, target)

    override fun writeWav(pcm: File, target: File) = AudioFiles.writeWav(pcm, target)

    override fun toPcm(audio: File, target: File) = AudioFiles.toPcm(audio, target)

    override fun opusMillis(audio: File): Long? = OggDuration.millis(audio)
}

/** Thrown by a reader when the note must wait, such as when the model went away: the note goes back to the queue. */
internal class TranscriptionStopped(message: String) : Exception(message)

/**
 * What happens to a note between the recorder and its finished transcript, and to its audio after that: recovery after
 * a restart, encoding, transcribing, audio retention and deleting. The engine holds the locks around these calls.
 */
internal class NotePipeline(
    private val dao: NoteDao,
    private val recordingsDir: File,
    private val cacheDir: File,
    private val codec: AudioCodec,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val freeBytes: () -> Long = { cacheDir.usableSpace },
    private val database: File? = null,
) {
    private val cacheCleared = AtomicBoolean(false)

    /** The folders of the exports that run now: a delete or the start clears only the others. */
    private val exportsRunning: MutableSet<File> = Collections.synchronizedSet(HashSet())

    fun pcmFile(id: String) = File(recordingsDir, "$id.pcm")

    /**
     * Makes the note row of a new recording, before the microphone starts, and returns the file to record into. A
     * meeting also gets a small `<id>.mode` file with its mode, so recovery can make a meeting a meeting again when
     * the row is lost with the last database writes. A recording added to note [appendTo] gets `<id>.append` with that
     * id for the same reason, so its words still go to that note.
     */
    suspend fun startNote(id: String, createdAt: Long, utcOffsetSeconds: Int, mode: NoteMode, appendTo: String? = null): File {
        val pcm = pcmFile(id)
        if (mode != NoteMode.NOTE) withContext(Dispatchers.IO) { writeMode(id, mode) }
        if (appendTo != null) withContext(Dispatchers.IO) { writeSidecar(appendFile(id), appendTo) }
        dao.insertNote(
            NoteEntity(
                id = id,
                createdAt = createdAt,
                utcOffsetSeconds = utcOffsetSeconds,
                durationMs = 0,
                mode = mode.id,
                language = null,
                title = "",
                audioPath = null,
                pcmPath = pcm.path,
                status = NoteStatus.RECORDING.id,
                error = null,
                appendTo = appendTo,
            ),
        )
        return pcm
    }

    /**
     * True when a recording may be added to note [id]: it is there, done and no added part itself. Called with the
     * recording lock held, before the part starts.
     */
    suspend fun canAppendTo(id: String): Boolean {
        val note = dao.getNote(id) ?: return false
        return note.status == NoteStatus.DONE.id && note.appendTo == null
    }

    /**
     * Called once the recorder stopped. True when the note was kept and waits for transcription. The file decides how
     * much was recorded: the recorder's counter misses a block whose write failed half way.
     */
    suspend fun finishRecording(id: String, failure: Throwable?): Boolean {
        val samples = withContext(Dispatchers.IO) { pcmFile(id).length() } / 2
        return when {
            samples == 0L -> {
                dao.deleteNotes(listOf(id))
                withContext(Dispatchers.IO) {
                    pcmFile(id).delete()
                    modeFile(id).delete()
                    appendFile(id).delete()
                }
                false
            }
            failure != null && samples < AudioConfig.SAMPLE_RATE -> {
                dao.setStatus(id, NoteStatus.FAILED.id, Failures.store(Failures.reasonOf(failure, FailureReason.RECORDING_STOPPED), failure.message ?: "The recording stopped"))
                false
            }
            else -> {
                dao.finishRecording(id, AudioFiles.durationMs(samples), NoteStatus.PENDING.id)
                true
            }
        }
    }

    /**
     * Puts the notes that an earlier process left behind back in order: a recording that was cut off is queued, an
     * interrupted transcription runs again, unless it was cut off before: then the note itself likely stops the app,
     * and it is marked failed so it does not do that at every start. [activeId] is the note being recorded now, if any.
     *
     * A power loss can also undo the last database writes while the audio files stay. So the files are checked too: a
     * kept audio file the row lost is linked again, and audio without a row becomes a note again. A half written
     * audio file never has its final name, so it is removed.
     */
    suspend fun recover(activeId: String?) {
        withContext(Dispatchers.IO) {
            recordingsDir.listFiles()?.filter { it.name.endsWith(PART_EXTENSION) }?.forEach { it.delete() }
            // Once per process: a recovery that is tried again after a failure must not delete the shared file
            // while another app still reads it.
            if (cacheCleared.compareAndSet(false, true)) clearPrivateCache()
        }
        putBack(activeId, earlierProcess = true)
        recoverFiles(activeId)
        dropEmptyParts(activeId)
    }

    /**
     * Tidies the added parts an interrupted delete or a lost recording left: a part without any audio holds nothing and
     * could never be read, so its row goes, unless it is done and its note is still there (its words are in the note and
     * its length places the parts after it). Such a row would otherwise show a Retry that always fails. A part whose note
     * row is gone but that still has audio becomes a note of its own, so nothing is lost.
     */
    private suspend fun dropEmptyParts(activeId: String?) {
        val notes = dao.getAllNotes()
        val ids = notes.map { it.id }.toSet()
        val empty = ArrayList<String>()
        for (part in notes) {
            val owner = part.appendTo ?: continue
            if (part.id == activeId) continue
            val hasAudio = withContext(Dispatchers.IO) {
                (part.pcmPath?.let(::File) ?: pcmFile(part.id)).length() > 0 || part.audioPath?.let { File(it).isFile } == true || keptAudio(part.id) != null
            }
            when {
                !hasAudio && (owner !in ids || part.status != NoteStatus.DONE.id) -> empty += part.id
                owner !in ids -> dao.setAppendTo(part.id, null)
            }
        }
        if (empty.isEmpty()) return
        dao.deleteNotes(empty)
        withContext(Dispatchers.IO) { deleteRecordingFiles(empty) }
    }

    /**
     * Puts back the notes this process left stuck when a database write failed, such as on a full storage: a recording
     * whose stop was not saved is queued, and a note left transcribing goes back to the queue without counting the
     * attempt. Call it with the recording lock and the queue lock held, so no note it touches is recorded or read now.
     */
    suspend fun putBackStuck(activeId: String?) = putBack(activeId, earlierProcess = false)

    private suspend fun putBack(activeId: String?, earlierProcess: Boolean) {
        for (note in dao.withStatus(listOf(NoteStatus.RECORDING.id))) {
            if (note.id == activeId) continue
            val pcm = note.pcmPath?.let(::File) ?: pcmFile(note.id)
            val length = withContext(Dispatchers.IO) { pcm.length() }
            val kept = withContext(Dispatchers.IO) { keptAudio(note.id) }
            when {
                length > 0 -> dao.finishRecording(note.id, AudioFiles.durationMs(length / 2), NoteStatus.PENDING.id)
                kept != null -> {
                    dao.setAudioPath(note.id, kept.path)
                    dao.finishRecording(note.id, note.durationMs, NoteStatus.PENDING.id)
                }
                else -> dao.setStatus(note.id, NoteStatus.FAILED.id, Failures.store(FailureReason.RECORDING_STOPPED, "The recording was lost when the app stopped"))
            }
        }
        for (note in dao.withStatus(listOf(NoteStatus.TRANSCRIBING.id))) {
            when {
                !earlierProcess -> dao.requeue(note.id)
                note.attempts >= MAX_CUT_OFF_ATTEMPTS ->
                    dao.setStatus(note.id, NoteStatus.FAILED.id, Failures.crashed(note.attempts))
                else -> dao.setStatus(note.id, NoteStatus.PENDING.id, null)
            }
        }
    }

    private suspend fun recoverFiles(activeId: String?) {
        val notes = dao.getAllNotes().associateBy { it.id }
        val files = withContext(Dispatchers.IO) { recordingsDir.listFiles()?.toList().orEmpty() }
        val ids = files.filter { it.extension in NOTE_FILE_EXTENSIONS }.map { it.nameWithoutExtension }.toSortedSet()
        // A mode file of a note that has no row and no audio belongs to nothing.
        withContext(Dispatchers.IO) {
            files.filter { it.extension in SIDECAR_EXTENSIONS && it.nameWithoutExtension !in ids && it.nameWithoutExtension !in notes && it.nameWithoutExtension != activeId }
                .forEach { it.delete() }
        }
        // The notes this recovery makes again that are no part themselves: a part of one of them stays its part.
        val recreated = withContext(Dispatchers.IO) {
            ids.filter { it != activeId && it !in notes && (pcmFile(it).length() > 0 || keptAudio(it) != null) && readSidecar(appendFile(it)) == null }.toSet()
        }
        for (id in ids) {
            if (id == activeId) continue
            val note = notes[id]
            val kept = withContext(Dispatchers.IO) { keptAudio(id) }
            if (note != null) {
                if (note.audioPath == null && kept != null && !note.audioRemoved) dao.setAudioPath(id, kept.path)
                // A process stopped between saving the text and deleting the raw recording left it behind.
                if (note.pcmPath != null) dropRawRecording(id, textReplacesAudio = false)
                continue
            }
            val pcmBytes = withContext(Dispatchers.IO) { pcmFile(id).length() }
            val pcm = pcmFile(id).takeIf { pcmBytes > 0 }
            val source = pcm ?: kept
            if (source == null) {
                withContext(Dispatchers.IO) { (NOTE_FILE_EXTENSIONS + SIDECAR_EXTENSIONS).forEach { File(recordingsDir, "$id.$it").delete() } }
                continue
            }
            val durationMs = AudioFiles.durationMs(pcmBytes / 2)
            val createdAt = withContext(Dispatchers.IO) { source.lastModified() } - durationMs
            val mode = withContext(Dispatchers.IO) { readMode(id) }
            // A part whose note is gone becomes a note of its own.
            val appendTo = withContext(Dispatchers.IO) { readSidecar(appendFile(id)) }?.takeIf { it != id && (it in notes || it in recreated) }
            dao.insertNote(
                NoteEntity(
                    id = id,
                    createdAt = createdAt,
                    utcOffsetSeconds = zone().rules.getOffset(Instant.ofEpochMilli(createdAt)).totalSeconds,
                    durationMs = durationMs,
                    mode = mode.id,
                    language = null,
                    title = "",
                    audioPath = kept?.path,
                    pcmPath = pcm?.path,
                    status = NoteStatus.PENDING.id,
                    error = null,
                    appendTo = appendTo,
                ),
            )
        }
    }

    private fun modeFile(id: String) = File(recordingsDir, "$id.$MODE_EXTENSION")

    private fun appendFile(id: String) = File(recordingsDir, "$id.$APPEND_EXTENSION")

    /** Saves a small text next to a recording. Best effort, as [writeMode]: it only helps recovery. */
    private fun writeSidecar(file: File, text: String) {
        try {
            FileOutputStream(file).use {
                it.write(text.toByteArray())
                it.fd.sync()
            }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "A recovery hint could not be saved: a recovered part would be a note of its own", e)
            file.delete()
        }
    }

    private fun readSidecar(file: File): String? = try {
        file.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }
    } catch (e: IOException) {
        Log.d(LOG_TAG, "An unreadable recovery hint is left out.", e)
        null
    }

    /** Saves the mode of note [id] next to its recording. Best effort: it only helps recovery, so a failure must not stop the recording. */
    private fun writeMode(id: String, mode: NoteMode) {
        try {
            FileOutputStream(modeFile(id)).use {
                it.write(mode.id.toByteArray())
                it.fd.sync()
            }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "The mode of a note could not be saved: a recovered meeting would be a plain note", e)
            modeFile(id).delete()
        }
    }

    /** The mode saved by [writeMode], or [NoteMode.NOTE] when there is none or it is unreadable. */
    private fun readMode(id: String): NoteMode {
        val saved = try {
            modeFile(id).takeIf { it.isFile }?.readText()?.trim()
        } catch (e: IOException) {
            Log.d(LOG_TAG, "An unreadable mode file means a plain note.", e)
            null
        }
        return NoteMode.entries.firstOrNull { it.id == saved } ?: NoteMode.NOTE
    }

    /** The finished audio file of a note in the recordings folder, whether or not its row knows it. */
    private fun keptAudio(id: String): File? =
        File(recordingsDir, "$id.ogg").takeIf { it.length() > 0 }
            ?: File(recordingsDir, "$id.wav").takeIf { it.length() > AudioFiles.WAV_HEADER_BYTES }

    suspend fun needsEncoding(): Boolean = dao.needingEncoding().isNotEmpty()

    suspend fun encodeAll() {
        for (note in dao.needingEncoding()) encode(note)
    }

    /**
     * Writes the kept audio file of a note: Opus, or WAV when Opus fails. It is written under a temporary name and only
     * gets its final name once it is complete, checked and on the storage, so a kill never leaves a half file that looks
     * finished. The Opus file must be as long as the raw recording, give or take [DURATION_SLACK_MS], or it is dropped
     * and the WAV is made from the raw recording, which then stays whole until the note has its text. A note deleted
     * meanwhile gets no file. A note already transcribed then loses its raw recording.
     */
    suspend fun encode(note: NoteEntity) = withContext(Dispatchers.IO) {
        val pcm = File(note.pcmPath ?: return@withContext)
        if (!pcm.isFile) return@withContext
        val audio = writeChecked(File(recordingsDir, "${note.id}.ogg"), { codec.encodeOpus(pcm, it) }) { isOgg(it) && sameLength(it, pcm) }
            ?: writeChecked(File(recordingsDir, "${note.id}.wav"), { codec.writeWav(pcm, it) }) {
                it.length() == AudioFiles.WAV_HEADER_BYTES + pcm.length()
            }
            ?: return@withContext
        if (dao.setAudioPath(note.id, audio.path) == 0) audio.delete() else dropRawRecording(note.id, textReplacesAudio = false)
    }

    private fun writeChecked(target: File, write: (File) -> Unit, check: (File) -> Boolean): File? {
        val part = File(target.path + PART_EXTENSION)
        try {
            write(part)
            if (check(part)) {
                RandomAccessFile(part, "rw").use { it.fd.sync() }
                if (part.renameTo(target)) return target
            }
        } catch (e: Throwable) {
            Log.d(LOG_TAG, "A failed write leaves no file under the final name: the caller sees null and keeps the raw recording.", e)
        } finally {
            part.delete()
        }
        return null
    }

    /** True when the Opus file [opus] plays as long as the raw recording [pcm]. */
    private fun sameLength(opus: File, pcm: File): Boolean {
        val rawMillis = pcm.length() * 1000 / (AudioConfig.SAMPLE_RATE * 2)
        val opusMillis = codec.opusMillis(opus)
        if (opusMillis == null || abs(opusMillis - rawMillis) > DURATION_SLACK_MS) {
            Log.w(LOG_TAG, "The Opus file does not match the recording ($opusMillis ms of $rawMillis ms): the raw recording is kept")
            return false
        }
        return true
    }

    private fun isOgg(file: File): Boolean {
        if (file.length() <= OGG_MARK.size) return false
        val head = ByteArray(OGG_MARK.size)
        RandomAccessFile(file, "r").use { it.readFully(head) }
        return head.contentEquals(OGG_MARK)
    }

    /**
     * The next note to read. An added part waits until its note is done, see [NoteDao.nextToRead]; one whose note failed
     * is marked failed with it, so it shows on the note with a retry and is not left waiting unseen.
     */
    suspend fun nextPending(): NoteEntity? {
        dao.failPartsOfFailedNotes()
        return dao.nextToRead()
    }

    /**
     * Transcribes one note with [read] and saves the paragraphs. A failure marks the note failed and keeps its audio. A
     * cancel or [TranscriptionStopped] puts it back in the queue and is thrown on.
     *
     * A meeting also gets [speakers] before it is read: the turns of each speaker, which only decide the speaker and the
     * start of each paragraph, never the words. When the speakers cannot be told apart the note is saved without labels
     * and its error says why: the text is never held back for it. A meeting that was cut off before (see
     * [NoteEntity.attempts]) skips the speakers, so a crash in them cannot stop its words twice.
     */
    suspend fun transcribe(
        note: NoteEntity,
        keepNoAudio: Boolean,
        speakers: (suspend (File) -> List<SpeakerTurn>)? = null,
        read: suspend (File) -> TranscriptResult,
    ) {
        if (dao.startTranscribing(note.id) == 0) return
        var decoded: File? = null
        try {
            val source = note.pcmPath?.let(::File)?.takeIf { it.isFile }
                ?: withContext(Dispatchers.IO) { decodeKeptAudio(note) }?.also { decoded = it }
                ?: throw FailureException(FailureReason.AUDIO_MISSING, "The audio to read is missing")
            // A note recovered from its kept audio alone has no length yet.
            if (note.durationMs == 0L) dao.setDuration(note.id, AudioFiles.durationMs(withContext(Dispatchers.IO) { source.length() } / 2))
            // The speakers come first, so the speaker models are let go before the speech model is loaded.
            // A note whose text was edited by hand keeps its text whatever a new reading finds, so it is not told apart again.
            // A meeting whose earlier reading was cut off skips them: the speaker detection may be what stopped the app, and
            // the words of a meeting matter more than its labels, so a retry must not hit the same crash again.
            // A part added to a note is read without speakers: its labels would not match those of the note before it.
            val labelled = when {
                note.appendTo != null || note.mode != NoteMode.MEETING.id || note.textEdited -> SpeakerOutcome(emptyList(), null)
                note.attempts > 0 -> SpeakerOutcome(emptyList(), Failures.store(FailureReason.NO_SPEAKER_LABELS, "$NO_LABELS: the speakers were skipped because an earlier reading was cut off"))
                else -> tellSpeakersApart(source, speakers)
            }
            val result = read(source)
            val spoken = SpeakerMerge.paragraphs(result.words, labelled.turns)
            val paragraphs = spoken.map { it.paragraph }
            val segments = spoken.mapIndexed { i, (paragraph, speaker) ->
                SegmentEntity(noteId = note.id, index = i, startMs = paragraph.startMs, endMs = paragraph.endMs, speaker = speaker, paragraphBreak = true, text = paragraph.text,
                    wordTimes = WordTimes.encode(paragraph))
            }
            val language = result.language ?: LanguageCheck.detect(paragraphs.joinToString(" ") { it.text })
            if (note.appendTo != null) {
                // A part whose note is not done (any more) goes back to wait for it, with its raw recording kept.
                if (dao.appendTranscript(note.id, language, segments, now())) dropRawRecording(note.id, keepNoAudio && segments.isNotEmpty()) else dao.requeue(note.id)
            } else if (dao.saveTranscript(note.id, language, titleFrom(paragraphs), segments, now())) {
                if (labelled.problem != null && segments.isNotEmpty()) dao.setStatus(note.id, NoteStatus.DONE.id, labelled.problem)
                dropRawRecording(note.id, keepNoAudio && segments.isNotEmpty())
            }
        } catch (e: CancellationException) {
            // A call in a cancelled coroutine throws before it runs, so these writes must not be cancellable.
            withContext(NonCancellable) { dao.requeue(note.id) }
            throw e
        } catch (e: TranscriptionStopped) {
            dao.requeue(note.id)
            throw e
        } catch (e: Throwable) {
            dao.setStatus(note.id, NoteStatus.FAILED.id, Failures.store(Failures.reasonOf(e), Failures.rawOf(e)))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { decoded?.delete() }
        }
    }

    /** The turns of a meeting, or none and the reason why not. A stop or cancel goes on to the caller. */
    private suspend fun tellSpeakersApart(source: File, speakers: (suspend (File) -> List<SpeakerTurn>)?): SpeakerOutcome = try {
        val turns = speakers?.invoke(source) ?: throw SpeakersUnavailable("The speaker models are not available")
        if (turns.isEmpty()) SpeakerOutcome(turns, Failures.store(FailureReason.NO_SPEAKER_LABELS, "$NO_LABELS: no speakers were found")) else SpeakerOutcome(turns, null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: TranscriptionStopped) {
        throw e
    } catch (e: Throwable) {
        Log.w(LOG_TAG, "The speakers of a meeting could not be told apart", e)
        SpeakerOutcome(emptyList(), Failures.store(FailureReason.NO_SPEAKER_LABELS, "$NO_LABELS: ${Failures.rawOf(e)}"))
    }

    private class SpeakerOutcome(val turns: List<SpeakerTurn>, val problem: String?)

    private fun decodedFile(id: String) = File(cacheDir, "$DECODED_PREFIX$id.pcm")

    /** Turns the kept audio file back into PCM in the cache folder, or null when the note has no audio file. */
    private fun decodeKeptAudio(note: NoteEntity): File? {
        val audio = note.audioPath?.let(::File)?.takeIf { it.isFile } ?: return null
        val target = decodedFile(note.id)
        try {
            codec.toPcm(audio, target)
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        return target
    }

    /**
     * Deletes the raw recording of a transcribed note once its audio is kept, or once its text is saved when no audio
     * is kept. The text and the kept audio are saved in either order, so this runs after each of them and at start. A
     * note that is not done keeps it: a retry reads it, and the kept audio alone may be a file the decoder cannot read.
     */
    private suspend fun dropRawRecording(id: String, textReplacesAudio: Boolean) {
        val note = dao.getNote(id) ?: return
        if (note.status != NoteStatus.DONE.id || note.pcmPath == null) return
        if (note.audioPath == null && !textReplacesAudio) return
        // A cancel between the two would leave the row naming a file that is gone.
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { File(note.pcmPath).delete() }
            dao.clearPcmPath(id)
        }
    }

    /**
     * Stores a hand edit, see [NoteDao.saveEdit]. A storage failure, such as a full storage, gives false with the old
     * text kept: the screen keeps the draft and says the save failed, instead of ending the app.
     */
    suspend fun editText(id: String, texts: Map<Int, String>): Boolean = try {
        dao.saveEdit(id, texts)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(LOG_TAG, "A hand edit could not be saved", e)
        false
    }

    suspend fun markFailed(id: String, reason: FailureReason, error: String) = dao.setStatus(id, NoteStatus.FAILED.id, Failures.store(reason, error))

    /** Puts a failed note back in the queue, with its failed parts, or a failed part with its failed note. True when it was failed. */
    suspend fun retry(id: String): Boolean = dao.retryWithRelatives(id) > 0

    /**
     * Deletes the oldest audio files until the size and age limits hold, or all of them when no audio is kept. The notes
     * keep their text. Only a transcribed note with text loses its audio: without text the audio is the note.
     * A note rewritten by hand keeps its audio under the age and size limits, as the audio is how its text is checked;
     * only [keepNoAudio] removes it.
     *
     * Age counts from the recording, or from the end of the newest reading when that is later, so a note read after a
     * retry keeps its audio as long as a new one.
     *
     * The age holds up when the clock was set wrong. In recording order a note is never older than one recorded before
     * it, so a clock set back while it was recorded does not make it old. Age counts up to the newest recording at most,
     * so a clock set ahead does not make fresh audio old.
     *
     * A note and the recordings added to it count as one: their files are summed and go together, so a note never keeps
     * only some of its audio. They wait as long as one of them waits for its text.
     *
     * The copies of a damaged [database] that were set aside go by the age limit too, also when no audio is kept or
     * none is left, as they hold the text of notes deleted since. Without an age limit they stay.
     */
    suspend fun cleanupAudio(maxBytes: Long?, maxAgeMonths: Int?, keepNoAudio: Boolean) {
        if (maxAgeMonths != null && database != null) {
            val cutoff = Retention.cutoff(now(), maxAgeMonths, zone())
            withContext(Dispatchers.IO) { CorruptDatabase.deleteSetAsideBefore(database.path, cutoff) }
        }
        if (maxBytes == null && maxAgeMonths == null && !keepNoAudio) return
        val finished = NoteStatus.DONE.id
        val kept = dao.keptAudio()
        if (kept.isEmpty()) return
        val byOwner = kept.groupBy { it.owner }
        var newest = Long.MIN_VALUE
        val files = withContext(Dispatchers.IO) {
            byOwner.map { (owner, rows) ->
                val first = rows.first()
                newest = maxOf(newest, first.createdAt)
                val deletable = rows.all { it.status == finished && it.hasText }
                AudioFile(owner, maxOf(newest, rows.maxOf { it.readAt }), rows.sumOf { File(it.audioPath).length() }, deletable, rows.any { it.textEdited })
            }
        }
        val cutoff = maxAgeMonths?.let { Retention.cutoff(minOf(now(), newest), it, zone()) }
        for (owner in Retention.select(files, maxBytes, cutoff, keepNoAudio)) {
            // A stopped worker stops between two notes, never inside a note and its parts or between a file and its row.
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                for (row in byOwner.getValue(owner)) {
                    withContext(Dispatchers.IO) { File(row.audioPath).delete() }
                    dao.markAudioRemoved(row.id)
                }
            }
        }
    }

    /**
     * The notes the note limits delete now, oldest first: notes older than [maxAgeMonths] months, then the oldest notes
     * while all notes take more than [maxBytes] (see [NoteSize]). A null limit means no limit.
     *
     * Deleting a note destroys words, so only a note that is plainly finished may go: it is done, every part added to it
     * is done, it is not in [keep] (the note being recorded), and its newest recording or reading ended at
     * least [FRESH_MS] ago. A note that is recorded, waits, is read or failed is never chosen. Its size still counts, so a
     * size limit takes older notes in its place.
     *
     * Age counts from the recording, or from the end of the newest reading when that is later. A note that waited or
     * failed and is read at last counts as new, so the limits do not delete it the moment its reading ends.
     *
     * The age holds up when the clock was set wrong, as for the audio limits: in recording order a note is never older
     * than one recorded before it, and age counts up to the newest recording at most.
     */
    suspend fun notesOverLimits(maxBytes: Long?, maxAgeMonths: Int?, keep: Set<String> = emptySet()): List<String> {
        if (maxBytes == null && maxAgeMonths == null) return emptyList()
        val rows = dao.storedNotes()
        if (rows.isEmpty()) return emptyList()
        val time = now()
        var newest = Long.MIN_VALUE
        val notes = rows.map { row ->
            newest = maxOf(newest, row.createdAt)
            val lastActive = maxOf(row.lastEnd, row.lastRead)
            val finished = row.status == NoteStatus.DONE.id && row.openParts == 0 && row.id !in keep && lastActive <= time - FRESH_MS
            StoredNote(row.id, maxOf(newest, row.lastRead), NoteSize.of(row), finished)
        }
        val cutoff = maxAgeMonths?.let { Retention.cutoff(minOf(time, newest), it, zone()) }
        return Retention.selectNotes(notes, maxBytes, cutoff)
    }

    /**
     * Deletes the notes over the note limits, see [notesOverLimits], each as a delete by hand does ([delete]), so their
     * audio, parts and every file of theirs go and a kill halfway leaves nothing that comes back as a note. It deletes
     * a batch at a time, so a long list stays within what one query may name, and a stopped worker stops between two
     * batches. Gives the ids deleted. Call it with the recording lock held: [activeId] is the note being recorded.
     */
    suspend fun cleanupNotes(maxBytes: Long?, maxAgeMonths: Int?, activeId: String?): List<String> {
        val doomed = notesOverLimits(maxBytes, maxAgeMonths, setOfNotNull(activeId))
        val gone = ArrayList<String>()
        for (batch in doomed.chunked(DELETE_BATCH)) {
            currentCoroutineContext().ensureActive()
            delete(batch, activeId)
            gone += batch
        }
        return gone
    }

    /**
     * Deletes the notes with their text and every file of theirs: the files the row names, and any other file of
     * the note, such as a WAV left by an older encode or a decoded copy. A file left behind would come back as a note
     * at the next start. The last shared file goes too, as it may hold their text. The note being recorded, [activeId],
     * is left out: its file is still being written, and the note can be deleted once it is stopped.
     *
     * The files go before the rows: a kill in between leaves at most a row without audio, never audio that recovery
     * turns back into a note. An encode that names a new audio file meanwhile deletes it once it finds the row gone;
     * the second pass takes one it named before the rows went. A transcript saved meanwhile goes with the rows.
     */
    suspend fun delete(requested: List<String>, activeId: String?) {
        // The recordings added to a note go with it. One that is being recorded stays and becomes a note of its own.
        val parts = dao.partIds(requested)
        val ids = (requested + parts).distinct().filter { it != activeId }
        if (activeId != null && activeId in parts) dao.setAppendTo(activeId, null)
        if (ids.isEmpty()) return
        val notes = dao.getNotes(ids)
        withContext(Dispatchers.IO) {
            notes.forEach { n ->
                n.audioPath?.let { File(it).delete() }
                n.pcmPath?.let { File(it).delete() }
            }
            deleteRecordingFiles(ids)
            ids.forEach { decodedFile(it).delete() }
            File(cacheDir, ShareExporter.FOLDER).deleteRecursively()
            // An export that runs now keeps its folder until it is written; it removes the folder itself.
            clearIdleExportAudio()
        }
        dao.deleteNotes(ids)
        withContext(Dispatchers.IO) { deleteRecordingFiles(ids) }
    }

    /** Starts the audio of one export. Close it once the export file is written. */
    fun startExportAudio(): ExportAudio {
        val folder = File(File(cacheDir, EXPORT_AUDIO_FOLDER), UUID.randomUUID().toString())
        exportsRunning.add(folder)
        return ExportAudio(folder)
    }

    /**
     * The audio of one export. A WAV it makes goes in a cache folder of its own, so two exports, or a delete meanwhile,
     * never remove each other's files, and [close] removes the folder. A WAV is only made while the recording reserve
     * stays free after it; a recording left out for want of space counts in [leftOutForSpace] and [problems] says so.
     */
    inner class ExportAudio internal constructor(val folder: File) {
        @Volatile
        internal var leftOutForSpace = 0

        /** The audio file of [note], see [audioForExport]. */
        suspend fun of(note: NoteEntity): File? = audioForExport(note, this)

        /**
         * The audio files of [note] and of each recording added to it, in the order they were recorded, with null in the
         * place of one that has none, so the note's own audio and each part keep their names.
         */
        suspend fun withParts(note: NoteEntity): List<File?> = listOf(of(note)) + dao.getParts(note.id).map { of(it) }

        /** What the user should know about the audio of this export. */
        val problems: List<ShareProblem>
            get() = when (val n = leftOutForSpace) {
                0 -> emptyList()
                1 -> listOf(ShareProblem(FailureReason.EXPORT_AUDIO_NO_SPACE, 1, "1 audio file was left out: there is not enough free space to make it"))
                else -> listOf(ShareProblem(FailureReason.EXPORT_AUDIO_NO_SPACE, n, "$n audio files were left out: there is not enough free space to make them"))
            }

        /** Removes the WAVs of this export. The export file holds its own copy by then. */
        suspend fun close() {
            withContext(NonCancellable + Dispatchers.IO) {
                folder.deleteRecursively()
                exportsRunning.remove(folder)
            }
        }
    }

    /**
     * The audio file of [note] for an export: its kept file, or a WAV made from the raw recording while the note has no
     * kept file yet, such as one that waits to be transcribed or whose encode failed. Null when it has no audio, or when
     * the WAV would leave less than the recording reserve free.
     */
    private suspend fun audioForExport(note: NoteEntity, export: ExportAudio): File? = withContext(Dispatchers.IO) {
        note.audioPath?.let(::File)?.takeIf { it.isFile }?.let { return@withContext it }
        if (note.status == NoteStatus.RECORDING.id) return@withContext null
        val pcm = note.pcmPath?.let(::File)?.takeIf { it.length() > 0 } ?: return@withContext null
        if (freeBytes() - (AudioFiles.WAV_HEADER_BYTES + pcm.length()) < UnpackLimits().reserveBytes) {
            Log.w(LOG_TAG, "A WAV for the export is left out: it would take the space a recording needs")
            export.leftOutForSpace++
            return@withContext null
        }
        val wav = File(export.folder.also { it.mkdirs() }, "${note.id}.wav")
        try {
            codec.writeWav(pcm, wav)
            wav
        } catch (e: Exception) {
            Log.w(LOG_TAG, "The raw recording could not be turned into a WAV for the export", e)
            wav.delete()
            // The encode may have finished meanwhile and taken the raw recording: its kept file is the audio then.
            dao.getNote(note.id)?.audioPath?.let(::File)?.takeIf { it.isFile }
        }
    }

    /** Removes the export WAVs that no running export holds, such as those a stopped process left. */
    private fun clearIdleExportAudio() {
        File(cacheDir, EXPORT_AUDIO_FOLDER).listFiles()?.filter { it !in exportsRunning }?.forEach { it.deleteRecursively() }
    }

    /** Deletes every file in the recordings folder named after one of these notes. */
    private fun deleteRecordingFiles(ids: List<String>) {
        val gone = ids.toSet()
        recordingsDir.listFiles()?.filter { it.name.substringBefore('.') in gone }?.forEach { it.delete() }
    }

    /** Removes what an earlier process left in the cache: decoded audio, export audio and the last shared file, which hold note content. */
    private fun clearPrivateCache() {
        cacheDir.listFiles()?.filter { it.name.startsWith(DECODED_PREFIX) }?.forEach { it.delete() }
        File(cacheDir, ShareExporter.FOLDER).deleteRecursively()
        clearIdleExportAudio()
    }

    private fun titleFrom(paragraphs: List<Paragraph>): String = noteTitle(paragraphs.map { it.text })

    private companion object {
        const val MAX_CUT_OFF_ATTEMPTS = 2

        /** A note whose newest recording ended less than this long ago is never deleted by the note limits. */
        const val FRESH_MS = 60_000L

        /** How many notes the note limits delete in one go. */
        const val DELETE_BATCH = 100

        /** What the encoded Opus file may differ from the raw recording in length: the encoder pads to whole frames. */
        const val DURATION_SLACK_MS = 1_000L
        const val EXPORT_AUDIO_FOLDER = "share-audio"
        const val MODE_EXTENSION = "mode"
        const val APPEND_EXTENSION = "append"
        val SIDECAR_EXTENSIONS = listOf(MODE_EXTENSION, APPEND_EXTENSION)
        const val PART_EXTENSION = ".part"
        const val DECODED_PREFIX = "decoded-"
        val NOTE_FILE_EXTENSIONS = listOf("pcm", "ogg", "wav")
        val OGG_MARK = "OggS".toByteArray()
        const val NO_LABELS = "The text has no speaker labels"
    }
}

private const val TITLE_WORDS = 6
private const val TITLE_MAX_CHARS = 50

/** The title of a note: its first words. Empty for a note without words: each screen shows its own text for that, in the screen language. */
internal fun noteTitle(paragraphTexts: List<String>): String {
    val words = paragraphTexts.joinToString(" ").split(Regex("\\s+")).filter { it.isNotEmpty() }.take(TITLE_WORDS)
    return words.joinToString(" ").take(TITLE_MAX_CHARS)
}
