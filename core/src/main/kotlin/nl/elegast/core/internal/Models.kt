package nl.elegast.core.internal

import nl.elegast.core.Elegast

/** Which sherpa-onnx recogniser a model needs. A new kind needs a branch in [SherpaEngine], the compiler enforces it. */
internal enum class EngineKind {
    /** A NeMo transducer: encoder, decoder, joiner and tokens, as in Parakeet. */
    NEMO_TRANSDUCER,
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
)

/**
 * The models the app can use. Adding one is one entry here, for example Cohere Transcribe Nano with a new
 * [EngineKind]: the download, the folder, the list and the active choice need no other change.
 */
internal object ModelRegistry {
    val PARAKEET_V3 = ModelSpec(
        id = Elegast.DEFAULT_MODEL_ID,
        displayName = "Parakeet TDT 0.6B v3",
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

    val all: List<ModelSpec> = listOf(PARAKEET_V3)

    const val DEFAULT_ID = Elegast.DEFAULT_MODEL_ID

    fun find(id: String): ModelSpec? = all.firstOrNull { it.id == id }

    /** The model with this id, or the default one for an id this version does not know. */
    fun orDefault(id: String?): ModelSpec = id?.let(::find) ?: PARAKEET_V3

    /** The known size and hash of the archive at [url], null for any other address. */
    fun pinFor(url: String): ArchivePin? = all.firstOrNull { it.url == url && it.sha256 != null }?.let { ArchivePin(it.archiveBytes, it.sha256!!) }
}
