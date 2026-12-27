package nl.elegast.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.elegast.app.ui.Accent
import nl.elegast.app.ui.AppFont
import nl.elegast.app.ui.Appearance
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.Density
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LiveTextSize
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.Segmented
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.ThemeMode
import nl.elegast.app.ui.WaveStyle
import androidx.compose.ui.res.stringResource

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
