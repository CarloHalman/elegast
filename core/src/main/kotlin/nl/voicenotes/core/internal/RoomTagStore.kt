package nl.voicenotes.core.internal

internal class RoomTagStore(private val db: VoiceNotesDb) : TagStore {
    private val dao = db.tags()

    override fun <T> inTransaction(block: () -> T): T = db.runInTransaction<T>(block)

    override fun tag(id: String) = dao.tag(id)?.let { TagRecord(it.id, it.label, it.about) }

    override fun tags() = dao.allTags().map { TagRecord(it.id, it.label, it.about) }

    override fun aliasOwner(fold: String) = dao.aliasOwner(fold)

    override fun aliases(id: String) = dao.aliases(id)

    override fun insertTag(tag: TagRecord) = dao.insertTag(TagEntity(tag.id, tag.label, tag.about))

    override fun addAlias(tagId: String, alias: String, fold: String) = dao.insertAlias(TagAliasEntity(fold, alias, tagId))

    override fun removeAlias(tagId: String, fold: String) = dao.deleteAlias(tagId, fold)

    override fun clearAliases(tagId: String) = dao.deleteAliasesOf(tagId)

    override fun setLabel(id: String, label: String) = dao.updateLabel(id, label)

    override fun setAbout(id: String, about: String) = dao.updateAbout(id, about)

    override fun links(id: String) = dao.linksOf(id).toSet()

    override fun addLink(a: String, b: String) = if (a < b) dao.addLink(a, b) else dao.addLink(b, a)

    override fun removeLink(a: String, b: String) = if (a < b) dao.removeLink(a, b) else dao.removeLink(b, a)

    override fun addNoteTag(noteId: String, tagId: String) = dao.addNoteTag(noteId, tagId)

    override fun moveNoteTags(from: String, to: String) = dao.copyNoteTags(from, to)

    override fun deleteTag(id: String) = dao.deleteTag(id)
}
