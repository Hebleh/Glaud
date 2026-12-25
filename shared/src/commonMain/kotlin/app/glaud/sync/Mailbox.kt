package app.glaud.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Small named files that both devices can reach from any network, even when they are never online together. */
interface Mailbox {
    fun list(): Set<String>
    fun put(name: String, data: ByteArray)
    fun get(name: String): ByteArray?
    fun delete(names: Collection<String>)
}

class DamagedFile(cause: Throwable) : IOException("A file in the relay was damaged or changed", cause)

/** Encrypts every file before it goes into [box], so whoever runs the mailbox cannot read, change or swap any of them. */
class SealedMailbox(private val box: Mailbox, key: ByteArray) : Mailbox by box {
    private val key = SecretKeySpec(key, "AES")

    override fun put(name: String, data: ByteArray) {
        val nonce = ByteArray(NONCE).also(SecureRandom()::nextBytes)
        box.put(name, nonce + cipher(Cipher.ENCRYPT_MODE, name, nonce).doFinal(data))
    }

    override fun get(name: String): ByteArray? {
        val sealed = box.get(name) ?: return null
        try {
            return cipher(Cipher.DECRYPT_MODE, name, sealed.copyOf(NONCE)).doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (e: GeneralSecurityException) {
            throw DamagedFile(e)
        } catch (e: IllegalArgumentException) { // shorter than a nonce
            throw DamagedFile(e)
        }
    }

    private fun cipher(mode: Int, name: String, nonce: ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, nonce))
        updateAAD(name.encodeToByteArray())
    }

    private companion object {
        const val NONCE = 12
    }
}

/** The Google Apps Script in `relay/Code.gs`, running in the user's own Google account. */
class ScriptMailbox(private val address: String, private val secret: String) : Mailbox {
    override fun list(): Set<String> = (ask("list")["files"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet()

    override fun put(name: String, data: ByteArray) {
        ask("put", "name" to JsonPrimitive(name), "data" to JsonPrimitive(Base64.getEncoder().encodeToString(data)))
    }

    override fun get(name: String): ByteArray? =
        (ask("get", "name" to JsonPrimitive(name))["data"] as? JsonPrimitive)?.contentOrNull?.let(Base64.getDecoder()::decode)

    override fun delete(names: Collection<String>) {
        if (names.isNotEmpty()) ask("delete", "names" to buildJsonArray { names.forEach { add(JsonPrimitive(it)) } })
    }

    private fun ask(action: String, vararg fields: Pair<String, JsonElement>): JsonObject {
        val request = buildJsonObject {
            put("secret", secret)
            put("action", action)
            for ((name, value) in fields) put(name, value)
        }
        // Google answers a request with the address where the reply can be picked up.
        val sent = connect(address).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            outputStream.use { it.write(request.toString().encodeToByteArray()) }
        }
        val reply = if (sent.responseCode in 301..303) {
            val next = URI(address).resolve(sent.getHeaderField("Location").orEmpty())
            sent.disconnect()
            if (next.host == "accounts.google.com") throw IOException("The relay script asks for a sign-in. Deploy it with access for Anyone.")
            if (next.host != URI(address).host && next.host?.endsWith(".googleusercontent.com") != true) throw IOException("The relay sent us somewhere unexpected")
            connect(next.toString())
        } else {
            sent
        }
        try {
            if (reply.responseCode != 200) throw IOException("The relay answered ${reply.responseCode}")
            val json = Json.parseToJsonElement(reply.inputStream.use { it.readBytes().decodeToString() }).jsonObject
            json["error"]?.let { throw IOException("The relay answered: ${it.jsonPrimitive.content}") }
            return json
        } catch (e: SerializationException) {
            throw IOException("The relay gave an unexpected answer. Check that the script was deployed as a web app.", e)
        } finally {
            reply.disconnect()
        }
    }

    private fun connect(address: String) = (URI(address).toURL().openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = 15_000
        readTimeout = 90_000
    }

    companion object {
        private val DEPLOYMENT = Regex("https://script\\.google\\.com/(?:a/macros/[^/]+|(?:a/[^/]+/)?macros)/(?:u/\\d+/)?s/([A-Za-z0-9_-]{20,200})/exec")

        /** The id in the address Google shows after deploying, or null if that is not one. */
        fun deploymentIn(address: String): String? = DEPLOYMENT.find(address.trim())?.groupValues?.get(1)
    }
}

/**
 * The relay that belongs to a pairing. Both keys follow from the pairing token, but not the other way round: the script
 * only knows [secretFor], so it can tell who may use the mailbox without being able to read what is in it.
 */
object Relay {
    fun open(deployment: String, token: String): Mailbox =
        SealedMailbox(ScriptMailbox("https://script.google.com/macros/s/$deployment/exec", secretFor(token)), keyFor(token))

    fun secretFor(token: String): String = derive(token, "relay access").joinToString("") { "%02x".format(it) }

    fun keyFor(token: String): ByteArray = derive(token, "relay contents")

    private fun derive(token: String, purpose: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(token.encodeToByteArray(), "HmacSHA256")) }.doFinal("glaud $purpose".encodeToByteArray())
}

/**
 * What is in the relay for one recording. The parts come first and [job] last, so a job is always complete. The computer
 * turns it into [taken], and later into [result]. If a summary is still being written, the [transcript] goes ahead. The
 * length of the audio is in every name, because a recording can be continued after it was sent, and the two versions
 * must not be mixed up.
 */
class RelayFiles(val id: String, val audioBytes: Long) {
    val job = "$id.job-$audioBytes"
    val taken = "$id.taken-$audioBytes"
    val transcript = "$id.transcript-$audioBytes"
    val result = "$id.result-$audioBytes"

    /** Parts are numbered from zero. */
    fun part(number: Long) = "$id.audio-$audioBytes-$number"

    /** The relay only takes names with a single dot. */
    fun picture(name: String) = "$id.picture-$audioBytes-${name.replace('.', '-')}"

    companion object {
        const val PART_BYTES = 2L shl 20

        /** The recordings that have a [kind] of file in the relay, such as `job`. */
        fun find(files: Set<String>, kind: String): List<RelayFiles> = files.mapNotNull {
            val (id, bytes) = Regex("(.+)\\.$kind-(\\d{1,18})").matchEntire(it)?.destructured ?: return@mapNotNull null
            RelayFiles(id, bytes.toLong())
        }
    }
}
