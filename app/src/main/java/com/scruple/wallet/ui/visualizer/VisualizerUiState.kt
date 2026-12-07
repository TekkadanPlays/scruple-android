package com.scruple.wallet.ui.visualizer

import androidx.compose.runtime.Immutable
import kotlin.math.exp

enum class VisualizerScopeUi {
    DEVICE,
    POOL,
    BOTH,
}

@Immutable
data class PoolOptionUi(
    val id: String,
    val name: String,
)

@Immutable
data class PoolWorkerUi(
    val workerName: String,
    val addressShort: String,
    val reportedHps: Double,
    val shareDifficulty: ULong,
    val bestDifficulty: ULong,
)

@Immutable
data class BlockAnalyticsPointUi(
    val height: Long,
    val timestampSecs: Long,
    val solveTimeSecs: Long,
    val difficultyWork: Double,
    val impliedHashrateHps: Double,
    val txCount: Int,
)

@Immutable
data class MaturityCountdownUi(
    val txidHex: String,
    val amountGrains: Long,
    val minedHeight: Long,
    val unlockHeight: Long,
    val remainingBlocks: Long,
    val estimatedRemainingSecs: Long,
)

@Immutable
data class MinerDominanceUi(
    val address: String,
    val blockCount: Int,
    val sharePct: Double,
)

@Immutable
data class OddsHorizonUi(
    val label: String,
    val probabilityPct: Double,
    val poolProbabilityPct: Double = 0.0,
)

@Immutable
data class RandomxEpochUi(
    val epochIndex: Long = 0L,
    val blocksIntoEpoch: Long = 0L,
    val epochSpan: Long = 2_112L,
    val blocksUntilRotation: Long = 2_112L,
) {
    val progressFraction: Float
        get() = if (epochSpan > 0L) {
            (blocksIntoEpoch.toFloat() / epochSpan.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

@Immutable
data class VisualizerUiState(
    val isConnectedOrPoolActive: Boolean = false,
    val dataSourceLabel: String = "Offline",
    val networkLabel: String = "MAINNET",
    val scope: VisualizerScopeUi = VisualizerScopeUi.DEVICE,
    val savedPools: List<PoolOptionUi> = emptyList(),
    val selectedPoolId: String? = null,
    val poolConfigured: Boolean = false,
    val poolConnectedOrRestOk: Boolean = false,
    val poolName: String = "",
    val poolFeeBps: Int = 0,
    val poolHashrateHps: Double = 0.0,
    val poolActiveWorkers: Int = 0,
    val poolUniqueMiners: Int = 0,
    val poolBlocksFound: Int = 0,
    val poolBlocksConfirmed: Int = 0,
    val poolRoundShares: Long = 0L,
    val poolMinPayoutGrains: Long = 0L,
    val poolTotalPaidGrains: Long = 0L,
    val poolPendingGrains: Long = 0L,
    val poolPaidGrains: Long = 0L,
    val poolAcceptedShares: Long = 0L,
    val poolRejectedShares: Long = 0L,
    val poolExpectedTimeToBlockSecs: Double = 0.0,
    val poolWorkers: List<PoolWorkerUi> = emptyList(),
    val chainHeight: Long = 0L,
    val connectedPeers: Int = 0,
    val mempoolLen: Int = 0,
    val mempoolBytes: Long = 0L,
    val lastBlockAgeSecs: Long = 0L,
    val targetBlockTimeSecs: Long = 300L,
    val yourHashrateHps: Double = 0.0,
    val networkHashrateHps: Double = 0.0,
    val expectedHashesPerBlock: Double = 0.0,
    val nextTargetBitsHex: String = "",
    val genesisDifficultyMultiple: Double = 1.0,
    val nextDifficultyDeltaPct: Double = 0.0,
    val expectedTimeToBlockSecs: Double = 0.0,
    val avgBlockCadenceSecs: Double = 0.0,
    val bestDifficultyRoll: ULong = 0uL,
    val randomxEpoch: RandomxEpochUi = RandomxEpochUi(),
    val oddsHorizons: List<OddsHorizonUi> = defaultOddsHorizons(0.0, 0.0, 0.0),
    val hashrateSeries: List<BlockAnalyticsPointUi> = emptyList(),
    val maturityCountdowns: List<MaturityCountdownUi> = emptyList(),
    val recentMiners: List<MinerDominanceUi> = emptyList(),
    val isRefreshing: Boolean = false,
) {
    companion object {
        const val RANDOMX_EPOCH_LENGTH: Long = 2_048L
        const val RANDOMX_EPOCH_LAG: Long = 64L

        fun computeRandomxEpoch(height: Long): RandomxEpochUi {
            val h = height.coerceAtLeast(0L)
            val firstRot = RANDOMX_EPOCH_LENGTH + RANDOMX_EPOCH_LAG
            return if (h < firstRot) {
                RandomxEpochUi(
                    epochIndex = 0L,
                    blocksIntoEpoch = h,
                    epochSpan = firstRot,
                    blocksUntilRotation = firstRot - h,
                )
            } else {
                val epochIndex = (h - RANDOMX_EPOCH_LAG) / RANDOMX_EPOCH_LENGTH
                val epochStart = epochIndex * RANDOMX_EPOCH_LENGTH + RANDOMX_EPOCH_LAG
                val nextRot = (epochIndex + 1L) * RANDOMX_EPOCH_LENGTH + RANDOMX_EPOCH_LAG
                RandomxEpochUi(
                    epochIndex = epochIndex,
                    blocksIntoEpoch = (h - epochStart).coerceAtLeast(0L),
                    epochSpan = RANDOMX_EPOCH_LENGTH,
                    blocksUntilRotation = (nextRot - h).coerceAtLeast(0L),
                )
            }
        }

        fun defaultOddsHorizons(
            yourHashrateHps: Double,
            expectedHashesPerBlock: Double,
            poolHashrateHps: Double = 0.0,
        ): List<OddsHorizonUi> {
            fun prob(hps: Double, horizonSecs: Double): Double {
                if (hps <= 0.0 || expectedHashesPerBlock <= 0.0) return 0.0
                val rate = (hps * horizonSecs) / expectedHashesPerBlock
                if (!rate.isFinite() || rate <= 0.0) return 0.0
                return ((1.0 - exp(-rate)) * 100.0).coerceIn(0.0, 100.0)
            }
            return listOf(
                OddsHorizonUi("1 hr", prob(yourHashrateHps, 3_600.0), prob(poolHashrateHps, 3_600.0)),
                OddsHorizonUi("24 hrs", prob(yourHashrateHps, 86_400.0), prob(poolHashrateHps, 86_400.0)),
                OddsHorizonUi("7 days", prob(yourHashrateHps, 7.0 * 86_400.0), prob(poolHashrateHps, 7.0 * 86_400.0)),
            )
        }
    }
}

@Immutable
data class VisualizerActions(
    val onRefresh: () -> Unit = {},
    val onScopeSelected: (VisualizerScopeUi) -> Unit = {},
    val onPoolSelected: (String) -> Unit = {},
)
