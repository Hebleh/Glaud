package app.glaud.local

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** What different servers answer, played by a small one on this computer. */
class ChatServerTest {
    private val requests = CopyOnWriteArrayList<String>()
    private var replies: (String) -> Pair<Int, String> = { 404 to "" }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange -> exchange.use(::answer) }
        start()
    }
    private val address = "http://127.0.0.1:${server.address.port}/v1"

    @AfterTest
    fun stop() = server.stop(0)

    private fun answer(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes().decodeToString()
        requests += "${exchange.requestMethod} ${exchange.requestURI.path} ${exchange.requestHeaders.getFirst("Authorization").orEmpty()} $body"
        val (code, text) = replies(exchange.requestURI.path)
        val bytes = text.encodeToByteArray()
        exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
    }

    private fun stream(vararg pieces: String, promptTokens: Int = 0) = 200 to pieces.joinToString("") { "data: {\"choices\":[{\"delta\":{\"content\":\"$it\"}}]}\n\n" } +
        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":$promptTokens}}\n\ndata: [DONE]\n\n"

    private fun ask(prompt: String = "Hi", key: String = "") = runBlocking { ChatServer(address, key, "big", 8_000).generate(prompt, 100) }

    @Test
    fun putsAStreamedAnswerTogether() {
        replies = { stream("Hello", " there") }
        assertEquals("Hello there", ask(key = "secret"))
        assertTrue(requests.single().startsWith("POST /v1/chat/completions Bearer secret"))
        assertTrue("\"model\":\"big\"" in requests.single() && "max_tokens" !in requests.single(), requests.single())
    }

    @Test
    fun leavesOutWhatTheModelThought() {
        replies = { stream("<think>Hmm.", " Let me see.", "</think>\\n\\n", "Forty-two") }
        assertEquals("Forty-two", ask())
        replies = { stream("<think>Still thinking about this") }
        assertTrue("while thinking" in assertFailsWith<IOException> { ask() }.message!!)
    }

    @Test
    fun saysWhatWentWrong() {
        replies = { 400 to "{\"error\":{\"message\":\"the model is on fire\"}}" }
        assertTrue("the model is on fire" in assertFailsWith<IOException> { ask() }.message!!)
        replies = { 401 to "" }
        assertTrue("key" in assertFailsWith<IOException> { ask() }.message!!)
        replies = { 200 to "data: {\"error\":\"out of memory\"}\n\n" } // some only find out halfway
        assertTrue("out of memory" in assertFailsWith<IOException> { ask() }.message!!)
        replies = { stream() }
        assertTrue("no answer" in assertFailsWith<IOException> { ask() }.message!!)
    }

    @Test
    fun noticesWhenTheServerOnlyReadPartOfTheText() {
        replies = { stream("A summary", promptTokens = 4_096) }
        assertTrue("only read part" in assertFailsWith<IOException> { ask("word ".repeat(20_000)) }.message!!)
        assertEquals("A summary", ask("word ".repeat(4_000)))
    }

    @Test
    fun loadsAModelInLmStudioWithEnoughContextAndUnloadsIt() {
        replies = { path ->
            when (path) {
                "/api/v1/models" -> 200 to "{\"models\":[{\"key\":\"big\",\"loaded_instances\":[]}]}"
                "/api/v1/models/load" -> 200 to "{\"instance_id\":\"big:2\"}"
                "/v1/chat/completions" -> stream("Done")
                else -> 200 to "{}"
            }
        }
        OwnServers.open(OwnServer(address, "big", contextTokens = 20_000)).use { model ->
            assertEquals(20_000, model.contextTokens)
            assertEquals("Done", runBlocking { model.generate("Hi", 100) })
        }
        for (i in 1..50) if (requests.size < 4) Thread.sleep(20)
        assertTrue("\"context_length\":20000" in requests[1], requests[1])
        assertTrue("\"model\":\"big:2\"" in requests[2], requests[2])
        assertTrue(requests[3].startsWith("POST /api/v1/models/unload") && "big:2" in requests[3], requests[3])
    }

    @Test
    fun leavesAModelAloneThatLmStudioAlreadyHasLoaded() {
        replies = { path -> if (path == "/api/v1/models") 200 to "{\"models\":[{\"key\":\"big\",\"loaded_instances\":[{\"id\":\"big\",\"config\":{\"context_length\":9000}}]}]}" else 404 to "" }
        OwnServers.open(OwnServer(address, "big")).use { assertEquals(9_000, it.contextTokens) }
        assertEquals(1, requests.size)
    }

    @Test
    fun worksWithServersThatOnlyKnowTheOpenAiApi() {
        replies = { path -> if (path == "/v1/models") 200 to "{\"data\":[{\"id\":\"big\"},{\"id\":\"text-embedding-small\"}]}" else 404 to "" }
        assertEquals(listOf("big"), OwnServers.modelsAt("127.0.0.1:${server.address.port}", "").map { it.model })
        OwnServers.open(OwnServer(address, "big")).use { assertEquals(32_000, it.contextTokens) }
        server.stop(0)
        assertTrue("cannot be reached" in assertFailsWith<IOException> { OwnServers.open(OwnServer(address, "big")) }.message!!)
    }

    @Test
    fun completesAddressesAndKeepsTranscriptsOffTheOpenInternet() {
        assertEquals("http://127.0.0.1:1234/v1", OwnServers.complete("127.0.0.1:1234"))
        assertEquals("http://my-pc:1234/v1", OwnServers.complete(" my-pc:1234/ "))
        assertEquals("http://100.101.1.2:8080/v1", OwnServers.complete("http://100.101.1.2:8080"))
        assertEquals("http://pc.tail1234.ts.net:1234/v1", OwnServers.complete("pc.tail1234.ts.net:1234"))
        assertEquals("https://api.example.com/v1", OwnServers.complete("api.example.com"))
        assertEquals("https://example.com/openai/v2", OwnServers.complete("https://example.com/openai/v2/chat/completions"))
        for (bad in listOf("http://example.com:1234", "http://8.8.8.8", "http://172.32.0.1", "http://10.evil.com", "ftp://192.168.1.5", "", "not an address")) {
            assertFailsWith<IOException>(bad) { OwnServers.complete(bad) }
        }
    }
}
