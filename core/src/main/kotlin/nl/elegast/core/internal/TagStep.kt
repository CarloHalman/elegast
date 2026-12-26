package nl.elegast.core.internal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nl.elegast.core.TagSaveFailure

/** The tag step after a stopped note: which note waits for its tags, and saving them. */
internal class TagStep(
    private val scope: CoroutineScope,
    private val tagNote: (noteId: String, words: List<String>, pickedTagIds: List<String>) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutablePrompt = MutableStateFlow<String?>(null)
    val prompt: StateFlow<String?> = mutablePrompt

    private val mutableFailure = MutableStateFlow<TagSaveFailure?>(null)

    /** The entry of the newest save that failed, until it is retried with success or dismissed. */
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
     * save is not lost: the entry waits in [failure] for [retry].
     */
    fun finish(noteId: String, typed: String, pickedTagIds: List<String>): Job = scope.launch(io) {
        try {
            tagNote(noteId, Tags.typedWords(typed), pickedTagIds)
            mutableFailure.update { if (it?.noteId == noteId) null else it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "The tags of a note could not be saved and wait for a retry", e)
            mutableFailure.value = TagSaveFailure(noteId, typed, pickedTagIds, e.message ?: e.javaClass.simpleName)
        } finally {
            mutablePrompt.compareAndSet(noteId, null)
        }
    }

    /** Saves the entry in [failure] again, when there is one. */
    fun retry() {
        val entry = mutableFailure.value ?: return
        finish(entry.noteId, entry.typed, entry.pickedTagIds)
    }

    /** Gives up on the entry in [failure]. */
    fun dismissFailure() {
        mutableFailure.value = null
    }
}
