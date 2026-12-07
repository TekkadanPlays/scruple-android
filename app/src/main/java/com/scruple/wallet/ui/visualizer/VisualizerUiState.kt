package com.scruple.wallet.ui.visualizer

import androidx.compose.runtime.Immutable
import kotlin.math.exp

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
)

@Immutable
data class VisualizerUiState(
    val isConnectedOrPoolActive: Boolean = false,
    val dataSourceLabel: String = "Offline",
    val networkLabel: String = "MAINNET",
    val chainHeight: Long = 0L,
    val connectedPeers: Int = 0,
    val mempoolLen: Int = 0,
    val mempoolBytes: Long = 0L,
    val lastBlockAgeSecs: Long = 0L,
    val targetBlockTimeSecs: Long = 300L,
    val yourHashrateHps: Double = 0.0,
    val networkHashrateHps: Double = 0.0,
    val expectedHashesPerBlock: Double = 0.0,
    val expectedTimeToBlockSecs: Double = 0.0,
    val avgBlockCadenceSecs: Double = 0.0,
    val bestDifficultyRoll: ULong = 0uL,
    val oddsHorizons: List<OddsHorizonUi> = defaultOddsHorizons(0.0, 0.0),
    val hashrateSeries: List<BlockAnalyticsPointUi> = emptyList(),
    val maturityCountdowns: List<MaturityCountdownUi> = emptyList(),
    val recentMiners: List<MinerDominanceUi> = emptyList(),
    val isRefreshing: Boolean = false,
) {
    companion object {
        fun defaultOddsHorizons(
            yourHashrateHps: Double,
            expectedHashesPerBlock: Double,
        ): List<OddsHorizonUi> {
            fun prob(horizonSecs: Double): Double {
                if (yourHashrateHps <= 0.0 || expectedHashesPerBlock <= 0.0) return 0.0
                val rate = (yourHashrateHps * horizonSecs) / expectedHashesPerBlock
                if (!rate.isFinite() || rate <= 0.0) return 0.0
                return ((1.0 - exp(-rate)) * 100.0).coerceIn(0.0, 100.0)
            }
            return listOf(
                OddsHorizonUi("1 hr", prob(3_600.0)),
                OddsHorizonUi("24 hrs", prob(86_400.0)),
                OddsHorizonUi("7 days", prob(7.0 * 86_400.0)),
            )
        }
    }
}

@Immutable
data class VisualizerActions(
    val onRefresh: () -> Unit = {},
)
