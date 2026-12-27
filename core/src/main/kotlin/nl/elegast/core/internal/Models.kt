package nl.elegast.core.internal

import nl.elegast.core.Elegast

/** Which sherpa-onnx recogniser a model needs. A new kind needs a branch in [SherpaEngine], the compiler enforces it. */
internal enum class EngineKind(
    /** True when the model can be told the language it reads, so the speech language setting matters for it. */
    val takesLanguage: Boolean,
) {
    /** A NeMo transducer: encoder, decoder, joiner and tokens, as in Parakeet. It finds the language itself. */
    NEMO_TRANSDUCER(false),

    /** Cohere Transcribe: an encoder and a decoder, read in one language that is given with every piece. */
    COHERE_TRANSCRIBE(true),

    /** Whisper: an encoder and a decoder, the language found by the model itself unless one is given. */
    WHISPER(true),
}

/** Which language the speech model is told to read, from the speech language setting and the phone's language. */
internal object SpeechLanguage {
    /**
     * The language code to give the recogniser of [spec], or an empty string when the model should find it itself.
     * [chosen] is the setting (null means the phone's language) and [phone] the language code of the phone. A choice the
     * model does not read is ignored, as if none was made. A model that needs a language up front (Cohere) falls back to
     * English; Whisper, which finds the language itself, only gets one when the user chose it.
     */
    fun forModel(spec: ModelSpec, chosen: String?, phone: String): String {
        if (!spec.engine.takesLanguage) return ""
        chosen?.takeIf { it in spec.languages }?.let { return it }
        return when (spec.engine) {
            EngineKind.COHERE_TRANSCRIBE -> phone.takeIf { it in spec.languages } ?: "en"
            else -> ""
        }
    }
}

/**
 * Everything the app needs to know about one model before it is on the phone. The [id] is also the name of the model's
 * own folder, so installed models never share files.
 */
internal class ModelSpec(
    val id: String,
    val displayName: String,
    /** Language codes the model reads. */
    val languages: List<String>,
    /** The address of the default archive (tar.bz2). */
    val url: String,
    /** The size of that archive in bytes, known for the pinned ones. */
    val archiveBytes: Long,
    /** The SHA-256 of that archive, checked before it is unpacked. Null for an archive that is not pinned. */
    val sha256: String?,
    /** The names of the files taken out of the archive and kept, the only ones the recogniser needs. */
    val files: Set<String>,
    val engine: EngineKind,
    /** One line for the "Get another model" page. */
    val description: String = "",
)

/**
 * The models the app can use. Adding one is one entry here, with a new [EngineKind] when the model needs a new kind of
 * recogniser: the download, the folder, the lists and the active choice need no other change.
 */
internal object ModelRegistry {
    private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

    val PARAKEET_V3 = ModelSpec(
        id = Elegast.DEFAULT_MODEL_ID,
        displayName = "Parakeet TDT 0.6B v3",
        description = "The default. Fast and accurate in 25 European languages, Dutch and English included.",
        languages = listOf(
            "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it",
            "lv", "lt", "mt", "pl", "pt", "ro", "sk", "sl", "es", "sv", "ru", "uk",
        ),
        url = Elegast.DEFAULT_MODEL_URL,
        archiveBytes = 488_140_948,
        sha256 = "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d",
        files = setOf("encoder.int8.onnx", "encoder.int8.weights", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
        engine = EngineKind.NEMO_TRANSDUCER,
    )

    val COHERE_NANO = ModelSpec(
        id = "cohere-transcribe-2.0-nano-int8",
        displayName = "Cohere Transcribe 2.0 Nano",
        description = "Small and accurate in 14 languages, Dutch and English included. Reads the language set under Language in Settings.",
        languages = listOf("en", "fr", "de", "it", "es", "pt", "el", "nl", "pl", "zh", "ja", "ko", "vi", "ar"),
        url = "$RELEASES/sherpa-onnx-cohere-transcribe-2.0-nano-int8.tar.bz2",
        archiveBytes = 515_904_224,
        sha256 = "9ebcb7a6e2717f685111d515e39e872bc54e9c2bd45c2b16a52e8b619b9cafb3",
        files = setOf("cohere-encoder.int8.onnx", "cohere-decoder.int8.onnx", "tokens.txt"),
        engine = EngineKind.COHERE_TRANSCRIBE,
    )

    val WHISPER_BASE = ModelSpec(
        id = "whisper-base-int8",
        displayName = "Whisper base",
        description = "A small, quick model for about 100 languages. Less accurate than the others.",
        languages = listOf("en", "nl", "de", "fr", "es", "it", "pt", "pl", "ru", "uk", "cs", "sv", "da", "fi", "el", "hu", "ro", "bg", "hr", "sk", "sl", "tr", "ar", "zh", "ja", "ko", "vi", "hi"),
        url = "$RELEASES/sherpa-onnx-whisper-base.tar.bz2",
        archiveBytes = 207_557_382,
        sha256 = "911b2083efd7c0dca2ac3b358b75222660dc09fb716d64fbfc417ba6c99ff3de",
        files = setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt"),
        engine = EngineKind.WHISPER,
    )

    /** The models the app offers, in the order of the "Get another model" page. One entry each. */
    val all: List<ModelSpec> = listOf(PARAKEET_V3, COHERE_NANO, WHISPER_BASE)

    const val DEFAULT_ID = Elegast.DEFAULT_MODEL_ID

    fun find(id: String): ModelSpec? = all.firstOrNull { it.id == id }

    /** The model with this id, or the default one for an id this version does not know. */
    fun orDefault(id: String?): ModelSpec = id?.let(::find) ?: PARAKEET_V3

    /** The known size and hash of the archive at [url] among [models], null for any other address. */
    fun pinFor(url: String, models: List<ModelSpec> = all): ArchivePin? =
        models.firstOrNull { it.url == url && it.sha256 != null }?.let { ArchivePin(it.archiveBytes, it.sha256!!) }
}

/** One file of the speaker models: fetched from [url], checked against its size and SHA-256, kept as [fileName]. */
internal class SpeakerFileSpec(
    val fileName: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    /** The name of the file to take out of the archive at [url] (tar.bz2), or null when [url] is the file itself. */
    val inArchive: String? = null,
)

/**
 * The two models meeting mode needs: one cuts the audio at speaker changes, the other tells voices apart. They are
 * fetched once, at the first meeting, from the sherpa-onnx releases and kept in one folder. A better pair is a change
 * of these two entries.
 */
internal object SpeakerModelRegistry {
    private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

    /** The pyannote segmentation model 3.0 (int8), 1.5 MB inside a 7 MB archive. */
    val SEGMENTATION = SpeakerFileSpec(
        fileName = "segmentation.int8.onnx",
        url = "$RELEASES/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2",
        bytes = 6_958_444,
        sha256 = "24615ee884c897d9d2ba09bb4d30da6bb1b15e685065962db5b02e76e4996488",
        inArchive = "model.int8.onnx",
    )

    /** The WeSpeaker ResNet34 voice embedding trained on VoxCeleb, 26.5 MB. */
    val EMBEDDING = SpeakerFileSpec(
        fileName = "embedding.onnx",
        url = "$RELEASES/speaker-recongition-models/wespeaker_en_voxceleb_resnet34.onnx",
        bytes = 26_534_404,
        sha256 = "6928c40c3b5c695352998c261cb6f2250c4e52a991e324c0f63c2e10fe7c31f8",
    )

    val all: List<SpeakerFileSpec> = listOf(SEGMENTATION, EMBEDDING)

    val totalBytes: Long get() = all.sumOf { it.bytes }
}
