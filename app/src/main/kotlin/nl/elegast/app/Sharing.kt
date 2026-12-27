package nl.elegast.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.elegast.core.Elegast
import nl.elegast.core.ExportOptions
import nl.elegast.core.ExportSelection
import nl.elegast.core.FailureReason
import nl.elegast.core.ShareExport

/** The intent for the system share and save sheet. The file is readable by the app the user picks. */
fun shareIntent(export: ShareExport, uri: Uri, title: String): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = export.mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, export.fileName)
        clipData = ClipData.newRawUri(export.fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, title)
}

private fun open(context: Context, export: ShareExport, uri: String) {
    val intent = shareIntent(export, Uri.parse(uri), context.getString(R.string.export_chooser))
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

/**
 * Exports notes through the standard share and save sheet. [working] is true from the tap until the file is handed to
 * the sheet, so the screen can show the work and disable its button. A tap while it works, or right after one, does nothing.
 */
@Stable
class Exporter internal constructor(private val start: (ExportSelection, ExportOptions) -> Unit) {
    var working by mutableStateOf(false)
        internal set

    operator fun invoke(selection: ExportSelection, options: ExportOptions) = start(selection, options)
}

/** Gives an [Exporter]. [onMessage] gets a sentence when nothing could be exported or the file has a problem. */
@Composable
fun rememberExporter(elegast: Elegast, onMessage: (String) -> Unit): Exporter {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val message by rememberUpdatedState(onMessage)
    return remember(elegast, context) {
        val guard = TapGuard()
        lateinit var exporter: Exporter
        exporter = Exporter export@{ selection, options ->
            if (exporter.working || !guard.accept(SystemClock.uptimeMillis())) return@export
            exporter.working = true
            scope.launch {
                try {
                    val export = elegast.export(selection, options)
                    val uri = export.uri
                    val problems = export.problems.joinToString("; ") { failureText(context, it) }
                    if (uri == null) {
                        message(problems.ifEmpty { context.getString(R.string.export_nothing) })
                    } else {
                        if (problems.isNotEmpty()) message(context.getString(R.string.export_problems, problems))
                        open(context, export, uri)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message(failureText(context, FailureReason.UNKNOWN))
                } finally {
                    exporter.working = false
                }
            }
        }
        exporter
    }
}
