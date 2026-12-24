package app.glaud.store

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

class ModelDownloadTest {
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
        ModelPackage("Model", "", listOf(ModelFile("a/m.bin", "http://127.0.0.1:${server.address.port}/model", content.size.toLong(), sha256)))

    @Test
    fun resumesAPartialDownload() = runBlocking {
        File(dir, "a").mkdirs()
        File(dir, "a/m.bin.part").writeBytes(content.copyOf(200_000))
        val download = ModelDownload(dir, model(), this)
        assertEquals(ModelState.Missing, download.state.value)
        download.download()
        assertEquals(ModelState.Ready, download.state.value)
        assertContentEquals(content, File(dir, "a/m.bin").readBytes())
        assertEquals("bytes=200000-", ranges.single())
        assertTrue(ModelDownload(dir, model(), this).isReady, "still there after a restart")
        download.delete()
        assertEquals(ModelState.Missing, download.state.value)
        assertEquals(0, dir.walk().count { it.isFile })
    }

    @Test
    fun rejectsADamagedDownload() = runBlocking {
        val download = ModelDownload(dir, model(sha256 = "0".repeat(64)), this)
        download.download()
        assertIs<ModelState.Failed>(download.state.value)
        assertEquals(0, dir.walk().count { it.isFile })
    }
}
