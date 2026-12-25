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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
    fun theStepClosesWhenTheSaveFails() = runBlocking {
        val logged = ArrayList<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, e -> synchronized(logged) { logged.add(e) } })
        val failing = TagStep(scope, { _, _, _ -> throw IllegalStateException("database or disk is full") }, io)
        failing.open("n1")

        failing.finish("n1", "work", emptyList()).join()

        assertEquals(null, failing.prompt.value)
        assertEquals(1, synchronized(logged) { logged.size })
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
