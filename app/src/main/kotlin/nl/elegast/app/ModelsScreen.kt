package nl.elegast.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.SectionLabel
import nl.elegast.core.Elegast
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes

/**
 * The speech models on this phone, one list of cards like the library. The card of the model that reads new notes has a
 * heavy border, a check mark and the word Active, so it does not rely on colour. One tap on another model that is on the
 * phone makes it the active one. A model that is not active has a bin; the active one cannot be deleted before another is
 * picked. A model that is downloading shows its progress and a cancel button. The button at the bottom opens [ModelAddScreen].
 */
@Composable
fun ModelScreen(elegast: Elegast, onBack: () -> Unit, onAdd: () -> Unit = {}) {
    val models by elegast.modelList.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    // The active model stays in the list even when it is not on the phone, so there is always one to see and get.
    val shown = models.filter { it.active || it.state !is ModelState.Missing }
    val ready = models.filter { it.state is ModelState.Ready }
    SettingsPage(
        stringResource(R.string.models_title),
        onBack,
        // The button has a fixed place at the bottom, so the hints above it can come and go without moving it.
        footer = { ElegastButton(stringResource(R.string.models_get_another), onAdd, Modifier.fillMaxWidth().padding(horizontal = LocalMetrics.current.d(16), vertical = 10.dp)) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { model ->
                ModelCard(
                    model,
                    onPick = { elegast.setActiveModel(model.id) },
                    onGet = { elegast.downloadModel(model.id) },
                    onCancel = { elegast.cancelModelDownload(model.id) },
                    onDelete = { confirmDelete = model.id },
                )
            }
        }
        // The hints stand below the cards, so none of them moves a card.
        if (ready.isEmpty()) {
            Text(stringResource(R.string.models_none), color = LocalPalette.current.muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (ready.any { it.active } && ready.size > 1) {
            Text(stringResource(R.string.models_pick_other), color = LocalPalette.current.muted, style = MaterialTheme.typography.bodySmall)
        }
        if (ready.isNotEmpty()) {
            Text(
                stringResource(R.string.models_use, AudioLimits.formatSize(LocalContext.current, ready.sumOf { (it.state as ModelState.Ready).sizeBytes })),
                color = LocalPalette.current.muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    confirmDelete?.let { id ->
        val name = models.firstOrNull { it.id == id }?.name ?: stringResource(R.string.models_the_model)
        ConfirmDialog(
            title = stringResource(R.string.models_delete_title, name),
            text = stringResource(R.string.models_delete_text),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                confirmDelete = null
                elegast.deleteModel(id)
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

/** The line under a model's name: its size and languages, or where a download is. */
@Composable
private fun statusLine(model: ModelInfo): String {
    val state = model.state
    @Composable
    fun progress(@StringRes plain: Int, @StringRes withTotal: Int, done: Long, total: Long) =
        if (total > 0) stringResource(withTotal, AudioLimits.formatSize(LocalContext.current, done), AudioLimits.formatSize(LocalContext.current, total)) else stringResource(plain, AudioLimits.formatSize(LocalContext.current, done))
    return when (state) {
        is ModelState.Downloading -> progress(R.string.model_downloading, R.string.model_downloading_of, state.bytesDone, state.bytesTotal)
        is ModelState.Unpacking -> progress(R.string.model_unpacking, R.string.model_unpacking_of, state.bytesDone, state.bytesTotal)
        is ModelState.Failed -> stringResource(R.string.model_failed_message, failureText(LocalContext.current, state.reason))
        is ModelState.Ready -> AudioLimits.formatSize(LocalContext.current, state.sizeBytes)
        ModelState.Missing -> stringResource(R.string.model_missing, AudioLimits.formatSize(LocalContext.current, model.archiveBytes))
    }
}

/** Language codes as one short line: the first few, then how many more. */
internal fun languageLine(languages: List<String>): String {
    val shown = languages.take(6).joinToString(" ") { it.uppercase() }
    return if (languages.size > 6) "$shown +${languages.size - 6}" else shown
}

@Composable
private fun ModelCard(model: ModelInfo, onPick: () -> Unit, onGet: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val state = model.state
    val ready = state is ModelState.Ready
    val shape = m.boxShape
    val tap = if (ready) Modifier.selectable(selected = model.active, role = Role.RadioButton, onClick = onPick) else Modifier
    ModelCardRow(
        Modifier
            .fillMaxWidth()
            .testTag("model card " + model.id)
            .clip(shape)
            .background(if (model.active) p.surface else p.bg)
            .border(BorderStroke(if (model.active) 2.dp else 1.dp, if (model.active) p.accent else p.border), shape)
            .then(tap)
            .heightIn(min = 64.dp),
        endPadding = 6.dp,
        state = state,
        onGet = onGet,
        onCancel = onCancel,
        idle = {
            when (state) {
                ModelState.Missing -> IconBtn(Icons.Download, stringResource(R.string.model_get), onGet, tint = p.accentText)
                is ModelState.Ready -> if (!model.active) IconBtn(Icons.Trash, stringResource(R.string.model_delete_named, model.name), onDelete)
                else -> Unit
            }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(model.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
            // The mark has its room in every state and is only shown on the active card, so a card never changes its shape.
            Row(
                if (model.active) Modifier else Modifier.alpha(0f).clearAndSetSemantics { },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Check, null, tint = p.accentText, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.model_active), color = p.accentText, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
        }
        StatusText(model)
        Text(languageLine(model.languages), color = p.muted, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * The frame of a model card: the lines of [details] with the progress bar under them, and one place at the right. A
 * running download shows Cancel there and a failed one Try again; [idle] fills it in the other states.
 */
@Composable
private fun ModelCardRow(
    modifier: Modifier,
    endPadding: Dp,
    state: ModelState,
    onGet: () -> Unit,
    onCancel: () -> Unit,
    idle: @Composable () -> Unit,
    details: @Composable ColumnScope.() -> Unit,
) {
    val m = LocalMetrics.current
    Row(
        modifier.padding(start = 14.dp, end = endPadding, top = m.d(10), bottom = m.d(10)),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            details()
            ProgressBar(state)
        }
        TrailingSlot {
            when (state) {
                is ModelState.Downloading -> IconBtn(Icons.Close, stringResource(R.string.action_cancel), onCancel)
                is ModelState.Unpacking -> Unit
                is ModelState.Failed -> IconBtn(Icons.Retry, stringResource(R.string.model_try_again), onGet, tint = LocalPalette.current.accentText)
                else -> idle()
            }
        }
    }
}

/** The line under a model's name, with digits of one width so a counting download does not shake. */
@Composable
private fun StatusText(model: ModelInfo, text: String = statusLine(model)) {
    val p = LocalPalette.current
    Text(
        text,
        color = if (model.state is ModelState.Failed) p.mark2 else p.muted,
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
    )
}

/** The one place at the right of a card, as wide as an icon button, whatever the card holds. */
@Composable
private fun TrailingSlot(content: @Composable () -> Unit) {
    Box(Modifier.size(TOUCH_TARGET), contentAlignment = Alignment.Center) { content() }
}

/**
 * The page where more models are found: the models of the core list that are not on the phone yet, each with one line
 * about it, its size and languages and a Download button, and below them a field for a link of your own and the import
 * of a file. The link and the import are for the model that is active.
 */
@Composable
fun ModelAddScreen(elegast: Elegast, onBack: () -> Unit) {
    val models by elegast.modelList.collectAsStateWithLifecycle()
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val active = models.firstOrNull { it.active }
    var url by rememberSaveable { mutableStateOf(settings.modelUrl) }

    // A link the core refuses (not https) stays in the field so it can be corrected, with a message under it.
    var refused by rememberSaveable { mutableStateOf(false) }

    // The address is saved when the field is left, on done and before a download, so it can be cleared and typed in freely.
    // False when the core refused it: nothing is downloaded then.
    fun saveUrl(): Boolean {
        if (url == settings.modelUrl) return true
        val kept = elegast.setModelUrl(url)
        refused = !kept
        if (kept) url = elegast.settings.value.modelUrl
        return kept
    }
    DisposableEffect(Unit) { onDispose { saveUrl() } }
    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = elegast.settings.value.activeModelId
        if (uri != null) elegast.importModel(target, uri.toString())
    }
    val activeBusy = active?.state?.isBusy == true
    val activeReady = active?.state is ModelState.Ready
    // A model that finishes while this page is open stays in the list as it was, so the section below does not jump up.
    val seen = remember { mutableSetOf<String>() }
    models.filter { it.state !is ModelState.Ready }.forEach { seen += it.id }
    val offered = models.filter { it.state !is ModelState.Ready || it.id in seen }
    val muted = LocalPalette.current.muted
    SettingsPage(stringResource(R.string.models_add_title), onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (offered.isEmpty()) Text(stringResource(R.string.models_all_here), color = muted, style = MaterialTheme.typography.bodyMedium)
            offered.forEach { model ->
                OfferCard(model, onGet = { if (!model.active || saveUrl()) elegast.downloadModel(model.id) }, onCancel = { elegast.cancelModelDownload(model.id) })
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(R.string.models_own))
            Text(
                stringResource(R.string.models_own_hint),
                color = muted,
                style = MaterialTheme.typography.bodySmall,
            )
            Field(url, { url = it; refused = false }, Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) saveUrl() }, enabled = !activeBusy, onDone = { saveUrl() })
            if (refused) Text(stringResource(R.string.models_link_refused), color = LocalPalette.current.mark2, style = MaterialTheme.typography.bodySmall)
            ElegastButton(
                stringResource(R.string.models_download_link),
                { if (saveUrl()) active?.let { elegast.downloadModel(it.id) } },
                Modifier.fillMaxWidth(),
                enabled = active != null && !activeBusy && !activeReady && url.isNotBlank(),
            )
            ElegastButton(stringResource(R.string.models_import_file), { importArchive.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !activeBusy && !activeReady, ghost = true)
        }
    }
}

@Composable
private fun OfferCard(model: ModelInfo, onGet: () -> Unit, onCancel: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val state = model.state
    ModelCardRow(
        Modifier
            .fillMaxWidth()
            .clip(m.boxShape)
            .border(BorderStroke(1.dp, p.border), m.boxShape),
        endPadding = 10.dp,
        state = state,
        onGet = onGet,
        onCancel = onCancel,
        idle = {
            if (state is ModelState.Ready) Icon(Icons.Check, stringResource(R.string.model_on_phone), tint = p.accentText, modifier = Modifier.size(22.dp))
            else IconBtn(Icons.Download, stringResource(R.string.model_download), onGet, tint = p.accentText)
        },
    ) {
        Text(model.name, fontWeight = FontWeight.SemiBold)
        if (model.description.isNotBlank()) Text(model.description, style = MaterialTheme.typography.bodySmall)
        StatusText(
            model,
            if (state is ModelState.Missing) AudioLimits.formatSize(LocalContext.current, model.archiveBytes) + ", " + languageLine(model.languages) else statusLine(model),
        )
    }
}

@Composable
private fun ProgressBar(state: ModelState) {
    val p = LocalPalette.current
    val fraction = when (state) {
        is ModelState.Downloading -> state.bytesTotal.takeIf { it > 0 }?.let { (state.bytesDone.toDouble() / it).toFloat() }
        is ModelState.Unpacking -> state.bytesTotal.takeIf { it > 0 }?.let { (state.bytesDone.toDouble() / it).toFloat() }
        else -> null
    }
    // The place of the bar is there in every state, so the card does not grow when a download starts.
    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(8.dp)) {
        if (state.isBusy) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)).background(p.bg)) {
                if (fraction != null) Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(p.accent))
            }
        }
    }
}
