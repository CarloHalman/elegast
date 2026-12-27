package nl.elegast.app

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.result.contract.ActivityResultContracts
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult

/**
 * A transparent screen the widgets open. It starts the recording and closes at once (an open tag step is dropped), or stops it and shows the
 * tag step as a card in the middle over the dimmed screen behind. The kind of note comes from [EXTRA_MODE], a quick note when it is missing. Starting from a visible
 * screen is always allowed for a microphone service, and this is where the microphone permission can be asked for.
 */
class QuickNoteActivity : ComponentActivity() {
    private val elegast by lazy { ElegastSource.get(this) }

    private val mode by lazy { NoteMode.fromId(intent.getStringExtra(EXTRA_MODE) ?: "") }

    /** The note whose tag step this screen showed last. */
    private var shownNoteId: String? = null

    /** True while the microphone permission request is open. */
    private var askingPermission = false

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askingPermission = false
        if (granted) start()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            askingPermission = savedInstanceState.getBoolean(KEY_ASKING_PERMISSION)
            // A rebuilt screen still gets the answer to an open request in askPermission, so it waits for it.
            if (!askingPermission) hostTagStep()
            return
        }
        val state = elegast.recordingState.value
        when (widgetTap(intent.getBooleanExtra(EXTRA_SHOWN_RECORDING, false), state)) {
            WidgetTap.STOP -> {
                elegast.stop(withTagStep = true)
                hostTagStep()
            }
            WidgetTap.SHOW_IDLE -> {
                HomeWidgets.update(this, state)
                finish()
            }
            WidgetTap.START -> if (start() == StartResult.NEEDS_MICROPHONE_PERMISSION) {
                askingPermission = true
                askPermission.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                finish()
            }
        }
    }

    /**
     * Shows the tag step as a card, and closes when the note is saved or there is nothing to tag. A tag save that fails
     * keeps the screen open with the failure card (Retry or Dismiss), as the step has closed by then: only a failure
     * that came after this screen opened counts, an older one waits on the main screen.
     */
    private fun hostTagStep() {
        val failuresAtStart = elegast.tagSaveFailures.value.toSet()
        setContent {
            val appearance by AppearanceStore.get(this).state.collectAsStateWithLifecycle()
            ElegastTheme(appearance) {
                val recording by elegast.recordingState.collectAsStateWithLifecycle()
                val prompt by elegast.tagPrompt.collectAsStateWithLifecycle()
                val failures by elegast.tagSaveFailures.collectAsStateWithLifecycle()
                val newFailure = failures.firstOrNull { it !in failuresAtStart }
                var shown by remember { mutableStateOf(false) }
                // Closes when the tags are saved, when a new note has started and when there is nothing to tag.
                LaunchedEffect(recording, prompt, newFailure) {
                    prompt?.let {
                        shown = true
                        shownNoteId = it
                    }
                    if (prompt == null && newFailure == null && (shown || recording == RecordingState.Idle)) finish()
                }
                prompt?.let { id -> key(id) { TagCardScreen(elegast, id) } }
                if (prompt == null) TagSaveFailureScreen(elegast) { it in failuresAtStart }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ASKING_PERMISSION, askingPermission)
    }

    override fun onDestroy() {
        if (isFinishing) shownNoteId?.let(elegast::dismissTagPrompt)
        super.onDestroy()
    }

    private fun start(): StartResult = startNote(this, elegast, mode)

    companion object {
        /** True when the widget showed a running note at the tap. */
        const val EXTRA_SHOWN_RECORDING = "nl.elegast.app.extra.SHOWN_RECORDING"

        /** The id of the [NoteMode] to start. */
        const val EXTRA_MODE = "nl.elegast.app.extra.MODE"

        private const val KEY_ASKING_PERMISSION = "askingPermission"
    }
}

internal enum class WidgetTap { START, STOP, SHOW_IDLE }

/**
 * What a widget tap does. A running or still starting note is stopped. A widget that still showed a running note while
 * none runs, as after the app was stopped during a recording, only shows idle again: the tap meant stop, not a new note.
 */
internal fun widgetTap(shownRecording: Boolean, state: RecordingState): WidgetTap = when {
    state != RecordingState.Idle -> WidgetTap.STOP
    shownRecording -> WidgetTap.SHOW_IDLE
    else -> WidgetTap.START
}
