package com.scruple.wallet.core.model

import com.scruple.wallet.core.codec.HexCodec
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.IntArraySerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Serializes a [ByteArray] as a JSON array of unsigned integers `[0..255]`, matching Rust
 * `serde_json`'s default encoding of `[u8; 32]` (`Hash32`) in `Utxo.txid`, `Output.addr_hash`,
 * `SpendableUtxo`, and `PartialTx`.
 */
object ByteArrayAsIntListSerializer : KSerializer<ByteArray> {
    private val delegate = IntArraySerializer()
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: ByteArray) {
        val ints = IntArray(value.size) { i -> value[i].toInt() and 0xFF }
        delegate.serialize(encoder, ints)
    }

    override fun deserialize(decoder: Decoder): ByteArray {
        val ints = delegate.deserialize(decoder)
        return ByteArray(ints.size) { i ->
            val v = ints[i]
            require(v in 0..255) { "Byte value out of u8 range (0..255): $v" }
            v.toByte()
        }
    }
}

/**
 * Serializes a [ByteArray] as a lowercase hex string (used for `MultisigDescriptor.pubkeys`).
 */
object HexByteArraySerializer : KSerializer<ByteArray> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("HexByteArray", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ByteArray) {
        encoder.encodeString(HexCodec.encode(value))
    }

    override fun deserialize(decoder: Decoder): ByteArray {
        return HexCodec.decodeStrict(decoder.decodeString().trim())
    }
}
