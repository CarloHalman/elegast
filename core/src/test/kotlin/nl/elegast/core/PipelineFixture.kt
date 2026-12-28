package nl.elegast.core

import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.AudioCodec
import nl.elegast.core.internal.AudioFiles
import nl.elegast.core.internal.NoteEntity
import nl.elegast.core.internal.NotePipeline
import nl.elegast.core.internal.SegmentEntity
import nl.elegast.core.internal.TranscriptResult
import nl.elegast.core.internal.Word
import org.junit.rules.ExternalResource

/** Pretends to be the system codecs: an "Opus" file is the PCM behind an Ogg marker. Each step can be replaced. */
internal class FakeCodec : AudioCodec {
    var opus: (File, File) -> Unit = { pcm, target -> target.writeBytes(OGG_MARK + pcm.readBytes()) }
    var wav: (File, File) -> Unit = { pcm, target -> AudioFiles.writeWav(pcm, target) }
    val decoded = ArrayList<File>()

    override fun encodeOpus(pcm: File, target: File) = opus(pcm, target)

    override fun writeWav(pcm: File, target: File) = wav(pcm, target)

    var opusMillis: (File) -> Long? = { (it.length() - OGG_MARK.size) / 32 }

    override fun opusMillis(audio: File): Long? = opusMillis.invoke(audio)

    override fun toPcm(audio: File, target: File) {
        decoded.add(audio)
        val bytes = audio.readBytes()
        target.writeBytes(if (audio.extension == "wav") bytes.copyOfRange(44, bytes.size) else bytes.copyOfRange(OGG_MARK.size, bytes.size))
    }

    companion object {
        val OGG_MARK = "OggS".toByteArray()
    }
}

/** A pipeline over the fake database and a temporary folder. As a test rule it deletes the folder after each test. */
internal class PipelineFixture(
    val dao: FakeNoteDao = FakeNoteDao(),
    val root: File = Files.createTempDirectory("elegast-test").toFile(),
    val codec: FakeCodec = FakeCodec(),
) : ExternalResource() {
    val recordings = File(root, "recordings").also { it.mkdirs() }
    val cache = File(root, "cache").also { it.mkdirs() }
    var now = NOW

    /** The free space the pipeline sees. */
    var free = Long.MAX_VALUE
    val database = File(root, "elegast.db")
    val pipeline = NotePipeline(dao, recordings, cache, codec, { now }, { ZoneId.of("UTC") }, { free }, database)

    /** The same files with the database as it was at [dao]: what a new process finds after the old one was killed. */
    fun restartWith(dao: FakeNoteDao) = PipelineFixture(dao, root, codec)

    fun file(name: String) = File(recordings, name)

    /** One second of 16 kHz mono PCM. */
    fun pcm(id: String, seconds: Int = 1): File = file("$id.pcm").also { it.writeBytes(ByteArray(seconds * 32_000) { i -> (i % 7).toByte() }) }

    fun opus(id: String, seconds: Int = 1): File = file("$id.ogg").also { it.writeBytes(FakeCodec.OGG_MARK + ByteArray(seconds * 32_000)) }

    fun row(
        id: String,
        status: NoteStatus,
        pcm: File? = null,
        audio: File? = null,
        createdAt: Long = NOW - 60_000,
        title: String = "",
    ): NoteEntity {
        val note = NoteEntity(
            id = id,
            createdAt = createdAt,
            utcOffsetSeconds = 0,
            durationMs = 1000,
            mode = NoteMode.NOTE.id,
            language = null,
            title = title,
            audioPath = audio?.path,
            pcmPath = pcm?.path,
            status = status.name.lowercase(),
            error = null,
        )
        runBlocking { dao.insertNote(note) }
        return note
    }

    /** Gives note [id] one paragraph of text, as a transcription would. */
    fun addText(id: String) = runBlocking {
        dao.insertSegments(listOf(SegmentEntity(noteId = id, index = 0, startMs = 0, endMs = 1, speaker = null, paragraphBreak = true, text = "text $id")))
    }

    fun status(id: String): String = dao.note(id).status

    override fun after() {
        root.deleteRecursively()
    }

    companion object {
        // 2026-12-25T13:07:33Z
        const val NOW = 1_798_204_053_000L
        const val DAY = 86_400_000L

        val SPEECH = TranscriptResult(listOf(Word("Buy", 0, 300), Word("milk", 300, 700), Word("today", 700, 1000)), "en")
        val SILENCE = TranscriptResult(emptyList(), null)
    }
}
