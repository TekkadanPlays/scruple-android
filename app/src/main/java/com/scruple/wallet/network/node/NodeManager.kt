package com.scruple.wallet.network.node

import com.scruple.wallet.network.dto.AddPeerResultDto
import com.scruple.wallet.network.dto.ChainInfoDto
import com.scruple.wallet.network.dto.RpcException
import com.scruple.wallet.network.rpc.ScrupleRpcApi
import com.scruple.wallet.network.rpc.ScrupleRpcClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Manages multiple saved Scruple node profiles (remote RPC and localhost/LAN), active profile
 * switching, periodic chain/mempool/peer/ban polling, manual [syncNow], peer management
 * ([addPeer], [unbanPeer]), and live [FeeRateTiers] calculation.
 */
class NodeManager(
    private val store: NodeProfileStore = InMemoryNodeProfileStore(),
    private val clientFactory: (NodeProfile) -> ScrupleRpcApi = { profile ->
        ScrupleRpcClient(profile.toEndpointConfig())
    },
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val recentBlocksLimit: Int = DEFAULT_RECENT_BLOCKS_LIMIT
) {
    private val _state = MutableStateFlow(NodeConnectionState())
    val state: StateFlow<NodeConnectionState> = _state.asStateFlow()

    private val _activeClient = MutableStateFlow<ScrupleRpcApi?>(null)
    val activeClient: StateFlow<ScrupleRpcApi?> = _activeClient.asStateFlow()

    private val syncMutex = Mutex()
    private var pollingJob: Job? = null
    private var pollingScope: CoroutineScope? = null

    /**
     * Loads persisted node profiles and active node ID from [store]. If no profiles exist yet,
     * leaves the list empty (callers may seed a default localhost or remote profile).
     */
    suspend fun initialize(): NodeConnectionState {
        val savedProfiles = store.loadNodeProfiles()
        val savedActiveId = store.loadActiveNodeId()
        val resolvedActive = savedProfiles.firstOrNull { it.id == savedActiveId }
            ?: savedProfiles.firstOrNull()
        applyProfilesState(savedProfiles, resolvedActive)
        return _state.value
    }

    /** Adds a new [NodeProfile] or updates an existing profile with the same [NodeProfile.id]. */
    suspend fun addOrUpdateProfile(
        profile: NodeProfile,
        activate: Boolean = false
    ): NodeConnectionState {
        val current = _state.value
        val existingIdx = current.profiles.indexOfFirst { it.id == profile.id }
        val updatedList = if (existingIdx >= 0) {
            current.profiles.toMutableList().apply { set(existingIdx, profile) }
        } else {
            current.profiles + profile
        }

        val shouldActivate = activate ||
            current.activeProfile == null ||
            current.activeProfile.id == profile.id
        val nextActive = if (shouldActivate) profile else current.activeProfile

        store.saveNodeProfiles(updatedList, nextActive?.id)
        val activeChanged = current.activeProfile != nextActive
        applyProfilesState(updatedList, nextActive, resetChainData = activeChanged)
        if (activeChanged) {
            restartPollingIfRunning()
        }
        return _state.value
    }

    /** Removes a saved profile by [profileId]. If it was active, falls back to the first remaining profile. */
    suspend fun removeProfile(profileId: String): NodeConnectionState {
        val current = _state.value
        val updatedList = current.profiles.filterNot { it.id == profileId }
        val wasActive = current.activeProfile?.id == profileId
        val nextActive = if (wasActive) updatedList.firstOrNull() else current.activeProfile

        store.saveNodeProfiles(updatedList, nextActive?.id)
        applyProfilesState(updatedList, nextActive, resetChainData = wasActive)
        if (wasActive) {
            restartPollingIfRunning()
        }
        return _state.value
    }

    /** Switches the active node profile by [profileId]. */
    suspend fun setActiveProfile(profileId: String): Result<NodeProfile> {
        val current = _state.value
        val target = current.profiles.firstOrNull { it.id == profileId }
            ?: return Result.failure(IllegalArgumentException("Node profile not found: $profileId"))

        if (current.activeProfile?.id == target.id && _activeClient.value != null) {
            return Result.success(target)
        }

        store.saveNodeProfiles(current.profiles, target.id)
        applyProfilesState(current.profiles, target, resetChainData = true)
        restartPollingIfRunning()
        return Result.success(target)
    }

    /**
     * Starts periodic health/tip/peer/mempool polling on [scope] using the active profile's
     * [NodeProfile.pollIntervalSecs]. Performs an immediate [syncNow] first.
     */
    fun startPolling(scope: CoroutineScope) {
        pollingScope = scope
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                val profile = _state.value.activeProfile
                if (profile != null) {
                    syncNow()
                    val intervalSecs = profile.pollIntervalSecs
                    if (intervalSecs <= 0) {
                        // Manual polling mode: sync once on start, then stay idle until syncNow().
                        break
                    }
                    delay(intervalSecs * 1_000L)
                } else {
                    delay(IDLE_WAIT_MS)
                }
            }
        }
    }

    /** Stops periodic polling cleanly. */
    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    /**
     * Tests connectivity against a candidate [profile] (e.g., inside the Add/Edit Node sheet)
     * without mutating the currently active node state. Returns `(ChainInfoDto, latencyMs)`.
     */
    suspend fun testConnection(profile: NodeProfile): Result<Pair<ChainInfoDto, Long>> {
        val client = try {
            clientFactory(profile)
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val start = clockEpochMs()
        return client.getInfo().map { info ->
            val latency = (clockEpochMs() - start).coerceAtLeast(0L)
            info to latency
        }
    }

    /**
     * Immediately polls the active node for chain info, recent block headers, live mempool
     * (and recalculated [FeeRateTiers]), connected peers, ban list, and double-spend proofs.
     */
    suspend fun syncNow(): Result<NodeConnectionState> = syncMutex.withLock {
        val profile = _state.value.activeProfile
            ?: return Result.failure(IllegalStateException("No active node profile configured"))
        val client = _activeClient.value
            ?: run {
                val created = runCatching { clientFactory(profile) }.getOrElse { err ->
                    _state.update {
                        it.copy(
                            status = ConnectionStatus.ERROR,
                            errorMessage = err.message ?: "Invalid node configuration"
                        )
                    }
                    return Result.failure(err)
                }
                _activeClient.value = created
                created
            }

        if (_state.value.status == ConnectionStatus.DISCONNECTED) {
            _state.update { it.copy(status = ConnectionStatus.CONNECTING, errorMessage = null) }
        }

        val startMs = clockEpochMs()
        val infoResult = client.getInfo()
        val latencyMs = (clockEpochMs() - startMs).coerceAtLeast(0L)

        val chainInfo = infoResult.getOrElse { err ->
            val nextStatus = if (err is RpcException.Unauthorized) {
                ConnectionStatus.UNAUTHORIZED
            } else {
                ConnectionStatus.ERROR
            }
            _state.update {
                it.copy(
                    status = nextStatus,
                    latencyMs = null,
                    errorMessage = err.message ?: "Failed to reach node"
                )
            }
            return Result.failure(err)
        }

        // Fetch secondary telemetry concurrently; failures here degrade gracefully without losing info.
        val secondary = try {
            coroutineScope {
                val mempoolDeferred = async { client.getMempool().getOrNull() }
                val peersDeferred = async { client.getPeers().getOrNull() }
                val bansDeferred = async { client.getBanList().getOrNull() }
                val headersDeferred = async {
                    client.getHeaders(fromHeight = null, count = recentBlocksLimit).getOrNull()
                }
                val dsProofsDeferred = async { client.getDsProofs().getOrNull() }

                SecondaryPollData(
                    mempool = mempoolDeferred.await(),
                    peers = peersDeferred.await(),
                    bans = bansDeferred.await(),
                    headers = headersDeferred.await()?.headers?.sortedByDescending { it.height },
                    dsProofs = dsProofsDeferred.await()
                )
            }
        } catch (e: CancellationException) {
            throw e
        }

        val mempoolSummary = secondary.mempool ?: _state.value.mempool
        val feeTiers = mempoolSummary?.let { FeeRateTiers.fromMempool(it) } ?: FeeRateTiers()
        val isSyncing = chainInfo.headerHeight > chainInfo.height
        val mismatchWarning = buildNetworkMismatchWarning(profile.network, chainInfo.network)
        val syncedAt = clockEpochMs()

        val updated = _state.updateAndGet { current ->
            current.copy(
                status = if (isSyncing) ConnectionStatus.SYNCING else ConnectionStatus.CONNECTED,
                latencyMs = latencyMs,
                lastSyncedEpochMs = syncedAt,
                errorMessage = null,
                hasPlaintextHttpWarning = profile.hasPlaintextHttpWarning,
                networkMismatchWarning = mismatchWarning,
                chainInfo = chainInfo,
                recentBlocks = secondary.headers ?: current.recentBlocks,
                mempool = mempoolSummary,
                feeTiers = feeTiers,
                peers = secondary.peers ?: current.peers,
                banList = secondary.bans ?: current.banList,
                dsProofs = secondary.dsProofs ?: current.dsProofs
            )
        }
        Result.success(updated)
    }

    /** Connects the active node to an explicit P2P peer (`host:port`) and refreshes peer state. */
    suspend fun addPeer(peerAddr: String): Result<AddPeerResultDto> {
        val client = _activeClient.value
            ?: return Result.failure(IllegalStateException("No active node profile configured"))
        val result = client.addPeer(peerAddr)
        if (result.isSuccess) {
            refreshPeersAndBans(client)
        }
        return result
    }

    /**
     * Attempts to unban [ip] on the active node and refreshes the ban list on success.
     * Standard `scruple v0.1.0-alpha.1` nodes do not expose RPC unbanning and return
     * [RpcException.UnsupportedMethod].
     */
    suspend fun unbanPeer(ip: String): Result<Unit> {
        val client = _activeClient.value
            ?: return Result.failure(IllegalStateException("No active node profile configured"))
        val result = client.unbanPeer(ip)
        if (result.isSuccess) {
            refreshPeersAndBans(client)
        }
        return result
    }

    private suspend fun refreshPeersAndBans(client: ScrupleRpcApi) {
        val peers = client.getPeers().getOrNull()
        val bans = client.getBanList().getOrNull()
        val info = client.getInfo().getOrNull()
        _state.update { current ->
            current.copy(
                chainInfo = info ?: current.chainInfo,
                peers = peers ?: current.peers,
                banList = bans ?: current.banList
            )
        }
    }

    private fun applyProfilesState(
        profiles: List<NodeProfile>,
        active: NodeProfile?,
        resetChainData: Boolean = true
    ) {
        val nextClient = active?.let { profile ->
            runCatching { clientFactory(profile) }.getOrNull()
        }
        _activeClient.value = nextClient

        _state.update { current ->
            if (resetChainData) {
                NodeConnectionState(
                    profiles = profiles,
                    activeProfile = active,
                    status = if (active == null) {
                        ConnectionStatus.DISCONNECTED
                    } else if (nextClient == null) {
                        ConnectionStatus.ERROR
                    } else {
                        ConnectionStatus.DISCONNECTED
                    },
                    errorMessage = if (active != null && nextClient == null) {
                        "Invalid RPC URL: ${active.rpcUrl}"
                    } else {
                        null
                    },
                    hasPlaintextHttpWarning = active?.hasPlaintextHttpWarning ?: false
                )
            } else {
                current.copy(
                    profiles = profiles,
                    activeProfile = active,
                    hasPlaintextHttpWarning = active?.hasPlaintextHttpWarning ?: false
                )
            }
        }
    }

    private fun restartPollingIfRunning() {
        val scope = pollingScope ?: return
        if (pollingJob?.isActive == true) {
            startPolling(scope)
        }
    }

    private fun buildNetworkMismatchWarning(expected: NetworkType, reported: String): String? {
        if (reported.isBlank()) return null
        if (reported.equals(expected.rpcName, ignoreCase = true)) return null
        return "Profile expects ${expected.displayLabel}, but node reports '${reported.uppercase()}'"
    }

    private data class SecondaryPollData(
        val mempool: com.scruple.wallet.network.dto.MempoolSummaryDto?,
        val peers: List<com.scruple.wallet.network.dto.PeerInfoDto>?,
        val bans: List<com.scruple.wallet.network.dto.BanInfoDto>?,
        val headers: List<com.scruple.wallet.network.dto.HeaderInfoDto>?,
        val dsProofs: List<com.scruple.wallet.network.dto.DoubleSpendProofDto>?
    )

    private inline fun <T> MutableStateFlow<T>.updateAndGet(transform: (T) -> T): T {
        while (true) {
            val prev = value
            val next = transform(prev)
            if (compareAndSet(prev, next)) return next
        }
    }

    companion object {
        const val DEFAULT_RECENT_BLOCKS_LIMIT: Int = 30
        private const val IDLE_WAIT_MS: Long = 2_000L
    }
}
