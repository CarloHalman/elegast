package nl.elegast.core.internal

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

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

    suspend fun finish(noteId: String, typed: String, pickedTagIds: List<String>) {
        withContext(io) { tagNote(noteId, Tags.typedWords(typed), pickedTagIds) }
        if (mutablePrompt.value == noteId) mutablePrompt.value = null
    }
}
