package app.glaud.ai

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CancellationException

interface LanguageModel : Closeable {
    /** Answers one prompt. [onText] receives the answer so far as it is written. */
    suspend fun generate(prompt: String, maxTokens: Int, onText: (String) -> Unit = {}): String
}

/** Runs a `.litertlm` model on the GPU, or on the CPU where the GPU does not work. */
class LiteRtModel private constructor(private val engine: Engine) : LanguageModel {
    override suspend fun generate(prompt: String, maxTokens: Int, onText: (String) -> Unit): String {
        val config = ConversationConfig(
            samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3),
            maxOutputToken = maxTokens,
            thinkingConfig = ThinkingConfig(enableThinking = false),
        )
        val answer = StringBuilder()
        engine.createConversation(config).use { conversation ->
            try {
                conversation.sendMessageStream(prompt).collect {
                    answer.append(it)
                    onText(answer.toString())
                }
            } catch (e: CancellationException) {
                conversation.cancelProcess()
                throw e
            }
        }
        return answer.toString().trim()
    }

    override fun close() = engine.close()

    companion object {
        @Volatile private var gpuUnavailable = false

        /**
         * A broken GPU driver can take down the whole app instead of raising an error. The marker file is left
         * behind when that happens, and every later start goes straight to the CPU.
         */
        fun open(model: File, contextTokens: Int, cpuThreads: Int, allowGpu: Boolean = true): LiteRtModel {
            Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
            val cache = File(model.parentFile, "cache").apply { mkdirs() }
            val gpuMarker = File(cache, "${model.name}.gpu-failed")
            if (allowGpu && !gpuUnavailable && !gpuMarker.exists()) {
                gpuMarker.createNewFile()
                try {
                    return start(model, Backend.GPU(), contextTokens, cache)
                } catch (_: Exception) {
                    gpuUnavailable = true // an ordinary failure, such as too little graphics memory: try again next launch
                } finally {
                    gpuMarker.delete()
                }
            }
            return start(model, Backend.CPU(threadCount = cpuThreads), contextTokens, cache)
        }

        private fun start(model: File, backend: Backend, contextTokens: Int, cache: File): LiteRtModel {
            val engine = Engine(EngineConfig(model.path, backend, maxNumTokens = contextTokens, cacheDir = cache.path))
            try {
                engine.initialize()
            } catch (e: Exception) {
                engine.close()
                throw e
            }
            return LiteRtModel(engine)
        }
    }
}
