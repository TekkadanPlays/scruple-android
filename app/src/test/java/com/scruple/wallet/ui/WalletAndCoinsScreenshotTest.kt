package com.scruple.wallet.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.scruple.wallet.ui.coins.ActivityFilterUi
import com.scruple.wallet.ui.coins.CoinsActions
import com.scruple.wallet.ui.coins.CoinsScreen
import com.scruple.wallet.ui.coins.CoinsSegment
import com.scruple.wallet.ui.coins.CoinsUiState
import com.scruple.wallet.ui.coins.UtxoItemUi
import com.scruple.wallet.ui.theme.ScrupleTheme
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.wallet.ActiveMinerBannerUi
import com.scruple.wallet.ui.wallet.BalanceBreakdownUi
import com.scruple.wallet.ui.wallet.FeePresetsUi
import com.scruple.wallet.ui.wallet.NodeStatusUi
import com.scruple.wallet.ui.wallet.ReceiveSheetContent
import com.scruple.wallet.ui.wallet.ReceiveUiState
import com.scruple.wallet.ui.wallet.RecentAddressUi
import com.scruple.wallet.ui.wallet.RecipientValidationUi
import com.scruple.wallet.ui.wallet.SendFormUiState
import com.scruple.wallet.ui.wallet.SendSheetContent
import com.scruple.wallet.ui.wallet.TxPreviewUi
import com.scruple.wallet.ui.wallet.WalletActions
import com.scruple.wallet.ui.wallet.WalletActivityRowUi
import com.scruple.wallet.ui.wallet.WalletHistoryKind
import com.scruple.wallet.ui.wallet.WalletOnboardingContent
import com.scruple.wallet.ui.wallet.WalletOnboardingUiState
import com.scruple.wallet.ui.wallet.WalletScreen
import com.scruple.wallet.ui.wallet.WalletSheetMode
import com.scruple.wallet.ui.wallet.WalletSummaryUi
import com.scruple.wallet.ui.wallet.WalletUiState
import com.scruple.wallet.ui.wallet.validateScrupleRecipientPreview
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
class WalletAndCoinsScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val brainDir = File("/home/barry/.gemini/antigravity-cli/brain/c66ed8a4-b5c8-4482-8e2c-38d5ad8d7dd7")

    private fun saveAndCopy(fileName: String): File {
        val png = ComposeScreenshotCapture.capture(composeRule, fileName)
        assertTrue("Screenshot $fileName should exist and be non-empty", png.exists() && png.length() > 5_000)
        if (brainDir.exists() || brainDir.mkdirs()) {
            png.copyTo(File(brainDir, fileName), overwrite = true)
        }
        return png
    }

    private fun sampleActivityRows(): List<WalletActivityRowUi> = listOf(
        WalletActivityRowUi(
            txidHex = "a7f3c91d42e09b88513c6f20b144aa80e19234d0bc77920e51209876543210ff",
            kind = WalletHistoryKind.MINED,
            netAmountGrains = 100_000_000L,
            feeGrains = 0L,
            timestampLabel = "Today 11:42",
            confirmed = true,
            blockHeight = 14_208L,
            confirmations = 4L,
            label = "Mined block #14208",
        ),
        WalletActivityRowUi(
            txidHex = "8d10e4a5bb9271f0cc45821923ef9901ab7634210099887766554433221100aa",
            kind = WalletHistoryKind.RECEIVED,
            netAmountGrains = 425_000_000L,
            feeGrains = 341L,
            timestampLabel = "Today 09:15",
            confirmed = true,
            blockHeight = 14_195L,
            confirmations = 17L,
            label = "Treasury transfer",
        ),
        WalletActivityRowUi(
            txidHex = "3321f09a77e1c2b890123456789abcdef0123456789abcdef0123456789abcde",
            kind = WalletHistoryKind.SENT,
            netAmountGrains = -150_000_682L,
            feeGrains = 682L,
            timestampLabel = "Pending",
            confirmed = false,
            blockHeight = null,
            confirmations = 0L,
            label = "Hardware signer test",
        ),
        WalletActivityRowUi(
            txidHex = "99887766554433221100ffeeddccbbaa99887766554433221100ffeeddccbbaa",
            kind = WalletHistoryKind.SELF_TRANSFER,
            netAmountGrains = -341L,
            feeGrains = 341L,
            timestampLabel = "Yesterday 21:08",
            confirmed = true,
            blockHeight = 14_080L,
            confirmations = 132L,
            label = "Consolidate mining UTXOs",
        ),
    )

    private fun sampleWalletState(): WalletUiState = WalletUiState(
        activeWallet = WalletSummaryUi(
            id = "main-vault",
            name = "main-vault",
            isEncrypted = true,
            isActive = true,
            receiveKeyCount = 8,
            changeKeyCount = 3,
        ),
        wallets = listOf(
            WalletSummaryUi(id = "main-vault", name = "main-vault", isEncrypted = true, isActive = true, receiveKeyCount = 8, changeKeyCount = 3),
            WalletSummaryUi(id = "cold-multisig", name = "cold-multisig", isEncrypted = true, isActive = false, receiveKeyCount = 2, changeKeyCount = 0),
        ),
        balance = BalanceBreakdownUi(
            spendableGrains = 1_450_000_000L,
            frozenGrains = 200_000_000L,
            frozenCount = 2,
            immatureGrains = 100_000_000L,
            pendingOutgoingGrains = 0L,
            utxoCount = 7,
        ),
        networkLabel = "MAINNET",
        nodeStatus = NodeStatusUi.CONNECTED,
        chainHeight = 14_211L,
        headerHeight = 14_211L,
        activeMiner = ActiveMinerBannerUi(
            isActive = true,
            hashrateHps = 412L,
            blocksFoundSession = 2L,
        ),
        recentActivity = sampleActivityRows(),
    )

    @Test
    fun renderWalletDarkScreenshot() {
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                WalletScreen(state = sampleWalletState(), actions = WalletActions.NoOp)
            }
        }
        composeRule.onNodeWithText("main-vault").assertIsDisplayed()
        composeRule.onNodeWithText("14.5").assertIsDisplayed()
        composeRule.onNodeWithText("Mined block #14208").assertIsDisplayed()
        saveAndCopy("wallet_dark.png")
    }

    @Test
    fun renderWalletLightScreenshot() {
        composeRule.setContent {
            ScrupleTheme(darkTheme = false) {
                WalletScreen(state = sampleWalletState(), actions = WalletActions.NoOp)
            }
        }
        composeRule.onNodeWithText("main-vault").assertIsDisplayed()
        composeRule.onNodeWithText("14.5").assertIsDisplayed()
        saveAndCopy("wallet_light.png")
    }

    @Test
    fun renderSendDarkScreenshot() {
        val sampleAddr = "xsl1p9v8k2f4m7q3r5t6w8x0y2z4a6c8e0g2j4n6p8r0t2v4x6z8a0c2e4g6j8"
        val sendState = SendFormUiState(
            recipientInput = sampleAddr,
            recipientValidation = RecipientValidationUi.VALID_V1_SINGLE_SIG,
            amountInput = "2.50",
            sendMax = false,
            feeRateGrPerByte = 3L,
            customFeeRateText = "3",
            feePresets = FeePresetsUi(minGrPerByte = 1L, normalGrPerByte = 3L, priorityGrPerByte = 7L, mempoolTxCount = 14),
            spendableGrains = 1_450_000_000L,
            useCoinControl = true,
            selectedCoinCount = 2,
            selectedCoinsSumGrains = 350_000_000L,
            preview = TxPreviewUi(
                sendAmountGrains = 250_000_000L,
                exactBytes = 353,
                feeGrains = 1_059L,
                effectiveFeeRate = 3.0,
                changeGrains = 99_998_941L,
                inputCount = 2,
                outputCount = 2,
            ),
            networkLabel = "MAINNET",
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                Surface(
                    color = MaterialTheme.scrupleColors.surfaceElevated,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    SendSheetContent(state = sendState, actions = WalletActions.NoOp, onClose = {})
                }
            }
        }
        composeRule.onNodeWithText("Send XSL").assertIsDisplayed()
        composeRule.onNodeWithText("Review & Sign Transaction").assertIsDisplayed()
        saveAndCopy("send_dark.png")
    }

    @Test
    fun renderReceiveDarkScreenshot() {
        val bech32m = "xsl1pq7w8e9r0t2y3u4i5o6p7a8s9d0f2g3h4j5k6l7z8x9c0v2b3n4m5q6w7e"
        val legacy = "xsl1:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val receiveState = ReceiveUiState(
            hdIndex = 6,
            isChange = false,
            bech32mAddress = bech32m,
            legacyAddress = legacy,
            preferBech32m = true,
            labelInput = "Solo rig payouts",
            showChangeAddresses = false,
            recentAddresses = listOf(
                RecentAddressUi(4, false, "xsl1p4a8s9d0f2g3h4j5k6l7z8x9c0v2b3n4m5q6w7e8r9t0y2u3i4o5p6a7s8", "xsl1:${"44".repeat(32)}", "Mined block #14208", 100_000_000L, true),
                RecentAddressUi(2, false, "xsl1p2z8x9c0v2b3n4m5q6w7e8r9t0y2u3i4o5p6a7s8d9f0g2h3j4k5l6z7x8", "xsl1:${"22".repeat(32)}", "Treasury deposit", 425_000_000L, true),
            ),
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                Surface(
                    color = MaterialTheme.scrupleColors.surfaceElevated,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ReceiveSheetContent(state = receiveState, actions = WalletActions.NoOp, onClose = {})
                }
            }
        }
        composeRule.onNodeWithText("Receive XSL").assertIsDisplayed()
        composeRule.onNodeWithText("Copy Address").assertIsDisplayed()
        saveAndCopy("receive_dark.png")
    }

    @Test
    fun renderCoinsUtxosDarkScreenshot() {
        val coinsState = CoinsUiState(
            walletOpen = true,
            activeSegment = CoinsSegment.UTXOS,
            utxos = listOf(
                UtxoItemUi(
                    outpointKey = "14208:0:0",
                    height = 14_208L,
                    address = "xsl1:a1b2c3d4e5f60718293a4b5c6d7e8f9011223344556677889900aabbccddeeff",
                    amountGrains = 100_000_000L,
                    isCoinbase = true,
                    isMature = false,
                    confirmationsRemaining = 4L,
                    label = "Mined block #14208",
                ),
                UtxoItemUi(
                    outpointKey = "14195:1:0",
                    height = 14_195L,
                    address = "xsl1:11223344556677889900aabbccddeeffa1b2c3d4e5f60718293a4b5c6d7e8f90",
                    amountGrains = 250_000_000L,
                    isCoinbase = false,
                    isMature = true,
                    isSelected = true,
                    label = "Treasury transfer",
                ),
                UtxoItemUi(
                    outpointKey = "14110:0:0",
                    height = 14_110L,
                    address = "xsl1:99887766554433221100ffeeddccbbaa00112233445566778899aabbccddeeff",
                    amountGrains = 100_000_000L,
                    isCoinbase = true,
                    isMature = true,
                    isSelected = true,
                    label = "Mined block #14110",
                ),
                UtxoItemUi(
                    outpointKey = "13940:0:0",
                    height = 13_940L,
                    address = "xsl1:fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
                    amountGrains = 200_000_000L,
                    isCoinbase = false,
                    isMature = true,
                    isFrozen = true,
                    label = "Long-term cold reserve",
                ),
            ),
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                CoinsScreen(state = coinsState, actions = CoinsActions.NoOp)
            }
        }
        composeRule.onNodeWithText("Send Selected").assertIsDisplayed()
        composeRule.onNodeWithText("Long-term cold reserve").assertIsDisplayed()
        saveAndCopy("coins_utxos_dark.png")
    }

    @Test
    fun renderCoinsActivityDarkScreenshot() {
        val coinsState = CoinsUiState(
            walletOpen = true,
            activeSegment = CoinsSegment.ACTIVITY,
            activityFilter = ActivityFilterUi.ALL,
            activityRows = sampleActivityRows(),
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                CoinsScreen(state = coinsState, actions = CoinsActions.NoOp)
            }
        }
        composeRule.onNodeWithText("Coins & Activity").assertIsDisplayed()
        composeRule.onNodeWithText("Treasury transfer").assertIsDisplayed()
        saveAndCopy("coins_activity_dark.png")
    }

    @Test
    fun testnetVisibilityAndWrongNetworkWarningRenderCleanly() {
        val testnetState = sampleWalletState().copy(
            networkLabel = "TESTNET",
            nodeStatus = NodeStatusUi.SYNCING,
            chainHeight = 1_240L,
            headerHeight = 1_500L,
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                WalletScreen(state = testnetState, actions = WalletActions.NoOp)
            }
        }
        composeRule.onNodeWithText("TESTNET").assertIsDisplayed()
        saveAndCopy("wallet_testnet_dark.png")
    }

    @Test
    fun clearPendingLocksIsHiddenFromWalletHomeAndTuckedInAdvancedRecovery() {
        val pendingState = sampleWalletState().copy(
            balance = BalanceBreakdownUi(
                spendableGrains = 1_000_000_000L,
                pendingOutgoingGrains = 50_000_000L,
                utxoCount = 3,
            ),
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                WalletScreen(state = pendingState, actions = WalletActions.NoOp)
            }
        }
        composeRule.onNodeWithText("Pending Out ℈0.5").assertIsDisplayed()
        composeRule.onNodeWithText("Clear Pending").assertDoesNotExist()
        composeRule.onNodeWithText("Clear Pending Locks").assertDoesNotExist()
    }

    @Test
    fun advancedRecoverySectionInWalletSwitcherExpandsToRevealClearPendingLocks() {
        var cleared = false
        val actions = object : WalletActions {
            override fun onClearPendingLocks() {
                cleared = true
            }
        }
        val state = sampleWalletState()
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                Surface(
                    color = MaterialTheme.scrupleColors.surfaceElevated,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    WalletOnboardingContent(
                        mode = WalletSheetMode.SWITCHER,
                        activeWallet = state.activeWallet,
                        wallets = state.wallets,
                        onboarding = WalletOnboardingUiState(),
                        actions = actions,
                        onDismiss = {},
                        pendingOutgoingGrains = 50_000_000L,
                    )
                }
            }
        }
        composeRule.onNodeWithText("Clear Pending Locks").assertDoesNotExist()
        composeRule.onNodeWithText("Advanced / Recovery").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Only use if a sent transaction was dropped from the network mempool.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Clear Pending Locks").assertIsDisplayed().performClick()
        assertTrue("Clear Pending Locks button should invoke callback", cleared)
    }

    @Test
    fun renderWalletWithUnconfirmedMempoolChangeAndIncomingScreenshot() {
        val unconfirmedState = sampleWalletState().copy(
            networkLabel = "TESTNET",
            balance = BalanceBreakdownUi(
                spendableGrains = 200_000_000L,
                pendingOutgoingGrains = 1_000_000_000L,
                unconfirmedChangeGrains = 899_965_900L,
                unconfirmedReceivedGrains = 250_000_000L,
                unconfirmedTxCount = 2,
                utxoCount = 3,
            ),
            recentActivity = listOf(
                WalletActivityRowUi(
                    txidHex = "aa11bb22cc33dd44ee55ff6600112233445566778899aabbccddeeff00112233",
                    kind = WalletHistoryKind.SENT,
                    netAmountGrains = -100_034_100L,
                    feeGrains = 34_100L,
                    timestampLabel = "Pending",
                    confirmed = false,
                    blockHeight = null,
                    confirmations = 0L,
                    label = "Sent to peer",
                ),
                WalletActivityRowUi(
                    txidHex = "bb22cc33dd44ee55ff6600112233445566778899aabbccddeeff001122334455",
                    kind = WalletHistoryKind.RECEIVED,
                    netAmountGrains = 250_000_000L,
                    feeGrains = 341L,
                    timestampLabel = "Pending",
                    confirmed = false,
                    blockHeight = null,
                    confirmations = 0L,
                    label = "Incoming payment",
                ),
            ) + sampleActivityRows().filter { it.confirmed },
        )
        composeRule.setContent {
            ScrupleTheme(darkTheme = true) {
                WalletScreen(state = unconfirmedState, actions = WalletActions.NoOp)
            }
        }
        composeRule.onNodeWithText("Est. after confirm: ℈13.499659 XSL").assertIsDisplayed()
        composeRule.onNodeWithText("Change +℈8.999659 (unconfirmed)").assertIsDisplayed()
        composeRule.onNodeWithText("Incoming +℈2.5 (unconfirmed)").assertIsDisplayed()
        composeRule.onNodeWithText("Sent to peer").assertIsDisplayed()
        saveAndCopy("wallet_unconfirmed_dark.png")
    }

    @Test
    fun recipientValidationSupportsBech32mAndLegacyFormats() {
        assertEquals(RecipientValidationUi.EMPTY, validateScrupleRecipientPreview("   "))
        assertEquals(
            RecipientValidationUi.VALID_V1_SINGLE_SIG,
            validateScrupleRecipientPreview("xsl1:${"ab".repeat(32)}"),
        )
        assertEquals(
            RecipientValidationUi.VALID_V2_MULTISIG,
            validateScrupleRecipientPreview("xsl2:${"cd".repeat(32)}"),
        )
        assertEquals(
            RecipientValidationUi.VALID_V1_SINGLE_SIG,
            validateScrupleRecipientPreview("txsl1p${"q".repeat(58)}"),
        )
        assertEquals(
            RecipientValidationUi.VALID_V2_MULTISIG,
            validateScrupleRecipientPreview("dxsl1z${"q".repeat(58)}"),
        )
        assertEquals(
            RecipientValidationUi.INVALID,
            validateScrupleRecipientPreview("btc1qinvalid"),
        )
    }
}
