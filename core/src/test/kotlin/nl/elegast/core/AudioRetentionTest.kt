package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.CorruptDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Audio retention and keep no audio delete only audio, and only of notes whose text is saved. Damaged database copies go by the age limit. */
class AudioRetentionTest {
    @get:Rule
    internal val f = PipelineFixture()

    /** A damaged database set aside [daysAgo] days ago, with a side file. Gives its main file. */
    private fun damagedCopy(daysAgo: Long): File {
        val stamp = PipelineFixture.NOW - daysAgo * PipelineFixture.DAY
        f.database.writeText("notes of $daysAgo days ago")
        File(f.database.path + "-wal").writeText("wal")
        CorruptDatabase.setAside(f.database.path, stamp)
        return File(f.root, "elegast.db.corrupt-$stamp")
    }

    @Test
    fun aDamagedCopyGoesByTheAgeLimitAlsoWithNoAudioLeft() = runBlocking {
        val old = damagedCopy(daysAgo = 200)
        val fresh = damagedCopy(daysAgo = 10)

        f.pipeline.cleanupAudio(null, 6, keepNoAudio = false)

        assertFalse(old.exists())
        assertFalse(File(old.path + "-wal").exists())
        assertTrue(fresh.isFile)
        assertTrue(File(fresh.path + "-wal").isFile)
    }

    @Test
    fun aDamagedCopyGoesByTheAgeLimitAlsoWhenNoAudioIsKept() = runBlocking {
        val old = damagedCopy(daysAgo = 200)

        f.pipeline.cleanupAudio(null, 6, keepNoAudio = true)

        assertFalse(old.exists())
    }

    @Test
    fun aDamagedCopyStaysWithoutAnAgeLimit() = runBlocking {
        val old = damagedCopy(daysAgo = 4000)

        f.pipeline.cleanupAudio(0, null, keepNoAudio = false)
        f.pipeline.cleanupAudio(null, null, keepNoAudio = true)

        assertTrue(old.isFile)
    }

    @Test
    fun keepNoAudioWaitsUntilTheTranscriptIsSaved() = runBlocking {
        val opus = f.opus("n1")
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"), audio = opus)

        f.pipeline.cleanupAudio(null, null, keepNoAudio = true)
        assertTrue(opus.isFile)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = true) { PipelineFixture.SPEECH }
        f.pipeline.cleanupAudio(null, null, keepNoAudio = true)

        assertFalse(opus.exists())
        val note = f.dao.note("n1")
        assertEquals(null, note.audioPath)
        assertTrue(note.audioRemoved)
        assertEquals("Buy milk today", f.dao.getSegments("n1").single().text)
    }

    @Test
    fun keepNoAudioKeepsTheAudioOfANoteWithoutText() = runBlocking {
        // The voice detector found no speech. Deleting the audio would leave nothing of the note.
        val opus = f.opus("n1")
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"), audio = opus)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = true) { PipelineFixture.SILENCE }
        f.pipeline.cleanupAudio(null, null, keepNoAudio = true)

        assertEquals("done", f.status("n1"))
        assertTrue(opus.isFile)
        assertFalse(f.dao.note("n1").audioRemoved)
    }

    @Test
    fun theLimitsKeepTheAudioOfANoteWithoutText() = runBlocking {
        val opus = f.opus("old")
        f.row("old", NoteStatus.DONE, audio = opus, createdAt = PipelineFixture.NOW - 400 * PipelineFixture.DAY, title = "(no speech)")

        f.pipeline.cleanupAudio(0, 1, keepNoAudio = false)

        assertTrue(opus.isFile)
    }

    @Test
    fun theLimitsKeepTheAudioOfANoteReadAfterARetry() = runBlocking {
        val day = PipelineFixture.DAY
        val opus = f.opus("old")
        f.row("old", NoteStatus.FAILED, pcm = f.pcm("old"), audio = opus, createdAt = PipelineFixture.NOW - 400 * day)
        f.row("new", NoteStatus.DONE, audio = f.opus("new"), createdAt = PipelineFixture.NOW - 10 * day)
        f.addText("new")

        assertTrue(f.pipeline.retry("old"))
        f.pipeline.transcribe(f.dao.note("old"), keepNoAudio = false) { PipelineFixture.SPEECH }
        f.now += 2 * 60_000
        f.pipeline.cleanupAudio(null, 6, keepNoAudio = false)

        // Its age counts from the end of its reading, so its audio stays as that of a new note does.
        assertTrue(opus.isFile)

        // Keep no audio still removes it at once.
        f.pipeline.cleanupAudio(null, null, keepNoAudio = true)
        assertFalse(opus.exists())
    }

    @Test
    fun theLimitsKeepTheAudioOfANoteEditedByHand() = runBlocking {
        val old = PipelineFixture.NOW - 400 * PipelineFixture.DAY
        val edited = f.opus("edited")
        val plain = f.opus("plain")
        f.row("edited", NoteStatus.DONE, audio = edited, createdAt = old).also { f.dao.notes["edited"] = it.copy(textEdited = true) }
        f.row("plain", NoteStatus.DONE, audio = plain, createdAt = old)
        f.addText("edited")
        f.addText("plain")

        // The size limit is zero: the audio of the plain note goes, the edited one stays.
        f.pipeline.cleanupAudio(0, 1, keepNoAudio = false)

        assertTrue(edited.isFile)
        assertFalse(f.dao.note("edited").audioRemoved)
        assertFalse(plain.exists())
        assertTrue(f.dao.note("plain").audioRemoved)
    }

    @Test
    fun keepNoAudioStillRemovesTheAudioOfANoteEditedByHand() = runBlocking {
        val edited = f.opus("edited")
        f.row("edited", NoteStatus.DONE, audio = edited).also { f.dao.notes["edited"] = it.copy(textEdited = true) }
        f.addText("edited")

        f.pipeline.cleanupAudio(null, null, keepNoAudio = true)

        assertFalse(edited.exists())
    }

    @Test
    fun theLimitsNeverTouchPendingFailedOrTranscribingNotes() = runBlocking {
        val old = PipelineFixture.NOW - 400 * PipelineFixture.DAY
        for ((id, status) in listOf("p" to NoteStatus.PENDING, "f" to NoteStatus.FAILED, "t" to NoteStatus.TRANSCRIBING)) {
            f.row(id, status, audio = f.opus(id), createdAt = old)
        }

        f.pipeline.cleanupAudio(0, 1, keepNoAudio = true)

        for (id in listOf("p", "f", "t")) assertTrue(id, f.file("$id.ogg").isFile)
    }

    @Test
    fun theLimitsDeleteOnlyAudioOldestFirst() = runBlocking {
        val month = 31 * PipelineFixture.DAY
        for ((id, age) in listOf("a" to 3, "b" to 2, "c" to 1)) {
            f.row(id, NoteStatus.DONE, audio = f.opus(id), createdAt = PipelineFixture.NOW - age * month)
            f.addText(id)
        }

        // Older than two months goes, then the oldest until the rest fits in the size.
        f.pipeline.cleanupAudio(f.file("c.ogg").length(), 2, keepNoAudio = false)

        assertEquals(listOf(false, false, true), listOf("a", "b", "c").map { f.file("$it.ogg").exists() })
        assertEquals(3, f.dao.notes.size)
        assertEquals(3, f.dao.segments.size)
    }

    @Test
    fun keepNoAudioLeavesNoRawRecordingOfATranscribedNote() = runBlocking {
        // The encoder failed, so the raw recording was the only audio.
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = true) { PipelineFixture.SPEECH }

        assertFalse(pcm.exists())
        assertEquals(null, f.dao.note("n1").pcmPath)
        assertEquals("done", f.status("n1"))
    }

    private fun doneWithText(id: String, createdAt: Long) {
        f.row(id, NoteStatus.DONE, audio = f.opus(id), createdAt = createdAt)
        f.addText(id)
    }

    @Test
    fun aClockSetAheadKeepsFreshAudio() = runBlocking {
        doneWithText("fresh", PipelineFixture.NOW - PipelineFixture.DAY)
        f.now = PipelineFixture.NOW + 2 * 365 * PipelineFixture.DAY

        f.pipeline.cleanupAudio(null, 6, keepNoAudio = false)

        assertTrue(f.file("fresh.ogg").isFile)
    }

    @Test
    fun aNoteRecordedWhileTheClockWasBehindKeepsItsAudio() = runBlocking {
        doneWithText("before", PipelineFixture.NOW - 10 * PipelineFixture.DAY)
        // Recorded after the note above, with a clock three years behind.
        doneWithText("after", PipelineFixture.NOW - 3 * 365 * PipelineFixture.DAY)

        f.pipeline.cleanupAudio(null, 6, keepNoAudio = false)

        assertTrue(f.file("after.ogg").isFile)
        assertTrue(f.file("before.ogg").isFile)
    }

    @Test
    fun theAgeLimitStillDeletesAudioOlderThanTheNewestNoteByTheLimit() = runBlocking {
        doneWithText("old", PipelineFixture.NOW - 200 * PipelineFixture.DAY)
        doneWithText("new", PipelineFixture.NOW - 2 * PipelineFixture.DAY)

        f.pipeline.cleanupAudio(null, 6, keepNoAudio = false)

        assertFalse(f.file("old.ogg").exists())
        assertTrue(f.file("new.ogg").isFile)
    }
}
