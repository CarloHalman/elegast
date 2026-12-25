package nl.elegast.core

import nl.elegast.core.internal.TagRecord
import nl.elegast.core.internal.TagStore

/** A tag store in memory with the same rules as the database: aliases are unique, deleting a tag removes what points to it. */
internal class InMemoryTagStore : TagStore {
    val records = LinkedHashMap<String, TagRecord>()
    val aliasRows = LinkedHashMap<String, Pair<String, String>>()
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

    override fun addNoteTag(noteId: String, tagId: String) {
        noteTags.add(noteId to tagId)
    }

    override fun moveNoteTags(from: String, to: String) {
        noteTags.filter { it.second == from }.forEach { noteTags.add(it.first to to) }
    }

    override fun deleteTag(id: String) {
        records.remove(id)
        aliasRows.values.removeAll { it.first == id }
        noteTags.removeAll { it.second == id }
    }
}
