package nl.elegast.core

import nl.elegast.core.internal.LanguageCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageCheckTest {
    @Test
    fun englishText() {
        assertEquals("en", LanguageCheck.detect("I think that we should call the dealer about the car and then it will be fine."))
    }

    @Test
    fun dutchText() {
        assertEquals("nl", LanguageCheck.detect("Ik denk dat we de garage moeten bellen over de auto, want het is niet goed."))
    }

    @Test
    fun emptyAndTooShortTextIsUnsure() {
        assertNull(LanguageCheck.detect(""))
        assertNull(LanguageCheck.detect("hello"))
        assertNull(LanguageCheck.detect("Remember the milk"))
    }

    @Test
    fun wordsOfNeitherLanguageAreUnsure() {
        assertNull(LanguageCheck.detect("Kubernetes Postgres Grafana Prometheus"))
    }

    @Test
    fun aMixedTextWithCloseCountsIsUnsure() {
        assertNull(LanguageCheck.detect("de the het and een with"))
    }

    @Test
    fun caseAndPunctuationDoNotMatter() {
        assertEquals("nl", LanguageCheck.detect("IK, DE: een!"))
    }

    @Test
    fun aCurlyApostropheCountsLikeAStraightOne() {
        assertEquals("en", LanguageCheck.detect("I don\u2019t know, it\u2019s fine"))
        assertEquals(LanguageCheck.detect("I don't know, it's fine"), LanguageCheck.detect("I don\u2019t know, it\u2019s fine"))
        assertEquals("nl", LanguageCheck.detect("Dat is zo\u2019n goed idee, ik heb er zo\u2019n zin in"))
        assertEquals("nl", LanguageCheck.detect("Dat is zo'n goed idee, ik heb er zo'n zin in"))
    }
}
