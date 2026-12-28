package nl.elegast.core

import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import nl.elegast.core.internal.EngineKind
import nl.elegast.core.internal.ModelFiles
import nl.elegast.core.internal.ModelManager
import nl.elegast.core.internal.ModelRegistry
import nl.elegast.core.internal.SettingsStore
import nl.elegast.core.internal.SpeechLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelRegistryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun stop() = scope.cancel()

    @Test
    fun parakeetIsTheFirstModelAndTheDefault() {
        assertEquals(Elegast.DEFAULT_MODEL_ID, ModelRegistry.all.first().id)
        val parakeet = ModelRegistry.find(Elegast.DEFAULT_MODEL_ID)!!
        assertEquals(EngineKind.NEMO_TRANSDUCER, parakeet.engine)
        assertEquals(Elegast.DEFAULT_MODEL_URL, parakeet.url)
        assertTrue("nl" in parakeet.languages && "en" in parakeet.languages)
        assertEquals(5, parakeet.files.size)
    }

    @Test
    fun everyEntryIsCompleteAndHasItsOwnFolderName() {
        assertEquals(ModelRegistry.all.size, ModelRegistry.all.map { it.id }.toSet().size)
        for (spec in ModelRegistry.all) {
            assertTrue(spec.id.matches(Regex("[a-z0-9][a-z0-9.\\-]*")))
            assertTrue(spec.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"))
            assertTrue(spec.description.isNotBlank())
            assertTrue(spec.displayName.isNotBlank() && spec.languages.isNotEmpty() && spec.files.isNotEmpty())
            assertTrue(spec.url.startsWith("https://") && spec.archiveBytes > 0)
            spec.sha256?.let { assertTrue(it.matches(Regex("[0-9a-f]{64}"))) }
        }
    }

    @Test
    fun theCuratedModelsKnowTheirEngineFiles() {
        assertEquals(EngineKind.COHERE_TRANSCRIBE, ModelRegistry.COHERE_NANO.engine)
        assertTrue("nl" in ModelRegistry.COHERE_NANO.languages)
        assertEquals(EngineKind.WHISPER, ModelRegistry.WHISPER_BASE.engine)
        assertEquals(3, ModelRegistry.COHERE_NANO.files.size)
        assertEquals(3, ModelRegistry.WHISPER_BASE.files.size)
    }

    @Test
    fun anUnknownIdFallsBackToTheDefault() {
        assertNull(ModelRegistry.find("nothing"))
        assertEquals(ModelRegistry.PARAKEET_V3, ModelRegistry.orDefault("nothing"))
        assertEquals(ModelRegistry.PARAKEET_V3, ModelRegistry.orDefault(null))
    }

    @Test
    fun onlyTheDefaultAddressIsPinned() {
        val pin = ModelRegistry.pinFor(Elegast.DEFAULT_MODEL_URL)!!
        assertEquals(ModelRegistry.PARAKEET_V3.archiveBytes, pin.bytes)
        assertNull(ModelRegistry.pinFor("https://example.org/other.tar.bz2"))
    }

    // An install made before models had ids

    private fun manager(vararg specs: nl.elegast.core.internal.ModelSpec, active: String = Elegast.DEFAULT_MODEL_ID): ModelManager {
        val dir = File(tmp.root, "no-backup").also { it.mkdirs() }
        val context = object : ContextWrapper(null) {
            override fun getNoBackupFilesDir(): File = dir
        }
        return if (specs.isEmpty()) ModelManager(context, scope, active) else ModelManager(context, scope, active, specs.toList())
    }

    private fun oldInstall() {
        // The folder the app has always used for Parakeet.
        val dir = File(tmp.root, "no-backup/models/parakeet-tdt-0.6b-v3-int8").also { it.mkdirs() }
        ModelFiles.REQUIRED_NAMES.forEach { File(dir, it).writeText("old $it") }
    }

    @Test
    fun anInstallFromBeforeIsFoundWithoutADownload() {
        oldInstall()
        val models = manager()
        val ready = models.state.value
        assertTrue(ready.toString(), ready is ModelState.Ready)
        assertEquals(listOf(Elegast.DEFAULT_MODEL_ID), models.installed())
        assertTrue(models.files.isComplete())
        assertEquals(File(tmp.root, "no-backup/models/parakeet-tdt-0.6b-v3-int8"), models.files.dir)
    }

    @Test
    fun noInstallMeansMissing() {
        val models = manager()
        assertEquals(ModelState.Missing, models.state.value)
        assertTrue(models.installed().isEmpty())
    }

    @Test
    fun anIncompleteInstallIsMissing() {
        oldInstall()
        File(tmp.root, "no-backup/models/parakeet-tdt-0.6b-v3-int8/tokens.txt").delete()
        assertEquals(ModelState.Missing, manager().state.value)
    }

    @Test
    fun anInstallLeftHalfMovedIsPutBack() {
        oldInstall()
        val dir = File(tmp.root, "no-backup/models/parakeet-tdt-0.6b-v3-int8")
        assertTrue(dir.renameTo(File(dir.path + ".old")))
        assertTrue(manager().state.value is ModelState.Ready)
    }

    // Settings from before

    internal class Prefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
        val values = initial.toMutableMap()

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
        override fun getLong(key: String, defValue: Long) = values[key] as Long? ?: defValue
        override fun getInt(key: String, defValue: Int) = values[key] as Int? ?: defValue
        override fun getFloat(key: String, defValue: Float) = defValue
        override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = defValues
        override fun contains(key: String) = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = also { values[key] = value }
            override fun putLong(key: String, value: Long) = also { values[key] = value }
            override fun putInt(key: String, value: Int) = also { values[key] = value }
            override fun putBoolean(key: String, value: Boolean) = also { values[key] = value }
            override fun putFloat(key: String, value: Float) = this
            override fun putStringSet(key: String, values: MutableSet<String>?) = this
            override fun remove(key: String) = also { values.remove(key) }
            override fun clear() = also { values.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }

    @Test
    fun settingsFromBeforeKeepParakeetActiveAndItsAddress() {
        val settings = SettingsStore(Prefs(mapOf("model_url" to "https://example.org/mine.tar.bz2"))).value
        assertEquals(Elegast.DEFAULT_MODEL_ID, settings.activeModelId)
        assertEquals("https://example.org/mine.tar.bz2", settings.modelUrl)
        val fresh = SettingsStore(Prefs()).value
        assertEquals(Elegast.DEFAULT_MODEL_ID, fresh.activeModelId)
        assertEquals(Elegast.DEFAULT_MODEL_URL, fresh.modelUrl)
    }

    @Test
    fun aCustomLinkMustBeHttps() {
        val prefs = Prefs()
        val store = SettingsStore(prefs)
        assertTrue(store.setModelUrl("  https://example.org/mine.tar.bz2 "))
        assertEquals("https://example.org/mine.tar.bz2", store.value.modelUrl)

        val refused = listOf(
            "http://example.org/mine.tar.bz2", "ftp://example.org/m.tar.bz2", "file:///sdcard/m.tar.bz2", "content://docs/m",
            "example.org/m.tar.bz2", "https://", "https:///m.tar.bz2", "https://exa mple.org/m", "javascript:alert(1)",
        )
        for (link in refused) {
            assertFalse(link, store.setModelUrl(link))
            assertEquals(link, "https://example.org/mine.tar.bz2", store.value.modelUrl)
            assertEquals(link, "https://example.org/mine.tar.bz2", prefs.values["model_url"])
        }
        // An empty link puts the address of the model back.
        assertTrue(store.setModelUrl(" "))
        assertEquals(Elegast.DEFAULT_MODEL_URL, store.value.modelUrl)
    }

    @Test
    fun aStoredLinkThatIsNotHttpsIsNotUsed() {
        assertEquals(Elegast.DEFAULT_MODEL_URL, SettingsStore(Prefs(mapOf("model_url" to "http://example.org/m.tar.bz2"))).value.modelUrl)
    }

    @Test
    fun anActiveIdThatIsNoLongerKnownFallsBackToTheDefault() {
        assertEquals(Elegast.DEFAULT_MODEL_ID, SettingsStore(Prefs(mapOf("active_model" to "gone"))).value.activeModelId)
    }

    @Test
    fun theActiveModelIsKeptAndAnUnknownOneIsRefused() {
        val prefs = Prefs(mapOf("model_url" to "https://example.org/mine.tar.bz2"))
        val store = SettingsStore(prefs)
        store.setActiveModel("nothing")
        assertEquals("https://example.org/mine.tar.bz2", store.value.modelUrl)
        store.setActiveModel(Elegast.DEFAULT_MODEL_ID)
        // The typed address belonged to the model before: the model's own address is back.
        assertEquals(Elegast.DEFAULT_MODEL_URL, store.value.modelUrl)
        assertNotNull(prefs.values["active_model"])
        assertNull(prefs.values["model_url"])
    }

    // Speech language

    @Test
    fun theSpeechLanguageIsKeptAndNullIsThePhone() {
        val prefs = Prefs()
        val store = SettingsStore(prefs)
        assertNull(store.value.speechLanguage)
        store.setSpeechLanguage(" NL ")
        assertEquals("nl", store.value.speechLanguage)
        assertEquals("nl", SettingsStore(prefs).value.speechLanguage)
        store.setSpeechLanguage(null)
        assertNull(store.value.speechLanguage)
        assertNull(SettingsStore(prefs).value.speechLanguage)
        assertNull(SettingsStore(Prefs(mapOf("speech_language" to " "))).value.speechLanguage)
    }

    @Test
    fun aModelIsToldTheLanguageThatSuitsItsKind() {
        val cohere = ModelRegistry.COHERE_NANO
        val whisper = ModelRegistry.WHISPER_BASE
        val parakeet = ModelRegistry.PARAKEET_V3
        // Cohere needs a language: the choice, else the phone's, else English.
        assertEquals("nl", SpeechLanguage.forModel(cohere, null, "nl"))
        assertEquals("fr", SpeechLanguage.forModel(cohere, "fr", "nl"))
        assertEquals("en", SpeechLanguage.forModel(cohere, null, "sv"))
        // A choice the model does not read counts as no choice.
        assertEquals("nl", SpeechLanguage.forModel(cohere, "sv", "nl"))
        // Whisper finds the language itself unless one is chosen.
        assertEquals("", SpeechLanguage.forModel(whisper, null, "nl"))
        assertEquals("de", SpeechLanguage.forModel(whisper, "de", "nl"))
        assertEquals("", SpeechLanguage.forModel(whisper, "xx", "nl"))
        // Parakeet is never told anything.
        assertEquals("", SpeechLanguage.forModel(parakeet, "nl", "nl"))
    }

    @Test
    fun onlyTheModelsThatCanBeToldALanguageSayso() {
        assertFalse(EngineKind.NEMO_TRANSDUCER.takesLanguage)
        assertTrue(EngineKind.COHERE_TRANSCRIBE.takesLanguage)
        assertTrue(EngineKind.WHISPER.takesLanguage)
    }
}
