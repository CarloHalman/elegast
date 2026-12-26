package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** An export has audio for a note whose recording was not encoded yet: a WAV from the raw recording. */
class ExportAudioTest {
    @get:Rule
    internal val f = PipelineFixture()

    private val exportFolder get() = File(f.cache, "share-audio")

    @Test
    fun aNoteWithOnlyARawRecordingExportsItAsWav() = runBlocking {
        val pcm = f.pcm("n1", seconds = 2)
        f.row("n1", NoteStatus.PENDING, pcm = pcm)

        val audio = f.pipeline.audioForExport(f.dao.note("n1"))

        assertEquals(File(exportFolder, "n1.wav"), audio)
        assertEquals(44L + 2 * 32_000, audio!!.length())
        // The raw recording stays: the note still waits for its transcript.
        assertTrue(pcm.isFile)
    }

    @Test
    fun theKeptAudioFileIsExportedAsItIs() = runBlocking {
        val ogg = f.opus("n1")
        f.row("n1", NoteStatus.DONE, pcm = f.pcm("n1"), audio = ogg)

        assertEquals(ogg, f.pipeline.audioForExport(f.dao.note("n1")))
        assertFalse(exportFolder.exists())
    }

    @Test
    fun aNoteThatIsStillBeingRecordedHasNoAudioToExport() = runBlocking {
        f.row("n1", NoteStatus.RECORDING, pcm = f.pcm("n1"))

        assertNull(f.pipeline.audioForExport(f.dao.note("n1")))
    }

    @Test
    fun aNoteWithoutAnyAudioHasNone() = runBlocking {
        f.row("n1", NoteStatus.DONE)
        f.row("n2", NoteStatus.PENDING, pcm = File(f.recordings, "gone.pcm"), audio = File(f.recordings, "gone.ogg"))

        assertNull(f.pipeline.audioForExport(f.dao.note("n1")))
        assertNull(f.pipeline.audioForExport(f.dao.note("n2")))
    }

    @Test
    fun aWavThatFailsLeavesNoPartialFile() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.codec.wav = { _, target ->
            target.writeBytes(ByteArray(10))
            throw java.io.IOException("No space left on device")
        }

        assertNull(f.pipeline.audioForExport(f.dao.note("n1")))
        assertFalse(File(exportFolder, "n1.wav").exists())
    }

    @Test
    fun aNoteEncodedWhileTheWavIsMadeExportsItsKeptFile() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        val stale = f.dao.note("n1")
        val ogg = f.opus("n1")
        f.codec.wav = { _, _ ->
            // The encode finishes and takes the raw recording between the read of the row and the copy.
            runBlocking { f.dao.setAudioPath("n1", ogg.path) }
            throw java.io.FileNotFoundException("n1.pcm")
        }

        assertEquals(ogg, f.pipeline.audioForExport(stale))
    }

    @Test
    fun theExportWavsAreRemovedAfterwardsAndWithTheNote() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.pipeline.audioForExport(f.dao.note("n1"))
        assertTrue(exportFolder.isDirectory)

        f.pipeline.clearExportAudio()
        assertFalse(exportFolder.exists())

        f.pipeline.audioForExport(f.dao.note("n1"))
        f.pipeline.delete(listOf("n1"), activeId = null)
        assertFalse(exportFolder.exists())
    }
}
