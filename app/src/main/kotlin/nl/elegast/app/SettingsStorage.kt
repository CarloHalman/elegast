package nl.elegast.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.elegast.app.AudioLimits.orNull
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.SwitchRow
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.TopBar
import nl.elegast.core.Elegast

/**
 * The storage page: limits for the kept audio and for the notes, saved together by the bar at the bottom. The audio
 * limits only ever delete audio. The note limits delete whole notes, so they are off unless set, and setting or lowering
 * one asks first and says how many notes go now.
 */
@Composable
fun AudioStorageScreen(elegast: Elegast, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val audioInUse by remember { elegast.keptAudioBytes() }.collectAsStateWithLifecycle(null)
    val notesInUse by remember { elegast.noteBytes() }.collectAsStateWithLifecycle(null)
    var sizeText by rememberSaveable(settings.maxAudioBytes) { mutableStateOf(AudioLimits.formatGb(settings.maxAudioBytes)) }
    var ageText by rememberSaveable(settings.maxAudioAgeMonths) { mutableStateOf(settings.maxAudioAgeMonths?.toString().orEmpty()) }
    var noteSizeText by rememberSaveable(settings.maxNoteBytes) { mutableStateOf(AudioLimits.formatMb(settings.maxNoteBytes)) }
    var noteAgeText by rememberSaveable(settings.maxNoteAgeMonths) { mutableStateOf(settings.maxNoteAgeMonths?.toString().orEmpty()) }
    var confirmKeepNone by rememberSaveable { mutableStateOf(false) }
    var confirmLimits by rememberSaveable { mutableStateOf(false) }
    // The notes the new limits delete now, counted when Save is tapped, for the question before the save.
    var confirmNotes by rememberSaveable { mutableIntStateOf(0) }
    // Leaving with typed limits that are not saved asks first, so they are not lost by a back tap.
    var askLeave by rememberSaveable { mutableStateOf(false) }
    var leaveAfterSave by rememberSaveable { mutableStateOf(false) }

    val size = AudioLimits.parseGb(sizeText)
    val age = AudioLimits.parseMonths(ageText)
    val noteSize = AudioLimits.parseMb(noteSizeText)
    val noteAge = AudioLimits.parseMonths(noteAgeText)
    // While no audio is kept, its limits are off: their fields are neither checked nor saved.
    val limitsOff = settings.keepNoAudio
    val valid = (limitsOff || (size != LimitInput.Invalid && age != LimitInput.Invalid)) && noteSize != LimitInput.Invalid && noteAge != LimitInput.Invalid
    val newBytes = size.orNull()
    val newMonths = age.orNull()
    val newNoteBytes = noteSize.orNull()
    val newNoteMonths = noteAge.orNull()
    // A field that is not valid counts as a change too, also where no limit was set, so the bar asks to fix it.
    val audioDirty = !limitsOff && (size == LimitInput.Invalid || age == LimitInput.Invalid || newBytes != settings.maxAudioBytes || newMonths != settings.maxAudioAgeMonths)
    val notesDirty = noteSize == LimitInput.Invalid || noteAge == LimitInput.Invalid || newNoteBytes != settings.maxNoteBytes || newNoteMonths != settings.maxNoteAgeMonths
    val dirty = audioDirty || notesDirty
    val audioStricter = audioDirty && AudioLimits.isStricter(settings.maxAudioBytes, newBytes, settings.maxAudioAgeMonths, newMonths)
    val audioAgeStricter = audioDirty && AudioLimits.isStricter(null, null, settings.maxAudioAgeMonths, newMonths)
    val notesStricter = notesDirty && AudioLimits.isStricter(settings.maxNoteBytes, newNoteBytes, settings.maxNoteAgeMonths, newNoteMonths)
    val bytesOver = if (audioDirty) AudioLimits.overLimit(audioInUse, newBytes) else null
    // How many notes the typed limits would delete now, for the line above Save. Null while they are counted.
    val notesOver by produceState<Int?>(null, notesStricter, valid, newNoteBytes, newNoteMonths) {
        value = null
        value = if (notesStricter && valid) elegast.notesOverLimits(newNoteBytes, newNoteMonths) else 0
    }

    fun save() {
        if (audioDirty) elegast.setAudioLimits(newBytes, newMonths)
        if (notesDirty) elegast.setNoteLimits(newNoteBytes, newNoteMonths)
    }

    // A limit that can delete something asks first; for the notes the question says how many go now.
    fun trySave(leave: Boolean) {
        when {
            notesStricter -> scope.launch {
                confirmNotes = elegast.notesOverLimits(newNoteBytes, newNoteMonths)
                leaveAfterSave = leave
                confirmLimits = true
            }
            audioStricter -> {
                leaveAfterSave = leave
                confirmLimits = true
            }
            else -> {
                save()
                if (leave) onBack()
            }
        }
    }

    BackHandler(enabled = dirty) { askLeave = true }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(stringResource(R.string.storage_title), { if (dirty) askLeave = true else onBack() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = LocalMetrics.current.d(16)).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(LocalMetrics.current.d(16)),
        ) {
            SectionTitle(stringResource(R.string.storage_audio))
            SettingGroup {
                SwitchRow(
                    stringResource(R.string.audio_keep_none),
                    settings.keepNoAudio,
                    { on -> if (on) confirmKeepNone = true else elegast.setKeepNoAudio(false) },
                    subtitle = stringResource(R.string.audio_keep_none_sub),
                    last = true,
                )
            }
            if (!limitsOff) InUse(audioInUse, settings.maxAudioBytes, settings.maxAudioBytes?.let { stringResource(R.string.audio_of_gb, AudioLimits.formatGb(it)) })
            LimitField(
                stringResource(R.string.audio_max_size), stringResource(R.string.unit_gb), sizeText, { sizeText = it }, !limitsOff,
                if (!limitsOff && size == LimitInput.Invalid) stringResource(R.string.limit_invalid_number) else null, KeyboardType.Decimal,
                { size != LimitInput.NoLimit && AudioLimits.parseGb(it.toString()) == size }, "limit:audio-size",
            )
            LimitField(
                stringResource(R.string.audio_keep_for), stringResource(R.string.unit_months), ageText, { ageText = it }, !limitsOff,
                if (!limitsOff && age == LimitInput.Invalid) stringResource(R.string.limit_invalid_months) else null, KeyboardType.Number,
                { age.orNull() == it }, "limit:audio-age",
            )
            Hint(stringResource(if (limitsOff) R.string.audio_limits_off else R.string.audio_limits_hint))
            SectionTitle(stringResource(R.string.storage_notes), Modifier.padding(top = LocalMetrics.current.d(8)))
            InUse(notesInUse, settings.maxNoteBytes, settings.maxNoteBytes?.let { stringResource(R.string.notes_of_mb, AudioLimits.formatMb(it)) })
            LimitField(
                stringResource(R.string.audio_max_size), stringResource(R.string.unit_mb), noteSizeText, { noteSizeText = it }, true,
                if (noteSize == LimitInput.Invalid) stringResource(R.string.limit_invalid_mb, AudioLimits.MIN_NOTE_MB) else null, KeyboardType.Decimal,
                { noteSize != LimitInput.NoLimit && AudioLimits.parseMb(it.toString()) == noteSize }, "limit:note-size",
            )
            LimitField(
                stringResource(R.string.audio_keep_for), stringResource(R.string.unit_months), noteAgeText, { noteAgeText = it }, true,
                if (noteAge == LimitInput.Invalid) stringResource(R.string.limit_invalid_months) else null, KeyboardType.Number,
                { noteAge.orNull() == it }, "limit:note-age",
            )
            Hint(stringResource(R.string.notes_limits_hint))
        }
        val over = notesOver
        SaveBar(
            changed = dirty,
            valid = valid,
            message = when {
                !dirty -> stringResource(R.string.audio_saved_all)
                !valid -> stringResource(R.string.audio_fix_fields)
                else -> stringResource(R.string.audio_unsaved)
            },
            detail = when {
                !dirty || !valid -> null
                notesStricter && over == null -> stringResource(R.string.notes_counting)
                notesStricter && over != 0 -> pluralStringResource(R.plurals.notes_deletes, over ?: 0, over ?: 0)
                bytesOver != null -> stringResource(R.string.audio_deletes_about, AudioLimits.formatSize(context, bytesOver))
                audioStricter -> stringResource(R.string.audio_deletes_over)
                notesStricter -> stringResource(R.string.notes_deletes_none)
                audioDirty && notesDirty -> AudioLimits.storageSummary(
                    context,
                    settings.copy(maxAudioBytes = newBytes, maxAudioAgeMonths = newMonths, maxNoteBytes = newNoteBytes, maxNoteAgeMonths = newNoteMonths),
                )
                audioDirty -> AudioLimits.summary(context, newBytes, newMonths, false)
                else -> stringResource(R.string.notes_summary, AudioLimits.notesSummary(context, newNoteBytes, newNoteMonths))
            },
            warn = dirty && valid && (audioStricter || (notesStricter && over != 0)),
            onRevert = {
                sizeText = AudioLimits.formatGb(settings.maxAudioBytes)
                ageText = settings.maxAudioAgeMonths?.toString().orEmpty()
                noteSizeText = AudioLimits.formatMb(settings.maxNoteBytes)
                noteAgeText = settings.maxNoteAgeMonths?.toString().orEmpty()
            },
            onSave = { trySave(leave = false) },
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
        val notesText = when {
            !notesStricter -> null
            confirmNotes == 0 -> stringResource(R.string.notes_limits_text_none)
            else -> pluralStringResource(R.plurals.notes_limits_text, confirmNotes, confirmNotes)
        }
        ConfirmDialog(
            title = stringResource(R.string.audio_limits_title),
            text = listOfNotNull(
                notesText,
                if (audioStricter) stringResource(R.string.audio_limits_text) else null,
                if (audioAgeStricter) stringResource(R.string.audio_limits_copies_text) else null,
            ).joinToString("\n\n"),
            confirm = stringResource(R.string.audio_limits_confirm),
            onConfirm = {
                confirmLimits = false
                save()
                if (leaveAfterSave) onBack()
            },
            onDismiss = {
                confirmLimits = false
                leaveAfterSave = false
            },
        )
    }
    if (askLeave && dirty) {
        val p = LocalPalette.current
        AlertDialog(
            onDismissRequest = { askLeave = false },
            title = { Text(stringResource(R.string.audio_leave_title)) },
            text = { Text(stringResource(if (valid) R.string.audio_leave_text else R.string.audio_leave_invalid)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        askLeave = false
                        trySave(leave = true)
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
                    // A pencil while something is not saved, a check once all is: the state has a shape, not only words.
                    Icon(if (changed) Icons.Edit else Icons.Check, null, tint = if (changed) p.text else p.accentText, modifier = Modifier.size(18.dp))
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

/** The title of one section of the page, Audio or Notes. */
@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Hint(text: String) {
    Text(text, color = LocalPalette.current.muted, style = MaterialTheme.typography.bodySmall)
}

/** How much is kept, and with a size limit a bar that shows how much of it is in use. [limit] names the limit, such as `of 10 GB`. */
@Composable
private fun InUse(bytes: Long?, maxBytes: Long?, limit: String?) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column {
        SectionLabel(stringResource(R.string.audio_in_use))
        SettingGroup {
            Column(Modifier.padding(horizontal = 14.dp, vertical = m.d(12))) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(bytes?.let { AudioLimits.formatSize(LocalContext.current, it) } ?: "\u2026", Modifier.alignByBaseline(), fontWeight = FontWeight.SemiBold)
                    Text(limit ?: stringResource(R.string.audio_no_limit), Modifier.alignByBaseline(), color = p.muted, style = MaterialTheme.typography.bodySmall)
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

/**
 * One limit: its label, a field for any value with its unit, a No limit chip, and a chip for each preset. The No limit
 * chip stands next to the field and goes below it only when both do not fit, such as with a large font. [picked] says
 * whether a preset is the value in the field.
 */
@Composable
private fun LimitField(
    label: String,
    unit: String,
    value: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    error: String?,
    keyboard: KeyboardType,
    picked: (Int) -> Boolean,
    testTag: String,
) {
    Column(Modifier.testTag(testTag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(label, Modifier.padding(bottom = 0.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            LimitBox(value, onChange, unit, enabled, keyboard, Modifier.weight(1f).widthIn(min = FIELD_MIN_WIDTH))
            PresetChip(stringResource(R.string.limit_placeholder), value.isBlank(), enabled, { onChange("") })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AudioLimits.PRESETS.forEach { n -> PresetChip(n.toString(), picked(n), enabled, { onChange(n.toString()) }, Modifier.weight(1f)) }
        }
        // The error line has its place when there is no error, so a wrong value does not push the fields down.
        Text(error ?: " ", color = LocalPalette.current.mark2, style = MaterialTheme.typography.bodySmall)
    }
}

/** The narrowest the field of a limit gets before the No limit chip moves below it. */
private val FIELD_MIN_WIDTH = 168.dp

/** The text field of a limit with its unit inside, after the number. An empty field means no limit and shows no unit. */
@Composable
private fun LimitBox(value: String, onChange: (String) -> Unit, unit: String, enabled: Boolean, keyboard: KeyboardType, modifier: Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val style = MaterialTheme.typography.bodyLarge
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = true,
        textStyle = style.copy(color = p.text),
        cursorBrush = SolidColor(p.accentText),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET)
                    .clip(m.partShape)
                    .border(BorderStroke(1.5.dp, p.border), m.partShape)
                    .alpha(if (enabled) 1f else 0.45f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(stringResource(R.string.limit_placeholder), color = p.muted, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (value.isNotEmpty()) Text(unit, color = p.muted, style = style, maxLines = 1)
            }
        },
    )
}

/**
 * One choice of a limit: a preset or No limit. The picked one is filled and has a check mark, so the choice does not rest
 * on colour alone. The check has its place also when it is hidden, so a tap never changes the size of a chip.
 */
@Composable
private fun PresetChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Box(
        modifier
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = TOUCH_TARGET)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(m.partShape)
            .background(if (selected) p.accent else p.bg)
            .border(BorderStroke(1.dp, if (selected) p.accent else p.border), m.partShape)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Check, null, tint = p.onAccent, modifier = Modifier.size(14.dp).alpha(if (selected) 1f else 0f))
            Text(
                label,
                color = if (selected) p.onAccent else p.text,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
