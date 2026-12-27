package nl.elegast.app

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult

/**
 * A transparent screen the widgets open. It starts or stops the recording and closes at once; a stopped note is saved and
 * shows in the library. The kind of note comes from [EXTRA_MODE], a note when it is missing. Starting from a visible
 * screen is always allowed for a microphone service, and this is where the microphone permission can be asked for.
 */
class QuickNoteActivity : ComponentActivity() {
    private val elegast by lazy { ElegastSource.get(this) }

    private val mode by lazy { NoteMode.fromId(intent.getStringExtra(EXTRA_MODE) ?: "") }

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
            if (!askingPermission) finish()
            return
        }
        val state = elegast.recordingState.value
        when (widgetTap(intent.getBooleanExtra(EXTRA_SHOWN_RECORDING, false), state)) {
            WidgetTap.STOP -> {
                elegast.stop()
                finish()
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ASKING_PERMISSION, askingPermission)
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
