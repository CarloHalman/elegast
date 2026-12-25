package nl.elegast.core.internal

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The tag step after a stopped note: which note waits for its tags, and saving them. */
internal class TagStep(
    private val scope: CoroutineScope,
    private val tagNote: (noteId: String, words: List<String>, pickedTagIds: List<String>) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutablePrompt = MutableStateFlow<String?>(null)
    val prompt: StateFlow<String?> = mutablePrompt

    fun open(noteId: String) {
        mutablePrompt.value = noteId
    }

    fun close() {
        mutablePrompt.value = null
    }

    /**
     * Saves the tags in the engine's scope, so the save still happens when the caller's scope ends first, as when the
     * sheet leaves the screen right after OK.
     */
    suspend fun finish(noteId: String, typed: String, pickedTagIds: List<String>) {
        scope.launch(io) {
            tagNote(noteId, Tags.typedWords(typed), pickedTagIds)
            if (mutablePrompt.value == noteId) mutablePrompt.value = null
        }.join()
    }
}
