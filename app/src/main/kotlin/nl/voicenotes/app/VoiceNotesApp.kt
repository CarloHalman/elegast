package nl.voicenotes.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.voicenotes.core.VoiceNotes

class VoiceNotesApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val voiceNotes = VoiceNotes.get(this)
        scope.launch {
            voiceNotes.recordingState.collect { QuickNoteWidget.update(this@VoiceNotesApp, it) }
        }
    }
}
