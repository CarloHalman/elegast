package nl.elegast.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.res.stringResource
import nl.elegast.app.R
import nl.elegast.core.Tag

/** 83 seconds is 01:23, an hour or more is 1:01:23. */
fun clock(ms: Long): String {
    val total = ms / 1000
    return if (total >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
    }
}

@Composable
fun IconBtn(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.text, enabled: Boolean = true) {
    val m = LocalMetrics.current
    Box(
        modifier
            .size(TOUCH_TARGET)
            .clip(m.partShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** The least size of anything that is tapped, in each direction. */
val TOUCH_TARGET = 48.dp

/**
 * Makes the touch area of the element at least [TOUCH_TARGET] each way, as the screen reader sees it too, while what is
 * drawn after this modifier keeps its own size. Put it before the modifiers that draw.
 */
fun Modifier.touchTarget(): Modifier = minimumInteractiveComponentSize()

/** The bar at the top of a screen: back arrow, title and room for actions on the right. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    val m = LocalMetrics.current
    Row(
        modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = m.d(6)).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconBtn(Icons.ArrowLeft, stringResource(R.string.action_back), onBack) else Box(Modifier.size(8.dp))
        Text(
            title,
            Modifier.weight(1f).padding(start = 4.dp),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
            maxLines = 1,
            overflow = ellipsis,
        )
        actions()
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.border))
}

/** A button filled with the accent colour, or with only an outline when [ghost]. */
@Composable
fun ElegastButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, ghost: Boolean = false, icon: ImageVector? = null) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val fill = if (ghost) Color.Transparent else p.accent
    val content = if (ghost) p.text else p.onAccent
    Row(
        modifier
            .heightIn(min = TOUCH_TARGET)
            .clip(m.partShape)
            .background(fill)
            .then(if (ghost) Modifier.border(BorderStroke(1.5.dp, p.border), m.partShape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = content, modifier = Modifier.size(20.dp))
        Text(text, color = content, fontWeight = FontWeight.Bold, maxLines = 1, overflow = ellipsis)
    }
}

/** The set without [item] when it holds it, else with it. */
fun <T> Set<T>.toggled(item: T): Set<T> = if (item in this) this - item else this + item

/** The list without [item] when it holds it, else with it added at the end. */
fun <T> List<T>.toggled(item: T): List<T> = if (item in this) this - item else this + item

/** Chips that wrap onto more lines, with the same gap in both directions. */
@Composable
fun ChipFlow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** One chip for each tag, checked when its id is in [picked]. [onToggle] gets the id of the tapped tag. */
@Composable
fun TagChips(tags: List<Tag>, picked: Collection<String>, onToggle: (String) -> Unit) {
    ChipFlow {
        tags.forEach { tag -> ElegastChip(tag.label, tag.id in picked, { onToggle(tag.id) }) }
    }
}

/** A small round filter chip with a check mark when [selected]. */
@Composable
fun ElegastChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Row(
        modifier
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })
            .touchTarget()
            .heightIn(min = 36.dp)
            .clip(m.partShape)
            .background(if (selected) p.accent else p.bg)
            .border(BorderStroke(1.dp, if (selected) p.accent else p.border), m.partShape)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The slot of the check is always there, so a tap never changes the width of the chip or rewraps its row.
        Icon(Icons.Check, null, tint = p.onAccent, modifier = Modifier.size(14.dp).alpha(if (selected) 1f else 0f))
        Text(label, color = if (selected) p.onAccent else p.text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = ellipsis)
    }
}

/** A row of choices in one box, one of them marked. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    // The segments are 48 dp high with the pill drawn 3 dp inside, so the box keeps its height and the tap area is full size.
    Row(modifier.fillMaxWidth().clip(m.partShape).background(p.surface).padding(horizontal = 3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { option ->
            val on = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(option) })
                    .touchTarget()
                    .padding(vertical = 3.dp)
                    .heightIn(min = TOUCH_TARGET - 6.dp)
                    .clip(m.partShape)
                    .background(if (on) p.bg else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // The slot of the check is always there, so picking an option does not move its label.
                    Icon(Icons.Check, null, tint = p.accentText, modifier = Modifier.size(14.dp).alpha(if (on) 1f else 0f))
                    Text(label(option), color = if (on) p.text else p.muted, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }
    }
}

/** A box with a hairline border that holds [SettingRow]s. */
@Composable
fun SettingGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column(modifier.fillMaxWidth().clip(m.boxShape).border(BorderStroke(1.dp, p.border), m.boxShape)) { content() }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier.padding(bottom = 6.dp),
        color = LocalPalette.current.muted,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp),
    )
}

@Composable
fun SettingRow(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onClick: (() -> Unit)? = null, last: Boolean = false, trailing: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column {
        Row(
            modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(horizontal = 14.dp, vertical = m.d(12)),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                if (subtitle != null) Text(subtitle, color = p.muted, style = MaterialTheme.typography.bodySmall)
            }
            trailing()
        }
        if (!last) Divider()
    }
}

/** A [SettingRow] with a switch. The whole row is the switch for touch and for a screen reader, so its text is its label. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, enabled: Boolean = true, last: Boolean = false, count: String? = null) {
    val p = LocalPalette.current
    SettingRow(
        title,
        modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange).alpha(if (enabled) 1f else 0.6f),
        subtitle = subtitle,
        last = last,
    ) {
        if (count != null) Text(count, color = p.muted, fontWeight = FontWeight.SemiBold)
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
        )
    }
}

@Composable
fun NavRow(title: String, subtitle: String?, onClick: () -> Unit, last: Boolean = false) {
    SettingRow(title, subtitle = subtitle, onClick = onClick, last = last) {
        Icon(Icons.ChevronRight, null, tint = LocalPalette.current.muted, modifier = Modifier.size(20.dp))
    }
}

/** A text field with a hairline border. */
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
    onDone: (() -> Unit)? = null,
    leading: ImageVector? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = textStyle.copy(color = p.text),
        cursorBrush = SolidColor(p.accentText),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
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
                if (leading != null) Icon(leading, null, tint = p.muted, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, color = p.muted, style = textStyle)
                    inner()
                }
            }
        },
    )
}

/** A question the user must answer before anything is lost. */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = LocalPalette.current.accentText, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = LocalPalette.current.text) } },
    )
}

/** A small muted line of facts about a note, such as its date or length. */
@Composable
fun Meta(text: String) {
    Text(text, color = LocalPalette.current.muted, style = MaterialTheme.typography.bodySmall)
}
