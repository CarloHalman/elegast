package nl.elegast.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import nl.elegast.core.FailureReason
import nl.elegast.core.ShareProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class FailureTextTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun everyReasonHasAText() {
        for (reason in FailureReason.entries) {
            val text = failureText(context, reason, args = listOf("a", "b"), count = 2)
            assertTrue("$reason", text.isNotBlank())
        }
    }

    @Test fun aMissingCodeSaysSomethingWentWrong() {
        assertEquals("Something went wrong", failureText(context, null))
        assertEquals("Something went wrong", failureText(context, FailureReason.UNKNOWN))
    }

    @Test fun theNamesAndCountsAreFilledIn() {
        assertEquals("\"work\" is already a name of the tag \"Job\"", failureText(context, FailureReason.ALIAS_TAKEN, listOf("work", "Job")))
        assertEquals("2 notes have no audio file left, so they have none in the export", failureText(context, ShareProblem(FailureReason.EXPORT_AUDIO_MISSING, 2, "x")))
    }

    @Test fun theCrashMessageNamesHowOftenTheAppStopped() {
        assertEquals("The transcription stopped the app 3 times. Retry it, or delete the note.", failureText(context, FailureReason.TRANSCRIPTION_CRASHED, count = 3))
    }

    @Test @Config(qualifiers = "nl") fun theCrashMessageFollowsTheDutchPhone() {
        assertEquals("Het uitschrijven heeft de app 3 keer gestopt. Probeer het opnieuw of verwijder de notitie.", failureText(context, FailureReason.TRANSCRIPTION_CRASHED, count = 3))
    }

    @Test @Config(qualifiers = "es") fun theCrashMessageFollowsTheSpanishPhone() {
        assertEquals("La transcripción detuvo la app 3 veces. Reinténtala o elimina la nota.", failureText(context, FailureReason.TRANSCRIPTION_CRASHED, count = 3))
    }

    @Test @Config(qualifiers = "nl") fun theTextFollowsThePhoneLanguage() {
        assertEquals("Geen internetverbinding", failureText(context, FailureReason.NO_NETWORK))
    }

    @Test @Config(qualifiers = "es") fun theTextFollowsTheSpanishPhone() {
        assertEquals("Sin conexión a internet", failureText(context, FailureReason.NO_NETWORK))
    }
}
