package nl.elegast.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.Appearance
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.NavRow
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.SettingRow
import nl.elegast.app.ui.SwitchRow
import nl.elegast.app.ui.TopBar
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
    val models by elegast.modelList.collectAsStateWithLifecycle()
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
                NavRow(stringResource(R.string.models_title), modelSummary(shownModelState(model, models)), onModel, last = true)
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

/** For example `Version 0.2.0 (7)`. The name carries `-bench` in the bench build. */
fun versionLine(context: Context): String {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        ?: return context.getString(R.string.settings_version_unknown)
    return context.getString(R.string.settings_version, info.versionName, info.longVersionCode.toInt())
}

/** The state the models row shows: the active model's, or a download that runs while the active model is not on the phone. */
internal fun shownModelState(active: ModelState, models: List<ModelInfo>): ModelState =
    if (active is ModelState.Missing || active is ModelState.Failed) models.firstOrNull { it.state.isBusy }?.state ?: active else active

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
