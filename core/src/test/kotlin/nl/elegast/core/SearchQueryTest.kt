package nl.elegast.core

import java.time.LocalDate
import nl.elegast.core.internal.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {
    @Test
    fun emptyQueryListsEverythingNewestFirst() {
        val built = SearchQuery.notes("  ", NoteFilter())
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL ORDER BY created_at DESC", built.sql)
        assertTrue(built.args.isEmpty())
    }

    @Test
    fun everyWordIsAPrefixTerm() {
        assertEquals(listOf("\"hello*\"", "\"wor*\""), SearchQuery.matchTerms("hello wor"))
    }

    @Test
    fun syntaxCharactersAreDropped() {
        assertEquals(listOf("\"foo*\"", "\"OR*\"", "\"bar*\"", "\"NEAR*\""), SearchQuery.matchTerms("foo\" OR* (bar) NEAR:"))
        assertTrue(SearchQuery.matchTerms("\"*()-:^").isEmpty())
    }

    @Test
    fun lettersWithAccentsAndDigitsSurvive() {
        assertEquals(listOf("\"caf\u00e9*\"", "\"2026*\""), SearchQuery.matchTerms("caf\u00e9, 2026!"))
    }

    @Test
    fun eachWordGetsItsOwnSubquery() {
        val built = SearchQuery.notes("meeting budget", NoteFilter())
        assertEquals(2, Regex("segments_fts MATCH \\?").findAll(built.sql).count())
        assertEquals(listOf<Any>("\"meeting*\"", "\"budget*\""), built.args)
    }

    @Test
    fun filtersAddConditionsAndArguments() {
        val day = LocalDate.of(2026, 12, 25)
        val built = SearchQuery.notes("hi", NoteFilter(fromDate = day, toDate = day, modes = setOf(NoteMode.MEETING)))
        assertTrue(built.sql.contains("(created_at + utc_offset_seconds * 1000) >= ?"))
        assertTrue(built.sql.contains("(created_at + utc_offset_seconds * 1000) < ?"))
        assertTrue(built.sql.contains("mode IN (?)"))
        // 25 and 26 December 2026 00:00 UTC
        assertEquals(listOf<Any>("\"hi*\"", 1_798_156_800_000L, 1_798_243_200_000L, "meeting"), built.args)
        assertTrue(built.sql.endsWith("ORDER BY created_at DESC"))
    }

    @Test
    fun filterOnlyHasNoTextCondition() {
        val built = SearchQuery.notes("", NoteFilter(modes = setOf(NoteMode.QUICK)))
        assertFalse(built.sql.contains("MATCH"))
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL AND mode IN (?) ORDER BY created_at DESC", built.sql)
        assertEquals(listOf<Any>("quick"), built.args)
    }

    @Test
    fun valuesNeverEndUpInTheSql() {
        val built = SearchQuery.notes("x'; DROP TABLE notes;--", NoteFilter())
        assertFalse(built.sql.contains("DROP"))
    }

    @Test
    fun tagFilterMatchesNotesWithAnyOfTheTags() {
        val built = SearchQuery.notes("", NoteFilter(tagIds = linkedSetOf("t1", "t2")))
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL AND id IN (SELECT note_id FROM note_tags WHERE tag_id IN (?,?)) ORDER BY created_at DESC", built.sql)
        assertEquals(listOf<Any>("t1", "t2"), built.args)
    }

    @Test
    fun tagFilterCombinesWithTheOtherFilters() {
        val built = SearchQuery.notes("hello", NoteFilter(modes = setOf(NoteMode.QUICK), tagIds = setOf("t1")))
        assertTrue(built.sql.contains("AND mode IN (?) AND id IN (SELECT note_id FROM note_tags"))
        assertEquals(listOf<Any>("\"hello*\"", "quick", "t1"), built.args)
    }

    @Test
    fun languageFilterMatchesTheCodeOnly() {
        val built = SearchQuery.notes("", NoteFilter(languages = setOf("nl")))
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL AND language IN (?) ORDER BY created_at DESC", built.sql)
        assertEquals(listOf<Any>("nl"), built.args)
    }

    @Test
    fun wordsTagsAndLanguageKeepTheirArgumentsInTheOrderOfTheSql() {
        val built = SearchQuery.notes("plan week", NoteFilter(tagIds = linkedSetOf("t1", "t2"), languages = setOf("en")))
        val match = "id IN (SELECT segments.note_id FROM segments JOIN segments_fts ON segments_fts.rowid = segments.id WHERE segments_fts MATCH ?)"
        assertEquals(
            "SELECT * FROM notes WHERE append_to IS NULL AND $match AND $match AND id IN (SELECT note_id FROM note_tags WHERE tag_id IN (?,?)) AND language IN (?) ORDER BY created_at DESC",
            built.sql,
        )
        assertEquals(listOf<Any>("\"plan*\"", "\"week*\"", "t1", "t2", "en"), built.args)
    }

    @Test
    fun modeSetMatchesNotesOfAnyOfTheModes() {
        val built = SearchQuery.notes("", NoteFilter(modes = linkedSetOf(NoteMode.NOTE, NoteMode.MEETING)))
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL AND mode IN (?,?) ORDER BY created_at DESC", built.sql)
        assertEquals(listOf<Any>("note", "meeting"), built.args)
    }

    @Test
    fun languageSetMatchesNotesOfAnyOfTheLanguages() {
        val built = SearchQuery.notes("", NoteFilter(languages = linkedSetOf("en", "nl")))
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL AND language IN (?,?) ORDER BY created_at DESC", built.sql)
        assertEquals(listOf<Any>("en", "nl"), built.args)
    }

    @Test
    fun emptySetsAddNoCondition() {
        assertEquals("SELECT * FROM notes WHERE append_to IS NULL ORDER BY created_at DESC", SearchQuery.notes("", NoteFilter(modes = emptySet(), languages = emptySet())).sql)
    }
}
