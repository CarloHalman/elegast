package nl.elegast.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A note whose transcription takes the whole app down must not do that at every start. */
class CrashLoopTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aNoteThatKeepsStoppingTheAppEndsUpFailedAndRetryable() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        var current = f

        // The recogniser takes the whole process down while it reads this note, twice.
        repeat(2) { round ->
            var killed: FakeNoteDao? = null
            // The kill is the snapshot taken inside the read: whatever the pipeline writes after it is lost with the
            // process, so the restart starts from that snapshot.
            current.pipeline.transcribe(current.pipeline.nextPending()!!, keepNoAudio = false) {
                killed = current.dao.copy()
                throw ProcessKilled()
            }
            current = current.restartWith(killed!!)
            current.pipeline.recover(activeId = null)
            if (round == 0) assertEquals("pending", current.status("n1"))
        }

        // Pending again would start the same crash at every app start.
        assertEquals("failed", current.status("n1"))
        assertTrue(f.file("n1.pcm").isFile)
        assertTrue(current.pipeline.retry("n1"))
        assertEquals("pending", current.status("n1"))
    }

    /** Stands for the process being killed: nothing after it runs. */
    private class ProcessKilled : Error()
}
