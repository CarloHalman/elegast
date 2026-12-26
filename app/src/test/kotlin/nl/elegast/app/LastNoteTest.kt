package nl.elegast.app

import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastNoteTest {
    private fun note(id: String, createdAt: Long, status: NoteStatus = NoteStatus.DONE) =
        NoteSummary(id, id, createdAt, 0, 1_000, NoteMode.QUICK, "en", status, null)

    @Test fun noNotesGiveNoLink() {
        assertNull(lastNote(emptyList(), null, 0))
    }

    @Test fun theNewestNoteIsTheLastNote() {
        assertEquals("b", lastNote(listOf(note("a", 1), note("b", 9), note("c", 5)), null, 0)?.id)
    }

    @Test fun aNoteBeingRecordedIsNotOffered() {
        assertEquals("a", lastNote(listOf(note("a", 1), note("b", 9, NoteStatus.RECORDING)), null, 0)?.id)
    }

    @Test fun aNoteOpenedAfterTheNewestWasMadeWins() {
        val notes = listOf(note("a", 1), note("b", 9))
        assertEquals("a", lastNote(notes, "a", 10)?.id)
        assertEquals("b", lastNote(notes, "a", 8)?.id)
    }

    @Test fun anOpenedNoteThatIsGoneIsIgnored() {
        assertEquals("b", lastNote(listOf(note("b", 9)), "gone", 50)?.id)
    }
}
