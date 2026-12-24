package app.glaud.sync

import app.glaud.ai.Processor
import app.glaud.ai.Step
import app.glaud.audio.OggOpusReader
import app.glaud.store.Library
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.math.BigInteger
import java.net.BindException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Date
import java.util.concurrent.Executors
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/** This computer's long-lived identity. Deleting the two files unpairs every phone. */
class ReceiverIdentity(root: File) {
    private val keyFile = File(root, "receiver.p12")
    private val tokenFile = File(root, "receiver-token.txt")
    private val password = CharArray(0)

    val keyStore: KeyStore = KeyStore.getInstance("PKCS12").apply {
        if (keyFile.exists()) {
            keyFile.inputStream().use { load(it, password) }
        } else {
            load(null, password)
            val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
            val name = X500Name("CN=Glaud")
            val now = Instant.now()
            val certificate = JcaX509v3CertificateBuilder(
                name, BigInteger(64, SecureRandom()), Date.from(now.minus(1, ChronoUnit.DAYS)),
                Date.from(now.plus(3650, ChronoUnit.DAYS)), name, keys.public,
            ).build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private))
            setKeyEntry(ALIAS, keys.private, password, arrayOf(JcaX509CertificateConverter().getCertificate(certificate)))
            keyFile.outputStream().use { store(it, password) }
            keyFile.ownerOnly()
        }
    }

    val fingerprint: String = fingerprintOf(keyStore.getCertificate(ALIAS) as X509Certificate)

    val token: String = if (tokenFile.exists()) {
        tokenFile.readText()
    } else {
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).also { tokenFile.writeText(it); tokenFile.ownerOnly() }
    }

    private fun File.ownerOnly() {
        setReadable(false, false)
        setReadable(true, true)
    }

    fun sslContext(): SSLContext {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, password) }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
    }

    private companion object {
        const val ALIAS = "glaud"
    }
}

/** Lets the paired phone hand over recordings and collect the results. */
class SyncServer(
    private val library: Library,
    private val processor: Processor,
    private val identity: ReceiverIdentity,
    bind: InetAddress? = null, // all networks, unless a test narrows it
    port: Int = Pairing.DEFAULT_PORT,
    announce: Boolean = true,
    private val canSummarize: () -> Boolean = { true },
) : Closeable {
    private val server = try {
        HttpsServer.create(InetSocketAddress(bind, port), 0)
    } catch (_: BindException) {
        HttpsServer.create(InetSocketAddress(bind, 0), 0) // port taken: use any free one, which the pairing code carries
    }
    private val pool = Executors.newFixedThreadPool(4) { Thread(it, "glaud-receiver").apply { isDaemon = true } }
    private val expectedToken = "Bearer ${identity.token}".encodeToByteArray()
    private var dns: List<JmDNS> = emptyList()

    val port: Int get() = server.address.port

    init {
        server.httpsConfigurator = HttpsConfigurator(identity.sslContext())
        server.executor = pool
        server.createContext("/") { exchange -> exchange.use(::handle) }
        server.start()
        if (announce) {
            pool.execute {
                val name = Pairing.serviceName(identity.fingerprint)
                dns = localAddresses().mapNotNull { address ->
                    runCatching {
                        JmDNS.create(address).apply { registerService(ServiceInfo.create("${Pairing.SERVICE_TYPE}.local.", name, this@SyncServer.port, "")) }
                    }.getOrNull()
                }
            }
        }
    }

    /** The current pairing details. Addresses change between networks, so read this each time it is shown. */
    fun pairing(): Pairing = Pairing(
        name = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("My computer"),
        hosts = localAddresses().map { it.hostAddress },
        port = port,
        fingerprint = identity.fingerprint,
        token = identity.token,
    )

    private fun handle(exchange: HttpExchange) {
        val given = exchange.requestHeaders.getFirst("Authorization").orEmpty().encodeToByteArray()
        if (!MessageDigest.isEqual(given, expectedToken)) return exchange.reply(401)
        try {
            val path = exchange.requestURI.path
            val match = Regex("/v1/recordings/([0-9a-z-]+)(/audio|/result)?").matchEntire(path)
            val id = match?.groupValues?.get(1)
            when (exchange.requestMethod to match?.groupValues?.get(2)) {
                "GET" to null -> if (path == "/v1/hello") exchange.reply(200, "{}") else exchange.reply(404)
                "PUT" to "" -> begin(exchange, id!!)
                "POST" to "/audio" -> receive(exchange, id!!)
                "GET" to "/result" -> result(exchange, id!!)
                else -> exchange.reply(404)
            }
        } catch (_: IllegalArgumentException) { // malformed JSON or id
            exchange.reply(400)
        }
    }

    private fun partFile(id: String) = File(library.audioFile(id).parentFile, "audio.part")
    private fun sizeFile(id: String) = File(library.audioFile(id).parentFile, "audio.size")

    private fun begin(exchange: HttpExchange, id: String) {
        val json = exchange.requestBody.readNBytes(MAX_JSON).decodeToString()
        val upload = Library.JSON.decodeFromString(Upload.serializer(), json)
        require(upload.recording.id == id && upload.audioBytes in 1..MAX_AUDIO)
        val audio = library.audioFile(id)
        if (audio.length() == upload.audioBytes) {
            // Already here, for example when the phone missed the last reply. Make sure it gets processed.
            val item = library.items.value.find { it.recording.id == id }
            if (item != null && !item.hasTranscript) processor.enqueue(id, *steps())
            return exchange.reply(200, UploadStatus(upload.audioBytes))
        }
        if (library.root.usableSpace < upload.audioBytes * 2) return exchange.reply(507)
        library.add(upload.recording.copy(durationMs = null, sendToComputer = false, error = null))
        library.addVoices(upload.voices)
        sizeFile(id).writeText(upload.audioBytes.toString())
        if (partFile(id).length() > upload.audioBytes) partFile(id).delete()
        exchange.reply(200, UploadStatus(partFile(id).length()))
    }

    private fun receive(exchange: HttpExchange, id: String) {
        val expected = sizeFile(id).takeIf { it.exists() }?.readText()?.toLongOrNull() ?: return exchange.reply(404)
        val offset = exchange.requestURI.query?.removePrefix("offset=")?.toLongOrNull()
        val bytes = exchange.requestBody.readNBytes(MAX_CHUNK + 1)
        val part = partFile(id)
        val code = synchronized(this) {
            when {
                offset != part.length() -> 409
                bytes.size > MAX_CHUNK || offset + bytes.size > expected -> 413
                else -> {
                    RandomAccessFile(part, "rw").use { it.seek(offset); it.write(bytes) }
                    if (part.length() == expected) finish(id, part)
                    200
                }
            }
        }
        exchange.reply(code, if (code == 200) "{}" else "")
    }

    private fun finish(id: String, part: File) {
        val duration = runCatching { OggOpusReader(part).close(); OggOpusReader.durationMs(part) }.getOrNull()
        if (duration == null) {
            part.delete()
            throw IllegalArgumentException("Not a recording")
        }
        val audio = library.audioFile(id)
        audio.delete()
        check(part.renameTo(audio)) { "Could not save the recording" }
        sizeFile(id).delete()
        library.update(id) { it.copy(durationMs = duration) }
        processor.enqueue(id, *steps())
    }

    private fun steps() =
        if (library.settings.value.summarizeAutomatically && canSummarize()) arrayOf(Step.Transcribe, Step.Summarize) else arrayOf(Step.Transcribe)

    private fun result(exchange: HttpExchange, id: String) {
        val recording = library.get(id) ?: return exchange.reply(404)
        val working = processor.jobs.value.any { it.recordingId == id }
        val transcript = if (working) null else library.transcript(id)
        val done = !working && (transcript != null || recording.error != null)
        exchange.reply(200, RemoteResult(done, transcript, if (done) library.summary(id) else null, recording.error))
    }

    override fun close() {
        for (announcer in dns) announcer.close()
        server.stop(0)
        pool.shutdownNow()
    }

    private inline fun <reified T> HttpExchange.reply(code: Int, body: T) =
        reply(code, Library.JSON.encodeToString(kotlinx.serialization.serializer<T>(), body))

    private fun HttpExchange.reply(code: Int, json: String = "") {
        val bytes = json.encodeToByteArray()
        sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.write(bytes)
    }

    companion object {
        private const val MAX_JSON = 4 shl 20
        private const val MAX_CHUNK = 1 shl 20
        private const val MAX_AUDIO = 1L shl 30 // about 70 hours

        /** Includes VPN addresses such as Tailscale's, which is what makes the link work between different networks. */
        fun localAddresses(): List<InetAddress> = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLinkLocalAddress }
    }
}
