package nl.elegast.app

import android.Manifest
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.result.contract.ActivityResultContracts
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import nl.elegast.core.Elegast

/**
 * A transparent screen the widget opens. It starts the recording and closes at once (an open tag step is dropped), or stops it and shows the tag sheet. Starting from a visible
 * screen is always allowed for a microphone service, and this is where the microphone permission can be asked for.
 */
class QuickNoteActivity : ComponentActivity() {
    private val elegast by lazy { Elegast.get(this) }

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            hostTagStep()
            return
        }
        when (elegast.recordingState.value) {
            is RecordingState.Recording -> {
                elegast.stop(withTagStep = true)
                hostTagStep()
            }
            RecordingState.Starting -> finish()
            RecordingState.Idle -> if (start() == StartResult.NEEDS_MICROPHONE_PERMISSION) {
                askPermission.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                finish()
            }
        }
    }

    /** Shows the tag sheet over the home screen, and closes when the note is saved or there is nothing to tag. */
    private fun hostTagStep() {
        setContent {
            val appearance by AppearanceStore.get(this).state.collectAsStateWithLifecycle()
            ElegastTheme(appearance) {
                val recording by elegast.recordingState.collectAsStateWithLifecycle()
                val prompt by elegast.tagPrompt.collectAsStateWithLifecycle()
                LaunchedEffect(recording, prompt) { if (recording == RecordingState.Idle && prompt == null) finish() }
                TagPromptHost(elegast)
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) elegast.dismissTagPrompt()
        super.onDestroy()
    }

    private fun start(): StartResult {
        val result = elegast.startQuickNote()
        if (result == StartResult.NOT_ALLOWED) Toast.makeText(this, "Recording could not start", Toast.LENGTH_SHORT).show()
        return result
    }
}
