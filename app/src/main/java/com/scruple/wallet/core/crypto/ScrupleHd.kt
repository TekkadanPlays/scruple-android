package com.scruple.wallet.core.crypto

import com.scruple.wallet.core.codec.BinaryEncoder
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.model.KeyRecord
import com.scruple.wallet.core.params.ScrupleConstants
import java.util.Arrays

/**
 * Deterministic `scruple-hd-v1` HD key derivation (even indices = receive, odd indices = change).
 * Matches `scruple/src/crypto.rs::derive_child_seed` and `scruple/src/wallet.rs::derive_key_at`.
 */
object ScrupleHd {
    /**
     * Compute `child_seed = BLAKE3("scruple-hd-v1" || master_seed[64] || index_u32_le)`.
     */
    fun deriveChildSeed(masterSeed64: ByteArray, index: Long): ByteArray {
        require(masterSeed64.size == 64) { "BIP-39 master seed must be 64 bytes, got ${masterSeed64.size}" }
        require(index in 0L..0xFFFF_FFFFL) { "HD derivation index out of u32 range: $index" }
        val idxLe = BinaryEncoder(4).apply { writeU32Le(index) }.toByteArray()
        return Blake3.domainHash("scruple-hd-v1", masterSeed64, idxLe)
    }

    /**
     * Deterministically derive a [KeyRecord] at HD [index] using [backend].
     * Stores `address` in legacy `xsl1:<64-hex>` format for 100% desktop `wallet.json` compatibility.
     */
    fun deriveKeyAt(
        masterSeed64: ByteArray,
        index: Long,
        backend: SqisignBackend = NativeSqisignBackend,
    ): KeyRecord {
        val childSeed = deriveChildSeed(masterSeed64, index)
        var skBytes: ByteArray? = null
        return try {
            val (pk, sk) = backend.keypairFromSeed32(childSeed)
            skBytes = sk
            val addrHash = AddressCodec.addressHashFromPubkey(pk)
            KeyRecord(
                index = index,
                address = AddressCodec.formatLegacy(ScrupleConstants.ADDR_VERSION_SQISIGN_L1, addrHash),
                addrHashHex = HexCodec.encode(addrHash),
                pubkeyHex = HexCodec.encode(pk),
                secretKeyHex = HexCodec.encode(sk),
            )
        } finally {
            Arrays.fill(childSeed, 0)
            skBytes?.let { Arrays.fill(it, 0) }
        }
    }

    fun isReceiveIndex(index: Long): Boolean = (index and 1L) == 0L
    fun isChangeIndex(index: Long): Boolean = (index and 1L) == 1L
}
