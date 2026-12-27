package nl.elegast.core

import java.io.IOException
import java.net.UnknownHostException
import nl.elegast.core.internal.Failures
import nl.elegast.core.internal.FailureException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FailureReasonTest {
    @Test
    fun aMissingNetworkIsToldFromOtherFailures() {
        assertEquals(FailureReason.NO_NETWORK, Failures.reasonOf(UnknownHostException("Unable to resolve host \"example.org\"")))
        assertEquals(FailureReason.NO_NETWORK, Failures.reasonOf(IOException("wrapped", java.net.ConnectException("refused"))))
        assertEquals(FailureReason.NO_SPACE, Failures.reasonOf(IOException("write failed: No space left on device")))
        assertEquals(FailureReason.UNKNOWN, Failures.reasonOf(IllegalStateException("odd")))
        assertEquals(FailureReason.SAVE_FAILED, Failures.reasonOf(IllegalStateException("odd"), FailureReason.SAVE_FAILED))
    }

    @Test
    fun aFailureThatKnowsItsReasonKeepsIt() {
        assertEquals(FailureReason.TOO_LARGE, Failures.reasonOf(FailureException(FailureReason.TOO_LARGE, "big")))
    }

    @Test
    fun aStoredErrorKeepsItsCodeAndItsRawText() {
        val stored = Failures.store(FailureReason.NO_SPACE, "write failed: No space left")

        assertEquals(FailureReason.NO_SPACE, Failures.reasonOfStored(stored))
        assertEquals("write failed: No space left", Failures.rawOfStored(stored))
    }

    @Test
    fun anErrorFromAnOlderBuildReadsAsUnknown() {
        assertEquals(FailureReason.UNKNOWN, Failures.reasonOfStored("Unable to resolve host"))
        assertEquals("Unable to resolve host", Failures.rawOfStored("Unable to resolve host"))
        assertEquals(FailureReason.UNKNOWN, Failures.reasonOfStored("Nothing: but not a code"))
        assertNull(Failures.reasonOfStored(null))
        assertNull(Failures.rawOfStored(null))
    }

    @Test
    fun aMeetingSavedWithoutLabelsBeforeTheCodesKeepsItsReason() {
        val old = "The text has no speaker labels: no speakers were found"

        assertEquals(FailureReason.NO_SPEAKER_LABELS, Failures.reasonOfStored(old))
        assertEquals(old, Failures.rawOfStored(old))
    }

    @Test
    fun theCrashMessageCarriesItsCode() {
        val stored = Failures.crashed(3)

        assertEquals(FailureReason.TRANSCRIPTION_CRASHED, Failures.reasonOfStored(stored))
        assertEquals(3, Failures.countOfStored(stored))
        assertEquals("The transcription stopped the app 3 times. Retry it, or delete the note.", Failures.rawOfStored(stored))
        // The message of an older build had no code and still counts.
        assertEquals(FailureReason.TRANSCRIPTION_CRASHED, Failures.reasonOfStored("The transcription stopped the app 2 times. Retry it, or delete the note."))
        assertEquals(2, Failures.countOfStored("The transcription stopped the app 2 times. Retry it, or delete the note."))
        assertEquals(0, Failures.countOfStored(Failures.store(FailureReason.NO_SPACE, "x")))
    }
}
