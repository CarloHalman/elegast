package nl.elegast.core.internal

import java.util.Locale

/** A small offline check that tells English from Dutch by counting common function words. */
internal object LanguageCheck {
    private const val MIN_HITS = 2
    private const val MIN_LEAD = 2

    // Words that mean something in both languages (is, in, of, was, had, door, me, we, he) are left out.
    private val english = setOf(
        "the", "and", "to", "it", "you", "that", "this", "with", "for", "have", "not", "are", "but", "they",
        "what", "from", "there", "would", "about", "which", "their", "will", "been", "can", "were", "your", "because",
        "then", "them", "some", "when", "i", "i'm", "it's", "don't", "that's", "my", "she", "do", "so", "just", "if",
        "or", "at", "be", "on", "as", "an", "going", "think",
    )
    private val dutch = setOf(
        "de", "het", "een", "en", "van", "ik", "je", "dat", "niet", "die", "op", "te", "zijn", "met", "voor", "maar",
        "ook", "er", "nog", "wel", "naar", "dit", "als", "aan", "om", "bij", "heeft", "hebben", "wordt", "ze", "kan",
        "moet", "gaan", "mijn", "uit", "hij", "wat", "hoe", "waar", "geen", "omdat", "dan", "zo", "zo'n", "wij", "jij", "u",
        "ben", "bent", "deze", "veel", "jouw", "toen", "weer", "nu", "ja", "nee",
    )

    /** "en" or "nl", or null when the text is too short or the counts are too close to tell. */
    fun detect(text: String): String? {
        val straight = text.lowercase(Locale.ROOT).replace('\u2019', '\'')
        val words = Regex("[\\p{L}']+").findAll(straight).map { it.value }.toList()
        val en = words.count { it in english }
        val nl = words.count { it in dutch }
        return when {
            en >= MIN_HITS && en >= nl * MIN_LEAD -> "en"
            nl >= MIN_HITS && nl >= en * MIN_LEAD -> "nl"
            else -> null
        }
    }
}
