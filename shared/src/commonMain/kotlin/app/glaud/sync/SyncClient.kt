package app.glaud.sync

import app.glaud.data.Folder
import app.glaud.data.KnownVoice
import app.glaud.data.Pairing
import app.glaud.data.Recording
import app.glaud.store.Library
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** The computer can be reached, but did not do what it was asked. */
class Refused(val code: Int, message: String) : IOException(message)

/** The sender's side of a direct link to a computer. */
class SyncClient(private val pairing: Pairing) {
    private val socketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(PinnedTrust(pairing.fingerprint)), SecureRandom())
    }.socketFactory

    /** Tries every known address at once and returns the first that answers as the paired computer. */
    fun findHost(extraHosts: List<String> = emptyList()): String? {
        val hosts = (extraHosts + pairing.hosts).distinct()
        val pool = Executors.newFixedThreadPool(hosts.size.coerceIn(1, 16)) { Thread(it, "glaud-find").apply { isDaemon = true } }
        try {
            val attempts = ExecutorCompletionService<String?>(pool)
            for (host in hosts) attempts.submit { host.takeIf { runCatching { request(host, "GET", "/v1/hello") }.isSuccess } }
            repeat(hosts.size) { attempts.take().get()?.let { return it } }
            return null
        } finally {
            pool.shutdownNow()
        }
    }

    fun hello(host: String): Hello = Library.JSON.decodeFromString(Hello.serializer(), request(host, "GET", "/v1/hello"))

    /** Tells the computer what is [known] here. Returns what it knows, and is refused if that Glaud is older than this. */
    fun exchange(host: String, known: Known): Known =
        Library.JSON.decodeFromString(Known.serializer(), request(host, "PUT", "/v1/known", Library.JSON.encodeToString(Known.serializer(), known)))

    /** Uploads a recording, continuing a partial upload if there is one. False if a picture is still missing there. */
    fun send(host: String, recording: Recording, audio: File, voices: List<KnownVoice>, folders: List<Folder> = emptyList(), picture: (name: String) -> ByteArray? = { null }, onProgress: (Float) -> Unit = {}): Boolean {
        val path = "/v1/recordings/${recording.id}"
        val size = audio.length()
        val answer = request(host, "PUT", path, Library.JSON.encodeToString(Upload.serializer(), Upload(recording, size, voices, folders)))
        val status = Library.JSON.decodeFromString(UploadStatus.serializer(), answer)
        var sent = status.receivedBytes
        RandomAccessFile(audio, "r").use { file ->
            val buffer = ByteArray(CHUNK)
            while (sent < size) {
                file.seek(sent)
                val n = file.read(buffer, 0, minOf(CHUNK.toLong(), size - sent).toInt())
                if (n <= 0) throw IOException("The recording changed during upload")
                request(host, "POST", "$path/audio?offset=$sent", buffer, n)
                sent += n
                onProgress(sent.toFloat() / size)
            }
        }
        return try {
            sendPictures(host, path, status, picture)
        } catch (_: Refused) { // the recording is there, and its transcript must not wait for them
            false
        }
    }

    /** Sends a new name and other pictures. Refused if the computer does not have the recording any more. */
    fun sendDetails(host: String, recording: Recording, picture: (name: String) -> ByteArray?) {
        val path = "/v1/recordings/${recording.id}"
        val answer = request(host, "PUT", "$path/details", Library.JSON.encodeToString(Recording.serializer(), recording))
        sendPictures(host, path, Library.JSON.decodeFromString(UploadStatus.serializer(), answer), picture)
    }

    private fun sendPictures(host: String, path: String, status: UploadStatus, picture: (name: String) -> ByteArray?): Boolean {
        var allSent = true
        for (name in status.missingPictures) {
            val content = picture(name)
            if (content == null) allSent = false else request(host, "PUT", "$path/pictures/$name", content, content.size)
        }
        return allSent
    }

    fun result(host: String, recordingId: String): RemoteResult =
        Library.JSON.decodeFromString(RemoteResult.serializer(), request(host, "GET", "/v1/recordings/$recordingId/result"))

    private fun request(host: String, method: String, path: String, json: String): String {
        val bytes = json.encodeToByteArray()
        return request(host, method, path, bytes, bytes.size)
    }

    private fun request(host: String, method: String, path: String, body: ByteArray? = null, length: Int = 0): String {
        val connection = URI("https://$host:${pairing.port}$path").toURL().openConnection() as HttpsURLConnection
        connection.sslSocketFactory = socketFactory
        connection.setHostnameVerifier { _, _ -> true } // the pinned certificate identifies the computer, not its address
        connection.connectTimeout = 4_000
        connection.readTimeout = 60_000
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", "Bearer ${pairing.token}")
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(length)
                connection.outputStream.use { it.write(body, 0, length) }
            }
            if (connection.responseCode != 200) throw Refused(connection.responseCode, "${pairing.name} answered ${connection.responseCode}")
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CHUNK = 1 shl 20
    }
}

/** Accepts exactly one certificate: the paired computer's. */
private class PinnedTrust(private val fingerprint: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (fingerprintOf(chain[0]) != fingerprint) throw CertificateException("This is not the paired computer")
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

fun fingerprintOf(certificate: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
