package nl.elegast.core.internal

import java.util.UUID
import nl.elegast.core.TagResult

internal data class TagRecord(val id: String, val label: String, val about: String)

/** What the tag rules need from the database. */
internal interface TagStore {
    fun <T> inTransaction(block: () -> T): T
    fun tag(id: String): TagRecord?
    fun tags(): List<TagRecord>
    fun aliasOwner(fold: String): String?
    fun aliases(id: String): List<String>
    fun insertTag(tag: TagRecord)
    fun addAlias(tagId: String, alias: String, fold: String)
    fun removeAlias(tagId: String, fold: String)
    fun clearAliases(tagId: String)
    fun setLabel(id: String, label: String)
    fun setAbout(id: String, about: String)
    fun addNoteTag(noteId: String, tagId: String)
    fun moveNoteTags(from: String, to: String)
    fun deleteTag(id: String)
}

/** The tag rules: resolving words, labels and aliases, adding, merging and deleting. */
internal class TagService(
    private val store: TagStore,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** The tag a word means: the exact label first, then an alias. A word that matches nothing makes a new tag. */
    fun resolve(word: String): String? {
        val clean = word.trim()
        if (clean.isEmpty()) return null
        return store.inTransaction {
            store.tags().firstOrNull { it.label == clean }?.id
                ?: store.aliasOwner(Tags.fold(clean))
                ?: create(clean)
        }
    }

    private fun create(label: String): String {
        val id = newId()
        store.insertTag(TagRecord(id, label, ""))
        store.addAlias(id, label, Tags.fold(label))
        return id
    }

    /** Makes a tag with [label]. Refused when the label is empty or already a name of a tag. */
    fun add(label: String): TagResult {
        val clean = label.trim()
        if (clean.isEmpty()) return TagResult.Refused("A tag needs a label")
        return store.inTransaction {
            val owner = store.aliasOwner(Tags.fold(clean))
            if (owner != null) {
                taken(clean, owner)
            } else {
                create(clean)
                TagResult.Ok
            }
        }
    }

    /** Adds the picked tags and the tags of the words to the note. */
    fun tagNote(noteId: String, words: List<String>, pickedTagIds: List<String>) {
        store.inTransaction {
            for (id in pickedTagIds) if (store.tag(id) != null) store.addNoteTag(noteId, id)
            for (word in words) resolve(word)?.let { store.addNoteTag(noteId, it) }
        }
    }

    fun rename(id: String, label: String): TagResult {
        val clean = label.trim()
        if (clean.isEmpty()) return TagResult.Refused("A tag needs a label")
        return store.inTransaction {
            val current = store.tag(id) ?: return@inTransaction TagResult.Refused("The tag no longer exists")
            if (current.label == clean) return@inTransaction TagResult.Ok
            when (val taken = claimAlias(id, clean)) {
                is TagResult.Refused -> taken
                TagResult.Ok -> {
                    store.setLabel(id, clean)
                    TagResult.Ok
                }
            }
        }
    }

    fun addAlias(id: String, alias: String): TagResult {
        val clean = alias.trim()
        if (clean.isEmpty()) return TagResult.Refused("An alias cannot be empty")
        return store.inTransaction {
            if (store.tag(id) == null) TagResult.Refused("The tag no longer exists") else claimAlias(id, clean)
        }
    }

    /** Stores [alias] for the tag. Refused when another tag already holds it. */
    private fun claimAlias(id: String, alias: String): TagResult {
        val fold = Tags.fold(alias)
        val owner = store.aliasOwner(fold)
        return when {
            owner == null -> {
                store.addAlias(id, alias, fold)
                TagResult.Ok
            }
            owner == id -> TagResult.Ok
            else -> taken(alias, owner)
        }
    }

    private fun taken(name: String, owner: String) =
        TagResult.Refused("\"$name\" is taken: it is already a name of the tag \"${store.tag(owner)?.label}\"")

    fun removeAlias(id: String, alias: String): TagResult {
        val fold = Tags.fold(alias)
        return store.inTransaction {
            val tag = store.tag(id) ?: return@inTransaction TagResult.Refused("The tag no longer exists")
            if (Tags.fold(tag.label) == fold) {
                TagResult.Refused("The main label always stays an alias")
            } else {
                store.removeAlias(id, fold)
                TagResult.Ok
            }
        }
    }

    fun setAbout(id: String, about: String) = store.inTransaction { store.setAbout(id, about.trim()) }

    /** The label and aliases of [mergedId] become aliases of [keepId], its notes move over, and it is removed. */
    fun merge(keepId: String, mergedId: String): TagResult {
        if (keepId == mergedId) return TagResult.Refused("Choose two different tags")
        return store.inTransaction {
            val keep = store.tag(keepId) ?: return@inTransaction TagResult.Refused("The tag no longer exists")
            val merged = store.tag(mergedId) ?: return@inTransaction TagResult.Refused("The tag no longer exists")
            val names = (store.aliases(mergedId) + merged.label).distinctBy { Tags.fold(it) }
            store.clearAliases(mergedId)
            for (name in names) {
                val fold = Tags.fold(name)
                if (store.aliasOwner(fold) == null) store.addAlias(keepId, name, fold)
            }
            store.moveNoteTags(mergedId, keepId)
            if (keep.about.isBlank() && merged.about.isNotBlank()) store.setAbout(keepId, merged.about)
            store.deleteTag(mergedId)
            TagResult.Ok
        }
    }

    /** Removes the tag and its aliases and takes it off its notes. The notes and their text stay. */
    fun delete(id: String): TagResult = store.inTransaction {
        if (store.tag(id) == null) return@inTransaction TagResult.Refused("The tag no longer exists")
        store.deleteTag(id)
        TagResult.Ok
    }
}
