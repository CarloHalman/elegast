package nl.elegast.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import nl.elegast.core.Elegast
import nl.elegast.core.ExportOptions
import nl.elegast.core.ExportSelection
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
 * Gives a function that exports notes through the standard share and save sheet. [onMessage] gets a sentence when
 * nothing could be exported. A tap while an export runs, or right after one, does nothing.
 */
@Composable
fun rememberExporter(elegast: Elegast, onMessage: (String) -> Unit): (ExportSelection, ExportOptions) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(elegast, context) {
        val guard = TapGuard()
        var exporting = false
        export@{ selection, options ->
            if (exporting || !guard.accept(SystemClock.uptimeMillis())) return@export
            exporting = true
            scope.launch {
                try {
                    val export = elegast.export(selection, options)
                    val uri = export.uri
                    val problems = export.problems.joinToString("; ") { failureText(context, it) }
                    if (uri == null) {
                        onMessage(problems.ifEmpty { context.getString(R.string.export_nothing) })
                    } else {
                        if (problems.isNotEmpty()) onMessage(context.getString(R.string.export_problems, problems))
                        open(context, export, uri)
                    }
                } finally {
                    exporting = false
                }
            }
        }
    }
}
