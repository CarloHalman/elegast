package nl.elegast.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.elegast.core.Elegast
import nl.elegast.core.StartResult
import nl.elegast.core.TagClipResult

internal enum class Speaking { IDLE, RECORDING, READING }

/**
 * The spoken tag clip of one tag step: recording, then reading. The reading runs in [scope], so it goes on while the
 * screen is rebuilt, and the words wait in [result] until a screen takes them.
 */
internal class TagClip(
    private val scope: CoroutineScope,
    private val startClip: () -> StartResult,
    private val finishClip: suspend () -> TagClipResult,
    private val cancelClip: () -> Unit,
) {
    var speaking by mutableStateOf(Speaking.IDLE)
        private set

    /** The words of the last clip, until [takeResult] gives them out. */
    var result by mutableStateOf<TagClipResult?>(null)
        private set

    private var reading: Job? = null

    fun start(): StartResult {
        if (speaking != Speaking.IDLE) return StartResult.ALREADY_RECORDING
        val started = startClip()
        if (started == StartResult.STARTED) speaking = Speaking.RECORDING
        return started
    }

    /** Stops the recording and reads it. */
    fun stop() {
        if (speaking != Speaking.RECORDING) return
        speaking = Speaking.READING
        reading = scope.launch {
            val words = finishClip()
            result = words
            speaking = Speaking.IDLE
        }
    }

    fun takeResult(): TagClipResult? = result.also { result = null }

    /** Drops a clip that still records or is read, for when the tag step closes. */
    fun close() {
        reading?.cancel()
        reading = null
        if (speaking == Speaking.RECORDING) cancelClip()
        speaking = Speaking.IDLE
        result = null
    }
}

/** Holds the [TagClip] of one note, so it lives as long as the screen, not as long as one build of it. */
internal class TagClipModel(application: Application) : AndroidViewModel(application) {
    private val elegast = Elegast.get(application)
    val clip = TagClip(viewModelScope, elegast::startTagClip, elegast::finishTagClip, elegast::cancelTagClip)

    override fun onCleared() = clip.close()
}

/** The tag clip of note [noteId], kept by the activity across a rotation. */
@Composable
internal fun rememberTagClip(noteId: String): TagClip {
    val activity = LocalContext.current as ComponentActivity
    return remember(activity, noteId) { ViewModelProvider(activity)["tagClip:$noteId", TagClipModel::class.java].clip }
}
