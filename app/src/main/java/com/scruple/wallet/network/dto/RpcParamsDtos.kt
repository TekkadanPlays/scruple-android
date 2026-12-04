package com.scruple.wallet.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AddrHashesParams(
    @SerialName("addr_hashes")
    val addrHashes: List<String>
)

@Serializable
data class AddressHistoryParams(
    @SerialName("addr_hashes")
    val addrHashes: List<String>,
    @SerialName("include_mempool")
    val includeMempool: Boolean = true,
    val limit: Int = 100,
    val offset: Int = 0
)

@Serializable
data class GetTxParams(
    val txid: String
)

@Serializable
data class GetHeadersParams(
    @SerialName("from_height")
    val fromHeight: Long? = null,
    val count: Int = 100
)

@Serializable
data class GetBlockByHeightParams(
    val height: Long,
    val verbose: Boolean = false
)

@Serializable
data class GetBlockByHashParams(
    val hash: String,
    val verbose: Boolean = false
)

@Serializable
data class GetBlockTemplateParams(
    val address: String
)

@Serializable
data class SubmitBlockParams(
    @SerialName("block_hex")
    val blockHex: String
)

@Serializable
data class SubmitTxParams(
    @SerialName("tx_hex")
    val txHex: String,
    @SerialName("fast_fluff")
    val fastFluff: Boolean = false
)

@Serializable
data class BumpTxParams(
    @SerialName("bump_hex")
    val bumpHex: String
)

@Serializable
data class MineParams(
    val address: String,
    val blocks: Int = 1,
    val threads: Int = 1,
    @SerialName("full_mem")
    val fullMem: Boolean = false
)

@Serializable
data class AddPeerParams(
    val peer: String
)

@Serializable
data class UnbanPeerParams(
    val ip: String
)
