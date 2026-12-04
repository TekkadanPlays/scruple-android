package com.scruple.wallet.network.rpc

import com.scruple.wallet.network.dto.AddPeerResultDto
import com.scruple.wallet.network.dto.AddressHistoryEntryDto
import com.scruple.wallet.network.dto.BanInfoDto
import com.scruple.wallet.network.dto.BlockDto
import com.scruple.wallet.network.dto.BlockTemplateDto
import com.scruple.wallet.network.dto.BumpTxResultDto
import com.scruple.wallet.network.dto.ChainInfoDto
import com.scruple.wallet.network.dto.DoubleSpendProofDto
import com.scruple.wallet.network.dto.GetHeadersResultDto
import com.scruple.wallet.network.dto.MempoolSummaryDto
import com.scruple.wallet.network.dto.MineResultDto
import com.scruple.wallet.network.dto.PeerInfoDto
import com.scruple.wallet.network.dto.SpendableUtxoDto
import com.scruple.wallet.network.dto.SubmitBlockResultDto
import com.scruple.wallet.network.dto.SubmitTxResultDto
import com.scruple.wallet.network.dto.TxDetailDto

/**
 * Abstraction over all 17 Scruple JSON-RPC endpoints (`src/rpc.rs`) plus optional node management
 * extensions. Allows swapping remote HTTP(S) RPC clients with fakes in tests or a future local
 * embedded node backend.
 */
interface ScrupleRpcApi {
    val config: RpcEndpointConfig

    // 1. info
    suspend fun getInfo(): Result<ChainInfoDto>

    // 2. seen_addresses (auto-batched in chunks of 1,000)
    suspend fun getSeenAddresses(addrHashes: List<String>): Result<List<String>>

    // 3. utxos (auto-batched in chunks of 1,000)
    suspend fun getUtxos(addrHashes: List<String>): Result<List<SpendableUtxoDto>>

    // 4. address_history
    suspend fun getAddressHistory(
        addrHashes: List<String>,
        includeMempool: Boolean = true,
        limit: Int = 100,
        offset: Int = 0
    ): Result<List<AddressHistoryEntryDto>>

    // 5. mempool
    suspend fun getMempool(): Result<MempoolSummaryDto>

    // 6. get_tx
    suspend fun getTx(txid: String): Result<TxDetailDto>

    // 7. get_headers
    suspend fun getHeaders(fromHeight: Long? = null, count: Int = 100): Result<GetHeadersResultDto>

    // 8. get_block (by height or by hash)
    suspend fun getBlockByHeight(height: Long, verbose: Boolean = false): Result<BlockDto>
    suspend fun getBlockByHash(hash: String, verbose: Boolean = false): Result<BlockDto>

    // 9. get_block_template
    suspend fun getBlockTemplate(address: String): Result<BlockTemplateDto>

    // 10. submit_block
    suspend fun submitBlock(blockHex: String): Result<SubmitBlockResultDto>

    // 11. submit_tx
    suspend fun submitTx(txHex: String, fastFluff: Boolean = false): Result<SubmitTxResultDto>

    // 12. bump_tx
    suspend fun bumpTx(bumpHex: String): Result<BumpTxResultDto>

    // 13. dsproofs
    suspend fun getDsProofs(): Result<List<DoubleSpendProofDto>>

    // 14. mine
    suspend fun mine(
        address: String,
        blocks: Int = 1,
        threads: Int = 1,
        fullMem: Boolean = false
    ): Result<MineResultDto>

    // 15. add_peer
    suspend fun addPeer(peer: String): Result<AddPeerResultDto>

    // 16. peers
    suspend fun getPeers(): Result<List<PeerInfoDto>>

    // 17. ban_list
    suspend fun getBanList(): Result<List<BanInfoDto>>

    /**
     * Optional node management extension (`unban_peer`). Standard `scruple v0.1.0-alpha.1` nodes
     * only expose `ban_list` over RPC and return `unknown RPC method: unban_peer`, which is mapped
     * to [com.scruple.wallet.network.dto.RpcException.UnsupportedMethod].
     */
    suspend fun unbanPeer(ip: String): Result<Unit>
}
