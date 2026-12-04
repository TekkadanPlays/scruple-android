package com.scruple.wallet.network.rpc

import com.scruple.wallet.network.dto.AddPeerParams
import com.scruple.wallet.network.dto.AddPeerResultDto
import com.scruple.wallet.network.dto.AddrHashesParams
import com.scruple.wallet.network.dto.AddressHistoryEntryDto
import com.scruple.wallet.network.dto.AddressHistoryParams
import com.scruple.wallet.network.dto.BanInfoDto
import com.scruple.wallet.network.dto.BlockDto
import com.scruple.wallet.network.dto.BlockTemplateDto
import com.scruple.wallet.network.dto.BumpTxParams
import com.scruple.wallet.network.dto.BumpTxResultDto
import com.scruple.wallet.network.dto.ChainInfoDto
import com.scruple.wallet.network.dto.DoubleSpendProofDto
import com.scruple.wallet.network.dto.GetBlockByHashParams
import com.scruple.wallet.network.dto.GetBlockByHeightParams
import com.scruple.wallet.network.dto.GetBlockTemplateParams
import com.scruple.wallet.network.dto.GetHeadersParams
import com.scruple.wallet.network.dto.GetHeadersResultDto
import com.scruple.wallet.network.dto.GetTxParams
import com.scruple.wallet.network.dto.MempoolSummaryDto
import com.scruple.wallet.network.dto.MineParams
import com.scruple.wallet.network.dto.MineResultDto
import com.scruple.wallet.network.dto.OutPointDto
import com.scruple.wallet.network.dto.PeerInfoDto
import com.scruple.wallet.network.dto.RpcException
import com.scruple.wallet.network.dto.RpcRequest
import com.scruple.wallet.network.dto.RpcResponse
import com.scruple.wallet.network.dto.SpendableUtxoDto
import com.scruple.wallet.network.dto.SubmitBlockParams
import com.scruple.wallet.network.dto.SubmitBlockResultDto
import com.scruple.wallet.network.dto.SubmitTxParams
import com.scruple.wallet.network.dto.SubmitTxResultDto
import com.scruple.wallet.network.dto.TxDetailDto
import com.scruple.wallet.network.dto.UnbanPeerParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Production OkHttp 4.12.0 + Kotlinx Serialization JSON-RPC client for Scruple nodes.
 *
 * Transport guarantees matching `scruple/src/rpc.rs`:
 * - Strictly HTTP/1.1 `POST /` (via `Protocol.HTTP_1_1`).
 * - Always serializes JSON requests to a UTF-8 [ByteArray] and passes `bytes.toRequestBody(...)`
 *   so OkHttp emits a single fixed `Content-Length` header and NEVER `Transfer-Encoding: chunked`.
 * - Enforces `MAX_RPC_BODY_LEN` (2,065,536 bytes) client-side.
 * - Supports Cookie Basic Auth (`__cookie__:<token>`), `X-Scruple-Cookie`, or both.
 * - Exposes [hasPlaintextHttpWarning] when connecting via `http://` to a non-loopback host.
 * - Transparently chunks `utxos` and `seen_addresses` into batches of `1,000` hashes and merges results.
 */
class ScrupleRpcClient(
    override val config: RpcEndpointConfig,
    baseHttpClient: OkHttpClient = DEFAULT_HTTP_CLIENT,
    private val json: Json = DEFAULT_JSON
) : ScrupleRpcApi {

    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(config.writeTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    /** True when the configured RPC URL uses `https://`. */
    val isHttps: Boolean get() = config.isHttps

    /** True when the configured RPC host is loopback (`localhost`, `127.0.0.0/8`, `::1`). */
    val isLoopback: Boolean get() = config.isLoopback

    /** True when using plaintext `http://` against a non-loopback host. */
    val hasPlaintextHttpWarning: Boolean get() = config.hasPlaintextHttpWarning

    // -----------------------------------------------------------------------
    // 1. info
    // -----------------------------------------------------------------------

    override suspend fun getInfo(): Result<ChainInfoDto> =
        call("info", buildJsonObject {}, ChainInfoDto.serializer())

    // -----------------------------------------------------------------------
    // 2. seen_addresses (auto-batched in chunks of 1,000)
    // -----------------------------------------------------------------------

    override suspend fun getSeenAddresses(addrHashes: List<String>): Result<List<String>> {
        if (addrHashes.isEmpty()) return Result.success(emptyList())
        val uniqueInput = addrHashes.distinct()
        val seen = LinkedHashSet<String>()
        for (chunk in uniqueInput.chunked(MAX_ADDR_HASH_FILTER)) {
            val params = encodeParams(AddrHashesParams.serializer(), AddrHashesParams(chunk))
            val res = call("seen_addresses", params, ListSerializer(String.serializer()))
            val chunkSeen = res.getOrElse { return Result.failure(it) }
            seen.addAll(chunkSeen)
        }
        return Result.success(seen.toList())
    }

    // -----------------------------------------------------------------------
    // 3. utxos (auto-batched in chunks of 1,000)
    // -----------------------------------------------------------------------

    override suspend fun getUtxos(addrHashes: List<String>): Result<List<SpendableUtxoDto>> {
        if (addrHashes.isEmpty()) return Result.success(emptyList())
        val uniqueInput = addrHashes.distinct()
        val merged = LinkedHashMap<OutPointDto, SpendableUtxoDto>()
        for (chunk in uniqueInput.chunked(MAX_ADDR_HASH_FILTER)) {
            val params = encodeParams(AddrHashesParams.serializer(), AddrHashesParams(chunk))
            val res = call("utxos", params, ListSerializer(SpendableUtxoDto.serializer()))
            val chunkUtxos = res.getOrElse { return Result.failure(it) }
            for (item in chunkUtxos) {
                merged[item.outpoint] = item
            }
        }
        return Result.success(merged.values.toList())
    }

    // -----------------------------------------------------------------------
    // 4. address_history
    // -----------------------------------------------------------------------

    override suspend fun getAddressHistory(
        addrHashes: List<String>,
        includeMempool: Boolean,
        limit: Int,
        offset: Int
    ): Result<List<AddressHistoryEntryDto>> {
        if (addrHashes.isEmpty()) return Result.success(emptyList())
        val clampedLimit = limit.coerceIn(1, MAX_ADDRESS_HISTORY_LIMIT)
        val safeOffset = offset.coerceAtLeast(0)
        val uniqueInput = addrHashes.distinct()

        if (uniqueInput.size <= MAX_ADDR_HASH_FILTER) {
            val params = encodeParams(
                AddressHistoryParams.serializer(),
                AddressHistoryParams(
                    addrHashes = uniqueInput,
                    includeMempool = includeMempool,
                    limit = clampedLimit,
                    offset = safeOffset
                )
            )
            return call("address_history", params, ListSerializer(AddressHistoryEntryDto.serializer()))
        }

        // For wallets with >1,000 addresses, query each 1,000-address slice up to (offset + limit),
        // deduplicate by txid, sort mempool-first then newest-block-first, and slice [offset, offset+limit).
        val fetchWindow = (safeOffset + clampedLimit).coerceAtMost(MAX_ADDRESS_HISTORY_LIMIT)
        val byTxid = LinkedHashMap<String, AddressHistoryEntryDto>()
        for (chunk in uniqueInput.chunked(MAX_ADDR_HASH_FILTER)) {
            val params = encodeParams(
                AddressHistoryParams.serializer(),
                AddressHistoryParams(
                    addrHashes = chunk,
                    includeMempool = includeMempool,
                    limit = fetchWindow,
                    offset = 0
                )
            )
            val chunkRes = call(
                "address_history",
                params,
                ListSerializer(AddressHistoryEntryDto.serializer())
            ).getOrElse { return Result.failure(it) }
            for (entry in chunkRes) {
                byTxid.putIfAbsent(entry.txid, entry)
            }
        }
        val sorted = byTxid.values.sortedWith(
            compareBy<AddressHistoryEntryDto>(
                { it.blockHeight != null },
                { -(it.blockHeight ?: Long.MAX_VALUE) },
                { it.txid }
            )
        )
        return Result.success(sorted.drop(safeOffset).take(clampedLimit))
    }

    // -----------------------------------------------------------------------
    // 5. mempool
    // -----------------------------------------------------------------------

    override suspend fun getMempool(): Result<MempoolSummaryDto> =
        call("mempool", buildJsonObject {}, MempoolSummaryDto.serializer())

    // -----------------------------------------------------------------------
    // 6. get_tx
    // -----------------------------------------------------------------------

    override suspend fun getTx(txid: String): Result<TxDetailDto> {
        val params = encodeParams(GetTxParams.serializer(), GetTxParams(txid.trim()))
        return call("get_tx", params, TxDetailDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 7. get_headers
    // -----------------------------------------------------------------------

    override suspend fun getHeaders(fromHeight: Long?, count: Int): Result<GetHeadersResultDto> {
        val clampedCount = count.coerceIn(1, MAX_HEADERS_RANGE)
        val params = encodeParams(
            GetHeadersParams.serializer(),
            GetHeadersParams(fromHeight = fromHeight, count = clampedCount)
        )
        return call("get_headers", params, GetHeadersResultDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 8. get_block
    // -----------------------------------------------------------------------

    override suspend fun getBlockByHeight(height: Long, verbose: Boolean): Result<BlockDto> {
        val params = encodeParams(
            GetBlockByHeightParams.serializer(),
            GetBlockByHeightParams(height = height, verbose = verbose)
        )
        return call("get_block", params, BlockDto.serializer())
    }

    override suspend fun getBlockByHash(hash: String, verbose: Boolean): Result<BlockDto> {
        val params = encodeParams(
            GetBlockByHashParams.serializer(),
            GetBlockByHashParams(hash = hash.trim(), verbose = verbose)
        )
        return call("get_block", params, BlockDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 9. get_block_template
    // -----------------------------------------------------------------------

    override suspend fun getBlockTemplate(address: String): Result<BlockTemplateDto> {
        val params = encodeParams(
            GetBlockTemplateParams.serializer(),
            GetBlockTemplateParams(address = address.trim())
        )
        return call("get_block_template", params, BlockTemplateDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 10. submit_block
    // -----------------------------------------------------------------------

    override suspend fun submitBlock(blockHex: String): Result<SubmitBlockResultDto> {
        val params = encodeParams(
            SubmitBlockParams.serializer(),
            SubmitBlockParams(blockHex = blockHex.trim())
        )
        return call("submit_block", params, SubmitBlockResultDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 11. submit_tx
    // -----------------------------------------------------------------------

    override suspend fun submitTx(txHex: String, fastFluff: Boolean): Result<SubmitTxResultDto> {
        val params = encodeParams(
            SubmitTxParams.serializer(),
            SubmitTxParams(txHex = txHex.trim(), fastFluff = fastFluff)
        )
        return call("submit_tx", params, SubmitTxResultDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 12. bump_tx
    // -----------------------------------------------------------------------

    override suspend fun bumpTx(bumpHex: String): Result<BumpTxResultDto> {
        val params = encodeParams(
            BumpTxParams.serializer(),
            BumpTxParams(bumpHex = bumpHex.trim())
        )
        return call("bump_tx", params, BumpTxResultDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 13. dsproofs
    // -----------------------------------------------------------------------

    override suspend fun getDsProofs(): Result<List<DoubleSpendProofDto>> =
        call("dsproofs", buildJsonObject {}, ListSerializer(DoubleSpendProofDto.serializer()))

    // -----------------------------------------------------------------------
    // 14. mine
    // -----------------------------------------------------------------------

    override suspend fun mine(
        address: String,
        blocks: Int,
        threads: Int,
        fullMem: Boolean
    ): Result<MineResultDto> {
        val params = encodeParams(
            MineParams.serializer(),
            MineParams(
                address = address.trim(),
                blocks = blocks.coerceIn(1, 100),
                threads = threads.coerceIn(1, 64),
                fullMem = fullMem
            )
        )
        return call("mine", params, MineResultDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 15. add_peer
    // -----------------------------------------------------------------------

    override suspend fun addPeer(peer: String): Result<AddPeerResultDto> {
        val params = encodeParams(AddPeerParams.serializer(), AddPeerParams(peer = peer.trim()))
        return call("add_peer", params, AddPeerResultDto.serializer())
    }

    // -----------------------------------------------------------------------
    // 16. peers
    // -----------------------------------------------------------------------

    override suspend fun getPeers(): Result<List<PeerInfoDto>> =
        call("peers", buildJsonObject {}, ListSerializer(PeerInfoDto.serializer()))

    // -----------------------------------------------------------------------
    // 17. ban_list
    // -----------------------------------------------------------------------

    override suspend fun getBanList(): Result<List<BanInfoDto>> =
        call("ban_list", buildJsonObject {}, ListSerializer(BanInfoDto.serializer()))

    // -----------------------------------------------------------------------
    // Optional extension: unban_peer
    // -----------------------------------------------------------------------

    override suspend fun unbanPeer(ip: String): Result<Unit> {
        val trimmed = ip.trim()
        val params = encodeParams(UnbanPeerParams.serializer(), UnbanPeerParams(ip = trimmed))
        return callRaw("unban_peer", params).fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { err ->
                if (err is RpcException.MethodError &&
                    err.rpcError.contains("unknown RPC method", ignoreCase = true)
                ) {
                    Result.failure(
                        RpcException.UnsupportedMethod(
                            method = "unban_peer",
                            message = "Remote node does not expose RPC unbanning; unban $trimmed on the node host or wait for ban expiry."
                        )
                    )
                } else {
                    Result.failure(err)
                }
            }
        )
    }

    // -----------------------------------------------------------------------
    // Core HTTP/1.1 Fixed-Content-Length Transport
    // -----------------------------------------------------------------------

    private fun <P> encodeParams(serializer: KSerializer<P>, value: P): JsonObject =
        json.encodeToJsonElement(serializer, value).jsonObject

    private suspend fun <T> call(
        method: String,
        params: JsonObject,
        resultSerializer: KSerializer<T>
    ): Result<T> {
        val rawElement = callRaw(method, params).getOrElse { return Result.failure(it) }
        return try {
            Result.success(json.decodeFromJsonElement(resultSerializer, rawElement))
        } catch (e: Exception) {
            Result.failure(
                RpcException.SerializationError(
                    message = "Failed to decode RPC '$method' result: ${e.message}",
                    cause = e
                )
            )
        }
    }

    private suspend fun callRaw(method: String, params: JsonObject): Result<JsonElement> {
        val payloadBytes = try {
            json.encodeToString(RpcRequest.serializer(), RpcRequest(method = method, params = params))
                .toByteArray(Charsets.UTF_8)
        } catch (e: Exception) {
            return Result.failure(
                RpcException.SerializationError("Failed to encode RPC '$method' request", e)
            )
        }

        if (payloadBytes.size > MAX_RPC_BODY_LEN) {
            return Result.failure(
                RpcException.SerializationError(
                    "RPC '$method' request body (${payloadBytes.size} bytes) exceeds node limit ($MAX_RPC_BODY_LEN bytes)"
                )
            )
        }

        // Fixed ByteArray RequestBody guarantees OkHttp emits exact Content-Length
        // and NEVER sends Transfer-Encoding: chunked (which scruple/src/rpc.rs rejects with 400).
        val requestBody = payloadBytes.toRequestBody(JSON_MEDIA_TYPE)

        val requestBuilder = Request.Builder()
            .url(config.parsedUrl)
            .post(requestBody)
            .header("Accept", "application/json")

        applyAuthHeaders(requestBuilder)

        val httpCall = httpClient.newCall(requestBuilder.build())
        return executeCall(method, httpCall)
    }

    private fun applyAuthHeaders(builder: Request.Builder) {
        val token = config.authToken.trim()
        if (token.isEmpty()) return

        when (config.authMode) {
            RpcAuthMode.BASIC_COOKIE -> {
                builder.header("Authorization", formatBasicAuthHeader(config.authUsername, token))
            }
            RpcAuthMode.HEADER_COOKIE -> {
                builder.header("X-Scruple-Cookie", token)
            }
            RpcAuthMode.BOTH -> {
                builder.header("Authorization", formatBasicAuthHeader(config.authUsername, token))
                builder.header("X-Scruple-Cookie", token)
            }
        }
    }

    private suspend fun executeCall(method: String, call: Call): Result<JsonElement> {
        return try {
            val response = call.awaitResponse()
            response.use { resp ->
                val statusCode = resp.code
                val bodyText = resp.body?.string().orEmpty()

                val parsedEnvelope = if (bodyText.isNotBlank()) {
                    runCatching { json.decodeFromString(RpcResponse.serializer(), bodyText) }.getOrNull()
                } else {
                    null
                }

                if (statusCode == 401) {
                    val msg = parsedEnvelope?.error
                        ?: "Unauthorized (HTTP 401): missing or invalid RPC cookie"
                    return Result.failure(RpcException.Unauthorized(msg))
                }

                if (!resp.isSuccessful) {
                    return Result.failure(
                        RpcException.HttpError(
                            statusCode = statusCode,
                            rpcError = parsedEnvelope?.error ?: bodyText.take(256).ifBlank { resp.message }
                        )
                    )
                }

                val envelope = parsedEnvelope ?: try {
                    json.decodeFromString(RpcResponse.serializer(), bodyText)
                } catch (e: Exception) {
                    return Result.failure(
                        RpcException.SerializationError(
                            message = "Invalid JSON envelope from RPC '$method': ${e.message}",
                            cause = e
                        )
                    )
                }

                if (!envelope.ok) {
                    val rpcErr = envelope.error ?: "unknown RPC error"
                    return Result.failure(RpcException.MethodError(method = method, rpcError = rpcErr))
                }

                val result = envelope.result
                    ?: return Result.failure(
                        RpcException.SerializationError(
                            "RPC '$method' returned ok=true with missing result field"
                        )
                    )

                Result.success(result)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Result.failure(
                RpcException.NetworkError(
                    message = "Network error calling RPC '$method' at ${config.parsedUrl}: ${e.message ?: e.javaClass.simpleName}",
                    cause = e
                )
            )
        } catch (e: Exception) {
            Result.failure(
                RpcException.NetworkError(
                    message = "Unexpected error calling RPC '$method': ${e.message ?: e.javaClass.simpleName}",
                    cause = e
                )
            )
        }
    }

    private suspend fun Call.awaitResponse(): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                cancel()
            }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    companion object {
        /** Maximum RPC HTTP request body size matching `src/rpc.rs::MAX_RPC_BODY_LEN` (2 MB + 64 KiB). */
        const val MAX_RPC_BODY_LEN: Int = 2_065_536

        /** Maximum address hashes accepted per `utxos` / `seen_addresses` / `address_history` RPC call. */
        const val MAX_ADDR_HASH_FILTER: Int = 1_000

        /** Maximum page size accepted by `address_history`. */
        const val MAX_ADDRESS_HISTORY_LIMIT: Int = 1_000

        /** Maximum headers returned per `get_headers` call (`MAX_HEADERS_RANGE`). */
        const val MAX_HEADERS_RANGE: Int = 2_000

        val JSON_MEDIA_TYPE = "application/json".toMediaType()

        val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

        val DEFAULT_HTTP_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()

        /**
         * Formats the RFC 7617 HTTP Basic auth header (`Basic <base64("<username>:<token>")>`).
         * Uses OkHttp's [Credentials.basic] (pure JVM/Android, no `android.util.Base64` dependency).
         */
        fun formatBasicAuthHeader(
            username: String = RpcEndpointConfig.DEFAULT_COOKIE_USERNAME,
            token: String
        ): String = Credentials.basic(username, token, Charsets.UTF_8)
    }
}
