package nl.elegast.core

import nl.elegast.core.internal.NoteEntity
import nl.elegast.core.internal.toSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The summary names the kept audio file, so a screen can play it. */
class NoteAudioPathTest {
    private fun entity(audioPath: String?, removed: Boolean = false) = NoteEntity(
        id = "n1", createdAt = 0, utcOffsetSeconds = 0, durationMs = 1000, mode = "quick", language = null, title = "t",
        audioPath = audioPath, pcmPath = null, status = "done", error = null, audioRemoved = removed,
    )

    @Test
    fun theSummaryCarriesThePathOfTheKeptAudio() {
        assertEquals("/files/recordings/n1.ogg", entity("/files/recordings/n1.ogg").toSummary(null).audioPath)
    }

    @Test
    fun aNoteWithoutKeptAudioHasNoPath() {
        assertNull(entity(null).toSummary(null).audioPath)
        assertNull(entity(null, removed = true).toSummary(null).audioPath)
    }
}
