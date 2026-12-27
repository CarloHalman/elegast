package nl.elegast.core.internal

import android.content.SharedPreferences
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.elegast.core.Elegast
import nl.elegast.core.Settings

/** The settings, kept in the app's preferences. A stored -1 means no limit. */
internal class SettingsStore(private val prefs: SharedPreferences) {
    private val storedActive = ModelRegistry.orDefault(prefs.getString(KEY_ACTIVE_MODEL, null)).id

    private val mutableState = MutableStateFlow(
        Settings(
            modelUrl = prefs.getString(KEY_MODEL_URL, null)?.takeIf { isHttps(it) } ?: ModelRegistry.orDefault(storedActive).url,
            activeModelId = storedActive,
            maxAudioBytes = if (prefs.contains(KEY_MAX_BYTES)) prefs.getLong(KEY_MAX_BYTES, -1).takeIf { it >= 0 } else Elegast.DEFAULT_MAX_AUDIO_BYTES,
            maxAudioAgeMonths = if (prefs.contains(KEY_MAX_MONTHS)) prefs.getInt(KEY_MAX_MONTHS, -1).takeIf { it >= 0 } else Elegast.DEFAULT_MAX_AUDIO_AGE_MONTHS,
            keepNoAudio = prefs.getBoolean(KEY_KEEP_NO_AUDIO, false),
            liveWords = prefs.getBoolean(KEY_LIVE_WORDS, true),
            speechLanguage = prefs.getString(KEY_SPEECH_LANGUAGE, null)?.takeIf { it.isNotBlank() },
            maxNoteBytes = prefs.getLong(KEY_MAX_NOTE_BYTES, -1).takeIf { it >= 0 },
            maxNoteAgeMonths = prefs.getInt(KEY_MAX_NOTE_MONTHS, -1).takeIf { it >= 1 },
        ),
    )
    val state: StateFlow<Settings> = mutableState
    val value: Settings get() = mutableState.value

    /**
     * An empty address means the address of the active model. Any other address must be an https link: anything else is
     * refused, with false and nothing changed, as a plain link can be changed on its way and the model it gives is run.
     */
    fun setModelUrl(url: String): Boolean {
        val clean = url.trim().ifEmpty { ModelRegistry.orDefault(value.activeModelId).url }
        if (!isHttps(clean)) return false
        prefs.edit().putString(KEY_MODEL_URL, clean).apply()
        mutableState.value = value.copy(modelUrl = clean)
        return true
    }

    /** Makes [id] the active model. Its own address replaces a typed one, which belonged to the model before. */
    fun setActiveModel(id: String) {
        val spec = ModelRegistry.find(id) ?: return
        prefs.edit().putString(KEY_ACTIVE_MODEL, spec.id).remove(KEY_MODEL_URL).apply()
        mutableState.value = value.copy(activeModelId = spec.id, modelUrl = spec.url)
    }

    fun setAudioLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        val bytes = maxBytes?.coerceAtLeast(0)
        val months = maxAgeMonths?.coerceAtLeast(1)
        prefs.edit().putLong(KEY_MAX_BYTES, bytes ?: -1).putInt(KEY_MAX_MONTHS, months ?: -1).apply()
        mutableState.value = value.copy(maxAudioBytes = bytes, maxAudioAgeMonths = months)
    }

    /** Both are off unless set: a missing value means no limit, as deleting notes is only ever the user's choice. */
    fun setNoteLimits(maxBytes: Long?, maxAgeMonths: Int?) {
        val bytes = maxBytes?.coerceAtLeast(0)
        val months = maxAgeMonths?.coerceAtLeast(1)
        prefs.edit().putLong(KEY_MAX_NOTE_BYTES, bytes ?: -1).putInt(KEY_MAX_NOTE_MONTHS, months ?: -1).apply()
        mutableState.value = value.copy(maxNoteBytes = bytes, maxNoteAgeMonths = months)
    }

    fun setKeepNoAudio(keepNoAudio: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_NO_AUDIO, keepNoAudio).apply()
        mutableState.value = value.copy(keepNoAudio = keepNoAudio)
    }

    fun setLiveWords(on: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_WORDS, on).apply()
        mutableState.value = value.copy(liveWords = on)
    }

    /** A blank code or null means the phone's language. */
    fun setSpeechLanguage(code: String?) {
        val clean = code?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        prefs.edit().apply { if (clean == null) remove(KEY_SPEECH_LANGUAGE) else putString(KEY_SPEECH_LANGUAGE, clean) }.apply()
        mutableState.value = value.copy(speechLanguage = clean)
    }

    private companion object {
        fun isHttps(link: String): Boolean = try {
            URI(link.trim()).let { it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrEmpty() }
        } catch (e: URISyntaxException) {
            false
        }

        const val KEY_MODEL_URL = "model_url"
        const val KEY_ACTIVE_MODEL = "active_model"
        const val KEY_MAX_BYTES = "max_audio_bytes"
        const val KEY_MAX_MONTHS = "max_audio_age_months"
        const val KEY_KEEP_NO_AUDIO = "keep_no_audio"
        const val KEY_LIVE_WORDS = "live_words"
        const val KEY_SPEECH_LANGUAGE = "speech_language"
        const val KEY_MAX_NOTE_BYTES = "max_note_bytes"
        const val KEY_MAX_NOTE_MONTHS = "max_note_age_months"
    }
}
