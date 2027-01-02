package app.glaud.speech

import android.os.Process
import app.glaud.audio.SAMPLE_RATE
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

actual fun sherpaModels(modelsDir: File, threads: Int): SpeechModels = object : SpeechModels {
    private fun path(name: String) = File(modelsDir, name).path

    override fun recognizer() = open(null)
    override fun recognizer(terms: List<String>) = WordList.of(terms, File(path(ModelFiles.TOKENS)))?.let(::open)

    private fun open(list: WordList?) = object : Recognizer {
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
                    modelingUnit = if (list == null) "" else "bpe",
                    bpeVocab = list?.pieces?.path.orEmpty(),
                ),
            ).apply {
                if (list != null) {
                    decodingMethod = "modified_beam_search"
                    maxActivePaths = WordList.PATHS
                    hotwordsScore = WordList.STRENGTH
                }
            },
        )

        override fun recognize(samples: FloatArray): List<Token> {
            val stream = if (list == null) recognizer.createStream() else recognizer.createStream(list.text)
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

/** Android gives model threads the background priority; they inherit it from this thread. */
internal actual fun <T> quietly(work: () -> T): T {
    val usual = Process.getThreadPriority(Process.myTid())
    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
    try {
        return work()
    } finally {
        Process.setThreadPriority(usual)
    }
}
