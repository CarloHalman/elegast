package nl.elegast.core

import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.SegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A rewrite by hand is saved whole or not at all, and no later transcription replaces it. */
class HandEditTest {
    @get:Rule
    internal val f = PipelineFixture()

    private fun segment(index: Int, text: String, speaker: String? = null) =
        SegmentEntity(noteId = "n1", index = index, startMs = index * 1000L, endMs = index * 1000L + 900, speaker = speaker, paragraphBreak = true, text = text)

    private fun doneNote(vararg texts: String) = runBlocking {
        f.row("n1", NoteStatus.DONE, title = texts.firstOrNull().orEmpty())
        f.dao.insertSegments(texts.mapIndexed { i, text -> segment(i, text, speaker = "Anna".takeIf { i == 0 }) })
    }

    private fun texts() = runBlocking { f.dao.getSegments("n1").map { it.text } }

    @Test
    fun anEditReplacesTheTextKeepsTimeAndSpeakerAndRenewsTheTitle() = runBlocking {
        doneNote("Buy mill", "Call the plumber")

        assertTrue(f.dao.saveEdit("n1", mapOf(0 to "  Buy milk today ")))

        val saved = f.dao.getSegments("n1")
        assertEquals(listOf("Buy milk today", "Call the plumber"), saved.map { it.text })
        assertEquals("Anna", saved[0].speaker)
        assertEquals(900L, saved[0].endMs)
        assertEquals("Buy milk today Call the plumber", f.dao.note("n1").title)
        assertTrue(f.dao.note("n1").textEdited)
    }

    @Test
    fun aBlankTextRemovesItsParagraphAndTheOthersStay() = runBlocking {
        doneNote("One", "Two", "Three")

        assertTrue(f.dao.saveEdit("n1", mapOf(1 to " \n ")))

        assertEquals(listOf("One", "Three"), texts())
        assertEquals(listOf(0, 2), f.dao.getSegments("n1").map { it.index })
    }

    @Test
    fun anIndexWithoutAParagraphChangesNothing() = runBlocking {
        doneNote("One", "Two")

        assertFalse(f.dao.saveEdit("n1", mapOf(0 to "Changed", 7 to "Nowhere")))

        assertEquals(listOf("One", "Two"), texts())
        assertFalse(f.dao.note("n1").textEdited)
    }

    @Test
    fun aFailedStorageWriteGivesFalseAndKeepsTheOldText() = runBlocking {
        doneNote("One", "Two")
        f.dao.failTextWrites = IllegalStateException("database or disk is full")

        assertFalse(f.pipeline.editText("n1", mapOf(0 to "Changed", 1 to "Also changed")))

        assertEquals(listOf("One", "Two"), texts())
        assertFalse(f.dao.note("n1").textEdited)
        f.dao.failTextWrites = null
        assertTrue(f.pipeline.editText("n1", mapOf(0 to "Changed")))
        assertEquals(listOf("Changed", "Two"), texts())
    }

    @Test
    fun aNoteThatIsGoneOrNotDoneIsNotEdited() = runBlocking {
        f.row("n1", NoteStatus.TRANSCRIBING)
        f.addText("n1")

        assertFalse(f.dao.saveEdit("n1", mapOf(0 to "Changed")))
        assertFalse(f.dao.saveEdit("missing", mapOf(0 to "Changed")))

        assertEquals(listOf("text n1"), texts())
        assertFalse(f.dao.note("n1").textEdited)
    }

    @Test
    fun aTranscriptionThatFinishesAfterAnEditLeavesTheText() = runBlocking {
        doneNote("Buy mill")
        assertTrue(f.dao.saveEdit("n1", mapOf(0 to "Buy milk")))
        // The note is read again, as after a cut off reading that was already on its way.
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "pending", pcmPath = f.pcm("n1").path)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SPEECH }

        assertEquals(listOf("Buy milk"), texts())
        assertEquals("done", f.status("n1"))
        assertEquals("Buy milk", f.dao.note("n1").title)
    }

    @Test
    fun aTranscriptionWithoutAnEditStillReplacesTheText() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SPEECH }

        assertEquals(listOf("Buy milk today"), texts())
    }
}
