package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.scruple.wallet.ScrupleAppContent
import com.scruple.wallet.ScrupleDestination
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.ui.coins.CoinsUiState
import com.scruple.wallet.ui.miner.MinerUiState
import com.scruple.wallet.ui.node.NodeConnectionBadge
import com.scruple.wallet.ui.node.NodeUiState
import com.scruple.wallet.ui.theme.ScrupleTheme
import com.scruple.wallet.ui.wallet.BalanceBreakdownUi
import com.scruple.wallet.ui.wallet.NodeStatusUi
import com.scruple.wallet.ui.wallet.WalletSummaryUi
import com.scruple.wallet.ui.wallet.WalletUiState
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
class AppShellScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun navigationAndScreenshotCaptureWork() {
        composeRule.setContent {
            var destination by remember { mutableStateOf(ScrupleDestination.WALLET) }
            ScrupleTheme(darkTheme = true) {
                ScrupleAppContent(
                    selectedDestination = destination,
                    onSelectDestination = { destination = it },
                    walletState = WalletUiState(
                        activeWallet = WalletSummaryUi(
                            id = "vault",
                            name = "Primary Vault",
                            isEncrypted = true,
                            isActive = true,
                        ),
                        balance = BalanceBreakdownUi(spendableGrains = 12_5000_0000L, utxoCount = 2),
                        networkLabel = "TESTNET",
                        nodeStatus = NodeStatusUi.CONNECTED,
                        chainHeight = 14_205L,
                        headerHeight = 14_205L,
                    ),
                    coinsState = CoinsUiState(walletOpen = true),
                    minerState = MinerUiState(
                        status = MinerStatus.IDLE,
                        liveHashrateHps = 0.0,
                        walletReady = true,
                        nodeConnected = true,
                    ),
                    nodeState = NodeUiState(
                        connectionStatus = NodeConnectionBadge.DISCONNECTED,
                    ),
                )
            }
        }

        // Verify initial Wallet tab and capture screenshot
        composeRule.onNodeWithText("Primary Vault").assertIsDisplayed()
        composeRule.onNodeWithText("Send").assertIsDisplayed()
        composeRule.onNodeWithText("Receive").assertIsDisplayed()
        val walletPng = ComposeScreenshotCapture.capture(composeRule, "wallet_shell_dark.png")
        assertTrue("Screenshot should exist and be non-empty", walletPng.exists() && walletPng.length() > 1000)

        // Navigate across all 4 tabs
        composeRule.onNodeWithText("Coins").performClick()
        composeRule.onNodeWithText("UTXOs").assertIsDisplayed()

        composeRule.onNodeWithText("Mine").performClick()
        composeRule.onNodeWithText("0.00 H/s").assertIsDisplayed()
        composeRule.onNodeWithText("Start Mining").assertIsDisplayed()

        composeRule.onNodeWithText("Visualizer").performClick()
        composeRule.onNodeWithText("POISSON BLOCK ODDS RADAR").assertIsDisplayed()

        composeRule.onNodeWithText("Node").performClick()
        composeRule.onNodeWithText("DISCONNECTED").assertIsDisplayed()
    }
}
