package nl.elegast.app.screens

import nl.elegast.app.*

import android.Manifest
import android.app.Application
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTestFlags
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import nl.elegast.app.ui.Appearance
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * The Compose test rule every screen test uses. The rule runs the effects of a screen (LaunchedEffect, produceState) on a
 * test dispatcher that is unconfined by default. After a withContext(Dispatchers.IO) such an effect carries on on the IO
 * thread, so it wrote state off the main thread and crashed a test now and then. A standard test dispatcher queues the
 * effect on the test clock, which the main thread runs, as the main dispatcher does in the app.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
fun createMainThreadComposeRule(): ComposeContentTestRule {
    ComposeUiTestFlags.isStandardTestDispatcherSupportEnabled = true
    return ResetsAppGlobals(createComposeRule(StandardTestDispatcher()))
}

/**
 * Puts the core and the clocks of the app back to their defaults. Robolectric keeps the app classes, and so these
 * globals, from one test to the next, so a test that does not reset them sees the fake core and the clock of an earlier one.
 */
fun resetAppGlobals() {
    ElegastSource.override = null
    AppClock.source = System::currentTimeMillis
    AppClock.elapsedSource = SystemClock::elapsedRealtime
}

/** A rule that runs [resetAppGlobals] after the tests of [rule]. */
private class ResetsAppGlobals(private val rule: ComposeContentTestRule) : ComposeContentTestRule by rule {
    private val reset = object : ExternalResource() {
        override fun after() = resetAppGlobals()
    }

    override fun apply(base: Statement, description: Description): Statement =
        RuleChain.outerRule(reset).around(rule).apply(base, description)
}

/** Same as [createMainThreadComposeRule], for a rule that starts the activity [A]. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
inline fun <reified A : ComponentActivity> createMainThreadAndroidComposeRule() =
    createAndroidComposeRule<A>(StandardTestDispatcher().also { ComposeUiTestFlags.isStandardTestDispatcherSupportEnabled = true })

/** Shows a screen inside the app theme, as the activity does. */
fun ComposeContentTestRule.setScreen(appearance: Appearance = Appearance(), content: @Composable () -> Unit) {
    useTestClock()
    setContent { ElegastTheme(appearance) { content() } }
}

/** The last node that matches, for a text that the screen shows twice, once in a menu. */
fun SemanticsNodeInteractionCollection.onLast(): SemanticsNodeInteraction = get(fetchSemanticsNodes().size - 1)

/** An entry of an open menu. The same text may also be on the screen below the menu. */
fun ComposeTestRule.menuItem(text: String): SemanticsNodeInteraction = onNode(hasText(text) and hasAnyAncestor(isPopup()))

/** A button of the open dialog. The screen below may have a button with the same text. */
fun ComposeTestRule.dialogButton(text: String): SemanticsNodeInteraction = onNode(hasText(text) and hasAnyAncestor(isDialog()))

/** The text a text field holds, without its placeholder. */
fun SemanticsNodeInteraction.assertFieldText(expected: String) {
    assertEquals(expected, fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text)
}

/** A store with the default look. The store is a singleton, so a test starts it again. */
fun freshAppearanceStore(): AppearanceStore {
    val field = AppearanceStore::class.java.getDeclaredField("instance")
    field.isAccessible = true
    field.set(null, null)
    return AppearanceStore.get(ApplicationProvider.getApplicationContext())
}

/** Shows a screen inside the theme that follows the [store], as the activity does. */
fun ComposeContentTestRule.setScreenWithStore(store: AppearanceStore, content: @Composable (Appearance) -> Unit) {
    useTestClock()
    setContent {
        val appearance by store.state.collectAsStateWithLifecycle()
        ElegastTheme(appearance) { content(appearance) }
    }
}

/** The microphone permission is given, so the record button starts a note at once. The app asks for no other permission. */
fun grantRecordPermissions() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
}

/** Where the test clock starts, in milliseconds. */
const val TEST_CLOCK_START = 1_000_000L

/**
 * Makes the timers of the record screen follow the Compose test clock, so a test decides how much
 * time passes. Robolectric leaves the system wall clock running in real time.
 */
fun ComposeTestRule.useTestClock() {
    AppClock.source = { TEST_CLOCK_START + mainClock.currentTime }
}

/** Lets [ms] pass on the Compose test clock, and with it on the timers of the screens. */
fun ComposeTestRule.passTime(ms: Long) {
    mainClock.advanceTimeBy(ms)
    ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
}

/** Waits until the second tap of a double tap would count as a new tap, as a user does between two taps. */
fun pauseBetweenTaps() {
    ShadowSystemClock.advanceBy(Duration.ofMillis(TapGuard.WINDOW_MS + 100))
}

/**
 * Taps the nodes one after the other in a single moment, before any frame is drawn. Each tap calls the click handler of
 * the screen as it was before the first tap, as when a finger is faster than a frame.
 */
fun ComposeTestRule.tapAtOnce(vararg taps: SemanticsNodeInteraction) {
    val clicks = taps.map { checkNotNull(it.fetchSemanticsNode().config[SemanticsActions.OnClick].action) { "no click on the node" } }
    runOnUiThread { clicks.forEach { it() } }
    waitForIdle()
}

/** Runs the pending recompositions without letting a noticeable time pass. */
fun ComposeTestRule.settle() {
    mainClock.advanceTimeByFrame()
    mainClock.advanceTimeByFrame()
}


/** The English text of a string resource, for screens that show it. */
fun text(@androidx.annotation.StringRes id: Int): String = ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

/** Asserts that a control kept its place, and its size unless [checkSize] is false, between two states. */
fun assertSameBounds(what: String, before: DpRect, after: DpRect, checkTop: Boolean = true, checkSize: Boolean = true) {
    assertEquals("$what: left", before.left.value, after.left.value, 0.1f)
    if (checkTop) assertEquals("$what: top", before.top.value, after.top.value, 0.1f)
    if (!checkSize) return
    assertEquals("$what: width", before.width.value, after.width.value, 0.1f)
    assertEquals("$what: height", before.height.value, after.height.value, 0.1f)
}
