package nl.elegast.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.elegast.core.TagSaveFailure
import nl.elegast.core.internal.TagStep
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagStepTest {
    private val saved = ArrayList<Triple<String, List<String>, List<String>>>()
    private val executor = Executors.newSingleThreadExecutor()
    private val io = executor.asCoroutineDispatcher()
    private val engineScope = CoroutineScope(SupervisorJob())
    private val step = TagStep(engineScope, { id, words, picked -> synchronized(saved) { saved.add(Triple(id, words, picked)) } }, io)

    @Test
    fun typedAndPickedTagsAreSavedAndTheStepCloses() = runBlocking {
        step.open("n1")

        step.finish("n1", "work, home", listOf("t1")).join()

        assertEquals(listOf(Triple("n1", listOf("work", "home"), listOf("t1"))), saved)
        assertEquals(null, step.prompt.value)
    }

    @Test
    fun theStepClosesWhenTheSaveFailsAndTheEntryIsKept() = runBlocking {
        val logged = ArrayList<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, e -> synchronized(logged) { logged.add(e) } })
        val failing = TagStep(scope, { _, _, _ -> throw IllegalStateException("database or disk is full") }, io)
        failing.open("n1")

        failing.finish("n1", "work, home", listOf("t1")).join()

        assertEquals(null, failing.prompt.value)
        assertEquals(TagSaveFailure("n1", "work, home", listOf("t1"), "database or disk is full", FailureReason.NO_SPACE), failing.failure.value)
        // The failure is reported through the flow, not thrown into the scope.
        assertEquals(0, synchronized(logged) { logged.size })
    }

    @Test
    fun aRetrySavesTheKeptEntryAndClearsTheFailure() = runBlocking {
        var full = true
        val flaky = TagStep(engineScope, { id, words, picked -> if (full) throw IllegalStateException("database or disk is full") else synchronized(saved) { saved.add(Triple(id, words, picked)) } }, io)
        flaky.open("n1")
        flaky.finish("n1", "work, home", listOf("t1")).join()
        assertTrue(saved.isEmpty())

        full = false
        flaky.retry().joinAll()
        assertEquals(null, flaky.failure.value)

        assertEquals(listOf(Triple("n1", listOf("work", "home"), listOf("t1"))), synchronized(saved) { saved.toList() })
    }

    @Test
    fun deletingANoteDropsItsFailedEntryAndKeepsTheOthers() = runBlocking {
        val existing = HashSet(listOf("n1", "n2"))
        val failing = TagStep(engineScope, { _, _, _ -> throw IllegalStateException("full") }, io, noteExists = { it in existing })
        failing.finish("n1", "work", emptyList()).join()
        failing.finish("n2", "home", emptyList()).join()

        existing.remove("n1")
        failing.forgetDeleted(listOf("n1", "n2"))

        assertEquals(listOf("n2"), failing.failures.value.map { it.noteId })
        assertEquals("n2", failing.failure.value?.noteId)
    }

    @Test
    fun aRetryDropsTheEntryOfADeletedNoteInsteadOfFailingForever() = runBlocking {
        val existing = HashSet(listOf("n1", "n2"))
        val calls = ArrayList<String>()
        var full = true
        val flaky = TagStep(engineScope, { id, _, _ -> synchronized(calls) { calls.add(id) }; if (full) throw IllegalStateException("full") }, io, noteExists = { it in existing })
        flaky.finish("n1", "work", emptyList()).join()
        flaky.finish("n2", "home", emptyList()).join()
        calls.clear()

        existing.remove("n1")
        full = false
        flaky.retry().joinAll()

        assertEquals(emptyList<TagSaveFailure>(), flaky.failures.value)
        assertEquals(listOf("n2"), synchronized(calls) { calls.toList() })
    }

    @Test
    fun aSaveForANoteDeletedMeanwhileLeavesNoEntry() = runBlocking {
        var exists = true
        val failing = TagStep(engineScope, { _, _, _ -> exists = false; throw IllegalStateException("no such note") }, io, noteExists = { exists })

        failing.finish("n1", "work", emptyList()).join()

        assertEquals(emptyList<TagSaveFailure>(), failing.failures.value)
    }

    @Test
    fun aRetryThatFailsAgainKeepsTheEntry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        val failing = TagStep(scope, { _, _, _ -> throw IllegalStateException("database or disk is full") }, io)
        failing.finish("n1", "work", emptyList()).join()
        val first = failing.failure.value

        failing.retry().joinAll()

        assertEquals(first, failing.failure.value)
    }

    @Test
    fun aSavedNoteDoesNotClearTheFailureOfAnotherNote() = runBlocking {
        val failing = TagStep(engineScope, { id, _, _ -> if (id == "n1") throw IllegalStateException("full") }, io)
        failing.finish("n1", "work", emptyList()).join()

        failing.finish("n2", "home", emptyList()).join()

        assertEquals("n1", failing.failure.value?.noteId)
        failing.dismissFailure()
        assertEquals(null, failing.failure.value)
    }

    @Test
    fun aSecondFailedSaveKeepsTheEntryOfTheFirstNote() = runBlocking {
        var full = true
        val flaky = TagStep(engineScope, { id, words, picked -> if (full) throw IllegalStateException("database or disk is full") else synchronized(saved) { saved.add(Triple(id, words, picked)) } }, io)
        flaky.finish("n1", "work", listOf("t1")).join()
        flaky.finish("n2", "home", emptyList()).join()
        // A new failure of the same note replaces only its own entry.
        flaky.finish("n1", "work, urgent", listOf("t1")).join()

        assertEquals(listOf("n1" to "work, urgent", "n2" to "home"), flaky.failures.value.map { it.noteId to it.typed })
        assertEquals("n1", flaky.failure.value?.noteId)

        full = false
        flaky.retry().joinAll()
        assertTrue(flaky.failures.value.isEmpty())
        assertEquals(setOf("n1", "n2"), synchronized(saved) { saved.map { it.first }.toSet() })
    }

    @get:org.junit.Rule
    val folder = org.junit.rules.TemporaryFolder()

    @Test
    fun theKeptEntriesSurviveARestartOfTheApp() = runBlocking {
        val file = java.io.File(folder.root, "tag-save-failures")
        val failing = TagStep(engineScope, { _, _, _ -> throw IllegalStateException("database or disk is full") }, io, file)
        failing.finish("n1", "work, \u00e9t\u00e9\ttab", listOf("t1", "t,2")).join()
        failing.finish("n2", "home", emptyList()).join()
        executor.submit {}.get()

        val restarted = TagStep(engineScope, { _, _, _ -> }, io, file)

        assertEquals(failing.failures.value, restarted.failures.value)
        assertEquals("n1", restarted.failure.value?.noteId)
        restarted.dismissFailure("n1")
        executor.submit {}.get()
        assertEquals(listOf("n2"), TagStep(engineScope, { _, _, _ -> }, io, file).failures.value.map { it.noteId })
        restarted.dismissFailure()
        executor.submit {}.get()
        assertTrue(!file.exists())
    }

    @Test
    fun aKeptEntryWrittenWithoutACodeReadsAsAnUnknownReason() {
        // The file of an older build has four parts on a line: note id, typed text, picked tag ids, reason.
        val file = java.io.File(folder.root, "tag-save-failures")
        file.writeText("n1\twork%2C+home\tt1,t2\tdisk is full\n", Charsets.UTF_8)

        val read = TagStep(engineScope, { _, _, _ -> }, io, file)

        val failure = read.failure.value!!
        assertEquals("n1", failure.noteId)
        assertEquals("work, home", failure.typed)
        assertEquals(listOf("t1", "t2"), failure.pickedTagIds)
        assertEquals("disk is full", failure.reason)
        assertEquals(FailureReason.UNKNOWN, failure.code)
    }

    @Test
    fun retryWithoutAFailureDoesNothing() {
        step.retry()

        assertTrue(saved.isEmpty())
    }

    @Test
    fun aFailedSaveLeavesTheStepOfANewerNoteOpen() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        val failing = TagStep(scope, { _, _, _ -> throw IllegalStateException("database or disk is full") }, io)
        failing.open("n2")

        failing.finish("n1", "work", emptyList()).join()

        assertEquals("n2", failing.prompt.value)
    }

    @Test
    fun aSaveThatStartedFinishesWhenTheScreenGoesAway() = runBlocking {
        // The sheet calls from its own scope, which ends when the sheet leaves the screen, for example when a new
        // recording starts right after OK. The save is held up until then, and must still happen.
        step.open("n1")
        val busy = CountDownLatch(1)
        executor.execute { busy.await() }
        val sheet = CoroutineScope(SupervisorJob())
        var save: Job? = null
        sheet.launch(start = CoroutineStart.UNDISPATCHED) { save = step.finish("n1", "work", emptyList()) }
        sheet.cancel()
        busy.countDown()
        save!!.join()

        assertEquals(listOf(Triple("n1", listOf("work"), emptyList<String>())), synchronized(saved) { saved.toList() })
    }

    @Test
    fun closingTheStepOfAnOlderNoteKeepsTheNewerOneOpen() {
        // The quick note screen closes some time after it showed note n1, when n2 may already wait for its tags.
        step.open("n1")
        step.open("n2")

        step.close("n1")

        assertEquals("n2", step.prompt.value)
    }

    @After
    fun stopThreads() {
        executor.shutdown()
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
    }
}
