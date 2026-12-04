package com.scruple.wallet.core.model

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.codec.ProtocolCodec
import com.scruple.wallet.core.codec.compareUnsignedBytes
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.core.tx.Sighash
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Legacy scaffold placeholder retained for backward compatibility with `ScrupleRepository` & `HexCodecTest`.
 */
@Serializable
data class BalanceSummary(
    val confirmedAtomic: Long = 0L,
    val unconfirmedAtomic: Long = 0L,
    val immatureAtomic: Long = 0L,
)

/**
 * Compact positional UTXO pointer `(block_height, tx_index, out_index)`.
 * Canonical ordering: lexicographical ascending on `(height, txIndex, outIndex)`.
 */
@Serializable
data class OutPoint(
    val height: Long,
    @SerialName("tx_index")
    val txIndex: Int,
    @SerialName("out_index")
    val outIndex: Int,
) : Comparable<OutPoint> {
    override fun compareTo(other: OutPoint): Int {
        val h = java.lang.Long.compareUnsigned(height, other.height)
        if (h != 0) return h
        val t = Integer.compareUnsigned(txIndex, other.txIndex)
        if (t != 0) return t
        return Integer.compareUnsigned(outIndex, other.outIndex)
    }

    fun toKeyString(): String = "$height:$txIndex:$outIndex"

    companion object {
        fun parse(s: String): OutPoint {
            val parts = s.trim().split(':')
            require(parts.size == 3) { "Invalid OutPoint format '$s' (expected height:tx_index:out_index)" }
            return OutPoint(
                height = parts[0].toLong(),
                txIndex = parts[1].toInt(),
                outIndex = parts[2].toInt(),
            )
        }
    }
}

/** Alias used by tx builder callers. */
typealias TxInput = OutPoint

/**
 * Fixed-format transaction output: 1-byte address version + 32-byte address hash + varint amount.
 * Serializes `addr_hash` as `[0..255]` int array in JSON to match Rust `serde_json`.
 */
@Serializable
data class TxOutput(
    @SerialName("addr_version")
    val addrVersion: Int,
    @SerialName("addr_hash")
    @Serializable(with = ByteArrayAsIntListSerializer::class)
    val addrHash: ByteArray,
    val amount: Long,
) : Comparable<TxOutput> {
    init {
        require(addrHash.size == ScrupleConstants.HASH_LEN) {
            "Output addrHash must be 32 bytes, got ${addrHash.size}"
        }
    }

    override fun compareTo(other: TxOutput): Int {
        val v = addrVersion.compareTo(other.addrVersion)
        if (v != 0) return v
        val h = compareUnsignedBytes(addrHash, other.addrHash)
        if (h != 0) return h
        return java.lang.Long.compareUnsigned(amount, other.amount)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TxOutput) return false
        return addrVersion == other.addrVersion &&
            addrHash.contentEquals(other.addrHash) &&
            amount == other.amount
    }

    override fun hashCode(): Int {
        var r = addrVersion
        r = 31 * r + addrHash.contentHashCode()
        r = 31 * r + amount.hashCode()
        return r
    }

    companion object {
        fun v1(addrHash: ByteArray, amount: Long) = TxOutput(ScrupleConstants.ADDR_VERSION_SQISIGN_L1, addrHash.copyOf(), amount)
        fun v2(addrHash: ByteArray, amount: Long) = TxOutput(ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1, addrHash.copyOf(), amount)
    }
}

/**
 * UTXO entry bound into the reorg-safe sighash (`scruple-sighash-v1`).
 * Serializes `txid` and `output.addr_hash` as `[0..255]` int arrays in JSON to match Rust `serde_json`.
 */
@Serializable
data class Utxo(
    @Serializable(with = ByteArrayAsIntListSerializer::class)
    val txid: ByteArray,
    val output: TxOutput,
    @SerialName("is_coinbase")
    val isCoinbase: Boolean,
) {
    init {
        require(txid.size == ScrupleConstants.HASH_LEN) { "Utxo txid must be 32 bytes" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Utxo) return false
        return txid.contentEquals(other.txid) && output == other.output && isCoinbase == other.isCoinbase
    }

    override fun hashCode(): Int {
        var r = txid.contentHashCode()
        r = 31 * r + output.hashCode()
        r = 31 * r + isCoinbase.hashCode()
        return r
    }
}

@Serializable
data class SpendableUtxo(
    val outpoint: OutPoint,
    val utxo: Utxo,
    val mature: Boolean,
)

/** Tagged, deduplicated transaction authorization entry (one per unique `(addr_version, addr_hash)` spent). */
sealed class TxAuth {
    abstract val addrVersion: Int
    abstract fun addrHash(): ByteArray
    abstract fun encodedLen(): Int
    abstract fun validateStructure()

    /** Version 1 single-key SQIsign Level 1 authorization (wire tag `1`, fixed 260 bytes). */
    data class SingleSig(
        val pubkey: ByteArray,
        val sig: ByteArray,
    ) : TxAuth() {
        init {
            require(pubkey.size == ScrupleConstants.PK_LEN) { "pubkey must be ${ScrupleConstants.PK_LEN} bytes" }
            require(sig.size == ScrupleConstants.SIG_LEN) { "sig must be ${ScrupleConstants.SIG_LEN} bytes" }
        }

        override val addrVersion: Int get() = ScrupleConstants.ADDR_VERSION_SQISIGN_L1
        override fun addrHash(): ByteArray = AddressCodec.addressHashFromPubkey(pubkey)
        override fun encodedLen(): Int = ScrupleConstants.MIN_TX_AUTH_BYTES
        override fun validateStructure() = Unit

        override fun equals(other: Any?): Boolean =
            other is SingleSig && pubkey.contentEquals(other.pubkey) && sig.contentEquals(other.sig)

        override fun hashCode(): Int = 31 * pubkey.contentHashCode() + sig.contentHashCode()
    }

    /** Version 2 native M-of-N SQIsign Level 1 multisig authorization (wire tag `2`). */
    data class Multisig(
        val threshold: Int,
        val pubkeys: List<ByteArray>,
        val sigs: List<IndexedSig>,
    ) : TxAuth() {
        override val addrVersion: Int get() = ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1

        override fun addrHash(): ByteArray = AddressCodec.multisigAddressHash(threshold, pubkeys)

        override fun encodedLen(): Int =
            1 + 1 + 1 + pubkeys.size * ScrupleConstants.PK_LEN + 1 + sigs.size * (1 + ScrupleConstants.SIG_LEN)

        override fun validateStructure() {
            require(pubkeys.isNotEmpty() && pubkeys.size <= ScrupleConstants.MAX_MULTISIG_KEYS) {
                "multisig key count ${pubkeys.size} out of range 1..=${ScrupleConstants.MAX_MULTISIG_KEYS}"
            }
            require(threshold in 1..pubkeys.size) {
                "multisig threshold $threshold out of range 1..=${pubkeys.size}"
            }
            for (i in pubkeys.indices) {
                require(pubkeys[i].size == ScrupleConstants.PK_LEN) { "pubkey[$i] must be 83 bytes" }
                if (i > 0 && compareUnsignedBytes(pubkeys[i - 1], pubkeys[i]) >= 0) {
                    throw IllegalArgumentException("multisig pubkeys must be strictly sorted ascending without duplicates")
                }
            }
            require(sigs.size == threshold) {
                "multisig signature count ${sigs.size} != threshold $threshold"
            }
            for (i in sigs.indices) {
                val idx = sigs[i].signerIndex
                require(idx in 0 until pubkeys.size) {
                    "multisig signer index $idx >= key count ${pubkeys.size}"
                }
                if (i > 0 && sigs[i - 1].signerIndex >= idx) {
                    throw IllegalArgumentException("multisig signer indices must be strictly sorted ascending without duplicates")
                }
                require(sigs[i].sig.size == ScrupleConstants.SIG_LEN) { "sig[$i] must be 176 bytes" }
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Multisig) return false
            if (threshold != other.threshold || pubkeys.size != other.pubkeys.size || sigs != other.sigs) return false
            return pubkeys.indices.all { pubkeys[it].contentEquals(other.pubkeys[it]) }
        }

        override fun hashCode(): Int {
            var r = threshold
            for (pk in pubkeys) r = 31 * r + pk.contentHashCode()
            r = 31 * r + sigs.hashCode()
            return r
        }
    }
}

data class IndexedSig(
    val signerIndex: Int,
    val sig: ByteArray,
) {
    init {
        require(sig.size == ScrupleConstants.SIG_LEN) { "sig must be ${ScrupleConstants.SIG_LEN} bytes" }
    }

    override fun equals(other: Any?): Boolean =
        other is IndexedSig && signerIndex == other.signerIndex && sig.contentEquals(other.sig)

    override fun hashCode(): Int = 31 * signerIndex + sig.contentHashCode()
}

data class Transaction(
    val coinbaseHeight: Long?,
    val inputs: List<OutPoint>,
    val outputs: List<TxOutput>,
    val auth: List<TxAuth>,
) {
    val isCoinbase: Boolean get() = coinbaseHeight != null

    fun toBytes(): ByteArray = ProtocolCodec.encodeTransaction(this)
    fun toBodyBytes(): ByteArray = ProtocolCodec.encodeTransactionBody(this)
    fun txid(): ByteArray = Sighash.computeTxId(this)
    fun txidHex(): String = HexCodec.encode(txid())
    fun wtxid(): ByteArray = Sighash.computeWtxId(this)
    fun wtxidHex(): String = HexCodec.encode(wtxid())
    fun sighash(spentUtxos: List<Utxo>): ByteArray = Sighash.computeSighash(this, spentUtxos)

    companion object {
        fun newCoinbase(height: Long, rewardAddrHash: ByteArray, amount: Long): Transaction =
            newCoinbaseTo(height, ScrupleConstants.ADDR_VERSION_SQISIGN_L1, rewardAddrHash, amount)

        fun newCoinbaseTo(
            height: Long,
            rewardVersion: Int,
            rewardAddrHash: ByteArray,
            amount: Long,
        ): Transaction = Transaction(
            coinbaseHeight = height,
            inputs = emptyList(),
            outputs = listOf(TxOutput(rewardVersion, rewardAddrHash.copyOf(), amount)),
            auth = emptyList(),
        )

        fun fromBytes(bytes: ByteArray): Transaction = ProtocolCodec.decodeTransaction(bytes)
    }
}

data class RbfShrinkProof(
    val oldTxid: ByteArray,
    val auth: TxAuth,
) {
    init {
        require(oldTxid.size == ScrupleConstants.HASH_LEN) { "oldTxid must be 32 bytes" }
    }

    fun toBytes(): ByteArray = ProtocolCodec.encodeRbfShrinkProof(this)

    override fun equals(other: Any?): Boolean =
        other is RbfShrinkProof && oldTxid.contentEquals(other.oldTxid) && auth == other.auth

    override fun hashCode(): Int = 31 * oldTxid.contentHashCode() + auth.hashCode()
}

data class TxBump(
    val tx: Transaction,
    val shrinkProofs: List<RbfShrinkProof>,
) {
    fun toBytes(): ByteArray = ProtocolCodec.encodeTxBump(this)

    companion object {
        fun fromBytes(bytes: ByteArray): TxBump = ProtocolCodec.decodeTxBump(bytes)
    }
}

data class DoubleSpendProof(
    val outpoint: OutPoint,
    val originalTxid: ByteArray,
    val conflictingTx: Transaction,
) {
    init {
        require(originalTxid.size == ScrupleConstants.HASH_LEN) { "originalTxid must be 32 bytes" }
    }

    fun toBytes(): ByteArray = ProtocolCodec.encodeDoubleSpendProof(this)

    override fun equals(other: Any?): Boolean =
        other is DoubleSpendProof &&
            outpoint == other.outpoint &&
            originalTxid.contentEquals(other.originalTxid) &&
            conflictingTx == other.conflictingTx

    override fun hashCode(): Int {
        var r = outpoint.hashCode()
        r = 31 * r + originalTxid.contentHashCode()
        r = 31 * r + conflictingTx.hashCode()
        return r
    }

    companion object {
        fun fromBytes(bytes: ByteArray): DoubleSpendProof = ProtocolCodec.decodeDoubleSpendProof(bytes)
    }
}

/** Fixed 85-byte Scruple block header. */
data class BlockHeader(
    val version: Int,
    val prevHash: ByteArray,
    val merkleRoot: ByteArray,
    val timestamp: Long,
    val targetBits: Long,
    val nonce: Long,
) {
    init {
        require(prevHash.size == ScrupleConstants.HASH_LEN) { "prevHash must be 32 bytes" }
        require(merkleRoot.size == ScrupleConstants.HASH_LEN) { "merkleRoot must be 32 bytes" }
    }

    fun toBytes(): ByteArray = ProtocolCodec.encodeBlockHeader(this)

    /** Canonical 32-byte block identifier (`BLAKE3("scruple-header-v1" || header[0..85])`). */
    fun blockHash(): ByteArray = Blake3.domainHash("scruple-header-v1", toBytes())

    fun blockHashHex(): String = HexCodec.encode(blockHash())

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BlockHeader) return false
        return version == other.version &&
            prevHash.contentEquals(other.prevHash) &&
            merkleRoot.contentEquals(other.merkleRoot) &&
            timestamp == other.timestamp &&
            (targetBits and 0xFFFF_FFFFL) == (other.targetBits and 0xFFFF_FFFFL) &&
            nonce == other.nonce
    }

    override fun hashCode(): Int {
        var r = version
        r = 31 * r + prevHash.contentHashCode()
        r = 31 * r + merkleRoot.contentHashCode()
        r = 31 * r + timestamp.hashCode()
        r = 31 * r + (targetBits and 0xFFFF_FFFFL).hashCode()
        r = 31 * r + nonce.hashCode()
        return r
    }

    companion object {
        fun fromBytes(bytes: ByteArray): BlockHeader = ProtocolCodec.decodeBlockHeader(bytes)
    }
}

data class Block(
    val header: BlockHeader,
    val transactions: List<Transaction>,
) {
    fun toBytes(): ByteArray = ProtocolCodec.encodeBlock(this)

    companion object {
        fun fromBytes(bytes: ByteArray): Block = ProtocolCodec.decodeBlock(bytes)
    }
}

// ---------------------------------------------------------------------------
// Desktop-compatible Wallet & Multisig JSON Models (`scruple/src/wallet.rs`)
// ---------------------------------------------------------------------------

@Serializable
enum class TxDirection {
    @SerialName("sent")
    SENT,
    @SerialName("received")
    RECEIVED,
    @SerialName("mined")
    MINED,
}

@Serializable
data class TxHistoryEntry(
    @SerialName("txid_hex")
    val txidHex: String,
    val direction: TxDirection,
    @SerialName("recipient_address")
    val recipientAddress: String,
    val amount: Long,
    val fee: Long,
    val timestamp: Long,
    val confirmed: Boolean,
    @SerialName("spent_outpoints")
    val spentOutpoints: List<OutPoint> = emptyList(),
)

/**
 * Single derived (or legacy) SQIsign key record inside `wallet.json`.
 * `address` MUST remain in legacy `xsl1:<64-hex>` format for desktop compatibility.
 */
@Serializable
data class KeyRecord(
    val index: Long? = null,
    val address: String,
    @SerialName("addr_hash_hex")
    val addrHashHex: String,
    @SerialName("pubkey_hex")
    val pubkeyHex: String,
    @SerialName("secret_key_hex")
    val secretKeyHex: String,
) {
    val isChange: Boolean get() = index != null && (index and 1L) == 1L

    fun addrHashBytes(): ByteArray {
        val raw = HexCodec.decodeStrict(addrHashHex)
        require(raw.size == ScrupleConstants.HASH_LEN) { "addr_hash_hex must be 32 bytes" }
        return raw
    }

    fun pubkeyBytes(): ByteArray {
        val raw = HexCodec.decodeStrict(pubkeyHex)
        require(raw.size == ScrupleConstants.PK_LEN) { "pubkey_hex must be ${ScrupleConstants.PK_LEN} bytes" }
        return raw
    }

    fun secretKeyBytes(): ByteArray = HexCodec.decodeStrict(secretKeyHex)

    fun bech32mAddress(network: Network): String =
        AddressCodec.formatBech32m(network, ScrupleConstants.ADDR_VERSION_SQISIGN_L1, addrHashBytes())
}

@Serializable
data class WalletFileEnvelope(
    val version: Int = ScrupleConstants.WALLET_FORMAT_VERSION,
    val encrypted: Boolean,
    val kdf: String? = null,
    @SerialName("kdf_m_cost")
    val kdfMCost: Int? = null,
    @SerialName("kdf_t_cost")
    val kdfTCost: Int? = null,
    @SerialName("kdf_p_cost")
    val kdfPCost: Int? = null,
    @SerialName("salt_hex")
    val saltHex: String? = null,
    @SerialName("nonce_hex")
    val nonceHex: String? = null,
    @SerialName("ciphertext_hex")
    val ciphertextHex: String? = null,
    val wallet: WalletData? = null,
)

/**
 * Exact desktop-compatible `Wallet` JSON payload (`scruple/src/wallet.rs::Wallet`).
 */
@Serializable
data class WalletData(
    @SerialName("master_seed_hex")
    val masterSeedHex: String? = null,
    @SerialName("next_index")
    val nextIndex: Long = 0L,
    @SerialName("next_receive_index")
    val nextReceiveIndex: Long = 0L,
    @SerialName("next_change_index")
    val nextChangeIndex: Long = 0L,
    val keys: List<KeyRecord> = emptyList(),
    @SerialName("pending_spent")
    val pendingSpent: Set<OutPoint> = emptySet(),
    @SerialName("tx_history")
    val txHistory: List<TxHistoryEntry> = emptyList(),
    @SerialName("frozen_outpoints")
    val frozenOutpoints: Set<OutPoint> = emptySet(),
    val labels: Map<String, String> = emptyMap(),
    @SerialName("pending_tx_raw")
    val pendingTxRaw: Map<String, String> = emptyMap(),
    @SerialName("tx_statuses")
    val txStatuses: Map<String, String> = emptyMap(),
) {
    val isHd: Boolean get() = masterSeedHex != null

    fun decodeMasterSeed(): ByteArray? {
        val hex = masterSeedHex ?: return null
        val raw = HexCodec.decodeStrict(hex)
        require(raw.size == 64) { "master_seed_hex must decode to 64 bytes" }
        return raw
    }

    fun addressHashes(): List<ByteArray> = keys.map { it.addrHashBytes() }

    fun getLabel(key: String): String? {
        labels[key]?.let { return it }
        return labels[normalizeLabelKey(key)]
    }

    fun withLabel(key: String, label: String): WalletData {
        val norm = normalizeLabelKey(key)
        val trimmed = label.trim()
        val updated = labels.toMutableMap()
        if (key != norm) updated.remove(key)
        if (trimmed.isEmpty()) updated.remove(norm) else updated[norm] = trimmed
        return copy(labels = updated)
    }

    fun withFrozen(op: OutPoint, frozen: Boolean): WalletData {
        val updated = frozenOutpoints.toMutableSet()
        if (frozen) updated.add(op) else updated.remove(op)
        return copy(frozenOutpoints = updated)
    }

    /**
     * Validate every `KeyRecord` and migrate legacy HD indices identically to `Wallet::validate_and_normalize`.
     */
    fun validateAndNormalize(): WalletData {
        decodeMasterSeed()
        keys.forEachIndexed { i, rec ->
            val pk = try {
                rec.pubkeyBytes()
            } catch (e: Exception) {
                throw IllegalArgumentException("corrupt wallet key[$i] pubkey: ${e.message}", e)
            }
            val addrHash = try {
                rec.addrHashBytes()
            } catch (e: Exception) {
                throw IllegalArgumentException("corrupt wallet key[$i] addr_hash: ${e.message}", e)
            }
            val expectedHash = AddressCodec.addressHashFromPubkey(pk)
            require(addrHash.contentEquals(expectedHash)) {
                "corrupt wallet key[$i]: addr_hash_hex does not match pubkey_hex"
            }
            val expectedAddr = AddressCodec.formatLegacy(ScrupleConstants.ADDR_VERSION_SQISIGN_L1, addrHash)
            require(rec.address == expectedAddr) {
                "corrupt wallet key[$i]: address '${rec.address}' does not match derived address '$expectedAddr'"
            }
            try {
                rec.secretKeyBytes()
            } catch (e: Exception) {
                throw IllegalArgumentException("corrupt wallet key[$i] secret key: ${e.message}", e)
            }
        }

        var nextRecv = nextReceiveIndex
        var nextChg = nextChangeIndex
        var nextIdx = nextIndex

        if (isHd) {
            val maxEven = keys.mapNotNull { it.index }.filter { (it and 1L) == 0L }.maxOrNull()
            val maxOdd = keys.mapNotNull { it.index }.filter { (it and 1L) == 1L }.maxOrNull()
            val legacyMissing = nextChg == 0L && (nextRecv == 0L || keys.isNotEmpty())
            if (legacyMissing) {
                val minEvenFromKeys = if (maxEven != null) checkedAddU32(maxEven, 2L) else 0L
                val minEvenFromNext = if ((nextIdx and 1L) == 0L) nextIdx else checkedAddU32(nextIdx, 1L)
                nextRecv = maxOf(minEvenFromKeys, minEvenFromNext)

                val minOddFromKeys = if (maxOdd != null) checkedAddU32(maxOdd, 2L) else 1L
                val minOddFromNext = if ((nextIdx and 1L) == 1L) nextIdx else checkedAddU32(nextIdx, 1L)
                nextChg = maxOf(minOddFromKeys, minOddFromNext)
            } else {
                if ((nextRecv and 1L) != 0L) nextRecv = checkedAddU32(nextRecv, 1L)
                if ((nextChg and 1L) != 1L) nextChg = checkedAddU32(nextChg, 1L)
                if (nextRecv == 0L && maxEven != null) {
                    nextRecv = checkedAddU32(maxEven, 2L)
                }
            }
            nextIdx = maxOf(nextRecv, nextChg)
        } else {
            val maxIdx = keys.mapNotNull { it.index }.maxOrNull()
            if (maxIdx != null) {
                val minNext = checkedAddU32(maxIdx, 1L)
                if (nextIdx < minNext) nextIdx = minNext
            }
        }

        return copy(
            nextIndex = nextIdx,
            nextReceiveIndex = nextRecv,
            nextChangeIndex = nextChg,
        )
    }

    companion object {
        const val U32_MAX: Long = 0xFFFF_FFFFL

        fun checkedAddU32(a: Long, b: Long): Long {
            val sum = a + b
            require(sum in 0L..U32_MAX) { "HD index overflow" }
            return sum
        }

        fun normalizeLabelKey(key: String): String {
            val trimmed = key.trim()
            val lower = trimmed.lowercase()
            return if (lower.startsWith("xsl1:") ||
                lower.startsWith("xsl2:") ||
                lower.startsWith("xsl1") ||
                lower.startsWith("txsl1") ||
                lower.startsWith("dxsl1")
            ) {
                lower
            } else {
                trimmed
            }
        }
    }
}

/**
 * Canonical M-of-N SQIsign multisig descriptor (`scruple/src/wallet.rs::MultisigDescriptor`).
 */
@Serializable
data class MultisigConfig(
    val threshold: Int,
    val pubkeys: List<@Serializable(with = HexByteArraySerializer::class) ByteArray>,
) {
    fun validate() {
        AddressCodec.multisigAddressHash(threshold, pubkeys)
    }

    fun addrHash(): ByteArray = AddressCodec.multisigAddressHash(threshold, pubkeys)

    fun legacyAddress(): String =
        AddressCodec.formatLegacy(ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1, addrHash())

    fun bech32mAddress(network: Network): String =
        AddressCodec.formatBech32m(network, ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1, addrHash())

    fun authEncodedLen(): Int =
        1 + 1 + 1 + pubkeys.size * ScrupleConstants.PK_LEN + 1 + threshold * (1 + ScrupleConstants.SIG_LEN)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MultisigConfig) return false
        if (threshold != other.threshold || pubkeys.size != other.pubkeys.size) return false
        return pubkeys.indices.all { pubkeys[it].contentEquals(other.pubkeys[it]) }
    }

    override fun hashCode(): Int {
        var r = threshold
        for (pk in pubkeys) r = 31 * r + pk.contentHashCode()
        return r
    }

    companion object {
        /** Create a canonical descriptor sorting pubkeys strictly ascending. */
        fun create(threshold: Int, pubkeys: List<ByteArray>): MultisigConfig {
            val sorted = pubkeys.map { it.copyOf() }.sortedWith { a, b -> compareUnsignedBytes(a, b) }
            val cfg = MultisigConfig(threshold = threshold, pubkeys = sorted)
            cfg.validate()
            return cfg
        }

        fun fromHex(threshold: Int, pubkeyHexes: List<String>): MultisigConfig {
            val pks = pubkeyHexes.map { h ->
                val raw = HexCodec.decodeStrict(h.trim())
                require(raw.size == ScrupleConstants.PK_LEN) {
                    "pubkey must be exactly ${ScrupleConstants.PK_LEN} bytes (${ScrupleConstants.PK_LEN * 2} hex chars), got ${raw.size}"
                }
                raw
            }
            return create(threshold, pks)
        }
    }
}

@Serializable
data class PartialInput(
    val outpoint: OutPoint,
    val utxo: Utxo,
)

@Serializable
data class PartialSig(
    @SerialName("addr_hash_hex")
    val addrHashHex: String,
    @SerialName("pubkey_hex")
    val pubkeyHex: String,
    @SerialName("sig_hex")
    val sigHex: String,
)

/**
 * Offline-cosignable unsigned transaction bundle (`partial.json`), 100% compatible with desktop `scruple`.
 */
@Serializable
data class PartialTx(
    @SerialName("spent_inputs")
    val spentInputs: List<PartialInput>,
    val outputs: List<TxOutput>,
    @SerialName("multisig_descriptors")
    val multisigDescriptors: List<MultisigConfig>,
    val signatures: List<PartialSig> = emptyList(),
) {
    fun inputs(): List<OutPoint> = spentInputs.map { it.outpoint }
    fun spentUtxos(): List<Utxo> = spentInputs.map { it.utxo }
    fun unsignedTx(): Transaction = Transaction(
        coinbaseHeight = null,
        inputs = inputs(),
        outputs = outputs,
        auth = emptyList(),
    )
    fun txid(): ByteArray = unsignedTx().txid()
}

// ---------------------------------------------------------------------------
// UI / Domain Helper Models
// ---------------------------------------------------------------------------

data class AddressInfo(
    val index: Long?,
    val isChange: Boolean,
    val legacyAddress: String,
    val bech32mAddress: String,
    val addrHashHex: String,
    val pubkeyHex: String,
    val label: String? = null,
    val isUsed: Boolean = false,
    val balanceGrains: Long = 0L,
)

enum class FeeTier(val label: String) {
    MIN("Min"),
    NORMAL("Normal"),
    PRIORITY("Priority"),
    CUSTOM("Custom"),
}

data class FeeEstimate(
    val tier: FeeTier,
    val rateGrainsPerByte: Long,
    val estimatedBytes: Int,
    val estimatedFeeGrains: Long,
)

data class FeeRatePresets(
    val min: Long = ScrupleConstants.MIN_RELAY_FEE_PER_BYTE,
    val normal: Long = 2L,
    val priority: Long = 5L,
    val mempoolTxs: Int = 0,
)

data class TxBuildPreview(
    val exactBytes: Int,
    val fee: Long,
    val effectiveFeeRate: Double,
    val sendAmount: Long,
    val changeAmount: Long,
    val changeAbsorbedAsFee: Long,
    val inputCount: Int,
    val outputCount: Int,
)

data class UnconfirmedTxInfo(
    val txidHex: String,
    val direction: String,
    val walletInputs: List<OutPoint>,
    val walletOutputTotal: Long,
)

data class BalanceBreakdown(
    val spendable: Long = 0L,
    val frozen: Long = 0L,
    val immature: Long = 0L,
    val pendingOutgoing: Long = 0L,
    val utxoCount: Int = 0,
    val unconfirmedChange: Long = 0L,
    val unconfirmedReceived: Long = 0L,
    val unconfirmedTxCount: Int = 0,
) {
    val total: Long get() = spendable + frozen + immature + pendingOutgoing
    val unconfirmedIncoming: Long get() = unconfirmedChange + unconfirmedReceived
    val estimatedAfterConfirm: Long get() = spendable + unconfirmedIncoming
}

data class RescanSummary(
    val derivedKeys: Int = 0,
    val matchedUtxos: Int = 0,
    val totalBalance: Long = 0L,
    val highestUsedIndex: Long? = null,
)
