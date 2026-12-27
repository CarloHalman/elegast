package nl.elegast.app

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import nl.elegast.app.ui.SwitchRow
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.ThemeMode
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.WaveStyle
import nl.elegast.core.Elegast
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource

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
    SettingsPage(stringResource(R.string.settings_title), onBack) {
        ThemeButtons(appearance.theme) { choice -> store.update { it.copy(theme = choice) } }
        SettingGroup {
            NavRow(stringResource(R.string.settings_export), stringResource(R.string.settings_export_sub), onExportAll, last = true)
        }
        Column {
            SectionLabel(stringResource(R.string.settings_app))
            SettingGroup {
                NavRow(stringResource(R.string.settings_appearance), stringResource(appearance.accent.label) + ", " + stringResource(appearance.font.label) + ", " + stringResource(appearance.density.label), onAppearance)
                NavRow(stringResource(R.string.settings_tags), pluralStringResource(R.plurals.tag_count, tags.size, tags.size), onTags)
                NavRow(stringResource(R.string.settings_audio_storage), AudioLimits.summary(context, settings.maxAudioBytes, settings.maxAudioAgeMonths, settings.keepNoAudio), onAudio)
                SwitchRow(stringResource(R.string.settings_live_words), settings.liveWords, elegast::setLiveWords, subtitle = stringResource(R.string.settings_live_words_sub))
                NavRow(stringResource(R.string.models_title), modelSummary(model), onModel, last = true)
            }
        }
        Column {
            SectionLabel(stringResource(R.string.settings_preferences))
            SettingGroup {
                LanguageRow(elegast)
                DefaultActionRow()
            }
        }
        if (onBench != null) {
            SettingGroup { NavRow(stringResource(R.string.settings_bench), stringResource(R.string.settings_bench_sub), onBench, last = true) }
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

/** The setting that decides what the big record button does. */
@Composable
fun DefaultActionRow() {
    val action = rememberDefaultAction()
    var open by remember { mutableStateOf(false) }
    Box {
        SettingRow(stringResource(R.string.settings_default_action), subtitle = stringResource(action.mode.buttonLabel()), onClick = { open = true }, last = true) {
            Icon(Icons.ChevronRight, null, tint = LocalPalette.current.muted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(260.dp)) {
            NoteMode.entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(stringResource(entry.buttonLabel()), fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 56.dp),
                    trailingIcon = { if (entry == action.mode) Icon(Icons.Check, stringResource(R.string.state_selected), Modifier.size(20.dp)) },
                    onClick = {
                        open = false
                        action.choose(entry)
                    },
                )
            }
        }
    }
}

/**
 * The language the speech model is told to read: the phone's by default, or one the active model reads. A model that
 * finds the language itself leaves the row disabled and says so. A change counts from the next note.
 */
@Composable
fun LanguageRow(elegast: Elegast) {
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val models by elegast.modelList.collectAsStateWithLifecycle()
    val active = models.firstOrNull { it.active }
    val used = active?.takesLanguage ?: true
    var open by remember { mutableStateOf(false) }
    val chosen = settings.speechLanguage?.takeIf { active == null || it in active.languages }
    val phone = stringResource(R.string.settings_language_phone)
    val value = chosen?.let(::languageName) ?: phone
    Box {
        SettingRow(
            stringResource(R.string.settings_language),
            Modifier.alpha(if (used) 1f else 0.6f),
            subtitle = if (used) stringResource(R.string.settings_language_sub, value) else stringResource(R.string.settings_language_unused, active?.name.orEmpty()),
            onClick = if (used) ({ open = true }) else null,
        ) {
            Icon(Icons.ChevronRight, null, tint = LocalPalette.current.muted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(260.dp)) {
            val options = listOf<String?>(null) + (active?.languages.orEmpty().sortedBy(::languageName))
            options.forEach { code ->
                DropdownMenuItem(
                    text = { Text(code?.let(::languageName) ?: phone, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 56.dp),
                    trailingIcon = { if (code == chosen) Icon(Icons.Check, stringResource(R.string.state_selected), Modifier.size(20.dp)) },
                    onClick = {
                        open = false
                        elegast.setSpeechLanguage(code)
                    },
                )
            }
        }
    }
}

/** For example `Version 0.2.0 (7)`. The name carries `-bench` in the bench build. */
fun versionLine(context: Context): String {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        ?: return context.getString(R.string.settings_version_unknown)
    return context.getString(R.string.settings_version, info.versionName, info.longVersionCode.toInt())
}

@Composable
private fun modelSummary(state: ModelState): String = when (state) {
    ModelState.Missing -> stringResource(R.string.model_summary_missing)
    is ModelState.Downloading -> stringResource(R.string.model_summary_downloading)
    is ModelState.Unpacking -> stringResource(R.string.model_summary_unpacking)
    is ModelState.Ready -> stringResource(R.string.model_summary_ready, AudioLimits.formatSize(LocalContext.current, state.sizeBytes))
    is ModelState.Failed -> stringResource(R.string.model_summary_failed)
}

/** A page with a top bar and a scrolling column, and a [footer] that stays at the bottom. */
@Composable
fun SettingsPage(title: String, onBack: () -> Unit, footer: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val m = LocalMetrics.current
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(title, onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = m.d(16)).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(m.d(16)),
        ) { content() }
        footer()
    }
}

/** Three buttons: follow the system, always light, always dark. */
@Composable
fun ThemeButtons(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column {
        SectionLabel(stringResource(R.string.settings_theme))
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
                        .height(TOUCH_TARGET)
                        .clip(m.partShape)
                        .background(if (on) p.bg else p.bg.copy(alpha = 0f))
                        .then(if (on) Modifier.border(BorderStroke(2.dp, p.accent), m.partShape) else Modifier)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(mode) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, stringResource(mode.label), tint = if (on) p.accentText else p.muted, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
fun AppearanceScreen(appearance: Appearance, store: AppearanceStore, onBack: () -> Unit) {
    val p = LocalPalette.current
    SettingsPage(stringResource(R.string.settings_appearance), onBack) {
        ThemeButtons(appearance.theme) { choice -> store.update { it.copy(theme = choice) } }
        Column {
            SectionLabel(stringResource(R.string.settings_accent))
            val dark = p.dark
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Accent.entries.chunked(4).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth()) {
                        rowItems.forEach { accent ->
                            val on = accent == appearance.accent
                            Column(
                                Modifier
                                    .weight(1f)
                                    .selectable(selected = on, role = Role.RadioButton, onClick = { store.update { it.copy(accent = accent) } }),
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
                                Text(stringResource(accent.label), fontSize = 11.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        repeat(4 - rowItems.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Column {
            SectionLabel(stringResource(R.string.settings_font))
            Segmented(AppFont.entries, appearance.font, { stringResource(it.label) }, { choice -> store.update { it.copy(font = choice) } })
        }
        Column {
            SectionLabel(stringResource(R.string.settings_density))
            Segmented(Density.entries, appearance.density, { stringResource(it.label) }, { choice -> store.update { it.copy(density = choice) } })
        }
        Column {
            SectionLabel(stringResource(R.string.settings_radius))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_sharp), color = p.muted, style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = appearance.radius.toFloat(),
                    onValueChange = { v -> store.update { it.copy(radius = v.toInt()) } },
                    valueRange = 0f..10f,
                    steps = 9,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.border, activeTickColor = p.onAccent, inactiveTickColor = p.muted),
                )
                Text(stringResource(R.string.settings_round), color = p.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Column {
            SectionLabel(stringResource(R.string.settings_waveform))
            Segmented(WaveStyle.entries, appearance.wave, { stringResource(it.label) }, { choice -> store.update { it.copy(wave = choice) } })
        }
        Column {
            SectionLabel(stringResource(R.string.settings_text_size))
            Segmented(LiveTextSize.entries, appearance.liveTextSize, { stringResource(it.label) }, { choice -> store.update { it.copy(liveTextSize = choice) } })
        }
        Column {
            SectionLabel(stringResource(R.string.settings_preview))
            SettingGroup {
                Column(Modifier.padding(14.dp)) {
                    Text("00:12", color = p.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.settings_preview_text),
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
    // Leaving with typed limits that are not saved asks first, so they are not lost by a back tap.
    var askLeave by rememberSaveable { mutableStateOf(false) }
    var leaveAfterSave by rememberSaveable { mutableStateOf(false) }

    val size = AudioLimits.parseGb(sizeText)
    val age = AudioLimits.parseMonths(ageText)
    val valid = size != LimitInput.Invalid && age != LimitInput.Invalid
    val newBytes = size.orNull()
    val newMonths = age.orNull()
    val dirty = newBytes != settings.maxAudioBytes || newMonths != settings.maxAudioAgeMonths
    val stricter = AudioLimits.isStricter(settings.maxAudioBytes, newBytes, settings.maxAudioAgeMonths, newMonths)
    val limitsOff = settings.keepNoAudio

    val bytesOver = if (limitsOff) null else AudioLimits.overLimit(inUse, newBytes)
    val unsaved = dirty && !limitsOff
    BackHandler(enabled = unsaved) { askLeave = true }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(stringResource(R.string.audio_title), { if (unsaved) askLeave = true else onBack() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = LocalMetrics.current.d(16)).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(LocalMetrics.current.d(16)),
        ) {
            SettingGroup {
                SwitchRow(
                    stringResource(R.string.audio_keep_none),
                    settings.keepNoAudio,
                    { on -> if (on) confirmKeepNone = true else elegast.setKeepNoAudio(false) },
                    subtitle = stringResource(R.string.audio_keep_none_sub),
                    last = true,
                )
            }
            if (!limitsOff) AudioInUse(inUse, settings.maxAudioBytes)
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LimitField(stringResource(R.string.audio_max_size), stringResource(R.string.unit_gb), sizeText, { sizeText = it }, !limitsOff, size == LimitInput.Invalid, KeyboardType.Decimal)
                LimitField(stringResource(R.string.audio_keep_for), stringResource(R.string.unit_months), ageText, { ageText = it }, !limitsOff, age == LimitInput.Invalid, KeyboardType.Number)
                Text(
                    stringResource(R.string.audio_limits_hint),
                    color = p.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        SaveBar(
            changed = dirty && !limitsOff,
            valid = valid,
            message = when {
                limitsOff -> stringResource(R.string.audio_limits_off)
                !dirty -> stringResource(R.string.audio_saved_all)
                !valid -> stringResource(R.string.audio_fix_fields)
                else -> stringResource(R.string.audio_unsaved)
            },
            detail = when {
                limitsOff || !dirty || !valid -> null
                bytesOver != null -> stringResource(R.string.audio_deletes_about, AudioLimits.formatSize(LocalContext.current, bytesOver))
                stricter -> stringResource(R.string.audio_deletes_over)
                else -> AudioLimits.summary(LocalContext.current, newBytes, newMonths, false)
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
            title = stringResource(R.string.audio_stop_title),
            text = stringResource(R.string.audio_stop_text),
            confirm = stringResource(R.string.audio_stop_confirm),
            onConfirm = {
                confirmKeepNone = false
                elegast.setKeepNoAudio(true)
            },
            onDismiss = { confirmKeepNone = false },
        )
    }
    if (confirmLimits) {
        ConfirmDialog(
            title = stringResource(R.string.audio_limits_title),
            text = stringResource(R.string.audio_limits_text),
            confirm = stringResource(R.string.audio_limits_confirm),
            onConfirm = {
                confirmLimits = false
                elegast.setAudioLimits(newBytes, newMonths)
                if (leaveAfterSave) onBack()
            },
            onDismiss = {
                confirmLimits = false
                leaveAfterSave = false
            },
        )
    }
    if (askLeave && unsaved) {
        AlertDialog(
            onDismissRequest = { askLeave = false },
            title = { Text(stringResource(R.string.audio_leave_title)) },
            text = { Text(stringResource(if (valid) R.string.audio_leave_text else R.string.audio_leave_invalid)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        askLeave = false
                        if (stricter) {
                            leaveAfterSave = true
                            confirmLimits = true
                        } else {
                            elegast.setAudioLimits(newBytes, newMonths)
                            onBack()
                        }
                    },
                    enabled = valid,
                ) { Text(stringResource(R.string.savebar_save), color = if (valid) p.accentText else p.muted, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = {
                    askLeave = false
                    onBack()
                }) { Text(stringResource(R.string.note_discard), color = p.text) }
            },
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
        // The message and the detail line stand above the buttons and always have their place, so the bar has one height
        // however the text changes while a limit is typed.
        Column(Modifier.fillMaxWidth().padding(horizontal = m.d(16), vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Check, null, tint = p.accentText, modifier = Modifier.size(18.dp).alpha(if (changed) 0f else 1f))
                    Text(message, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    detail ?: " ",
                    color = if (warn) p.mark2 else p.muted,
                    fontWeight = if (warn) FontWeight.Bold else FontWeight.Normal,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(Modifier.fillMaxWidth().heightIn(min = TOUCH_TARGET), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (changed) {
                    ElegastButton(stringResource(R.string.savebar_revert), onRevert, ghost = true)
                    ElegastButton(stringResource(R.string.savebar_save), onSave, enabled = valid)
                } else {
                    // Nothing to save: a plain outlined label that does nothing, not a faded copy of the Save button.
                    Box(
                        Modifier.heightIn(min = TOUCH_TARGET).clip(m.partShape).border(BorderStroke(1.5.dp, p.accent), m.partShape).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.savebar_saved), color = p.accentText, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

/** How much audio is kept, and with a size limit a bar that shows how much of it is in use. */
@Composable
private fun AudioInUse(bytes: Long?, maxBytes: Long?) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column {
        SectionLabel(stringResource(R.string.audio_in_use))
        SettingGroup {
            Column(Modifier.padding(horizontal = 14.dp, vertical = m.d(12))) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(bytes?.let { AudioLimits.formatSize(LocalContext.current, it) } ?: "\u2026", Modifier.alignByBaseline(), fontWeight = FontWeight.SemiBold)
                    Text(
                        maxBytes?.let { stringResource(R.string.audio_of_gb, AudioLimits.formatGb(it)) } ?: stringResource(R.string.audio_no_limit),
                        Modifier.alignByBaseline(),
                        color = p.muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                (if (bytes == null) maxBytes?.let { 0f } else AudioLimits.usedFraction(bytes, maxBytes))?.let { part ->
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
            Field(value, onChange, Modifier.weight(1f), placeholder = stringResource(R.string.limit_placeholder), keyboardType = keyboard, enabled = enabled)
            Text(unit, color = p.muted)
            ElegastChip(stringResource(R.string.limit_placeholder), selected = value.isBlank(), onClick = { onChange("") })
        }
        // The error line has its place when there is no error, so a wrong value does not push the fields down.
        Text(
            if (invalid) stringResource(if (keyboard == KeyboardType.Number) R.string.limit_invalid_months else R.string.limit_invalid_number) else " ",
            color = p.mark2,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
