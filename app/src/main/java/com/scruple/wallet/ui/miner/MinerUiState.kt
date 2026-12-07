package com.scruple.wallet.ui.miner

import androidx.compose.runtime.Immutable
import com.scruple.wallet.data.settings.SavedPoolProfile
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerLogEntry
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.MinerTelemetry
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.pow.MemoryGuard

@Immutable
data class PoolEditorUiState(
    val isVisible: Boolean = false,
    val editingPoolId: String? = null,
    val name: String = "",
    val url: String = "",
    val worker: String = "android",
    val customPayoutAddress: String = "",
    val error: String? = null,
)

/**
 * Immutable UI state for the Mine tab, aligned directly with [MinerTelemetry], [MinerConfig],
 * and open `scruple-pool-v1` pool profiles.
 */
@Immutable
data class MinerUiState(
    val status: MinerStatus = MinerStatus.IDLE,
    val targetMode: MinerTargetMode = MinerTargetMode.SOLO,
    val mode: MiningMode = MiningMode.CONTINUOUS,
    val liveHashrateHps: Double = 0.0,
    val peakHashrateHps: Double = 0.0,
    val totalHashes: Long = 0L,
    val bestDifficultyRoll: ULong = 0uL,
    val blocksFound: Long = 0L,
    val blocksAccepted: Long = 0L,
    val blocksRejected: Long = 0L,
    val currentHeight: Long = 0L,
    val currentTargetBitsHex: String = "0x00000000",
    val currentDifficultyWork: String = "0",
    val activePayoutIndex: Int? = null,
    val activePayoutAddress: String? = null,
    val threads: Int = MinerConfig.defaultThreads(),
    val maxThreads: Int = MinerConfig.maxThreads(),
    val fullMemoryRequested: Boolean = false,
    val fullMemoryActive: Boolean = false,
    val fullMemorySupported: Boolean = true,
    val memoryWarningReason: String? = null,
    val deviceTotalRamGb: Double? = null,
    val jitActive: Boolean = true,
    val activeThreads: Int = 0,
    val uptimeMillis: Long = 0L,
    val requireCharging: Boolean = true,
    val pauseOnThermalThrottle: Boolean = true,
    val isCharging: Boolean = false,
    val batteryTempC: Float? = null,
    val thermalStatus: Int = 0,
    val lastError: String? = null,
    val walletReady: Boolean = false,
    val walletActionLabel: String = "Unlock Wallet",
    val nodeConnected: Boolean = false,
    val networkLabel: String = "MAINNET",
    val savedPools: List<SavedPoolProfile> = emptyList(),
    val activePoolId: String? = null,
    val poolConnected: Boolean = false,
    val poolName: String = "",
    val poolUrl: String = "",
    val poolNetwork: String = "",
    val poolFeeBps: Int = 0,
    val poolWorkerId: String = "",
    val poolShareDifficulty: ULong = 0uL,
    val poolAcceptedShares: ULong = 0uL,
    val poolRejectedShares: ULong = 0uL,
    val poolPendingGrains: ULong = 0uL,
    val poolPaidGrains: ULong = 0uL,
    val poolHashrateHps: Double = 0.0,
    val poolWorkers: Int = 0,
    val poolEditor: PoolEditorUiState = PoolEditorUiState(),
    val logs: List<MinerLogEntry> = emptyList(),
) {
    val isRunningOrPaused: Boolean get() = status.isRunningOrPaused
    val isPaused: Boolean get() = status.isPaused
    val activePool: SavedPoolProfile?
        get() = savedPools.firstOrNull { it.id == activePoolId } ?: savedPools.firstOrNull()
    val poolHasRewardAddress: Boolean
        get() = !activePool?.customPayoutAddress.isNullOrBlank() || walletReady
    val canStartMining: Boolean
        get() = !isRunningOrPaused && when (targetMode) {
            MinerTargetMode.SOLO -> walletReady && nodeConnected
            MinerTargetMode.POOL -> activePool != null && poolHasRewardAddress
        }

    companion object {
        fun fromTelemetry(
            telemetry: MinerTelemetry,
            config: MinerConfig,
            memoryAssessment: MemoryGuard.MemoryAssessment? = null,
            walletReady: Boolean = true,
            walletActionLabel: String = "Unlock Wallet",
            nodeConnected: Boolean = true,
            networkLabel: String = "MAINNET",
            fallbackPayoutIndex: Int? = null,
            fallbackPayoutAddress: String? = null,
            selectedTargetMode: MinerTargetMode = MinerTargetMode.SOLO,
            savedPools: List<SavedPoolProfile> = emptyList(),
            activePoolId: String? = null,
            poolEditor: PoolEditorUiState = PoolEditorUiState(),
        ): MinerUiState {
            val effectiveTargetMode = if (telemetry.status.isRunningOrPaused) {
                telemetry.targetMode
            } else {
                selectedTargetMode
            }
            val totalRamGb = memoryAssessment?.totalRamBytes
                ?.takeIf { it > 0L }
                ?.let { it.toDouble() / (1024.0 * 1024.0 * 1024.0) }
            val activePool = savedPools.firstOrNull { it.id == activePoolId } ?: savedPools.firstOrNull()
            val resolvedPayout = if (effectiveTargetMode == MinerTargetMode.POOL) {
                telemetry.activePayoutAddress?.displayAddress
                    ?: activePool?.customPayoutAddress?.takeIf { it.isNotBlank() }
                    ?: fallbackPayoutAddress
            } else {
                telemetry.activePayoutAddress?.displayAddress ?: fallbackPayoutAddress
            }
            val resolvedPayoutIndex = if (effectiveTargetMode == MinerTargetMode.POOL &&
                !activePool?.customPayoutAddress.isNullOrBlank()
            ) {
                null
            } else {
                telemetry.activePayoutAddress?.hdIndex ?: fallbackPayoutIndex
            }
            return MinerUiState(
                status = telemetry.status,
                targetMode = effectiveTargetMode,
                mode = telemetry.mode,
                liveHashrateHps = telemetry.liveHashrateHps,
                peakHashrateHps = telemetry.peakHashrateHps,
                totalHashes = telemetry.totalHashes,
                bestDifficultyRoll = telemetry.bestDifficultyRoll,
                blocksFound = telemetry.blocksFound,
                blocksAccepted = telemetry.blocksAccepted,
                blocksRejected = telemetry.blocksRejected,
                currentHeight = telemetry.currentHeight,
                currentTargetBitsHex = telemetry.currentTargetBitsHex,
                currentDifficultyWork = telemetry.currentDifficultyWork,
                activePayoutIndex = resolvedPayoutIndex,
                activePayoutAddress = resolvedPayout,
                threads = config.threads.coerceIn(1, MinerConfig.maxThreads()),
                maxThreads = MinerConfig.maxThreads(),
                fullMemoryRequested = config.fullMemory,
                fullMemoryActive = telemetry.fullMemoryActive,
                fullMemorySupported = memoryAssessment?.fullMemorySupported ?: true,
                memoryWarningReason = memoryAssessment?.warningReason,
                deviceTotalRamGb = totalRamGb,
                jitActive = telemetry.jitActive,
                activeThreads = telemetry.activeThreads,
                uptimeMillis = telemetry.uptimeMillis,
                requireCharging = config.requireCharging,
                pauseOnThermalThrottle = config.pauseOnThermalThrottle,
                isCharging = telemetry.isCharging,
                batteryTempC = telemetry.batteryTempC,
                thermalStatus = telemetry.thermalStatus,
                lastError = telemetry.lastError,
                walletReady = walletReady,
                walletActionLabel = walletActionLabel,
                nodeConnected = nodeConnected,
                networkLabel = networkLabel,
                savedPools = savedPools,
                activePoolId = activePool?.id,
                poolConnected = telemetry.poolConnected,
                poolName = telemetry.poolName,
                poolUrl = telemetry.poolUrl,
                poolNetwork = telemetry.poolNetwork,
                poolFeeBps = telemetry.poolFeeBps,
                poolWorkerId = telemetry.poolWorkerId,
                poolShareDifficulty = telemetry.poolShareDifficulty,
                poolAcceptedShares = telemetry.poolAcceptedShares,
                poolRejectedShares = telemetry.poolRejectedShares,
                poolPendingGrains = telemetry.poolPendingGrains,
                poolPaidGrains = telemetry.poolPaidGrains,
                poolHashrateHps = telemetry.poolHashrateHps,
                poolWorkers = telemetry.poolWorkers,
                poolEditor = poolEditor,
                logs = telemetry.logs,
            )
        }
    }
}

/**
 * Callback interface decoupling [MinerScreen] from ViewModels/Repositories.
 */
@Immutable
data class MinerActions(
    val onSelectTargetMode: (MinerTargetMode) -> Unit = {},
    val onStartContinuous: () -> Unit = {},
    val onStartSingleBlock: () -> Unit = {},
    val onStartPoolMining: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onThreadsChanged: (Int) -> Unit = {},
    val onFullMemoryChanged: (Boolean) -> Unit = {},
    val onRequireChargingChanged: (Boolean) -> Unit = {},
    val onPauseOnThermalChanged: (Boolean) -> Unit = {},
    val onCopyPayoutAddress: (String) -> Unit = {},
    val onOpenWallet: () -> Unit = {},
    val onSelectPool: (String) -> Unit = {},
    val onOpenAddPool: () -> Unit = {},
    val onEditPool: (SavedPoolProfile) -> Unit = {},
    val onDeletePool: (String) -> Unit = {},
    val onPoolEditorNameChanged: (String) -> Unit = {},
    val onPoolEditorUrlChanged: (String) -> Unit = {},
    val onPoolEditorWorkerChanged: (String) -> Unit = {},
    val onPoolEditorCustomAddressChanged: (String) -> Unit = {},
    val onSavePoolEditor: () -> Unit = {},
    val onDismissPoolEditor: () -> Unit = {},
)
