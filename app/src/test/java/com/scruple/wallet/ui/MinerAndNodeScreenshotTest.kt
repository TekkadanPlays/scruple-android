package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.scruple.wallet.data.settings.SavedPoolProfile
import com.scruple.wallet.miner.MinerLogEntry
import com.scruple.wallet.miner.MinerLogLevel
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.ui.miner.MinerActions
import com.scruple.wallet.ui.miner.MinerScreen
import com.scruple.wallet.ui.miner.MinerUiState
import com.scruple.wallet.ui.node.NodeActions
import com.scruple.wallet.ui.node.NodeBanItemUi
import com.scruple.wallet.ui.node.NodeBlockItemUi
import com.scruple.wallet.ui.node.NodeConnectionBadge
import com.scruple.wallet.ui.node.NodeFeeTiersUi
import com.scruple.wallet.ui.node.NodeMempoolTxItemUi
import com.scruple.wallet.ui.node.NodeNetworkBadge
import com.scruple.wallet.ui.node.NodePeerItemUi
import com.scruple.wallet.ui.node.NodeProfileItemUi
import com.scruple.wallet.ui.node.NodeScreen
import com.scruple.wallet.ui.node.NodeSubTab
import com.scruple.wallet.ui.node.NodeUiState
import com.scruple.wallet.ui.node.ThemeOption
import com.scruple.wallet.ui.node.swapDefaultRpcPort
import com.scruple.wallet.ui.theme.ScrupleTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MinerAndNodeScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val brainDir = File("/home/barry/.gemini/antigravity-cli/brain/618063aa-68a3-4be0-966a-0ae0537bd89a")

    private fun saveToBrain(captured: File, targetName: String) {
        if (brainDir.exists() || brainDir.mkdirs()) {
            captured.copyTo(File(brainDir, targetName), overwrite = true)
        }
    }

    private fun sampleActiveMinerState(): MinerUiState = MinerUiState(
        status = MinerStatus.MINING,
        mode = MiningMode.CONTINUOUS,
        liveHashrateHps = 184.6,
        peakHashrateHps = 212.4,
        totalHashes = 1_482_900L,
        blocksFound = 3L,
        blocksAccepted = 3L,
        blocksRejected = 0L,
        currentHeight = 14_208L,
        currentTargetBitsHex = "0x1f0fffff",
        currentDifficultyWork = "4096",
        activePayoutIndex = 6,
        activePayoutAddress = "txsl1pwzaqg8q7czlenjd22m38w5a8qd90wnuhzkl7udtfvrp9vj8820cq5mvr7f",
        threads = 4,
        maxThreads = 8,
        fullMemoryRequested = false,
        fullMemoryActive = false,
        fullMemorySupported = true,
        deviceTotalRamGb = 8.0,
        jitActive = true,
        activeThreads = 4,
        uptimeMillis = 2_614_000L, // 43m 34s
        requireCharging = true,
        pauseOnThermalThrottle = true,
        isCharging = true,
        batteryTempC = 35.4f,
        thermalStatus = 0,
        walletReady = true,
        nodeConnected = true,
        networkLabel = "TESTNET",
        logs = listOf(
            MinerLogEntry(1_796_258_100_000L, MinerLogLevel.INFO, "RandomX ready: Light 256 MB · JIT active."),
            MinerLogEntry(1_796_258_420_000L, MinerLogLevel.SUCCESS, "Mined block #14207 accepted! Rotated next payout -> [#6] txsl1pwz…5mvr7f"),
            MinerLogEntry(1_796_258_510_000L, MinerLogLevel.INFO, "Template refreshed for height #14208 (0x1f0fffff)."),
        ),
    )

    private fun sampleConnectedNodeState(selectedTab: NodeSubTab = NodeSubTab.BLOCKS): NodeUiState {
        val activeProfile = NodeProfileItemUi(
            id = "home-testnet",
            name = "Home Testnet Node",
            rpcUrl = "https://node.home.arpa:28332",
            network = NodeNetworkBadge.TESTNET,
            hasCookieAuth = true,
            isHttps = true,
            isLoopback = false,
            isActive = true,
        )
        val lanProfile = NodeProfileItemUi(
            id = "lan-devnet",
            name = "LAN Devnet Rig",
            rpcUrl = "http://192.168.1.42:18332",
            network = NodeNetworkBadge.DEVNET,
            hasCookieAuth = true,
            isHttps = false,
            isLoopback = false,
            isActive = false,
        )
        return NodeUiState(
            profiles = listOf(activeProfile, lanProfile),
            activeProfile = activeProfile,
            connectionStatus = NodeConnectionBadge.CONNECTED,
            latencyMs = 14L,
            chainHeight = 14_208L,
            headerHeight = 14_208L,
            tipHashHex = "de68323226b3b869abdd433e57dbeb1cccadeb18c6a28e7bbfe453060553cd67",
            genesisHashHex = "a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b",
            epoch0SeedHex = "9855f54fb67f456d3c5d7617137ac3b080327b682953553ffe954b884bdf1191",
            nextTargetBitsHex = "0x1f0fffff",
            prunedBelowHeight = 0L,
            txIndexEnabled = true,
            utxoCount = 4_812,
            mempoolCount = 3,
            mempoolBytes = 1_194L,
            feeTiers = NodeFeeTiersUi(
                minGrPerByte = 1L,
                normalGrPerByte = 2L,
                priorityGrPerByte = 5L,
                mempoolTxCount = 3,
            ),
            recentBlocks = listOf(
                NodeBlockItemUi(14_208L, "de68323226b3b869abdd433e57dbeb1cccadeb18c6a28e7bbfe453060553cd67", 4, 1_482, 1_796_258_700L),
                NodeBlockItemUi(14_207L, "770d83364990e2969ab7c08bcca75df4cc457b9b935709f4a32b5a2e6d9c6886", 2, 514, 1_796_258_400L),
                NodeBlockItemUi(14_206L, "48f985e40160615905af1ca0c5ad284e4ffb417f89813cbb08427f3edcf994fa", 1, 126, 1_796_258_100L),
            ),
            mempoolTxs = listOf(
                NodeMempoolTxItemUi("83df3e1d8e730722263232a70bb0c041c32c03b716f12ed68cdb0b0cd2d190c7", 1, 2, 341, 1_023L, 3.0),
                NodeMempoolTxItemUi("bdf5dcb8a8b02ffdc0dfbb812fbd29d13f6305aefb2344a3feb703e7774055a5", 2, 2, 612, 1_224L, 2.0),
            ),
            activePeers = listOf(
                NodePeerItemUi("seed1.testnet.scruple.money:28333", true, 14_208L, 18L, 5_420L, 0),
                NodePeerItemUi("192.168.1.18:28333", false, 14_208L, 4L, 1_240L, 0),
                NodePeerItemUi("203.0.113.42:28333", true, 14_207L, 62L, 845L, 15),
            ),
            knownPeers = listOf("seed2.testnet.scruple.money:28333", "seed3.testnet.scruple.money:28333"),
            bannedIps = listOf(
                NodeBanItemUi("198.51.100.77", 100, 3_240L, "invalid RandomX proof-of-work"),
            ),
            selectedTab = selectedTab,
            themeOption = ThemeOption.DARK,
            screenCaptureProtectionEnabled = true,
        )
    }

    @Test
    fun captureMinerDarkScreenshot() {
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                MinerScreen(state = sampleActiveMinerState())
            }
        }

        composeRule.onNodeWithText("184.6 H/s").assertIsDisplayed()
        composeRule.onNodeWithText("MINING").assertIsDisplayed()
        composeRule.onNodeWithText("TESTNET").assertIsDisplayed()
        composeRule.onNodeWithText("Stop Mining").assertIsDisplayed()

        val png = ComposeScreenshotCapture.capture(composeRule, "miner_dark.png")
        assertTrue(png.exists() && png.length() > 1_000L)
        saveToBrain(png, "miner_dark.png")
    }

    @Test
    fun captureMinerLightScreenshot() {
        composeRule.setContent {
            ScrupleTheme(darkTheme = false) {
                MinerScreen(state = sampleActiveMinerState())
            }
        }

        composeRule.onNodeWithText("184.6 H/s").assertIsDisplayed()
        composeRule.onNodeWithText("Stop Mining").assertIsDisplayed()

        val png = ComposeScreenshotCapture.capture(composeRule, "miner_light.png")
        assertTrue(png.exists() && png.length() > 1_000L)
        saveToBrain(png, "miner_light.png")
    }

    @Test
    fun captureNodeDarkScreenshots() {
        var currentTab = NodeSubTab.BLOCKS
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                NodeScreen(
                    state = sampleConnectedNodeState(selectedTab = currentTab),
                    actions = NodeActions(onSelectTab = { currentTab = it }),
                )
            }
        }

        composeRule.onNodeWithText("Home Testnet Node").assertIsDisplayed()
        composeRule.onNodeWithText("CONNECTED").assertIsDisplayed()
        composeRule.onNodeWithText("Mainnet").assertIsDisplayed()
        composeRule.onNodeWithText("Testnet").assertIsDisplayed()
        composeRule.onNodeWithText("Devnet").assertIsDisplayed()
        composeRule.onAllNodesWithText("#14,208").onFirst().assertIsDisplayed()

        val png = ComposeScreenshotCapture.capture(composeRule, "node_dark.png")
        assertTrue(png.exists() && png.length() > 1_000L)
        saveToBrain(png, "node_dark.png")
    }

    @Test
    fun captureNodePeersDarkScreenshot() {
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                NodeScreen(state = sampleConnectedNodeState(selectedTab = NodeSubTab.PEERS))
            }
        }

        composeRule.onNodeWithText("Home Testnet Node").assertIsDisplayed()
        composeRule.onNodeWithText("Peers").performClick()

        val png = ComposeScreenshotCapture.capture(composeRule, "node_peers_dark.png")
        assertTrue(png.exists() && png.length() > 1_000L)
        saveToBrain(png, "node_peers_dark.png")
    }

    @Test
    fun networkSwitcherCallbackAndRpcPortAutoSwapWork() {
        val selected = mutableListOf<NodeNetworkBadge>()
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                NodeScreen(
                    state = sampleConnectedNodeState(selectedTab = NodeSubTab.BLOCKS),
                    actions = NodeActions(onSelectNetwork = { selected.add(it) }),
                )
            }
        }

        composeRule.onNodeWithText("Mainnet").performClick()
        composeRule.onNodeWithText("Devnet").performClick()
        assertEquals(listOf(NodeNetworkBadge.MAINNET, NodeNetworkBadge.DEVNET), selected)

        assertEquals(
            "http://127.0.0.1:28332",
            swapDefaultRpcPort("http://127.0.0.1:18332", NodeNetworkBadge.MAINNET, NodeNetworkBadge.TESTNET),
        )
        assertEquals(
            "https://node.home.arpa:18332/rpc",
            swapDefaultRpcPort("https://node.home.arpa:28332/rpc", NodeNetworkBadge.TESTNET, NodeNetworkBadge.MAINNET),
        )
        assertEquals(
            "https://custom.node:9999",
            swapDefaultRpcPort("https://custom.node:9999", NodeNetworkBadge.MAINNET, NodeNetworkBadge.TESTNET),
        )
    }

    @Test
    fun embeddedOnPhoneNodeHeroDisplaysStatusAndRestartAndHidesErrorWhileStarting() {
        var restartClicks = 0
        val embeddedProfile = NodeProfileItemUi(
            id = "default-localhost-testnet",
            name = "On-Phone Testnet",
            rpcUrl = "http://127.0.0.1:28332",
            network = NodeNetworkBadge.TESTNET,
            hasCookieAuth = true,
            isHttps = false,
            isLoopback = true,
            isActive = true,
            isEmbedded = true,
        )
        val embeddedState = sampleConnectedNodeState(selectedTab = NodeSubTab.BLOCKS).copy(
            activeProfile = embeddedProfile,
            profiles = listOf(embeddedProfile),
            isEmbeddedNode = true,
            embeddedNodeStatus = "On-Phone Node · Pruned (1,000 blks)",
            isEmbeddedStarting = false,
        )

        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                NodeScreen(
                    state = embeddedState,
                    actions = NodeActions(onRestartEmbeddedNode = { restartClicks++ }),
                )
            }
        }

        composeRule.onNodeWithText("ON-PHONE").assertIsDisplayed()
        composeRule.onNodeWithText("On-Phone Node · Pruned (1,000 blks)").assertIsDisplayed()
        composeRule.onNodeWithText("Restart").assertIsDisplayed().performClick()
        assertEquals(1, restartClicks)

        val png = ComposeScreenshotCapture.capture(composeRule, "node_on_phone_dark.png")
        assertTrue(png.exists() && png.length() > 1_000L)
        saveToBrain(png, "node_on_phone_dark.png")
    }

    @Test
    fun embeddedNodeStartingStateShowsStartingPillAndSuppressesTransientError() {
        val embeddedProfile = NodeProfileItemUi(
            id = "default-localhost-testnet",
            name = "On-Phone Testnet",
            rpcUrl = "http://127.0.0.1:28332",
            network = NodeNetworkBadge.TESTNET,
            hasCookieAuth = true,
            isHttps = false,
            isLoopback = true,
            isActive = true,
            isEmbedded = true,
        )
        val bootingState = NodeUiState(
            activeProfile = embeddedProfile,
            profiles = listOf(embeddedProfile),
            connectionStatus = NodeConnectionBadge.DISCONNECTED,
            errorMessage = "Connection refused",
            isEmbeddedNode = true,
            embeddedNodeStatus = "Starting on-phone node…",
            isEmbeddedStarting = true,
        )

        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                NodeScreen(state = bootingState)
            }
        }

        composeRule.onNodeWithText("STARTING").assertIsDisplayed()
        composeRule.onNodeWithText("ON-PHONE").assertIsDisplayed()
        composeRule.onNodeWithText("Starting on-phone node…").assertIsDisplayed()
        composeRule.onNodeWithText("Connection refused").assertDoesNotExist()
    }

    @Test
    fun minerLockedWalletShowsOneTapUnlockCta() {
        var openWalletClicks = 0
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                MinerScreen(
                    state = MinerUiState(
                        status = MinerStatus.IDLE,
                        walletReady = false,
                        walletActionLabel = "Unlock Wallet",
                        nodeConnected = true,
                        networkLabel = "TESTNET",
                    ),
                    actions = MinerActions(onOpenWallet = { openWalletClicks++ }),
                )
            }
        }

        composeRule.onNodeWithText("Unlock Wallet").assertIsDisplayed().performClick()
        assertEquals(1, openWalletClicks)
    }

    @Test
    fun capturePoolMinerDarkScreenshot() {
        val pool = SavedPoolProfile(
            id = "community-pool",
            name = "Community Pool",
            url = "wss://pool.example.com/ws",
            worker = "pixel-9",
            customPayoutAddress = "",
        )
        val state = sampleActiveMinerState().copy(
            targetMode = MinerTargetMode.POOL,
            savedPools = listOf(pool),
            activePoolId = pool.id,
            poolConnected = true,
            poolName = pool.name,
            poolUrl = pool.url,
            poolFeeBps = 100,
            poolShareDifficulty = 16uL,
            poolAcceptedShares = 42uL,
            poolRejectedShares = 1uL,
            poolPendingGrains = 3_400_000uL,
            poolPaidGrains = 100_000_000uL,
            poolMinPayoutGrains = 10_000_000uL,
            poolHashrateHps = 1_420.5,
            poolWorkers = 9,
            bestDifficultyRoll = 2_450uL,
            nodeConnected = false,
        )

        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                MinerScreen(state = state)
            }
        }

        composeRule.onNodeWithText("Pool Mining").assertIsDisplayed()
        composeRule.onNodeWithText("MINING · POOL").assertIsDisplayed()
        composeRule.onNodeWithText("Community Pool").assertIsDisplayed()
        composeRule.onNodeWithText("MIN PAYOUT THRESHOLD").assertIsDisplayed()
        composeRule.onNodeWithText("0.066 XSL more needed", substring = true).assertIsDisplayed()

        val png = ComposeScreenshotCapture.capture(composeRule, "miner_pool_dark.png")
        assertTrue(png.exists() && png.length() > 1_000L)
        saveToBrain(png, "miner_pool_dark.png")
    }
}
