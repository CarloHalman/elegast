package nl.voicenotes.app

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
import nl.voicenotes.core.RecordingState
import nl.voicenotes.core.StartResult
import nl.voicenotes.core.VoiceNotes

/**
 * A transparent screen the widget opens. It starts the recording and closes at once, or stops it and shows the tag sheet. Starting from a visible
 * screen is always allowed for a microphone service, and this is where the microphone permission can be asked for.
 */
class QuickNoteActivity : ComponentActivity() {
    private val voiceNotes by lazy { VoiceNotes.get(this) }

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || voiceNotes.tagPrompt.value != null) {
            hostTagStep()
            return
        }
        when (voiceNotes.recordingState.value) {
            is RecordingState.Recording -> {
                voiceNotes.stop(withTagStep = true)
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
            MaterialTheme {
                val recording by voiceNotes.recordingState.collectAsStateWithLifecycle()
                val prompt by voiceNotes.tagPrompt.collectAsStateWithLifecycle()
                LaunchedEffect(recording, prompt) { if (recording == RecordingState.Idle && prompt == null) finish() }
                TagPromptHost(voiceNotes)
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) voiceNotes.dismissTagPrompt()
        super.onDestroy()
    }

    private fun start(): StartResult {
        val result = voiceNotes.startQuickNote()
        if (result == StartResult.NOT_ALLOWED) Toast.makeText(this, "Recording could not start", Toast.LENGTH_SHORT).show()
        return result
    }
}
