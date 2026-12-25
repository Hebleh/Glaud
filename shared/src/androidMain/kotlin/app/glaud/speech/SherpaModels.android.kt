package app.glaud.speech

import android.os.Process
import app.glaud.audio.SAMPLE_RATE
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

actual fun sherpaModels(modelsDir: File, threads: Int): SpeechModels = object : SpeechModels {
    private fun path(name: String) = File(modelsDir, name).path

    override fun recognizer() = object : Recognizer {
        private val recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = path(ModelFiles.ENCODER),
                        decoder = path(ModelFiles.DECODER),
                        joiner = path(ModelFiles.JOINER),
                    ),
                    tokens = path(ModelFiles.TOKENS),
                    modelType = "nemo_transducer",
                    numThreads = threads,
                ),
            ),
        )

        override fun recognize(samples: FloatArray): List<Token> {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, SAMPLE_RATE)
                recognizer.decode(stream)
                val result = recognizer.getResult(stream)
                return result.tokens.zip(result.timestamps.asIterable()) { text, start -> Token(text, start) }
            } finally {
                stream.release()
            }
        }

        override fun close() = recognizer.release()
    }

    override fun speechDetector() = object : SpeechDetector {
        private val vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(model = path(ModelFiles.VAD), windowSize = SpeechChunker.WINDOW),
                sampleRate = SAMPLE_RATE,
                numThreads = 1,
            ),
        )

        override fun speechProbability(window: FloatArray) = vad.compute(window)
        override fun close() = vad.release()
    }

    private fun embeddingConfig() =
        SpeakerEmbeddingExtractorConfig(model = path(ModelFiles.EMBEDDING), numThreads = threads)

    override fun turnDetector() = object : TurnDetector {
        private val diarizer = OfflineSpeakerDiarization(
            config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(path(ModelFiles.SEGMENTATION)),
                    numThreads = threads,
                ),
                embedding = embeddingConfig(),
                clustering = FastClusteringConfig(numClusters = -1, threshold = ModelFiles.CLUSTER_THRESHOLD),
            ),
        )

        override fun turns(samples: FloatArray) = diarizer.process(samples).map {
            Turn((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.speaker)
        }

        override fun close() = diarizer.release()
    }

    override fun voiceprintReader() = object : VoiceprintReader {
        private val extractor = SpeakerEmbeddingExtractor(config = embeddingConfig())

        override fun read(samples: FloatArray): FloatArray? {
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(samples, SAMPLE_RATE)
                stream.inputFinished()
                return if (extractor.isReady(stream)) extractor.compute(stream) else null
            } finally {
                stream.release()
            }
        }

        override fun close() = extractor.release()
    }
}

/** Android then gives it only what other apps leave over. The threads that a model starts inherit this. */
internal actual fun <T> quietly(work: () -> T): T {
    val usual = Process.getThreadPriority(Process.myTid())
    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
    try {
        return work()
    } finally {
        Process.setThreadPriority(usual)
    }
}
