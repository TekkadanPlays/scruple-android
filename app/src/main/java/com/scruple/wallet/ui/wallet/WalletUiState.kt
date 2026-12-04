package com.scruple.wallet.ui.wallet

import com.scruple.wallet.ui.components.StatusTone

enum class WalletHistoryKind(val label: String, val tone: StatusTone) {
    MINED("Mined", StatusTone.MINED),
    RECEIVED("Received", StatusTone.POSITIVE),
    SENT("Sent", StatusTone.NEGATIVE),
    SELF_TRANSFER("Self", StatusTone.INFO),
}

enum class NodeStatusUi(val label: String, val tone: StatusTone) {
    CONNECTED("Synced", StatusTone.POSITIVE),
    SYNCING("Syncing", StatusTone.WARNING),
    CONNECTING("Connecting", StatusTone.WARNING),
    DISCONNECTED("Offline", StatusTone.MUTED),
    ERROR("Node Error", StatusTone.NEGATIVE),
}

enum class ByoeSourceUi(val label: String) {
    OS_RANDOM("OS Random"),
    DICE_ROLLS("Dice 1–6"),
    COIN_FLIPS("Coins H/T"),
    RAW_HEX("Raw Hex"),
    FREEFORM_TEXT("Text"),
}

enum class WalletSheetMode {
    NONE,
    SEND,
    RECEIVE,
    SWITCHER,
    UNLOCK,
    CREATE,
    BACKUP,
    RECOVER,
    ENCRYPT,
    DELETE,
}

data class WalletSummaryUi(
    val id: String,
    val name: String,
    val filePath: String = "",
    val isEncrypted: Boolean = false,
    val isActive: Boolean = false,
    val receiveKeyCount: Int = 1,
    val changeKeyCount: Int = 0,
)

data class BalanceBreakdownUi(
    val spendableGrains: Long = 0L,
    val frozenGrains: Long = 0L,
    val frozenCount: Int = 0,
    val immatureGrains: Long = 0L,
    val pendingOutgoingGrains: Long = 0L,
    val utxoCount: Int = 0,
    val unconfirmedChangeGrains: Long = 0L,
    val unconfirmedReceivedGrains: Long = 0L,
    val unconfirmedTxCount: Int = 0,
) {
    val totalGrains: Long get() = spendableGrains + frozenGrains + immatureGrains
    val unconfirmedIncomingGrains: Long get() = unconfirmedChangeGrains + unconfirmedReceivedGrains
    val estimatedAfterConfirmGrains: Long get() = spendableGrains + unconfirmedIncomingGrains
}

data class WalletActivityRowUi(
    val txidHex: String,
    val kind: WalletHistoryKind,
    val netAmountGrains: Long,
    val feeGrains: Long = 0L,
    val timestampLabel: String,
    val confirmed: Boolean,
    val blockHeight: Long? = null,
    val confirmations: Long = 0L,
    val counterparty: String = "",
    val label: String? = null,
)

data class ActiveMinerBannerUi(
    val isActive: Boolean = false,
    val isInitializing: Boolean = false,
    val hashrateHps: Long = 0L,
    val blocksFoundSession: Long = 0L,
    val statusText: String = "",
)

data class FeePresetsUi(
    val minGrPerByte: Long = 1L,
    val normalGrPerByte: Long = 2L,
    val priorityGrPerByte: Long = 5L,
    val mempoolTxCount: Int = 0,
)

data class TxPreviewUi(
    val sendAmountGrains: Long,
    val exactBytes: Int,
    val feeGrains: Long,
    val effectiveFeeRate: Double,
    val changeGrains: Long,
    val changeAbsorbedAsFeeGrains: Long = 0L,
    val inputCount: Int,
    val outputCount: Int,
) {
    val totalOutGrains: Long get() = sendAmountGrains + feeGrains
}

enum class RecipientValidationUi {
    EMPTY,
    VALID_V1_SINGLE_SIG,
    VALID_V2_MULTISIG,
    WRONG_NETWORK,
    INVALID,
}

fun networkLabelTone(networkLabel: String): StatusTone = when (networkLabel.trim().uppercase()) {
    "TESTNET" -> StatusTone.WARNING
    "DEVNET" -> StatusTone.INFO
    else -> StatusTone.PRIMARY
}

fun networkIndexFromLabel(networkLabel: String): Int = when (networkLabel.trim().uppercase()) {
    "TESTNET" -> 1
    "DEVNET" -> 2
    else -> 0
}

fun networkLabelFromIndex(index: Int): String = when (index) {
    1 -> "TESTNET"
    2 -> "DEVNET"
    else -> "MAINNET"
}

data class SendFormUiState(
    val recipientInput: String = "",
    val recipientValidation: RecipientValidationUi = RecipientValidationUi.EMPTY,
    val amountInput: String = "",
    val sendMax: Boolean = false,
    val feeRateGrPerByte: Long = 1L,
    val customFeeRateText: String = "1",
    val feePresets: FeePresetsUi = FeePresetsUi(),
    val spendableGrains: Long = 0L,
    val useCoinControl: Boolean = false,
    val selectedCoinCount: Int = 0,
    val selectedCoinsSumGrains: Long = 0L,
    val preview: TxPreviewUi? = null,
    val previewError: String? = null,
    val showConfirmStep: Boolean = false,
    val isBroadcasting: Boolean = false,
    val networkLabel: String = "MAINNET",
) {
    val canReview: Boolean
        get() = (recipientValidation == RecipientValidationUi.VALID_V1_SINGLE_SIG ||
            recipientValidation == RecipientValidationUi.VALID_V2_MULTISIG) &&
            preview != null &&
            previewError == null &&
            !isBroadcasting
}

data class RecentAddressUi(
    val hdIndex: Int?,
    val isChange: Boolean,
    val bech32mAddress: String,
    val legacyAddress: String,
    val label: String? = null,
    val balanceGrains: Long = 0L,
    val isUsed: Boolean = false,
)

data class ReceiveUiState(
    val hdIndex: Int? = 0,
    val isChange: Boolean = false,
    val bech32mAddress: String = "",
    val legacyAddress: String = "",
    val preferBech32m: Boolean = true,
    val labelInput: String = "",
    val showChangeAddresses: Boolean = false,
    val recentAddresses: List<RecentAddressUi> = emptyList(),
    val networkLabel: String = "MAINNET",
) {
    val activeAddress: String
        get() = if (preferBech32m && bech32mAddress.isNotBlank()) bech32mAddress else legacyAddress
}

data class ByoeStatusUi(
    val valid: Boolean = true,
    val bits: Double = 256.0,
    val ready: Boolean = true,
    val message: String = "256-bit OS CSPRNG (recommended default)",
)

data class WalletOnboardingUiState(
    val walletName: String = "",
    val passphrase: String = "",
    val confirmPassphrase: String = "",
    val byoeSource: ByoeSourceUi = ByoeSourceUi.OS_RANDOM,
    val byoeInput: String = "",
    val mixOsRng: Boolean = true,
    val byoeStatus: ByoeStatusUi = ByoeStatusUi(),
    val backupWalletName: String = "",
    val backupWords: List<String> = emptyList(),
    val recoverTabJson: Boolean = false,
    val recoverMnemonicInput: String = "",
    val recoverJsonInput: String = "",
    val unlockTarget: WalletSummaryUi? = null,
    val deleteTarget: WalletSummaryUi? = null,
    val isWorking: Boolean = false,
    val errorMessage: String? = null,
)

data class WalletUiState(
    val activeWallet: WalletSummaryUi? = null,
    val wallets: List<WalletSummaryUi> = emptyList(),
    val balance: BalanceBreakdownUi = BalanceBreakdownUi(),
    val showGrainsUnit: Boolean = false,
    val networkLabel: String = "MAINNET",
    val nodeStatus: NodeStatusUi = NodeStatusUi.DISCONNECTED,
    val chainHeight: Long = 0L,
    val headerHeight: Long = 0L,
    val activeMiner: ActiveMinerBannerUi = ActiveMinerBannerUi(),
    val recentActivity: List<WalletActivityRowUi> = emptyList(),
    val isHistoryScanning: Boolean = false,
    val activeSheet: WalletSheetMode = WalletSheetMode.NONE,
    val sendState: SendFormUiState = SendFormUiState(),
    val receiveState: ReceiveUiState = ReceiveUiState(),
    val onboardingState: WalletOnboardingUiState = WalletOnboardingUiState(),
    val bannerMessage: String? = null,
    val bannerIsError: Boolean = false,
)

/**
 * Stateless UI callback contract for the Wallet tab and its Send / Receive / Onboarding sheets.
 */
interface WalletActions {
    fun onToggleUnit() {}
    fun onSelectNetwork(networkLabel: String) {}
    fun onOpenSheet(mode: WalletSheetMode) {}
    fun onDismissSheet() {}
    fun onNavigateToCoinsActivity() {}
    fun onNavigateToCoinsUtxos() {}
    fun onNavigateToMiner() {}
    fun onNavigateToNode() {}
    fun onStopMinerQuick() {}
    fun onOpenTxDetail(txidHex: String) {}
    fun onClearPendingLocks() {}

    // Send sheet
    fun onSendRecipientChanged(value: String) {}
    fun onSendScanQr() {}
    fun onSendAmountChanged(value: String) {}
    fun onSendMaxToggled() {}
    fun onSendFeeRateChanged(grPerByte: Long) {}
    fun onSendCustomFeeTextChanged(value: String) {}
    fun onSendCoinControlToggled(enabled: Boolean) {}
    fun onSendReviewClicked() {}
    fun onSendConfirmDismissed() {}
    fun onSendBroadcastConfirmed() {}

    // Receive sheet
    fun onReceiveFormatToggled(preferBech32m: Boolean) {}
    fun onReceiveLabelChanged(value: String) {}
    fun onReceiveLabelSaved() {}
    fun onReceiveDeriveNext() {}
    fun onReceiveShowChangeToggled(show: Boolean) {}
    fun onReceiveSelectRecent(address: RecentAddressUi) {}

    // Wallet switcher & onboarding flows
    fun onSelectWallet(wallet: WalletSummaryUi) {}
    fun onRescanWallet() {}
    fun onLockWallet() {}
    fun onExportWalletJson() {}
    fun onStartDeleteWallet(wallet: WalletSummaryUi) {}
    fun onOnboardingNameChanged(value: String) {}
    fun onOnboardingPassphraseChanged(value: String) {}
    fun onOnboardingConfirmPassphraseChanged(value: String) {}
    fun onByoeSourceSelected(source: ByoeSourceUi) {}
    fun onByoeInputChanged(value: String) {}
    fun onByoeAppendToken(token: String) {}
    fun onByoeUndo() {}
    fun onByoeClear() {}
    fun onByoeMixOsRngToggled(mix: Boolean) {}
    fun onCreateWalletSubmit() {}
    fun onBackupConfirmed() {}
    fun onRecoverModeChanged(isJson: Boolean) {}
    fun onRecoverMnemonicChanged(value: String) {}
    fun onRecoverJsonChanged(value: String) {}
    fun onRecoverWalletSubmit() {}
    fun onUnlockWalletSubmit() {}
    fun onEncryptWalletSubmit() {}
    fun onDeleteWalletConfirmed() {}

    object NoOp : WalletActions
}

/**
 * Lightweight client-side validation helper matching Scruple Bech32m (`xsl1`/`txsl1`/`dxsl1`)
 * and legacy (`xsl1:<64-hex>` / `xsl2:<64-hex>`) formats for immediate Send UI feedback.
 */
fun validateScrupleRecipientPreview(raw: String): RecipientValidationUi {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return RecipientValidationUi.EMPTY

    val lower = trimmed.lowercase()
    // Legacy xsl1:<64-hex> or xsl2:<64-hex>
    if (lower.startsWith("xsl1:") || lower.startsWith("xsl2:")) {
        val hexPart = lower.substring(5)
        val validHex = hexPart.length == 64 && hexPart.all { it in '0'..'9' || it in 'a'..'f' }
        return when {
            !validHex -> RecipientValidationUi.INVALID
            lower.startsWith("xsl2:") -> RecipientValidationUi.VALID_V2_MULTISIG
            else -> RecipientValidationUi.VALID_V1_SINGLE_SIG
        }
    }

    // Bech32m: xsl1..., txsl1..., dxsl1... (witness version char 'p' = v1 single-sig, 'z' = v2 multisig)
    val sep = lower.lastIndexOf('1')
    if (sep > 0) {
        val hrp = lower.substring(0, sep)
        val data = lower.substring(sep + 1)
        val bech32Charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        val validHrp = hrp == "xsl" || hrp == "txsl" || hrp == "dxsl"
        val validData = data.length >= 58 && data.all { it in bech32Charset }
        if (validHrp && validData) {
            return when (data.firstOrNull()) {
                'z' -> RecipientValidationUi.VALID_V2_MULTISIG
                'p', 'q' -> RecipientValidationUi.VALID_V1_SINGLE_SIG
                else -> RecipientValidationUi.INVALID
            }
        }
    }
    return RecipientValidationUi.INVALID
}
