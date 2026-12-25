package nl.voicenotes.core

import nl.voicenotes.core.internal.LanguageCheck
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
}
