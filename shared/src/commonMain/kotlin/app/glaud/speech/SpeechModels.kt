package app.glaud.speech

import java.io.Closeable
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
class Word(val text: String, val startMs: Long, val endMs: Long)
class SpeechChunk(val startSample: Long, val samples: FloatArray)

@Serializable
data class Turn(val startMs: Long, val endMs: Long, val speaker: Int)

/** A piece of recognized text with its start time, as the model returns it. */
class Token(val text: String, val startSeconds: Float)

interface Recognizer : Closeable {
    fun recognize(samples: FloatArray): List<Token>
}

interface SpeechDetector : Closeable {
    /** Takes exactly [SpeechChunker.WINDOW] samples at a time, in order. Returns 0 to 1. */
    fun speechProbability(window: FloatArray): Float
}

/** Works out who speaks when within one block of audio. */
interface TurnDetector : Closeable {
    fun turns(samples: FloatArray): List<Turn>
}

interface VoiceprintReader : Closeable {
    /** Null when there is too little audio to tell voices apart. */
    fun read(samples: FloatArray): FloatArray?
}

/** Opens the sherpa-onnx models in [modelsDir]. Android and desktop ship slightly different bindings. */
interface SpeechModels {
    fun recognizer(): Recognizer
    fun speechDetector(): SpeechDetector
    fun turnDetector(): TurnDetector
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
    const val SEGMENTATION = "speaker/segmentation.onnx"
    const val EMBEDDING = "speaker/embedding.onnx"

    const val CLUSTER_THRESHOLD = 0.6f
}
