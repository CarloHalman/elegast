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
}
