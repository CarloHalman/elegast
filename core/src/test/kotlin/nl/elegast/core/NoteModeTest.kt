package nl.elegast.core

import nl.elegast.core.internal.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteModeTest {
    @Test
    fun theTwoModesHaveTheirOwnStoredNames() {
        assertEquals(listOf("note", "meeting"), NoteMode.entries.map { it.id })
        NoteMode.entries.forEach { assertEquals(it, NoteMode.fromId(it.id)) }
    }

    @Test
    fun anUnknownStoredModeIsANote() {
        assertEquals(NoteMode.NOTE, NoteMode.fromId("something-else"))
        assertEquals(NoteMode.NOTE, NoteMode.fromId("quick"))
    }

    @Test
    fun theFilterKnowsTheNoteMode() {
        val built = SearchQuery.notes("", NoteFilter(modes = setOf(NoteMode.NOTE)))
        assertTrue(built.sql.contains("mode IN (?)"))
        assertEquals(listOf<Any>("note"), built.args)
    }
}
