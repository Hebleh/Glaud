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
