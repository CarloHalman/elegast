package nl.elegast.app

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.AudioLimits.orNull
import nl.elegast.app.ui.Accent
import nl.elegast.app.ui.AppFont
import nl.elegast.app.ui.Appearance
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.Density
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LiveTextSize
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.NavRow
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.Segmented
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.SettingRow
import nl.elegast.app.ui.ThemeMode
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.WaveStyle
import nl.elegast.core.Elegast
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode

/** The page every setting hangs from. Settings are behind a button on the record screen. */
@Composable
fun SettingsHome(
    elegast: Elegast,
    appearance: Appearance,
    store: AppearanceStore,
    onBack: () -> Unit,
    onAppearance: () -> Unit,
    onTags: () -> Unit,
    onAudio: () -> Unit,
    onModel: () -> Unit,
    onExportAll: () -> Unit,
    /** Only the bench build has a bench screen. */
    onBench: (() -> Unit)? = null,
) {
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val model by elegast.modelState.collectAsStateWithLifecycle()
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    SettingsPage("Settings", onBack) {
        ThemeButtons(appearance.theme) { choice -> store.update { it.copy(theme = choice) } }
        SettingGroup {
            NavRow("Export notes", "Share or save a copy", onExportAll, last = true)
        }
        Column {
            SectionLabel("App")
            SettingGroup {
                NavRow("Appearance", "${appearance.accent.label}, ${appearance.font.label}, ${appearance.density.label}", onAppearance)
                NavRow("Tags", if (tags.size == 1) "1 tag" else "${tags.size} tags", onTags)
                NavRow("Audio storage", AudioLimits.summary(settings.maxAudioBytes, settings.maxAudioAgeMonths, settings.keepNoAudio), onAudio)
                SettingRow("Live words", subtitle = "Show words while you speak") {
                    val p = LocalPalette.current
                    Switch(
                        checked = settings.liveWords,
                        onCheckedChange = elegast::setLiveWords,
                        colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
                    )
                }
                NavRow("Transcription models", modelSummary(model), onModel, last = true)
            }
        }
        Column {
            SectionLabel("Preferences")
            SettingGroup { DefaultActionRow() }
        }
        if (onBench != null) {
            SettingGroup { NavRow("Bench", "Speed and memory on this phone", onBench, last = true) }
        }
        Text(
            remember(context) { versionLine(context) },
            Modifier.fillMaxWidth(),
            color = LocalPalette.current.muted,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The setting that decides what the big record button does. The mode that is not built yet is listed and cannot be picked. */
@Composable
fun DefaultActionRow() {
    val action = rememberDefaultAction()
    var open by remember { mutableStateOf(false) }
    Box {
        SettingRow("Default record action", subtitle = action.mode.buttonLabel(), onClick = { open = true }, last = true) {
            Icon(Icons.ChevronRight, null, tint = LocalPalette.current.muted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(260.dp)) {
            NoteMode.entries.forEach { entry ->
                val available = entry in RECORDABLE_MODES
                DropdownMenuItem(
                    text = { Text(if (available) entry.buttonLabel() else "${entry.buttonLabel()} (not built yet)", fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 56.dp),
                    trailingIcon = { if (entry == action.mode) Icon(Icons.Check, "Selected", Modifier.size(20.dp)) },
                    enabled = available,
                    onClick = {
                        open = false
                        action.choose(entry)
                    },
                )
            }
        }
    }
}

/** For example `Version 0.2.0 (7)`. The name carries `-bench` in the bench build. */
fun versionLine(context: Context): String {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        ?: return "Version unknown"
    return "Version ${info.versionName} (${info.longVersionCode})"
}

private fun modelSummary(state: ModelState): String = when (state) {
    ModelState.Missing -> "Not on this phone"
    is ModelState.Downloading -> "Downloading"
    is ModelState.Unpacking -> "Unpacking"
    is ModelState.Ready -> "Ready, ${AudioLimits.formatSize(state.sizeBytes)}"
    is ModelState.Failed -> "Failed"
}

/** A page with a top bar and a scrolling column. */
@Composable
fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    val m = LocalMetrics.current
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(title, onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = m.d(16)).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(m.d(16)),
        ) { content() }
    }
}

/** Three buttons: follow the system, always light, always dark. */
@Composable
fun ThemeButtons(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column {
        SectionLabel("Theme")
        Row(Modifier.fillMaxWidth().clip(m.partShape).background(p.surface).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ThemeMode.entries.forEach { mode ->
                val icon: ImageVector = when (mode) {
                    ThemeMode.SYSTEM -> Icons.Monitor
                    ThemeMode.LIGHT -> Icons.Sun
                    ThemeMode.DARK -> Icons.Moon
                }
                val on = mode == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(m.partShape)
                        .background(if (on) p.bg else p.bg.copy(alpha = 0f))
                        .then(if (on) Modifier.border(BorderStroke(2.dp, p.accent), m.partShape) else Modifier)
                        .clickable(role = Role.RadioButton, onClickLabel = mode.label) { onSelect(mode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, mode.label, tint = if (on) p.accentText else p.muted, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
fun AppearanceScreen(appearance: Appearance, store: AppearanceStore, onBack: () -> Unit) {
    val p = LocalPalette.current
    SettingsPage("Appearance", onBack) {
        ThemeButtons(appearance.theme) { choice -> store.update { it.copy(theme = choice) } }
        Column {
            SectionLabel("Accent colour")
            val dark = p.dark
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Accent.entries.chunked(4).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth()) {
                        rowItems.forEach { accent ->
                            val on = accent == appearance.accent
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable(role = Role.RadioButton, onClickLabel = accent.label) { store.update { it.copy(accent = accent) } },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .then(if (on) Modifier.border(BorderStroke(2.dp, p.text), CircleShape).padding(4.dp) else Modifier.padding(4.dp))
                                        .background((if (dark) accent.dark else accent.light).fill, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (on) Icon(Icons.Check, null, tint = (if (dark) accent.dark else accent.light).on, modifier = Modifier.size(16.dp))
                                }
                                Text(accent.label, fontSize = 11.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        repeat(4 - rowItems.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Column {
            SectionLabel("Font")
            Segmented(AppFont.entries, appearance.font, { it.label }, { choice -> store.update { it.copy(font = choice) } })
        }
        Column {
            SectionLabel("Density")
            Segmented(Density.entries, appearance.density, { it.label }, { choice -> store.update { it.copy(density = choice) } })
        }
        Column {
            SectionLabel("Corner radius")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sharp", color = p.muted, style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = appearance.radius.toFloat(),
                    onValueChange = { v -> store.update { it.copy(radius = v.toInt()) } },
                    valueRange = 0f..10f,
                    steps = 9,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.border, activeTickColor = p.onAccent, inactiveTickColor = p.muted),
                )
                Text("Round", color = p.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Column {
            SectionLabel("Waveform")
            Segmented(WaveStyle.entries, appearance.wave, { it.label }, { choice -> store.update { it.copy(wave = choice) } })
        }
        Column {
            SectionLabel("Transcript text size")
            Segmented(LiveTextSize.entries, appearance.liveTextSize, { it.label }, { choice -> store.update { it.copy(liveTextSize = choice) } })
        }
        Column {
            SectionLabel("Preview")
            SettingGroup {
                Column(Modifier.padding(14.dp)) {
                    Text("00:12", color = p.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Remind me to call the plumber about the leak under the sink.",
                        Modifier.padding(top = 6.dp),
                        fontSize = appearance.liveTextSize.sp.sp,
                        lineHeight = (appearance.liveTextSize.sp * 1.5f).sp,
                    )
                }
            }
        }
    }
}

/** Limits for the stored audio. Only audio is deleted for a limit, never a transcript. */
@Composable
fun AudioStorageScreen(elegast: Elegast, onBack: () -> Unit) {
    val p = LocalPalette.current
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val inUse by remember { elegast.keptAudioBytes() }.collectAsStateWithLifecycle(null)
    var sizeText by rememberSaveable(settings.maxAudioBytes) { mutableStateOf(AudioLimits.formatGb(settings.maxAudioBytes)) }
    var ageText by rememberSaveable(settings.maxAudioAgeMonths) { mutableStateOf(settings.maxAudioAgeMonths?.toString().orEmpty()) }
    var confirmKeepNone by rememberSaveable { mutableStateOf(false) }
    var confirmLimits by rememberSaveable { mutableStateOf(false) }

    val size = AudioLimits.parseGb(sizeText)
    val age = AudioLimits.parseMonths(ageText)
    val valid = size != LimitInput.Invalid && age != LimitInput.Invalid
    val newBytes = size.orNull()
    val newMonths = age.orNull()
    val dirty = newBytes != settings.maxAudioBytes || newMonths != settings.maxAudioAgeMonths
    val stricter = AudioLimits.isStricter(settings.maxAudioBytes, newBytes, settings.maxAudioAgeMonths, newMonths)
    val limitsOff = settings.keepNoAudio

    val bytesOver = if (limitsOff) null else AudioLimits.overLimit(inUse, newBytes)
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar("Audio storage", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = LocalMetrics.current.d(16)).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(LocalMetrics.current.d(16)),
        ) {
            SettingGroup {
                SettingRow("Do not keep audio", subtitle = "Only the transcript is saved", last = true) {
                    Switch(
                        checked = settings.keepNoAudio,
                        onCheckedChange = { on -> if (on) confirmKeepNone = true else elegast.setKeepNoAudio(false) },
                        colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
                    )
                }
            }
            inUse?.takeIf { !limitsOff }?.let { bytes -> AudioInUse(bytes, settings.maxAudioBytes) }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LimitField("Maximum size", "GB", sizeText, { sizeText = it }, !limitsOff, size == LimitInput.Invalid, KeyboardType.Decimal)
                LimitField("Keep for", "months", ageText, { ageText = it }, !limitsOff, age == LimitInput.Invalid, KeyboardType.Number)
                Text(
                    "An empty field means no limit. When a limit is passed, the oldest audio files are deleted. Notes, text and tags stay. Default: 10 GB and 6 months.",
                    color = p.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        SaveBar(
            changed = dirty && !limitsOff,
            valid = valid,
            message = when {
                limitsOff -> "Limits are off while audio is not kept"
                !dirty -> "All changes saved"
                !valid -> "Fix the fields above"
                else -> "Unsaved changes"
            },
            detail = when {
                limitsOff || !dirty || !valid -> null
                bytesOver != null -> "Deletes about ${AudioLimits.formatSize(bytesOver)} of audio"
                stricter -> "Deletes audio over the new limits"
                else -> AudioLimits.summary(newBytes, newMonths, false)
            },
            warn = dirty && valid && !limitsOff && stricter,
            onRevert = {
                sizeText = AudioLimits.formatGb(settings.maxAudioBytes)
                ageText = settings.maxAudioAgeMonths?.toString().orEmpty()
            },
            onSave = { if (stricter) confirmLimits = true else elegast.setAudioLimits(newBytes, newMonths) },
        )
    }

    if (confirmKeepNone) {
        ConfirmDialog(
            title = "Stop keeping audio?",
            text = "The audio of every note that is already transcribed is deleted now, and new notes keep no audio. The transcripts stay. This cannot be undone.",
            confirm = "Delete audio",
            onConfirm = {
                confirmKeepNone = false
                elegast.setKeepNoAudio(true)
            },
            onDismiss = { confirmKeepNone = false },
        )
    }
    if (confirmLimits) {
        ConfirmDialog(
            title = "Use these limits?",
            text = "Audio over the new limits is deleted now, oldest first. Transcripts, text and tags are never deleted. This cannot be undone.",
            confirm = "Save and delete",
            onConfirm = {
                confirmLimits = false
                elegast.setAudioLimits(newBytes, newMonths)
            },
            onDismiss = { confirmLimits = false },
        )
    }
}

/**
 * The bar at the bottom of a page with settings that are saved by a button. It is always there: "Saved" when nothing
 * changed, "Revert" and "Save" after a change. A change that deletes something has a text that says so, not only a colour.
 */
@Composable
fun SaveBar(changed: Boolean, valid: Boolean, message: String, detail: String?, warn: Boolean, onRevert: () -> Unit, onSave: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column(Modifier.fillMaxWidth().background(p.bg)) {
        Divider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = m.d(16), vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!changed) Icon(Icons.Check, null, tint = p.accentText, modifier = Modifier.size(18.dp))
                    Text(message, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                }
                if (detail != null) {
                    Text(
                        detail,
                        color = if (warn) p.mark2 else p.muted,
                        fontWeight = if (warn) FontWeight.Bold else FontWeight.Normal,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (changed) {
                ElegastButton("Revert", onRevert, ghost = true)
                ElegastButton("Save", onSave, enabled = valid)
            } else {
                // Nothing to save: a plain outlined label that does nothing, not a faded copy of the Save button.
                Box(
                    Modifier.heightIn(min = 44.dp).clip(m.partShape).border(BorderStroke(1.5.dp, p.accent), m.partShape).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Saved", color = p.accentText, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** How much audio is kept, and with a size limit a bar that shows how much of it is in use. */
@Composable
private fun AudioInUse(bytes: Long, maxBytes: Long?) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column {
        SectionLabel("In use")
        SettingGroup {
            Column(Modifier.padding(horizontal = 14.dp, vertical = m.d(12))) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(AudioLimits.formatSize(bytes), Modifier.alignByBaseline(), fontWeight = FontWeight.SemiBold)
                    Text(
                        maxBytes?.let { "of ${AudioLimits.formatGb(it)} GB" } ?: "no limit",
                        Modifier.alignByBaseline(),
                        color = p.muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                AudioLimits.usedFraction(bytes, maxBytes)?.let { part ->
                    Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.surface)) {
                        Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(p.accent))
                    }
                }
            }
        }
    }
}

@Composable
private fun LimitField(label: String, unit: String, value: String, onChange: (String) -> Unit, enabled: Boolean, invalid: Boolean, keyboard: KeyboardType) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(label, Modifier.padding(bottom = 0.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(value, onChange, Modifier.weight(1f), placeholder = "No limit", keyboardType = keyboard, enabled = enabled)
            Text(unit, color = p.muted)
            ElegastChip("No limit", selected = value.isBlank(), onClick = { onChange("") })
        }
        if (invalid) {
            Text(if (unit == "months") "Use a whole number of 1 or more, or leave it empty." else "Use a number, or leave it empty.", color = p.mark2, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * The speech models. "On this phone" lists the ones that are ready: the radio picks the one that reads new notes, the
 * bin deletes one. "Available" lists the others with their download size, a progress bar while one downloads and a
 * button to start or cancel. A new model in the core list shows up here without a change.
 */
@Composable
fun ModelScreen(elegast: Elegast, onBack: () -> Unit) {
    val models by elegast.modelList.collectAsStateWithLifecycle()
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val active = models.firstOrNull { it.active }
    var url by rememberSaveable { mutableStateOf(settings.modelUrl) }

    // The address is saved when the field is left, on done and before a download, so it can be cleared and typed in freely.
    fun saveUrl() {
        if (url == settings.modelUrl) return
        elegast.setModelUrl(url)
        url = elegast.settings.value.modelUrl
    }
    DisposableEffect(Unit) { onDispose { saveUrl() } }
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = elegast.settings.value.activeModelId
        if (uri != null) elegast.importModel(target, uri.toString())
    }
    val onPhone = models.filter { it.state is ModelState.Ready }
    val available = models.filter { it.state !is ModelState.Ready }
    val activeBusy = active?.state.let { it is ModelState.Downloading || it is ModelState.Unpacking }
    val activeReady = active?.state is ModelState.Ready
    SettingsPage("Transcription models", onBack) {
        Column {
            SectionLabel("On this phone")
            if (onPhone.isEmpty()) {
                Text("No model is on this phone. New notes wait until one is downloaded.", color = LocalPalette.current.muted, style = MaterialTheme.typography.bodyMedium)
            } else {
                SettingGroup {
                    onPhone.forEachIndexed { index, model ->
                        InstalledModelRow(model, last = index == onPhone.lastIndex, onPick = { elegast.setActiveModel(model.id) }, onDelete = { confirmDelete = model.id })
                    }
                }
            }
        }
        if (available.isNotEmpty()) {
            Column {
                SectionLabel("Available")
                SettingGroup {
                    available.forEachIndexed { index, model ->
                        AvailableModelRow(
                            model,
                            last = index == available.lastIndex,
                            onGet = { if (model.active) saveUrl(); elegast.downloadModel(model.id) },
                            onCancel = { elegast.cancelModelDownload(model.id) },
                        )
                    }
                }
            }
        }
        if (onPhone.isNotEmpty()) {
            Text(
                "Models use ${AudioLimits.formatSize(onPhone.sumOf { (it.state as ModelState.Ready).sizeBytes })} of this phone",
                color = LocalPalette.current.muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("Add a model file or address")
            Text(
                "For the model that is marked active. A different address replaces its own for the next download.",
                color = LocalPalette.current.muted,
                style = MaterialTheme.typography.bodySmall,
            )
            Field(url, { url = it }, Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) saveUrl() }, enabled = !activeBusy, onDone = ::saveUrl)
            ElegastButton("Import a file", { importArchive.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !activeBusy && !activeReady, ghost = true)
        }
    }
    confirmDelete?.let { id ->
        val name = models.firstOrNull { it.id == id }?.name ?: "the model"
        ConfirmDialog(
            title = "Delete $name?",
            text = "New notes wait for transcription until a model is on this phone again. Your notes stay. You can download or import the model again.",
            confirm = "Delete",
            onConfirm = {
                confirmDelete = null
                elegast.deleteModel(id)
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun InstalledModelRow(model: ModelInfo, last: Boolean, onPick: () -> Unit, onDelete: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val size = (model.state as? ModelState.Ready)?.sizeBytes ?: 0L
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 14.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).selectable(selected = model.active, role = Role.RadioButton, onClick = onPick).padding(vertical = m.d(10)),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(22.dp).border(BorderStroke(2.dp, if (model.active) p.accent else p.muted), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (model.active) Box(Modifier.size(12.dp).background(p.accent, CircleShape))
                }
                Column(Modifier.weight(1f)) {
                    Text(model.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        AudioLimits.formatSize(size) + if (model.active) ", active" else "",
                        color = p.muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            IconBtn(Icons.Trash, "Delete ${model.name}", onDelete)
        }
        if (!last) Divider()
    }
}

@Composable
private fun AvailableModelRow(model: ModelInfo, last: Boolean, onGet: () -> Unit, onCancel: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val state = model.state
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = m.d(10)),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(model.name, fontWeight = FontWeight.SemiBold)
                val activeNote = if (model.active) ", active" else ""
                val line = when (state) {
                    is ModelState.Downloading -> "Downloading ${AudioLimits.formatSize(state.bytesDone)}" + if (state.bytesTotal > 0) " of ${AudioLimits.formatSize(state.bytesTotal)}" else ""
                    is ModelState.Unpacking -> "Unpacking ${AudioLimits.formatSize(state.bytesDone)}" + if (state.bytesTotal > 0) " of ${AudioLimits.formatSize(state.bytesTotal)}" else ""
                    is ModelState.Failed -> "Failed: ${state.message}"
                    else -> AudioLimits.formatSize(model.archiveBytes) + " to download" + activeNote
                }
                Text(line, color = if (state is ModelState.Failed) p.mark2 else p.muted, style = MaterialTheme.typography.bodySmall)
                val fraction = when (state) {
                    is ModelState.Downloading -> state.bytesTotal.takeIf { it > 0 }?.let { (state.bytesDone.toDouble() / it).toFloat() }
                    is ModelState.Unpacking -> state.bytesTotal.takeIf { it > 0 }?.let { (state.bytesDone.toDouble() / it).toFloat() }
                    else -> null
                }
                if (state is ModelState.Downloading || state is ModelState.Unpacking) {
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.surface)) {
                        if (fraction != null) Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(p.accent))
                    }
                }
            }
            when (state) {
                is ModelState.Downloading -> ElegastButton("Cancel", onCancel, ghost = true)
                is ModelState.Unpacking -> Unit
                is ModelState.Failed -> ElegastButton("Try again", onGet)
                else -> ElegastButton("Get", onGet)
            }
        }
        if (!last) Divider()
    }
}
