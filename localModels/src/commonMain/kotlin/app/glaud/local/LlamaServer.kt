package app.glaud.local

import app.glaud.work.Device
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred

/**
 * Runs the llama.cpp server packaged with Glaud. It is a separate program, so if it crashes or runs out of memory, a
 * recording does not notice, and stopping it frees its memory at once. It listens on this device only, and answers
 * nobody without the key made up for each start.
 */
class LlamaServer(private val program: File, private val threads: Int) {
    /** Accelerators reported by `llama-server --list-devices`. */
    data class Hardware(
        val hasHtp: Boolean = false,
        val hasOpenCl: Boolean = false,
        val hasMetal: Boolean = false,
        val maxGpuVramBytes: Long = 0,
    )

    /**
     * Starts the server with the model in [file] loaded. Prefers the fastest accelerator and falls back down the chain
     * to the processor if an accelerator fails, now or halfway through an answer.
     */
    suspend fun open(file: File, model: LocalModel, contextTokens: Int): LanguageModel {
        if (!program.canExecute()) program.setExecutable(true)
        val attempts = attemptsFor(model)
        var (index, running) = startNext(file, model, contextTokens, attempts, from = 0)
        return object : LanguageModel {
            override val contextTokens = contextTokens

            override suspend fun count(text: String): Int = try {
                running.chat.countTokens(text)
            } catch (_: IOException) {
                super.count(text) // [generate] deals with an engine that has died
            }

            override suspend fun generate(prompt: String, maxTokens: Int, onReading: (Float) -> Unit, onText: (String) -> Unit): String {
                while (true) {
                    try {
                        return running.chat.generate(prompt, maxTokens, onReading, onText)
                    } catch (e: IOException) {
                        if (index >= attempts.lastIndex || !running.hasDied()) throw e
                        val next = startNext(file, model, contextTokens, attempts, from = index + 1)
                        index = next.first
                        running = next.second
                    }
                }
            }

            override fun close() = running.stop()
        }
    }

    private fun attemptsFor(model: LocalModel): List<List<String>> = when {
        "--device" in model.arguments -> listOf(emptyList())
        program.name == "libllama-server.so" -> listOf(
            // llama-server enables --fit by default; HTP0 reports 0 MiB free so --fit would silently spill to CPU.
            listOf("--device", "HTP0", "-ngl", "99", "--fit", "off"),
            listOf("--device", "GPUOpenCL", "-ngl", "99", "--fit", "off"),
            listOf("--device", "none"),
        )
        else -> listOf(emptyList(), listOf("--device", "none"))
    }

    private suspend fun startNext(
        file: File,
        model: LocalModel,
        contextTokens: Int,
        attempts: List<List<String>>,
        from: Int,
    ): Pair<Int, Running> {
        var lastError: IOException? = null
        for (i in from..attempts.lastIndex) {
            try {
                return i to start(file, model, contextTokens, attempts[i])
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("The summary model could not start: no device attempts left")
    }

    private class Running(private val process: Process, val chat: ChatServer) {
        /** The connection can break a moment before the process is gone. */
        fun hasDied(): Boolean = process.waitFor(2, TimeUnit.SECONDS)

        fun stop() {
            process.destroyForcibly()
        }
    }

    private suspend fun start(file: File, model: LocalModel, contextTokens: Int, deviceArgs: List<String>): Running {
        val key = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val command = listOf(
            program.path, "--model", file.path, "--ctx-size", "$contextTokens",
            "--host", "127.0.0.1", "--port", "0", // any free port, which it then reports
            "--threads", "$threads", "--prio", "-1", "--parallel", "1", "--no-ui", "--offline",
        ) + model.arguments + deviceArgs
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.environment().apply {
            put("LLAMA_API_KEY", key) // not an argument, because those are visible to other programs
            put("LLAMA_SERVER_ROUTER_PORT", "1") // makes it stop when its input closes, so it never outlives Glaud
            configureEnvironment(this, program)
        }
        val process = builder.start()
        val port = CompletableDeferred<Int>()
        thread(isDaemon = true, name = "glaud-llama") {
            val lines = ArrayDeque<String>()
            try {
                process.inputStream.bufferedReader().forEachLine { line ->
                    lines += line
                    if (lines.size > 30) lines.removeFirst()
                    LISTENING.find(line)?.let { port.complete(it.groupValues[1].toInt()) }
                }
            } catch (_: IOException) {
                // It was stopped.
            }
            port.completeExceptionally(IOException("The summary model could not start: ${reason(lines)}"))
        }
        try {
            val address = "http://127.0.0.1:${port.await()}/v1"
            return Running(process, ChatServer(address, key, model.name, contextTokens, model.request + ("return_progress" to TRUE), limitAnswers = true))
        } catch (e: Throwable) {
            process.destroyForcibly()
            throw e
        }
    }

    private fun reason(lines: List<String>) = (lines.lastOrNull { "error" in it || "failed" in it } ?: lines.lastOrNull() ?: "no reason given").takeLast(300)

    companion object {
        private val LISTENING = Regex("listening on http://(?:127\\.0\\.0\\.1|localhost):(\\d+)")
        private val DEVICE_MEMORY = Regex("\\((\\d+)\\s*MiB\\b")
        private val INSIDE_PROCESSOR = Regex("ggml_vulkan: (\\d+) = .*\\| uma: 1 ")
        private val TRUE = kotlinx.serialization.json.JsonPrimitive(true)

        /** Where each platform keeps it. Android only packages programs that are named like a library. */
        private val PLACES = listOf("libllama-server.so", "llama/llama-server.exe", "llama/llama-server")

        private fun findProgram(device: Device): File? = PLACES.map { File(device.programs, it) }.firstOrNull { it.exists() }

        /** The server that comes with the app. */
        fun packaged(device: Device) = LlamaServer(findProgram(device) ?: error("llama.cpp is missing from this build of Glaud"), device.threads)

        /**
         * Parses `llama-server -v --list-devices` output into accelerator capabilities. A graphics chip inside the processor
         * reports the memory of the whole computer, but is too slow for the large model, so it does not count.
         */
        internal fun parseDevices(output: String): Hardware {
            val fastRpcFailed = "FastRPC capability query failed" in output || "failed to query HTP version" in output
            var hasHtp = false
            var hasOpenCl = false
            var hasMetal = false
            var maxVram = 0L
            val insideProcessor = INSIDE_PROCESSOR.findAll(output).map { "Vulkan${it.groupValues[1]}" }.toSet()
            for (raw in output.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("Available devices")) continue
                val name = line.substringBefore(':').trim()
                val memBytes = DEVICE_MEMORY.find(line)?.groupValues?.get(1)?.toLongOrNull()?.times(1_048_576L) ?: 0L
                when {
                    name.startsWith("HTP") -> if (!fastRpcFailed) hasHtp = true
                    name.contains("OpenCL", ignoreCase = true) -> {
                        hasOpenCl = true
                        if (memBytes > maxVram) maxVram = memBytes
                    }
                    name.startsWith("MTL") || name.startsWith("Metal") -> {
                        hasMetal = true
                        if (memBytes > maxVram) maxVram = memBytes
                    }
                    name in insideProcessor -> {}
                    name.startsWith("Vulkan") || name.startsWith("CUDA") || name.startsWith("ROCm") || name.startsWith("HIP") || name.startsWith("SYCL") -> {
                        if (memBytes > maxVram) maxVram = memBytes
                    }
                }
            }
            return Hardware(hasHtp = hasHtp, hasOpenCl = hasOpenCl, hasMetal = hasMetal, maxGpuVramBytes = maxVram)
        }

        /** What this device can calculate on, or null if the server does not say. Never wait for it where the screen is drawn: the first time takes seconds. */
        fun probeHardware(device: Device): Hardware? {
            val program = findProgram(device) ?: return null
            return try {
                if (!program.canExecute()) program.setExecutable(true)
                val builder = ProcessBuilder(program.path, "-v", "--list-devices").redirectErrorStream(true)
                configureEnvironment(builder.environment(), program)
                val process = builder.start()
                val output = StringBuilder()
                val reader = thread(isDaemon = true, name = "glaud-llama-probe") {
                    try {
                        process.inputStream.bufferedReader().forEachLine { output.appendLine(it) }
                    } catch (_: IOException) {
                        // Stopped on timeout.
                    }
                }
                if (!process.waitFor(20, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    return null
                }
                reader.join(500)
                if (process.exitValue() != 0) return null
                parseDevices(output.toString())
            } catch (_: Throwable) {
                null
            }
        }

        private fun configureEnvironment(env: MutableMap<String, String>, program: File) {
            // To report a crash it would copy itself, and stopping it in the middle of its work counts as one on Android. Such
            // a copy can hang for good, and keeps all of the memory.
            env["GGML_NO_BACKTRACE"] = "1"
            if (program.extension == "exe") {
                // Not every PC has the Visual C++ runtime, but the Java runtime inside Glaud brings it along.
                env["PATH"] = File(System.getProperty("java.home"), "bin").path + File.pathSeparator + env["PATH"].orEmpty()
            } else {
                val parent = program.parent.orEmpty()
                if (program.name == "libllama-server.so") {
                    // System libs must precede /vendor/lib64 so vendor libc++ does not shadow /system/lib64/libc++.so.
                    env["LD_LIBRARY_PATH"] = "$parent:/system/lib64:/vendor/lib64"
                    env["ADSP_LIBRARY_PATH"] = "$parent;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp"
                } else {
                    env["LD_LIBRARY_PATH"] = parent
                }
                env["BERBERIS_GUEST_LD_LIBRARY_PATH"] = parent // the same for a phone build on an emulator
            }
        }
    }
}
