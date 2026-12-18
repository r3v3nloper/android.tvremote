package app.tvremote.protocol

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in for adbd on a TV: token authentication, the "allow debugging?" prompt for unknown
 * keys (answered by [userAllows]) and shell streams with canned output.
 */
class FakeAdbd(private val userAllows: Boolean = true) : AutoCloseable {
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort
    val authorizedKeys: MutableSet<BigInteger> = Collections.synchronizedSet(mutableSetOf())
    val commands = CopyOnWriteArrayList<String>()
    @Volatile var prompts = 0

    /** Packages that have a TV (leanback) launcher entry; others only a phone launcher entry. */
    val leanbackApps = mutableSetOf("com.ottplay.ottplay")
    val phoneApps = mutableSetOf("com.example.phoneonly")

    init {
        Thread({
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: return@Thread
                Thread { runCatching { socket.use { serve(it.getInputStream(), it.getOutputStream()) } } }.start()
            }
        }, "fake-adbd").apply { isDaemon = true }.start()
    }

    private fun serve(rawInput: java.io.InputStream, output: java.io.OutputStream) {
        val input = DataInputStream(BufferedInputStream(rawInput))
        fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) =
            AdbMessage(command, arg0, arg1, payload).writeTo(output)

        val hello = AdbMessage.readFrom(input)
        check(hello.command == AdbMessage.CNXN)
        var token = ByteArray(20).also { SecureRandom().nextBytes(it) }
        send(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token)
        while (true) {
            val auth = AdbMessage.readFrom(input)
            check(auth.command == AdbMessage.AUTH)
            when (auth.arg0) {
                AdbMessage.AUTH_SIGNATURE -> {
                    if (authorizedKeys.any { verify(it, token, auth.payload) }) break
                    token = ByteArray(20).also { SecureRandom().nextBytes(it) }
                    send(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token)
                }
                AdbMessage.AUTH_RSAPUBLICKEY -> {
                    prompts++
                    if (!userAllows) return // dialog denied: adbd drops the connection
                    authorizedKeys.add(decodeAndroidKey(auth.payload))
                    break
                }
            }
        }
        send(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, "device::ro.product.model=FakeTV;\u0000".toByteArray())

        val open = AdbMessage.readFrom(input)
        check(open.command == AdbMessage.OPEN)
        val command = open.payload.toString(Charsets.UTF_8).removePrefix("shell:").trimEnd('\u0000')
        commands.add(command)
        val remoteId = 42
        send(AdbMessage.OKAY, remoteId, open.arg0)
        send(AdbMessage.WRTE, remoteId, open.arg0, output(command).toByteArray())
        check(AdbMessage.readFrom(input).command == AdbMessage.OKAY)
        send(AdbMessage.CLSE, remoteId, open.arg0)
        runCatching { AdbMessage.readFrom(input) }
    }

    private fun output(command: String): String {
        val match = Regex("monkey -p (\\S+) -c android.intent.category.(\\S+) 1").find(command)
            ?: return "ok\n"
        val (pkg, category) = match.destructured
        val found = if (category == "LEANBACK_LAUNCHER") pkg in leanbackApps else pkg in phoneApps || pkg in leanbackApps
        return if (found) "  bash arg: -p\n  bash arg: $pkg\nEvents injected: 1\n## Network stats: elapsed time=12ms\n"
        else "  bash arg: -p\n** No activities found to run, monkey aborted.\n"
    }

    /** Verifies a token signature the way adbd does (PKCS#1 v1.5 over a SHA-1 DigestInfo). */
    private fun verify(modulus: BigInteger, token: ByteArray, signature: ByteArray): Boolean {
        val key = java.security.KeyFactory.getInstance("RSA")
            .generatePublic(RSAPublicKeySpec(modulus, BigInteger.valueOf(65537)))
        // adbd treats the token itself as the SHA-1 digest: recover the DigestInfo and compare.
        return runCatching {
            val cipher = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key)
            val digestInfo = cipher.doFinal(signature)
            digestInfo.size == 35 && digestInfo.copyOfRange(15, 35).contentEquals(token)
        }.getOrDefault(false)
    }

    /** Decodes Android's RSAPublicKey struct and checks its precomputed Montgomery values. */
    private fun decodeAndroidKey(payload: ByteArray): BigInteger {
        val text = payload.toString(Charsets.UTF_8).trimEnd('\u0000')
        val struct = ByteBuffer.wrap(Base64.getDecoder().decode(text.substringBefore(' '))).order(ByteOrder.LITTLE_ENDIAN)
        check(struct.int == 64) { "modulus size in words" }
        val n0inv = struct.int
        fun littleEndianNumber(): BigInteger {
            val bytes = ByteArray(256).also { struct.get(it) }
            return BigInteger(1, bytes.reversedArray())
        }
        val n = littleEndianNumber()
        val rr = littleEndianNumber()
        check(struct.int == 65537) { "exponent" }
        val r32 = BigInteger.ONE.shiftLeft(32)
        check(BigInteger.valueOf(n0inv.toLong() and 0xFFFFFFFFL).multiply(n).mod(r32) == r32 - BigInteger.ONE) { "n0inv" }
        check(rr == BigInteger.ONE.shiftLeft(4096).mod(n)) { "rr" }
        check(text.substringAfter(' ').isNotBlank()) { "key name" }
        return n
    }

    override fun close() = server.close()
}

class AdbTest {
    private val identity = ClientIdentity.generate("phone")
    private val daemons = mutableListOf<FakeAdbd>()

    private fun daemon(userAllows: Boolean = true) = FakeAdbd(userAllows).also { daemons += it }

    private fun client(port: Int) =
        AdbClient("127.0.0.1", port, identity.privateKey, identity.publicKey, "tvremote@phone")

    @After
    fun tearDown() = daemons.forEach { it.close() }

    @Test
    fun `unknown key asks the user once, then the signature is enough`(): Unit = runBlocking {
        val adbd = daemon()
        var asked = 0
        assertEquals("ok\n", client(adbd.port).shell("echo ok") { asked++ })
        assertEquals(1, asked)
        assertEquals(1, adbd.prompts)

        assertEquals("ok\n", client(adbd.port).shell("echo ok") { asked++ })
        assertEquals("known key must not prompt again", 1, asked)
        assertEquals(listOf("echo ok", "echo ok"), adbd.commands.toList())
    }

    @Test
    fun `denied prompt is reported`(): Unit = runBlocking {
        val adbd = daemon(userAllows = false)
        try {
            client(adbd.port).shell("echo ok")
            fail("expected an error")
        } catch (e: java.io.IOException) {
            assertTrue(e is java.io.EOFException || e is AdbException)
        }
    }

    @Test
    fun `tv apps are started through their launcher entry`(): Unit = runBlocking {
        val adbd = daemon()
        val tvApp = client(adbd.port).shell(AdbCommands.launchTvApp("com.ottplay.ottplay"))
        assertTrue(AdbCommands.launched(tvApp))

        val phoneOnly = client(adbd.port).shell(AdbCommands.launchTvApp("com.example.phoneonly"))
        assertTrue(!AdbCommands.launched(phoneOnly))
        assertTrue(AdbCommands.launched(client(adbd.port).shell(AdbCommands.launchApp("com.example.phoneonly"))))
    }

    @Test
    fun `installed apps are parsed, tv apps first and each once`() {
        val output = """
            com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity
            com.ottplay.ottplay/.ui.MainActivity
            ---tvremote---
            com.ottplay.ottplay/.ui.MainActivity
            com.example.phoneonly/com.example.phoneonly.Start${'$'}Inner
            ---tvremote---
            package:com.ottplay.ottplay
        """.trimIndent()
        assertEquals(
            listOf(
                AdbCommands.LaunchableApp("com.google.android.youtube.tv", tvApp = true),
                AdbCommands.LaunchableApp("com.ottplay.ottplay", tvApp = true),
                AdbCommands.LaunchableApp("com.example.phoneonly", tvApp = false),
            ),
            AdbCommands.parseApps(output),
        )
    }

    @Test
    fun `old devices fall back to the installed package list`() {
        val output = "Error: unknown command 'query-activities'\n---tvremote---\nError\n---tvremote---\n" +
            "package:com.ottplay.ottplay\npackage:org.xbmc.kodi\n"
        assertEquals(
            listOf("com.ottplay.ottplay", "org.xbmc.kodi"),
            AdbCommands.parseApps(output).map { it.packageName },
        )
    }

    @Test
    fun `the screen in front is found in dumpsys output of old and new android`() {
        val android9 = "    mResumedActivity: ActivityRecord{3c1d8a2 u0 com.mitv.tvhome/.input.InputSourceActivity t23}"
        val android11 = "  topResumedActivity=ActivityRecord{b1e2 u0 com.android.tv.settings/.inputs.InputsActivity t9}\n" +
            "  ResumedActivity: ActivityRecord{b1e2 u0 com.android.tv.settings/.inputs.InputsActivity t9}"
        assertEquals("com.mitv.tvhome/.input.InputSourceActivity", AdbCommands.parseCurrentActivity(android9))
        assertEquals("com.android.tv.settings/.inputs.InputsActivity", AdbCommands.parseCurrentActivity(android11))
        assertEquals("am start -n com.android.tv.settings/.inputs.InputsActivity",
            AdbCommands.startComponent("com.android.tv.settings/.inputs.InputsActivity"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `components with shell syntax are refused`() {
        AdbCommands.startComponent("com.x/.A; reboot")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `only package names reach the shell`() {
        AdbCommands.launchTvApp("com.example; reboot")
    }

    @Test
    fun `public key encoding has the documented size`() {
        val encoded = AdbKeys.encodePublicKey(identity.publicKey as RSAPublicKey, "me@host").toString(Charsets.UTF_8)
        assertTrue(encoded.endsWith(" me@host\u0000"))
        assertEquals(4 + 4 + 256 + 256 + 4, Base64.getDecoder().decode(encoded.substringBefore(' ')).size)
    }
}
