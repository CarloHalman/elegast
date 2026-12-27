package nl.elegast.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.TranscriptResult
import nl.elegast.core.internal.Word
import nl.elegast.core.internal.transcribeSpeech
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A recording is read one piece of speech at a time, so the model is free between two pieces of a long note. */
class TranscribeSpeechTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Closes a piece after the windows in [closeAfter], and one more at the end of the file. */
    private class FakeCutter(private val closeAfter: Set<Int>) : SpeechCutter {
        private var windows = 0
        private val ready = ArrayDeque<Speech>()

        override fun accept(window: FloatArray) {
            check(window.size == SpeechCutter.WINDOW)
            windows++
            if (windows in closeAfter) ready.addLast(Speech(windows * 1_600L, FloatArray(1_600)))
        }

        override fun next(): Speech? = ready.removeFirstOrNull()

        override fun flush() {
            ready.addLast(Speech(windows * 1_600L, FloatArray(1_600)))
        }

        override fun close() = Unit
    }

    private fun recording(windows: Int) = tmp.newFile().apply { writeBytes(ByteArray(windows * SpeechCutter.WINDOW * 2)) }

    private fun word(speech: Speech, text: String) = TranscriptResult(listOf(Word(text, speech.startMs, speech.endMs)), null)

    @Test
    fun everyPieceIsReadInOrderAlsoTheOneOpenAtTheEnd() = runBlocking {
        var n = 0
        val result = transcribeSpeech(recording(3), FakeCutter(setOf(1, 2))) { speech ->
            n++
            TranscriptResult(word(speech, "w$n").words, if (n == 2) "nl" else null)
        }
        assertEquals(listOf("w1", "w2", "w3"), result.words.map { it.text })
        assertEquals("nl", result.language)
    }

    @Test
    fun aLivePreviewGetsTheModelBetweenTwoPiecesOfANote() = runBlocking {
        val model = Mutex()
        val order = mutableListOf<String>()
        val firstPieceRead = CompletableDeferred<Unit>()
        val previewWaits = CompletableDeferred<Unit>()

        val note = launch {
            var n = 0
            transcribeSpeech(recording(2), FakeCutter(setOf(1))) { speech ->
                model.withLock {
                    n++
                    order += "note $n"
                    if (n == 1) {
                        firstPieceRead.complete(Unit)
                        previewWaits.await()
                    }
                    word(speech, "w$n")
                }
            }
        }
        firstPieceRead.await()
        // Runs until it waits for the model, so it is in line before the note asks for its next piece.
        val preview = launch(start = CoroutineStart.UNDISPATCHED) { model.withLock { order += "preview" } }
        previewWaits.complete(Unit)
        note.join()
        preview.join()

        assertEquals(listOf("note 1", "preview", "note 2"), order)
    }
}
