package com.scruple.wallet.network.dto

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Serializes and deserializes a [ByteArray] as a JSON array of unsigned integers in `0..255`.
 *
 * Matches Rust `serde_json` serialization of `[u8; N]` / `Vec<u8>` (such as `Utxo.txid` and
 * `Output.addr_hash` returned by the `utxos` JSON-RPC endpoint and `PartialTx` JSON).
 */
object ByteArrayAsIntListSerializer : KSerializer<ByteArray> {
    private val delegate = ListSerializer(Int.serializer())

    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: ByteArray) {
        val ints = ArrayList<Int>(value.size)
        for (b in value) {
            ints.add(b.toInt() and 0xFF)
        }
        encoder.encodeSerializableValue(delegate, ints)
    }

    override fun deserialize(decoder: Decoder): ByteArray {
        val ints = decoder.decodeSerializableValue(delegate)
        val out = ByteArray(ints.size)
        for (i in ints.indices) {
            val v = ints[i]
            if (v !in 0..255) {
                throw SerializationException(
                    "Expected unsigned byte integer in 0..255 at index $i, got $v"
                )
            }
            out[i] = v.toByte()
        }
        return out
    }
}

/**
 * Strict 32-byte (`Hash32`) serializer representing `[u8; 32]` as a JSON array of 32 unsigned
 * integers in `0..255`.
 */
object Hash32AsIntListSerializer : KSerializer<ByteArray> {
    override val descriptor: SerialDescriptor = ByteArrayAsIntListSerializer.descriptor

    override fun serialize(encoder: Encoder, value: ByteArray) {
        if (value.size != HASH32_BYTES) {
            throw SerializationException(
                "Expected exact $HASH32_BYTES bytes for Hash32, got ${value.size}"
            )
        }
        ByteArrayAsIntListSerializer.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): ByteArray {
        val bytes = ByteArrayAsIntListSerializer.deserialize(decoder)
        if (bytes.size != HASH32_BYTES) {
            throw SerializationException(
                "Expected exact $HASH32_BYTES bytes for Hash32, got ${bytes.size}"
            )
        }
        return bytes
    }

    const val HASH32_BYTES: Int = 32
}

private val HEX_CHARS = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7',
    '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
)

/** Converts a [ByteArray] to lowercase hexadecimal string. */
fun ByteArray.toLowerHex(): String {
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = HEX_CHARS[v ushr 4]
        out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(out)
}

/** Decodes an even-length hexadecimal string into a [ByteArray]. */
fun String.hexToBytes(): ByteArray {
    val clean = trim()
    require(clean.length % 2 == 0) { "Hex string must have even length, got ${clean.length}" }
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val hi = Character.digit(clean[i * 2], 16)
        val lo = Character.digit(clean[i * 2 + 1], 16)
        require(hi >= 0 && lo >= 0) { "Invalid hex character at position ${i * 2}" }
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}
