package nl.elegast.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagStepSessionTest {
    @Test
    fun closesAfterFiveSecondsWithoutATouch() {
        val s = TagStepSession(startMs = 1_000)
        assertEquals(5, s.secondsLeft(1_000))
        assertEquals(3, s.secondsLeft(3_500))
        assertEquals(1, s.secondsLeft(5_500))
        assertFalse(s.isExpired(5_999))
        assertTrue(s.isExpired(6_000))
        assertEquals(0, s.secondsLeft(9_000))
    }

    @Test
    fun theFirstTouchStopsTheCountdownForGood() {
        val s = TagStepSession(startMs = 0)
        assertFalse(s.interacted)
        s.touch(4_000)
        assertTrue(s.interacted)
        assertFalse(s.isExpired(60_000))
        assertEquals(5, s.secondsLeft(60_000))
    }

    @Test
    fun typingTickingAndSpeakingStopTheCountdown() {
        for (act in listOf<(TagStepSession) -> Unit>({ it.type("kit", 1_000) }, { it.toggle("t1", 1_000) }, { it.addWords(listOf("garden"), 1_000) })) {
            val s = TagStepSession(startMs = 0)
            act(s)
            assertTrue(s.interacted)
            assertFalse(s.isExpired(60_000))
        }
    }

    @Test
    fun whatWasTypedAndTickedIsKept() {
        val s = TagStepSession(startMs = 0)
        s.type("kitchen plumber", 1_000)
        s.toggle("t1", 2_000)
        s.toggle("t2", 2_500)
        s.toggle("t1", 3_000)
        assertFalse(s.isExpired(8_000))
        assertEquals(TagStepResult("kitchen plumber", listOf("t2")), s.take())
    }

    @Test
    fun nothingIsSavedTwice() {
        val s = TagStepSession(startMs = 0)
        s.type("home", 0)
        assertEquals("home", s.take()?.typed)
        assertNull(s.take())
    }

    @Test
    fun spokenWordsGoAfterTheTypedOnes() {
        val s = TagStepSession(startMs = 0)
        s.addWords(listOf("one", "two"), 0)
        assertEquals("one two", s.typed)
        s.type("typed ", 0)
        s.addWords(listOf("spoken"), 0)
        assertEquals("typed spoken", s.typed)
    }

    @Test
    fun anEmptyEntryIsRecognised() {
        assertTrue(TagStepSession(0).take()!!.isEmpty)
        assertTrue(TagStepResult("  ", emptyList()).isEmpty)
        assertFalse(TagStepResult("", listOf("t")).isEmpty)
    }

    @Test
    fun aRotationKeepsTheEntryAndTheCountdown() {
        val s = TagStepSession(startMs = 0)
        s.type("kitch", 1_000)
        s.toggle("t2", 2_000)

        val restored = TagStepSession.fromSaved(s.toSaved())

        assertEquals("kitch", restored.typed)
        assertEquals(listOf("t2"), restored.picked.toList())
        assertEquals(s.remainingMs(4_000), restored.remainingMs(4_000))
        assertTrue(restored.interacted)
        assertEquals(TagStepResult("kitch", listOf("t2")), restored.take())
    }

    @Test
    fun aRotationAfterTheSaveDoesNotSaveAgain() {
        val s = TagStepSession(startMs = 0)
        s.type("home", 0)
        s.take()

        assertNull(TagStepSession.fromSaved(s.toSaved()).take())
    }
}
