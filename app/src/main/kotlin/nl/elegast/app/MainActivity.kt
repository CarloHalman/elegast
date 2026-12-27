package nl.elegast.app

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.app.ui.isDark
import nl.elegast.app.ui.showEdgeToEdge
import nl.elegast.app.ui.showLaunchBackground
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/** The places of the app. A route is a short text, so the back stack survives a rotation. */
private object Route {
    const val RECORD = "record"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val APPEARANCE = "appearance"
    const val TAGS = "tags"
    const val AUDIO = "audio"
    const val MODEL = "model"
    const val MODEL_ADD = "model-add"
    const val BENCH = "bench"
    const val NOTE = "note:"
    /** Followed by the ids to export, split by commas. Nothing after it is a mass export. */
    const val EXPORT = "export:"
    const val TAG = "tag:"
}

/**
 * The app. Besides the launcher it opens from the quick settings tile with a record request: the record screen comes up and
 * a note starts (or the running one stops) at once. A screen that is really on show closes the quick settings panel.
 * The request comes from [TileRequests], never from the intent: this screen is open to every app, and acts on nothing an
 * intent holds.
 */
class MainActivity : ComponentActivity() {
    private val elegast by lazy { ElegastSource.get(this) }

    /** Counts the record requests of the tile that came in, so the screen goes back to the record screen for each. */
    private var recordRequests by mutableIntStateOf(0)

    /** Set when the quick tile asked for the note: the app closes when that note is done, so the user lands where they were. */
    private var closeWhenDone = false

    /** Whether the note of the tile has been seen running or waiting for its tags. */
    private var sawBusy = false

    /** True while a screen holds text typed by hand that is not saved yet: the app is never closed under it. */
    private var holdsDraft = false

    /** The kind of note that waits for the permission answer. */
    private var askingMode: NoteMode? = null

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val mode = askingMode ?: return@registerForActivityResult
        askingMode = null
        if (granted) startNote(this, elegast, mode)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleTileRequest(intent)
        } else {
            askingMode = savedInstanceState.getString(KEY_ASKING_MODE)?.let(NoteMode::fromId)
            closeWhenDone = savedInstanceState.getBoolean(KEY_CLOSE_WHEN_DONE)
            sawBusy = savedInstanceState.getBoolean(KEY_SAW_BUSY)
            // A screen made again keeps the intent it was first opened with, so that intent is no new tap on the tile.
            // Only a request posted after the state was saved is new, as when Android ended the app and the tile then
            // opened it. One from before is not taken here: the tile's own start that follows takes it, or it expires.
            if (intent?.action == TileRequests.ACTION && TileRequests.postedAfter(savedInstanceState.getLong(KEY_SAVED_AT))) {
                if (handleTileRequest(intent)) recordRequests++
            }
        }
        watchTileNote()
        // Before the first content, so the first frame is laid out once, behind the bars, on the background of the app's theme.
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val appearance = AppearanceStore.get(this).state.value
        val dark = isDark(appearance, night)
        showLaunchBackground(appearance, dark)
        showEdgeToEdge(dark)
        setContent {
            val store = remember { AppearanceStore.get(this) }
            val appearance by store.state.collectAsStateWithLifecycle()
            ElegastTheme(appearance) {
                Root(elegast, store, recordRequests, onDrafts = { holdsDraft = it })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (handleTileRequest(intent)) recordRequests++
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_ASKING_MODE, askingMode?.id)
        outState.putBoolean(KEY_CLOSE_WHEN_DONE, closeWhenDone)
        outState.putBoolean(KEY_SAW_BUSY, sawBusy)
        outState.putLong(KEY_SAVED_AT, AppClock.elapsed())
    }

    /**
     * Closes the app, back to the previous screen, once the note of the tile has ended, tag step included. With a draft
     * that is not saved yet the task only goes to the back, so the draft is still there when the app is opened again.
     */
    private fun watchTileNote() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(elegast.recordingState, elegast.tagPrompt) { state, prompt ->
                    state != RecordingState.Idle || prompt != null
                }.collect { busy ->
                    if (!closeWhenDone) return@collect
                    if (busy) sawBusy = true
                    else if (sawBusy) {
                        closeWhenDone = false
                        sawBusy = false
                        if (holdsDraft) moveTaskToBack(true) else finishAndRemoveTask()
                    }
                }
            }
        }
    }

    /**
     * Does what the tile asked, once. False when it asked nothing. A stop leaves the tag step to the record screen. Only
     * the tile's own start takes the request: any other start, such as from the launcher, drops it.
     */
    private fun handleTileRequest(intent: Intent?): Boolean {
        if (intent?.action != TileRequests.ACTION) {
            TileRequests.drop()
            return false
        }
        val request = TileRequests.take() ?: return false
        closeWhenDone = true
        sawBusy = false
        val state = elegast.recordingState.value
        when (widgetTap(request.shownRecording, state)) {
            WidgetTap.STOP -> elegast.stop(withTagStep = true)
            WidgetTap.SHOW_IDLE -> HomeWidgets.update(this, state)
            WidgetTap.START -> startAsked(NoteMode.QUICK)
        }
        return true
    }

    /** Starts a note of [mode], after asking for the microphone permission when it is still missing. */
    private fun startAsked(mode: NoteMode) {
        startOrAsk(
            this,
            askPermission = {
                askingMode = mode
                askPermission.launch(Manifest.permission.RECORD_AUDIO)
            },
            start = { startNote(this, elegast, mode) },
        )
    }

    companion object {
        private const val KEY_ASKING_MODE = "askingMode"
        private const val KEY_CLOSE_WHEN_DONE = "closeWhenDone"
        private const val KEY_SAW_BUSY = "sawBusy"
        private const val KEY_SAVED_AT = "savedAt"
    }
}

@Composable
private fun Root(elegast: Elegast, store: AppearanceStore, recordRequests: Int, onDrafts: (Boolean) -> Unit) {
    val appearance by store.state.collectAsStateWithLifecycle()
    val prompt by elegast.tagPrompt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val stack: SnapshotStateList<String> = rememberSaveable(
        saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() }),
    ) { mutableStateListOf(Route.RECORD) }
    val entryStates = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            message = null
        }
    }

    /** The key of the saved screen state of one back stack entry. */
    fun entryKey(index: Int) = "$index:${stack[index]}"
    fun go(route: String) { stack.add(route) }
    // The keys of the entries that hold text typed by hand and not saved yet. Nothing clears such an entry from the stack.
    var drafts by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(drafts.isNotEmpty()) { onDrafts(drafts.isNotEmpty()) }
    // The record screen leads back to the note opened last.
    val recordPrefs = remember(context) { RecordPrefs(context) }
    fun openNote(id: String) {
        recordPrefs.opened(id)
        go(Route.NOTE + id)
    }
    fun back() {
        if (stack.size > 1) {
            val key = entryKey(stack.lastIndex)
            entryStates.removeState(key)
            drafts = drafts - key
            stack.removeAt(stack.lastIndex)
        }
    }

    /** Shows the record screen: it replaces the stack, but with a draft below it opens above the stack, and back leads to the draft. */
    fun toRecord() {
        if (drafts.isNotEmpty()) return go(Route.RECORD)
        for (index in 1 until stack.size) entryStates.removeState(entryKey(index))
        stack.clear()
        stack.add(Route.RECORD)
    }

    // A note that waits for its tags always shows its tag step first.
    LaunchedEffect(prompt) {
        if (prompt != null && stack.last() != Route.RECORD) toRecord()
    }
    // A record request, from the quick settings tile, shows the record screen.
    LaunchedEffect(recordRequests) {
        if (recordRequests > 0 && stack.last() != Route.RECORD) toRecord()
    }
    BackHandler(enabled = stack.size > 1) { back() }

    val route = stack.last()
    Box(Modifier.fillMaxSize().then(if (route == Route.RECORD) Modifier else Modifier.imePadding())) {
        // Each entry keeps its saved state, such as the library search, while a screen above it is open.
        entryStates.SaveableStateProvider(entryKey(stack.lastIndex)) {
            when {
                route == Route.RECORD -> RecordScreen(elegast, onLibrary = { go(Route.LIBRARY) }, onSettings = { go(Route.SETTINGS) }, onOpenNote = ::openNote, onModels = { go(Route.MODEL) })
                route == Route.LIBRARY -> LibraryScreen(elegast, onBack = ::back, onOpen = ::openNote, onExport = { go(Route.EXPORT + it.orEmpty().joinToString(",")) })
                route.startsWith(Route.NOTE) -> NoteScreen(
                    elegast, route.removePrefix(Route.NOTE),
                    onBack = ::back,
                    onExport = { go(Route.EXPORT + it.joinToString(",")) },
                    onDraft = { has -> drafts = entryKey(stack.lastIndex).let { key -> if (has) (drafts + key).distinct() else drafts - key } },
                )
                route == Route.SETTINGS -> SettingsHome(
                    elegast, appearance, store,
                    onBack = ::back,
                    onAppearance = { go(Route.APPEARANCE) },
                    onTags = { go(Route.TAGS) },
                    onAudio = { go(Route.AUDIO) },
                    onModel = { go(Route.MODEL) },
                    onBench = if (BenchSeam.ENABLED) ({ go(Route.BENCH) }) else null,
                    onExportAll = { go(Route.EXPORT) },
                )
                route.startsWith(Route.EXPORT) -> ExportScreen(
                    elegast,
                    route.removePrefix(Route.EXPORT).split(",").filter { it.isNotEmpty() }.ifEmpty { null },
                    onBack = ::back,
                    onMessage = { message = it },
                )
                route == Route.APPEARANCE -> AppearanceScreen(appearance, store, ::back)
                route == Route.TAGS -> TagsScreen(elegast, ::back, onOpen = { go(Route.TAG + it) })
                route.startsWith(Route.TAG) -> TagPage(elegast, route.removePrefix(Route.TAG), ::back)
                route == Route.AUDIO -> AudioStorageScreen(elegast, ::back)
                route == Route.MODEL -> ModelScreen(elegast, ::back, onAdd = { go(Route.MODEL_ADD) })
                route == Route.MODEL_ADD -> ModelAddScreen(elegast, ::back)
                route == Route.BENCH -> BenchSeam.Screen(::back)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
