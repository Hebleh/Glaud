package app.glaud.local

import app.glaud.work.Answer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A model behind the OpenAI chat API. That covers the llama.cpp packaged with Glaud as well as servers of your own,
 * such as LM Studio.
 *
 * @param address everything up to and including `/v1`
 * @param options extra request fields. Only for the packaged server: others may refuse fields they do not know.
 * @param limitAnswers off for models that may think before they answer, because the thinking counts towards the limit
 */
class ChatServer(
    address: String,
    private val key: String,
    private val model: String,
    override val contextTokens: Int,
    private val options: Map<String, JsonElement> = emptyMap(),
    private val limitAnswers: Boolean = false,
    private val connectTimeoutMs: Int = 5_000,
    private val onClose: () -> Unit = {},
) : LanguageModel {
    private val address = address.trim().trimEnd('/')

    override suspend fun generate(prompt: String, maxTokens: Int, onReading: (Float) -> Unit, onText: (String) -> Unit): String {
        val request = buildJsonObject {
            put("model", model)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", prompt) } }
            if (limitAnswers) put("max_tokens", maxTokens)
            for ((name, value) in options) put(name, value)
        }
        val connection = connect("chat/completions")
        return suspendCancellableCoroutine { waiting ->
            // Disconnecting can block until the server says something, so it must not hold anyone up.
            waiting.invokeOnCancellation { thread(isDaemon = true, name = "glaud-chat-cancel") { connection.disconnect() } }
            thread(isDaemon = true, name = "glaud-chat") {
                waiting.resumeWith(runCatching {
                    send(connection, request)
                    val answer = Answer(onReading, onText)
                    connection.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) if (!waiting.isActive || !answer.add(line)) break
                    }
                    answer.finish(prompt)
                }.recoverCatching { throw explain(it) })
            }
        }
    }

    /** Counts exactly, but only the packaged server can do it: this is not part of the OpenAI API, and lies next to `/v1`. */
    suspend fun countTokens(text: String): Int = withContext(Dispatchers.IO) {
        val connection = connect("../tokenize")
        send(connection, buildJsonObject { put("content", text) })
        (Json.parseToJsonElement(body(connection))["tokens"] as? JsonArray)?.size ?: throw IOException("The model server cannot count")
    }

    /** The models this server offers. */
    fun models(): List<String> = try {
        val connection = connect("models").apply { connectTimeout = minOf(connectTimeoutMs, 3_000); readTimeout = 10_000 }
        val reply = Json.parseToJsonElement(body(connection))
        (reply["data"] as? JsonArray).orEmpty().mapNotNull { it["id"].text }
    } catch (e: Exception) {
        throw explain(e)
    }

    override fun close() = onClose()

    private fun connect(path: String): HttpURLConnection {
        val connection = URI("$address/$path").normalize().toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = 15 * 60_000 // a phone can take minutes to read a long lecture
        if (key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $key")
        return connection
    }

    private fun send(connection: HttpURLConnection, request: JsonObject) {
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(request.toString().encodeToByteArray()) }
        if (connection.responseCode != 200) body(connection)
    }

    private fun body(connection: HttpURLConnection): String {
        val code = connection.responseCode
        if (code == 200) return connection.inputStream.use { it.readBytes().decodeToString() }
        val text = connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
        val message = try { errorIn(Json.parseToJsonElement(text)) } catch (_: SerializationException) { null }
        throw IOException(if (code == 401 || code == 403) "The model server did not accept the key" else "The model server answered: ${message ?: code}")
    }

    private fun explain(e: Throwable): Throwable = when (e) {
        is java.net.ConnectException, is java.net.UnknownHostException, is java.net.NoRouteToHostException -> IOException("The model server cannot be reached", e)
        is SocketTimeoutException -> IOException("The model server stopped answering", e)
        is SerializationException -> IOException("The model server gave an answer Glaud does not understand", e)
        else -> e
    }

    /** Puts a streamed answer back together. */
    private class Answer(private val onReading: (Float) -> Unit, private val onText: (String) -> Unit) {
        private val text = StringBuilder()
        private var promptTokens: Int? = null

        /** Returns false once the answer is complete. */
        fun add(line: String): Boolean {
            val data = line.substringAfter("data:", "").trim().ifEmpty { return true }
            if (data == "[DONE]") return false
            val event = Json.parseToJsonElement(data)
            errorIn(event)?.let { throw IOException("The model server answered: $it") }
            event["usage"]["prompt_tokens"].number?.let { promptTokens = it.toInt() }
            event["prompt_progress"].let { progress ->
                val total = progress["total"].number ?: return@let
                onReading((progress["processed"].number ?: 0f) / total)
            }
            val delta = (event["choices"] as? JsonArray)?.firstOrNull()["delta"]
            delta["content"].text?.takeIf { it.isNotEmpty() }?.let {
                text.append(it)
                onText(withoutThinking(text.toString()))
            }
            return true
        }

        fun finish(prompt: String): String {
            // Servers with too little context drop part of the prompt without saying so. No tokenizer packs six characters per token.
            promptTokens?.let {
                if (it > 0 && it < prompt.length / 6) throw IOException("The model server only read part of the text. Give the model a longer context there.")
            }
            val raw = text.toString()
            if (raw.trimStart().startsWith("<think>") && "</think>" !in raw) {
                throw IOException("The model stopped while thinking before writing an answer. Turn off thinking mode or give it a larger output limit.")
            }
            return withoutThinking(raw).trim().ifEmpty { throw IOException("The model gave no answer") }
        }

        /** Some servers leave the model's thinking in the answer. */
        private fun withoutThinking(answer: String): String {
            if (!answer.trimStart().startsWith("<think>")) return answer
            return answer.substringAfter("</think>", "").trimStart()
        }
    }
}

internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
internal val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal val JsonElement?.number: Float? get() = (this as? JsonPrimitive)?.floatOrNull
internal fun errorIn(reply: JsonElement): String? = reply["error"].let { it["message"].text ?: it.text }
