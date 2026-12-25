package nl.voicenotes.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.voicenotes.core.ExportResult
import nl.voicenotes.core.StartResult
import nl.voicenotes.core.VoiceNotes

private sealed interface Screen {
    data object Library : Screen
    data class Detail(val id: String) : Screen
    data object Settings : Screen
    data object Tags : Screen
    data class TagEdit(val id: String) : Screen
}

class MainActivity : ComponentActivity() {
    private val voiceNotes by lazy { VoiceNotes.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Root(voiceNotes)
                }
            }
        }
    }
}

@Composable
private fun Root(voiceNotes: VoiceNotes) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf<Screen>(Screen.Library) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf<List<String>?>(null) }
    var exportWanted by remember { mutableStateOf(false) }
    val settings by voiceNotes.settings.collectAsStateWithLifecycle()

    fun runExport(ids: List<String>?, folder: String) {
        scope.launch {
            val result: ExportResult = voiceNotes.export(ids, folder)
            message = if (result.errors.isEmpty()) {
                "Exported ${result.notesExported} notes"
            } else {
                "Exported ${result.notesExported} notes. Problems: ${result.errors.joinToString("; ")}"
            }
        }
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            voiceNotes.setExportFolder(uri.toString())
            if (exportWanted) {
                exportWanted = false
                runExport(pendingExport, uri.toString())
            }
        } else {
            exportWanted = false
        }
    }

    fun export(ids: List<String>?) {
        val folder = settings.exportFolderUri
        if (folder != null) {
            runExport(ids, folder)
        } else {
            pendingExport = ids
            exportWanted = true
            pickFolder.launch(null)
        }
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voiceNotes.startQuickNote()
    }

    fun toggleRecording(recording: Boolean) {
        if (recording) {
            voiceNotes.stop(withTagStep = true)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        when (voiceNotes.startQuickNote()) {
            StartResult.NEEDS_MICROPHONE_PERMISSION -> askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            StartResult.NOT_ALLOWED -> Toast.makeText(context, "Recording could not start", Toast.LENGTH_SHORT).show()
            else -> Unit
        }
    }

    fun back() {
        screen = when (screen) {
            is Screen.TagEdit -> Screen.Tags
            Screen.Tags -> Screen.Settings
            else -> Screen.Library
        }
    }
    BackHandler(enabled = screen != Screen.Library) { back() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        when (val current = screen) {
            Screen.Library -> LibraryScreen(
                voiceNotes = voiceNotes,
                onToggleRecording = ::toggleRecording,
                onOpen = { screen = Screen.Detail(it) },
                onSettings = { screen = Screen.Settings },
                onExport = ::export,
            )
            is Screen.Detail -> DetailScreen(
                voiceNotes = voiceNotes,
                id = current.id,
                onBack = { screen = Screen.Library },
                onExport = { export(listOf(current.id)) },
            )
            Screen.Settings -> SettingsScreen(
                voiceNotes = voiceNotes,
                onBack = { screen = Screen.Library },
                onPickExportFolder = { pickFolder.launch(null) },
                onTags = { screen = Screen.Tags },
            )
            Screen.Tags -> TagListScreen(voiceNotes, onBack = ::back, onOpen = { screen = Screen.TagEdit(it) })
            is Screen.TagEdit -> TagEditScreen(voiceNotes, current.id, onBack = ::back)
        }
        TagPromptHost(voiceNotes)
        message?.let { text ->
            Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                androidx.compose.material3.Text(text, Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = { message = null }) { androidx.compose.material3.Text("OK") }
            }
        }
    }
}
