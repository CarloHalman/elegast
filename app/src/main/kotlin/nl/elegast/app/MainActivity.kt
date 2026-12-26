package nl.elegast.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.core.Elegast

/** The places of the app. A route is a short text, so the back stack survives a rotation. */
private object Route {
    const val RECORD = "record"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val APPEARANCE = "appearance"
    const val TAGS = "tags"
    const val AUDIO = "audio"
    const val MODEL = "model"
    const val BENCH = "bench"
    const val NOTE = "note:"
    /** Followed by the ids to export, split by commas. Nothing after it is a mass export. */
    const val EXPORT = "export:"
    const val TAG = "tag:"
}

class MainActivity : ComponentActivity() {
    private val elegast by lazy { ElegastSource.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val store = remember { AppearanceStore.get(this) }
            val appearance by store.state.collectAsStateWithLifecycle()
            ElegastTheme(appearance) {
                Root(elegast, store)
            }
        }
    }
}

@Composable
private fun Root(elegast: Elegast, store: AppearanceStore) {
    val appearance by store.state.collectAsStateWithLifecycle()
    val prompt by elegast.tagPrompt.collectAsStateWithLifecycle()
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
    fun back() {
        if (stack.size > 1) {
            entryStates.removeState(entryKey(stack.lastIndex))
            stack.removeAt(stack.lastIndex)
        }
    }

    // A note that waits for its tags always shows its tag step first.
    LaunchedEffect(prompt) {
        if (prompt != null && stack.last() != Route.RECORD) {
            for (index in 1 until stack.size) entryStates.removeState(entryKey(index))
            stack.clear()
            stack.add(Route.RECORD)
        }
    }
    BackHandler(enabled = stack.size > 1) { back() }

    val route = stack.last()
    Box(Modifier.fillMaxSize().then(if (route == Route.RECORD) Modifier else Modifier.imePadding())) {
        // Each entry keeps its saved state, such as the library search, while a screen above it is open.
        entryStates.SaveableStateProvider(entryKey(stack.lastIndex)) {
            when {
                route == Route.RECORD -> RecordScreen(elegast, onLibrary = { go(Route.LIBRARY) }, onSettings = { go(Route.SETTINGS) })
                route == Route.LIBRARY -> LibraryScreen(elegast, onBack = ::back, onOpen = { go(Route.NOTE + it) }, onExport = { go(Route.EXPORT + it.orEmpty().joinToString(",")) })
                route.startsWith(Route.NOTE) -> NoteScreen(elegast, route.removePrefix(Route.NOTE), onBack = ::back, onExport = { go(Route.EXPORT + it.joinToString(",")) })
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
                route == Route.MODEL -> ModelScreen(elegast, ::back)
                route == Route.BENCH -> BenchSeam.Screen(::back)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
