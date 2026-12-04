package com.scruple.wallet.ui.coins

import com.scruple.wallet.ui.wallet.WalletActivityRowUi
import com.scruple.wallet.ui.wallet.WalletHistoryKind

enum class CoinsSegment(val label: String) {
    ACTIVITY("Activity"),
    UTXOS("UTXOs"),
    ADDRESSES("Addresses"),
    MULTISIG("Multisig"),
}

enum class ActivityFilterUi(val label: String) {
    ALL("All"),
    RECEIVED("Received"),
    SENT("Sent"),
    MINED("Mined"),
    SELF("Self"),
}

enum class AddressFilterUi(val label: String) {
    ALL("All"),
    RECEIVE("Receive"),
    CHANGE("Change"),
}

data class TxIoItemUi(
    val idLabel: String, // outpoint "h:t:o" or output "#0"
    val addressOrHash: String,
    val amountGrains: Long,
)

data class TxDetailUi(
    val txidHex: String,
    val wtxidHex: String = "",
    val kind: WalletHistoryKind,
    val amountGrains: Long,
    val netAmountGrains: Long,
    val feeGrains: Long,
    val bytes: Int = 0,
    val confirmed: Boolean,
    val blockHeight: Long? = null,
    val confirmations: Long = 0L,
    val timestampLabel: String,
    val isCoinbase: Boolean = false,
    val walletInputs: List<TxIoItemUi> = emptyList(),
    val walletOutputs: List<TxIoItemUi> = emptyList(),
    val externalOutputs: List<TxIoItemUi> = emptyList(),
    val rawHex: String = "",
    val canBumpFee: Boolean = false,
    val currentFeeRateGrPerByte: Long = 1L,
    val suggestedBumpFeeRateGrPerByte: Long = 2L,
)

data class UtxoItemUi(
    val outpointKey: String, // "height:tx_index:out_index"
    val height: Long,
    val address: String,
    val amountGrains: Long,
    val isCoinbase: Boolean = false,
    val isMature: Boolean = true,
    val confirmationsRemaining: Long = 0L,
    val isFrozen: Boolean = false,
    val isPendingSpent: Boolean = false,
    val isSelected: Boolean = false,
    val label: String? = null,
) {
    val isSelectable: Boolean get() = isMature && !isFrozen && !isPendingSpent
}

data class AddressItemUi(
    val hdIndex: Int?,
    val isChange: Boolean,
    val address: String,
    val pubkeyHex: String = "",
    val label: String? = null,
    val balanceGrains: Long = 0L,
    val utxoCount: Int = 0,
    val isUsed: Boolean = false,
)

data class SignatureProgressUi(
    val vaultAddress: String,
    val validSignatures: Int,
    val requiredSignatures: Int,
) {
    val isMet: Boolean get() = requiredSignatures > 0 && validSignatures >= requiredSignatures
}

data class PartialTxOutputUi(
    val index: Int,
    val address: String,
    val amountGrains: Long,
)

data class PartialTxSummaryUi(
    val txidHex: String,
    val sighashHex: String,
    val totalInGrains: Long,
    val totalOutGrains: Long,
    val feeGrains: Long,
    val outputs: List<PartialTxOutputUi> = emptyList(),
    val progress: List<SignatureProgressUi> = emptyList(),
    val readyToFinalize: Boolean = false,
)

data class MultisigVaultUi(
    val id: String,
    val name: String,
    val threshold: Int,
    val totalCosigners: Int,
    val vaultAddress: String,
    val matureBalanceGrains: Long = 0L,
    val utxoCount: Int = 0,
)

data class MultisigUiState(
    val localCosignerKeys: List<AddressItemUi> = emptyList(),
    val selectedLocalKeyIndex: Int = 0,
    val vaults: List<MultisigVaultUi> = emptyList(),
    val activeVault: MultisigVaultUi? = null,
    val threshold: Int = 2,
    val cosignerPubkeysInput: String = "",
    val vaultError: String? = null,
    val proposeRecipient: String = "",
    val proposeAmount: String = "",
    val proposeFeeRateGrPerByte: Long = 1L,
    val partialJsonInput: String = "",
    val mergeJsonInput: String = "",
    val partialSummary: PartialTxSummaryUi? = null,
    val partialError: String? = null,
    val showCreateVaultSheet: Boolean = false,
    val isBusy: Boolean = false,
)

data class CoinsUiState(
    val walletOpen: Boolean = true,
    val activeSegment: CoinsSegment = CoinsSegment.ACTIVITY,
    // Activity
    val activityQuery: String = "",
    val activityFilter: ActivityFilterUi = ActivityFilterUi.ALL,
    val activityRows: List<WalletActivityRowUi> = emptyList(),
    val isHistoryScanning: Boolean = false,
    val selectedTxDetail: TxDetailUi? = null,
    val rbfFeeRateInput: String = "2",
    // UTXOs
    val utxos: List<UtxoItemUi> = emptyList(),
    // Addresses
    val addressQuery: String = "",
    val addressFilter: AddressFilterUi = AddressFilterUi.ALL,
    val addressUnusedOnly: Boolean = false,
    val addresses: List<AddressItemUi> = emptyList(),
    val qrAddressModal: String? = null,
    // Multisig
    val multisig: MultisigUiState = MultisigUiState(),
    // Inline label edit dialog
    val editingLabelTargetKey: String? = null,
    val editingLabelTitle: String = "",
    val editingLabelDraft: String = "",
    val statusBanner: String? = null,
    val statusIsError: Boolean = false,
) {
    val selectedUtxos: List<UtxoItemUi> get() = utxos.filter { it.isSelected && it.isSelectable }
    val selectedUtxoSumGrains: Long get() = selectedUtxos.sumOf { it.amountGrains }
    val frozenUtxoCount: Int get() = utxos.count { it.isFrozen }
    val frozenUtxoSumGrains: Long get() = utxos.filter { it.isFrozen && it.isMature && !it.isPendingSpent }.sumOf { it.amountGrains }
}

interface CoinsActions {
    fun onSelectSegment(segment: CoinsSegment) {}

    // Activity & TxDetail / FSS-RBF
    fun onActivityQueryChanged(query: String) {}
    fun onActivityFilterSelected(filter: ActivityFilterUi) {}
    fun onOpenTxDetail(txidHex: String) {}
    fun onDismissTxDetail() {}
    fun onRbfFeeRateChanged(value: String) {}
    fun onBumpFeeConfirm(txidHex: String, newFeeRateGrPerByte: Long) {}

    // UTXOs / Coin Control
    fun onToggleUtxoSelection(outpointKey: String) {}
    fun onSelectAllSpendable() {}
    fun onClearUtxoSelection() {}
    fun onToggleFreezeUtxo(outpointKey: String) {}
    fun onSendSelectedUtxos() {}

    // Addresses
    fun onAddressQueryChanged(query: String) {}
    fun onAddressFilterSelected(filter: AddressFilterUi) {}
    fun onAddressUnusedOnlyToggled(unusedOnly: Boolean) {}
    fun onDeriveNextReceiveAddress() {}
    fun onOpenAddressQr(address: String) {}
    fun onDismissAddressQr() {}

    // Inline label editing (UTXOs & Addresses)
    fun onStartEditLabel(key: String, title: String, currentLabel: String) {}
    fun onLabelDraftChanged(value: String) {}
    fun onCommitLabelEdit() {}
    fun onDismissLabelEdit() {}

    // Multisig
    fun onOpenCreateVaultSheet() {}
    fun onDismissCreateVaultSheet() {}
    fun onMultisigLocalKeySelected(index: Int) {}
    fun onMultisigAddLocalPubkey() {}
    fun onMultisigThresholdChanged(threshold: Int) {}
    fun onMultisigPubkeysInputChanged(value: String) {}
    fun onMultisigDeriveVault() {}
    fun onMultisigSelectVault(vault: MultisigVaultUi) {}
    fun onMultisigRefreshVaultUtxos() {}
    fun onMultisigFundVault(vaultAddress: String) {}
    fun onMultisigProposeRecipientChanged(value: String) {}
    fun onMultisigProposeAmountChanged(value: String) {}
    fun onMultisigProposeFeeRateChanged(rate: Long) {}
    fun onMultisigProposePartialTx() {}
    fun onMultisigPartialJsonChanged(value: String) {}
    fun onMultisigParsePartialJson() {}
    fun onMultisigSignPartialTx() {}
    fun onMultisigMergeJsonChanged(value: String) {}
    fun onMultisigMergeCosignerJson() {}
    fun onMultisigFinalizeAndBroadcast() {}

    object NoOp : CoinsActions
}
