package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.NoteSize
import nl.elegast.core.internal.SegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The note limits delete whole notes, the one way the app destroys words. They take exactly the oldest notes over a
 * limit, as a delete by hand does, and never a note that is not plainly finished.
 */
class NoteLimitsTest {
    @get:Rule
    internal val f = PipelineFixture()

    private val day = PipelineFixture.DAY
    private val now = PipelineFixture.NOW

    /** A done note with text and an audio file, recorded [daysAgo] days ago. */
    private fun done(id: String, daysAgo: Long, text: String = "text $id") {
        f.row(id, NoteStatus.DONE, audio = f.opus(id), createdAt = now - daysAgo * day, title = "")
        runBlocking { f.dao.insertSegments(listOf(SegmentEntity(noteId = id, index = 0, startMs = 0, endMs = 1000, speaker = null, paragraphBreak = true, text = text))) }
    }

    /** A part added to note [owner], with its own audio file. */
    private fun part(id: String, owner: String, status: NoteStatus, createdAt: Long = now - 300 * day, durationMs: Long = 1000) {
        val row = f.row(id, status, audio = f.opus(id), createdAt = createdAt)
        f.dao.notes[id] = row.copy(appendTo = owner, durationMs = durationMs)
    }

    /** A note that failed to read, recorded [daysAgo] days ago, with its raw recording kept. */
    private fun failed(id: String, daysAgo: Long) {
        f.row(id, NoteStatus.FAILED, pcm = f.pcm(id), createdAt = now - daysAgo * day)
    }

    /** Retries note [id] and reads it, as Retry does, then lets the minute after the reading pass. */
    private fun retryAndRead(id: String) = runBlocking {
        assertTrue(f.pipeline.retry(id))
        f.pipeline.transcribe(f.dao.note(id), keepNoAudio = false) { PipelineFixture.SPEECH }
        assertEquals("done", f.status(id))
        f.now += 2 * 60_000
    }

    private fun ids(): Set<String> = f.dao.notes.keys

    private fun size(id: String): Long = runBlocking { NoteSize.of(f.dao.storedNotes().single { it.id == id }) }

    private fun cleanup(maxBytes: Long?, maxAgeMonths: Int?, activeId: String? = null): List<String> =
        runBlocking { f.pipeline.cleanupNotes(maxBytes, maxAgeMonths, activeId) }

    @Test
    fun withoutLimitsNothingIsDeleted() {
        done("old", 2000)
        assertEquals(emptyList<String>(), cleanup(null, null))
        assertEquals(setOf("old"), ids())
    }

    @Test
    fun theAgeLimitDeletesExactlyTheNotesOlderThanIt() {
        done("a", 400)
        done("b", 200)
        done("c", 170)
        done("d", 10)

        // Age counts up to the newest note, d of 15 December 2026, so 6 months back is 15 June: a and b are older, c is not.
        assertEquals(listOf("a", "b"), cleanup(null, 6))

        assertEquals(setOf("c", "d"), ids())
        assertFalse(f.file("a.ogg").exists())
        assertFalse(f.file("b.ogg").exists())
        assertTrue(f.file("c.ogg").isFile)
        assertTrue(f.dao.segments.none { it.noteId == "a" || it.noteId == "b" })
    }

    @Test
    fun theSizeLimitDeletesTheOldestNotesUntilTheRestFits() {
        done("a", 30)
        done("b", 20)
        done("c", 10)
        done("d", 5)
        val total = listOf("a", "b", "c", "d").sumOf { size(it) }

        // One byte over what b, c and d take: a and b must go, and nothing newer.
        val limit = size("c") + size("d") + size("b") - 1
        assertEquals(listOf("a", "b"), cleanup(limit, null))
        assertEquals(setOf("c", "d"), ids())

        // A limit the rest fits in deletes nothing more.
        assertEquals(emptyList<String>(), cleanup(total, null))
        assertEquals(setOf("c", "d"), ids())
    }

    @Test
    fun aNoteThatIsNotFinishedIsNeverDeleted() {
        val old = now - 400 * day
        f.row("recording", NoteStatus.RECORDING, pcm = f.pcm("recording"), createdAt = old)
        f.row("pending", NoteStatus.PENDING, pcm = f.pcm("pending"), createdAt = old)
        f.row("reading", NoteStatus.TRANSCRIBING, pcm = f.pcm("reading"), createdAt = old)
        f.row("failed", NoteStatus.FAILED, pcm = f.pcm("failed"), createdAt = old)
        done("finished", 400)

        // No size at all and one month: only the finished note may go.
        assertEquals(listOf("finished"), cleanup(0, 1))

        assertEquals(setOf("recording", "pending", "reading", "failed"), ids())
        listOf("recording", "pending", "reading", "failed").forEach { assertTrue(f.file("$it.pcm").isFile) }
    }

    @Test
    fun aNoteThatIsKeptStaysAndStillCounts() {
        done("old", 300)
        done("kept", 200)
        done("new", 10)

        // The kept note is older than the limit too, but stays.
        assertEquals(listOf("old"), runBlocking { f.pipeline.notesOverLimits(null, 6, keep = setOf("kept")) })
        // Its size still counts: with room for one note, the newer notes go in its place.
        assertEquals(listOf("old", "new"), runBlocking { f.pipeline.notesOverLimits(size("new"), null, keep = setOf("kept")) })
    }

    @Test
    fun aNoteWithAnAddedPartThatIsNotDoneStays() {
        for ((i, status) in listOf(NoteStatus.RECORDING, NoteStatus.PENDING, NoteStatus.TRANSCRIBING, NoteStatus.FAILED).withIndex()) {
            done("n$i", 400)
            part("p$i", "n$i", status)
        }
        done("whole", 400)
        part("pw", "whole", NoteStatus.DONE)

        assertEquals(listOf("whole"), cleanup(0, 1))

        // The note whose parts are all done went with its part and every file of both.
        assertEquals(setOf("n0", "p0", "n1", "p1", "n2", "p2", "n3", "p3"), ids())
        assertFalse(f.file("whole.ogg").exists())
        assertFalse(f.file("pw.ogg").exists())
        (0..3).forEach { assertTrue(f.file("p$it.ogg").isFile) }
    }

    @Test
    fun aNoteThatEndedInTheLastMinuteStays() {
        done("old", 400)
        // Recorded for 50 seconds, ended 30 seconds ago.
        f.row("fresh", NoteStatus.DONE, audio = f.opus("fresh"), createdAt = now - 80_000).also { f.dao.notes["fresh"] = it.copy(durationMs = 50_000) }
        f.addText("fresh")
        // Ended 61 seconds ago.
        f.row("minute", NoteStatus.DONE, audio = f.opus("minute"), createdAt = now - 62_000).also { f.dao.notes["minute"] = it.copy(durationMs = 1_000) }
        f.addText("minute")
        // An old note whose part was added and read 20 seconds ago.
        done("added", 300)
        part("pa", "added", NoteStatus.DONE, createdAt = now - 25_000, durationMs = 5_000)

        assertEquals(listOf("old", "minute"), cleanup(0, null))
        assertEquals(setOf("fresh", "added", "pa"), ids())
    }

    @Test
    fun aNoteReadAfterARetryIsNotDeletedByTheAgeLimit() {
        failed("old", 400)
        done("new", 10)
        assertEquals(emptyList<String>(), runBlocking { f.pipeline.notesOverLimits(null, 6) })

        retryAndRead("old")

        // Its age counts from the end of its reading, not from its recording.
        assertEquals(emptyList<String>(), cleanup(null, 6))
        assertEquals(setOf("old", "new"), ids())
    }

    @Test
    fun aNoteReadAfterARetryCountsAsTheNewestForTheSizeLimit() {
        failed("old", 400)
        done("a", 30)
        done("b", 10)
        retryAndRead("old")
        val total = listOf("old", "a", "b").sumOf { size(it) }

        // One byte over what all take: the oldest note goes, not the one just read.
        assertEquals(listOf("a"), cleanup(total - 1, null))
        assertEquals(setOf("old", "b"), ids())
    }

    @Test
    fun aNoteWhosePartIsReadAfterARetryIsNotDeletedByTheAgeLimit() {
        done("owner", 400)
        f.row("p", NoteStatus.FAILED, pcm = f.pcm("p"), createdAt = now - 400 * day).also { f.dao.notes["p"] = it.copy(appendTo = "owner") }
        done("new", 10)

        retryAndRead("p")

        assertEquals(emptyList<String>(), cleanup(null, 6))
        assertEquals(setOf("owner", "p", "new"), ids())
    }

    @Test
    fun aReadingWithTheClockSetAheadDoesNotMakeOtherNotesOld() {
        failed("c", 300)
        done("a", 40)
        done("b", 5)
        // The clock jumps two years ahead while c is read. Age still counts up to the newest recording, b.
        f.now = now + 730 * day
        retryAndRead("c")

        assertEquals(listOf("a"), cleanup(null, 1))
    }

    @Test
    fun theNoteBeingRecordedAndTheNoteItIsAddedToStay() {
        done("owner", 400)
        part("live", "owner", NoteStatus.RECORDING, createdAt = now - 10_000)
        f.row("new", NoteStatus.RECORDING, pcm = f.pcm("new"), createdAt = now - 400 * day)
        done("other", 400)

        assertEquals(listOf("other"), cleanup(0, 1, activeId = "new"))
        assertEquals(setOf("owner", "live", "new"), ids())
        assertTrue(f.file("new.pcm").isFile)
    }

    @Test
    fun everyFileOfADeletedNoteGoesAsWithADeleteByHand() {
        done("old", 400)
        f.file("old.mode").writeText("note")
        f.file("old.wav").writeBytes(ByteArray(100))
        File(f.cache, "decoded-old.pcm").writeBytes(ByteArray(100))
        done("new", 10)

        cleanup(null, 6)

        // A file left behind would come back as a note at the next start.
        assertEquals(listOf("new.ogg"), f.recordings.list()!!.toList())
        assertFalse(File(f.cache, "decoded-old.pcm").exists())
        val restarted = f.restartWith(f.dao.copy())
        runBlocking { restarted.pipeline.recover(null) }
        assertEquals(setOf("new"), restarted.dao.notes.keys)
    }

    @Test
    fun theCountForTheQuestionIsWhatIsDeleted() {
        done("a", 400)
        done("b", 300)
        done("c", 10)
        f.row("pending", NoteStatus.PENDING, pcm = f.pcm("pending"), createdAt = now - 500 * day)

        val asked = runBlocking { f.pipeline.notesOverLimits(null, 6) }
        assertEquals(setOf("a", "b", "c", "pending"), ids())

        assertEquals(asked, cleanup(null, 6))
        assertEquals(listOf("a", "b"), asked)
    }

    @Test
    fun aClockSetAheadDoesNotMakeTheNotesOld() {
        done("a", 40)
        done("b", 5)
        // The clock jumps two years ahead. Age counts up to the newest note, so only a, 35 days before b, is a month old.
        f.now = now + 730 * day

        assertEquals(listOf("a"), cleanup(null, 1))
    }

    @Test
    fun manyNotesAreDeletedInBatches() {
        (0 until 250).forEach { done("n$it", 400L + it) }
        done("new", 10)

        assertEquals(250, cleanup(null, 6).size)
        assertEquals(setOf("new"), ids())
    }

    @Test
    fun theSizeOfANoteIsItsTextInBytesAndAShareForEachRow() {
        // "é" takes two bytes in UTF-8.
        done("n1", 10, text = "café")
        f.dao.notes["n1"] = f.dao.note("n1").copy(title = "café")
        part("p1", "n1", NoteStatus.DONE)

        assertEquals(5L + 5L + 2 * NoteSize.ROW_BYTES + NoteSize.PARAGRAPH_BYTES, size("n1"))
        // A part is no note of its own: it counts with its note.
        assertEquals(listOf("n1"), runBlocking { f.dao.storedNotes().map { it.id } })
    }
}
