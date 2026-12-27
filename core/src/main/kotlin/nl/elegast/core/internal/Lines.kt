package nl.elegast.core.internal

import nl.elegast.core.TextLine

/**
 * Every value of the line rule in one place. A note is shown as lines, about one sentence each, cut by timing and by
 * . ? ! only, never by the words themselves, so it works the same for every speech model:
 * - a silence of at least [pauseMs] always starts a new line;
 * - a word that ends in . ? ! followed by at least [stopSilenceMs] of silence starts one, once the line is at least
 *   [stopMinLineMs] long, so short sentences said in one go stay together;
 * - a group of words shorter than [islandMaxMs] with at least [islandSilenceMs] of silence before and after it, such as
 *   a lone "um", becomes a line of its own.
 */
internal data class LineTuning(
    val pauseMs: Long = 2_000,
    val stopSilenceMs: Long = 250,
    val stopMinLineMs: Long = 4_000,
    val islandMaxMs: Long = 600,
    val islandSilenceMs: Long = 450,
) {
    companion object {
        val DEFAULT = LineTuning()
    }
}

/** Cuts words into lines by [LineTuning]. Pure, so the rule is tested on the JVM with made up word times. */
internal object LineRule {
    /**
     * The indexes of the words after which a new line starts.
     *
     * For a saved note ([lockedCount] null) every word is final and the end of the list closes the last line. For the
     * live text, the words from [lockedCount] on are tentative: a break needs the words on both sides of it locked, and
     * the silence after the last locked word counts only once the word after it is locked too. Locked words never change
     * and only grow at the end, so a break once shown is never taken back; the tentative words grow the last line.
     *
     * [forced] are indexes after which a line always ends, such as the end of a paragraph; the next line counts its
     * length from there.
     */
    fun breaks(words: List<Word>, lockedCount: Int? = null, forced: Set<Int> = emptySet(), tuning: LineTuning = LineTuning.DEFAULT): Set<Int> {
        val n = words.size
        if (n == 0) return emptySet()
        val live = lockedCount != null
        val locked = lockedCount ?: n
        // The silence after each word. The last word of a saved note has endless silence after it, but its line ends
        // with the note anyway. Live, a tentative word has none, and a locked word before a tentative one has no silence yet.
        val limit = if (live) n else n - 1
        val gaps = LongArray(n) { i ->
            when {
                i >= limit -> Long.MAX_VALUE
                live && i >= locked -> -1L
                live && i + 1 >= locked -> 0L
                else -> words[i + 1].startMs - words[i].endMs
            }
        }
        val breaks = HashSet<Int>()
        var lineStart = 0
        for (i in 0 until limit) {
            val stop = gaps[i] >= tuning.stopSilenceMs && endsSentence(words[i].text) &&
                words[i].endMs - words[lineStart].startMs >= tuning.stopMinLineMs
            if (gaps[i] >= tuning.pauseMs || stop || (i in forced && i < locked - 1)) {
                breaks.add(i)
                lineStart = i + 1
            }
        }
        // A short group of words with silence on both sides, such as a lone filler word, gets a line of its own.
        var j = 0
        while (j < n) {
            var k = j
            while (k < n - 1 && gaps[k] < tuning.islandSilenceMs) k++
            if (j > 0 && k < limit && gaps[j - 1] >= tuning.islandSilenceMs && gaps[k] >= tuning.islandSilenceMs &&
                words[k].endMs - words[j].startMs < tuning.islandMaxMs
            ) {
                breaks.add(j - 1)
                breaks.add(k)
            }
            j = k + 1
        }
        return breaks
    }

    /**
     * True when [text] ends a sentence: . ? or !, maybe followed by a closing quote or bracket. Three dots or an ellipsis
     * trail off and do not end one.
     */
    fun endsSentence(text: String): Boolean = SENTENCE_END.containsMatchIn(text) && !TRAILING_OFF.containsMatchIn(text)

    /**
     * The live lines of [locked] words followed by [tentative] ones, with the rule for live text (see [breaks]): the
     * tentative words always end the last line.
     */
    fun liveLines(locked: List<Word>, tentative: List<Word>, tuning: LineTuning = LineTuning.DEFAULT): List<TextLine> {
        val words = locked + tentative
        return spans(words.size, breaks(words, lockedCount = locked.size, tuning = tuning)).map { span ->
            val settled = span.filter { it < locked.size }.joinToString(" ") { words[it].text }
            val open = span.filter { it >= locked.size }.joinToString(" ") { words[it].text }
            TextLine(words[span.first].startMs, settled, open)
        }
    }

    /** [count] words cut at [breaks], each line as the range of its word indexes. */
    fun spans(count: Int, breaks: Set<Int>): List<IntRange> {
        val out = ArrayList<IntRange>()
        var from = 0
        for (i in breaks.sorted()) {
            if (i < from || i >= count) continue
            out.add(from..i)
            from = i + 1
        }
        if (from < count) out.add(from until count)
        return out
    }

    private val SENTENCE_END = Regex("[.?!][\"')\\]\u201d\u2019]*$")
    private val TRAILING_OFF = Regex("(\\.\\.\\.|\u2026)[\"')\\]]*$")
}

/**
 * The word times of a saved paragraph, kept next to its text so its lines can be made again when [LineTuning] changes.
 * Each word is its start after the start of the paragraph and its length, in milliseconds, in the order of the words of
 * the text: "120,340 610,200". The times only count while the text has as many words as there are times, so a hand edit
 * that adds or removes words leaves the paragraph as one line.
 */
internal object WordTimes {
    /** The times of the words of [paragraph], or null when a word would not come back as one word of its text. */
    fun encode(paragraph: Paragraph): String? {
        val words = paragraph.words
        if (words.isEmpty() || words.any { it.text.isBlank() || it.text.any(Char::isWhitespace) }) return null
        if (words.size != split(paragraph.text).size) return null
        return words.joinToString(" ") { "${it.startMs - paragraph.startMs},${(it.endMs - it.startMs).coerceAtLeast(0)}" }
    }

    /** The words of a paragraph of [text] that starts at [startMs], or null when [times] are missing or do not fit. */
    fun decode(startMs: Long, text: String, times: String?): List<Word>? {
        if (times.isNullOrEmpty()) return null
        val texts = split(text)
        val pairs = times.split(' ')
        if (pairs.size != texts.size) return null
        return texts.mapIndexed { i, word ->
            val comma = pairs[i].indexOf(',')
            val start = pairs[i].substring(0, comma.coerceAtLeast(0)).toLongOrNull() ?: return null
            val length = pairs[i].substring(comma + 1).toLongOrNull() ?: return null
            Word(word, startMs + start, startMs + start + length)
        }
    }

    /**
     * The lines of each of [segments], in their order. The rule runs over the words of the whole note, and the end of
     * each paragraph always ends a line. A paragraph without word times is one line.
     */
    fun lines(segments: List<SegmentEntity>, tuning: LineTuning = LineTuning.DEFAULT): List<List<TextLine>> {
        val decoded = segments.map { decode(it.startMs, it.text, it.wordTimes) }
        val words = ArrayList<Word>()
        val ends = HashSet<Int>()
        decoded.forEach { segmentWords ->
            if (!segmentWords.isNullOrEmpty()) {
                words.addAll(segmentWords)
                ends.add(words.size - 1)
            }
        }
        val spans = LineRule.spans(words.size, LineRule.breaks(words, forced = ends, tuning = tuning))
        var next = 0
        return segments.mapIndexed { i, segment ->
            val segmentWords = decoded[i]
            if (segmentWords.isNullOrEmpty()) return@mapIndexed listOf(TextLine(segment.startMs, segment.text))
            val lines = ArrayList<TextLine>()
            val last = next + segmentWords.size - 1
            for (span in spans) {
                if (span.first < next || span.last > last) continue
                lines.add(TextLine(words[span.first].startMs, span.joinToString(" ") { words[it].text }))
            }
            next = last + 1
            lines
        }
    }

    private fun split(text: String): List<String> = text.split(' ', '\n', '\t').filter { it.isNotEmpty() }
}

/** The line with its tentative words taken as they are, for a preview that ended before it could read them again. */
internal fun TextLine.settled(): TextLine =
    if (tentative.isEmpty()) this else copy(text = listOf(text, tentative).filter { it.isNotEmpty() }.joinToString(" "), tentative = "")
