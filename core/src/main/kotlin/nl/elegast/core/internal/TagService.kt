package nl.elegast.core.internal

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.elegast.core.FailureReason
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
    fun setLabel(id: String, label: String)
    fun setAbout(id: String, about: String)
    fun addNoteTag(noteId: String, tagId: String)
    fun deleteTag(id: String)
}

/** The tag rules: resolving words, labels and aliases, adding and deleting. */
internal class TagService(
    private val store: TagStore,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /**
     * Runs a change in one transaction. A failed database write, such as on a full storage, refuses the change with the
     * reason instead of ending the app: the tag screens call this straight from a button. It runs on the background
     * thread, so the callers need no switch of their own.
     */
    private suspend fun write(block: () -> TagResult): TagResult = withContext(Dispatchers.IO) {
        try {
            store.inTransaction { block() }
        } catch (e: RuntimeException) {
            TagResult.Refused("The tag could not be saved: ${Failures.rawOf(e)}", Failures.reasonOf(e, FailureReason.SAVE_FAILED))
        }
    }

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
    suspend fun add(label: String): TagResult {
        val clean = label.trim()
        if (clean.isEmpty()) return TagResult.Refused("A tag needs a label", FailureReason.TAG_NEEDS_LABEL)
        return write {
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

    suspend fun rename(id: String, label: String): TagResult {
        val clean = label.trim()
        if (clean.isEmpty()) return TagResult.Refused("A tag needs a label", FailureReason.TAG_NEEDS_LABEL)
        return write {
            val current = store.tag(id) ?: return@write TagResult.Refused("The tag no longer exists", FailureReason.TAG_GONE)
            if (current.label == clean) return@write TagResult.Ok
            when (val taken = claimAlias(id, clean)) {
                is TagResult.Refused -> taken
                TagResult.Ok -> {
                    store.setLabel(id, clean)
                    TagResult.Ok
                }
            }
        }
    }

    suspend fun addAlias(id: String, alias: String): TagResult {
        val clean = alias.trim()
        if (clean.isEmpty()) return TagResult.Refused("An alias cannot be empty", FailureReason.ALIAS_EMPTY)
        return write {
            if (store.tag(id) == null) TagResult.Refused("The tag no longer exists", FailureReason.TAG_GONE) else claimAlias(id, clean)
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
        store.tag(owner)?.label.orEmpty().let { holder ->
            TagResult.Refused("\"$name\" is taken: it is already a name of the tag \"$holder\"", FailureReason.ALIAS_TAKEN, listOf(name, holder))
        }

    suspend fun removeAlias(id: String, alias: String): TagResult {
        val fold = Tags.fold(alias)
        return write {
            val tag = store.tag(id) ?: return@write TagResult.Refused("The tag no longer exists", FailureReason.TAG_GONE)
            if (Tags.fold(tag.label) == fold) {
                TagResult.Refused("The main label always stays an alias", FailureReason.MAIN_ALIAS_STAYS)
            } else {
                store.removeAlias(id, fold)
                TagResult.Ok
            }
        }
    }

    suspend fun setAbout(id: String, about: String): TagResult = write {
        store.setAbout(id, about.trim())
        TagResult.Ok
    }

    /** Removes the tag and its aliases and takes it off its notes. The notes and their text stay. */
    suspend fun delete(id: String): TagResult = write {
        if (store.tag(id) == null) return@write TagResult.Refused("The tag no longer exists", FailureReason.TAG_GONE)
        store.deleteTag(id)
        TagResult.Ok
    }
}
