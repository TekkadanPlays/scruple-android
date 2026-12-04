package com.scruple.wallet.core.codec

import java.io.ByteArrayOutputStream

/**
 * Hex encoding/decoding helpers for Scruple protocol structures.
 */
object HexCodec {
    private val hexChars = "0123456789abcdef".toCharArray()

    fun encode(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    fun decode(hex: String): ByteArray {
        val clean = hex.trim().removePrefix("0x").removePrefix("0X")
        require(clean.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(clean.length / 2) { i ->
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character at index ${i * 2}" }
            ((hi shl 4) or lo).toByte()
        }
    }

    /** Strict hex decode without stripping `0x` prefixes (used for protocol/wallet fields). */
    fun decodeStrict(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(hex.length / 2) { i ->
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character at index ${i * 2}" }
            ((hi shl 4) or lo).toByte()
        }
    }
}

/**
 * Lexicographical unsigned byte-array comparison (matches Rust `[u8]::cmp`).
 */
fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
    val minLen = minOf(a.size, b.size)
    for (i in 0 until minLen) {
        val ua = a[i].toInt() and 0xFF
        val ub = b[i].toInt() and 0xFF
        if (ua != ub) return ua.compareTo(ub)
    }
    return a.size.compareTo(b.size)
}

/**
 * Typed codec errors mirroring `scruple/src/codec.rs` (`CodecError`).
 */
sealed class CodecException(message: String) : IllegalArgumentException(message) {
    class UnexpectedEof : CodecException("unexpected end of input")
    class NonCanonicalVarint : CodecException("non-canonical varint encoding")
    class VarintOverflow : CodecException("varint overflow")
    class TrailingBytes(val count: Int) : CodecException("trailing bytes after decode: $count")
    class OutOfBounds(detail: String) : CodecException("value out of bounds: $detail")
}

/**
 * Deterministic canonical binary encoder matching `scruple/src/codec.rs::Encoder`.
 */
class BinaryEncoder(initialCapacity: Int = 128) {
    private val buf = ByteArrayOutputStream(initialCapacity)

    fun size(): Int = buf.size()

    fun toByteArray(): ByteArray = buf.toByteArray()

    fun writeU8(value: Int) {
        buf.write(value and 0xFF)
    }

    fun writeU32Le(value: Long) {
        buf.write((value and 0xFF).toInt())
        buf.write(((value ushr 8) and 0xFF).toInt())
        buf.write(((value ushr 16) and 0xFF).toInt())
        buf.write(((value ushr 24) and 0xFF).toInt())
    }

    fun writeU32Le(value: Int) = writeU32Le(value.toLong() and 0xFFFF_FFFFL)

    fun writeU64Le(value: Long) {
        var v = value
        for (i in 0 until 8) {
            buf.write((v and 0xFF).toInt())
            v = v ushr 8
        }
    }

    fun writeBytes(bytes: ByteArray) {
        buf.write(bytes)
    }

    /** Canonical unsigned LEB128 varint (treats [value] as unsigned 64-bit). */
    fun writeVarint(value: Long) {
        var v = value
        while (true) {
            var byte = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) {
                byte = byte or 0x80
            }
            buf.write(byte)
            if (v == 0L) break
        }
    }

    fun writeVarint(value: Int) {
        require(value >= 0) { "Negative varint count: $value" }
        writeVarint(value.toLong())
    }
}

/**
 * Strict canonical binary decoder matching `scruple/src/codec.rs::Decoder`.
 * Rejects overlong/non-minimal varints, overflow, out-of-bounds slices, and trailing bytes.
 */
class BinaryDecoder(private val data: ByteArray) {
    private var pos: Int = 0

    fun remaining(): Int = (data.size - pos).coerceAtLeast(0)

    fun ensureEof() {
        val rem = remaining()
        if (rem != 0) throw CodecException.TrailingBytes(rem)
    }

    fun readU8(): Int {
        if (pos >= data.size) throw CodecException.UnexpectedEof()
        return data[pos++].toInt() and 0xFF
    }

    fun readU32Le(): Long {
        if (remaining() < 4) throw CodecException.UnexpectedEof()
        val b0 = (data[pos].toLong() and 0xFFL)
        val b1 = (data[pos + 1].toLong() and 0xFFL) shl 8
        val b2 = (data[pos + 2].toLong() and 0xFFL) shl 16
        val b3 = (data[pos + 3].toLong() and 0xFFL) shl 24
        pos += 4
        return b0 or b1 or b2 or b3
    }

    fun readU64Le(): Long {
        if (remaining() < 8) throw CodecException.UnexpectedEof()
        var out = 0L
        for (i in 0 until 8) {
            out = out or ((data[pos + i].toLong() and 0xFFL) shl (i * 8))
        }
        pos += 8
        return out
    }

    fun readExact(len: Int): ByteArray {
        if (len < 0 || remaining() < len) throw CodecException.UnexpectedEof()
        val slice = data.copyOfRange(pos, pos + len)
        pos += len
        return slice
    }

    /**
     * Reads canonical unsigned LEB128 varint as raw 64-bit pattern (use unsigned semantics for values > Long.MAX_VALUE).
     */
    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val byte = readU8()
            val low = (byte and 0x7F).toLong()
            // Reject non-canonical trailing zero byte (e.g. [0x80, 0x00]).
            if (shift > 0 && byte == 0) {
                throw CodecException.NonCanonicalVarint()
            }
            if (shift == 63 && low > 1L) {
                throw CodecException.VarintOverflow()
            }
            result = result or (low shl shift)
            if ((byte and 0x80) == 0) {
                return result
            }
            shift += 7
            if (shift > 63) {
                throw CodecException.VarintOverflow()
            }
        }
    }

    fun readVarintBounded(max: Long): Long {
        val v = readVarint()
        if (java.lang.Long.compareUnsigned(v, max) > 0) {
            throw CodecException.OutOfBounds("varint ${java.lang.Long.toUnsignedString(v)} > max $max")
        }
        return v
    }

    fun readVarintInt(max: Int): Int = readVarintBounded(max.toLong()).toInt()
}
