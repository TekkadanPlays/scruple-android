package com.scruple.wallet.network.rpc

import com.scruple.wallet.network.dto.NodeStatusDto
import okhttp3.OkHttpClient

/**
 * HTTP/JSON-RPC client interface for communicating with a Scruple node.
 */
interface ScrupleRpcClient {
    val baseUrl: String
    suspend fun getNodeStatus(): Result<NodeStatusDto>
}

class DefaultScrupleRpcClient(
    override val baseUrl: String,
    @Suppress("unused") private val httpClient: OkHttpClient = OkHttpClient(),
) : ScrupleRpcClient {
    override suspend fun getNodeStatus(): Result<NodeStatusDto> =
        Result.success(NodeStatusDto(connected = false))
}
