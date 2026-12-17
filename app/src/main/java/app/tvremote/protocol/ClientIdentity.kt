package app.tvremote.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/**
 * The RSA key pair and self-signed certificate this app presents to the TV.
 *
 * The TV remembers the certificate during pairing and afterwards only accepts
 * remote-control connections from a client that presents the same certificate,
 * so the identity is generated once and then persisted.
 */
class ClientIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
) {
    val publicKey: RSAPublicKey get() = certificate.publicKey as RSAPublicKey

    fun sslContext(trustManager: X509ExtendedTrustManager): SSLContext =
        SSLContext.getInstance("TLS").apply {
            init(arrayOf(SingleKeyManager(privateKey, certificate)), arrayOf(trustManager), SecureRandom())
        }

    fun encodedPrivateKey(): ByteArray = privateKey.encoded

    fun encodedCertificate(): ByteArray = certificate.encoded

    companion object {
        private const val KEY_SIZE = 2048
        private const val VALIDITY_YEARS = 20

        fun generate(commonName: String): ClientIdentity {
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_SIZE) }.generateKeyPair()
            val notBefore = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { add(Calendar.DAY_OF_YEAR, -1) }
            val notAfter = (notBefore.clone() as Calendar).apply { add(Calendar.YEAR, VALIDITY_YEARS) }
            val der = SelfSignedCertificate.build(
                commonName = commonName,
                publicKeyInfo = keyPair.public.encoded,
                privateKey = keyPair.private,
                notBefore = notBefore.time,
                notAfter = notAfter.time,
            )
            return ClientIdentity(keyPair.private, parseCertificate(der))
        }

        fun decode(privateKey: ByteArray, certificate: ByteArray): ClientIdentity =
            ClientIdentity(
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privateKey)),
                parseCertificate(certificate),
            )

        private fun parseCertificate(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }
}

/** Builds a minimal X.509 v3 certificate (no extensions), signed with SHA256withRSA. */
internal object SelfSignedCertificate {
    private const val OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val OID_COMMON_NAME = "2.5.4.3"
    private const val OID_ORGANIZATION = "2.5.4.10"

    fun build(
        commonName: String,
        publicKeyInfo: ByteArray,
        privateKey: PrivateKey,
        notBefore: Date,
        notAfter: Date,
    ): ByteArray {
        val algorithm = Der.sequence(Der.oid(OID_SHA256_WITH_RSA), Der.NULL)
        val name = Der.sequence(
            Der.set(Der.sequence(Der.oid(OID_COMMON_NAME), Der.utf8(commonName))),
            Der.set(Der.sequence(Der.oid(OID_ORGANIZATION), Der.utf8("TV Remote"))),
        )
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val tbs = Der.sequence(
            Der.explicit(0, Der.integer(BigInteger.valueOf(2))), // v3
            Der.integer(serial),
            algorithm,
            name,
            Der.sequence(Der.time(notBefore), Der.time(notAfter)),
            name,
            publicKeyInfo, // already a DER SubjectPublicKeyInfo
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(tbs)
            sign()
        }
        return Der.sequence(tbs, algorithm, Der.bitString(signature))
    }
}

/** Just enough ASN.1 DER encoding for [SelfSignedCertificate]. */
internal object Der {
    val NULL = byteArrayOf(0x05, 0x00)

    fun tlv(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

    fun sequence(vararg parts: ByteArray) = tlv(0x30, concat(parts))

    fun set(vararg parts: ByteArray) = tlv(0x31, concat(parts))

    fun integer(value: BigInteger) = tlv(0x02, value.toByteArray())

    fun utf8(value: String) = tlv(0x0C, value.toByteArray(Charsets.UTF_8))

    fun bitString(value: ByteArray) = tlv(0x03, byteArrayOf(0) + value)

    fun explicit(tagNumber: Int, content: ByteArray) = tlv(0xA0 or tagNumber, content)

    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((arcs[0] * 40 + arcs[1]).toInt())
        for (arc in arcs.drop(2)) {
            val chunks = ArrayList<Int>()
            var v = arc
            do {
                chunks.add((v and 0x7F).toInt())
                v = v ushr 7
            } while (v > 0)
            for (i in chunks.indices.reversed()) {
                out.write(if (i > 0) chunks[i] or 0x80 else chunks[i])
            }
        }
        return tlv(0x06, out.toByteArray())
    }

    /** UTCTime until 2049, GeneralizedTime afterwards (RFC 5280, 4.1.2.5). */
    fun time(date: Date): ByteArray {
        val year = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = date }.get(Calendar.YEAR)
        val utc = year in 1950..2049
        val format = SimpleDateFormat(if (utc) "yyMMddHHmmss'Z'" else "yyyyMMddHHmmss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return tlv(if (utc) 0x17 else 0x18, format.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun length(n: Int): ByteArray {
        if (n < 0x80) return byteArrayOf(n.toByte())
        val bytes = BigInteger.valueOf(n.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach(out::write)
        return out.toByteArray()
    }
}

/** Always presents our single client certificate, whatever CAs the TV asks for. */
private class SingleKeyManager(
    private val key: PrivateKey,
    private val certificate: X509Certificate,
) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun getCertificateChain(alias: String?) = arrayOf(certificate)
    override fun getPrivateKey(alias: String?) = key
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null

    private companion object {
        const val ALIAS = "tvremote"
    }
}

/**
 * Trust manager for the TV's self-signed certificate (trust on first use).
 *
 * Android TVs use self-signed certificates, so there is no CA to validate
 * against. Pairing itself is protected against a man in the middle because the
 * pairing secret is derived from both public keys and the code shown on screen.
 * Afterwards the TV's certificate fingerprint is pinned: if [expectedFingerprint]
 * is set, any other certificate is rejected and [pinMismatch] is set.
 */
@Suppress("CustomX509TrustManager") // intentional, see above
class PinningTrustManager(private val expectedFingerprint: String?) : X509ExtendedTrustManager() {
    @Volatile
    var pinMismatch: Boolean = false
        private set

    @Volatile
    var serverCertificate: X509Certificate? = null
        private set

    private fun verify(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("TV sent no certificate")
        serverCertificate = leaf
        if (expectedFingerprint != null && !expectedFingerprint.equals(fingerprint(leaf), ignoreCase = true)) {
            pinMismatch = true
            throw CertificateException("TV certificate does not match the pinned certificate")
        }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = verify(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = verify(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = verify(chain)

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Client certificates are not accepted")
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
        throw CertificateException("Client certificates are not accepted")
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
        throw CertificateException("Client certificates are not accepted")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun fingerprint(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                .joinToString("") { "%02X".format(it) }
    }
}
