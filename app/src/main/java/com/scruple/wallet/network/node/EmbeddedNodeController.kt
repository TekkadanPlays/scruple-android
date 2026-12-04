package com.scruple.wallet.network.node

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Lifecycle state of the in-process embedded Scruple Rust node (`libscruple_node.so`). */
enum class EmbeddedNodeStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR,
}

/** Reactive telemetry snapshot for [EmbeddedNodeController]. */
data class EmbeddedNodeState(
    val status: EmbeddedNodeStatus = EmbeddedNodeStatus.STOPPED,
    val activeNetwork: NetworkType? = null,
    val rpcPort: Int = 0,
    val dataDir: String? = null,
    val pruneBlocks: Int = EmbeddedNodeController.DEFAULT_PRUNE_BLOCKS,
    val errorMessage: String? = null,
) {
    val isRunning: Boolean get() = status == EmbeddedNodeStatus.RUNNING
    val isStarting: Boolean get() = status == EmbeddedNodeStatus.STARTING
}

/** Connection details returned when the embedded node is up and accepting local JSON-RPC calls. */
data class StartedEmbeddedNode(
    val network: NetworkType,
    val rpcUrl: String,
    val rpcPort: Int,
    val cookie: String,
)

/**
 * JNI backend abstraction matching `com.scruple.wallet.network.node.EmbeddedNodeNative`,
 * allowing deterministic JVM unit testing with fake backends.
 */
interface EmbeddedNodeBackend {
    fun isAvailable(): Boolean
    fun startNode(
        network: String,
        dataDir: String,
        rpcPort: Int,
        p2pPort: Int,
        pruneBlocks: Int,
    ): String

    fun stopNode()
    fun isRunning(): Boolean
    fun getActiveNetwork(): String?
    fun getRpcPort(): Int
    fun getRpcCookie(): String?
    fun getLastError(): String?
}

/**
 * Production [EmbeddedNodeBackend] delegating directly to [EmbeddedNodeNative]
 * (backed by `libscruple_node.so`).
 */
object NativeEmbeddedNodeBackend : EmbeddedNodeBackend {
    override fun isAvailable(): Boolean = EmbeddedNodeNative.isAvailable()

    override fun startNode(
        network: String,
        dataDir: String,
        rpcPort: Int,
        p2pPort: Int,
        pruneBlocks: Int,
    ): String = EmbeddedNodeNative.startNode(
        network = network,
        dataDir = dataDir,
        rpcPort = rpcPort,
        p2pPort = p2pPort,
        pruneBlocks = pruneBlocks,
    )

    override fun stopNode() = EmbeddedNodeNative.stopNode()

    override fun isRunning(): Boolean = EmbeddedNodeNative.isRunning()

    override fun getActiveNetwork(): String? = EmbeddedNodeNative.getActiveNetwork()

    override fun getRpcPort(): Int = EmbeddedNodeNative.getRpcPort()

    override fun getRpcCookie(): String? = EmbeddedNodeNative.getRpcCookie()

    override fun getLastError(): String? = EmbeddedNodeNative.getLastError()
}

/**
 * Thread-safe lifecycle controller for the embedded in-phone Scruple node (`libscruple_node.so`).
 *
 * Isolates chainstate storage per network (`<baseDataDir>/mainnet`, `testnet`, `devnet`),
 * serializes start/restart/stop transitions via a [Mutex], and returns the fresh per-launch
 * `.cookie` token for automatic injection into `ScrupleRpcClient`.
 */
class EmbeddedNodeController(
    private val baseDataDir: File,
    private val backend: EmbeddedNodeBackend = NativeEmbeddedNodeBackend,
    val defaultPruneBlocks: Int = DEFAULT_PRUNE_BLOCKS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(EmbeddedNodeState(pruneBlocks = defaultPruneBlocks))
    val state: StateFlow<EmbeddedNodeState> = _state.asStateFlow()

    @Volatile
    private var activeStarted: StartedEmbeddedNode? = null

    /**
     * Ensures the embedded node is running on [network]. If already running on the exact same
     * network, returns the active endpoint + cookie immediately without restarting.
     */
    suspend fun ensureRunning(
        network: NetworkType,
        preferredRpcPort: Int = network.defaultRpcPort,
    ): Result<StartedEmbeddedNode> = mutex.withLock {
        val existing = activeStarted
        if (existing != null && existing.network == network) {
            val stillRunning = withContext(ioDispatcher) { backend.isRunning() }
            if (stillRunning) {
                val liveCookie = withContext(ioDispatcher) {
                    backend.getRpcCookie()?.takeIf { it.isNotBlank() }
                } ?: existing.cookie
                val livePort = withContext(ioDispatcher) {
                    backend.getRpcPort().takeIf { it > 0 }
                } ?: existing.rpcPort
                val refreshed = existing.copy(
                    rpcPort = livePort,
                    rpcUrl = "http://127.0.0.1:$livePort",
                    cookie = liveCookie,
                )
                activeStarted = refreshed
                _state.value = EmbeddedNodeState(
                    status = EmbeddedNodeStatus.RUNNING,
                    activeNetwork = network,
                    rpcPort = livePort,
                    dataDir = File(baseDataDir, network.rpcName).absolutePath,
                    pruneBlocks = defaultPruneBlocks,
                    errorMessage = null,
                )
                return@withLock Result.success(refreshed)
            }
        }
        startLocked(network = network, preferredRpcPort = preferredRpcPort)
    }

    /** Gracefully stops any running embedded node and starts a fresh instance on [network]. */
    suspend fun restart(
        network: NetworkType,
        preferredRpcPort: Int = network.defaultRpcPort,
    ): Result<StartedEmbeddedNode> = mutex.withLock {
        withContext(ioDispatcher) {
            runCatching { backend.stopNode() }
        }
        activeStarted = null
        startLocked(network = network, preferredRpcPort = preferredRpcPort)
    }

    /** Gracefully shuts down the embedded node, releasing TCP sockets and `chain.redb` locks. */
    suspend fun stop() = mutex.withLock {
        withContext(ioDispatcher) {
            runCatching { backend.stopNode() }
        }
        activeStarted = null
        _state.value = EmbeddedNodeState(
            status = EmbeddedNodeStatus.STOPPED,
            activeNetwork = null,
            rpcPort = 0,
            dataDir = null,
            pruneBlocks = defaultPruneBlocks,
            errorMessage = null,
        )
    }

    private suspend fun startLocked(
        network: NetworkType,
        preferredRpcPort: Int,
    ): Result<StartedEmbeddedNode> {
        val available = withContext(ioDispatcher) { backend.isAvailable() }
        if (!available) {
            val msg = "On-phone Scruple node native library (libscruple_node.so) is not available"
            activeStarted = null
            _state.value = EmbeddedNodeState(
                status = EmbeddedNodeStatus.ERROR,
                activeNetwork = network,
                rpcPort = 0,
                dataDir = null,
                pruneBlocks = defaultPruneBlocks,
                errorMessage = msg,
            )
            return Result.failure(IllegalStateException(msg))
        }

        val networkDir = File(baseDataDir, network.rpcName)
        _state.value = EmbeddedNodeState(
            status = EmbeddedNodeStatus.STARTING,
            activeNetwork = network,
            rpcPort = preferredRpcPort,
            dataDir = networkDir.absolutePath,
            pruneBlocks = defaultPruneBlocks,
            errorMessage = null,
        )

        return try {
            val started = withContext(ioDispatcher) {
                if (!networkDir.exists() && !networkDir.mkdirs()) {
                    throw IllegalStateException("Failed to create node data directory: ${networkDir.absolutePath}")
                }
                val rawCookie = backend.startNode(
                    network = network.rpcName,
                    dataDir = networkDir.absolutePath,
                    rpcPort = preferredRpcPort,
                    p2pPort = 0,
                    pruneBlocks = defaultPruneBlocks,
                )
                val cookie = rawCookie.trim().ifEmpty {
                    backend.getRpcCookie()?.trim().orEmpty()
                }
                if (cookie.isEmpty()) {
                    val lastErr = backend.getLastError()
                    throw IllegalStateException(
                        lastErr?.takeIf { it.isNotBlank() }
                            ?: "Embedded node failed to start (empty RPC cookie)",
                    )
                }
                val boundPort = backend.getRpcPort().takeIf { it > 0 } ?: preferredRpcPort
                StartedEmbeddedNode(
                    network = network,
                    rpcUrl = "http://127.0.0.1:$boundPort",
                    rpcPort = boundPort,
                    cookie = cookie,
                )
            }
            activeStarted = started
            _state.value = EmbeddedNodeState(
                status = EmbeddedNodeStatus.RUNNING,
                activeNetwork = network,
                rpcPort = started.rpcPort,
                dataDir = networkDir.absolutePath,
                pruneBlocks = defaultPruneBlocks,
                errorMessage = null,
            )
            Result.success(started)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            activeStarted = null
            val detail = t.message?.takeIf { it.isNotBlank() }
                ?: runCatching { backend.getLastError() }.getOrNull()
                ?: "Failed to start embedded ${network.displayName} node"
            _state.value = EmbeddedNodeState(
                status = EmbeddedNodeStatus.ERROR,
                activeNetwork = network,
                rpcPort = 0,
                dataDir = networkDir.absolutePath,
                pruneBlocks = defaultPruneBlocks,
                errorMessage = detail,
            )
            Result.failure(t)
        }
    }

    companion object {
        /** ~3.5 days of pruned block history (headers + full UTXO set + seen_addresses retained). */
        const val DEFAULT_PRUNE_BLOCKS: Int = 1_000
    }
}
