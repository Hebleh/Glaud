package app.glaud.sync

import app.glaud.audio.CaptureHelper
import app.glaud.data.Pairing
import app.glaud.data.Recording
import app.glaud.store.Library
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.Closeable
import java.io.File
import java.io.IOException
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

/** This computer's long-lived identity. Deleting the two files unpairs every device. */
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

/**
 * Lets paired devices hand over recordings and collect the results.
 *
 * @param relay the relay's id, if there is one, so that they learn about it
 */
class SyncServer(
    private val receiver: Receiver,
    private val identity: ReceiverIdentity,
    private val relay: () -> String? = { null },
    bind: InetAddress? = null, // all networks, unless a test narrows it
    port: Int = Pairing.DEFAULT_PORT,
    announce: Boolean = true,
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

    /** What people call this computer. On some Macs, Java needs five seconds to find that out, while the window waits. */
    private val computerName by lazy {
        val given = if (CaptureHelper.isMac) runCatching { ProcessBuilder("scutil", "--get", "ComputerName").start().inputReader().use { it.readText().trim() } }.getOrNull() else null
        given?.ifEmpty { null } ?: runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("My computer")
    }

    /** The current pairing details. Addresses change between networks, so read this each time it is shown. */
    fun pairing(): Pairing = Pairing(
        name = computerName,
        hosts = localAddresses().map { it.hostAddress },
        port = port,
        fingerprint = identity.fingerprint,
        token = identity.token,
        relay = relay(),
    )

    private fun handle(exchange: HttpExchange) {
        val given = exchange.requestHeaders.getFirst("Authorization").orEmpty().encodeToByteArray()
        if (!MessageDigest.isEqual(given, expectedToken)) return exchange.reply(401)
        try {
            val path = exchange.requestURI.path
            val match = Regex("/v1/recordings/([0-9a-z-]+)(/audio|/details|/result|/pictures/([0-9a-z.-]+))?").matchEntire(path)
            val id = match?.groupValues?.get(1)
            when (exchange.requestMethod to match?.groupValues?.get(2)) {
                "GET" to null -> if (path == "/v1/hello") exchange.reply(200, pairing().let { Hello(it.hosts, it.relay) }) else exchange.reply(404)
                "PUT" to null -> if (path == "/v1/known") known(exchange) else exchange.reply(404)
                "PUT" to "" -> begin(exchange, id!!)
                "POST" to "/audio" -> receive(exchange, id!!)
                "GET" to "/result" -> result(exchange, id!!)
                "PUT" to "/details" -> update(exchange, id!!)
                "PUT" to "/pictures/${match?.groupValues?.get(3)}" -> picture(exchange, id!!, match.groupValues[3])
                else -> exchange.reply(404)
            }
        } catch (_: IllegalArgumentException) { // malformed JSON or id
            exchange.reply(400)
        }
    }

    private fun known(exchange: HttpExchange) {
        val theirs = Library.JSON.decodeFromString(Known.serializer(), exchange.requestBody.readNBytes(MAX_JSON).decodeToString())
        exchange.reply(200, receiver.exchange(theirs))
    }

    private fun begin(exchange: HttpExchange, id: String) {
        val json = exchange.requestBody.readNBytes(MAX_JSON).decodeToString()
        val upload = Library.JSON.decodeFromString(Upload.serializer(), json)
        require(upload.recording.id == id)
        val received = try {
            receiver.begin(upload)
        } catch (_: IOException) {
            return exchange.reply(507)
        }
        exchange.reply(200, UploadStatus(received, receiver.missingPictures(id)))
    }

    private fun update(exchange: HttpExchange, id: String) {
        val changed = Library.JSON.decodeFromString(Recording.serializer(), exchange.requestBody.readNBytes(MAX_JSON).decodeToString())
        require(changed.id == id)
        if (receiver.update(changed)) exchange.reply(200, UploadStatus(0, receiver.missingPictures(id))) else exchange.reply(404)
    }

    private fun picture(exchange: HttpExchange, id: String, name: String) {
        val content = exchange.requestBody.readNBytes(MAX_PICTURE + 1)
        if (content.size > MAX_PICTURE) return exchange.reply(413)
        val known = try {
            receiver.addPicture(id, name, content)
        } catch (_: IOException) {
            return exchange.reply(507)
        }
        if (known) exchange.reply(200, "{}") else exchange.reply(404)
    }

    private fun receive(exchange: HttpExchange, id: String) {
        val offset = exchange.requestURI.query?.removePrefix("offset=")?.toLongOrNull() ?: return exchange.reply(409)
        val bytes = exchange.requestBody.readNBytes(MAX_CHUNK + 1)
        if (bytes.size > MAX_CHUNK) return exchange.reply(413)
        when (receiver.append(id, offset, bytes)) {
            Receiver.Reply.Accepted -> exchange.reply(200, "{}")
            Receiver.Reply.Unknown -> exchange.reply(404)
            Receiver.Reply.WrongPlace -> exchange.reply(409)
            Receiver.Reply.TooMuch -> exchange.reply(413)
        }
    }

    private fun result(exchange: HttpExchange, id: String) = when (val result = receiver.result(id)) {
        null -> exchange.reply(404)
        else -> exchange.reply(200, result)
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
        private const val MAX_PICTURE = 16 shl 20

        /** Includes VPN addresses such as Tailscale's, which is what makes the link work between different networks. */
        fun localAddresses(): List<InetAddress> = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLinkLocalAddress }
    }
}

/** Asks the local network where the paired computer is now. */
fun findOnNetwork(pairing: Pairing): String? = SyncServer.localAddresses().firstNotNullOfOrNull { address ->
    runCatching {
        JmDNS.create(address).use { it.getServiceInfo("${Pairing.SERVICE_TYPE}.local.", Pairing.serviceName(pairing.fingerprint), 3_000) }
    }.getOrNull()?.inet4Addresses?.firstOrNull()?.hostAddress
}
