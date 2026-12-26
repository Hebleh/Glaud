package app.glaud.local

import app.glaud.store.ModelFile
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A language model for one kind of device, with the settings it was tested with.
 *
 * There is one for each kind of device on purpose, so that nobody has to choose. The README of this module
 * says why these two, how they did against ten others, and how to try the next one.
 */
class LocalModel(
    val name: String,
    val file: ModelFile,
    /** The most it is given at once. Longer recordings are summarized in parts. */
    val maxContextTokens: Int,
    /** Extra fields for every request to llama.cpp. */
    val request: Map<String, JsonElement>,
    /** Extra arguments for the llama.cpp server. */
    val arguments: List<String> = emptyList(),
) {
    /** Just enough for [textTokens], because context costs memory: all of it 0.7 GB more than the least with the 9B. */
    fun contextFor(textTokens: Int): Int = ((textTokens + 4_095) / 4_096 * 4_096).coerceIn(4_096, maxContextTokens)

    companion object {
        private const val HF = "https://huggingface.co"

        /** Low temperatures keep a summary close to what was said. */
        private val REQUEST = mapOf(
            "temperature" to JsonPrimitive(0.3),
            "top_p" to JsonPrimitive(0.9),
            "top_k" to JsonPrimitive(20),
            "min_p" to JsonPrimitive(0),
            "chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) },
        )

        /** Flash attention with Q8 KV cache cuts memory and avoids long-context stalls. */
        private val SERVER_ARGS = listOf("-fa", "on", "-ctk", "q8_0", "-ctv", "q8_0")

        /** Fastest accurate small model across CPU, OpenCL and Hexagon HTP, and highest single-pass score on classes. */
        val phone = LocalModel(
            "Qwen3.5 4B",
            ModelFile(
                "summary/qwen3.5-4b-q4_0.gguf",
                "$HF/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_0.gguf",
                2_583_221_408L, "298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb",
            ),
            maxContextTokens = 24_576, REQUEST, SERVER_ARGS,
        )

        /** Highest 3-run accuracy across classes and meetings, fitting comfortably on 16 GB laptops and Hexagon NPU phones. */
        val computer = LocalModel(
            "Qwen3.5 9B",
            ModelFile(
                "summary/qwen3.5-9b-q4_0.gguf",
                "$HF/unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf",
                5_379_417_312L, "17670346b4260ddcb0173965145155885024f3c9a4a24389a3370751edbcde24",
            ),
            maxContextTokens = 24_576, REQUEST, SERVER_ARGS,
        )

        /** Every current model, the best one first. */
        val all = listOf(computer, phone)

        /** For a computer with [memoryBytes] of memory. The 9B model would not leave enough of 8 GB for anything else. */
        fun forComputer(memoryBytes: Long) = if (memoryBytes > 12_000_000_000) computer else phone

        /** Picks the right model for the device type, RAM, and detected accelerators. */
        fun choose(isPhone: Boolean, memoryBytes: Long, hardware: LlamaServer.Hardware? = null): LocalModel = when {
            isPhone -> if (memoryBytes > 12_000_000_000 && hardware?.hasHtp == true) computer else phone
            hardware == null || hardware.hasMetal -> forComputer(memoryBytes)
            else -> if (memoryBytes > 12_000_000_000 && hardware.maxGpuVramBytes >= 6_000_000_000L) computer else phone
        }
    }
}
