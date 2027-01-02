package app.glaud.local

import app.glaud.store.ModelFile
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

internal val packagedLlama = File(System.getProperty("glaud.llama"), if (System.getProperty("os.name").startsWith("Windows")) "llama-server.exe" else "llama-server")
private val toy = File(System.getProperty("glaud.testModel"))
private val model = LocalModel("Toy", ModelFile("toy.gguf", "", 0, ""), maxContextTokens = 2_048, request = emptyMap())

private fun enginesRunning(): List<ProcessHandle> = ProcessHandle.current().children().filter { "llama-server" in it.info().command().orElse("") }.toList()

/** The packaged llama.cpp itself, with a model of 1 MB that only writes nonsense. */
class LlamaServerTest {
    private suspend fun open() = LlamaServer(packagedLlama, threads = 2).open(toy, model, contextTokens = 2_048)

    @AfterTest
    fun stopLeftovers() = enginesRunning().forEach { it.destroyForcibly() }

    @Test
    fun answersAndStops() = runBlocking {
        val reading = ArrayList<Float>()
        var written = ""
        open().use { llm ->
            val answer = llm.generate("Once upon a time there was a little girl who lived in a house.", 20, { reading += it }) { written = it }
            assertTrue(answer.isNotBlank())
            assertEquals(answer, written.trim())
            assertEquals(1f, reading.last(), 0.2f)
            assertEquals(1, enginesRunning().size)
        }
        enginesRunning().forEach { assertTrue(it.onExit().get(5, TimeUnit.SECONDS) != null) }
    }

    @Test
    fun countsTokensItself() = runBlocking {
        open().use { llm ->
            val once = llm.count("Once upon a time")
            assertTrue(once in 3..12, "$once tokens")
            assertTrue(llm.count("Once upon a time. ".repeat(20)) > once * 10)
            enginesRunning().single().run { destroyForcibly(); onExit().get(5, TimeUnit.SECONDS) }
            assertEquals(Summarizer.estimateTokens("Once upon a time"), llm.count("Once upon a time"))
        }
    }

    @Test
    fun stopsAtOnceWhenARecordingStarts() = runBlocking {
        val llm = open()
        val writing = CompletableDeferred<Unit>()
        val answer = async(Dispatchers.Default) { llm.use { it.generate("Tell a very long story.", 100_000) { writing.complete(Unit) } } }
        writing.await()
        val engine = enginesRunning().single()
        withTimeout(2_000) { answer.cancel(); runCatching { answer.await() } }
        engine.onExit().get(2, TimeUnit.SECONDS)
        Unit
    }

    @Test
    fun startsAgainWithoutTheGraphicsCardAfterACrash() = runBlocking {
        open().use { llm ->
            enginesRunning().single().destroyForcibly()
            assertTrue(llm.generate("Once upon a time", 10).isNotBlank())
            assertTrue("none" in enginesRunning().single().info().arguments().map { it.toList() }.orElse(listOf("none")))
        }
    }

    @Test
    fun parsesDeviceListOutput() {
        val pc = LlamaServer.parseDevices(
            """
            Available devices:
              Vulkan0: NVIDIA GeForce RTX 3080 Ti (12084 MiB, 11316 MiB free)
              Vulkan1: NVIDIA GeForce RTX 3090 (24540 MiB, 23771 MiB free)
            """.trimIndent(),
        )
        assertEquals(LlamaServer.Hardware(maxGpuVramBytes = 24_540L * 1_048_576L), pc)

        val laptop = LlamaServer.parseDevices(
            """
            0.00.179.452 D ggml_vulkan: Found 1 Vulkan devices:
            0.00.181.620 D ggml_vulkan: 0 = Intel(R) Iris(R) Xe Graphics (Intel Corporation) | uma: 1 | rebar: 1 | fp16: 1 | warp size: 32
            Available devices:
              Vulkan0: Intel(R) Iris(R) Xe Graphics (16224 MiB, 15411 MiB free)
            """.trimIndent(),
        )
        assertEquals(LlamaServer.Hardware(), laptop, "a chip inside the processor is not a graphics card")

        val phone = LlamaServer.parseDevices(
            """
            Available devices:
              GPUOpenCL: QUALCOMM Adreno(TM) 840 (7569 MiB, 6545 MiB free)
              HTP0: Hexagon NPU
            """.trimIndent(),
        )
        assertEquals(LlamaServer.Hardware(hasHtp = true, hasOpenCl = true, maxGpuVramBytes = 7_569L * 1_048_576L), phone)

        val mac = LlamaServer.parseDevices("Available devices:\n  MTL0: Apple M3 (10922 MiB, 10922 MiB free)")
        assertEquals(LlamaServer.Hardware(hasMetal = true, maxGpuVramBytes = 10_922L * 1_048_576L), mac)

        val blockedHtp = LlamaServer.parseDevices(
            """
            0.00.039.120 E ggml-hex: FastRPC capability query failed (err 114)
            0.00.039.153 E ggml-hex: failed to query HTP version (err 114) defaulting to v73
            Available devices:
              GPUOpenCL: QUALCOMM Adreno(TM) 840 (7569 MiB, 6545 MiB free)
              HTP0: Hexagon (0 MiB, 0 MiB free)
            """.trimIndent(),
        )
        assertEquals(LlamaServer.Hardware(hasHtp = false, hasOpenCl = true, maxGpuVramBytes = 7_569L * 1_048_576L), blockedHtp)
    }

    @Test
    fun saysWhyItCannotStart() = runBlocking<Unit> {
        val broken = File.createTempFile("broken", ".gguf").apply { writeText("not a model") }
        try {
            val error = assertFailsWith<java.io.IOException> { LlamaServer(packagedLlama, threads = 2).open(broken, model, 2_048) }
            assertTrue("could not start" in error.message.orEmpty(), error.message)
        } finally {
            broken.delete()
        }
    }

    @Test
    fun neverOutlivesGlaud() {
        val command = listOf(
            File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"),
            "-Dglaud.llama=${packagedLlama.parent}", "-Dglaud.testModel=$toy", "app.glaud.local.LlamaServerTestKt",
        )
        val app = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val engine = ProcessHandle.of(app.inputStream.bufferedReader().readLine().toLong())
        assertTrue(app.waitFor(10, TimeUnit.SECONDS))
        engine.ifPresent { it.onExit().get(10, TimeUnit.SECONDS) }
    }
}

/** Starts the engine like Glaud does, then dies without cleaning up. */
fun main() {
    runBlocking { LlamaServer(packagedLlama, threads = 2).open(toy, model, 2_048) }
    println(enginesRunning().single().pid())
    System.out.flush()
    Runtime.getRuntime().halt(1)
}
