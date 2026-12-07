package com.scruple.wallet.miner.pool

import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.params.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

@Serializable
data class PoolRestWorker(
    @SerialName("worker_id") val workerId: String = "",
    @SerialName("address_short") val addressShort: String = "",
    @SerialName("worker_name") val workerName: String = "",
    @SerialName("reported_hps") val reportedHps: Double = 0.0,
    @SerialName("share_difficulty") val shareDifficulty: ULong = 0uL,
    @SerialName("best_difficulty") val bestDifficulty: ULong = 0uL,
)

@Serializable
data class PoolRestAccount(
    val address: String = "",
    @SerialName("pending_grains") val pendingGrains: Long = 0L,
    @SerialName("paid_grains") val paidGrains: Long = 0L,
    @SerialName("accepted_shares") val acceptedShares: Long = 0L,
    @SerialName("rejected_shares") val rejectedShares: Long = 0L,
    @SerialName("best_difficulty") val bestDifficulty: ULong = 0uL,
    @SerialName("blocks_found") val blocksFound: Long = 0L,
)

data class PoolRestOverview(
    val poolName: String = "",
    val network: String = "",
    val feeBps: Int = 0,
    val coinbaseMaturity: Long = 24L,
    val minPayoutGrains: Long = 0L,
    val height: Long = 0L,
    val networkTargetBits: String = "",
    val activeWorkers: Int = 0,
    val uniqueMinersConnected: Int = 0,
    val poolHashrateHps: Double = 0.0,
    val roundShares: Long = 0L,
    val blocksFound: Int = 0,
    val blocksConfirmed: Int = 0,
    val totalPaidGrains: Long = 0L,
    val activeWorkerList: List<PoolRestWorker> = emptyList(),
    val minerAccount: PoolRestAccount? = null,
    val minerWorkers: List<PoolRestWorker> = emptyList(),
)

@Serializable
private data class PoolStatsDto(
    @SerialName("pool_name") val poolName: String = "",
    val network: String = "",
    @SerialName("fee_bps") val feeBps: Int = 0,
    @SerialName("coinbase_maturity") val coinbaseMaturity: Long = 24L,
    @SerialName("min_payout_grains") val minPayoutGrains: Long = 0L,
    val height: Long = 0L,
    @SerialName("network_target_bits") val networkTargetBits: String = "",
    @SerialName("active_workers") val activeWorkers: Int = 0,
    @SerialName("unique_miners_connected") val uniqueMinersConnected: Int = 0,
    @SerialName("pool_hashrate_hps") val poolHashrateHps: Double = 0.0,
    @SerialName("round_shares") val roundShares: Long = 0L,
    @SerialName("blocks_found") val blocksFound: Int = 0,
    @SerialName("blocks_confirmed") val blocksConfirmed: Int = 0,
    @SerialName("total_paid_grains") val totalPaidGrains: Long = 0L,
    @SerialName("active_worker_list") val activeWorkerList: List<PoolRestWorker> = emptyList(),
)

@Serializable
private data class MinerLookupDto(
    val found: Boolean = false,
    val account: PoolRestAccount = PoolRestAccount(),
    @SerialName("active_workers") val activeWorkers: List<PoolRestWorker> = emptyList(),
)

/**
 * Lightweight HTTP/HTTPS REST telemetry client for `scruple-pool` (`/api/v1/stats` and
 * `/api/v1/miner/{addr}`) so the Visualizer displays aggregate pool hashpower, worker lists,
 * and pending/paid balances even while local mining on the phone is idle.
 */
class PoolRestClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchOverview(
        poolWsUrl: String,
        payoutAddress: String?,
        network: Network,
    ): Result<PoolRestOverview> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = deriveHttpBaseUrl(poolWsUrl)
                ?: error("Unsupported pool URL scheme: $poolWsUrl")
            val statsBody = httpGet("$baseUrl/api/v1/stats")
            val stats = json.decodeFromString(PoolStatsDto.serializer(), statsBody)

            var minerAccount: PoolRestAccount? = null
            var minerWorkers: List<PoolRestWorker> = emptyList()
            val trimmedAddr = payoutAddress?.trim().orEmpty()
            if (trimmedAddr.isNotEmpty()) {
                val candidates = linkedSetOf(trimmedAddr)
                runCatching { AddressCodec.parseAddressForNetwork(trimmedAddr, network) }
                    .getOrNull()
                    ?.let { parsed ->
                        candidates += AddressCodec.formatBech32m(network, parsed.version, parsed.hash)
                        candidates += AddressCodec.formatLegacy(parsed.version, parsed.hash)
                    }
                for (candidate in candidates) {
                    val encoded = URLEncoder.encode(candidate, StandardCharsets.UTF_8.name())
                        .replace("+", "%20")
                    val resp = runCatching {
                        json.decodeFromString(
                            MinerLookupDto.serializer(),
                            httpGet("$baseUrl/api/v1/miner/$encoded"),
                        )
                    }.getOrNull() ?: continue
                    if (resp.found || resp.activeWorkers.isNotEmpty() || minerAccount == null) {
                        minerAccount = resp.account
                        minerWorkers = resp.activeWorkers
                    }
                    if (resp.found) break
                }
            }

            PoolRestOverview(
                poolName = stats.poolName,
                network = stats.network,
                feeBps = stats.feeBps,
                coinbaseMaturity = stats.coinbaseMaturity,
                minPayoutGrains = stats.minPayoutGrains,
                height = stats.height,
                networkTargetBits = stats.networkTargetBits,
                activeWorkers = stats.activeWorkers,
                uniqueMinersConnected = stats.uniqueMinersConnected,
                poolHashrateHps = stats.poolHashrateHps,
                roundShares = stats.roundShares,
                blocksFound = stats.blocksFound,
                blocksConfirmed = stats.blocksConfirmed,
                totalPaidGrains = stats.totalPaidGrains,
                activeWorkerList = stats.activeWorkerList,
                minerAccount = minerAccount,
                minerWorkers = minerWorkers,
            )
        }
    }

    private fun httpGet(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Pool HTTP ${resp.code} for $url")
            }
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .build()

        fun deriveHttpBaseUrl(poolWsUrl: String): String? {
            val trimmed = poolWsUrl.trim()
            if (trimmed.isEmpty()) return null
            val httpUrl = when {
                trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
                trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
                trimmed.startsWith("https://", ignoreCase = true) ||
                    trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                else -> return null
            }
            val uri = runCatching { URI(httpUrl) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val authority = uri.rawAuthority?.takeIf { it.isNotBlank() } ?: return null
            val rawPath = (uri.rawPath ?: "").trimEnd('/')
            val strippedPath = when {
                rawPath.endsWith("/ws/pool") -> rawPath.removeSuffix("/ws/pool")
                rawPath.endsWith("/ws") -> rawPath.removeSuffix("/ws")
                else -> rawPath
            }.trimEnd('/')
            return "$scheme://$authority$strippedPath"
        }
    }
}
