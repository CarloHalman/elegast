package nl.elegast.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import nl.elegast.app.AudioLimits.orNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AudioLimitsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val gb = AudioLimits.BYTES_PER_GB

    @Test
    fun anEmptyFieldMeansNoLimit() {
        assertEquals(LimitInput.NoLimit, AudioLimits.parseGb(""))
        assertEquals(LimitInput.NoLimit, AudioLimits.parseGb("   "))
        assertEquals(LimitInput.NoLimit, AudioLimits.parseMonths(""))
        assertNull(AudioLimits.parseGb("").orNull())
    }

    @Test
    fun aGigabyteIsTheOneOfThePhone() {
        // 1 GB is 1,000,000,000 bytes, as Formatter.formatShortFileSize shows it, for the field and for every text.
        assertEquals(1_000_000_000L, gb)
        assertEquals(10_000_000_000L, AudioLimits.parseGb("10").orNull())
        assertEquals("10", AudioLimits.formatGb(10_000_000_000L))
        assertEquals("10 GB", AudioLimits.formatSize(context, 10_000_000_000L))
        assertEquals("10 GB, 6 months", AudioLimits.summary(context, 10_000_000_000L, 6, false))
    }

    @Test
    fun sizeAcceptsWholeAndDecimalGigabytes() {
        assertEquals(10 * gb, AudioLimits.parseGb("10").orNull())
        assertEquals(gb / 2, AudioLimits.parseGb("0.5").orNull())
        assertEquals(gb / 2, AudioLimits.parseGb("0,5").orNull())
    }

    @Test
    fun sizeRejectsWordsAndNegatives() {
        assertEquals(LimitInput.Invalid, AudioLimits.parseGb("ten"))
        assertEquals(LimitInput.Invalid, AudioLimits.parseGb("-1"))
        assertEquals(LimitInput.Invalid, AudioLimits.parseGb("1e30"))
    }

    @Test
    fun monthsAreWholeAndAtLeastOne() {
        assertEquals(6, AudioLimits.parseMonths("6").orNull())
        assertEquals(LimitInput.Invalid, AudioLimits.parseMonths("0"))
        assertEquals(LimitInput.Invalid, AudioLimits.parseMonths("1.5"))
        assertEquals(LimitInput.Invalid, AudioLimits.parseMonths("-2"))
    }

    @Test
    fun aLowerLimitIsStricterAndNoLimitIsTheLoosest() {
        assertTrue(AudioLimits.isStricter(10 * gb, 5 * gb, 6, 6))
        assertTrue(AudioLimits.isStricter(null, 5 * gb, null, null))
        assertTrue(AudioLimits.isStricter(10 * gb, 10 * gb, 6, 3))
        assertTrue(AudioLimits.isStricter(10 * gb, 10 * gb, null, 12))
        assertFalse(AudioLimits.isStricter(10 * gb, 20 * gb, 6, 12))
        assertFalse(AudioLimits.isStricter(10 * gb, null, 6, null))
        assertFalse(AudioLimits.isStricter(10 * gb, 10 * gb, 6, 6))
    }

    @Test
    fun sizeIsShownWithoutTrailingZeros() {
        assertEquals("10", AudioLimits.formatGb(10 * gb))
        assertEquals("0.5", AudioLimits.formatGb(gb / 2))
        assertEquals("", AudioLimits.formatGb(null))
    }

    @Test
    fun aSavedSizeReadsBackAsTheSameLimit() {
        // The field shows the saved limit with two decimals. Read again, it must be the saved limit, or the
        // screen offers to save a change nobody made.
        for (typed in listOf("1.234", "0.001", "7.777", "2.5", "10")) {
            val saved = AudioLimits.parseGb(typed).orNull()!!
            assertEquals(typed, saved, AudioLimits.parseGb(AudioLimits.formatGb(saved)).orNull())
        }
    }

    @Test
    fun theSummaryNamesWhatIsKept() {
        assertEquals("10 GB, 6 months", AudioLimits.summary(context, 10 * gb, 6, false))
        assertEquals("no size limit, 1 month", AudioLimits.summary(context, null, 1, false))
        assertEquals("10 GB, no time limit", AudioLimits.summary(context, 10 * gb, null, false))
        assertEquals("Audio is not kept", AudioLimits.summary(context, 10 * gb, 6, true))
    }

    @Test
    fun noteSizesAreMegabytesOfAtLeastOne() {
        val mb = AudioLimits.BYTES_PER_MB
        assertEquals(5 * mb, AudioLimits.parseMb("5").orNull())
        assertEquals(1_500_000L, AudioLimits.parseMb("1,5").orNull())
        assertEquals(mb, AudioLimits.parseMb(" 1 ").orNull())
        assertEquals(LimitInput.NoLimit, AudioLimits.parseMb(""))
        for (bad in listOf("0", "0.99", "-1", "abc", "1e999")) assertEquals(bad, LimitInput.Invalid, AudioLimits.parseMb(bad))
        assertEquals("5", AudioLimits.formatMb(5 * mb))
        assertEquals("1.5", AudioLimits.formatMb(1_500_000L))
        assertEquals("", AudioLimits.formatMb(null))
        assertEquals(1_500_000L, AudioLimits.parseMb(AudioLimits.formatMb(1_500_000L)).orNull())
    }

    @Test
    fun theStorageSummaryNamesBothSections() {
        val settings = nl.elegast.core.Settings()
        assertEquals("Audio: 10 GB, 6 months. Notes: no limit", AudioLimits.storageSummary(context, settings))
        assertEquals(
            "Audio: not kept. Notes: 5 MB, no time limit",
            AudioLimits.storageSummary(context, settings.copy(keepNoAudio = true, maxNoteBytes = 5 * AudioLimits.BYTES_PER_MB)),
        )
        assertEquals("no size limit, 1 month", AudioLimits.notesSummary(context, null, 1))
    }

    @Test
    fun theAudioInUseIsShownInTheUnitsOfThePhone() {
        // The phone decides the unit step and the number format, so the screen and the system agree.
        for (bytes in listOf(3 * gb + gb / 5, 10 * gb, 640L * 1_048_576, 0L)) {
            assertEquals(android.text.format.Formatter.formatShortFileSize(context, bytes), AudioLimits.formatSize(context, bytes))
        }
        assertTrue(AudioLimits.formatSize(context, 10 * gb).endsWith("GB"))
        assertTrue(AudioLimits.formatSize(context, 640L * 1_048_576).endsWith("MB"))
    }

    @Test
    fun theBarShowsThePartOfTheSizeLimitInUse() {
        assertEquals(0.32f, AudioLimits.usedFraction(32 * gb / 10, 10 * gb)!!, 0.001f)
        assertEquals(1f, AudioLimits.usedFraction(12 * gb, 10 * gb))
        assertEquals(1f, AudioLimits.usedFraction(0, 0))
        assertNull(AudioLimits.usedFraction(3 * gb, null))
    }

    @Test
    fun aLowerSizeLimitDeletesWhatIsOverIt() {
        val gb = AudioLimits.BYTES_PER_GB
        assertEquals(gb, AudioLimits.overLimit(3 * gb, 2 * gb))
        assertEquals(null, AudioLimits.overLimit(3 * gb, 5 * gb))
        assertEquals(null, AudioLimits.overLimit(3 * gb, null))
        assertEquals(null, AudioLimits.overLimit(null, gb))
    }
}
