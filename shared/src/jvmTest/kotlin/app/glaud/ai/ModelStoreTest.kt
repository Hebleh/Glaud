package app.glaud.ai

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ModelStoreTest {
    private val dir = Files.createTempDirectory("glaud").toFile()
    private val content = Random(1).nextBytes(500_000)
    private val ranges = ArrayList<String?>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/model") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            exchange.sendResponseHeaders(if (range == null) 200 else 206, content.size - from.toLong())
            exchange.responseBody.use { it.write(content, from, content.size - from) }
        }
        start()
    }

    @AfterTest
    fun cleanUp() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun model(sha256: String = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }) =
        ModelPackage("m", "Model", "", listOf(ModelFile("a/m.bin", "http://127.0.0.1:${server.address.port}/model", content.size.toLong(), sha256)))

    @Test
    fun resumesAPartialDownload() = runBlocking {
        val model = model()
        File(dir, "a").mkdirs()
        File(dir, "a/m.bin.part").writeBytes(content.copyOf(200_000))
        val store = ModelStore(dir, listOf(model))
        store.download(model)
        assertEquals(ModelState.Ready, store.states.value["m"])
        assertContentEquals(content, store.file(model).readBytes())
        assertEquals("bytes=200000-", ranges.single())
        assertTrue(ModelStore(dir, listOf(model)).isReady("m"))
        store.delete(model)
        assertEquals(ModelState.Missing, store.states.value["m"])
    }

    @Test
    fun removesSummaryModelsThatWereReplaced() {
        val current = ModelPackage("s", "Summary", "", listOf(ModelFile("summary/new.gguf", "", 9, "")))
        for (name in listOf("gemma/old.litertlm", "summary/old.gguf", "summary/new.gguf.part", "a/m.bin")) File(dir, name).apply { parentFile.mkdirs() }.writeText("x")
        ModelStore(dir, listOf(model(), current))
        assertEquals(setOf("new.gguf.part", "m.bin"), dir.walk().filter { it.isFile }.map { it.name }.toSet())
    }

    @Test
    fun rejectsADamagedDownload() = runBlocking {
        val model = model(sha256 = "0".repeat(64))
        val store = ModelStore(dir, listOf(model))
        store.download(model)
        assertIs<ModelState.Failed>(store.states.value["m"])
        assertTrue(!store.file(model).exists() && !File(dir, "a/m.bin.part").exists())
    }
}
