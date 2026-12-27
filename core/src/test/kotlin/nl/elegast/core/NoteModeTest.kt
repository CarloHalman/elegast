package nl.elegast.core

import nl.elegast.core.internal.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteModeTest {
    @Test
    fun theThreeModesHaveTheirOwnStoredNames() {
        assertEquals(listOf("quick", "note", "meeting"), NoteMode.entries.map { it.id })
        NoteMode.entries.forEach { assertEquals(it, NoteMode.fromId(it.id)) }
    }

    @Test
    fun anUnknownStoredModeIsAQuickNote() {
        assertEquals(NoteMode.QUICK, NoteMode.fromId("something-else"))
    }

    @Test
    fun onlyAQuickNoteSkipsTheTagStep() {
        assertFalse(NoteMode.QUICK.asksForTags)
        assertTrue(NoteMode.NOTE.asksForTags)
        assertTrue(NoteMode.MEETING.asksForTags)
    }

    @Test
    fun theFilterKnowsTheNoteMode() {
        val built = SearchQuery.notes("", NoteFilter(modes = setOf(NoteMode.NOTE)))
        assertTrue(built.sql.contains("mode IN (?)"))
        assertEquals(listOf<Any>("note"), built.args)
    }
}
