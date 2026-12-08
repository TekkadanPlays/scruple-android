package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.scruple.wallet.ui.theme.ScrupleTheme
import com.scruple.wallet.ui.visualizer.BlockAnalyticsPointUi
import com.scruple.wallet.ui.visualizer.MaturityCountdownUi
import com.scruple.wallet.ui.visualizer.MinerDominanceUi
import com.scruple.wallet.ui.visualizer.PoolOptionUi
import com.scruple.wallet.ui.visualizer.PoolWorkerUi
import com.scruple.wallet.ui.visualizer.VisualizerScreen
import com.scruple.wallet.ui.visualizer.VisualizerScopeUi
import com.scruple.wallet.ui.visualizer.VisualizerUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class VisualizerScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun captureVisualizerDarkScreenshot() {
        val points = (1..24).map { idx ->
            BlockAnalyticsPointUi(
                height = 14_180L + idx,
                timestampSecs = 1_796_250_000L + idx * 295L,
                solveTimeSecs = if (idx % 5 == 0) 520L else 285L,
                difficultyWork = 4_096.0 + idx * 20.0,
                impliedHashrateHps = 13.6 + (idx % 4) * 0.9,
                txCount = 2 + (idx % 3),
            )
        }
        val state = VisualizerUiState(
            isConnectedOrPoolActive = true,
            dataSourceLabel = "Node RPC",
            networkLabel = "MAINNET",
            chainHeight = 14_204L,
            connectedPeers = 8,
            mempoolLen = 5,
            mempoolBytes = 12_480L,
            lastBlockAgeSecs = 145L,
            targetBlockTimeSecs = 300L,
            yourHashrateHps = 215.4,
            networkHashrateHps = 1_480.0,
            expectedHashesPerBlock = 444_000.0,
            expectedTimeToBlockSecs = 2_061.0,
            avgBlockCadenceSecs = 302.0,
            bestDifficultyRoll = 18_420uL,
            oddsHorizons = VisualizerUiState.defaultOddsHorizons(215.4, 444_000.0),
            hashrateSeries = points,
            maturityCountdowns = listOf(
                MaturityCountdownUi(
                    txidHex = "aa".repeat(32),
                    amountGrains = 100_000_000L,
                    minedHeight = 14_195L,
                    unlockHeight = 14_219L,
                    remainingBlocks = 15L,
                    estimatedRemainingSecs = 4_500L,
                ),
            ),
            recentMiners = listOf(
                MinerDominanceUi("xsl1qw4a9c00000000000000000000000000000abc", 7, 58.3),
                MinerDominanceUi("xsl1qz8f1k00000000000000000000000000000xyz", 5, 41.7),
            ),
        )

        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                VisualizerScreen(state = state)
            }
        }

        composeRule.onNodeWithText("Visualizer").assertIsDisplayed()
        composeRule.onNodeWithText("POISSON BLOCK ODDS RADAR", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("60-BLOCK NETWORK HASHRATE", substring = true).assertIsDisplayed()

        val png = ComposeScreenshotCapture.capture(composeRule, "visualizer_dark.png")
        assertTrue("visualizer_dark.png must exist and be non-empty", png.exists() && png.length() > 1_000L)
    }

    @Test
    fun captureVisualizerPoolAndDifficultyDarkScreenshot() {
        val points = (1..24).map { idx ->
            BlockAnalyticsPointUi(
                height = 712L + idx,
                timestampSecs = 1_796_600_000L + idx * 290L,
                solveTimeSecs = if (idx % 4 == 0) 480L else 270L,
                difficultyWork = 1_048_577.0 + idx * 25_000.0,
                impliedHashrateHps = 3_500.0 + idx * 75.0,
                txCount = 2,
            )
        }
        val state = VisualizerUiState(
            isConnectedOrPoolActive = true,
            dataSourceLabel = "Node + Pool",
            networkLabel = "MAINNET",
            scope = VisualizerScopeUi.BOTH,
            savedPools = listOf(PoolOptionUi("p1", "Pool A")),
            selectedPoolId = "p1",
            poolConfigured = true,
            poolConnectedOrRestOk = true,
            poolName = "Pool A",
            poolFeeBps = 100,
            poolHashrateHps = 1_850.0,
            poolActiveWorkers = 2,
            poolUniqueMiners = 2,
            poolBlocksFound = 3,
            poolMinPayoutGrains = 10_000_000L,
            poolPendingGrains = 2_500_000L,
            poolPaidGrains = 99_000_000L,
            poolAcceptedShares = 42L,
            poolExpectedTimeToBlockSecs = 900.0,
            poolWorkers = listOf(
                PoolWorkerUi("desktop", "xsl1p...mv05j", 1_747.0, 8192uL, 12_000uL),
                PoolWorkerUi("phone", "xsl1p...mv05j", 103.0, 1024uL, 4_096uL),
            ),
            chainHeight = 736L,
            connectedPeers = 6,
            yourHashrateHps = 103.0,
            networkHashrateHps = 4_200.0,
            expectedHashesPerBlock = 1_650_000.0,
            nextTargetBitsHex = "0x1e0aa000",
            genesisDifficultyMultiple = 1.57,
            nextDifficultyDeltaPct = 4.2,
            expectedTimeToBlockSecs = 16_019.0,
            avgBlockCadenceSecs = 288.0,
            bestDifficultyRoll = 12_000uL,
            randomxEpoch = VisualizerUiState.computeRandomxEpoch(736L),
            oddsHorizons = VisualizerUiState.defaultOddsHorizons(103.0, 1_650_000.0, 1_850.0),
            hashrateSeries = points,
        )

        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                VisualizerScreen(state = state)
            }
        }

        composeRule.onNodeWithText("Visualizer").assertIsDisplayed()
        composeRule.onNodeWithText("POOL WORKERS & PAYOUT TELEMETRY", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("MIN PAYOUT THRESHOLD").assertIsDisplayed()
        composeRule.onNodeWithText("Below 0.1 XSL minimum payout", substring = true).assertIsDisplayed()
        val png = ComposeScreenshotCapture.capture(composeRule, "visualizer_pool_dark.png")
        assertTrue("visualizer_pool_dark.png must exist and be non-empty", png.exists() && png.length() > 1_000L)
    }
}
