package nl.elegast.core.internal

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import nl.elegast.core.FailureReason
import nl.elegast.core.TagSaveFailure

/** The tag step after a stopped note: which note waits for its tags, and saving them. */
internal class TagStep(
    private val scope: CoroutineScope,
    private val tagNote: (noteId: String, words: List<String>, pickedTagIds: List<String>) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The file that keeps [failures] over a restart, or null to keep them in memory only. */
    private val store: File? = null,
    /** Whether the note still exists. An entry of a deleted note is dropped, as saving it could never work. */
    private val noteExists: suspend (noteId: String) -> Boolean = { true },
) {
    private val mutablePrompt = MutableStateFlow<String?>(null)
    val prompt: StateFlow<String?> = mutablePrompt

    private val failureLock = Any()
    private val mutableFailures = MutableStateFlow(load())
    private val mutableFailure = MutableStateFlow(mutableFailures.value.firstOrNull())

    /**
     * One entry per note whose save failed, oldest first, until it is saved or dismissed. They are kept in [store], so a
     * process kill does not lose what was typed.
     */
    val failures: StateFlow<List<TagSaveFailure>> = mutableFailures

    /** The first of [failures]. */
    val failure: StateFlow<TagSaveFailure?> = mutableFailure

    fun open(noteId: String) {
        mutablePrompt.value = noteId
    }

    fun close() {
        mutablePrompt.value = null
    }

    /** Closes the step only while it still shows note [noteId]. */
    fun close(noteId: String) {
        mutablePrompt.compareAndSet(noteId, null)
    }

    /**
     * Saves the tags in the engine's scope and returns at once, so the save does not depend on the caller: it still
     * happens when the sheet leaves the screen right after OK. The step also closes when the save fails, such as on a
     * full storage: the sheet has handed over its entry and would otherwise stay open with nothing left to do. A failed
     * save is not lost: the entry waits in [failures] for [retry].
     */
    fun finish(noteId: String, typed: String, pickedTagIds: List<String>): Job = scope.launch(io) {
        try {
            if (isGone(noteId)) {
                dismissFailure(noteId)
                return@launch
            }
            tagNote(noteId, Tags.typedWords(typed), pickedTagIds)
            changeFailures { list -> list.filter { it.noteId != noteId } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A note deleted while the save ran has nothing to keep the entry for.
            if (isGone(noteId)) {
                dismissFailure(noteId)
                return@launch
            }
            Log.w(LOG_TAG, "The tags of a note could not be saved and wait for a retry", e)
            val entry = TagSaveFailure(noteId, typed, pickedTagIds, Failures.rawOf(e), Failures.reasonOf(e, FailureReason.SAVE_FAILED))
            // A note keeps one entry, the newest; the entries of other notes stay as they are.
            changeFailures { list -> if (list.any { it.noteId == noteId }) list.map { if (it.noteId == noteId) entry else it } else list + entry }
        } finally {
            mutablePrompt.compareAndSet(noteId, null)
        }
    }

    /** Drops the entries of the notes in [noteIds] that no longer exist, for when notes are deleted. */
    suspend fun forgetDeleted(noteIds: List<String>) {
        for (id in noteIds) if (isGone(id)) dismissFailure(id)
    }

    /** True only when the check says the note is not there: a check that fails keeps the entry. */
    private suspend fun isGone(noteId: String): Boolean = try {
        !noteExists(noteId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Saves every entry in [failures] again; an entry of a deleted note is dropped. The jobs of the saves are for the tests. */
    fun retry(): List<Job> = mutableFailures.value.map { entry -> finish(entry.noteId, entry.typed, entry.pickedTagIds) }

    /** Gives up on the entry in [failure]. */
    fun dismissFailure() {
        changeFailures { it.drop(1) }
    }

    /** Gives up on the entry of note [noteId]. */
    fun dismissFailure(noteId: String) {
        changeFailures { list -> list.filter { it.noteId != noteId } }
    }

    private fun changeFailures(change: (List<TagSaveFailure>) -> List<TagSaveFailure>) {
        synchronized(failureLock) {
            val list = change(mutableFailures.value)
            if (list == mutableFailures.value) return
            mutableFailures.value = list
            mutableFailure.value = list.firstOrNull()
        }
        if (store != null) scope.launch(io) { save(store) }
    }

    /** Writes the entries as they are now, whole or not at all. Best effort: they stay in memory when it fails. */
    private fun save(file: File) {
        synchronized(failureLock) {
            val list = mutableFailures.value
            try {
                if (list.isEmpty()) {
                    file.delete()
                } else {
                    val part = File(file.path + ".part")
                    FileOutputStream(part).use { out ->
                        out.write(list.joinToString("") { encode(it) + "\n" }.toByteArray(Charsets.UTF_8))
                        out.fd.sync()
                    }
                    if (!part.renameTo(file)) throw IOException("The kept tag entries could not be put in place")
                }
            } catch (e: IOException) {
                Log.w(LOG_TAG, "The tags that wait for a retry could not be kept on the storage", e)
            }
        }
    }

    private fun load(): List<TagSaveFailure> = try {
        store?.takeIf { it.isFile }?.readLines(Charsets.UTF_8)?.mapNotNull(::decode)?.distinctBy { it.noteId }.orEmpty()
    } catch (e: IOException) {
        Log.w(LOG_TAG, "The kept tag entries could not be read", e)
        emptyList()
    }

    private companion object {
        fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

        fun dec(text: String): String = URLDecoder.decode(text, "UTF-8")

        /** One line: note id, typed text, picked tag ids split by commas, reason, code; each part URL encoded. */
        fun encode(f: TagSaveFailure): String = listOf(enc(f.noteId), enc(f.typed), f.pickedTagIds.joinToString(",") { enc(it) }, enc(f.reason), f.code.name).joinToString("\t")

        fun decode(line: String): TagSaveFailure? {
            val parts = line.split('\t')
            if (parts.size !in 4..5 || parts[0].isEmpty()) return null
            // A line without a code, or with one this build does not know, reads as an unknown reason.
            val code = parts.getOrNull(4)?.let { name -> FailureReason.entries.firstOrNull { it.name == name } } ?: FailureReason.UNKNOWN
            return try {
                TagSaveFailure(dec(parts[0]), dec(parts[1]), parts[2].split(',').filter { it.isNotEmpty() }.map(::dec), dec(parts[3]), code)
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}
