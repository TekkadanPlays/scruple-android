package com.scruple.wallet.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// 1. `info` — Chain, Mempool, Network & Node Health
// ---------------------------------------------------------------------------

@Serializable
data class ChainInfoDto(
    val height: Long,
    @SerialName("header_height")
    val headerHeight: Long,
    @SerialName("tip_hash")
    val tipHash: String,
    @SerialName("genesis_hash")
    val genesisHash: String,
    @SerialName("mempool_len")
    val mempoolLen: Int,
    @SerialName("mempool_bytes")
    val mempoolBytes: Long,
    @SerialName("utxo_count")
    val utxoCount: Int,
    @SerialName("pruned_below_height")
    val prunedBelowHeight: Long,
    @SerialName("next_target_bits")
    val nextTargetBits: String,
    val peers: List<String> = emptyList(),
    @SerialName("connected_peers")
    val connectedPeers: Int,
    @SerialName("ban_count")
    val banCount: Int,
    val network: String = "",
    @SerialName("coinbase_maturity")
    val coinbaseMaturity: Long = 0L,
    @SerialName("block_reward")
    val blockReward: Long = 0L,
    @SerialName("dust_floor")
    val dustFloor: Long = 0L,
    val txindex: Boolean = false,
    @SerialName("clock_skew_warnings")
    val clockSkewWarnings: Long = 0L,
    @SerialName("dsproof_count")
    val dsproofCount: Int = 0
)

// ---------------------------------------------------------------------------
// 2 & 3. `seen_addresses` (List<String>) and `utxos` (List<SpendableUtxoDto>)
// ---------------------------------------------------------------------------

@Serializable
data class OutPointDto(
    val height: Long,
    @SerialName("tx_index")
    val txIndex: Int,
    @SerialName("out_index")
    val outIndex: Int
) {
    /** Canonical outpoint string key matching wallet labels & `dsproofs` (`height:tx_index:out_index`). */
    val key: String
        get() = "$height:$txIndex:$outIndex"
}

/**
 * Consensus transaction output as serialized by Rust `serde_json`.
 *
 * CRITICAL: `addr_hash` serializes as a JSON array of 32 integers (`0..255`), NOT a hex string!
 */
@Serializable
data class OutputDto(
    @SerialName("addr_version")
    val addrVersion: Int,
    @SerialName("addr_hash")
    @Serializable(with = Hash32AsIntListSerializer::class)
    val addrHash: ByteArray,
    val amount: Long
) {
    val addrHashHex: String
        get() = addrHash.toLowerHex()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OutputDto) return false
        return addrVersion == other.addrVersion &&
            addrHash.contentEquals(other.addrHash) &&
            amount == other.amount
    }

    override fun hashCode(): Int {
        var result = addrVersion
        result = 31 * result + addrHash.contentHashCode()
        result = 31 * result + amount.hashCode()
        return result
    }
}

/**
 * Active UTXO entry as serialized by Rust `serde_json`.
 *
 * CRITICAL: `txid` serializes as a JSON array of 32 integers (`0..255`), NOT a hex string!
 */
@Serializable
data class UtxoDto(
    @Serializable(with = Hash32AsIntListSerializer::class)
    val txid: ByteArray,
    val output: OutputDto,
    @SerialName("is_coinbase")
    val isCoinbase: Boolean
) {
    val txidHex: String
        get() = txid.toLowerHex()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UtxoDto) return false
        return txid.contentEquals(other.txid) &&
            output == other.output &&
            isCoinbase == other.isCoinbase
    }

    override fun hashCode(): Int {
        var result = txid.contentHashCode()
        result = 31 * result + output.hashCode()
        result = 31 * result + isCoinbase.hashCode()
        return result
    }
}

@Serializable
data class SpendableUtxoDto(
    val outpoint: OutPointDto,
    val utxo: UtxoDto,
    val mature: Boolean
)

// ---------------------------------------------------------------------------
// 4. `address_history` — Paginated Wallet Transaction History
// ---------------------------------------------------------------------------

@Serializable
data class HistoryOutputDto(
    @SerialName("out_index")
    val outIndex: Int,
    @SerialName("addr_hash")
    val addrHash: String,
    val amount: Long
)

@Serializable
data class HistoryInputDto(
    val outpoint: OutPointDto,
    @SerialName("addr_hash")
    val addrHash: String,
    val amount: Long
)

@Serializable
data class AddressHistoryEntryDto(
    val txid: String,
    val direction: String,
    val amount: Long,
    val fee: Long,
    @SerialName("block_height")
    val blockHeight: Long? = null,
    val timestamp: Long? = null,
    val confirmations: Long,
    val coinbase: Boolean,
    @SerialName("wallet_outputs")
    val walletOutputs: List<HistoryOutputDto> = emptyList(),
    @SerialName("wallet_inputs")
    val walletInputs: List<HistoryInputDto> = emptyList(),
    @SerialName("external_outputs")
    val externalOutputs: List<HistoryOutputDto> = emptyList(),
    @SerialName("raw_hex")
    val rawHex: String = ""
)

// ---------------------------------------------------------------------------
// 5. `mempool` — Live Mempool Summary
// ---------------------------------------------------------------------------

@Serializable
data class MempoolEntryDto(
    val txid: String,
    val fee: Long,
    val bytes: Int,
    @SerialName("fee_per_byte")
    val feePerByte: Double,
    val inputs: Int,
    val outputs: Int
)

@Serializable
data class MempoolSummaryDto(
    val count: Int = 0,
    val bytes: Long = 0L,
    val txs: List<MempoolEntryDto> = emptyList()
)

// ---------------------------------------------------------------------------
// 6. `get_tx` — Detailed Transaction Lookup
// ---------------------------------------------------------------------------

@Serializable
data class DecodedInputDto(
    val height: Long,
    @SerialName("tx_index")
    val txIndex: Int,
    @SerialName("out_index")
    val outIndex: Int,
    val amount: Long? = null,
    val address: String? = null,
    @SerialName("addr_version")
    val addrVersion: Int? = null,
    @SerialName("addr_hash")
    val addrHash: String? = null
)

@Serializable
data class DecodedOutputDto(
    val index: Int,
    val address: String,
    @SerialName("addr_version")
    val addrVersion: Int,
    @SerialName("addr_hash")
    val addrHash: String,
    val amount: Long
)

@Serializable
data class TxDetailDto(
    val txid: String,
    val wtxid: String,
    val status: String,
    val confirmations: Long,
    @SerialName("block_height")
    val blockHeight: Long? = null,
    @SerialName("block_hash")
    val blockHash: String? = null,
    @SerialName("tx_index")
    val txIndex: Int? = null,
    val timestamp: Long? = null,
    @SerialName("is_coinbase")
    val isCoinbase: Boolean,
    val bytes: Int,
    val fee: Long? = null,
    @SerialName("fee_per_byte")
    val feePerByte: Double? = null,
    @SerialName("double_spend_detected")
    val doubleSpendDetected: Boolean = false,
    val inputs: List<DecodedInputDto> = emptyList(),
    val outputs: List<DecodedOutputDto> = emptyList(),
    @SerialName("raw_hex")
    val rawHex: String
)

// ---------------------------------------------------------------------------
// 7. `get_headers` — Paginated Block Headers Range
// ---------------------------------------------------------------------------

@Serializable
data class HeaderInfoDto(
    val height: Long,
    val hash: String,
    @SerialName("prev_hash")
    val prevHash: String,
    @SerialName("merkle_root")
    val merkleRoot: String,
    val timestamp: Long,
    @SerialName("target_bits")
    val targetBits: String,
    val nonce: ULong,
    val work: String,
    @SerialName("tx_count")
    val txCount: Int,
    val bytes: Int
)

@Serializable
data class GetHeadersResultDto(
    @SerialName("tip_height")
    val tipHeight: Long,
    val headers: List<HeaderInfoDto> = emptyList()
)

// ---------------------------------------------------------------------------
// 8. `get_block` — Fetch Full Block by Height or Hash
// ---------------------------------------------------------------------------

@Serializable
data class BlockTxDto(
    val txid: String,
    val wtxid: String,
    @SerialName("tx_index")
    val txIndex: Int,
    @SerialName("is_coinbase")
    val isCoinbase: Boolean,
    val bytes: Int,
    val fee: Long? = null,
    @SerialName("fee_per_byte")
    val feePerByte: Double? = null,
    val inputs: List<DecodedInputDto> = emptyList(),
    val outputs: List<DecodedOutputDto> = emptyList()
)

@Serializable
data class BlockDto(
    val height: Long? = null,
    val hash: String,
    @SerialName("prev_hash")
    val prevHash: String,
    @SerialName("merkle_root")
    val merkleRoot: String,
    val timestamp: Long,
    @SerialName("target_bits")
    val targetBits: String,
    val nonce: ULong,
    @SerialName("tx_count")
    val txCount: Int,
    val bytes: Int,
    val txids: List<String> = emptyList(),
    @SerialName("raw_hex")
    val rawHex: String,
    val txs: List<BlockTxDto>? = null
)

// ---------------------------------------------------------------------------
// 9 & 10. `get_block_template` and `submit_block`
// ---------------------------------------------------------------------------

@Serializable
data class BlockTemplateDto(
    val height: Long,
    @SerialName("prev_hash")
    val prevHash: String,
    @SerialName("merkle_root")
    val merkleRoot: String,
    val timestamp: Long,
    @SerialName("target_bits")
    val targetBits: String,
    @SerialName("target_bits_u32")
    val targetBitsU32: Long,
    @SerialName("seed_hash")
    val seedHash: String,
    @SerialName("tx_count")
    val txCount: Int,
    @SerialName("header_hex")
    val headerHex: String,
    @SerialName("block_hex")
    val blockHex: String
)

@Serializable
data class SubmitBlockResultDto(
    val height: Long,
    val hash: String,
    @SerialName("became_tip")
    val becameTip: Boolean
)

// ---------------------------------------------------------------------------
// 11 & 12. `submit_tx` and `bump_tx`
// ---------------------------------------------------------------------------

@Serializable
data class SubmitTxResultDto(
    val txid: String,
    val fee: Long,
    val bytes: Int,
    @SerialName("fast_fluff")
    val fastFluff: Boolean
)

@Serializable
data class BumpTxResultDto(
    val txid: String,
    val fee: Long,
    val bytes: Int,
    @SerialName("replaced_txids")
    val replacedTxids: List<String> = emptyList()
)

// ---------------------------------------------------------------------------
// 13. `dsproofs` — Active 0-Conf Double-Spend Fraud Proofs
// ---------------------------------------------------------------------------

@Serializable
data class DoubleSpendProofDto(
    val outpoint: String,
    @SerialName("original_txid")
    val originalTxid: String,
    @SerialName("conflicting_txid")
    val conflictingTxid: String
)

// ---------------------------------------------------------------------------
// 14. `mine` — Synchronous Node-Side Mining Helper
// ---------------------------------------------------------------------------

@Serializable
data class MinedBlockDto(
    val height: Long,
    val hash: String,
    val txs: Int,
    val bytes: Int,
    val hashes: Long,
    val threads: Int,
    @SerialName("full_mem")
    val fullMem: Boolean
)

@Serializable
data class MineResultDto(
    val mined: List<MinedBlockDto> = emptyList()
)

// ---------------------------------------------------------------------------
// 15, 16, 17. `add_peer`, `peers`, `ban_list`
// ---------------------------------------------------------------------------

@Serializable
data class AddPeerResultDto(
    val peer: String,
    val added: Boolean
)

@Serializable
data class PeerInfoDto(
    val id: Long,
    val addr: String,
    @SerialName("advertised_addr")
    val advertisedAddr: String? = null,
    val direction: String,
    @SerialName("best_height")
    val bestHeight: Long,
    @SerialName("misbehavior_score")
    val misbehaviorScore: Int,
    @SerialName("connected_secs")
    val connectedSecs: Long,
    @SerialName("last_seen_secs")
    val lastSeenSecs: Long,
    @SerialName("rtt_ms")
    val rttMs: Long? = null
) {
    val isOutbound: Boolean
        get() = direction.equals("outbound", ignoreCase = true)
}

@Serializable
data class BanInfoDto(
    val ip: String,
    val score: Int,
    val reason: String,
    @SerialName("banned_at")
    val bannedAt: Long,
    @SerialName("expires_at")
    val expiresAt: Long,
    @SerialName("remaining_secs")
    val remainingSecs: Long
)
