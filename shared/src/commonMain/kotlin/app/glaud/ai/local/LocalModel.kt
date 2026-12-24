package app.glaud.ai.local

import app.glaud.ai.ModelFile
import app.glaud.ai.ModelPackage
import java.io.File
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A language model for one kind of device, with the settings it was tested with.
 *
 * There is one for each kind of device on purpose, so that nobody has to choose. docs/LOCAL_MODELS.md says why these
 * two, how they did against ten others, and how to try the next one.
 */
class LocalModel(
    val files: ModelPackage,
    /** The most it is given at once. Longer recordings are summarized in parts. */
    val maxContextTokens: Int,
    /** Extra fields for every request to llama.cpp. */
    val request: Map<String, JsonElement>,
    /** Extra arguments for the llama.cpp server. */
    val arguments: List<String> = emptyList(),
) {
    /** Just enough for [textTokens], because context costs memory. */
    fun contextFor(textTokens: Int): Int = ((textTokens + 4_095) / 4_096 * 4_096).coerceIn(4_096, maxContextTokens)

    companion object {
        private const val HF = "https://huggingface.co"

        /** Low temperatures keep a summary close to what was said. */
        private fun request(topP: Double, topK: Int) = mapOf(
            "temperature" to JsonPrimitive(0.3), "top_p" to JsonPrimitive(topP), "top_k" to JsonPrimitive(topK), "min_p" to JsonPrimitive(0),
            "chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) },
        )

        /** Reads a class about five times as fast as the runner-up on a processor, which is all a phone has for now. */
        val phone = LocalModel(
            ModelPackage(
                "gemma-4-e4b", "Gemma 4 E4B", "Writes summaries and answers questions offline.",
                listOf(
                    ModelFile(
                        "summary/gemma-4-e4b-q4.gguf",
                        "$HF/unsloth/gemma-4-E4B-it-qat-GGUF/resolve/8c5a9e4fd5482e2be20fe0bf013b4c262a8f4265/gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf",
                        4_215_695_776, "df0fd4ee07072c607c29a0a1cb4f98918426cca12f45a2776bdd6ee6d09a4de3",
                    ),
                ),
            ),
            maxContextTokens = 24_576, request(topP = 0.95, topK = 40),
        )

        /** A 27B model with weights of -1, 0 and 1, which is how it fits a laptop with 16 GB. Needs 9.7 GB while it works. */
        val computer = LocalModel(
            ModelPackage(
                "ternary-bonsai-27b", "Ternary Bonsai 27B", "Writes summaries and answers questions offline.",
                listOf(
                    ModelFile(
                        "summary/ternary-bonsai-2.5-27b.gguf",
                        "$HF/prism-ml/Ternary-Bonsai-2.5-27B-GGUF/resolve/28a7093cc25bc151cc2b284c5570f12ce343fdcf/Ternary-Bonsai-2.5-27B-Q2_0.gguf",
                        7_673_194_848, "84496171ca79d4d33fb45612a2afd8303ec494baf916281023b7dc9cb3b3b9fa",
                    ),
                ),
            ),
            maxContextTokens = 24_576, request(topP = 0.9, topK = 20),
        )

        /** For a computer with [memoryBytes] of memory. The big model would not leave enough of 8 GB for anything else. */
        fun forComputer(memoryBytes: Long) = if (memoryBytes > 12_000_000_000) computer else phone
    }
}

/** What kind of device this is, when it comes to running models. */
class Device(
    val threads: Int,
    /** The packaged llama.cpp server. */
    val llama: File,
    val localModel: LocalModel,
)
