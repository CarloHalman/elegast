package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.Diarizer
import nl.elegast.core.internal.Export
import nl.elegast.core.internal.NoteEntity
import nl.elegast.core.internal.SpeakerTurn
import nl.elegast.core.internal.SpeakersUnavailable
import nl.elegast.core.internal.TranscriptResult
import nl.elegast.core.internal.TranscriptionStopped
import nl.elegast.core.internal.Word
import nl.elegast.core.internal.diarizeFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A diarizer that answers with fixed turns, or fails. */
internal class FakeDiarizer(var turns: List<SpeakerTurn> = emptyList(), var failure: Throwable? = null) : Diarizer {
    var calls = 0
    var lastSamples = 0
    var lastRate = 0

    override suspend fun diarize(samples: FloatArray, sampleRate: Int): List<SpeakerTurn> {
        calls++
        lastSamples = samples.size
        lastRate = sampleRate
        failure?.let { throw it }
        return turns
    }
}

/** A meeting is transcribed as a note and its paragraphs get a speaker. The text and the audio never depend on it. */
class MeetingTranscriptionTest {
    @get:Rule
    internal val f = PipelineFixture()

    private val talk = TranscriptResult(
        listOf(Word("Shall", 0, 300), Word("we", 300, 500), Word("start?", 500, 900), Word("Yes", 1000, 1300), Word("please.", 1300, 1700)),
        "en",
    )
    private val twoSpeakers = listOf(SpeakerTurn(0, 950, "0"), SpeakerTurn(950, 1800, "1"))

    private fun meeting(id: String): NoteEntity {
        val pcm = f.pcm(id, 2)
        return f.row(id, NoteStatus.PENDING, pcm = pcm, audio = f.opus(id, 2)).copy(mode = NoteMode.MEETING.id)
            .also { f.dao.notes[id] = it }
    }

    private fun stepOf(diarizer: Diarizer): suspend (File) -> List<SpeakerTurn> = { pcm -> diarizer.diarizeFile(pcm) }

    private suspend fun run(note: NoteEntity, diarizer: Diarizer?) =
        f.pipeline.transcribe(note, keepNoAudio = false, speakers = diarizer?.let(::stepOf)) { talk }

    @Test
    fun everyParagraphOfAMeetingGetsItsSpeaker() = runBlocking {
        val fake = FakeDiarizer(twoSpeakers)
        run(meeting("m1"), fake)

        val segments = f.dao.getSegments("m1")
        assertEquals(listOf("Shall we start?", "Yes please."), segments.map { it.text })
        assertEquals(listOf("Speaker 1", "Speaker 2"), segments.map { it.speaker })
        assertEquals("done", f.status("m1"))
        assertNull(f.dao.note("m1").error)
        // The whole recording went in: 2 seconds at 16 kHz.
        assertEquals(1, fake.calls)
        assertEquals(32_000, fake.lastSamples)
        assertEquals(16_000, fake.lastRate)
    }

    @Test
    fun theLabelsReachTheMarkdownHeaders() = runBlocking {
        run(meeting("m1"), FakeDiarizer(twoSpeakers))
        val segments = f.dao.getSegments("m1").map { Segment(it.index, it.startMs, it.endMs, it.speaker, it.text) }
        val summary = NoteSummary("m1", "Meeting", PipelineFixture.NOW, 0, 2000, NoteMode.MEETING, "en", NoteStatus.DONE, null)

        val text = Export.markdown(Note(summary, segments))

        assertTrue(text.contains("speakers:\n  - \"Speaker 1\"\n  - \"Speaker 2\"\n"))
        assertTrue(text.contains("##### 00:00 \u00b7 Speaker 1\nShall we start?\n\n##### 00:01 \u00b7 Speaker 2\nYes please.\n\n"))
    }

    @Test
    fun aFailedDiarizerKeepsTheTextWithoutLabelsAndSaysSo() = runBlocking {
        val note = meeting("m1")
        run(note, FakeDiarizer(failure = OutOfMemoryError("no room")))

        val saved = f.dao.note("m1")
        assertEquals("done", saved.status)
        assertEquals(listOf("Shall we start? Yes please."), f.dao.getSegments("m1").map { it.text })
        assertEquals(listOf<String?>(null), f.dao.getSegments("m1").map { it.speaker })
        assertTrue(saved.error!!.contains("no speaker labels"))
        assertTrue(saved.error!!.contains("no room"))
        // The audio is kept as for any note.
        assertTrue(f.opus("m1", 2).isFile)
    }

    @Test
    fun aMeetingWithoutSpeakerModelsIsSavedWithoutLabelsAndSaysSo() = runBlocking {
        run(meeting("m1"), null)

        assertEquals("done", f.status("m1"))
        assertEquals(listOf<String?>(null), f.dao.getSegments("m1").map { it.speaker })
        assertTrue(f.dao.note("m1").error!!.contains("speaker models"))
    }

    @Test
    fun aDiarizerThatFindsNoSpeakersSaysSo() = runBlocking {
        run(meeting("m1"), FakeDiarizer(emptyList()))

        assertEquals(listOf("Shall we start? Yes please."), f.dao.getSegments("m1").map { it.text })
        assertTrue(f.dao.note("m1").error!!.contains("no speakers were found"))
    }

    @Test
    fun aMeetingWithoutSpeechHasNoMessage() = runBlocking {
        f.pipeline.transcribe(meeting("m1"), keepNoAudio = false, speakers = { emptyList() }) { PipelineFixture.SILENCE }

        assertEquals("done", f.status("m1"))
        assertNull(f.dao.note("m1").error)
    }

    @Test
    fun aMeetingThatWasCutOffBeforeSkipsTheSpeakersSoItsWordsAlwaysArrive() = runBlocking {
        // The speaker detection killed the process once: the note was queued again with its attempt counted.
        val note = meeting("m1").also { f.dao.notes["m1"] = it.copy(attempts = 1) }
        val fake = FakeDiarizer(twoSpeakers)

        run(f.dao.note("m1"), fake)

        assertEquals(0, fake.calls)
        val saved = f.dao.note("m1")
        assertEquals("done", saved.status)
        assertEquals(listOf("Shall we start? Yes please."), f.dao.getSegments(note.id).map { it.text })
        assertEquals(listOf<String?>(null), f.dao.getSegments("m1").map { it.speaker })
        assertTrue(saved.error!!.contains("no speaker labels"))
        assertTrue(saved.error.contains("cut off"))
    }

    @Test
    fun aCrashInTheSpeakersCostsOneRestartAndTheWordsStillArrive() = runBlocking {
        meeting("m1")
        // The first run began and the process died in the speaker detection: the attempt stays counted.
        f.dao.startTranscribing("m1")
        val restarted = f.restartWith(f.dao.copy())
        restarted.pipeline.recover(null)
        assertEquals("pending", restarted.status("m1"))
        val fake = FakeDiarizer(twoSpeakers)

        restarted.pipeline.transcribe(restarted.dao.note("m1"), keepNoAudio = false, speakers = stepOf(fake)) { talk }

        assertEquals(0, fake.calls)
        assertEquals("done", restarted.status("m1"))
        assertEquals(listOf("Shall we start? Yes please."), restarted.dao.getSegments("m1").map { it.text })
    }

    @Test
    fun aQuickNoteAndANoteNeverAskForSpeakers() = runBlocking {
        val fake = FakeDiarizer(twoSpeakers)
        f.row("q1", NoteStatus.PENDING, pcm = f.pcm("q1"))
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1")).also { f.dao.notes["n1"] = it.copy(mode = NoteMode.NOTE.id) }

        run(f.dao.note("q1"), fake)
        run(f.dao.note("n1"), fake)

        assertEquals(0, fake.calls)
        assertEquals(listOf<String?>(null), f.dao.getSegments("q1").map { it.speaker })
        assertNull(f.dao.note("n1").error)
    }

    @Test
    fun aMeetingEditedByHandKeepsItsTextAndIsNotToldApartAgain() = runBlocking {
        val note = meeting("m1")
        f.dao.notes["m1"] = note.copy(textEdited = true)
        f.dao.insertSegments(listOf(nl.elegast.core.internal.SegmentEntity(noteId = "m1", index = 0, startMs = 0, endMs = 900, speaker = "Speaker 1", paragraphBreak = true, text = "my own words")))
        val fake = FakeDiarizer(twoSpeakers)

        run(f.dao.note("m1"), fake)

        assertEquals(0, fake.calls)
        assertEquals(listOf("my own words"), f.dao.getSegments("m1").map { it.text })
        assertEquals(listOf<String?>("Speaker 1"), f.dao.getSegments("m1").map { it.speaker })
        assertNull(f.dao.note("m1").error)
    }

    @Test
    fun aStopWhileTellingSpeakersApartPutsTheMeetingBackInTheQueue() {
        val note = runBlocking { meeting("m1") }
        assertThrows(TranscriptionStopped::class.java) {
            runBlocking { f.pipeline.transcribe(note, keepNoAudio = false, speakers = { throw TranscriptionStopped("paused") }) { talk } }
        }
        assertEquals("pending", f.status("m1"))
    }

    @Test
    fun aMeetingTooLongForTheSpeakerModelsIsRefusedWithAReason() {
        val fake = FakeDiarizer(twoSpeakers)
        val pcm = f.pcm("long", 3)

        val e = assertThrows(SpeakersUnavailable::class.java) { runBlocking { fake.diarizeFile(pcm, maxMs = 2_000) } }

        assertTrue(e.message!!.contains("longer than"))
        assertEquals(0, fake.calls)
    }
}
