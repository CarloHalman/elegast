package nl.elegast.core

import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.toSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A note without words keeps no title of its own, so every screen can say so in its own language. */
class NoSpeechTitleTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aNoteWithoutSpeechIsSavedWithAnEmptyTitle() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"), audio = f.opus("n1"))

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SILENCE }

        assertEquals("done", f.status("n1"))
        assertEquals("", f.dao.note("n1").title)
        assertEquals("", f.dao.note("n1").toSummary(null).title)
    }

    @Test
    fun theEnglishTitleOfAnOlderNoteReadsAsNoTitle() {
        f.row("old", NoteStatus.DONE, title = "(no speech)")
        f.row("words", NoteStatus.DONE, title = "Buy milk today")

        assertEquals("", f.dao.note("old").toSummary(null).title)
        assertEquals("Buy milk today", f.dao.note("words").toSummary(null).title)
    }
}
