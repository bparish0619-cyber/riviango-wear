package com.riviango.gen2

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal, zero-dependency Protobuf wire-format encoder and bounded decoder.
 *
 * Keeps Wear OS APK size small (avoiding protobuf-java / protobuf-javalite bloat)
 * while matching proto3 wire serialization rules used by Rivian Gen 2 / R2 BLE
 * Phone Key handshakes and Parallax signed commands.
 */
object ProtoWire {

    const val WIRE_VARINT = 0
    const val WIRE_FIXED64 = 1
    const val WIRE_LENGTH_DELIMITED = 2
    const val WIRE_FIXED32 = 5

    private const val MAX_FIELD_NUMBER = (1 shl 29) - 1

    sealed interface Value {
        data class Varint(val value: Long) : Value
        data class Bytes(val value: ByteArray) : Value {
            override fun equals(other: Any?): Boolean =
                this === other || (other is Bytes && value.contentEquals(other.value))
            override fun hashCode(): Int = value.contentHashCode()
        }
        data class Fixed32(val value: ByteArray) : Value {
            fun asFloat(): Float = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).float
            fun asInt(): Int = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).int
            override fun equals(other: Any?): Boolean =
                this === other || (other is Fixed32 && value.contentEquals(other.value))
            override fun hashCode(): Int = value.contentHashCode()
        }
        data class Fixed64(val value: ByteArray) : Value {
            override fun equals(other: Any?): Boolean =
                this === other || (other is Fixed64 && value.contentEquals(other.value))
            override fun hashCode(): Int = value.contentHashCode()
        }
    }

    fun encodeVarint(value: Long): ByteArray {
        require(value >= 0L) { "varint cannot encode a negative value: $value" }
        val out = ByteArrayOutputStream(10)
        var v = value
        while (true) {
            val b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) {
                out.write(b or 0x80)
            } else {
                out.write(b)
                return out.toByteArray()
            }
        }
    }

    fun encodeVarint(value: Int): ByteArray = encodeVarint(value.toLong())

    fun fieldVarint(field: Int, value: Long): ByteArray {
        validateFieldNumber(field)
        return concat(
            encodeVarint((field.toLong() shl 3) or WIRE_VARINT.toLong()),
            encodeVarint(value),
        )
    }

    fun fieldVarint(field: Int, value: Int): ByteArray = fieldVarint(field, value.toLong())

    fun fieldBool(field: Int, value: Boolean): ByteArray = fieldVarint(field, if (value) 1L else 0L)

    fun fieldBytes(field: Int, payload: ByteArray): ByteArray {
        validateFieldNumber(field)
        return concat(
            encodeVarint((field.toLong() shl 3) or WIRE_LENGTH_DELIMITED.toLong()),
            encodeVarint(payload.size.toLong()),
            payload,
        )
    }

    fun fieldString(field: Int, value: String): ByteArray =
        fieldBytes(field, value.toByteArray(Charsets.UTF_8))

    fun fieldFloat(field: Int, value: Float): ByteArray {
        validateFieldNumber(field)
        val raw = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array()
        return concat(
            encodeVarint((field.toLong() shl 3) or WIRE_FIXED32.toLong()),
            raw,
        )
    }

    fun concat(vararg parts: ByteArray): ByteArray {
        var total = 0
        for (p in parts) total += p.size
        val result = ByteArray(total)
        var pos = 0
        for (p in parts) {
            System.arraycopy(p, 0, result, pos, p.size)
            pos += p.size
        }
        return result
    }

    /**
     * Bounded protobuf wire decoder matching `protocol.py`'s `parse_fields`.
     */
    fun parseFields(data: ByteArray): Map<Int, List<Value>> {
        val fields = LinkedHashMap<Int, MutableList<Value>>()
        var offset = 0

        fun readVarint(): Long {
            var value = 0L
            var shift = 0
            while (shift < 70) {
                if (offset >= data.size) {
                    throw IllegalArgumentException("truncated protobuf varint")
                }
                val b = data[offset++].toInt() and 0xFF
                if (shift == 63 && b > 1) {
                    throw IllegalArgumentException("protobuf varint overflow")
                }
                value = value or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) {
                    return value
                }
                shift += 7
            }
            throw IllegalArgumentException("protobuf varint overflow")
        }

        while (offset < data.size) {
            val tag = readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 0x7L).toInt()
            if (field <= 0 || field > MAX_FIELD_NUMBER) {
                throw IllegalArgumentException("invalid protobuf field number: $field")
            }
            val parsed: Value = when (wire) {
                WIRE_VARINT -> Value.Varint(readVarint())
                WIRE_FIXED64 -> {
                    if (offset + 8 > data.size) throw IllegalArgumentException("truncated fixed64 field $field")
                    val slice = data.copyOfRange(offset, offset + 8)
                    offset += 8
                    Value.Fixed64(slice)
                }
                WIRE_LENGTH_DELIMITED -> {
                    val lenLong = readVarint()
                    if (lenLong < 0 || lenLong > data.size - offset) {
                        throw IllegalArgumentException("truncated length-delimited field $field")
                    }
                    val len = lenLong.toInt()
                    val slice = data.copyOfRange(offset, offset + len)
                    offset += len
                    Value.Bytes(slice)
                }
                WIRE_FIXED32 -> {
                    if (offset + 4 > data.size) throw IllegalArgumentException("truncated fixed32 field $field")
                    val slice = data.copyOfRange(offset, offset + 4)
                    offset += 4
                    Value.Fixed32(slice)
                }
                else -> throw IllegalArgumentException("unsupported protobuf wire type $wire")
            }
            fields.getOrPut(field) { mutableListOf() }.add(parsed)
        }
        return fields
    }

    fun singleValue(fields: Map<Int, List<Value>>, field: Int): Value? {
        val list = fields[field] ?: return null
        require(list.size <= 1) { "ambiguous repeated singular field $field" }
        return list.firstOrNull()
    }

    fun singleBytes(fields: Map<Int, List<Value>>, field: Int, default: ByteArray = ByteArray(0)): ByteArray {
        val v = singleValue(fields, field) ?: return default
        return (v as? Value.Bytes)?.value
            ?: throw IllegalArgumentException("field $field expected length-delimited bytes")
    }

    fun singleVarint(fields: Map<Int, List<Value>>, field: Int, default: Long = 0L): Long {
        val v = singleValue(fields, field) ?: return default
        return (v as? Value.Varint)?.value
            ?: throw IllegalArgumentException("field $field expected varint")
    }

    fun singleString(fields: Map<Int, List<Value>>, field: Int, default: String = ""): String {
        val v = singleValue(fields, field) ?: return default
        val bytes = (v as? Value.Bytes)?.value
            ?: throw IllegalArgumentException("field $field expected string bytes")
        return bytes.toString(Charsets.UTF_8)
    }

    private fun validateFieldNumber(field: Int) {
        require(field in 1..MAX_FIELD_NUMBER) { "invalid protobuf field number: $field" }
    }
}
