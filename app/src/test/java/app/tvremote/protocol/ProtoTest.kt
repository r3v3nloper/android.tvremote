package app.tvremote.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

class ProtoTest {

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun `varints are encoded like protobuf`() {
        assertEquals("00", hex(ProtoWriter.varint(0)))
        assertEquals("01", hex(ProtoWriter.varint(1)))
        assertEquals("7f", hex(ProtoWriter.varint(127)))
        assertEquals("8001", hex(ProtoWriter.varint(128)))
        assertEquals("ac02", hex(ProtoWriter.varint(300)))
        // Negative int32 values are sign-extended to ten bytes.
        assertEquals("ffffffffffffffffff01", hex(ProtoWriter.varint(-1)))
    }

    @Test
    fun `known protobuf encodings match`() {
        // message Test1 { int32 a = 1; } with a = 150  ->  08 96 01 (protobuf docs example)
        assertEquals("089601", hex(ProtoWriter().int(1, 150).toByteArray()))
        // message Test2 { string b = 2; } with b = "testing"
        assertEquals("120774657374696e67", hex(ProtoWriter().string(2, "testing").toByteArray()))
        // message Test3 { Test1 c = 3; }
        assertEquals("1a03089601", hex(ProtoWriter().message(3) { int(1, 150) }.toByteArray()))
    }

    @Test
    fun `default values are omitted but empty messages are kept`() {
        assertEquals("", hex(ProtoWriter().int(1, 0).bool(2, false).string(3, "").toByteArray()))
        val bytes = ProtoWriter().message(9) {}.toByteArray()
        assertEquals("4a00", hex(bytes))
        assertTrue(ProtoMessage.parse(bytes).has(9))
    }

    @Test
    fun `nested messages round trip`() {
        val bytes = RemoteProtocol.configure(615, "Pixel", "Google", "1.0.0")
        val configure = ProtoMessage.parse(bytes).message(RemoteProtocol.FIELD_CONFIGURE)!!
        assertEquals(615, configure.int(1))
        val info = configure.message(2)!!
        assertEquals("Pixel", info.string(1))
        assertEquals("Google", info.string(2))
        assertEquals(1, info.int(3))
        assertEquals("1", info.string(4))
        assertEquals("atvremote", info.string(5))
        assertEquals("1.0.0", info.string(6))
    }

    @Test
    fun `negative values round trip`() {
        val parsed = ProtoMessage.parse(ProtoWriter().int(1, -5).toByteArray())
        assertEquals(-5, parsed.int(1))
    }

    @Test
    fun `unknown fields of all wire types are skipped`() {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x09, 1, 2, 3, 4, 5, 6, 7, 8)) // field 1, fixed64
        out.write(byteArrayOf(0x15, 1, 2, 3, 4)) // field 2, fixed32
        out.write(ProtoWriter().int(3, 42).toByteArray())
        val parsed = ProtoMessage.parse(out.toByteArray())
        assertEquals(42, parsed.int(3))
        assertFalse(parsed.has(1))
    }

    @Test(expected = ProtocolException::class)
    fun `truncated messages are rejected`() {
        ProtoMessage.parse(byteArrayOf(0x12, 0x05, 0x61))
    }

    @Test
    fun `framing survives payloads split across reads`() {
        val payload = ByteArray(300) { it.toByte() } // needs a two-byte length prefix
        val out = ByteArrayOutputStream()
        ProtoFraming.write(out, payload)
        ProtoFraming.write(out, byteArrayOf(7))
        val oneByteAtATime = object : InputStream() {
            val inner = ByteArrayInputStream(out.toByteArray())
            override fun read() = inner.read()
            override fun read(b: ByteArray, off: Int, len: Int) = inner.read(b, off, minOf(len, 1))
        }
        assertArrayEquals(payload, ProtoFraming.read(oneByteAtATime))
        assertArrayEquals(byteArrayOf(7), ProtoFraming.read(oneByteAtATime))
    }

    @Test(expected = EOFException::class)
    fun `framing reports closed connections`() {
        ProtoFraming.read(ByteArrayInputStream(byteArrayOf(5, 1, 2)))
    }

    @Test
    fun `bare application ids become launch links, real links pass through`() {
        assertEquals("market://launch?id=com.ottplay.ottplay", AppLinks.normalize(" com.ottplay.ottplay "))
        assertEquals("https://www.youtube.com", AppLinks.normalize("https://www.youtube.com"))
        assertEquals("plex://", AppLinks.normalize("plex://"))
        assertEquals("market://launch?id=org.xbmc.kodi", AppLinks.normalize("market://launch?id=org.xbmc.kodi"))
        val sent = ProtoMessage.parse(RemoteProtocol.appLink("org.xbmc.kodi"))
            .message(RemoteProtocol.FIELD_APP_LINK_LAUNCH)!!.string(1)
        assertEquals("market://launch?id=org.xbmc.kodi", sent)
    }

    @Test
    fun `package names are recognised in all launch link forms`() {
        assertEquals("com.ottplay.ottplay", AppLinks.packageOf("com.ottplay.ottplay"))
        assertEquals("com.ottplay.ottplay", AppLinks.packageOf("market://launch?id=com.ottplay.ottplay"))
        for (candidate in AppLinks.launchCandidates("org.xbmc.kodi")) {
            assertEquals("org.xbmc.kodi", AppLinks.packageOf(candidate))
        }
        assertEquals(null, AppLinks.packageOf("https://www.youtube.com"))
        assertEquals(null, AppLinks.packageOf("plex://"))
    }

    @Test
    fun `live typing sends only the difference`() {
        assertEquals(TextDelta(0, "i"), TextDelta.between("", "i"))
        assertEquals(TextDelta(0, "m"), TextDelta.between("i", "im"))
        assertEquals(TextDelta(0, "x"), TextDelta.between("im", "imx"))
        assertEquals(TextDelta(1, ""), TextDelta.between("imx", "im"))
        assertEquals(TextDelta(4, "xort"), TextDelta.between("Tatort", "Taxort"))
        assertEquals(TextDelta(3, ""), TextDelta.between("abc", ""))
        // An emoji is one character for the TV's backspace, two Java chars.
        assertEquals(TextDelta(1, ""), TextDelta.between("ok👍", "ok"))
        assertEquals(TextDelta(1, "👎"), TextDelta.between("ok👍", "ok👎"))
    }

    @Test
    fun `key inject and text edit encode the expected fields`() {
        val key = ProtoMessage.parse(RemoteProtocol.keyInject(TvKey.DPAD_UP, KeyDirection.SHORT))
            .message(RemoteProtocol.FIELD_KEY_INJECT)!!
        assertEquals(19, key.int(1))
        assertEquals(3, key.int(2))

        val edit = ProtoMessage.parse(RemoteProtocol.imeBatchEdit(4, 7, "abc"))
            .message(RemoteProtocol.FIELD_IME_BATCH_EDIT)!!
        assertEquals(4, edit.int(1))
        assertEquals(7, edit.int(2))
        val status = edit.message(3)!!.message(2)!!
        assertEquals(3, status.int(1))
        assertEquals(3, status.int(2))
        assertEquals("abc", status.string(3))
    }
}
