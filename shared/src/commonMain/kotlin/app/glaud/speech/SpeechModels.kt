package app.glaud.speech

import app.glaud.audio.SAMPLE_RATE
import java.io.Closeable
import java.io.File

class Word(val text: String, val startMs: Long, val endMs: Long)
class SpeechChunk(val startSample: Long, val samples: FloatArray) {
    val startMs: Long get() = startSample * 1000 / SAMPLE_RATE
    val endMs: Long get() = startMs + samples.size * 1000L / SAMPLE_RATE
}

/** A piece of recognized text with its start time, as the model returns it. */
class Token(val text: String, val startSeconds: Float)

interface Recognizer : Closeable {
    fun recognize(samples: FloatArray): List<Token>
}

interface SpeechDetector : Closeable {
    /** Takes exactly [SpeechChunker.WINDOW] samples at a time, in order. Returns 0 to 1. */
    fun speechProbability(window: FloatArray): Float
}

interface VoiceprintReader : Closeable {
    /** Null when there is too little audio to tell voices apart. */
    fun read(samples: FloatArray): FloatArray?
}

/** Opens the sherpa-onnx models in [modelsDir]. Android and desktop ship slightly different bindings. */
interface SpeechModels {
    fun recognizer(): Recognizer

    /** One that listens for [terms] in particular, and may miss other words because of that. Null if it cannot write any of them. */
    fun recognizer(terms: List<String>): Recognizer? = null
    fun speechDetector(): SpeechDetector
    fun voiceprintReader(): VoiceprintReader
}

expect fun sherpaModels(modelsDir: File, threads: Int): SpeechModels

/** Runs [work] with a low priority, so that it never gets in the way of what the device is used for. */
internal expect fun <T> quietly(work: () -> T): T

internal object ModelFiles {
    const val ENCODER = "parakeet/encoder.int8.onnx"
    const val DECODER = "parakeet/decoder.int8.onnx"
    const val JOINER = "parakeet/joiner.int8.onnx"
    const val TOKENS = "parakeet/tokens.txt"
    const val VAD = "speaker/silero_vad.onnx"
    const val EMBEDDING = "speaker/embedding.onnx"
}
