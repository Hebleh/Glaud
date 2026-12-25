package app.glaud.local

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.concurrent.thread
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A model server of the user's own, such as LM Studio on the PC at home. Anything with the OpenAI chat API will do. */
@Serializable
data class OwnServer(val address: String, val model: String, val key: String = "", val contextTokens: Int = 32_000)

/** Finds the user's own model servers, and gets their models ready. */
object OwnServers {
    /** Where the usual programs listen: LM Studio, Ollama, llama.cpp and vLLM. */
    private val USUAL_PORTS = listOf(1234, 11434, 8080, 8000)

    /** Every model offered on this computer. */
    fun onThisComputer(): List<OwnServer> = USUAL_PORTS.flatMap { port ->
        try {
            modelsAt("http://127.0.0.1:$port/v1", key = "", connectTimeoutMs = 600)
        } catch (_: IOException) {
            emptyList()
        }
    }

    /** Every model offered at an address the user typed in. */
    fun modelsAt(address: String, key: String, connectTimeoutMs: Int = 5_000): List<OwnServer> {
        val complete = complete(address)
        return ChatServer(complete, key, model = "", contextTokens = 0, connectTimeoutMs = connectTimeoutMs).models()
            .filterNot { "embed" in it.lowercase() } // these cannot write
            .map { OwnServer(complete, it, key) }
    }

    /** Gets the model ready to answer. Loading a big one can take a minute. */
    fun open(server: OwnServer): LanguageModel {
        val chat = { model: String, contextTokens: Int, onClose: () -> Unit -> ChatServer(server.address, server.key, model, contextTokens, onClose = onClose) }
        val lmStudio = LmStudio(server)
        val instances = lmStudio.instancesOf(server.model)
        if (instances == null) {
            chat(server.model, server.contextTokens) {}.models() // fails now if nobody is there
            return chat(server.model, server.contextTokens) {}
        }
        // Someone may be using a model that is loaded already, so take it as it is.
        instances.maxByOrNull { it.contextTokens }?.let { return chat(it.id, it.contextTokens) {} }
        val loaded = lmStudio.load(server.model, server.contextTokens)
        return chat(loaded, server.contextTokens) { thread(isDaemon = true) { unload(lmStudio, loaded) } }
    }

    private fun unload(lmStudio: LmStudio, instance: String) = try {
        lmStudio.unload(instance)
    } catch (_: IOException) {
        // It keeps the memory until LM Studio lets go of it by itself.
    }

    /**
     * Turns what people type, such as `192.168.1.5:1234`, into the full address of an API.
     * @throws IOException if it is no address, or one that would send transcripts across the internet in the clear
     */
    fun complete(address: String): String {
        val typed = address.trim().trimEnd('/').removeSuffix("/chat/completions")
        val uri = try {
            URI(if ("://" in typed) typed else "http://$typed")
        } catch (_: java.net.URISyntaxException) {
            null
        }
        val host = uri?.host ?: throw IOException("That is not an address")
        val scheme = if ("://" in typed) uri.scheme.lowercase() else if (isPrivate(host)) "http" else "https"
        if (scheme != "https" && !(scheme == "http" && isPrivate(host))) throw IOException("Outside your own network, use an address that starts with https://")
        val port = if (uri.port > 0) ":${uri.port}" else ""
        return "$scheme://$host$port${uri.path.orEmpty().ifEmpty { "/v1" }}"
    }

    /** This computer, the local network, or a VPN such as Tailscale, which does its own encryption. */
    private fun isPrivate(host: String): Boolean {
        val numbers = host.split(".").mapNotNull { it.toIntOrNull() }
        if (numbers.size == 4 && host.count { it == '.' } == 3) {
            val (a, b) = numbers
            return a == 127 || a == 10 || a == 192 && b == 168 || a == 172 && b in 16..31 || a == 100 && b in 64..127
        }
        val name = host.lowercase()
        return "." !in name && ":" !in name || name == "[::1]" || name.endsWith(".local") || name.endsWith(".ts.net")
    }
}

/**
 * LM Studio's own API, next to the OpenAI-compatible one. Left alone, LM Studio gives most models a context of a few
 * thousand tokens, which is minutes of a class. This loads them with enough, and frees the graphics card afterwards.
 */
private class LmStudio(private val server: OwnServer) {
    class Instance(val id: String, val contextTokens: Int)

    private val address = server.address.removeSuffix("/v1") + "/api/v1/models"

    /** The ways [model] is loaded at the moment. Null if this is not LM Studio, or an old one. */
    fun instancesOf(model: String): List<Instance>? = try {
        val known = (request("", null)["models"] as? JsonArray)?.find { it["key"].text == model }
        (known["loaded_instances"] as? JsonArray)?.mapNotNull {
            Instance(it["id"].text ?: return@mapNotNull null, it["config"]["context_length"].number?.toInt() ?: return@mapNotNull null)
        }
    } catch (_: IOException) {
        null
    }

    /** Returns the name to use for it. */
    fun load(model: String, contextTokens: Int): String =
        request("/load", buildJsonObject { put("model", model); put("context_length", contextTokens) })["instance_id"].text ?: model

    fun unload(instance: String) {
        request("/unload", buildJsonObject { put("instance_id", instance) })
    }

    private fun request(path: String, body: JsonElement?): JsonElement {
        val connection = URI(address + path).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = if (body == null) 10_000 else 10 * 60_000
        if (server.key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer ${server.key}")
        try {
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            }
            val ok = connection.responseCode == 200
            val text = (if (ok) connection.inputStream else connection.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            val reply = Json.parseToJsonElement(text)
            if (!ok) throw IOException("LM Studio answered: ${errorIn(reply) ?: connection.responseCode}")
            return reply
        } catch (e: SerializationException) {
            throw IOException("LM Studio gave an answer Glaud does not understand", e)
        } finally {
            connection.disconnect()
        }
    }
}
