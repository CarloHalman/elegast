package nl.elegast.core

import nl.elegast.core.internal.Export
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportTest {
    // 2026-12-25T13:07:33Z, which is 14:07:33 at +01:00
    private val created = 1_798_204_053_000L

    private fun note(
        status: NoteStatus = NoteStatus.DONE,
        error: String? = null,
        title: String = "First words of the note",
        id: String = "3f2a9c1e-0000-4000-8000-000000000001",
        language: String? = "en",
        segments: List<Segment> = listOf(
            Segment(0, 12_000, 18_000, null, "First words of the note. Second sentence."),
            Segment(1, 30_000, 33_000, null, "A new paragraph."),
        ),
        durationMs: Long = 63_400,
        offset: Int = 3600,
        tags: List<String> = emptyList(),
    ) = Note(
        NoteSummary(id, title, created, offset, durationMs, NoteMode.QUICK, language, status, error, tags = tags),
        segments,
    )

    @Test
    fun fileNameHasLocalTimeModeAndFirstWords() {
        assertEquals("2026-12-25_1407_quick_first-words-of-the-note.md", Export.fileName(note()))
    }

    @Test
    fun slugDropsAccentsPunctuationAndLongTitles() {
        assertEquals("cafe-ole-1-2", Export.slug("Caf\u00e9 \u00d3le! 1, 2"))
        assertEquals("note", Export.slug("???"))
        assertEquals("one-two-three-four-five-six", Export.slug("One two three four five six seven eight"))
        assertTrue(Export.slug("a".repeat(100)).length <= 40)
    }

    @Test
    fun slugKeepsLettersThatHaveNoAccent() {
        assertEquals("strasse-ae-o-l", Export.slug("Stra\u00dfe \u00c6 \u00d8 \u0141"))
        assertEquals("gro-ss", Export.slug("gro-\u1e9e"))
        assertEquals("lodz-oeuvre", Export.slug("\u0141\u00f3d\u017a \u0153uvre"))
        assertEquals("ss-o", Export.slug("\u00df/\u00f8:*?"))
    }

    @Test
    fun sameNamesGetANumber() {
        val names = Export.fileNames(listOf(note(), note(), note()))
        assertEquals(3, names.toSet().size)
        assertEquals("2026-12-25_1407_quick_first-words-of-the-note-2.md", names[1])
    }

    @Test
    fun isoTimeKeepsTheOffset() {
        assertEquals("2026-12-25T14:07:33+01:00", Export.isoWithOffset(created, 3600))
        assertEquals("2026-12-25T13:07:33+00:00", Export.isoWithOffset(created, 0))
        assertEquals("2026-12-25T08:07:33-05:00", Export.isoWithOffset(created, -5 * 3600))
    }

    @Test
    fun markdownHasFrontMatterAndOneHeaderPerParagraph() {
        val expected = """
            ---
            id: 3f2a9c1e-0000-4000-8000-000000000001
            created: "2026-12-25T14:07:33+01:00"
            mode: quick
            status: done
            language: en
            duration_seconds: 63.4
            speakers: []
            tags: []
            ---

            ##### 00:12
            First words of the note. Second sentence.

            ##### 00:30
            A new paragraph.


        """.trimIndent()
        assertEquals(expected, Export.markdown(note()))
    }

    @Test
    fun unknownLanguageIsNull() {
        assertTrue(Export.markdown(note(language = null)).contains("\nlanguage: null\n"))
    }

    @Test
    fun aNoteThatIsNotTranscribedSaysSoInsteadOfShowingNothing() {
        for (status in listOf(NoteStatus.RECORDING, NoteStatus.PENDING, NoteStatus.TRANSCRIBING)) {
            val text = Export.markdown(note(status = status, language = null, segments = emptyList()))
            assertTrue(text.contains("\nstatus: ${status.name.lowercase()}\nlanguage: null\n"))
            assertTrue(text.endsWith("---\n\nNot transcribed yet\n\n"))
        }
        val failed = Export.markdown(note(status = NoteStatus.FAILED, error = "no model", language = null, segments = emptyList()))
        assertTrue(failed.contains("\nstatus: failed\n"))
        assertTrue(failed.endsWith("---\n\nTranscription failed\n\n"))
    }

    @Test
    fun aFinishedNoteHasNoMarkerLine() {
        assertTrue(!Export.markdown(note()).contains("Not transcribed yet"))
        assertTrue(!Export.markdown(note()).contains("Transcription failed"))
    }

    @Test
    fun theJsonHasTheStatusAndTheError() {
        val json = Export.json(
            listOf(note(status = NoteStatus.FAILED, error = "no \"model\"", language = null, segments = emptyList()), note()),
            listOf("a.md", "b.md"),
            created,
        )
        assertTrue(json.contains("\"status\":\"failed\",\"error\":\"no \\\"model\\\"\",\"language\":null"))
        assertTrue(json.contains("\"status\":\"done\",\"error\":null,\"language\":\"en\""))
        assertTrue(json.contains("\"segments\":[]}"))
    }

    @Test
    fun longNotesUseHours() {
        val text = Export.markdown(
            note(durationMs = 4_000_000, segments = listOf(Segment(0, 3_723_000, 3_725_000, null, "late"))),
        )
        assertTrue(text.contains("##### 1:02:03\nlate\n\n"))
    }

    @Test
    fun speakersAreListedAndPrefixed() {
        val text = Export.markdown(
            note(segments = listOf(Segment(0, 0, 1000, "Anna", "Hi"), Segment(1, 2000, 3000, "Ben", "Hello"))),
        )
        assertTrue(text.contains("speakers:\n  - Anna\n  - Ben\n"))
        assertTrue(text.contains("##### 00:00 \u00b7 Anna\nHi\n\n##### 00:02 \u00b7 Ben\nHello\n\n"))
    }

    @Test
    fun lineBreaksInTextStayOnOneLine() {
        val text = Export.markdown(note(segments = listOf(Segment(0, 0, 1000, null, "one\ntwo\r\nthree"))))
        assertTrue(text.contains("##### 00:00\none two three\n\n"))
    }

    @Test
    fun yamlScalarsAreQuotedWhenNeeded() {
        assertEquals("en", Export.yamlScalar("en"))
        assertEquals("null", Export.yamlScalar(null))
        assertEquals("\"null\"", Export.yamlScalar("null"))
        assertEquals("\"yes\"", Export.yamlScalar("yes"))
        assertEquals("\"12\"", Export.yamlScalar("12"))
        assertEquals("\"a: b\"", Export.yamlScalar("a: b"))
        assertEquals("\"say \\\"hi\\\"\\n\"", Export.yamlScalar("say \"hi\"\n"))
        assertEquals("\"\"", Export.yamlScalar(""))
    }

    @Test
    fun yamlQuotesTagsThatWouldReadAsADateANumberOrYesNo() {
        assertEquals("\"2026-12-25\"", Export.yamlScalar("2026-12-25"))
        assertEquals("\"0x1f\"", Export.yamlScalar("0x1f"))
        assertEquals("\"0b101\"", Export.yamlScalar("0b101"))
        assertEquals("\"1_000\"", Export.yamlScalar("1_000"))
        assertEquals("\"y\"", Export.yamlScalar("y"))
        assertEquals("\"N\"", Export.yamlScalar("N"))
        assertEquals("work", Export.yamlScalar("work"))
        assertEquals("3f2a9c1e-0000-4000-8000-000000000001", Export.yamlScalar("3f2a9c1e-0000-4000-8000-000000000001"))
    }

    @Test
    fun jsonStringsAreEscaped() {
        assertEquals("\"a\\\"b\\\\c\\nd\\te\"", Export.jsonString("a\"b\\c\nd\te"))
        assertEquals("\"\\u0001\"", Export.jsonString("\u0001"))
        assertEquals("\"caf\u00e9\"", Export.jsonString("caf\u00e9"))
    }

    @Test
    fun jsonHasAllNotesWithSegments() {
        val notes = listOf(note(), note(title = "Say \"hi\"", segments = listOf(Segment(0, 0, 500, "Anna", "Quote \" and \\ here"))))
        val json = Export.json(notes, listOf("a.md", "b.md"), created)
        assertTrue(json.startsWith("{\n  \"format\": \"elegast-export\""))
        assertTrue(json.contains("\"exported\": \"2026-12-25T13:07:33+00:00\""))
        assertTrue(json.contains("\"file\":\"a.md\""))
        assertTrue(json.contains("\"title\":\"Say \\\"hi\\\"\""))
        assertTrue(json.contains("\"speakers\":[\"Anna\"]"))
        assertTrue(json.contains("{\"index\":1,\"start_ms\":30000,\"end_ms\":33000,\"speaker\":null,\"text\":\"A new paragraph.\"}"))
        assertTrue(json.contains("\"text\":\"Quote \\\" and \\\\ here\""))
        assertTrue(json.contains("\"language\":\"en\""))
        assertTrue(json.contains("\"duration_seconds\":63.4"))
    }

    @Test
    fun emptyJsonIsStillValid() {
        assertEquals("{\n  \"format\": \"elegast-export\",\n  \"version\": 2,\n  \"exported\": \"2026-12-25T13:07:33+00:00\",\n  \"notes\": []\n}\n", Export.json(emptyList(), emptyList(), created))
    }

    @Test
    fun tagsAreListedByMainLabelInTheFrontMatter() {
        val text = Export.markdown(note(tags = listOf("ideas", "Caf\u00e9 notes", "2026")))
        assertTrue(text.contains("speakers: []\ntags:\n  - ideas\n  - \"Caf\u00e9 notes\"\n  - \"2026\"\n---\n"))
    }

    @Test
    fun tagsAreInTheJson() {
        val json = Export.json(listOf(note(tags = listOf("ideas", "work")), note()), listOf("a.md", "b.md"), created)
        assertTrue(json.contains("\"tags\":[\"ideas\",\"work\"],\"segments\""))
        assertTrue(json.contains("\"tags\":[],\"segments\""))
    }

    @Test
    fun jsonFileNameHasTheLocalExportTime() {
        assertEquals("notes-2026-12-25_1407.json", Export.jsonFileName(created, 3600))
        assertEquals("notes-2026-12-25_0807.json", Export.jsonFileName(created, -5 * 3600))
    }

    @Test
    fun aLaterExportGetsAnotherFileName() {
        assertEquals("notes-2026-12-25_1307.json", Export.jsonFileName(created, 0))
        assertEquals("notes-2026-12-25_1309.json", Export.jsonFileName(created + 120_000, 0))
    }

    @Test
    fun theAudioFileIsNamedInTheFrontMatterAndTheJson() {
        val withAudio = Export.markdown(note(), "a.ogg")
        assertTrue(withAudio.contains("duration_seconds: 63.4\naudio: a.ogg\nspeakers: []\n"))
        assertTrue(!Export.markdown(note()).contains("audio:"))
        val json = Export.json(listOf(note(), note()), listOf("a.md", null), created, listOf("a.ogg", null))
        assertTrue(json.contains("\"file\":\"a.md\",\"audio\":\"a.ogg\""))
        assertTrue(json.contains("\"file\":null,\"audio\":null"))
    }

    @Test
    fun theAudioNameFollowsTheMarkdownNameWithTheAudioExtension() {
        assertEquals("a-2.ogg", Export.audioName("a-2.md", java.io.File("/x/y/zz.OGG")))
        assertEquals("a.audio", Export.audioName("a.md", java.io.File("/x/y/zz")))
    }
}
