package app.glaud.sync

import app.glaud.Transcript
import app.glaud.speech.KnownVoice
import app.glaud.store.Recording
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.serialization.Serializable

/**
 * What a phone or another computer needs to reach this one. [fingerprint] pins the computer's certificate, so the
 * connection is private even on public Wi-Fi, and nobody else on the network can pose as the computer. [token] proves
 * the sender was paired.
 */
@Serializable
data class Pairing(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val fingerprint: String,
    val token: String,
    /** Id of the user's own relay script, for when no network connects the two. */
    val relay: String? = null,
) {
    fun toLink(): String = "glaud://pair?" + listOfNotNull(
        "n" to name, "h" to hosts.joinToString(","), "p" to port.toString(), "f" to fingerprint, "t" to token, relay?.let { "r" to it },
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
                relay = values["r"]?.takeIf { Regex("[A-Za-z0-9_-]{20,200}").matches(it) },
            )
        }

        private val HOST = Regex("[A-Za-z0-9.-]{1,253}")
        const val DEFAULT_PORT = 47_800
        const val SERVICE_TYPE = "_glaud._tcp"

        /** The name a computer announces on the local network. */
        fun serviceName(fingerprint: String) = "glaud-${fingerprint.take(12)}"
    }
}

/** Where else the computer can be reached at the moment. */
@Serializable
class Hello(val hosts: List<String> = emptyList(), val relay: String? = null)

/** Sent along with the audio. */
@Serializable
class Upload(val recording: Recording, val audioBytes: Long, val voices: List<KnownVoice>)

/** [missingPictures] are the ones that the recording mentions but the computer does not have yet. */
@Serializable
class UploadStatus(val receivedBytes: Long, val missingPictures: List<String> = emptyList())

/**
 * What the computer has so far. The transcript comes as soon as it is written, and [done] says that nothing will follow.
 * [paused] says that it will take a while, for example because a laptop is not plugged in.
 */
@Serializable
class RemoteResult(
    val done: Boolean,
    val transcript: Transcript? = null,
    val summary: String? = null,
    val error: String? = null,
    val summaryError: String? = null,
    val paused: Boolean = false,
)
