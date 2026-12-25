package nl.elegast.core.internal

import java.text.Normalizer
import java.util.Locale
import nl.elegast.core.Tag

internal object Tags {
    /** NFKC, then case fold, then NFKC again. Accents are kept, so "Café" and "Cafe" differ. */
    fun fold(text: String): String {
        val first = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val folded = first.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
        return Normalizer.normalize(folded, Normalizer.Form.NFKC)
    }

    /** The words of typed input: split on spaces and commas. */
    fun typedWords(input: String): List<String> = input.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }

    /** The words of a spoken clip: lowercase, punctuation removed. */
    fun spokenWords(text: String): List<String> =
        text.lowercase(Locale.ROOT).replace(Regex("[\\p{P}\\p{S}]"), "").split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** The tag list for the screens, sorted by label. */
    fun listing(
        tags: List<TagEntity>,
        aliases: List<TagAliasEntity>,
        counts: List<TagCount>,
    ): List<Tag> {
        val aliasesByTag = aliases.groupBy { it.tagId }
        val countByTag = counts.associate { it.tagId to it.count }
        return tags.sortedBy { fold(it.label) }.map { tag ->
            Tag(
                id = tag.id,
                label = tag.label,
                about = tag.about,
                aliases = aliasesByTag[tag.id].orEmpty().map { it.alias }.sortedBy { fold(it) },
                noteCount = countByTag[tag.id] ?: 0,
            )
        }
    }
}
