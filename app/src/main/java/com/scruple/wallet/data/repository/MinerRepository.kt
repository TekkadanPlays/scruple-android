package com.scruple.wallet.data.repository

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.scruple.wallet.BuildConfig
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.data.settings.MinerPreferences
import com.scruple.wallet.data.settings.SavedPoolProfile
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.miner.BlockSubmissionResult
import com.scruple.wallet.miner.BlockTemplate
import com.scruple.wallet.miner.ChainTip
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.MinerTelemetry
import com.scruple.wallet.miner.MinerWorkSource
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.PayoutAddress
import com.scruple.wallet.miner.PoolMiningConfig
import com.scruple.wallet.miner.pool.PoolProtocol
import com.scruple.wallet.miner.service.MinerForegroundService
import com.scruple.wallet.network.dto.MineResultDto
import com.scruple.wallet.network.node.NodeManager
import com.scruple.wallet.network.rpc.ScrupleRpcApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Bridges [MinerController] and [MinerForegroundService] with live node RPC ([NodeManager]),
 * non-burn rotating wallet payout addresses ([WalletRepository]), and persisted hardware guard
 * preferences ([SettingsRepository]).
 *
 * Implements [MinerWorkSource] directly:
 * - [getCurrentTip] polls `info` for 200ms stale-template detection.
 * - [peekNextPayoutAddress] resolves the lowest unused even receive address WITHOUT burning it
 *   if mining stops or is cancelled.
 * - [fetchBlockTemplate] calls `get_block_template` with the Bech32m payout address.
 * - [submitBlock] submits the solved block via `submit_block`.
 * - [onBlockAccepted] strictly commits/labels (`"Mined block #<height>"` on both address and
 *   `<height>:0:0` coinbase outpoint), persists the wallet, and rotates to the next unused even address.
 */
class MinerRepository(
    private val nodeManager: NodeManager,
    private val walletRepository: WalletRepository,
    private val settingsRepository: SettingsRepository,
    private val minerController: MinerController,
    private val appContext: Context? = null,
    private val useForegroundService: Boolean = (appContext != null),
) : MinerWorkSource {

    /** Live solo miner telemetry stream from the single shared [MinerController]. */
    val telemetry: StateFlow<MinerTelemetry>
        get() = minerController.telemetry

    /** Active [MinerController] configuration snapshot. */
    val config: StateFlow<MinerConfig>
        get() = minerController.config

    /** Persisted hardware/mining guard preferences stream. */
    val preferences: Flow<MinerPreferences>
        get() = settingsRepository.minerPreferencesFlow

    /** Whether a solo mining session is currently active or paused. */
    val isActive: Boolean
        get() = telemetry.value.status.isRunningOrPaused

    // -----------------------------------------------------------------------
    // MinerWorkSource Implementation
    // -----------------------------------------------------------------------

    override suspend fun getCurrentTip(): ChainTip {
        val rpc = requireActiveRpcClient()
        val info = rpc.getInfo().getOrThrow()
        return ChainTip(
            height = info.height,
            tipHashHex = info.tipHash,
        )
    }

    override suspend fun peekNextPayoutAddress(): PayoutAddress {
        ensureWalletReadyForMining()
        return walletRepository.peekUnusedMiningPayoutAddress().getOrThrow()
    }

    override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
        val rpc = requireActiveRpcClient()
        val dto = rpc.getBlockTemplate(payoutAddress.displayAddress).getOrThrow()
        return BlockTemplate(
            height = dto.height,
            prevHashHex = dto.prevHash,
            targetBits = dto.targetBitsU32.toInt(),
            seedHash = HexCodec.decodeStrict(dto.seedHash),
            headerBytes = HexCodec.decodeStrict(dto.headerHex),
            blockBytes = HexCodec.decodeStrict(dto.blockHex),
        )
    }

    override suspend fun submitBlock(solvedBlockBytes: ByteArray, height: Long): BlockSubmissionResult {
        val rpc = nodeManager.activeClient.value
            ?: return BlockSubmissionResult.Rejected("No active Scruple node configured")
        val blockHex = HexCodec.encode(solvedBlockBytes)
        return rpc.submitBlock(blockHex).fold(
            onSuccess = { dto ->
                BlockSubmissionResult.Accepted(
                    height = dto.height,
                    blockHashHex = dto.hash,
                )
            },
            onFailure = { err ->
                if (err is CancellationException) throw err
                BlockSubmissionResult.Rejected(
                    reason = err.message ?: err::class.simpleName ?: "Block submission rejected",
                )
            },
        )
    }

    override suspend fun onBlockAccepted(
        payoutAddress: PayoutAddress,
        acceptedHeight: Long,
    ): PayoutAddress =
        walletRepository.commitMinedBlockPayout(payoutAddress, acceptedHeight).getOrThrow()

    override suspend fun onMiningCancelled(payoutAddress: PayoutAddress) {
        // Intentionally a no-op: preserves the non-burn invariant so cancelled/stopped mining
        // never burns or skips unused HD receive addresses.
    }

    // -----------------------------------------------------------------------
    // Preferences & Session Lifecycle Orchestration
    // -----------------------------------------------------------------------

    /** Build a [MinerConfig] from persisted [MinerPreferences] for the requested [mode]. */
    suspend fun currentMinerConfig(mode: MiningMode = MiningMode.CONTINUOUS): MinerConfig {
        val prefs = settingsRepository.getSettings().minerPreferences
        return prefs.toMinerConfig(mode)
    }

    suspend fun updatePreferences(preferences: MinerPreferences) {
        settingsRepository.updateMinerPreferences(preferences)
    }

    suspend fun updatePreferences(transform: (MinerPreferences) -> MinerPreferences) {
        settingsRepository.updateMinerPreferences(transform)
    }

    /**
     * Start solo RandomX mining in [mode] (`CONTINUOUS` or `SINGLE_BLOCK`).
     * Validates that an active node RPC client and an unlocked wallet are available first.
     */
    suspend fun startMining(
        mode: MiningMode = MiningMode.CONTINUOUS,
        configOverride: MinerConfig? = null,
    ): Result<MinerConfig> = try {
        requireActiveRpcClient()
        ensureWalletReadyForMining()

        val prefs = settingsRepository.getSettings().minerPreferences
        val resolvedConfig = configOverride ?: prefs.toMinerConfig(mode)

        if (useForegroundService && appContext != null && prefs.backgroundNotification) {
            MinerForegroundService.registerControllerProvider { minerController }
            MinerForegroundService.registerWorkSourceProvider { this }
            val intent = MinerForegroundService.createStartIntent(appContext, resolvedConfig)
            ContextCompat.startForegroundService(appContext, intent)
        } else {
            minerController.start(workSource = this, config = resolvedConfig)
        }
        Result.success(resolvedConfig)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    /**
     * Start open `scruple-pool-v1` pool mining against [poolProfile]. Does NOT require an active RPC node.
     * Uses `poolProfile.customPayoutAddress` if provided (validated for the active wallet/node network),
     * or falls back to the active unlocked wallet's receive address without burning unused addresses.
     */
    suspend fun startPoolMining(
        poolProfile: SavedPoolProfile,
    ): Result<PoolMiningConfig> = try {
        val validUrl = PoolProtocol.validatePoolUrl(poolProfile.url).getOrThrow()
        val settings = settingsRepository.getSettings()
        val prefs = settings.minerPreferences
        if (prefs.fullMemory) {
            // Free ~300 MB of in-process embedded node RAM before allocating the 2 GB RandomX dataset.
            runCatching { nodeManager.stopEmbeddedNode() }
        }
        val customAddr = poolProfile.customPayoutAddress.trim()
        val rewardAddress = if (customAddr.isNotEmpty()) {
            val activeNetwork = walletRepository.state.value.activeNetwork
            AddressCodec.parseAddressForNetwork(customAddr, activeNetwork)
            customAddr
        } else {
            ensureWalletReadyForMining()
            walletRepository.peekUnusedMiningPayoutAddress().getOrThrow().displayAddress
        }

        val poolConfig = PoolMiningConfig(
            poolId = poolProfile.id,
            poolName = poolProfile.name.trim().ifEmpty { validUrl },
            poolUrl = validUrl,
            workerName = poolProfile.worker.trim().ifEmpty { "android" },
            rewardAddress = rewardAddress,
            threads = prefs.threads.coerceIn(1, MinerConfig.maxThreads()),
            fullMemory = prefs.fullMemory,
            requireCharging = prefs.chargingOnly,
            pauseOnThermalThrottle = prefs.pauseOnThermal,
            maxBatteryTempC = prefs.thermalLimitCelsius,
        )
        val agent = "scruple-android/${BuildConfig.VERSION_NAME}"
        if (useForegroundService && appContext != null && prefs.backgroundNotification) {
            MinerForegroundService.registerControllerProvider { minerController }
            val intent = MinerForegroundService.createPoolStartIntent(appContext, poolConfig, agent)
            ContextCompat.startForegroundService(appContext, intent)
        } else {
            minerController.startPool(poolConfig = poolConfig, agent = agent)
        }
        Result.success(poolConfig)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    fun pauseMining(reason: String = "Mining paused by user.") {
        minerController.pause(reason)
    }

    fun resumeMining() {
        minerController.resume()
    }

    fun stopMining() {
        minerController.stop()
        if (useForegroundService && appContext != null) {
            appContext.stopService(Intent(appContext, MinerForegroundService::class.java))
        }
    }

    /** Stop mining and suspend until worker threads and native RandomX memory are freed. */
    suspend fun stopAndJoin() {
        minerController.stopAndJoin()
        if (useForegroundService && appContext != null) {
            appContext.stopService(Intent(appContext, MinerForegroundService::class.java))
        }
    }

    /** Suspend until the active in-process mining session finishes naturally (e.g., `SINGLE_BLOCK`). */
    suspend fun awaitSessionCompletion() {
        minerController.awaitSessionCompletion()
    }

    /** Forward battery state updates to the in-process [MinerController]. */
    fun updateBatteryState(isCharging: Boolean, batteryTempC: Float? = null) {
        minerController.updateBatteryState(isCharging, batteryTempC)
    }

    /** Forward thermal state updates to the in-process [MinerController]. */
    fun updateThermalState(thermalStatus: Int, batteryTempC: Float? = null) {
        minerController.updateThermalState(thermalStatus, batteryTempC)
    }

    /**
     * Trigger synchronous node-side mining (`mine` RPC, useful for devnet/remote desktop nodes)
     * paying to the next unused even receive address and committing labels on accepted blocks.
     */
    suspend fun mineBlocksOnNode(
        blocks: Int = 1,
        threads: Int = 1,
        fullMem: Boolean = false,
    ): Result<MineResultDto> = try {
        val rpc = requireActiveRpcClient()
        val payout = peekNextPayoutAddress()
        val result = rpc.mine(
            address = payout.displayAddress,
            blocks = blocks.coerceAtLeast(1),
            threads = threads.coerceAtLeast(1),
            fullMem = fullMem,
        ).getOrThrow()
        for (mined in result.mined) {
            walletRepository.commitMinedBlockPayout(payout, mined.height)
        }
        Result.success(result)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    fun release() {
        minerController.stop()
        if (useForegroundService) {
            appContext?.stopService(Intent(appContext, MinerForegroundService::class.java))
            MinerForegroundService.registerWorkSourceProvider(null)
            MinerForegroundService.registerControllerProvider(null)
        }
    }

    private suspend fun ensureWalletReadyForMining() {
        var walletState = walletRepository.state.value
        if (!walletState.isUnlocked) {
            walletState = walletRepository.ensureInitialized()
        }
        if (!walletState.isUnlocked) {
            if (walletState.wallets.isEmpty()) {
                throw IllegalStateException("Create a wallet first to start mining")
            } else {
                throw IllegalStateException("Wallet is locked — unlock your wallet to mine")
            }
        }
    }

    private fun requireActiveRpcClient(): ScrupleRpcApi =
        nodeManager.activeClient.value ?: throw IllegalStateException("No active Scruple node configured")

    companion object {
        fun MinerPreferences.toMinerConfig(mode: MiningMode = MiningMode.CONTINUOUS): MinerConfig =
            MinerConfig(
                mode = mode,
                threads = threads.coerceIn(1, MinerConfig.maxThreads()),
                fullMemory = fullMemory,
                requireCharging = chargingOnly,
                pauseOnThermalThrottle = pauseOnThermal,
                maxBatteryTempC = thermalLimitCelsius,
            )
    }
}
