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

    private val export by lazy { f.pipeline.startExportAudio() }
    private val exportFolder get() = export.folder

    @Test
    fun aNoteWithOnlyARawRecordingExportsItAsWav() = runBlocking {
        val pcm = f.pcm("n1", seconds = 2)
        f.row("n1", NoteStatus.PENDING, pcm = pcm)

        val audio = export.of(f.dao.note("n1"))

        assertEquals(File(exportFolder, "n1.wav"), audio)
        assertEquals(44L + 2 * 32_000, audio!!.length())
        // The raw recording stays: the note still waits for its transcript.
        assertTrue(pcm.isFile)
    }

    @Test
    fun theKeptAudioFileIsExportedAsItIs() = runBlocking {
        val ogg = f.opus("n1")
        f.row("n1", NoteStatus.DONE, pcm = f.pcm("n1"), audio = ogg)

        assertEquals(ogg, export.of(f.dao.note("n1")))
        assertFalse(exportFolder.exists())
    }

    @Test
    fun aNoteThatIsStillBeingRecordedHasNoAudioToExport() = runBlocking {
        f.row("n1", NoteStatus.RECORDING, pcm = f.pcm("n1"))

        assertNull(export.of(f.dao.note("n1")))
    }

    @Test
    fun aNoteWithoutAnyAudioHasNone() = runBlocking {
        f.row("n1", NoteStatus.DONE)
        f.row("n2", NoteStatus.PENDING, pcm = File(f.recordings, "gone.pcm"), audio = File(f.recordings, "gone.ogg"))

        assertNull(export.of(f.dao.note("n1")))
        assertNull(export.of(f.dao.note("n2")))
    }

    @Test
    fun aWavThatFailsLeavesNoPartialFile() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.codec.wav = { _, target ->
            target.writeBytes(ByteArray(10))
            throw java.io.IOException("No space left on device")
        }

        assertNull(export.of(f.dao.note("n1")))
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

        assertEquals(ogg, export.of(stale))
    }

    @Test
    fun theExportWavsAreRemovedAfterwards() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        export.of(f.dao.note("n1"))
        assertTrue(exportFolder.isDirectory)

        export.close()

        assertFalse(exportFolder.exists())
    }

    @Test
    fun twoExportsAndADeleteAtOnceLeaveEachOthersWavsAlone() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.row("n2", NoteStatus.PENDING, pcm = f.pcm("n2"))
        f.row("n3", NoteStatus.PENDING, pcm = f.pcm("n3"))
        val first = f.pipeline.startExportAudio()
        val second = f.pipeline.startExportAudio()
        val wav1 = first.of(f.dao.note("n1"))!!
        val wav2 = second.of(f.dao.note("n1"))!!

        second.close()
        f.pipeline.delete(listOf("n3"), activeId = null)

        assertFalse(wav2.exists())
        assertTrue(wav1.isFile)
        first.close()
        assertFalse(wav1.exists())
    }

    @Test
    fun aDeleteClearsWavsThatNoRunningExportHolds() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        val left = File(File(f.cache, "share-audio"), "stopped-export").also { it.mkdirs() }
        File(left, "n1.wav").writeText("left by a stopped process")

        f.pipeline.delete(listOf("n1"), activeId = null)

        assertFalse(left.exists())
    }

    @Test
    fun aWavIsNotMadeWhenItWouldTakeTheRecordingReserve() = runBlocking {
        val pcm = f.pcm("n1", seconds = 2)
        f.row("n1", NoteStatus.PENDING, pcm = pcm)
        f.free = nl.elegast.core.internal.UnpackLimits().reserveBytes + 44 + pcm.length() - 1

        assertNull(export.of(f.dao.note("n1")))

        assertFalse(File(exportFolder, "n1.wav").exists())
        assertEquals(1, export.problems.size)
        assertTrue(export.problems.single().text, export.problems.single().text.contains("not enough free space"))
        assertEquals(nl.elegast.core.FailureReason.EXPORT_AUDIO_NO_SPACE, export.problems.single().reason)
        // With room for it the WAV is made.
        f.free += 1
        assertTrue(export.of(f.dao.note("n1"))!!.isFile)
    }
}
