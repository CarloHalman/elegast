package nl.elegast.core.internal

/** A paragraph with the speaker that said it, or null when no speaker is known. */
internal data class SpokenParagraph(val paragraph: Paragraph, val speaker: String?)

/**
 * Gives the words of a transcript to the speakers a [Diarizer] found, and cuts the paragraphs where the speaker changes.
 * It never changes a word: only the speaker of a paragraph and where a paragraph ends come from the turns.
 */
internal object SpeakerMerge {
    /** A word that falls in no turn takes the nearest turn when that is this close, else the speaker of the word before it. */
    const val NEAREST_MS = 500L

    /** The label of the speaker with this number, counting from 1: "Speaker 1". */
    fun label(number: Int) = "Speaker $number"

    /**
     * The speaker label of every word, in the order of [words]: the turn that overlaps the word most. Speakers are
     * numbered in the order they first speak in [words], so the first voice of the note is always Speaker 1. A single
     * word between two words of the same speaker is taken as a slip of the timing and goes with them. A word that no turn
     * is near takes the speaker of the word before it, or the first known one when it starts the note.
     */
    fun labelWords(words: List<Word>, turns: List<SpeakerTurn>): List<String?> {
        if (words.isEmpty() || turns.isEmpty()) return List(words.size) { null }
        val raw = words.map { rawSpeaker(it, turns) }
        val filled = fillGaps(raw)
        val smoothed = smoothSingles(filled)
        val numbers = LinkedHashMap<String, Int>()
        return smoothed.map { id -> id?.let { label(numbers.getOrPut(it) { numbers.size + 1 }) } }
    }

    /**
     * Groups [words] into paragraphs by the silences between them (see [splitParagraphs]) and by the speaker: a change
     * of speaker always starts a paragraph. Without [turns] the paragraphs have no speaker.
     */
    fun paragraphs(words: List<Word>, turns: List<SpeakerTurn>): List<SpokenParagraph> {
        if (turns.isEmpty()) return splitParagraphs(words).map { SpokenParagraph(it, null) }
        val labels = labelWords(words, turns)
        val result = ArrayList<SpokenParagraph>()
        var from = 0
        while (from < words.size) {
            var to = from + 1
            while (to < words.size && labels[to] == labels[from]) to++
            splitParagraphs(words.subList(from, to)).forEach { result.add(SpokenParagraph(it, labels[from])) }
            from = to
        }
        return result
    }

    private fun rawSpeaker(word: Word, turns: List<SpeakerTurn>): String? {
        var best: SpeakerTurn? = null
        var bestOverlap = 0L
        for (turn in turns) {
            val overlap = minOf(word.endMs, turn.endMs) - maxOf(word.startMs, turn.startMs)
            if (overlap > bestOverlap) {
                best = turn
                bestOverlap = overlap
            }
        }
        if (best != null) return best.speaker
        // A word of no length, or one between two turns: the turn that is closest to its middle, when close enough.
        val middle = (word.startMs + word.endMs) / 2
        val nearest = turns.minByOrNull { distance(middle, it) } ?: return null
        return if (distance(middle, nearest) <= NEAREST_MS) nearest.speaker else null
    }

    private fun distance(at: Long, turn: SpeakerTurn): Long = when {
        at < turn.startMs -> turn.startMs - at
        at > turn.endMs -> at - turn.endMs
        else -> 0L
    }

    private fun fillGaps(raw: List<String?>): List<String?> {
        val first = raw.firstOrNull { it != null } ?: return raw
        var previous = first
        return raw.map { id -> (id ?: previous).also { previous = it } }
    }

    private fun smoothSingles(ids: List<String?>): List<String?> =
        ids.mapIndexed { i, id ->
            val before = ids.getOrNull(i - 1)
            val after = ids.getOrNull(i + 1)
            if (before != null && before == after && id != before) before else id
        }
}
