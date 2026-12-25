package nl.voicenotes.core

import nl.voicenotes.core.internal.TagRecord
import nl.voicenotes.core.internal.TagStore

/** A tag store in memory with the same rules as the database: aliases are unique, deleting a tag removes what points to it. */
internal class InMemoryTagStore : TagStore {
    val records = LinkedHashMap<String, TagRecord>()
    val aliasRows = LinkedHashMap<String, Pair<String, String>>()
    val linkPairs = HashSet<Set<String>>()
    val noteTags = HashSet<Pair<String, String>>()

    override fun <T> inTransaction(block: () -> T): T = block()

    override fun tag(id: String) = records[id]

    override fun tags() = records.values.toList()

    override fun aliasOwner(fold: String) = aliasRows[fold]?.first

    override fun aliases(id: String) = aliasRows.values.filter { it.first == id }.map { it.second }

    override fun insertTag(tag: TagRecord) {
        records[tag.id] = tag
    }

    override fun addAlias(tagId: String, alias: String, fold: String) {
        check(fold !in aliasRows) { "alias $fold is not unique" }
        aliasRows[fold] = tagId to alias
    }

    override fun removeAlias(tagId: String, fold: String) {
        if (aliasRows[fold]?.first == tagId) aliasRows.remove(fold)
    }

    override fun clearAliases(tagId: String) {
        aliasRows.values.removeAll { it.first == tagId }
    }

    override fun setLabel(id: String, label: String) {
        records[id] = records.getValue(id).copy(label = label)
    }

    override fun setAbout(id: String, about: String) {
        records[id] = records.getValue(id).copy(about = about)
    }

    override fun links(id: String) = linkPairs.filter { id in it }.flatMap { it - id }.toSet()

    override fun addLink(a: String, b: String) {
        linkPairs.add(setOf(a, b))
    }

    override fun removeLink(a: String, b: String) {
        linkPairs.remove(setOf(a, b))
    }

    override fun addNoteTag(noteId: String, tagId: String) {
        noteTags.add(noteId to tagId)
    }

    override fun moveNoteTags(from: String, to: String) {
        noteTags.filter { it.second == from }.forEach { noteTags.add(it.first to to) }
    }

    override fun deleteTag(id: String) {
        records.remove(id)
        aliasRows.values.removeAll { it.first == id }
        linkPairs.removeAll { id in it }
        noteTags.removeAll { it.second == id }
    }
}
