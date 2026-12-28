package nl.elegast.core

import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.Export
import nl.elegast.core.internal.NoteEntity
import nl.elegast.core.internal.PART_INDEX_BLOCK
import nl.elegast.core.internal.SegmentEntity
import nl.elegast.core.internal.toNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A recording added to a note: its words go to the end of that note, its audio stays a file of its own, nothing is lost. */
class AppendNoteTest {
    @get:Rule
    internal val f = PipelineFixture()

    /** A done note "n1" of [seconds] with one paragraph per text, its audio kept. */
    private fun doneNote(vararg texts: String, seconds: Int = 2, mode: NoteMode = NoteMode.NOTE) = runBlocking {
        f.dao.insertNote(
            NoteEntity(
                id = "n1", createdAt = PipelineFixture.NOW - 60_000, utcOffsetSeconds = 0, durationMs = seconds * 1000L, mode = mode.id, language = "en",
                title = texts.first(), audioPath = f.opus("n1", seconds).path, pcmPath = null, status = "done", error = null,
            ),
        )
        f.dao.insertSegments(texts.mapIndexed { i, t -> SegmentEntity(noteId = "n1", index = i, startMs = i * 1000L, endMs = i * 1000L + 900, speaker = null, paragraphBreak = true, text = t) })
    }

    private var clock = PipelineFixture.NOW

    /** Records part [id] to note "n1" and stops it, as the recorder does. */
    private fun recordPart(id: String, seconds: Int = 1, mode: NoteMode = NoteMode.NOTE) = runBlocking {
        val pcm = f.pipeline.startNote(id, ++clock, 0, mode, appendTo = "n1")
        pcm.writeBytes(ByteArray(seconds * 32_000) { 1 })
        assertTrue(f.pipeline.finishRecording(id, null))
    }

    private fun readPart(id: String, result: nl.elegast.core.internal.TranscriptResult = PipelineFixture.SPEECH, speakers: (suspend (File) -> List<nl.elegast.core.internal.SpeakerTurn>)? = null) = runBlocking {
        f.pipeline.encodeAll()
        f.pipeline.transcribe(f.dao.note(id), keepNoAudio = false, speakers) { result }
    }

    private fun texts(id: String = "n1") = runBlocking { f.dao.getSegments(id).map { it.text } }

    @Test
    fun theWordsOfAnAddedRecordingGoToTheEndOfTheNoteWithTimesAfterIt() = runBlocking {
        doneNote("First thought", "Second thought", seconds = 2)
        recordPart("p1")

        readPart("p1")

        val segments = f.dao.getSegments("n1")
        assertEquals(listOf("First thought", "Second thought", "Buy milk today"), segments.map { it.text })
        // The first part numbers its paragraphs from a block of its own, so a part read late still sorts in its place.
        assertEquals(listOf(0, 1, PART_INDEX_BLOCK), segments.map { it.index })
        // The new paragraph starts where the audio of the note ends, so it matches the audio played in order.
        assertEquals(2000L, segments[2].startMs)
        assertEquals("First thought", f.dao.note("n1").title)
        // The part is done and holds no text of its own, so the list and search show the note only.
        assertEquals("done", f.status("p1"))
        assertEquals(emptyList<String>(), texts("p1"))
        assertEquals("n1", f.dao.note("p1").appendTo)
        // Its audio is kept as its own file and its raw recording is gone once both are saved.
        assertTrue(File(f.dao.note("p1").audioPath!!).isFile)
        assertNull(f.dao.note("p1").pcmPath)
        assertFalse(f.file("p1.pcm").exists())
    }

    @Test
    fun aSecondAddedRecordingComesAfterTheFirstInTimeAndPlace() = runBlocking {
        doneNote("One", seconds = 2)
        recordPart("p1", seconds = 3)
        readPart("p1")
        recordPart("p2", seconds = 1)

        readPart("p2", nl.elegast.core.internal.TranscriptResult(listOf(nl.elegast.core.internal.Word("Later", 0, 500)), "en"))

        val segments = f.dao.getSegments("n1")
        assertEquals(listOf("One", "Buy milk today", "Later"), segments.map { it.text })
        assertEquals(5000L, segments[2].startMs)
        val note = f.dao.note("n1").toNote(segments, f.dao.getParts("n1"))
        assertEquals(listOf("p1", "p2"), note.parts.map { it.id })
        assertEquals(listOf(f.dao.note("n1").audioPath, f.dao.note("p1").audioPath, f.dao.note("p2").audioPath), note.audioPaths)
        assertEquals(6000L, note.totalDurationMs)
        assertEquals(6000L, note.summary.totalDurationMs)
        assertFalse(note.adding)
    }

    @Test
    fun aHandEditStaysAndTheNewWordsComeAfterIt() = runBlocking {
        doneNote("Buy mill", "Call the plumber")
        assertTrue(f.dao.saveEdit("n1", mapOf(0 to "Buy milk", 1 to "")))
        recordPart("p1")

        readPart("p1")

        assertEquals(listOf("Buy milk", "Buy milk today"), texts())
        assertEquals(listOf(0, PART_INDEX_BLOCK), f.dao.getSegments("n1").map { it.index })
        assertTrue(f.dao.note("n1").textEdited)
        assertEquals("Buy milk", f.dao.note("n1").title)
    }

    @Test
    fun aMeetingPartIsReadWithoutSpeakers() {
        doneNote("Hello all", mode = NoteMode.MEETING)
        // The recorder keeps a part as a plain note; even one marked a meeting gets no speakers.
        recordPart("p1", mode = NoteMode.MEETING)
        var asked = false

        readPart("p1", speakers = { asked = true; emptyList() })

        assertFalse(asked)
        runBlocking { assertEquals(listOf(null, null), f.dao.getSegments("n1").map { it.speaker }.take(2)) }
        assertNull(f.dao.note("n1").error)
    }

    @Test
    fun onlyADoneNoteOfItsOwnCanTakeMore() = runBlocking {
        doneNote("One")
        f.row("wait", NoteStatus.PENDING)
        recordPart("p1")

        assertTrue(f.pipeline.canAppendTo("n1"))
        assertFalse(f.pipeline.canAppendTo("wait"))
        assertFalse(f.pipeline.canAppendTo("p1"))
        assertFalse(f.pipeline.canAppendTo("gone"))
    }

    @Test
    fun aKillWhileAddingLeavesTheNoteAndTheNewAudioIsReadAfterTheRestart() = runBlocking {
        doneNote("First thought")
        val pcm = f.pipeline.startNote("p1", PipelineFixture.NOW, 0, NoteMode.NOTE, appendTo = "n1")
        pcm.writeBytes(ByteArray(32_000) { 1 })
        // The process dies while recording: the row says recording, the file holds what was heard.
        val restarted = f.restartWith(f.dao.copy())

        restarted.pipeline.recover(activeId = null)

        assertEquals(listOf("First thought"), restarted.dao.getSegments("n1").map { it.text })
        assertEquals("pending", restarted.status("p1"))
        restarted.pipeline.encodeAll()
        restarted.pipeline.transcribe(restarted.dao.note("p1"), keepNoAudio = false) { PipelineFixture.SPEECH }
        assertEquals(listOf("First thought", "Buy milk today"), restarted.dao.getSegments("n1").map { it.text })
    }

    @Test
    fun aPartWhoseRowWasLostComesBackAsAPartOfItsNote() = runBlocking {
        doneNote("First thought")
        val beforeStart = f.dao.copy()
        val pcm = f.pipeline.startNote("p1", PipelineFixture.NOW, 0, NoteMode.NOTE, appendTo = "n1")
        pcm.writeBytes(ByteArray(32_000) { 1 })
        // A power loss undid the insert of the row; the files stayed.
        val restarted = f.restartWith(beforeStart)

        restarted.pipeline.recover(activeId = null)

        assertEquals("n1", restarted.dao.note("p1").appendTo)
        assertEquals("pending", restarted.status("p1"))
    }

    @Test
    fun aPartWhoseNoteLostItsRowTooStaysAPartOfThatNote() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        // A power loss undid the rows of both, the files stayed.
        val restarted = f.restartWith(FakeNoteDao())

        restarted.pipeline.recover(activeId = null)

        assertNull(restarted.dao.note("n1").appendTo)
        assertEquals("n1", restarted.dao.note("p1").appendTo)
        // The note is read first, then the part goes after its words.
        assertEquals("n1", restarted.pipeline.nextPending()?.id)
        restarted.pipeline.transcribe(restarted.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SPEECH }
        assertEquals("p1", restarted.pipeline.nextPending()?.id)
    }

    @Test
    fun aFailedPartKeepsItsAudioAndTheNoteItsText() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        f.pipeline.encodeAll()

        f.pipeline.transcribe(f.dao.note("p1"), keepNoAudio = false) { throw IllegalStateException("The model broke") }

        assertEquals("failed", f.status("p1"))
        assertEquals("UNKNOWN: The model broke", f.dao.note("p1").error)
        assertEquals(listOf("First thought"), texts())
        assertTrue(f.file("p1.pcm").isFile)
        assertTrue(f.pipeline.retry("p1"))
        readPart("p1")
        assertEquals(listOf("First thought", "Buy milk today"), texts())
    }

    @Test
    fun aPartReadAfterALaterOneStillComesBeforeItInTextAndTime() = runBlocking {
        doneNote("One", seconds = 2)
        recordPart("p1", seconds = 3)
        recordPart("p2", seconds = 1)
        f.pipeline.encodeAll()
        f.pipeline.transcribe(f.dao.note("p1"), keepNoAudio = false) { throw IllegalStateException("The model broke") }
        readPart("p2", nl.elegast.core.internal.TranscriptResult(listOf(nl.elegast.core.internal.Word("Later", 0, 500)), "en"))
        assertTrue(f.pipeline.retry("p1"))

        readPart("p1")

        val segments = f.dao.getSegments("n1")
        assertEquals(listOf("One", "Buy milk today", "Later"), segments.map { it.text })
        assertEquals(listOf(0L, 2000L, 5000L), segments.map { it.startMs })
        assertEquals(segments.size, segments.map { it.index }.toSet().size)
    }

    @Test
    fun partParagraphsNeverTakeANumberThatIsThere() {
        // A part brought back between two others continues the block of the part now at its place.
        assertEquals(PART_INDEX_BLOCK * 2 + 3, nl.elegast.core.internal.partFirstIndex(listOf(0, PART_INDEX_BLOCK * 2, PART_INDEX_BLOCK * 2 + 2), 2, 1))
        // A block that cannot hold them, or a position past the room there is, puts them after the last paragraph.
        assertEquals(PART_INDEX_BLOCK * 2 + 1, nl.elegast.core.internal.partFirstIndex(listOf(0, PART_INDEX_BLOCK * 2), 1, PART_INDEX_BLOCK + 1))
        assertEquals(8, nl.elegast.core.internal.partFirstIndex(listOf(7), Int.MAX_VALUE / PART_INDEX_BLOCK, 1))
    }

    @Test
    fun aPartWaitsWhileItsNoteIsNotDoneSoTheNotesOwnSaveCannotWipeItsWords() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        f.pipeline.encodeAll()
        // A power loss undid the note's done write: the note waits to be read again.
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "pending")

        assertEquals("n1", f.pipeline.nextPending()?.id)
        f.pipeline.transcribe(f.dao.note("p1"), keepNoAudio = false) { PipelineFixture.SPEECH }

        assertEquals("pending", f.status("p1"))
        assertEquals(0, f.dao.note("p1").attempts)
        assertTrue(f.file("p1.pcm").isFile)
        assertEquals(listOf("First thought"), texts())
        // While the note failed the part is not offered either; once the note is retried and done it is read after it.
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "failed")
        assertNull(f.pipeline.nextPending())
        assertTrue(f.pipeline.retry("n1"))
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "done")
        assertEquals("p1", f.pipeline.nextPending()?.id)
        readPart("p1")
        assertEquals(listOf("First thought", "Buy milk today"), texts())
    }

    @Test
    fun aPartOfAFailedNoteShowsFailedWithItAndARetryOfEitherReadsIt() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        recordPart("p2")
        f.pipeline.encodeAll()
        // A power loss undid the note's done write, and its reading then failed.
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "failed", error = "The model could not read it")

        assertNull(f.pipeline.nextPending())
        // The parts show as failed with their note, so no words wait unseen, and they keep their audio.
        assertEquals("failed", f.status("p1"))
        assertEquals("failed", f.status("p2"))
        assertEquals("The model could not read it", f.dao.note("p1").error)
        assertTrue(f.file("p1.pcm").isFile)
        assertNotNull(f.dao.note("p1").audioPath)

        // A retry of one part puts its note back first, as a part is read only after its note.
        assertTrue(f.pipeline.retry("p1"))
        assertEquals("pending", f.status("n1"))
        assertEquals("pending", f.status("p1"))
        assertEquals("n1", f.pipeline.nextPending()?.id)
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "done")
        assertEquals("p1", f.pipeline.nextPending()?.id)
        readPart("p1")
        assertEquals(listOf("First thought", "Buy milk today"), texts())

        // A retry of the note takes its failed parts along.
        f.dao.notes["n1"] = f.dao.note("n1").copy(status = "failed")
        assertTrue(f.pipeline.retry("n1"))
        assertEquals("pending", f.status("p2"))
        assertNull(f.dao.note("p2").error)
    }

    @Test
    fun deletingTheNoteTakesItsPartsAndTheirFiles() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        readPart("p1")

        f.pipeline.delete(listOf("n1"), activeId = null)

        assertTrue(f.dao.notes.isEmpty())
        assertEquals(emptyList<String>(), f.recordings.list()!!.toList())
    }

    @Test
    fun aDeleteStoppedAfterTheFilesLeavesNoPartThatAlwaysFails() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        f.pipeline.encodeAll()
        recordPart("p2")
        readPart("p2")
        // The process was killed after the delete removed the files, before the rows went.
        f.recordings.listFiles()!!.forEach { it.delete() }
        val restarted = f.restartWith(f.dao.copy())

        restarted.pipeline.recover(activeId = null)

        assertNull(restarted.dao.notes["p1"])
        assertNull(restarted.pipeline.nextPending())
        // The note keeps its words, and the part that is done stays as part of it.
        assertEquals(listOf("First thought", "Buy milk today"), restarted.dao.getSegments("n1").map { it.text })
        assertEquals("n1", restarted.dao.note("p2").appendTo)
    }

    @Test
    fun aPartWithAudioWhoseNoteRowIsGoneBecomesANoteOfItsOwnAtTheStart() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        readPart("p1")
        // The note row and its files went, such as in an older build, while the part stayed.
        f.dao.deleteNotes(listOf("n1"))
        f.recordings.listFiles()!!.filter { it.name.startsWith("n1.") }.forEach { it.delete() }
        val restarted = f.restartWith(f.dao.copy())

        restarted.pipeline.recover(activeId = null)

        assertNull(restarted.dao.note("p1").appendTo)
        assertTrue(File(restarted.dao.note("p1").audioPath!!).isFile)
    }

    @Test
    fun aPartBeingRecordedWhenItsNoteIsDeletedBecomesANoteOfItsOwn() = runBlocking {
        doneNote("First thought")
        val pcm = f.pipeline.startNote("p1", PipelineFixture.NOW, 0, NoteMode.NOTE, appendTo = "n1")
        pcm.writeBytes(ByteArray(32_000) { 1 })

        f.pipeline.delete(listOf("n1"), activeId = "p1")

        assertNull(f.dao.notes["n1"])
        assertNull(f.dao.note("p1").appendTo)
        assertTrue(f.pipeline.finishRecording("p1", null))
        readPart("p1")
        assertEquals(listOf("Buy milk today"), texts("p1"))
        assertEquals("Buy milk today", f.dao.note("p1").title)
    }

    @Test
    fun aWaitingPartWhoseNoteWasDeletedKeepsItsWordsAsANoteOfItsOwn() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        // The note row went, such as in an older build, while the part still waited.
        f.dao.deleteNotes(listOf("n1"))

        readPart("p1")

        assertNull(f.dao.note("p1").appendTo)
        assertEquals(listOf("Buy milk today"), texts("p1"))
        assertEquals("done", f.status("p1"))
    }

    @Test
    fun theAudioLimitsTakeANoteAndItsPartsTogether() = runBlocking {
        doneNote("Old thought")
        f.dao.notes["n1"] = f.dao.note("n1").copy(createdAt = PipelineFixture.NOW - 400 * PipelineFixture.DAY)
        recordPart("p1")
        // The part was read long ago: age counts from the end of the newest reading.
        f.now = PipelineFixture.NOW - 400 * PipelineFixture.DAY
        readPart("p1")
        f.now = PipelineFixture.NOW
        // Age counts up to the newest note.
        f.row("fresh", NoteStatus.DONE, audio = f.opus("fresh"), createdAt = PipelineFixture.NOW)
        f.addText("fresh")

        f.pipeline.cleanupAudio(maxBytes = null, maxAgeMonths = 6, keepNoAudio = false)

        assertNull(f.dao.note("n1").audioPath)
        assertNull(f.dao.note("p1").audioPath)
        assertTrue(f.dao.note("p1").audioRemoved)
        assertEquals(listOf("fresh.ogg"), f.recordings.list()!!.filter { it.endsWith(".ogg") })
    }

    @Test
    fun aStoppedCleanupNeverLeavesHalfTheAudioOfANote() = runBlocking {
        doneNote("Old thought")
        f.dao.notes["n1"] = f.dao.note("n1").copy(createdAt = PipelineFixture.NOW - 400 * PipelineFixture.DAY)
        recordPart("p1")
        // The part was read long ago: age counts from the end of the newest reading.
        f.now = PipelineFixture.NOW - 400 * PipelineFixture.DAY
        readPart("p1")
        f.now = PipelineFixture.NOW
        f.row("old", NoteStatus.DONE, audio = f.opus("old"), createdAt = PipelineFixture.NOW - 300 * PipelineFixture.DAY)
        f.addText("old")
        f.row("fresh", NoteStatus.DONE, audio = f.opus("fresh"), createdAt = PipelineFixture.NOW)
        f.addText("fresh")
        var job: kotlinx.coroutines.Job? = null
        // The worker is stopped right after the first file went.
        f.dao.afterAudioRemoved = { job?.cancel() }

        job = launch { f.pipeline.cleanupAudio(maxBytes = null, maxAgeMonths = 6, keepNoAudio = false) }
        job.join()

        assertNull(f.dao.note("n1").audioPath)
        assertNull(f.dao.note("p1").audioPath)
        assertFalse(f.file("p1.ogg").exists())
        // The stop holds before the next note.
        assertTrue(File(f.dao.note("old").audioPath!!).isFile)
    }

    @Test
    fun aNoteKeepsAllItsAudioWhileAPartWaitsForItsText() = runBlocking {
        doneNote("Old thought")
        f.dao.notes["n1"] = f.dao.note("n1").copy(createdAt = PipelineFixture.NOW - 400 * PipelineFixture.DAY)
        recordPart("p1")
        f.pipeline.encodeAll()

        f.pipeline.cleanupAudio(maxBytes = null, maxAgeMonths = 6, keepNoAudio = true)

        assertTrue(File(f.dao.note("n1").audioPath!!).isFile)
        assertTrue(File(f.dao.note("p1").audioPath!!).isFile)
    }

    @Test
    fun theExportGivesEveryAudioFileOfTheNoteInOrder() = runBlocking {
        doneNote("First thought")
        recordPart("p1")
        readPart("p1")

        val files = f.pipeline.startExportAudio().withParts(f.dao.note("n1"))

        assertEquals(listOf("n1.ogg", "p1.ogg"), files.map { it?.name })
        assertEquals("a.ogg", Export.audioName("a.md", files[0]!!))
        assertEquals("a_part2.ogg", Export.audioName("a.md", files[1]!!, part = 2))
        val note = f.dao.note("n1").toNote(f.dao.getSegments("n1"), f.dao.getParts("n1"))
        val markdown = Export.markdown(note, "a.ogg", listOf("a_part2.ogg"))
        assertTrue(markdown, markdown.contains("audio: a.ogg\naudio_added:\n  - a_part2.ogg\n"))
        assertTrue(markdown, markdown.contains("duration_seconds: 3.0\n"))
        val json = Export.json(listOf(note), listOf("a.md"), PipelineFixture.NOW, listOf("a.ogg"), listOf(listOf("a_part2.ogg")))
        assertTrue(json, json.contains("\"audio\":\"a.ogg\",\"audio_added\":[\"a_part2.ogg\"]"))
    }

    @Test
    fun aNoteWhoseOwnAudioIsGoneKeepsItsPlaceSoThePartsKeepTheirNamesAndTimes() = runBlocking {
        doneNote("Old thought", seconds = 2)
        recordPart("p1")
        readPart("p1")
        recordPart("p2", seconds = 3)
        readPart("p2")
        // The audio limits took the note's own audio and that of its first part before the second was added.
        f.dao.markAudioRemoved("n1")
        f.dao.markAudioRemoved("p1")

        val files = f.pipeline.startExportAudio().withParts(f.dao.note("n1"))

        assertEquals(listOf(null, null, "p2.ogg"), files.map { it?.name })
        val note = f.dao.note("n1").toNote(f.dao.getSegments("n1"), f.dao.getParts("n1"))
        assertEquals(listOf(null, null, f.dao.note("p2").audioPath), note.audioTrack.map { it.path })
        assertEquals(listOf(2000L, 1000L, 3000L), note.audioTrack.map { it.durationMs })
        val zip = nl.elegast.core.internal.ShareBundle.build(
            listOf(nl.elegast.core.internal.ExportItem(note, files.first(), files.drop(1))), ExportOptions(markdown = true, audio = true), PipelineFixture.NOW, 0,
        )!!
        val names = java.util.zip.ZipInputStream(zip.bytes.inputStream()).use { z -> generateSequence { z.nextEntry?.name }.toList() }
        val audio = names.filter { it.endsWith(".ogg") }
        // The part keeps the name of its place, the third recording, and is never taken for the note's own audio.
        assertEquals(1, audio.size)
        assertTrue(audio.single(), audio.single().endsWith("_part3.ogg"))
        // A note with audio of a part only is not reported as without audio.
        assertTrue(zip.problems.toString(), zip.problems.none { it.reason == nl.elegast.core.FailureReason.EXPORT_AUDIO_MISSING })
    }
}
