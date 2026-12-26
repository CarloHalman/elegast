package nl.elegast.core

import java.io.File
import java.time.ZoneId
import nl.elegast.core.internal.AudioFile
import nl.elegast.core.internal.Retention
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RetentionTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(id: String, day: Int, size: Long, deletable: Boolean = true) = AudioFile(id, day * 86_400_000L, size, deletable)

    private val files = listOf(file("c", 3, 100), file("a", 1, 100), file("d", 4, 100), file("b", 2, 100))

    @Test
    fun noLimitsDeleteNothing() {
        assertEquals(emptyList<String>(), Retention.select(files, null, null))
    }

    @Test
    fun withinLimitsDeleteNothing() {
        assertEquals(emptyList<String>(), Retention.select(files, 400, 0))
    }

    @Test
    fun sizeLimitDeletesTheOldestFirstUntilItHolds() {
        assertEquals(listOf("a", "b"), Retention.select(files, 200, null))
        assertEquals(listOf("a"), Retention.select(files, 300, null))
    }

    @Test
    fun aZeroSizeLimitDeletesEverythingDeletable() {
        assertEquals(listOf("a", "b", "c", "d"), Retention.select(files, 0, null))
    }

    @Test
    fun ageLimitDeletesWhatIsOlderThanTheCutoff() {
        assertEquals(listOf("a", "b"), Retention.select(files, null, 3 * 86_400_000L))
    }

    @Test
    fun bothLimitsCombine() {
        // The age limit removes a. The total is then 300, so the size limit removes b as well.
        assertEquals(listOf("a", "b"), Retention.select(files, 200, 2 * 86_400_000L))
        // The age limit alone already brings the total under the size limit.
        assertEquals(listOf("a", "b"), Retention.select(files, 500, 3 * 86_400_000L))
    }

    @Test
    fun filesThatAreNotDeletableStayButStillCount() {
        val mixed = listOf(file("a", 1, 100, deletable = false), file("b", 2, 100), file("c", 3, 100))
        assertEquals(listOf("b", "c"), Retention.select(mixed, 100, null))
        assertEquals(listOf("b"), Retention.select(mixed, null, 3 * 86_400_000L))
    }

    @Test
    fun keepNoAudioDeletesEveryDeletableFileWhateverTheLimits() {
        assertEquals(listOf("a", "b", "c", "d"), Retention.select(files, null, null, keepNoAudio = true))
        assertEquals(listOf("a", "b", "c", "d"), Retention.select(files, 1_000_000, 0, keepNoAudio = true))
        val mixed = listOf(file("a", 1, 100, deletable = false), file("b", 2, 100))
        assertEquals(listOf("b"), Retention.select(mixed, null, null, keepNoAudio = true))
    }

    @Test
    fun editedFilesAreLeftByTheLimitsButStillCount() {
        val mixed = listOf(
            AudioFile("a", 1 * 86_400_000L, 100, deletable = true, edited = true),
            AudioFile("b", 2 * 86_400_000L, 100, deletable = true),
            AudioFile("c", 3 * 86_400_000L, 100, deletable = true),
        )
        // The age limit would take a and b: a was edited.
        assertEquals(listOf("b"), Retention.select(mixed, null, 3 * 86_400_000L))
        // The size limit goes past a to the next oldest, and stops when it has taken everything it may.
        assertEquals(listOf("b"), Retention.select(mixed, 200, null))
        assertEquals(listOf("b", "c"), Retention.select(mixed, 0, null))
    }

    @Test
    fun keepNoAudioStillRemovesTheAudioOfEditedNotes() {
        val edited = listOf(AudioFile("a", 86_400_000L, 100, deletable = true, edited = true), AudioFile("b", 2 * 86_400_000L, 100, deletable = true))
        assertEquals(listOf("a", "b"), Retention.select(edited, null, null, keepNoAudio = true))
    }

    @Test
    fun keepNoAudioOffChangesNothing() {
        assertEquals(emptyList<String>(), Retention.select(files, null, null, keepNoAudio = false))
    }

    @Test
    fun cutoffIsSixCalendarMonthsBack() {
        val utc = ZoneId.of("UTC")
        val now = 1_798_204_053_000L // 2026-12-25T13:07:33Z
        assertEquals(1_782_392_853_000L, Retention.cutoff(now, 6, utc)) // 2026-06-25T13:07:33Z
    }

    @Test
    fun theAudioInUseIsTheSizeOfTheKeptFilesTogether() {
        val dir = tmp.root
        val ogg = File(dir, "n1.ogg").also { it.writeBytes(ByteArray(3_000)) }
        val wav = File(dir, "n2.wav").also { it.writeBytes(ByteArray(44 + 1_000)) }
        val lost = File(dir, "n3.ogg")

        assertEquals(4_044L, Retention.totalBytes(listOf(ogg.path, wav.path, lost.path)))
        assertEquals(0L, Retention.totalBytes(emptyList()))
    }
}
