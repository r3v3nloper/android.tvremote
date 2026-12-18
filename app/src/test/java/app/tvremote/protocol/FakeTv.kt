package app.tvremote.protocol

import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * A stand-in for an Android TV that speaks the server side of both protocol
 * channels, modelled on the behaviour of real TVs:
 *  - pairing on one port: shows a code derived from both certificates, accepts the secret;
 *  - remote on another port: only accepts clients whose certificate was paired,
 *    sends configure / set_active / ping / state messages and records key presses.
 */
class FakeTv : Closeable {
    val identity = ClientIdentity.generate("FakeTV")
    private val serverKey = identity.publicKey

    /** Certificates of paired clients (DER). */
    private val pairedClients = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    val shownCode = CompletableFuture<String>()
    val receivedRemoteMessages = LinkedBlockingQueue<ProtoMessage>()

    private val pairingServer = serverSocket()
    private val remoteServer = serverSocket()
    val pairingPort: Int get() = pairingServer.localPort
    val remotePort: Int get() = remoteServer.localPort

    @Volatile var rejectSecret = false
    @Volatile var announcedFeatures = 622
    @Volatile var dropOnAppLink = false
    @Volatile var marketOpensStore = false
    @Volatile var appLinksReceived = 0

    /** The focused text field on the "screen". Like a real TV, edits are inserted, DEL deletes one character. */
    @Volatile var fieldText = "Ta"

    init {
        Thread({ runPairingServer() }, "fake-tv-pairing").apply { isDaemon = true }.start()
        Thread({ runRemoteServer() }, "fake-tv-remote").apply { isDaemon = true }.start()
    }

    fun isPaired(cert: X509Certificate) = PinningTrustManager.fingerprint(cert) in pairedClients

    private fun serverSocket(): SSLServerSocket {
        val password = "x".toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("tv", identity.privateKey, password, arrayOf(identity.certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, password) }
        val context = SSLContext.getInstance("TLS")
        context.init(kmf.keyManagers, arrayOf(ClientCertGate()), SecureRandom())
        return (context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress()) as SSLServerSocket)
            .apply { needClientAuth = true }
    }

    /** Accepts any client certificate on the pairing port, only paired ones on the remote port. */
    private inner class ClientCertGate : X509ExtendedTrustManager() {
        private fun check(chain: Array<out X509Certificate>?, socket: Socket?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("no client certificate")
            if (socket != null && socket.localPort == remotePort && !isPaired(leaf)) {
                throw CertificateException("unknown client certificate")
            }
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain, null)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = check(chain, socket)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = check(chain, null)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private fun runPairingServer() {
        while (!pairingServer.isClosed) {
            val socket = runCatching { pairingServer.accept() as SSLSocket }.getOrNull() ?: return
            runCatching { socket.use { handlePairing(it) } }
        }
    }

    private fun handlePairing(socket: SSLSocket) {
        socket.startHandshake()
        val clientCert = socket.session.peerCertificates[0] as X509Certificate
        val input = BufferedInputStream(socket.inputStream)
        val output = socket.outputStream
        fun read() = ProtoMessage.parse(ProtoFraming.read(input))
        fun reply(status: Int = PairingProtocol.STATUS_OK, block: ProtoWriter.() -> Unit) =
            ProtoFraming.write(output, PairingProtocol.envelope(status, block))

        val request = read()
        check(request.int(PairingProtocol.FIELD_PROTOCOL_VERSION) == 2)
        check(request.message(PairingProtocol.FIELD_REQUEST)!!.string(1) == "atvremote")
        reply { message(PairingProtocol.FIELD_REQUEST_ACK) { string(1, "FakeTV") } }

        val option = read().message(PairingProtocol.FIELD_OPTION)!!
        check(option.message(1)!!.int(1) == PairingProtocol.ENCODING_HEXADECIMAL)
        reply {
            message(PairingProtocol.FIELD_OPTION) {
                message(1) { int(1, PairingProtocol.ENCODING_HEXADECIMAL); int(2, 6) }
                int(3, PairingProtocol.ROLE_INPUT)
            }
        }

        val configuration = read().message(PairingProtocol.FIELD_CONFIGURATION)!!
        check(configuration.int(2) == PairingProtocol.ROLE_INPUT)
        reply { message(PairingProtocol.FIELD_CONFIGURATION_ACK) {} }

        // Show a code on "screen", exactly the way the TV derives it.
        val suffix = ByteArray(2).also { SecureRandom().nextBytes(it) }
        val expected = PairingSecret.hash(clientCert.publicKey as RSAPublicKey, serverKey, suffix)
        val code = "%02X".format(expected[0].toInt() and 0xFF) + suffix.joinToString("") { "%02X".format(it) }
        shownCode.complete(code)

        val secret = read().message(PairingProtocol.FIELD_SECRET)!!.bytes(1)!!
        if (rejectSecret || !secret.contentEquals(expected)) {
            reply(PairingProtocol.STATUS_BAD_SECRET) {}
            return
        }
        pairedClients.add(PinningTrustManager.fingerprint(clientCert))
        reply { message(PairingProtocol.FIELD_SECRET_ACK) { bytes(1, secret) } }
    }

    private fun runRemoteServer() {
        while (!remoteServer.isClosed) {
            val socket = runCatching { remoteServer.accept() as SSLSocket }.getOrNull() ?: return
            Thread({ runCatching { socket.use { handleRemote(it) } } }, "fake-tv-session").apply { isDaemon = true }.start()
        }
    }

    private fun handleRemote(socket: SSLSocket) {
        socket.startHandshake()
        val input = BufferedInputStream(socket.inputStream)
        val output = socket.outputStream
        fun send(block: ProtoWriter.() -> Unit) = ProtoFraming.write(output, ProtoWriter().apply(block).toByteArray())
        fun read() = ProtoMessage.parse(ProtoFraming.read(input))

        send {
            message(RemoteProtocol.FIELD_CONFIGURE) {
                int(1, announcedFeatures)
                message(2) { string(1, "FakeTV 4K"); string(2, "Acme"); int(3, 1); string(4, "1"); string(5, "tvserver"); string(6, "9") }
            }
        }
        receivedRemoteMessages.add(read()) // configure answer
        send { message(RemoteProtocol.FIELD_SET_ACTIVE) {} }
        receivedRemoteMessages.add(read()) // set_active answer
        send { message(RemoteProtocol.FIELD_PING_REQUEST) { int(1, 5); int(2, 1) } }
        receivedRemoteMessages.add(read()) // ping answer
        send { message(RemoteProtocol.FIELD_START) { bool(1, true) } }
        send {
            message(RemoteProtocol.FIELD_SET_VOLUME_LEVEL) {
                string(3, "speaker"); int(6, 100); int(7, 25); bool(8, false)
            }
        }
        // A real TV sends its own batch edit with stale counters, then announces the focused field.
        send { message(RemoteProtocol.FIELD_IME_BATCH_EDIT) { int(1, 99); int(2, 98) } }
        send {
            message(RemoteProtocol.FIELD_IME_KEY_INJECT) {
                message(1) { int(1, IME_COUNTER); string(12, "com.netflix.ninja") }
                message(2) { int(1, FIELD_COUNTER); string(6, "Suche") }
            }
        }
        // The user focuses the search field, which already contains "Ta": the TV asks for a keyboard.
        send {
            message(RemoteProtocol.FIELD_IME_SHOW_REQUEST) {
                message(2) { int(1, FIELD_COUNTER); string(2, "Ta"); int(3, 2); int(4, 2); string(6, "Suche") }
            }
        }
        while (true) {
            val message = read()
            // Like a TV whose Play Store no longer forwards market://launch: only intent links start apps.
            message.message(RemoteProtocol.FIELD_IME_BATCH_EDIT)?.let { edit ->
                fieldText += edit.messages(3).joinToString("") { it.message(2)?.string(3).orEmpty() }
            }
            message.message(RemoteProtocol.FIELD_KEY_INJECT)?.let { key ->
                if (key.int(1) == TvKey.DEL && fieldText.isNotEmpty()) {
                    fieldText = fieldText.substring(0, fieldText.offsetByCodePoints(fieldText.length, -1))
                }
            }
            // Publish only after the field is updated, so a test never sees the message before its effect.
            receivedRemoteMessages.add(message)
            val link = message.message(RemoteProtocol.FIELD_APP_LINK_LAUNCH)?.string(1).orEmpty()
            if (link.isNotEmpty()) appLinksReceived++
            if (link.isNotEmpty() && dropOnAppLink) return
            if (marketOpensStore && link.startsWith("market://")) {
                send { message(RemoteProtocol.FIELD_IME_KEY_INJECT) { message(1) { string(12, "com.android.vending") } } }
            }
            if (link.startsWith("intent:") && "LEANBACK_LAUNCHER" in link) {
                val app = Regex("package=([^;]+)").find(link)!!.groupValues[1]
                send { message(RemoteProtocol.FIELD_IME_KEY_INJECT) { message(1) { string(12, app) } } }
            }
        }
    }

    fun nextRemoteMessage(): ProtoMessage =
        receivedRemoteMessages.poll(5, TimeUnit.SECONDS) ?: error("TV received no message")

    companion object {
        const val IME_COUNTER = 41
        const val FIELD_COUNTER = 7
    }

    override fun close() {
        runCatching { pairingServer.close() }
        runCatching { remoteServer.close() }
    }
}
