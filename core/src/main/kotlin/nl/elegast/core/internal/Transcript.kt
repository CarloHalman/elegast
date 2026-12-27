package nl.elegast.core.internal

import java.io.File

internal data class Word(val text: String, val startMs: Long, val endMs: Long)

/** One paragraph of a transcript: continuous speech from [startMs] to [endMs]. */
internal data class Paragraph(val startMs: Long, val endMs: Long, val text: String) {
    /** The words the text is made of, with their times, for the lines (see [WordTimes]). Not part of equality. */
    var words: List<Word> = emptyList()
}

/**
 * Tuning values for turning words into paragraphs. A paragraph is one train of thought, so the rule follows pauses and
 * sentence ends, never the sentences alone.
 */
internal object Splitting {
    /** A silence shorter than this is a breath and never splits a paragraph. */
    const val BREATH_MS = 800L

    /** A silence of at least this splits a paragraph when the word before it ends a sentence (. ? !). */
    const val SHORT_GAP_MS = 1500L

    /** A silence of at least this always splits a paragraph. */
    const val LONG_GAP_MS = 3000L

    /** A token never counts as longer than this, so a long skip in the model does not hide a pause. */
    const val MAX_TOKEN_MS = 400L

    /** Characters that may follow the closing . ? or ! of a sentence, such as a quote or a bracket. */
    private const val SENTENCE_CLOSERS = "\"')]}\u201d\u2019\u00bb"
    private const val SENTENCE_ENDS = ".?!"

    /** True when [text] ends a sentence: it ends in . ? or !, maybe followed by a closing quote or bracket. */
    fun endsSentence(text: String): Boolean =
        text.trimEnd().trimEnd { it in SENTENCE_CLOSERS }.lastOrNull()?.let { it in SENTENCE_ENDS } ?: false

    /**
     * True when a silence of [gapMs] after the words [previousText] starts a new paragraph: never for a breath, always
     * from [longGapMs], and from [shortGapMs] when [previousText] ends a sentence.
     */
    fun startsParagraph(
        gapMs: Long,
        previousText: String,
        breathMs: Long = BREATH_MS,
        shortGapMs: Long = SHORT_GAP_MS,
        longGapMs: Long = LONG_GAP_MS,
    ): Boolean = when {
        gapMs < breathMs -> false
        gapMs >= longGapMs -> true
        gapMs >= shortGapMs -> endsSentence(previousText)
        else -> false
    }
}

/**
 * Reads a recorded file: [cutter] finds the pieces of speech and [read] reads each one. The caller holds the model only
 * inside [read], one piece at a time, so the live preview of the next recording waits for one piece and
 * not for the whole note.
 */
internal suspend fun transcribeSpeech(pcm: File, cutter: SpeechCutter, read: suspend (Speech) -> TranscriptResult): TranscriptResult {
    val words = ArrayList<Word>()
    var language: String? = null

    suspend fun readClosed() {
        while (true) {
            val result = read(cutter.next() ?: break)
            words.addAll(result.words)
            if (language == null) language = result.language
        }
    }

    // The voice detector must get blocks of exactly its window size: larger blocks make it miss pauses.
    AudioFiles.readFloats(pcm, SpeechCutter.WINDOW) { block, n ->
        cutter.accept(if (n == block.size) block else block.copyOf(n))
        readClosed()
    }
    cutter.flush()
    readClosed()
    return TranscriptResult(words, language)
}

/** Groups [words] into paragraphs by the silences between them, see [Splitting.startsParagraph]. */
internal fun splitParagraphs(
    words: List<Word>,
    shortGapMs: Long = Splitting.SHORT_GAP_MS,
    longGapMs: Long = Splitting.LONG_GAP_MS,
): List<Paragraph> {
    val paragraphs = ArrayList<Paragraph>()
    var text = StringBuilder()
    var start = 0L
    var end = 0L
    var previous: Word? = null
    var current = ArrayList<Word>()

    fun flush() {
        if (text.isNotEmpty()) paragraphs.add(Paragraph(start, end, text.toString()).also { it.words = current })
        text = StringBuilder()
        current = ArrayList()
    }

    for (word in words) {
        if (previous == null) {
            start = word.startMs
        } else if (Splitting.startsParagraph(word.startMs - previous.endMs, previous.text, shortGapMs = shortGapMs, longGapMs = longGapMs)) {
            flush()
            start = word.startMs
        } else {
            text.append(' ')
        }
        text.append(word.text)
        current.add(word)
        end = word.endMs
        previous = word
    }
    flush()
    return paragraphs
}

/** Builds words with start and end times from the tokens of one recognised speech segment. */
internal object WordTimings {
    /** The recogniser marks the start of a word with a space, and some models with this mark. */
    private const val WORD_MARK = '\u2581'

    /**
     * [tokens] are SentencePiece tokens, where a leading space or word mark starts a word. [timestampsSec] and [durationsSec] are
     * relative to the segment, which starts at [offsetMs] and ends at [segmentEndMs]. Without usable timestamps the
     * words are spread evenly over the segment.
     */
    fun fromTokens(
        tokens: List<String>,
        timestampsSec: FloatArray,
        durationsSec: FloatArray,
        offsetMs: Long,
        segmentEndMs: Long,
    ): List<Word> {
        val groups = groupTokens(tokens)
        if (groups.isEmpty()) return emptyList()
        val hasTimes = timestampsSec.size == tokens.size
        val words = if (hasTimes) {
            groups.map { group ->
                val first = group.tokenIndexes.first()
                val last = group.tokenIndexes.last()
                val start = offsetMs + (timestampsSec[first] * 1000).toLong()
                val lastStart = offsetMs + (timestampsSec[last] * 1000).toLong()
                val nextStart = if (last + 1 < tokens.size) offsetMs + (timestampsSec[last + 1] * 1000).toLong() else segmentEndMs
                val tokenMs = if (durationsSec.size == tokens.size && durationsSec[last] > 0f) {
                    (durationsSec[last] * 1000).toLong()
                } else {
                    nextStart - lastStart
                }
                val end = lastStart + tokenMs.coerceIn(0L, Splitting.MAX_TOKEN_MS)
                Word(group.text, start, maxOf(end, start))
            }
        } else {
            val span = (segmentEndMs - offsetMs).coerceAtLeast(0L)
            groups.mapIndexed { i, group ->
                val start = offsetMs + span * i / groups.size
                val end = offsetMs + span * (i + 1) / groups.size
                Word(group.text, start, end)
            }
        }
        return words.mapIndexed { i, word ->
            val next = words.getOrNull(i + 1)
            if (next != null && word.endMs > next.startMs) word.copy(endMs = maxOf(word.startMs, next.startMs)) else word
        }
    }

    private class Group(val text: String, val tokenIndexes: List<Int>)

    private fun groupTokens(tokens: List<String>): List<Group> {
        val groups = ArrayList<Group>()
        var text = StringBuilder()
        var indexes = ArrayList<Int>()
        var pendingBreak = true

        fun flush() {
            if (text.isNotEmpty()) groups.add(Group(text.toString(), indexes))
            text = StringBuilder()
            indexes = ArrayList()
        }

        tokens.forEachIndexed { i, token ->
            val piece = token.trimStart(' ', WORD_MARK)
            val startsWord = piece.length < token.length || pendingBreak
            if (piece.isEmpty()) {
                pendingBreak = true
                return@forEachIndexed
            }
            if (startsWord) flush()
            pendingBreak = false
            text.append(piece)
            indexes.add(i)
        }
        flush()
        return groups
    }
}
