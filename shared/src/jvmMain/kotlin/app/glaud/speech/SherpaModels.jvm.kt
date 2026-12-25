package app.glaud.speech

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

    override fun recognizer() = object : Recognizer {
        private val recognizer = OfflineRecognizer(
            OfflineRecognizerConfig.builder().setOfflineModelConfig(
                OfflineModelConfig.builder()
                    .setTransducer(
                        OfflineTransducerModelConfig.builder()
                            .setEncoder(path(ModelFiles.ENCODER))
                            .setDecoder(path(ModelFiles.DECODER))
                            .setJoiner(path(ModelFiles.JOINER))
                            .build(),
                    )
                    .setTokens(path(ModelFiles.TOKENS))
                    .setModelType("nemo_transducer")
                    .setNumThreads(threads)
                    .setDebug(false)
                    .build(),
            ).build(),
        )

        override fun recognize(samples: FloatArray): List<Token> {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, SAMPLE_RATE)
                recognizer.decode(stream)
                val result = recognizer.getResult(stream)
                return result.tokens.zip(result.timestamps.toList()) { text, start -> Token(text, start) }
            } finally {
                stream.release()
            }
        }

        override fun close() = recognizer.release()
    }

    override fun speechDetector() = object : SpeechDetector {
        private val vad = Vad(
            VadModelConfig.builder()
                .setSileroVadModelConfig(
                    SileroVadModelConfig.builder().setModel(path(ModelFiles.VAD)).setWindowSize(SpeechChunker.WINDOW).build(),
                )
                .setSampleRate(SAMPLE_RATE)
                .setNumThreads(1)
                .setDebug(false)
                .build(),
        )

        override fun speechProbability(window: FloatArray) = vad.compute(window)
        override fun close() = vad.release()
    }

    private fun embeddingConfig() = SpeakerEmbeddingExtractorConfig.builder()
        .setModel(path(ModelFiles.EMBEDDING))
        .setNumThreads(threads)
        .setDebug(false)
        .build()

    override fun voiceprintReader() = object : VoiceprintReader {
        private val extractor = SpeakerEmbeddingExtractor(embeddingConfig())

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

internal actual fun <T> quietly(work: () -> T): T {
    val thread = Thread.currentThread()
    val usual = thread.priority
    thread.priority = Thread.MIN_PRIORITY
    try {
        return work()
    } finally {
        thread.priority = usual
    }
}
