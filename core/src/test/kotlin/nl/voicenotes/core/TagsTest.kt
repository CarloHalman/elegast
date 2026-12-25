package nl.voicenotes.core

import nl.voicenotes.core.internal.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TagsTest {
    @Test
    fun foldIgnoresCase() {
        assertEquals(Tags.fold("Work"), Tags.fold("wORK"))
    }

    @Test
    fun foldKeepsAccents() {
        assertNotEquals(Tags.fold("Caf\u00e9"), Tags.fold("Cafe"))
        assertEquals(Tags.fold("Caf\u00e9"), Tags.fold("CAF\u00c9"))
    }

    @Test
    fun foldJoinsComposedAndDecomposedLetters() {
        assertEquals(Tags.fold("caf\u00e9"), Tags.fold("cafe\u0301"))
    }

    @Test
    fun foldUsesCompatibilityForms() {
        assertEquals("fi", Tags.fold("\ufb01"))
        assertEquals("abc", Tags.fold("\uff21\uff22\uff23"))
    }

    @Test
    fun foldFullyFoldsSharpS() {
        assertEquals(Tags.fold("STRASSE"), Tags.fold("Stra\u00dfe"))
    }

    @Test
    fun typedInputSplitsOnSpacesAndCommas() {
        assertEquals(listOf("one", "two", "three", "four"), Tags.typedWords(" one, two  three,,four ,"))
        assertEquals(emptyList<String>(), Tags.typedWords(" , "))
    }

    @Test
    fun spokenWordsLoseCaseAndPunctuation() {
        assertEquals(listOf("work", "ideas", "caf\u00e9", "2026"), Tags.spokenWords("Work, ideas. Caf\u00e9! 2026?"))
        assertEquals(emptyList<String>(), Tags.spokenWords("... ?"))
    }
}
