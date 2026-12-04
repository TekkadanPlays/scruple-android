package com.scruple.wallet.ui.miner

import androidx.compose.runtime.Immutable
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerLogEntry
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTelemetry
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.pow.MemoryGuard

/**
 * Immutable UI state for the Mine tab, aligned directly with [MinerTelemetry] and [MinerConfig].
 */
@Immutable
data class MinerUiState(
    val status: MinerStatus = MinerStatus.IDLE,
    val mode: MiningMode = MiningMode.CONTINUOUS,
    val liveHashrateHps: Double = 0.0,
    val peakHashrateHps: Double = 0.0,
    val totalHashes: Long = 0L,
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
    val logs: List<MinerLogEntry> = emptyList(),
) {
    val isRunningOrPaused: Boolean get() = status.isRunningOrPaused
    val isPaused: Boolean get() = status.isPaused
    val canStartMining: Boolean get() = !isRunningOrPaused && walletReady && nodeConnected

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
        ): MinerUiState {
            val totalRamGb = memoryAssessment?.totalRamBytes
                ?.takeIf { it > 0L }
                ?.let { it.toDouble() / (1024.0 * 1024.0 * 1024.0) }
            return MinerUiState(
                status = telemetry.status,
                mode = telemetry.mode,
                liveHashrateHps = telemetry.liveHashrateHps,
                peakHashrateHps = telemetry.peakHashrateHps,
                totalHashes = telemetry.totalHashes,
                blocksFound = telemetry.blocksFound,
                blocksAccepted = telemetry.blocksAccepted,
                blocksRejected = telemetry.blocksRejected,
                currentHeight = telemetry.currentHeight,
                currentTargetBitsHex = telemetry.currentTargetBitsHex,
                currentDifficultyWork = telemetry.currentDifficultyWork,
                activePayoutIndex = telemetry.activePayoutAddress?.hdIndex ?: fallbackPayoutIndex,
                activePayoutAddress = telemetry.activePayoutAddress?.displayAddress ?: fallbackPayoutAddress,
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
    val onStartContinuous: () -> Unit = {},
    val onStartSingleBlock: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onThreadsChanged: (Int) -> Unit = {},
    val onFullMemoryChanged: (Boolean) -> Unit = {},
    val onRequireChargingChanged: (Boolean) -> Unit = {},
    val onPauseOnThermalChanged: (Boolean) -> Unit = {},
    val onCopyPayoutAddress: (String) -> Unit = {},
    val onOpenWallet: () -> Unit = {},
)
