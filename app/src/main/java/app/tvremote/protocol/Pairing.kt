package app.tvremote.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

/**
 * Messages of the pairing channel (TCP port 6467), see `pairingmessage.proto`
 * of the Android TV Remote Service v2 protocol.
 */
object PairingProtocol {
    const val PROTOCOL_VERSION = 2
    const val STATUS_OK = 200
    const val STATUS_ERROR = 400
    const val STATUS_BAD_CONFIGURATION = 401
    const val STATUS_BAD_SECRET = 402

    // Fields of PairingMessage
    const val FIELD_PROTOCOL_VERSION = 1
    const val FIELD_STATUS = 2
    const val FIELD_REQUEST = 10
    const val FIELD_REQUEST_ACK = 11
    const val FIELD_OPTION = 20
    const val FIELD_CONFIGURATION = 30
    const val FIELD_CONFIGURATION_ACK = 31
    const val FIELD_SECRET = 40
    const val FIELD_SECRET_ACK = 41

    const val ENCODING_HEXADECIMAL = 3
    const val ROLE_INPUT = 1
    const val CODE_LENGTH = 6

    fun envelope(status: Int = STATUS_OK, block: ProtoWriter.() -> Unit = {}): ByteArray =
        ProtoWriter()
            .int(FIELD_PROTOCOL_VERSION, PROTOCOL_VERSION)
            .int(FIELD_STATUS, status)
            .apply(block)
            .toByteArray()

    fun request(clientName: String, serviceName: String) = envelope {
        message(FIELD_REQUEST) {
            string(1, serviceName)
            string(2, clientName)
        }
    }

    fun option() = envelope {
        message(FIELD_OPTION) {
            message(1) { // input_encodings
                int(1, ENCODING_HEXADECIMAL)
                int(2, CODE_LENGTH)
            }
            int(3, ROLE_INPUT) // preferred_role
        }
    }

    fun configuration() = envelope {
        message(FIELD_CONFIGURATION) {
            message(1) { // encoding
                int(1, ENCODING_HEXADECIMAL)
                int(2, CODE_LENGTH)
            }
            int(2, ROLE_INPUT) // client_role
        }
    }

    fun secret(secret: ByteArray) = envelope {
        message(FIELD_SECRET) { bytes(1, secret) }
    }
}

/**
 * Derives the pairing secret from both certificates and the code on the TV.
 *
 * The TV shows six hex digits. The last four are mixed into
 * SHA-256(client modulus, client exponent, server modulus, server exponent, code),
 * and the first two must equal the first byte of that hash. That lets us detect
 * typos locally before anything is sent.
 */
object PairingSecret {
    private val CODE_PATTERN = Regex("^[0-9A-F]{6}$")

    fun normalize(code: String): String = code.filterNot { it.isWhitespace() }.uppercase()

    fun isWellFormed(code: String): Boolean = CODE_PATTERN.matches(normalize(code))

    fun hash(client: RSAPublicKey, server: RSAPublicKey, codeSuffix: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            update(unsignedBytes(client.modulus))
            update(unsignedBytes(client.publicExponent))
            update(unsignedBytes(server.modulus))
            update(unsignedBytes(server.publicExponent))
            update(codeSuffix)
            digest()
        }

    /** @throws InvalidPairingCodeException if the code is malformed or its check byte does not match. */
    fun compute(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray {
        val normalized = normalize(code)
        if (!CODE_PATTERN.matches(normalized)) throw InvalidPairingCodeException()
        val hash = hash(client, server, hexToBytes(normalized.substring(2)))
        if ((hash[0].toInt() and 0xFF) != normalized.substring(0, 2).toInt(16)) {
            throw InvalidPairingCodeException()
        }
        return hash
    }

    /** Big-endian magnitude without the sign byte that [BigInteger.toByteArray] adds. */
    fun unsignedBytes(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

class InvalidPairingCodeException : Exception("Pairing code is not valid")

class PairingRejectedException(val status: Int) : IOException("TV rejected pairing (status $status)")

/**
 * One pairing attempt with a TV.
 *
 * Call [begin]; the TV then shows a code. Pass it to [submitCode]. A code that
 * fails the local check byte throws [InvalidPairingCodeException] without
 * contacting the TV, so the user can simply retype it.
 */
class PairingSession(
    private val host: String,
    private val port: Int,
    private val identity: ClientIdentity,
    private val clientName: String,
    private val serviceName: String = "atvremote",
) : Closeable {
    private var socket: SSLSocket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream
    private var serverKey: RSAPublicKey? = null

    /** The TV's certificate fingerprint, available after [begin]. */
    var serverFingerprint: String? = null
        private set

    suspend fun begin() = withContext(Dispatchers.IO) {
        val trust = PinningTrustManager(expectedFingerprint = null)
        val s = identity.sslContext(trust).socketFactory.createSocket() as SSLSocket
        socket = s
        s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        s.soTimeout = READ_TIMEOUT_MS
        s.startHandshake()
        val certificate = trust.serverCertificate ?: throw IOException("TV sent no certificate")
        serverKey = certificate.publicKey as? RSAPublicKey
            ?: throw IOException("Unsupported TV key type: ${certificate.publicKey.algorithm}")
        serverFingerprint = PinningTrustManager.fingerprint(certificate)
        input = BufferedInputStream(s.inputStream)
        output = s.outputStream

        exchange(PairingProtocol.request(clientName, serviceName), PairingProtocol.FIELD_REQUEST_ACK)
        exchange(PairingProtocol.option(), PairingProtocol.FIELD_OPTION)
        exchange(PairingProtocol.configuration(), PairingProtocol.FIELD_CONFIGURATION_ACK)
        Unit
    }

    suspend fun submitCode(code: String) = withContext(Dispatchers.IO) {
        val key = serverKey ?: throw IllegalStateException("begin() was not called")
        val secret = PairingSecret.compute(identity.publicKey, key, code)
        exchange(PairingProtocol.secret(secret), PairingProtocol.FIELD_SECRET_ACK)
        Unit
    }

    private fun exchange(request: ByteArray, expectedField: Int): ProtoMessage {
        ProtoFraming.write(output, request)
        val response = ProtoMessage.parse(ProtoFraming.read(input))
        val status = response.int(PairingProtocol.FIELD_STATUS)
        if (status != PairingProtocol.STATUS_OK) throw PairingRejectedException(status)
        if (!response.has(expectedField)) {
            throw ProtocolException("Unexpected pairing response, fields ${response.fieldNumbers}")
        }
        return response
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 15_000
    }
}
