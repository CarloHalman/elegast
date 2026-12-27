package nl.elegast.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.SettingRow
import nl.elegast.core.Elegast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

/**
 * The language the speech model is told to read: the phone's by default, or one the active model reads. A model that
 * finds the language itself leaves the row disabled and says so. A change counts from the next note.
 */
@Composable
fun LanguageRow(elegast: Elegast, last: Boolean = false) {
    val settings by elegast.settings.collectAsStateWithLifecycle()
    val models by elegast.modelList.collectAsStateWithLifecycle()
    val active = models.firstOrNull { it.active }
    val used = active?.takesLanguage ?: true
    var open by remember { mutableStateOf(false) }
    val chosen = settings.speechLanguage?.takeIf { active == null || it in active.languages }
    val phone = stringResource(R.string.settings_language_phone)
    val context = LocalContext.current
    val value = chosen?.let { languageName(context, it) } ?: phone
    Box {
        SettingRow(
            stringResource(R.string.settings_language),
            Modifier.alpha(if (used) 1f else 0.6f),
            subtitle = if (used) stringResource(R.string.settings_language_sub, value) else stringResource(R.string.settings_language_unused, active?.name.orEmpty()),
            onClick = if (used) ({ open = true }) else null,
            last = last,
        ) {
            Icon(Icons.ChevronRight, null, tint = LocalPalette.current.muted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(260.dp)) {
            val options = listOf<String?>(null) + (active?.languages.orEmpty().sortedBy { languageName(context, it) })
            options.forEach { code ->
                DropdownMenuItem(
                    text = { Text(code?.let { languageName(context, it) } ?: phone, fontWeight = FontWeight.SemiBold) },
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
