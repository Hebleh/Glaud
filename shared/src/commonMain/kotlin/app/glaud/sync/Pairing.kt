package app.glaud.sync

import app.glaud.Transcript
import app.glaud.speech.KnownVoice
import app.glaud.store.Recording
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.serialization.Serializable

/**
 * What the phone needs to reach a computer. [fingerprint] pins the computer's certificate, so the connection is
 * private even on public Wi-Fi, and nobody else on the network can pose as the computer. [token] proves the
 * phone was paired.
 */
@Serializable
data class Pairing(val name: String, val hosts: List<String>, val port: Int, val fingerprint: String, val token: String) {
    fun toLink(): String = "glaud://pair?" + listOf(
        "n" to name, "h" to hosts.joinToString(","), "p" to port.toString(), "f" to fingerprint, "t" to token,
    ).joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }

    companion object {
        fun parse(link: String): Pairing? {
            val query = link.trim().removePrefix("glaud://pair?").takeIf { it != link.trim() } ?: return null
            val values = query.split("&").mapNotNull {
                val (key, value) = it.split("=", limit = 2).takeIf { parts -> parts.size == 2 } ?: return@mapNotNull null
                key to runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault("")
            }.toMap()
            return Pairing(
                name = values["n"] ?: return null,
                hosts = values["h"]?.split(",")?.filter { HOST.matches(it) }?.ifEmpty { null } ?: return null,
                port = values["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null,
                fingerprint = values["f"]?.takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: return null,
                token = values["t"]?.takeIf { it.length >= 32 } ?: return null,
            )
        }

        private val HOST = Regex("[A-Za-z0-9.-]{1,253}")
        const val DEFAULT_PORT = 47_800
        const val SERVICE_TYPE = "_glaud._tcp"

        /** The name a computer announces on the local network. */
        fun serviceName(fingerprint: String) = "glaud-${fingerprint.take(12)}"
    }
}

/** Sent ahead of the audio. */
@Serializable
class Upload(val recording: Recording, val audioBytes: Long, val voices: List<KnownVoice>)

@Serializable
class UploadStatus(val receivedBytes: Long)

@Serializable
class RemoteResult(val done: Boolean, val transcript: Transcript? = null, val summary: String? = null, val error: String? = null)
