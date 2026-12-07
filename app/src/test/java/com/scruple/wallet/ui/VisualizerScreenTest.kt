package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.scruple.wallet.ui.theme.ScrupleTheme
import com.scruple.wallet.ui.visualizer.BlockAnalyticsPointUi
import com.scruple.wallet.ui.visualizer.MaturityCountdownUi
import com.scruple.wallet.ui.visualizer.MinerDominanceUi
import com.scruple.wallet.ui.visualizer.VisualizerScreen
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
}
