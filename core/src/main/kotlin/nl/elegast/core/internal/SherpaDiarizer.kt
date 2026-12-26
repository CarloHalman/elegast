package nl.elegast.core.internal

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.elegast.core.ModelState

/**
 * Tells speakers apart with sherpa-onnx: a pyannote model finds who speaks when, a voice model groups the stretches by
 * voice. The models are loaded for one call and let go right after, so they never sit next to the speech model. The
 * number of speakers is not asked for: the clustering finds it.
 */
internal class SherpaDiarizer(private val models: SpeakerModels) : Diarizer {
    private val lock = Mutex()

    override suspend fun diarize(samples: FloatArray, sampleRate: Int): List<SpeakerTurn> {
        if (models.state.value !is ModelState.Ready) throw SpeakersUnavailable("The speaker models are not on the phone")
        return lock.withLock {
            withContext(Dispatchers.Default) {
                val config = OfflineSpeakerDiarizationConfig(
                    segmentation = OfflineSpeakerSegmentationModelConfig(
                        pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = models.file(SpeakerModelRegistry.SEGMENTATION).path),
                        numThreads = SpeakerTuning.THREADS,
                    ),
                    embedding = SpeakerEmbeddingExtractorConfig(
                        model = models.file(SpeakerModelRegistry.EMBEDDING).path,
                        numThreads = SpeakerTuning.THREADS,
                    ),
                    clustering = FastClusteringConfig(numClusters = -1, threshold = SpeakerTuning.CLUSTER_THRESHOLD),
                )
                val engine = OfflineSpeakerDiarization(config = config)
                try {
                    check(engine.sampleRate() == sampleRate) { "The speaker model needs ${engine.sampleRate()} Hz audio" }
                    engine.process(samples).map { SpeakerTurn((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.speaker.toString()) }
                } finally {
                    engine.release()
                }
            }
        }
    }
}
