package app.glaud.local

import app.glaud.Device
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred

/**
 * Runs the llama.cpp server packaged with Glaud. It is a separate program, so if it crashes or runs out of memory, a
 * recording does not notice, and stopping it frees its memory at once. It listens on this device only, and answers
 * nobody without the key made up for each start.
 */
class LlamaServer(private val program: File, private val threads: Int) {
    /**
     * Starts the server with the model in [file] loaded. Prefers the graphics card, and falls back to the processor
     * if the card fails, now or halfway through an answer.
     */
    suspend fun open(file: File, model: LocalModel, contextTokens: Int): LanguageModel {
        if (!program.canExecute()) program.setExecutable(true)
        var running = try {
            start(file, model, contextTokens, useGpu = true)
        } catch (_: IOException) {
            start(file, model, contextTokens, useGpu = false)
        }
        return object : LanguageModel {
            override val contextTokens = contextTokens

            override suspend fun generate(prompt: String, maxTokens: Int, onReading: (Float) -> Unit, onText: (String) -> Unit): String = try {
                running.chat.generate(prompt, maxTokens, onReading, onText)
            } catch (e: IOException) {
                if (!running.useGpu || !running.hasDied()) throw e
                running = start(file, model, contextTokens, useGpu = false)
                running.chat.generate(prompt, maxTokens, onReading, onText)
            }

            override fun close() = running.stop()
        }
    }

    private class Running(private val process: Process, val chat: ChatServer, val useGpu: Boolean) {
        /** The connection can break a moment before the process is gone. */
        fun hasDied(): Boolean = process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)

        fun stop() {
            process.destroyForcibly()
        }
    }

    private suspend fun start(file: File, model: LocalModel, contextTokens: Int, useGpu: Boolean): Running {
        val key = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val command = listOf(
            program.path, "--model", file.path, "--ctx-size", "$contextTokens",
            "--host", "127.0.0.1", "--port", "0", // any free port, which it then reports
            "--threads", "$threads", "--prio", "-1", "--parallel", "1", "--no-ui", "--offline",
        ) + model.arguments + if (useGpu) emptyList() else listOf("--device", "none")
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.environment().apply {
            put("LLAMA_API_KEY", key) // not an argument, because those are visible to other programs
            put("LLAMA_SERVER_ROUTER_PORT", "1") // makes it stop when its input closes, so it never outlives Glaud
            if (program.extension == "exe") {
                // Not every PC has the Visual C++ runtime, but the Java runtime inside Glaud brings it along.
                put("PATH", File(System.getProperty("java.home"), "bin").path + File.pathSeparator + get("PATH").orEmpty())
            } else {
                put("LD_LIBRARY_PATH", program.parent) // Android does not look for libraries next to a program
                put("BERBERIS_GUEST_LD_LIBRARY_PATH", program.parent) // the same for a phone build on an emulator
            }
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
            return Running(process, ChatServer(address, key, model.name, contextTokens, model.request + ("return_progress" to TRUE), limitAnswers = true), useGpu)
        } catch (e: Throwable) {
            process.destroyForcibly()
            throw e
        }
    }

    private fun reason(lines: List<String>) = (lines.lastOrNull { "error" in it || "failed" in it } ?: lines.lastOrNull() ?: "no reason given").takeLast(300)

    companion object {
        private val LISTENING = Regex("listening on http://127\\.0\\.0\\.1:(\\d+)")
        private val TRUE = kotlinx.serialization.json.JsonPrimitive(true)

        /** Where each platform keeps it. Android only packages programs that are named like a library. */
        private val PLACES = listOf("libllama-server.so", "llama/llama-server.exe", "llama/llama-server")

        /** The server that comes with the app. */
        fun packaged(device: Device) = LlamaServer(PLACES.map { File(device.programs, it) }.firstOrNull { it.exists() } ?: error("llama.cpp is missing from this build of Glaud"), if (device.isPhone) device.threads else 2)
    }
}
