package app.tvremote.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.util.Date

class IdentityAndSecretTest {

    @Test
    fun `generated certificate is a valid self-signed v3 certificate`() {
        val identity = ClientIdentity.generate("TV Remote (Test)")
        val cert = identity.certificate
        cert.checkValidity(Date())
        cert.verify(cert.publicKey) // self-signed
        assertEquals(3, cert.version)
        assertEquals("SHA256withRSA", cert.sigAlgName)
        assertTrue(cert.subjectX500Principal.name.contains("CN=TV Remote (Test)"))
        assertEquals(2048, identity.publicKey.modulus.bitLength())
    }

    @Test
    fun `identity survives encoding`() {
        val identity = ClientIdentity.generate("x")
        val restored = ClientIdentity.decode(identity.encodedPrivateKey(), identity.encodedCertificate())
        assertArrayEquals(identity.certificate.encoded, restored.certificate.encoded)
        assertArrayEquals(identity.privateKey.encoded, restored.privateKey.encoded)
    }

    @Test
    fun `der encodes object identifiers and long lengths`() {
        // 1.2.840.113549.1.1.11 is 06 09 2a 86 48 86 f7 0d 01 01 0b
        assertEquals("06092a864886f70d01010b", Der.oid("1.2.840.113549.1.1.11").joinToString("") { "%02x".format(it) })
        val long = Der.tlv(0x04, ByteArray(300))
        assertEquals(0x82, long[1].toInt() and 0xFF)
        assertEquals(300, ((long[2].toInt() and 0xFF) shl 8) or (long[3].toInt() and 0xFF))
    }

    @Test
    fun `unsigned bytes drop only the sign byte`() {
        // 65537 -> 01 00 01, as the reference implementation hashes the exponent
        assertArrayEquals(byteArrayOf(1, 0, 1), PairingSecret.unsignedBytes(BigInteger.valueOf(65537)))
        val highBit = BigInteger("FF00", 16) // toByteArray() gives 00 FF 00
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0), PairingSecret.unsignedBytes(highBit))
    }

    @Test
    fun `pairing secret checks the code's first byte`() {
        val client = ClientIdentity.generate("client").publicKey
        val server = ClientIdentity.generate("server").publicKey
        val suffix = byteArrayOf(0x3A, 0x7F)
        val hash = PairingSecret.hash(client, server, suffix)
        val code = "%02X3A7F".format(hash[0].toInt() and 0xFF)

        assertArrayEquals(hash, PairingSecret.compute(client, server, code))
        assertArrayEquals(hash, PairingSecret.compute(client, server, " " + code.lowercase()))

        val wrongCheck = "%02X3A7F".format((hash[0].toInt() + 1) and 0xFF)
        try {
            PairingSecret.compute(client, server, wrongCheck)
            fail("Wrong check byte must be rejected")
        } catch (_: InvalidPairingCodeException) {
        }
        assertFalse(PairingSecret.isWellFormed("12345"))
        assertFalse(PairingSecret.isWellFormed("12345G"))
        assertTrue(PairingSecret.isWellFormed("ab12cd"))
    }
}
