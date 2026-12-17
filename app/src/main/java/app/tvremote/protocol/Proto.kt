package app.tvremote.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Minimal encoder for the protobuf (proto3) wire format.
 *
 * The Android TV Remote protocol only uses varints, strings, bytes and embedded
 * messages, so a tiny hand-written codec avoids pulling in protoc and the
 * protobuf runtime. Scalar fields with their default value (0, false, "") are
 * omitted exactly like proto3 does; embedded messages are always written, so an
 * empty message still marks its field as present (which the protocol relies on).
 */
class ProtoWriter {
    private val buffer = ByteArrayOutputStream()

    fun int(field: Int, value: Long): ProtoWriter {
        if (value != 0L) {
            tag(field, WIRE_VARINT)
            rawVarint(value)
        }
        return this
    }

    /** int32 values are sign-extended to 64 bit, as the protobuf spec requires. */
    fun int(field: Int, value: Int): ProtoWriter = int(field, value.toLong())

    fun bool(field: Int, value: Boolean): ProtoWriter = int(field, if (value) 1L else 0L)

    fun string(field: Int, value: String?): ProtoWriter =
        if (value.isNullOrEmpty()) this else bytes(field, value.toByteArray(Charsets.UTF_8))

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        tag(field, WIRE_LENGTH_DELIMITED)
        rawVarint(value.size.toLong())
        buffer.write(value)
        return this
    }

    fun message(field: Int, block: ProtoWriter.() -> Unit): ProtoWriter =
        bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = buffer.toByteArray()

    private fun tag(field: Int, wireType: Int) = rawVarint(((field shl 3) or wireType).toLong())

    private fun rawVarint(value: Long) {
        var v = value
        while (true) {
            if (v and 0x7FL.inv() == 0L) {
                buffer.write(v.toInt())
                return
            }
            buffer.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_LENGTH_DELIMITED = 2
        const val WIRE_FIXED32 = 5

        fun varint(value: Long): ByteArray {
            val out = ByteArrayOutputStream()
            var v = value
            while (true) {
                if (v and 0x7FL.inv() == 0L) {
                    out.write(v.toInt())
                    return out.toByteArray()
                }
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
        }
    }
}

/**
 * A decoded protobuf message. Values are kept by field number; unknown fields
 * are kept as well and simply never queried, so newer TV firmware that adds
 * fields does not break decoding.
 */
class ProtoMessage private constructor(private val fields: Map<Int, List<Any>>) {

    fun has(field: Int): Boolean = fields.containsKey(field)

    fun long(field: Int): Long = fields[field]?.lastOrNull { it is Long } as? Long ?: 0L

    fun int(field: Int): Int = long(field).toInt()

    fun bool(field: Int): Boolean = long(field) != 0L

    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull { it is ByteArray } as? ByteArray

    fun string(field: Int): String = bytes(field)?.toString(Charsets.UTF_8) ?: ""

    fun message(field: Int): ProtoMessage? = bytes(field)?.let(::parse)

    fun messages(field: Int): List<ProtoMessage> =
        fields[field].orEmpty().filterIsInstance<ByteArray>().map(::parse)

    val fieldNumbers: Set<Int> get() = fields.keys

    companion object {
        fun parse(data: ByteArray): ProtoMessage {
            val fields = LinkedHashMap<Int, MutableList<Any>>()
            var pos = 0

            fun readVarint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (pos >= data.size) throw ProtocolException("Truncated varint")
                    val b = data[pos++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                    if (shift >= 64) throw ProtocolException("Varint too long")
                }
            }

            while (pos < data.size) {
                val key = readVarint()
                val field = (key ushr 3).toInt()
                if (field <= 0) throw ProtocolException("Invalid field number $field")
                val value: Any = when (val wireType = (key and 7).toInt()) {
                    ProtoWriter.WIRE_VARINT -> readVarint()
                    ProtoWriter.WIRE_FIXED64 -> {
                        if (pos + 8 > data.size) throw ProtocolException("Truncated fixed64")
                        pos += 8
                        continue
                    }
                    ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                        val length = readVarint()
                        if (length < 0 || length > data.size - pos) {
                            throw ProtocolException("Invalid length $length")
                        }
                        val bytes = data.copyOfRange(pos, pos + length.toInt())
                        pos += length.toInt()
                        bytes
                    }
                    ProtoWriter.WIRE_FIXED32 -> {
                        if (pos + 4 > data.size) throw ProtocolException("Truncated fixed32")
                        pos += 4
                        continue
                    }
                    else -> throw ProtocolException("Unsupported wire type $wireType")
                }
                fields.getOrPut(field) { ArrayList(1) }.add(value)
            }
            return ProtoMessage(fields)
        }
    }
}

/**
 * Both protocol channels frame every message with a varint length prefix.
 * The TV sometimes sends the prefix and the payload in separate TLS records, so
 * reading must work on a stream, never on single reads.
 */
object ProtoFraming {
    private const val MAX_MESSAGE_SIZE = 1 shl 20

    fun write(output: OutputStream, payload: ByteArray) {
        // One write call, so prefix and payload end up in the same TLS record.
        output.write(ProtoWriter.varint(payload.size.toLong()) + payload)
        output.flush()
    }

    fun read(input: InputStream): ByteArray {
        var length = 0L
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("Connection closed by TV")
            length = length or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift >= 35) throw ProtocolException("Length prefix too long")
        }
        if (length > MAX_MESSAGE_SIZE) throw ProtocolException("Message too large: $length")
        val payload = ByteArray(length.toInt())
        var read = 0
        while (read < payload.size) {
            val n = input.read(payload, read, payload.size - read)
            if (n < 0) throw EOFException("Connection closed by TV")
            read += n
        }
        return payload
    }
}

class ProtocolException(message: String) : IOException(message)
