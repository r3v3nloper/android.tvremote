package app.tvremote.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/**
 * Minimal client for the ADB wire protocol over TCP ("network debugging", usually port 5555).
 *
 * It does what `adb connect` + `adb shell <command>` do: connect, authenticate with an RSA key
 * (the TV asks the user once to allow it), open a shell stream and collect its output.
 * Wireless debugging with TLS (Android 11+ pairing) is not supported.
 */
class AdbClient(
    private val host: String,
    private val port: Int,
    private val privateKey: PrivateKey,
    private val publicKey: RSAPublicKey,
    private val keyName: String,
) {
    /**
     * Runs [command] in a shell on the device and returns its output.
     *
     * @param onConfirmationNeeded called when the device does not know our key yet and shows its
     *   "Allow USB debugging?" dialog; the call then waits up to [confirmTimeoutMs] for the user.
     */
    suspend fun shell(
        command: String,
        confirmTimeoutMs: Int = 60_000,
        onConfirmationNeeded: () -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
            socket.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = socket.getOutputStream()

            AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, "host::\u0000".toByteArray())
                .writeTo(output)
            authenticate(socket, input, output, confirmTimeoutMs, onConfirmationNeeded)
            runShell(command, input, output)
        }
    }

    private fun authenticate(
        socket: Socket,
        input: DataInputStream,
        output: OutputStream,
        confirmTimeoutMs: Int,
        onConfirmationNeeded: () -> Unit,
    ) {
        var signatureSent = false
        var keySent = false
        while (true) {
            val message = AdbMessage.readFrom(input)
            when (message.command) {
                AdbMessage.CNXN -> {
                    socket.soTimeout = READ_TIMEOUT_MS
                    return
                }
                AdbMessage.AUTH -> {
                    if (message.arg0 != AdbMessage.AUTH_TOKEN) throw AdbException("Unexpected AUTH type ${message.arg0}")
                    when {
                        !signatureSent -> {
                            AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_SIGNATURE, 0, AdbKeys.sign(privateKey, message.payload))
                                .writeTo(output)
                            signatureSent = true
                        }
                        !keySent -> {
                            // Unknown key: send it, the device asks the user to allow this connection.
                            AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_RSAPUBLICKEY, 0, AdbKeys.encodePublicKey(publicKey, keyName))
                                .writeTo(output)
                            keySent = true
                            socket.soTimeout = confirmTimeoutMs
                            onConfirmationNeeded()
                        }
                        else -> throw AdbAuthRejectedException()
                    }
                }
                AdbMessage.STLS -> throw AdbException("The device requires TLS (wireless debugging), which is not supported")
                else -> Unit // ignore anything else before the connection is up
            }
        }
    }

    private fun runShell(command: String, input: DataInputStream, output: OutputStream): String {
        val localId = 1
        AdbMessage(AdbMessage.OPEN, localId, 0, "shell:$command\u0000".toByteArray()).writeTo(output)
        val result = ByteArrayOutputStream()
        var remoteId = 0
        while (true) {
            val message = try {
                AdbMessage.readFrom(input)
            } catch (_: EOFException) {
                break // some devices just close the connection after the command
            }
            when (message.command) {
                AdbMessage.OKAY -> remoteId = message.arg0
                AdbMessage.WRTE -> {
                    remoteId = message.arg0
                    result.write(message.payload)
                    AdbMessage(AdbMessage.OKAY, localId, remoteId, ByteArray(0)).writeTo(output)
                }
                AdbMessage.CLSE -> {
                    if (remoteId != 0) AdbMessage(AdbMessage.CLSE, localId, remoteId, ByteArray(0)).writeTo(output)
                    break
                }
            }
        }
        return result.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 10_000
    }
}

open class AdbException(message: String) : IOException(message)

/** The device refused our key (the user tapped "Deny" or did not answer in time). */
class AdbAuthRejectedException : AdbException("The device did not allow the debugging connection")

/** One ADB packet: a 24-byte little-endian header followed by the payload. */
class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray) {

    fun writeTo(output: OutputStream) {
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(checksum(payload))
            .putInt(command.inv())
        output.write(header.array() + payload)
        output.flush()
    }

    companion object {
        const val CNXN = 0x4e584e43
        const val AUTH = 0x48545541
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val CLSE = 0x45534c43
        const val WRTE = 0x45545257
        const val STLS = 0x534c5453

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        const val VERSION = 0x01000001
        const val MAX_PAYLOAD = 256 * 1024
        private const val HEADER_SIZE = 24

        fun checksum(payload: ByteArray): Int = payload.sumOf { it.toInt() and 0xFF }

        fun readFrom(input: InputStream): AdbMessage {
            val header = ByteArray(HEADER_SIZE)
            readFully(input, header)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buffer.int
            val arg0 = buffer.int
            val arg1 = buffer.int
            val length = buffer.int
            buffer.int // checksum: not verified, current devices no longer send it reliably
            val magic = buffer.int
            if (magic != command.inv()) throw AdbException("Corrupt ADB header")
            if (length < 0 || length > MAX_PAYLOAD * 4) throw AdbException("Invalid ADB payload length $length")
            val payload = ByteArray(length)
            readFully(input, payload)
            return AdbMessage(command, arg0, arg1, payload)
        }

        private fun readFully(input: InputStream, target: ByteArray) {
            var read = 0
            while (read < target.size) {
                val n = input.read(target, read, target.size - read)
                if (n < 0) throw EOFException("ADB connection closed")
                read += n
            }
        }
    }
}

/** ADB's key handling: token signatures and Android's own public key format. */
object AdbKeys {
    /** DER prefix of a SHA-1 DigestInfo; ADB signs the 20-byte token as if it were a SHA-1 hash. */
    private val SHA1_DIGEST_INFO = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    fun sign(privateKey: PrivateKey, token: ByteArray): ByteArray =
        Signature.getInstance("NONEwithRSA").run {
            initSign(privateKey)
            update(SHA1_DIGEST_INFO + token)
            sign()
        }

    /**
     * Encodes the key like `adb` does: base64 of the C struct
     * `{ u32 words; u32 n0inv; u8 n[256]; u8 rr[256]; u32 e }` (little-endian), then " name" and NUL.
     */
    fun encodePublicKey(key: RSAPublicKey, name: String): ByteArray {
        val bytes = key.modulus.bitLength().let { (it + 7) / 8 }
        require(bytes == KEY_BYTES) { "ADB needs a 2048-bit RSA key" }
        val n = key.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).toInt()
        val rr = BigInteger.ONE.shiftLeft(KEY_BYTES * 8 * 2).mod(n)
        val struct = ByteBuffer.allocate(4 + 4 + KEY_BYTES + KEY_BYTES + 4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(KEY_BYTES / 4)
            .putInt(n0inv)
            .put(littleEndian(n))
            .put(littleEndian(rr))
            .putInt(key.publicExponent.toInt())
        return (Base64.getEncoder().encodeToString(struct.array()) + " " + name + "\u0000").toByteArray()
    }

    private const val KEY_BYTES = 256

    private fun littleEndian(value: BigInteger): ByteArray {
        val bigEndian = PairingSecret.unsignedBytes(value)
        val out = ByteArray(KEY_BYTES)
        for (i in bigEndian.indices) out[i] = bigEndian[bigEndian.size - 1 - i]
        return out
    }
}

/** Shell commands used to start apps. */
object AdbCommands {
    private const val APPS_MARKER = "---tvremote---"
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    /** Starts the TV launcher entry of [packageName], like tapping it on the home screen. */
    fun launchTvApp(packageName: String): String {
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        return "monkey -p $packageName -c android.intent.category.LEANBACK_LAUNCHER 1"
    }

    /** For apps that only have a phone-style launcher entry. */
    fun launchApp(packageName: String): String {
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        return "monkey -p $packageName -c android.intent.category.LAUNCHER 1"
    }

    /**
     * Lists the apps with a TV launcher entry, then (after a marker line) those with a phone
     * launcher entry. Devices without `cmd package query-activities` fall back to user-installed packages.
     */
    const val LIST_APPS =
        "cmd package query-activities --components -a android.intent.action.MAIN " +
            "-c android.intent.category.LEANBACK_LAUNCHER; echo $APPS_MARKER; " +
            "cmd package query-activities --components -a android.intent.action.MAIN " +
            "-c android.intent.category.LAUNCHER; echo $APPS_MARKER; pm list packages -3"

    private val COMPONENT = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+")
    private val LISTED_PACKAGE = Regex("^package:([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)\\s*$")

    data class LaunchableApp(val packageName: String, val tvApp: Boolean)

    /** Parses [LIST_APPS] output: TV apps first, then phone-only apps; each package once. */
    fun parseApps(output: String): List<LaunchableApp> {
        val sections = output.split(APPS_MARKER)
        val tv = COMPONENT.findAll(sections.getOrElse(0) { "" }).map { it.groupValues[1] }.toCollection(LinkedHashSet())
        val phone = COMPONENT.findAll(sections.getOrElse(1) { "" }).map { it.groupValues[1] }.toCollection(LinkedHashSet())
        if (tv.isEmpty() && phone.isEmpty()) {
            // Old Android without query-activities: user-installed packages at least.
            return sections.getOrElse(2) { "" }.lineSequence()
                .mapNotNull { LISTED_PACKAGE.find(it.trim())?.groupValues?.get(1) }
                .distinct()
                .map { LaunchableApp(it, tvApp = false) }
                .toList()
        }
        return tv.map { LaunchableApp(it, tvApp = true) } + (phone - tv).map { LaunchableApp(it, tvApp = false) }
    }

    /** Prints the activity in front (Android 9: mResumedActivity, 10+: topResumedActivity / ResumedActivity). */
    const val CURRENT_ACTIVITY = "dumpsys activity activities | grep -E 'ResumedActivity'"

    private val ACTIVITY_COMPONENT = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+)")

    /** The component (package/activity) in front, from [CURRENT_ACTIVITY] output. */
    fun parseCurrentActivity(output: String): String? =
        output.lineSequence()
            .filter { "ResumedActivity" in it }
            .firstNotNullOfOrNull { ACTIVITY_COMPONENT.find(it)?.groupValues?.get(1) }

    /** Opens a specific screen, e.g. the TV's input picker saved with [CURRENT_ACTIVITY]. */
    fun startComponent(component: String): String {
        require(ACTIVITY_COMPONENT.matches(component)) { "Not a component: $component" }
        return "am start -n $component"
    }

    /** monkey reports "Events injected: 1" when it found and started an activity. */
    fun launched(output: String): Boolean = "Events injected" in output
}
