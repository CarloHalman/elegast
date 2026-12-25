package nl.elegast.core

import nl.elegast.core.internal.TagRecord
import nl.elegast.core.internal.TagService
import nl.elegast.core.internal.TagStore
import nl.elegast.core.internal.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TagServiceTest {
    private lateinit var store: InMemoryTagStore
    private lateinit var service: TagService
    private var counter = 0

    @Before
    fun setUp() {
        store = InMemoryTagStore()
        counter = 0
        service = TagService(store) { "t${++counter}" }
    }

    private fun refusal(result: TagResult): String = (result as TagResult.Refused).message

    @Test
    fun anUnknownWordMakesATagWithItsLabelAsAlias() {
        val id = service.resolve("Work")!!
        assertEquals("Work", store.tag(id)!!.label)
        assertEquals(listOf("Work"), store.aliases(id))
    }

    @Test
    fun theExactLabelResolvesToTheSameTag() {
        val id = service.resolve("Work")
        assertEquals(id, service.resolve("Work"))
        assertEquals(1, store.records.size)
    }

    @Test
    fun anAliasResolvesToItsTag() {
        val id = service.resolve("Work")!!
        assertEquals(TagResult.Ok, service.addAlias(id, "job"))
        assertEquals(id, service.resolve("job"))
        assertEquals(id, service.resolve("JOB"))
        assertEquals(1, store.records.size)
    }

    @Test
    fun aDifferentCaseOfALabelFindsTheTagThroughItsAlias() {
        val id = service.resolve("Work")!!
        assertEquals(id, service.resolve("work"))
    }

    @Test
    fun accentsMakeANewTag() {
        val cafe = service.resolve("Cafe")
        assertNotEquals(cafe, service.resolve("Caf\u00e9"))
        assertEquals(2, store.records.size)
    }

    @Test
    fun blankWordsResolveToNothing() {
        assertNull(service.resolve("  "))
        assertTrue(store.records.isEmpty())
    }

    @Test
    fun anExactLabelBeatsAnAliasOfAnotherTag() {
        val work = service.resolve("Work")!!
        val job = service.resolve("Job")!!
        // Job is also given as an alias by hand, bypassing the uniqueness check, to see which rule comes first.
        store.aliasRows[Tags.fold("Job")] = work to "Job"
        assertEquals(job, service.resolve("Job"))
    }

    @Test
    fun anAliasHeldByAnotherTagIsRefusedWithAMessage() {
        val work = service.resolve("Work")!!
        val home = service.resolve("Home")!!
        service.addAlias(work, "job")
        val message = refusal(service.addAlias(home, "JOB"))
        assertTrue(message, message.contains("taken"))
        assertTrue(message, message.contains("Work"))
        assertEquals(work, store.aliasOwner(Tags.fold("job")))
    }

    @Test
    fun theSameAliasOnTheSameTagIsFine() {
        val work = service.resolve("Work")!!
        assertEquals(TagResult.Ok, service.addAlias(work, "WORK"))
        assertEquals(1, store.aliases(work).size)
    }

    @Test
    fun renameAddsTheNewLabelAndKeepsTheOldOne() {
        val id = service.resolve("Work")!!
        assertEquals(TagResult.Ok, service.rename(id, "Job"))
        assertEquals("Job", store.tag(id)!!.label)
        assertEquals(setOf("Work", "Job"), store.aliases(id).toSet())
        assertEquals(id, service.resolve("work"))
    }

    @Test
    fun renameToANameAnotherTagHoldsIsRefused() {
        val work = service.resolve("Work")!!
        val home = service.resolve("Home")!!
        val message = refusal(service.rename(home, "work"))
        assertTrue(message.contains("taken"))
        assertEquals("Home", store.tag(home)!!.label)
        assertEquals("Work", store.tag(work)!!.label)
    }

    @Test
    fun theMainLabelCannotBeRemovedAsAlias() {
        val id = service.resolve("Work")!!
        assertTrue(service.removeAlias(id, "work") is TagResult.Refused)
        service.addAlias(id, "job")
        assertEquals(TagResult.Ok, service.removeAlias(id, "Job"))
        assertEquals(listOf("Work"), store.aliases(id))
    }

    @Test
    fun taggingANoteResolvesWordsAndPickedTags() {
        val work = service.resolve("Work")!!
        val ideas = service.resolve("ideas")!!
        service.tagNote("n1", listOf("WORK", "fresh", " "), listOf(ideas, "missing"))
        val tagged = store.noteTags.filter { it.first == "n1" }.map { it.second }.toSet()
        assertEquals(3, tagged.size)
        assertTrue(work in tagged && ideas in tagged)
        assertEquals("fresh", store.tag((tagged - work - ideas).single())!!.label)
    }

    @Test
    fun mergeMovesLabelAliasesAndNotes() {
        val keep = service.resolve("Work")!!
        val gone = service.resolve("Job")!!
        val other = service.resolve("Office")!!
        service.addAlias(gone, "career")
        service.setAbout(gone, "paid things")
        store.addNoteTag("n1", gone)
        store.addNoteTag("n2", gone)
        store.addNoteTag("n2", keep)

        assertEquals(TagResult.Ok, service.merge(keep, gone))

        assertNull(store.tag(gone))
        assertEquals(setOf("Work", "Job", "career"), store.aliases(keep).toSet())
        assertEquals(keep, service.resolve("career"))
        assertEquals(keep, service.resolve("job"))
        assertEquals(setOf("n1" to keep, "n2" to keep), store.noteTags)
        assertEquals("paid things", store.tag(keep)!!.about)
        assertEquals(setOf(keep, other), store.records.keys)
    }

    @Test
    fun mergeKeepsTheAboutTextOfTheKeptTag() {
        val keep = service.resolve("Work")!!
        val gone = service.resolve("Job")!!
        service.setAbout(keep, "mine")
        service.setAbout(gone, "other")
        service.merge(keep, gone)
        assertEquals("mine", store.tag(keep)!!.about)
    }

    @Test
    fun mergeNeedsTwoDifferentTags() {
        val a = service.resolve("a")!!
        assertTrue(service.merge(a, a) is TagResult.Refused)
        assertTrue(service.merge(a, "missing") is TagResult.Refused)
        assertEquals(1, store.records.size)
    }

    @Test
    fun aNewTagHasItsLabelAsAlias() {
        assertEquals(TagResult.Ok, service.add("  Garden "))
        val id = store.records.values.single { it.label == "Garden" }.id
        assertEquals(listOf("Garden"), store.aliases(id))
        assertEquals(id, service.resolve("garden"))
    }

    @Test
    fun aNewTagNeedsAFreeLabel() {
        val work = service.resolve("Work")!!
        service.addAlias(work, "job")

        assertEquals("\"JOB\" is taken: it is already a name of the tag \"Work\"", refusal(service.add("JOB")))
        assertTrue(service.add("work") is TagResult.Refused)
        assertEquals("A tag needs a label", refusal(service.add("   ")))
        assertEquals(1, store.records.size)
    }

    @Test
    fun deletingATagTakesItOffItsNotesOnly() {
        service.tagNote("n1", listOf("Work", "Home"), emptyList())
        service.tagNote("n2", listOf("Work"), emptyList())
        val work = service.resolve("Work")!!
        val home = service.resolve("Home")!!
        service.addAlias(work, "job")

        assertEquals(TagResult.Ok, service.delete(work))

        assertNull(store.tag(work))
        assertEquals(setOf("n1" to home), store.noteTags)
        assertEquals(listOf("Home"), store.aliasRows.values.map { it.second })
        // Its names are free again.
        assertNotEquals(work, service.resolve("job"))
    }

    @Test
    fun deletingATagThatIsGoneIsRefused() {
        assertEquals("The tag no longer exists", refusal(service.delete("missing")))
    }

    @Test
    fun aFailedDatabaseWriteRefusesTheChangeInsteadOfThrowing() {
        val id = service.resolve("Work")!!
        val full = object : TagStore by store {
            override fun insertTag(tag: TagRecord) = throw IllegalStateException("database or disk is full")
            override fun addAlias(tagId: String, alias: String, fold: String) = throw IllegalStateException("database or disk is full")
            override fun setAbout(id: String, about: String) = throw IllegalStateException("database or disk is full")
            override fun deleteTag(id: String) = throw IllegalStateException("database or disk is full")
        }
        val failing = TagService(full) { "t${++counter}" }

        for (result in listOf(failing.add("Home"), failing.addAlias(id, "job"), failing.setAbout(id, "paid things"), failing.delete(id))) {
            assertEquals("The tag could not be saved: database or disk is full", refusal(result))
        }
        assertEquals(listOf("Work"), store.aliases(id))
    }
}
