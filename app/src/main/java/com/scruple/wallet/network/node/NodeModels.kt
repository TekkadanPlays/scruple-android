package com.scruple.wallet.network.node

import com.scruple.wallet.network.dto.BanInfoDto
import com.scruple.wallet.network.dto.ChainInfoDto
import com.scruple.wallet.network.dto.DoubleSpendProofDto
import com.scruple.wallet.network.dto.HeaderInfoDto
import com.scruple.wallet.network.dto.MempoolSummaryDto
import com.scruple.wallet.network.dto.PeerInfoDto
import com.scruple.wallet.network.rpc.RpcAuthMode
import com.scruple.wallet.network.rpc.RpcEndpointConfig
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.ceil

/** Scruple network identifiers matching `NetworkParams::for_network` (`src/params.rs`). */
@Serializable
enum class NetworkType(
    val rpcName: String,
    val displayLabel: String,
    val displayName: String,
    val defaultP2pPort: Int,
    val defaultRpcPort: Int,
    val bech32mHrp: String,
    val defaultCoinbaseMaturity: Long
) {
    MAINNET(
        rpcName = "mainnet",
        displayLabel = "MAINNET",
        displayName = "Mainnet",
        defaultP2pPort = 18333,
        defaultRpcPort = 18332,
        bech32mHrp = "xsl",
        defaultCoinbaseMaturity = 24L
    ),
    TESTNET(
        rpcName = "testnet",
        displayLabel = "TESTNET",
        displayName = "Testnet",
        defaultP2pPort = 28333,
        defaultRpcPort = 28332,
        bech32mHrp = "txsl",
        defaultCoinbaseMaturity = 6L
    ),
    DEVNET(
        rpcName = "devnet",
        displayLabel = "DEVNET",
        displayName = "Devnet",
        defaultP2pPort = 18333,
        defaultRpcPort = 18332,
        bech32mHrp = "dxsl",
        defaultCoinbaseMaturity = 2L
    );

    companion object {
        fun fromRpcName(name: String): NetworkType? =
            entries.firstOrNull { it.rpcName.equals(name.trim(), ignoreCase = true) }
    }
}

/** Whether the profile runs the built-in on-phone node, a remote/LAN RPC server, or a manually managed localhost daemon. */
@Serializable
enum class NodeMode {
    EMBEDDED,
    REMOTE,
    LOCALHOST
}

/** Connection lifecycle state for the active node profile. */
enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    SYNCING,
    CONNECTED,
    UNAUTHORIZED,
    ERROR
}

/**
 * Persisted connection profile for a Scruple RPC node (remote VPS/LAN/Tailscale or localhost).
 */
@Serializable
data class NodeProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val rpcUrl: String,
    val network: NetworkType = NetworkType.MAINNET,
    val mode: NodeMode = NodeMode.REMOTE,
    val authToken: String = "",
    val authUsername: String = RpcEndpointConfig.DEFAULT_COOKIE_USERNAME,
    val authMode: RpcAuthMode = RpcAuthMode.BASIC_COOKIE,
    val pollIntervalSecs: Int = DEFAULT_POLL_INTERVAL_SECS,
    val connectTimeoutSecs: Int = 10,
    val readTimeoutSecs: Int = 30
) {
    val hasAuthConfigured: Boolean
        get() = authToken.isNotBlank()

    val isHttps: Boolean
        get() = runCatching { RpcEndpointConfig.parseAndNormalizeUrl(rpcUrl).isHttps }.getOrDefault(false)

    val isLoopback: Boolean
        get() = runCatching {
            RpcEndpointConfig.isLoopbackHost(RpcEndpointConfig.parseAndNormalizeUrl(rpcUrl).host)
        }.getOrDefault(false)

    val hasPlaintextHttpWarning: Boolean
        get() = !isHttps && !isLoopback

    /**
     * True when this profile should be automatically started and cookie-authenticated by the
     * in-process [EmbeddedNodeController] (`NodeMode.EMBEDDED` or legacy unauthenticated seeded
     * default localhost profiles from earlier APK installs).
     */
    val isEmbeddedManaged: Boolean
        get() = mode == NodeMode.EMBEDDED ||
            (mode == NodeMode.LOCALHOST &&
                authToken.isBlank() &&
                isLoopback &&
                (id.startsWith("localhost-") || id.startsWith("default-localhost-")))

    /** Upgrades pre-embedded default localhost profiles seamlessly in place on APK upgrade. */
    fun upgradeIfLegacyDefault(): NodeProfile {
        if (mode == NodeMode.LOCALHOST && isEmbeddedManaged) {
            val upgradedName = if (name.startsWith("Localhost")) {
                "On-Phone ${network.displayName}"
            } else {
                name
            }
            return copy(mode = NodeMode.EMBEDDED, name = upgradedName)
        }
        return this
    }

    fun toEndpointConfig(): RpcEndpointConfig = RpcEndpointConfig(
        baseUrl = rpcUrl,
        authToken = authToken,
        authUsername = authUsername.ifBlank { RpcEndpointConfig.DEFAULT_COOKIE_USERNAME },
        authMode = authMode,
        connectTimeoutMs = connectTimeoutSecs.coerceAtLeast(1) * 1_000L,
        readTimeoutMs = readTimeoutSecs.coerceAtLeast(1) * 1_000L,
        writeTimeoutMs = connectTimeoutSecs.coerceAtLeast(1) * 1_000L,
        callTimeoutMs = (connectTimeoutSecs.coerceAtLeast(1) + readTimeoutSecs.coerceAtLeast(1)) * 1_000L
    )

    companion object {
        const val DEFAULT_POLL_INTERVAL_SECS: Int = 15

        fun defaultLocalhost(network: NetworkType = NetworkType.MAINNET): NodeProfile = NodeProfile(
            id = "localhost-${network.rpcName}",
            name = "On-Phone ${network.displayName}",
            rpcUrl = "http://127.0.0.1:${network.defaultRpcPort}",
            network = network,
            mode = NodeMode.EMBEDDED,
            authToken = "",
            pollIntervalSecs = DEFAULT_POLL_INTERVAL_SECS
        )

        fun defaultEmbedded(network: NetworkType = NetworkType.MAINNET): NodeProfile =
            defaultLocalhost(network)
    }
}

/**
 * Live fee-rate tiers in `grains/byte` derived from the active node's mempool,
 * matching `scruple/gui/src/fees.rs::FeeRatePresets::from_mempool` identically.
 */
data class FeeRateTiers(
    val minGrPerByte: Long = MIN_RELAY_FEE_PER_BYTE,
    val normalGrPerByte: Long = DEFAULT_NORMAL_FEE_PER_BYTE,
    val priorityGrPerByte: Long = DEFAULT_PRIORITY_FEE_PER_BYTE,
    val mempoolTxCount: Int = 0
) {
    companion object {
        const val MIN_RELAY_FEE_PER_BYTE: Long = 1L
        const val DEFAULT_NORMAL_FEE_PER_BYTE: Long = 2L
        const val DEFAULT_PRIORITY_FEE_PER_BYTE: Long = 5L

        /**
         * Computes `Min`, `Normal` (p50), and `Priority` (p90, at least `normal + 1`) tiers from
         * the live mempool, always clamped `>= MIN_RELAY_FEE_PER_BYTE`.
         */
        fun fromMempool(summary: MempoolSummaryDto): FeeRateTiers {
            val min = MIN_RELAY_FEE_PER_BYTE.coerceAtLeast(1L)
            if (summary.txs.isEmpty()) {
                return FeeRateTiers(
                    minGrPerByte = min,
                    normalGrPerByte = (min * 2L).coerceAtLeast(2L),
                    priorityGrPerByte = (min * 5L).coerceAtLeast(5L),
                    mempoolTxCount = 0
                )
            }

            val rates = summary.txs.map { tx ->
                if (tx.feePerByte.isFinite() && tx.feePerByte > 0.0) {
                    tx.feePerByte
                } else {
                    tx.fee.toDouble() / tx.bytes.coerceAtLeast(1).toDouble()
                }
            }.sorted()

            val p50 = percentile(rates, 0.50)
            val p90 = percentile(rates, 0.90)

            val normal = ceil(p50).toLong().coerceAtLeast(min)
            val priority = ceil(p90).toLong()
                .coerceAtLeast(normal + 1L)
                .coerceAtLeast(min)

            return FeeRateTiers(
                minGrPerByte = min,
                normalGrPerByte = normal,
                priorityGrPerByte = priority,
                mempoolTxCount = maxOf(summary.count, summary.txs.size)
            )
        }

        private fun percentile(sorted: List<Double>, p: Double): Double {
            if (sorted.isEmpty()) return MIN_RELAY_FEE_PER_BYTE.toDouble()
            val clampedP = p.coerceIn(0.0, 1.0)
            val idx = ceil((sorted.size - 1).toDouble() * clampedP).toInt()
                .coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }
    }
}

/**
 * Snapshot of active node connection health, chain tip, recent headers, live mempool, fee tiers,
 * peers, bans, and double-spend fraud proofs exposed by [NodeManager].
 */
data class NodeConnectionState(
    val profiles: List<NodeProfile> = emptyList(),
    val activeProfile: NodeProfile? = null,
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val latencyMs: Long? = null,
    val lastSyncedEpochMs: Long? = null,
    val errorMessage: String? = null,
    val hasPlaintextHttpWarning: Boolean = false,
    val networkMismatchWarning: String? = null,
    val chainInfo: ChainInfoDto? = null,
    val recentBlocks: List<HeaderInfoDto> = emptyList(),
    val mempool: MempoolSummaryDto? = null,
    val feeTiers: FeeRateTiers = FeeRateTiers(),
    val peers: List<PeerInfoDto> = emptyList(),
    val banList: List<BanInfoDto> = emptyList(),
    val dsProofs: List<DoubleSpendProofDto> = emptyList()
) {
    val isConnected: Boolean
        get() = status == ConnectionStatus.CONNECTED || status == ConnectionStatus.SYNCING

    val height: Long
        get() = chainInfo?.height ?: 0L

    val headerHeight: Long
        get() = chainInfo?.headerHeight ?: 0L
}

/**
 * Minimal persistence bridge allowing [NodeManager] to load/save node profiles and the active node
 * ID without directly depending on Android `Context` or DataStore internals.
 */
interface NodeProfileStore {
    suspend fun loadNodeProfiles(): List<NodeProfile>
    suspend fun loadActiveNodeId(): String?
    suspend fun saveNodeProfiles(profiles: List<NodeProfile>, activeNodeId: String?)
}

/** In-memory default [NodeProfileStore] for standalone usage or unit testing. */
class InMemoryNodeProfileStore(
    initialProfiles: List<NodeProfile> = emptyList(),
    initialActiveId: String? = initialProfiles.firstOrNull()?.id
) : NodeProfileStore {
    private var profiles: List<NodeProfile> = initialProfiles
    private var activeId: String? = initialActiveId

    override suspend fun loadNodeProfiles(): List<NodeProfile> = profiles

    override suspend fun loadActiveNodeId(): String? = activeId

    override suspend fun saveNodeProfiles(profiles: List<NodeProfile>, activeNodeId: String?) {
        this.profiles = profiles
        this.activeId = activeNodeId
    }
}
