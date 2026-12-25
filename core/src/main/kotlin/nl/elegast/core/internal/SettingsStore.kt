package nl.elegast.core.internal

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.elegast.core.Elegast
import nl.elegast.core.Settings

/** The settings, kept in the app's preferences. A stored -1 means no limit. */
internal class SettingsStore(private val prefs: SharedPreferences) {
    private val mutableState = MutableStateFlow(
        Settings(
            modelUrl = prefs.getString(KEY_MODEL_URL, null) ?: Elegast.DEFAULT_MODEL_URL,
            maxAudioBytes = if (prefs.contains(KEY_MAX_BYTES)) prefs.getLong(KEY_MAX_BYTES, -1).takeIf { it >= 0 } else Elegast.DEFAULT_MAX_AUDIO_BYTES,
            maxAudioAgeMonths = if (prefs.contains(KEY_MAX_MONTHS)) prefs.getInt(KEY_MAX_MONTHS, -1).takeIf { it >= 0 } else Elegast.DEFAULT_MAX_AUDIO_AGE_MONTHS,
            keepNoAudio = prefs.getBoolean(KEY_KEEP_NO_AUDIO, false),
        ),
    )
    val state: StateFlow<Settings> = mutableState
    val value: Settings get() = mutableState.value

    fun setModelUrl(url: String) {
        val clean = url.trim().ifEmpty { Elegast.DEFAULT_MODEL_URL }
        prefs.edit().putString(KEY_MODEL_URL, clean).apply()
        mutableState.value = value.copy(modelUrl = clean)
    }

    fun setAudioLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        val bytes = maxBytes?.coerceAtLeast(0)
        val months = maxAgeMonths?.coerceAtLeast(1)
        prefs.edit().putLong(KEY_MAX_BYTES, bytes ?: -1).putInt(KEY_MAX_MONTHS, months ?: -1).apply()
        mutableState.value = value.copy(maxAudioBytes = bytes, maxAudioAgeMonths = months)
    }

    fun setKeepNoAudio(keepNoAudio: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_NO_AUDIO, keepNoAudio).apply()
        mutableState.value = value.copy(keepNoAudio = keepNoAudio)
    }

    private companion object {
        const val KEY_MODEL_URL = "model_url"
        const val KEY_MAX_BYTES = "max_audio_bytes"
        const val KEY_MAX_MONTHS = "max_audio_age_months"
        const val KEY_KEEP_NO_AUDIO = "keep_no_audio"
    }
}
