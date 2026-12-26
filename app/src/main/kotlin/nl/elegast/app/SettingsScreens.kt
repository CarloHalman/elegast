package nl.elegast.app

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.AudioLimits.orNull
import nl.elegast.app.ui.Accent
import nl.elegast.app.ui.AppFont
import nl.elegast.app.ui.Appearance
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.Density
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Field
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
import nl.elegast.core.ModelState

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
                NavRow("Transcription model", modelSummary(model), onModel, last = true)
            }
        }
        if (onBench != null) {
            SettingGroup { NavRow("Bench", "Speed and memory on this phone", onBench, last = true) }
        }
    }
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

    SettingsPage("Audio storage", onBack) {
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
            ElegastButton(
                "Save",
                onClick = { if (stricter) confirmLimits = true else elegast.setAudioLimits(newBytes, newMonths) },
                Modifier.fillMaxWidth(),
                enabled = !limitsOff && dirty && valid,
            )
        }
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

/** The speech model: download it, import a file you already have, or delete it. */
@Composable
fun ModelScreen(elegast: Elegast, onBack: () -> Unit) {
    val model by elegast.modelState.collectAsStateWithLifecycle()
    val settings by elegast.settings.collectAsStateWithLifecycle()
    var url by rememberSaveable { mutableStateOf(settings.modelUrl) }

    // Saved when the field is left, on done and before a download, so it can be cleared and typed in freely.
    fun saveUrl() {
        if (url == settings.modelUrl) return
        elegast.setModelUrl(url)
        url = elegast.settings.value.modelUrl
    }
    DisposableEffect(Unit) { onDispose { saveUrl() } }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) elegast.importModel(uri.toString())
    }
    val busy = model is ModelState.Downloading || model is ModelState.Unpacking
    SettingsPage("Transcription model", onBack) {
        Text(
            when (val state = model) {
                ModelState.Missing -> "Not on this phone. The download is about 466 MB and needs about 640 MB when unpacked."
                is ModelState.Downloading -> "Downloading ${AudioLimits.formatSize(state.bytesDone)}" + if (state.bytesTotal > 0) " of ${AudioLimits.formatSize(state.bytesTotal)}" else ""
                is ModelState.Unpacking -> "Unpacking ${AudioLimits.formatSize(state.bytesDone)}" + if (state.bytesTotal > 0) " of ${AudioLimits.formatSize(state.bytesTotal)}" else ""
                is ModelState.Ready -> "Ready, ${AudioLimits.formatSize(state.sizeBytes)} on this phone"
                is ModelState.Failed -> "Failed: ${state.message}"
            },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("Download address")
            Field(url, { url = it }, Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) saveUrl() }, enabled = !busy, onDone = ::saveUrl)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ElegastButton("Download", { saveUrl(); elegast.downloadModel() }, Modifier.weight(1f), enabled = !busy && model !is ModelState.Ready)
            ElegastButton("Cancel", { elegast.cancelModelDownload() }, Modifier.weight(1f), enabled = busy, ghost = true)
        }
        ElegastButton("Import a file", { importArchive.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !busy && model !is ModelState.Ready, ghost = true)
        ElegastButton("Delete the model", { confirmDelete = true }, Modifier.fillMaxWidth(), enabled = !busy && model is ModelState.Ready, ghost = true)
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete the model?",
            text = "New notes wait for transcription until a model is on this phone again. Your notes stay. You can download or import the model again.",
            confirm = "Delete",
            onConfirm = {
                confirmDelete = false
                elegast.deleteModel()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
