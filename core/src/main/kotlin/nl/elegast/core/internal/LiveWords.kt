package nl.elegast.core.internal

import android.util.Log

/**
 * Every value of the live words in one place. While a piece of speech is open, the preview re-reads its newest seconds
 * about once a second and shows the words that changed. A word stays tentative until two reads in a row agree on it and
 * it lies far enough from the end of the audio, then it is locked and never changes.
 */
internal data class LiveTuning(
    /** The preview starts a re-read at most this often. */
    val intervalMs: Long = 1_000,
    /** A re-read gives the model at least this long to rest, whatever the interval, so the engine is free between reads. */
    val restMs: Long = 300,
    /** The most unlocked audio one re-read covers. Words older than this are locked as they are. */
    val tailMaxMs: Long = 4_000,
    /** Audio before the first unlocked word that is read along as context. Its words are dropped. */
    val contextMs: Long = 1_000,
    /** A word is locked only when it ends at least this long before the end of the audio read. */
    val marginMs: Long = 600,
    /** A re-read waits until this much unlocked audio is there, as a few hundred milliseconds are mostly misread. */
    val minTailMs: Long = 1_200,
    /** A re-read that takes longer than this counts as slow. */
    val slowReadMs: Long = 2_500,
    /** This many slow re-reads in a row end the re-reading for this recording: the preview falls back to reading at pauses. */
    val maxSlowReads: Int = 3,
) {
    companion object {
        val DEFAULT = LiveTuning()
    }
}

/**
 * The words of the piece of speech that is open. Each re-read of its tail goes through [update]: words that two reads in
 * a row agree on and that are old enough are locked, the others stay tentative and are replaced by the next read. When the
 * piece closes, [finish] locks what is left. Pure, so the locking is tested on the JVM without a model.
 */
internal class WordLocker(private val tuning: LiveTuning = LiveTuning.DEFAULT) {
    private val locked = ArrayList<Word>()
    private var tentativeWords: List<Word> = emptyList()

    /** Where the piece starts, in milliseconds from the start of the recording, or -1 before [begin]. */
    var pieceStartMs = -1L
        private set

    /** The end of the last locked word: the audio after it is still unlocked. */
    var boundaryMs = 0L
        private set

    val lockedText: String get() = locked.joinToString(" ") { it.text }
    val tentativeText: String get() = tentativeWords.joinToString(" ") { it.text }

    /** The locked words of the piece, with their times. */
    val lockedWords: List<Word> get() = locked.toList()

    /** The words after the locked ones that the next read may still change. */
    val tentative: List<Word> get() = tentativeWords

    /** Starts a new piece. Everything of the one before is dropped. */
    fun begin(pieceStartMs: Long) {
        locked.clear()
        tentativeWords = emptyList()
        this.pieceStartMs = pieceStartMs
        boundaryMs = pieceStartMs
    }

    /** True when a re-read is worth it with the audio of the piece up to [audioEndMs]. */
    fun hasEnoughAudio(audioEndMs: Long): Boolean = audioEndMs - boundaryMs >= tuning.minTailMs

    /**
     * Where the next re-read starts, for audio up to [audioEndMs]: a little before the first unlocked word, never more than
     * [LiveTuning.tailMaxMs] of unlocked audio. Tentative words that fall before that start are locked as they are, as no
     * read will see them again.
     */
    fun prepare(audioEndMs: Long): Long {
        val tailStart = maxOf(boundaryMs, audioEndMs - tuning.tailMaxMs)
        if (tailStart > boundaryMs) {
            val old = tentativeWords.takeWhile { it.endMs <= tailStart }
            tentativeWords = tentativeWords.drop(old.size)
            lock(old)
            boundaryMs = maxOf(boundaryMs, tailStart)
            tentativeWords = tentativeWords.filter(::afterBoundary)
        }
        return maxOf(pieceStartMs, boundaryMs - tuning.contextMs)
    }

    /** Takes the words of a re-read that ended at [audioEndMs] and locks those that are agreed and old enough. */
    fun update(read: List<Word>, audioEndMs: Long) {
        val fresh = read.filter(::afterBoundary)
        val previous = tentativeWords.filter(::afterBoundary)
        var agreed = 0
        while (agreed < previous.size && agreed < fresh.size && fold(previous[agreed].text) == fold(fresh[agreed].text)) agreed++
        var old = 0
        while (old < agreed && fresh[old].endMs <= audioEndMs - tuning.marginMs) old++
        lock(fresh.take(old))
        tentativeWords = fresh.drop(old)
    }

    /**
     * Ends the piece with its last read, which locks every word it has. A null [read] means no read was possible: the
     * tentative words are then locked as they are.
     */
    fun finish(read: List<Word>?) {
        lock(if (read == null) tentativeWords.filter(::afterBoundary) else read.filter(::afterBoundary))
        tentativeWords = emptyList()
    }

    private fun lock(words: List<Word>) {
        if (words.isEmpty()) return
        locked.addAll(words)
        boundaryMs = maxOf(boundaryMs, words.last().endMs)
        tentativeWords = tentativeWords.filter(::afterBoundary)
    }

    /** True for a word that lies after the locked words. Words of the context that was read along lie before. */
    private fun afterBoundary(word: Word): Boolean = (word.startMs + word.endMs) / 2 >= boundaryMs

    private companion object {
        /** Two reads agree on a word when its letters and digits are the same, so a comma or a capital does not hold a word back. */
        fun fold(text: String): String = buildString { text.forEach { if (it.isLetterOrDigit()) append(it.lowercaseChar()) } }
    }
}

/**
 * Reads the speech of one recording for the preview, window by window as the voice detector gets it. While a piece of
 * speech is open it re-reads the tail of it every [LiveTuning.intervalMs] and hands the words out as locked and tentative.
 * When the detector closes a piece, the last read locks it. [read] reads a closed piece (or what is left of it), [readTail]
 * one tail of an open piece; both return null when nothing can be read now, for example while no model is there. A read that
 * throws ends the preview, see [LiveTranscript]. [clock] is in milliseconds and only used to space the re-reads, so the
 * engine rests between two of them.
 *
 * A re-read that takes longer than [LiveTuning.slowReadMs] [LiveTuning.maxSlowReads] times in a row switches the re-reading
 * off for the rest of the recording: the preview then reads at pauses only, as it did before.
 */
internal class LiveReader(
    private val tuning: LiveTuning,
    private val read: suspend (Speech) -> List<Word>?,
    private val readTail: suspend (Speech) -> List<Word>?,
    private val enabled: () -> Boolean,
    private val clock: () -> Long,
    private val onText: (text: String, tentative: String) -> Unit,
    private val onWords: (locked: List<Word>, tentative: List<Word>) -> Unit = { _, _ -> },
) {
    private val locker = WordLocker(tuning)

    /** The text of the pieces that are closed. */
    private var committed = ""

    /** The words of the pieces that are closed, with their times. */
    private val committedWords = ArrayList<Word>()
    private var lastEndMs = 0L
    private var nextRereadAt = 0L
    private var slowReads = 0

    /** False once the re-reading switched itself off. */
    var rereading = true
        private set

    /**
     * Call after each window went to [detector]: handles the pieces it closed, or else re-reads the open piece when it is
     * time and [reread] allows it.
     */
    suspend fun afterWindow(detector: SpeechCutter, reread: Boolean = true) {
        var closed = false
        while (true) {
            val speech = detector.next() ?: break
            close(speech)
            closed = true
        }
        if (!closed && reread) reread(detector)
    }

    /**
     * The recording stopped: the piece still open is closed and read one last time, so its newest words are shown too.
     * That read covers what a re-read would, at most [LiveTuning.tailMaxMs] of unlocked audio with its context: older
     * tentative words are locked as they are.
     */
    suspend fun finish(detector: SpeechCutter) {
        detector.flush()
        var speech = detector.next()
        while (speech != null) {
            val following = detector.next()
            close(speech, last = following == null)
            speech = following
        }
    }

    private suspend fun reread(detector: SpeechCutter) {
        if (!rereading) return
        val startSample = detector.openStartSample ?: return
        val endMs = AudioFiles.durationMs(detector.openEndSample ?: return)
        if (clock() < nextRereadAt || !enabled()) return
        val pieceStartMs = AudioFiles.durationMs(startSample)
        if (locker.pieceStartMs != pieceStartMs) locker.begin(pieceStartMs)
        if (!locker.hasEnoughAudio(endMs)) return
        val tail = detector.peekOpen(samplesAt(locker.prepare(endMs))) ?: return
        val started = clock()
        val words = readTail(tail)
        val took = clock() - started
        nextRereadAt = maxOf(started + tuning.intervalMs, clock() + tuning.restMs)
        slowReads = if (took > tuning.slowReadMs) slowReads + 1 else 0
        if (slowReads >= tuning.maxSlowReads) {
            rereading = false
            Log.d(LOG_TAG, "Reading the live words takes too long on this phone: the preview reads at pauses only.")
        }
        if (words == null) return
        locker.update(words, endMs)
        publish()
    }

    /** The piece is closed: its last read locks the words that are left. The [last] piece of a recording reads only its tail. */
    private suspend fun close(speech: Speech, last: Boolean = false) {
        if (locker.pieceStartMs != speech.startMs) locker.begin(speech.startMs)
        val from = if (last) locker.prepare(speech.endMs) else maxOf(locker.pieceStartMs, locker.boundaryMs - tuning.contextMs)
        val rest = if (speech.endMs - locker.boundaryMs < MIN_LAST_READ_MS) {
            null
        } else {
            val skip = (samplesAt(from) - speech.startSample).toInt().coerceIn(0, speech.samples.size)
            read(if (skip == 0) speech else Speech(speech.startSample + skip, speech.samples.copyOfRange(skip, speech.samples.size)))
        }
        locker.finish(rest)
        val piece = joinWords(locker.lockedText, "")
        if (piece.isNotEmpty()) {
            committed = LiveTranscript.join(committed, lastEndMs, speech.startMs, piece)
            lastEndMs = speech.endMs
        }
        committedWords.addAll(locker.lockedWords)
        locker.begin(-1)
        onText(committed, "")
        onWords(committedWords.toList(), emptyList())
    }

    private fun publish() {
        val piece = joinWords(locker.lockedText, locker.tentativeText)
        val text = if (piece.isEmpty()) committed else LiveTranscript.join(committed, lastEndMs, locker.pieceStartMs, piece)
        onText(text, locker.tentativeText)
        onWords(committedWords + locker.lockedWords, locker.tentative)
    }

    private fun joinWords(locked: String, tentative: String) = listOf(locked, tentative).filter { it.isNotBlank() }.joinToString(" ").trim()

    private fun samplesAt(ms: Long) = ms * AudioConfig.SAMPLE_RATE / 1000

    private companion object {
        /** Less audio than this after the last locked word is not read again at the end of a piece. */
        const val MIN_LAST_READ_MS = 200L
    }
}
