package nl.elegast.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.AudioLimits.orNull
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.SwitchRow
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.TopBar
import nl.elegast.core.Elegast
import androidx.compose.ui.res.stringResource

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
