package com.scruple.wallet.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.scruple.wallet.ScrupleDestination
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.ByoeEntropy
import com.scruple.wallet.core.crypto.EntropySource
import com.scruple.wallet.core.model.MultisigConfig
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.PartialTx
import com.scruple.wallet.core.model.SpendableUtxo
import com.scruple.wallet.core.model.TxBuildPreview
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.NetworkParams
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.core.tx.Sighash
import com.scruple.wallet.data.repository.AppContainer
import com.scruple.wallet.data.repository.MinerRepository.Companion.toMinerConfig
import com.scruple.wallet.data.repository.WalletRepoState
import com.scruple.wallet.data.settings.AppSettings
import com.scruple.wallet.data.settings.MinerPreferences
import com.scruple.wallet.data.settings.SavedPoolProfile
import com.scruple.wallet.data.settings.ThemeMode
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.MinerTelemetry
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.PayoutAddress
import com.scruple.wallet.miner.pool.PoolProtocol
import com.scruple.wallet.miner.pool.PoolRestClient
import com.scruple.wallet.miner.pool.PoolRestOverview
import com.scruple.wallet.miner.pow.MemoryGuard
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.network.dto.AddressHistoryEntryDto
import com.scruple.wallet.network.node.ConnectionStatus
import com.scruple.wallet.network.node.EmbeddedNodeState
import com.scruple.wallet.network.node.EmbeddedNodeStatus
import com.scruple.wallet.network.node.NetworkType
import com.scruple.wallet.network.node.NodeConnectionState
import com.scruple.wallet.network.node.NodeMode
import com.scruple.wallet.network.node.NodeProfile
import com.scruple.wallet.network.rpc.RpcEndpointConfig
import com.scruple.wallet.ui.coins.ActivityFilterUi
import com.scruple.wallet.ui.coins.AddressFilterUi
import com.scruple.wallet.ui.coins.AddressItemUi
import com.scruple.wallet.ui.coins.CoinsActions
import com.scruple.wallet.ui.coins.CoinsSegment
import com.scruple.wallet.ui.coins.CoinsUiState
import com.scruple.wallet.ui.coins.MultisigUiState
import com.scruple.wallet.ui.coins.MultisigVaultUi
import com.scruple.wallet.ui.coins.PartialTxOutputUi
import com.scruple.wallet.ui.coins.PartialTxSummaryUi
import com.scruple.wallet.ui.coins.SignatureProgressUi
import com.scruple.wallet.ui.coins.TxDetailUi
import com.scruple.wallet.ui.coins.TxIoItemUi
import com.scruple.wallet.ui.coins.UtxoItemUi
import com.scruple.wallet.ui.components.ScrupleQrParser
import com.scruple.wallet.ui.miner.MinerActions
import com.scruple.wallet.ui.miner.MinerUiState
import com.scruple.wallet.ui.miner.PoolEditorUiState
import com.scruple.wallet.ui.node.NodeActions
import com.scruple.wallet.ui.node.NodeBanItemUi
import com.scruple.wallet.ui.node.NodeBlockItemUi
import com.scruple.wallet.ui.node.NodeConnectionBadge
import com.scruple.wallet.ui.node.NodeFeeTiersUi
import com.scruple.wallet.ui.node.NodeMempoolTxItemUi
import com.scruple.wallet.ui.node.NodeNetworkBadge
import com.scruple.wallet.ui.node.NodePeerItemUi
import com.scruple.wallet.ui.node.NodeProfileDraft
import com.scruple.wallet.ui.node.NodeProfileItemUi
import com.scruple.wallet.ui.node.NodeSubTab
import com.scruple.wallet.ui.node.NodeUiState
import com.scruple.wallet.ui.node.ThemeOption
import com.scruple.wallet.ui.visualizer.BlockAnalyticsPointUi
import com.scruple.wallet.ui.visualizer.MaturityCountdownUi
import com.scruple.wallet.ui.visualizer.MinerDominanceUi
import com.scruple.wallet.ui.visualizer.PoolOptionUi
import com.scruple.wallet.ui.visualizer.PoolWorkerUi
import com.scruple.wallet.ui.visualizer.VisualizerActions
import com.scruple.wallet.ui.visualizer.VisualizerScopeUi
import com.scruple.wallet.ui.visualizer.VisualizerUiState
import com.scruple.wallet.ui.wallet.ActiveMinerBannerUi
import com.scruple.wallet.ui.wallet.BalanceBreakdownUi
import com.scruple.wallet.ui.wallet.ByoeSourceUi
import com.scruple.wallet.ui.wallet.ByoeStatusUi
import com.scruple.wallet.ui.wallet.FeePresetsUi
import com.scruple.wallet.ui.wallet.NodeStatusUi
import com.scruple.wallet.ui.wallet.ReceiveUiState
import com.scruple.wallet.ui.wallet.RecentAddressUi
import com.scruple.wallet.ui.wallet.RecipientValidationUi
import com.scruple.wallet.ui.wallet.SendFormUiState
import com.scruple.wallet.ui.wallet.TxPreviewUi
import com.scruple.wallet.ui.wallet.WalletActions
import com.scruple.wallet.ui.wallet.WalletActivityRowUi
import com.scruple.wallet.ui.wallet.WalletHistoryKind
import com.scruple.wallet.ui.wallet.WalletOnboardingUiState
import com.scruple.wallet.ui.wallet.WalletSheetMode
import com.scruple.wallet.ui.wallet.WalletSummaryUi
import com.scruple.wallet.ui.wallet.WalletUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Event emitted when the ViewModel requests copying text to the Android system clipboard. */
data class ClipboardEvent(
    val label: String,
    val text: String,
    val sensitive: Boolean = false,
)

/**
 * Primary application ViewModel connecting [AppContainer] (`WalletRepository`, `MinerRepository`,
 * `NodeManager`, `SettingsRepository`) to all four Jetpack Compose screens and modal sheets.
 */
class MainViewModel(
    private val container: AppContainer,
    private val memoryAssessment: MemoryGuard.MemoryAssessment? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _selectedDestination = MutableStateFlow(ScrupleDestination.WALLET)
    val selectedDestination: StateFlow<ScrupleDestination> = _selectedDestination.asStateFlow()

    private val _screenCaptureProtection = MutableStateFlow(true)
    val screenCaptureProtection: StateFlow<Boolean> = _screenCaptureProtection.asStateFlow()

    private val _showQrScanner = MutableStateFlow(false)
    val showQrScanner: StateFlow<Boolean> = _showQrScanner.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val _clipboardEvents = MutableSharedFlow<ClipboardEvent>(extraBufferCapacity = 8)
    val clipboardEvents: SharedFlow<ClipboardEvent> = _clipboardEvents.asSharedFlow()

    private val _requestNotificationPermissionEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val requestNotificationPermissionEvents: SharedFlow<Unit> =
        _requestNotificationPermissionEvents.asSharedFlow()

    // Local UI interaction state slices merged with repository streams
    private val _walletLocal = MutableStateFlow(WalletLocalState())
    private val _coinsLocal = MutableStateFlow(CoinsLocalState())
    private val _nodeLocal = MutableStateFlow(NodeLocalState())
    private val _poolEditor = MutableStateFlow(PoolEditorUiState())
    private val _visualizerLocal = MutableStateFlow(VisualizerChainCache())
    private val _fallbackPayout = MutableStateFlow<PayoutAddress?>(null)
    private val poolRestClient = PoolRestClient()

    private val vaultConfigs = LinkedHashMap<String, MultisigConfig>()
    private val vaultUtxosCache = LinkedHashMap<String, List<SpendableUtxo>>()
    private val minerPrefsMutex = Mutex()
    private val networkTransitionMutex = Mutex()
    private var parsedPartialTx: PartialTx? = null
    private var previewJob: Job? = null
    private var lastSyncedTipHeight: Long = -1L
    private var lastSyncedWalletName: String? = null
    private var lastAppliedNetwork: Network? = null

    private val settingsState: StateFlow<AppSettings> = container.settingsRepository.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppSettings(),
        )

    val themeMode: StateFlow<ThemeMode> = settingsState
        .map { it.themeMode }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ThemeMode.DARK,
        )

    /**
     * True whenever `FLAG_SECURE` must be enforced on `MainActivity` — either because the user's
     * screen-capture protection setting is enabled OR because a sensitive seed/passphrase flow is open.
     */
    val requireFlagSecure: StateFlow<Boolean> = combine(
        _screenCaptureProtection,
        _walletLocal.map { it.activeSheet }.distinctUntilChanged(),
    ) { globalEnabled, sheet ->
        globalEnabled || sheet in SENSITIVE_SHEETS
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = true,
    )

    val walletUiState: StateFlow<WalletUiState> = combine(
        container.walletRepository.state,
        container.nodeManager.state,
        container.minerRepository.telemetry,
        _walletLocal,
        _coinsLocal,
    ) { repo, node, miner, local, coinsLocal ->
        buildWalletUiState(repo, node, miner, local, coinsLocal)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = WalletUiState(),
    )

    val coinsUiState: StateFlow<CoinsUiState> = combine(
        container.walletRepository.state,
        _coinsLocal,
    ) { repo, local ->
        buildCoinsUiState(repo, local)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = CoinsUiState(),
    )

    val minerUiState: StateFlow<MinerUiState> = combine(
        container.minerRepository.telemetry,
        settingsState,
        container.walletRepository.state,
        container.nodeManager.state,
        combine(
            _fallbackPayout,
            _poolEditor,
            _visualizerLocal.map { it.poolRest }.distinctUntilChanged(),
        ) { payout, editor, poolRest -> Triple(payout, editor, poolRest) },
    ) { telemetry, appSettings, walletState, nodeState, (fallbackPayout, poolEditor, poolRest) ->
        buildMinerUiState(
            telemetry = telemetry,
            appSettings = appSettings,
            walletState = walletState,
            nodeState = nodeState,
            fallbackPayout = fallbackPayout,
            poolEditor = poolEditor,
            poolRest = poolRest,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = MinerUiState(),
    )

    val visualizerUiState: StateFlow<VisualizerUiState> = combine(
        container.nodeManager.state,
        container.walletRepository.state,
        container.minerRepository.telemetry,
        _visualizerLocal,
        settingsState,
    ) { nodeState, walletState, telemetry, visCache, appSettings ->
        buildVisualizerUiState(nodeState, walletState, telemetry, visCache, appSettings)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = VisualizerUiState(),
    )

    val nodeUiState: StateFlow<NodeUiState> = combine(
        container.nodeManager.state,
        container.nodeManager.embeddedNodeState,
        settingsState,
        _screenCaptureProtection,
        _nodeLocal,
    ) { nodeState, embeddedState, appSettings, flagSecure, local ->
        buildNodeUiState(nodeState, embeddedState, appSettings, flagSecure, local)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = NodeUiState(),
    )

    init {
        // Watch node network transitions (activeProfile.network & chainInfo.network) so switching
        // or editing profiles immediately re-encodes addresses/vaults/payout even while offline.
        viewModelScope.launch {
            container.nodeManager.state
                .map { node ->
                    val reportedNet = node.chainInfo?.network
                        ?.takeIf { it.isNotBlank() }
                        ?.let { runCatching { Network.fromRpcName(it) }.getOrNull() }
                    reportedNet ?: node.activeProfile?.network?.toCoreNetwork()
                }
                .distinctUntilChanged()
                .collect { effectiveNetwork ->
                    if (effectiveNetwork != null) {
                        val shouldClear = lastAppliedNetwork != null && lastAppliedNetwork != effectiveNetwork
                        applyNetworkTransition(effectiveNetwork, clearChainData = shouldClear)
                    }
                }
        }

        // Automatically sync wallet when the node connects or chain tip height advances.
        viewModelScope.launch {
            combine(
                container.nodeManager.state.map {
                    NodeSyncSignal(
                        isConnected = it.isConnected,
                        height = it.height,
                        activeProfileId = it.activeProfile?.id,
                        effectiveNetwork = it.chainInfo?.network
                            ?.takeIf { n -> n.isNotBlank() }
                            ?: it.activeProfile?.network?.rpcName,
                    )
                }.distinctUntilChanged(),
                container.walletRepository.state.map { it.isUnlocked to it.activeWalletName }
                    .distinctUntilChanged(),
            ) { signal, walletPair ->
                signal to walletPair
            }.collect { (signal, walletPair) ->
                val (unlocked, walletName) = walletPair
                if (unlocked && walletName != null) {
                    refreshFallbackMiningPayout()
                    if (signal.isConnected &&
                        (signal.height != lastSyncedTipHeight || walletName != lastSyncedWalletName)
                    ) {
                        lastSyncedTipHeight = signal.height
                        lastSyncedWalletName = walletName
                        withContext(ioDispatcher) {
                            container.walletRepository.syncWallet()
                        }
                    }
                } else {
                    _fallbackPayout.value = null
                    lastSyncedWalletName = null
                }
            }
        }

        // Refresh Visualizer header & block dominance analytics when connected and chain height advances.
        viewModelScope.launch {
            combine(
                _selectedDestination,
                container.nodeManager.state.map { it.isConnected to it.height }.distinctUntilChanged(),
            ) { dest, (isConnected, height) ->
                Triple(dest, isConnected, height)
            }.collect { (_, isConnected, height) ->
                if (isConnected && height > 0L && height != _visualizerLocal.value.fetchedHeight) {
                    launch(ioDispatcher) { refreshVisualizerAnalytics() }
                }
            }
        }

        // Poll Pool REST telemetry every 6s while Visualizer tab or Mine Pool tab is active.
        viewModelScope.launch(ioDispatcher) {
            while (true) {
                val dest = _selectedDestination.value
                val shouldPollPool = dest == ScrupleDestination.VISUALIZER ||
                    (dest == ScrupleDestination.MINER &&
                        (settingsState.value.poolMiningSelected ||
                            container.minerRepository.telemetry.value.targetMode == MinerTargetMode.POOL))
                if (shouldPollPool) {
                    refreshPoolVisualizerRest()
                }
                kotlinx.coroutines.delay(6_000L)
            }
        }
    }

    fun selectDestination(destination: ScrupleDestination) {
        _selectedDestination.value = destination
        val shouldRefreshPool = destination == ScrupleDestination.VISUALIZER ||
            (destination == ScrupleDestination.MINER &&
                (settingsState.value.poolMiningSelected ||
                    container.minerRepository.telemetry.value.targetMode == MinerTargetMode.POOL))
        if (shouldRefreshPool) {
            viewModelScope.launch(ioDispatcher) { refreshPoolVisualizerRest() }
        }
    }

    fun onQrScannerDismissed() {
        _showQrScanner.value = false
    }

    fun onQrCodeScanned(raw: String) {
        _showQrScanner.value = false
        val parsed = ScrupleQrParser.parse(raw)
        if (parsed.address.isBlank()) {
            postToast("QR code did not contain a Scruple address")
            return
        }
        walletActions.onSendRecipientChanged(parsed.address)
        val amount = parsed.amount
        if (!amount.isNullOrBlank()) {
            walletActions.onSendAmountChanged(amount)
            postToast("Scanned address & amount")
        } else {
            postToast("Scanned recipient address")
        }
    }

    // -----------------------------------------------------------------------
    // WalletActions Implementation
    // -----------------------------------------------------------------------

    val walletActions: WalletActions = object : WalletActions {
        override fun onToggleUnit() {
            _walletLocal.update { it.copy(showGrainsUnit = !it.showGrainsUnit) }
        }

        override fun onSelectNetwork(networkLabel: String) {
            val target = NetworkType.fromRpcName(networkLabel) ?: return
            selectNetwork(target)
        }

        override fun onOpenSheet(mode: WalletSheetMode) {
            when (mode) {
                WalletSheetMode.SEND -> openSendSheet(prefillRecipient = null, enableCoinControl = false)
                WalletSheetMode.RECEIVE -> openReceiveSheet()
                WalletSheetMode.SWITCHER -> {
                    viewModelScope.launch(ioDispatcher) {
                        container.walletRepository.refreshWalletList()
                    }
                    _walletLocal.update { it.copy(activeSheet = mode, bannerMessage = null) }
                }
                WalletSheetMode.CREATE -> {
                    _walletLocal.update {
                        it.copy(
                            activeSheet = mode,
                            onboarding = WalletOnboardingUiState(
                                byoeSource = ByoeSourceUi.OS_RANDOM,
                                mixOsRng = true,
                                byoeStatus = evaluateByoeStatus(ByoeSourceUi.OS_RANDOM, "", true),
                            ),
                        )
                    }
                }
                WalletSheetMode.RECOVER -> {
                    _walletLocal.update {
                        it.copy(
                            activeSheet = mode,
                            onboarding = WalletOnboardingUiState(),
                        )
                    }
                }
                WalletSheetMode.ENCRYPT -> {
                    _walletLocal.update {
                        it.copy(
                            activeSheet = mode,
                            onboarding = WalletOnboardingUiState(),
                        )
                    }
                }
                WalletSheetMode.UNLOCK -> {
                    val activeSummary = walletUiState.value.activeWallet
                        ?: walletUiState.value.wallets.firstOrNull { it.isActive }
                        ?: walletUiState.value.wallets.firstOrNull()
                    _walletLocal.update {
                        it.copy(
                            activeSheet = mode,
                            onboarding = WalletOnboardingUiState(unlockTarget = activeSummary),
                        )
                    }
                }
                else -> _walletLocal.update { it.copy(activeSheet = mode) }
            }
        }

        override fun onDismissSheet() {
            previewJob?.cancel()
            _showQrScanner.value = false
            _walletLocal.update {
                it.copy(
                    activeSheet = WalletSheetMode.NONE,
                    sendShowConfirm = false,
                    onboarding = WalletOnboardingUiState(),
                )
            }
        }

        override fun onNavigateToCoinsActivity() {
            _coinsLocal.update { it.copy(activeSegment = CoinsSegment.ACTIVITY) }
            _selectedDestination.value = ScrupleDestination.COINS
        }

        override fun onNavigateToCoinsUtxos() {
            _coinsLocal.update { it.copy(activeSegment = CoinsSegment.UTXOS) }
            _selectedDestination.value = ScrupleDestination.COINS
        }

        override fun onNavigateToMiner() {
            _selectedDestination.value = ScrupleDestination.MINER
        }

        override fun onNavigateToNode() {
            _selectedDestination.value = ScrupleDestination.NODE
        }

        override fun onStopMinerQuick() {
            container.minerRepository.stopMining()
            postToast("Solo miner stopped")
        }

        override fun onOpenTxDetail(txidHex: String) {
            _coinsLocal.update { it.copy(activeSegment = CoinsSegment.ACTIVITY) }
            _selectedDestination.value = ScrupleDestination.COINS
            coinsActions.onOpenTxDetail(txidHex)
        }

        override fun onClearPendingLocks() {
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.clearPendingLocks().fold(
                    onSuccess = { postToast("Pending outgoing locks cleared") },
                    onFailure = { postToast(it.message ?: "Failed to clear pending locks") },
                )
            }
        }

        // --- Send Sheet ---

        override fun onSendRecipientChanged(value: String) {
            _walletLocal.update {
                it.copy(
                    sendRecipient = value,
                    sendPreviewError = null,
                    sendShowConfirm = false,
                )
            }
            scheduleSendPreview()
        }

        override fun onSendScanQr() {
            _showQrScanner.value = true
        }

        override fun onSendAmountChanged(value: String) {
            _walletLocal.update {
                it.copy(
                    sendAmount = value,
                    sendMax = false,
                    sendPreviewError = null,
                    sendShowConfirm = false,
                )
            }
            scheduleSendPreview()
        }

        override fun onSendMaxToggled() {
            _walletLocal.update { cur ->
                val nextMax = !cur.sendMax
                cur.copy(
                    sendMax = nextMax,
                    sendAmount = if (nextMax) "" else cur.sendAmount,
                    sendPreviewError = null,
                    sendShowConfirm = false,
                )
            }
            scheduleSendPreview()
        }

        override fun onSendFeeRateChanged(grPerByte: Long) {
            val clamped = grPerByte.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
            _walletLocal.update {
                it.copy(
                    sendFeeRateGrPerByte = clamped,
                    sendCustomFeeText = clamped.toString(),
                    sendShowConfirm = false,
                )
            }
            scheduleSendPreview()
        }

        override fun onSendCustomFeeTextChanged(value: String) {
            val parsed = value.trim().toLongOrNull()?.takeIf { it >= ScrupleConstants.MIN_RELAY_FEE_PER_BYTE }
            _walletLocal.update { cur ->
                cur.copy(
                    sendCustomFeeText = value,
                    sendFeeRateGrPerByte = parsed ?: cur.sendFeeRateGrPerByte,
                    sendShowConfirm = false,
                )
            }
            if (parsed != null) {
                scheduleSendPreview()
            }
        }

        override fun onSendCoinControlToggled(enabled: Boolean) {
            _walletLocal.update {
                it.copy(
                    sendUseCoinControl = enabled,
                    sendShowConfirm = false,
                )
            }
            scheduleSendPreview()
        }

        override fun onSendReviewClicked() {
            if (walletUiState.value.sendState.canReview) {
                _walletLocal.update { it.copy(sendShowConfirm = true) }
            }
        }

        override fun onSendConfirmDismissed() {
            _walletLocal.update { it.copy(sendShowConfirm = false) }
        }

        override fun onSendBroadcastConfirmed() {
            val local = _walletLocal.value
            val selectedOutpoints = resolveSelectedOutpoints(local.sendUseCoinControl)
            val parsedAmount = if (local.sendMax) {
                null
            } else {
                runCatching { ScrupleConstants.parseXslToGrains(local.sendAmount) }.getOrElse { err ->
                    _walletLocal.update {
                        it.copy(
                            sendShowConfirm = false,
                            sendPreviewError = err.message ?: "Invalid amount",
                        )
                    }
                    return
                }
            }

            _walletLocal.update { it.copy(sendIsBroadcasting = true, sendPreviewError = null) }
            viewModelScope.launch {
                val res = withContext(defaultDispatcher) {
                    container.walletRepository.sendTransaction(
                        recipientAddress = local.sendRecipient.trim(),
                        amount = parsedAmount,
                        feeRateGrainsPerByte = local.sendFeeRateGrPerByte,
                        selectedOutpoints = selectedOutpoints,
                    )
                }
                res.fold(
                    onSuccess = { sent ->
                        _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet(), activeSegment = CoinsSegment.ACTIVITY) }
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.NONE,
                                sendRecipient = "",
                                sendAmount = "",
                                sendMax = false,
                                sendUseCoinControl = false,
                                sendPreview = null,
                                sendPreviewError = null,
                                sendShowConfirm = false,
                                sendIsBroadcasting = false,
                                bannerMessage = "Broadcast tx ${sent.rpcResult.txid.take(12)}… (${sent.preview.exactBytes} B, fee ${sent.preview.fee} gr)",
                                bannerIsError = false,
                            )
                        }
                        postToast("Transaction broadcast: ${sent.rpcResult.txid.take(12)}…")
                        _selectedDestination.value = ScrupleDestination.COINS
                        launch(ioDispatcher) { container.walletRepository.syncWallet() }
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Failed to broadcast transaction"
                        _walletLocal.update {
                            it.copy(
                                sendIsBroadcasting = false,
                                sendShowConfirm = false,
                                sendPreviewError = msg,
                            )
                        }
                        postToast(msg)
                    },
                )
            }
        }

        // --- Receive Sheet ---

        override fun onReceiveFormatToggled(preferBech32m: Boolean) {
            _walletLocal.update { it.copy(receivePreferBech32m = preferBech32m) }
        }

        override fun onReceiveLabelChanged(value: String) {
            _walletLocal.update { it.copy(receiveLabelInput = value) }
        }

        override fun onReceiveLabelSaved() {
            val receive = walletUiState.value.receiveState
            val key = receive.legacyAddress.ifBlank { receive.activeAddress }
            if (key.isBlank()) return
            val label = _walletLocal.value.receiveLabelInput
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.setLabel(key, label).fold(
                    onSuccess = { postToast(if (label.isBlank()) "Label cleared" else "Address label saved") },
                    onFailure = { postToast(it.message ?: "Failed to save label") },
                )
            }
        }

        override fun onReceiveDeriveNext() {
            viewModelScope.launch(defaultDispatcher) {
                container.walletRepository.generateNextReceiveAddress(skipUsed = true).fold(
                    onSuccess = { info ->
                        _walletLocal.update {
                            it.copy(
                                receiveSelectedLegacyAddress = info.legacyAddress,
                                receiveLabelInput = info.label.orEmpty(),
                            )
                        }
                        postToast("Derived receive address #${info.index ?: 0}")
                    },
                    onFailure = { postToast(it.message ?: "Failed to derive receive address") },
                )
            }
        }

        override fun onReceiveShowChangeToggled(show: Boolean) {
            _walletLocal.update { it.copy(receiveShowChange = show) }
        }

        override fun onReceiveSelectRecent(address: RecentAddressUi) {
            _walletLocal.update {
                it.copy(
                    receiveSelectedLegacyAddress = address.legacyAddress,
                    receiveLabelInput = address.label.orEmpty(),
                )
            }
        }

        // --- Wallet Switcher & Onboarding ---

        override fun onSelectWallet(wallet: WalletSummaryUi) {
            if (wallet.isActive && container.walletRepository.state.value.isUnlocked) {
                _walletLocal.update { it.copy(activeSheet = WalletSheetMode.NONE) }
                return
            }
            if (wallet.isEncrypted) {
                _walletLocal.update {
                    it.copy(
                        activeSheet = WalletSheetMode.UNLOCK,
                        onboarding = WalletOnboardingUiState(unlockTarget = wallet),
                    )
                }
                return
            }
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.openWallet(wallet.name, passphrase = null).fold(
                    onSuccess = {
                        _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet()) }
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.NONE,
                                receiveSelectedLegacyAddress = null,
                                bannerMessage = null,
                            )
                        }
                        postToast("Opened wallet '${wallet.name}'")
                        if (container.nodeManager.activeClient.value != null) {
                            container.walletRepository.syncWallet()
                        }
                    },
                    onFailure = { postToast(it.message ?: "Failed to open wallet") },
                )
            }
        }

        override fun onRescanWallet() {
            _walletLocal.update { it.copy(activeSheet = WalletSheetMode.NONE) }
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.rescanWallet().fold(
                    onSuccess = { summary ->
                        postToast(
                            "Rescan complete: +${summary.derivedKeys} keys, ${summary.matchedUtxos} UTXOs",
                        )
                    },
                    onFailure = { postToast(it.message ?: "Wallet rescan failed") },
                )
            }
        }

        override fun onLockWallet() {
            if (container.minerRepository.isActive) {
                container.minerRepository.stopMining()
            }
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.lockWallet()
                _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet(), selectedTxDetail = null) }
                _walletLocal.update {
                    it.copy(
                        activeSheet = WalletSheetMode.NONE,
                        onboarding = WalletOnboardingUiState(),
                        receiveSelectedLegacyAddress = null,
                        sendPreview = null,
                    )
                }
                postToast("Wallet locked and secrets zeroized")
            }
        }

        override fun onExportWalletJson() {
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.exportWalletJson().fold(
                    onSuccess = { rawJson ->
                        _clipboardEvents.tryEmit(
                            ClipboardEvent(
                                label = "Scruple Wallet JSON",
                                text = rawJson,
                                sensitive = true,
                            ),
                        )
                        postToast("Desktop-compatible wallet JSON copied to clipboard")
                    },
                    onFailure = { postToast(it.message ?: "Failed to export wallet JSON") },
                )
            }
        }

        override fun onStartDeleteWallet(wallet: WalletSummaryUi) {
            _walletLocal.update {
                it.copy(
                    activeSheet = WalletSheetMode.DELETE,
                    onboarding = WalletOnboardingUiState(deleteTarget = wallet),
                )
            }
        }

        override fun onOnboardingNameChanged(value: String) {
            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(walletName = value, errorMessage = null)) }
        }

        override fun onOnboardingPassphraseChanged(value: String) {
            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(passphrase = value, errorMessage = null)) }
        }

        override fun onOnboardingConfirmPassphraseChanged(value: String) {
            _walletLocal.update {
                it.copy(onboarding = it.onboarding.copy(confirmPassphrase = value, errorMessage = null))
            }
        }

        override fun onByoeSourceSelected(source: ByoeSourceUi) {
            _walletLocal.update { cur ->
                val mix = cur.onboarding.mixOsRng
                cur.copy(
                    onboarding = cur.onboarding.copy(
                        byoeSource = source,
                        byoeInput = "",
                        byoeStatus = evaluateByoeStatus(source, "", mix),
                        errorMessage = null,
                    ),
                )
            }
        }

        override fun onByoeInputChanged(value: String) {
            _walletLocal.update { cur ->
                val ob = cur.onboarding
                cur.copy(
                    onboarding = ob.copy(
                        byoeInput = value,
                        byoeStatus = evaluateByoeStatus(ob.byoeSource, value, ob.mixOsRng),
                        errorMessage = null,
                    ),
                )
            }
        }

        override fun onByoeAppendToken(token: String) {
            val current = _walletLocal.value.onboarding.byoeInput
            onByoeInputChanged(current + token)
        }

        override fun onByoeUndo() {
            val current = _walletLocal.value.onboarding.byoeInput
            if (current.isNotEmpty()) {
                onByoeInputChanged(current.dropLast(1))
            }
        }

        override fun onByoeClear() {
            onByoeInputChanged("")
        }

        override fun onByoeMixOsRngToggled(mix: Boolean) {
            _walletLocal.update { cur ->
                val ob = cur.onboarding
                cur.copy(
                    onboarding = ob.copy(
                        mixOsRng = mix,
                        byoeStatus = evaluateByoeStatus(ob.byoeSource, ob.byoeInput, mix),
                        errorMessage = null,
                    ),
                )
            }
        }

        override fun onCreateWalletSubmit() {
            val ob = _walletLocal.value.onboarding
            val name = ob.walletName.trim().ifBlank { "wallet" }
            if (ob.passphrase.isNotEmpty() && ob.passphrase != ob.confirmPassphrase) {
                _walletLocal.update {
                    it.copy(onboarding = it.onboarding.copy(errorMessage = "Passphrases do not match"))
                }
                return
            }
            if (!ob.byoeStatus.ready) {
                _walletLocal.update {
                    it.copy(onboarding = it.onboarding.copy(errorMessage = ob.byoeStatus.message))
                }
                return
            }

            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(isWorking = true, errorMessage = null)) }
            viewModelScope.launch {
                val res = withContext(defaultDispatcher) {
                    val entropy32 = runCatching {
                        ByoeEntropy.deriveEntropy32(
                            source = ob.byoeSource.toCore(),
                            input = ob.byoeInput,
                            mixOsRng = ob.mixOsRng,
                        )
                    }.getOrElse { return@withContext Result.failure(it) }
                    try {
                        container.walletRepository.createWallet(
                            name = name,
                            entropy32 = entropy32,
                            passphrase = ob.passphrase.takeIf { it.isNotEmpty() },
                        )
                    } finally {
                        Arrays.fill(entropy32, 0)
                    }
                }
                res.fold(
                    onSuccess = { created ->
                        _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet()) }
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.BACKUP,
                                receiveSelectedLegacyAddress = null,
                                onboarding = WalletOnboardingUiState(
                                    backupWalletName = created.info.name,
                                    backupWords = created.mnemonic.trim().split(Regex("\\s+")),
                                ),
                            )
                        }
                        postToast("Created wallet '${created.info.name}' — back up your 24 words")
                    },
                    onFailure = { err ->
                        _walletLocal.update {
                            it.copy(
                                onboarding = it.onboarding.copy(
                                    isWorking = false,
                                    errorMessage = err.message ?: "Failed to create wallet",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onBackupConfirmed() {
            _walletLocal.update {
                it.copy(
                    activeSheet = WalletSheetMode.NONE,
                    onboarding = WalletOnboardingUiState(),
                )
            }
            if (container.nodeManager.activeClient.value != null) {
                viewModelScope.launch(ioDispatcher) {
                    container.walletRepository.syncWallet()
                }
            }
        }

        override fun onRecoverModeChanged(isJson: Boolean) {
            _walletLocal.update {
                it.copy(onboarding = it.onboarding.copy(recoverTabJson = isJson, errorMessage = null))
            }
        }

        override fun onRecoverMnemonicChanged(value: String) {
            _walletLocal.update {
                it.copy(onboarding = it.onboarding.copy(recoverMnemonicInput = value, errorMessage = null))
            }
        }

        override fun onRecoverJsonChanged(value: String) {
            _walletLocal.update {
                it.copy(onboarding = it.onboarding.copy(recoverJsonInput = value, errorMessage = null))
            }
        }

        override fun onRecoverWalletSubmit() {
            val ob = _walletLocal.value.onboarding
            val name = ob.walletName.trim().ifBlank { "recovered-wallet" }
            if (!ob.recoverTabJson && ob.passphrase.isNotEmpty() && ob.passphrase != ob.confirmPassphrase) {
                _walletLocal.update {
                    it.copy(onboarding = it.onboarding.copy(errorMessage = "Passphrases do not match"))
                }
                return
            }

            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(isWorking = true, errorMessage = null)) }
            viewModelScope.launch {
                val res = withContext(defaultDispatcher) {
                    if (ob.recoverTabJson) {
                        container.walletRepository.importDesktopWalletJson(
                            name = name,
                            rawJson = ob.recoverJsonInput.trim(),
                            passphrase = ob.passphrase.takeIf { it.isNotEmpty() },
                        )
                    } else {
                        container.walletRepository.recoverFromMnemonic(
                            name = name,
                            mnemonic = ob.recoverMnemonicInput.trim(),
                            passphrase = ob.passphrase.takeIf { it.isNotEmpty() },
                        )
                    }
                }
                res.fold(
                    onSuccess = { info ->
                        _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet()) }
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.NONE,
                                receiveSelectedLegacyAddress = null,
                                onboarding = WalletOnboardingUiState(),
                            )
                        }
                        postToast("Imported wallet '${info.name}'")
                        if (container.nodeManager.activeClient.value != null) {
                            launch(ioDispatcher) { container.walletRepository.rescanWallet() }
                        }
                    },
                    onFailure = { err ->
                        _walletLocal.update {
                            it.copy(
                                onboarding = it.onboarding.copy(
                                    isWorking = false,
                                    errorMessage = err.message ?: "Failed to recover wallet",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onUnlockWalletSubmit() {
            val ob = _walletLocal.value.onboarding
            val targetName = ob.unlockTarget?.name
                ?: container.walletRepository.state.value.activeWalletName
                ?: return
            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(isWorking = true, errorMessage = null)) }
            viewModelScope.launch {
                val res = withContext(defaultDispatcher) {
                    container.walletRepository.openWallet(targetName, ob.passphrase)
                }
                res.fold(
                    onSuccess = {
                        _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet()) }
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.NONE,
                                receiveSelectedLegacyAddress = null,
                                onboarding = WalletOnboardingUiState(),
                            )
                        }
                        postToast("Unlocked '$targetName'")
                        if (container.nodeManager.activeClient.value != null) {
                            launch(ioDispatcher) { container.walletRepository.syncWallet() }
                        }
                    },
                    onFailure = { err ->
                        _walletLocal.update {
                            it.copy(
                                onboarding = it.onboarding.copy(
                                    isWorking = false,
                                    errorMessage = err.message ?: "Incorrect passphrase",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onEncryptWalletSubmit() {
            val ob = _walletLocal.value.onboarding
            if (ob.passphrase.isBlank()) {
                _walletLocal.update {
                    it.copy(onboarding = it.onboarding.copy(errorMessage = "Passphrase cannot be empty"))
                }
                return
            }
            if (ob.passphrase != ob.confirmPassphrase) {
                _walletLocal.update {
                    it.copy(onboarding = it.onboarding.copy(errorMessage = "Passphrases do not match"))
                }
                return
            }
            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(isWorking = true, errorMessage = null)) }
            viewModelScope.launch {
                val res = withContext(defaultDispatcher) {
                    container.walletRepository.encryptOrChangePassphrase(newPassphrase = ob.passphrase)
                }
                res.fold(
                    onSuccess = {
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.NONE,
                                onboarding = WalletOnboardingUiState(),
                            )
                        }
                        postToast("Wallet encrypted with Argon2id + ChaCha20-Poly1305")
                    },
                    onFailure = { err ->
                        _walletLocal.update {
                            it.copy(
                                onboarding = it.onboarding.copy(
                                    isWorking = false,
                                    errorMessage = err.message ?: "Encryption failed",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onDeleteWalletConfirmed() {
            val target = _walletLocal.value.onboarding.deleteTarget ?: return
            _walletLocal.update { it.copy(onboarding = it.onboarding.copy(isWorking = true, errorMessage = null)) }
            viewModelScope.launch(ioDispatcher) {
                if (target.isActive && container.minerRepository.isActive) {
                    container.minerRepository.stopMining()
                }
                container.walletRepository.deleteWallet(target.name).fold(
                    onSuccess = {
                        _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet(), selectedTxDetail = null) }
                        _walletLocal.update {
                            it.copy(
                                activeSheet = WalletSheetMode.NONE,
                                onboarding = WalletOnboardingUiState(),
                            )
                        }
                        postToast("Deleted wallet '${target.name}'")
                    },
                    onFailure = { err ->
                        _walletLocal.update {
                            it.copy(
                                onboarding = it.onboarding.copy(
                                    isWorking = false,
                                    errorMessage = err.message ?: "Failed to delete wallet",
                                ),
                            )
                        }
                    },
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // CoinsActions Implementation
    // -----------------------------------------------------------------------

    val coinsActions: CoinsActions = object : CoinsActions {
        override fun onSelectSegment(segment: CoinsSegment) {
            _coinsLocal.update { it.copy(activeSegment = segment) }
        }

        override fun onActivityQueryChanged(query: String) {
            _coinsLocal.update { it.copy(activityQuery = query) }
        }

        override fun onActivityFilterSelected(filter: ActivityFilterUi) {
            _coinsLocal.update { it.copy(activityFilter = filter) }
        }

        override fun onOpenTxDetail(txidHex: String) {
            val repo = container.walletRepository.state.value
            val detail = buildTxDetailUi(repo, txidHex) ?: return
            _coinsLocal.update {
                it.copy(
                    selectedTxDetail = detail,
                    rbfFeeRateInput = detail.suggestedBumpFeeRateGrPerByte.toString(),
                )
            }
        }

        override fun onDismissTxDetail() {
            _coinsLocal.update { it.copy(selectedTxDetail = null) }
        }

        override fun onRbfFeeRateChanged(value: String) {
            _coinsLocal.update { it.copy(rbfFeeRateInput = value) }
        }

        override fun onBumpFeeConfirm(txidHex: String, newFeeRateGrPerByte: Long) {
            viewModelScope.launch {
                val res = withContext(defaultDispatcher) {
                    container.walletRepository.bumpFee(txidHex, newFeeRateGrPerByte)
                }
                res.fold(
                    onSuccess = { bumped ->
                        _coinsLocal.update {
                            it.copy(
                                selectedTxDetail = null,
                                statusBanner = "Fee bumped to ${bumped.preview.fee} gr (${bumped.rpcResult.txid.take(12)}…)",
                                statusIsError = false,
                            )
                        }
                        postToast("RBF replacement broadcast: ${bumped.rpcResult.txid.take(12)}…")
                        launch(ioDispatcher) { container.walletRepository.syncWallet() }
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "FSS-RBF fee bump failed"
                        _coinsLocal.update { it.copy(statusBanner = msg, statusIsError = true) }
                        postToast(msg)
                    },
                )
            }
        }

        override fun onToggleUtxoSelection(outpointKey: String) {
            _coinsLocal.update { cur ->
                val next = cur.selectedUtxoKeys.toMutableSet()
                if (!next.add(outpointKey)) next.remove(outpointKey)
                cur.copy(selectedUtxoKeys = next)
            }
        }

        override fun onSelectAllSpendable() {
            val selectable = coinsUiState.value.utxos
                .filter { it.isSelectable }
                .map { it.outpointKey }
                .toSet()
            _coinsLocal.update { it.copy(selectedUtxoKeys = selectable) }
        }

        override fun onClearUtxoSelection() {
            _coinsLocal.update { it.copy(selectedUtxoKeys = emptySet()) }
        }

        override fun onToggleFreezeUtxo(outpointKey: String) {
            val outpoint = runCatching { OutPoint.parse(outpointKey) }.getOrNull() ?: return
            val currentlyFrozen = container.walletRepository.state.value.activeWallet
                ?.frozenOutpoints
                ?.contains(outpoint) == true
            val nextFrozen = !currentlyFrozen
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.setUtxoFrozen(outpoint, nextFrozen).fold(
                    onSuccess = {
                        if (nextFrozen) {
                            _coinsLocal.update { cur ->
                                cur.copy(selectedUtxoKeys = cur.selectedUtxoKeys - outpointKey)
                            }
                        }
                        postToast(if (nextFrozen) "UTXO $outpointKey frozen" else "UTXO $outpointKey unfrozen")
                    },
                    onFailure = { postToast(it.message ?: "Failed to update UTXO freeze state") },
                )
            }
        }

        override fun onSendSelectedUtxos() {
            if (_coinsLocal.value.selectedUtxoKeys.isEmpty()) return
            _selectedDestination.value = ScrupleDestination.WALLET
            openSendSheet(prefillRecipient = null, enableCoinControl = true)
        }

        override fun onAddressQueryChanged(query: String) {
            _coinsLocal.update { it.copy(addressQuery = query) }
        }

        override fun onAddressFilterSelected(filter: AddressFilterUi) {
            _coinsLocal.update { it.copy(addressFilter = filter) }
        }

        override fun onAddressUnusedOnlyToggled(unusedOnly: Boolean) {
            _coinsLocal.update { it.copy(addressUnusedOnly = unusedOnly) }
        }

        override fun onDeriveNextReceiveAddress() {
            viewModelScope.launch(defaultDispatcher) {
                container.walletRepository.generateNextReceiveAddress(skipUsed = true).fold(
                    onSuccess = { info -> postToast("Derived receive address #${info.index ?: 0}") },
                    onFailure = { postToast(it.message ?: "Failed to derive address") },
                )
            }
        }

        override fun onOpenAddressQr(address: String) {
            _coinsLocal.update { it.copy(qrAddressModal = address) }
        }

        override fun onDismissAddressQr() {
            _coinsLocal.update { it.copy(qrAddressModal = null) }
        }

        override fun onStartEditLabel(key: String, title: String, currentLabel: String) {
            _coinsLocal.update {
                it.copy(
                    editingLabelTargetKey = key,
                    editingLabelTitle = title,
                    editingLabelDraft = currentLabel,
                )
            }
        }

        override fun onLabelDraftChanged(value: String) {
            _coinsLocal.update { it.copy(editingLabelDraft = value) }
        }

        override fun onCommitLabelEdit() {
            val local = _coinsLocal.value
            val key = local.editingLabelTargetKey ?: return
            val draft = local.editingLabelDraft
            _coinsLocal.update {
                it.copy(editingLabelTargetKey = null, editingLabelTitle = "", editingLabelDraft = "")
            }
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.setLabel(key, draft).fold(
                    onSuccess = { postToast(if (draft.isBlank()) "Label removed" else "Label updated") },
                    onFailure = { postToast(it.message ?: "Failed to save label") },
                )
            }
        }

        override fun onDismissLabelEdit() {
            _coinsLocal.update {
                it.copy(editingLabelTargetKey = null, editingLabelTitle = "", editingLabelDraft = "")
            }
        }

        // --- Native M-of-N Multisig (`xsl2:`) ---

        override fun onOpenCreateVaultSheet() {
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(showCreateVaultSheet = true, vaultError = null))
            }
        }

        override fun onDismissCreateVaultSheet() {
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(showCreateVaultSheet = false, vaultError = null))
            }
        }

        override fun onMultisigLocalKeySelected(index: Int) {
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(selectedLocalKeyIndex = index))
            }
        }

        override fun onMultisigAddLocalPubkey() {
            val keys = coinsUiState.value.multisig.localCosignerKeys
            val idx = _coinsLocal.value.multisig.selectedLocalKeyIndex.coerceIn(0, (keys.size - 1).coerceAtLeast(0))
            val pkHex = keys.getOrNull(idx)?.pubkeyHex?.trim().orEmpty()
            if (pkHex.isBlank()) {
                postToast("No local wallet key available")
                return
            }
            _coinsLocal.update { cur ->
                val existingLines = parsePubkeyLines(cur.multisig.cosignerPubkeysInput)
                if (existingLines.any { it.equals(pkHex, ignoreCase = true) }) {
                    cur
                } else {
                    val updated = if (cur.multisig.cosignerPubkeysInput.isBlank()) {
                        pkHex
                    } else {
                        cur.multisig.cosignerPubkeysInput.trimEnd() + "\n" + pkHex
                    }
                    cur.copy(multisig = cur.multisig.copy(cosignerPubkeysInput = updated, vaultError = null))
                }
            }
        }

        override fun onMultisigThresholdChanged(threshold: Int) {
            val clamped = threshold.coerceIn(1, ScrupleConstants.MAX_MULTISIG_KEYS)
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(threshold = clamped, vaultError = null))
            }
        }

        override fun onMultisigPubkeysInputChanged(value: String) {
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(cosignerPubkeysInput = value, vaultError = null))
            }
        }

        override fun onMultisigDeriveVault() {
            val ms = _coinsLocal.value.multisig
            val pubkeys = parsePubkeyLines(ms.cosignerPubkeysInput)
            container.walletRepository.createMultisigVault(ms.threshold, pubkeys).fold(
                onSuccess = { cfg ->
                    val network = container.walletRepository.state.value.activeNetwork
                    val vaultAddr = cfg.bech32mAddress(network)
                    val vaultId = HexCodec.encode(cfg.addrHash())
                    vaultConfigs[vaultId] = cfg
                    val vaultUi = MultisigVaultUi(
                        id = vaultId,
                        name = "${cfg.threshold}-of-${cfg.pubkeys.size} Vault",
                        threshold = cfg.threshold,
                        totalCosigners = cfg.pubkeys.size,
                        vaultAddress = vaultAddr,
                    )
                    _coinsLocal.update { cur ->
                        val nextVaults = cur.multisig.vaults.filterNot { it.id == vaultId } + vaultUi
                        cur.copy(
                            multisig = cur.multisig.copy(
                                vaults = nextVaults,
                                activeVault = vaultUi,
                                showCreateVaultSheet = false,
                                vaultError = null,
                            ),
                        )
                    }
                    postToast("Derived ${cfg.threshold}-of-${cfg.pubkeys.size} xsl2 vault")
                    onMultisigRefreshVaultUtxos()
                },
                onFailure = { err ->
                    _coinsLocal.update {
                        it.copy(multisig = it.multisig.copy(vaultError = err.message ?: "Invalid multisig configuration"))
                    }
                },
            )
        }

        override fun onMultisigSelectVault(vault: MultisigVaultUi) {
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(activeVault = vault, vaultError = null))
            }
            onMultisigRefreshVaultUtxos()
        }

        override fun onMultisigRefreshVaultUtxos() {
            val activeVault = _coinsLocal.value.multisig.activeVault ?: return
            val cfg = vaultConfigs[activeVault.id] ?: return
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(isBusy = true, vaultError = null)) }
            viewModelScope.launch(ioDispatcher) {
                container.walletRepository.fetchMultisigUtxos(cfg).fold(
                    onSuccess = { utxos ->
                        vaultUtxosCache[activeVault.id] = utxos
                        val matureSum = utxos.filter { it.mature }.sumOf { it.utxo.output.amount }
                        val updatedVault = activeVault.copy(
                            matureBalanceGrains = matureSum,
                            utxoCount = utxos.size,
                        )
                        _coinsLocal.update { cur ->
                            cur.copy(
                                multisig = cur.multisig.copy(
                                    vaults = cur.multisig.vaults.map { if (it.id == updatedVault.id) updatedVault else it },
                                    activeVault = if (cur.multisig.activeVault?.id == updatedVault.id) updatedVault else cur.multisig.activeVault,
                                    isBusy = false,
                                ),
                            )
                        }
                    },
                    onFailure = { err ->
                        _coinsLocal.update {
                            it.copy(
                                multisig = it.multisig.copy(
                                    isBusy = false,
                                    vaultError = err.message ?: "Failed to fetch vault UTXOs",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onMultisigFundVault(vaultAddress: String) {
            _selectedDestination.value = ScrupleDestination.WALLET
            openSendSheet(prefillRecipient = vaultAddress, enableCoinControl = false)
        }

        override fun onMultisigProposeRecipientChanged(value: String) {
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(proposeRecipient = value, partialError = null)) }
        }

        override fun onMultisigProposeAmountChanged(value: String) {
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(proposeAmount = value, partialError = null)) }
        }

        override fun onMultisigProposeFeeRateChanged(rate: Long) {
            _coinsLocal.update {
                it.copy(
                    multisig = it.multisig.copy(
                        proposeFeeRateGrPerByte = rate.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE),
                    ),
                )
            }
        }

        override fun onMultisigProposePartialTx() {
            val ms = _coinsLocal.value.multisig
            val activeVault = ms.activeVault ?: return
            val cfg = vaultConfigs[activeVault.id] ?: return
            val amountGrains = runCatching {
                ms.proposeAmount.trim().takeIf { it.isNotEmpty() }?.let { ScrupleConstants.parseXslToGrains(it) }
            }.getOrElse { err ->
                _coinsLocal.update { it.copy(multisig = it.multisig.copy(partialError = err.message)) }
                return
            }

            _coinsLocal.update { it.copy(multisig = it.multisig.copy(isBusy = true, partialError = null)) }
            viewModelScope.launch(defaultDispatcher) {
                container.walletRepository.proposeMultisigTx(
                    config = cfg,
                    recipientAddress = ms.proposeRecipient.trim(),
                    amount = amountGrains,
                    feeRateGrainsPerByte = ms.proposeFeeRateGrPerByte,
                    explicitUtxos = vaultUtxosCache[activeVault.id],
                ).fold(
                    onSuccess = { (partial, _) ->
                        val encoded = container.walletRepository.encodePartialTxJson(partial)
                        applyParsedPartialTx(partial, encoded)
                        postToast("Proposed unsigned PartialTx")
                    },
                    onFailure = { err ->
                        _coinsLocal.update {
                            it.copy(
                                multisig = it.multisig.copy(
                                    isBusy = false,
                                    partialError = err.message ?: "Failed to propose PartialTx",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onMultisigPartialJsonChanged(value: String) {
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(partialJsonInput = value, partialError = null)) }
        }

        override fun onMultisigParsePartialJson() {
            val raw = _coinsLocal.value.multisig.partialJsonInput.trim()
            if (raw.isEmpty()) return
            container.walletRepository.decodePartialTxJson(raw).fold(
                onSuccess = { partial ->
                    applyParsedPartialTx(partial, container.walletRepository.encodePartialTxJson(partial))
                    postToast("Parsed PartialTx")
                },
                onFailure = { err ->
                    _coinsLocal.update {
                        it.copy(multisig = it.multisig.copy(partialError = err.message ?: "Invalid PartialTx JSON"))
                    }
                },
            )
        }

        override fun onMultisigSignPartialTx() {
            val current = resolveCurrentPartialTx() ?: return
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(isBusy = true, partialError = null)) }
            viewModelScope.launch(defaultDispatcher) {
                container.walletRepository.signPartialTx(current).fold(
                    onSuccess = { (signed, added) ->
                        val encoded = container.walletRepository.encodePartialTxJson(signed)
                        applyParsedPartialTx(signed, encoded)
                        postToast("Added $added SQIsign signature(s)")
                    },
                    onFailure = { err ->
                        _coinsLocal.update {
                            it.copy(
                                multisig = it.multisig.copy(
                                    isBusy = false,
                                    partialError = err.message ?: "Failed to sign PartialTx",
                                ),
                            )
                        }
                    },
                )
            }
        }

        override fun onMultisigMergeJsonChanged(value: String) {
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(mergeJsonInput = value, partialError = null)) }
        }

        override fun onMultisigMergeCosignerJson() {
            val target = resolveCurrentPartialTx() ?: return
            val mergeRaw = _coinsLocal.value.multisig.mergeJsonInput.trim()
            if (mergeRaw.isEmpty()) return
            val other = container.walletRepository.decodePartialTxJson(mergeRaw).getOrElse { err ->
                _coinsLocal.update {
                    it.copy(multisig = it.multisig.copy(partialError = err.message ?: "Invalid cosigner JSON"))
                }
                return
            }
            container.walletRepository.mergePartialTx(target, other).fold(
                onSuccess = { (merged, added) ->
                    val encoded = container.walletRepository.encodePartialTxJson(merged)
                    applyParsedPartialTx(merged, encoded, clearMerge = true)
                    postToast("Merged $added cosigner signature(s)")
                },
                onFailure = { err ->
                    _coinsLocal.update {
                        it.copy(multisig = it.multisig.copy(partialError = err.message ?: "Merge failed"))
                    }
                },
            )
        }

        override fun onMultisigFinalizeAndBroadcast() {
            val current = resolveCurrentPartialTx() ?: return
            _coinsLocal.update { it.copy(multisig = it.multisig.copy(isBusy = true, partialError = null)) }
            viewModelScope.launch(defaultDispatcher) {
                container.walletRepository.finalizeAndBroadcastPartialTx(current).fold(
                    onSuccess = { (_, rpcResult) ->
                        parsedPartialTx = null
                        _coinsLocal.update {
                            it.copy(
                                multisig = it.multisig.copy(
                                    partialJsonInput = "",
                                    mergeJsonInput = "",
                                    partialSummary = null,
                                    partialError = null,
                                    isBusy = false,
                                ),
                            )
                        }
                        postToast("Multisig tx broadcast: ${rpcResult.txid.take(12)}…")
                        launch(ioDispatcher) { container.walletRepository.syncWallet() }
                    },
                    onFailure = { err ->
                        _coinsLocal.update {
                            it.copy(
                                multisig = it.multisig.copy(
                                    isBusy = false,
                                    partialError = err.message ?: "Failed to finalize multisig tx",
                                ),
                            )
                        }
                    },
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // MinerActions Implementation
    // -----------------------------------------------------------------------

    val minerActions: MinerActions = MinerActions(
        onSelectTargetMode = { mode ->
            viewModelScope.launch(ioDispatcher) {
                container.settingsRepository.setPoolMiningSelected(mode == MinerTargetMode.POOL)
                if (mode == MinerTargetMode.POOL) {
                    refreshPoolVisualizerRest()
                }
            }
        },
        onStartContinuous = { startSoloMining(MiningMode.CONTINUOUS) },
        onStartSingleBlock = { startSoloMining(MiningMode.SINGLE_BLOCK) },
        onStartPoolMining = { startPoolMining() },
        onStop = {
            container.minerRepository.stopMining()
            postToast("Mining stopped")
        },
        onPause = {
            container.minerRepository.pauseMining()
        },
        onResume = {
            container.minerRepository.resumeMining()
        },
        onThreadsChanged = { threads ->
            val clamped = threads.coerceIn(1, MinerConfig.maxThreads())
            updateMinerPreferencesSerialized { it.copy(threads = clamped) }
        },
        onFullMemoryChanged = { enabled ->
            val allowed = !enabled || (memoryAssessment?.fullMemorySupported != false)
            if (!allowed) {
                postToast(memoryAssessment?.warningReason ?: "Device requires >= 6 GB RAM for Full-Memory RandomX")
            } else {
                updateMinerPreferencesSerialized { it.copy(fullMemory = enabled) }
            }
        },
        onRequireChargingChanged = { enabled ->
            updateMinerPreferencesSerialized { it.copy(chargingOnly = enabled) }
        },
        onPauseOnThermalChanged = { enabled ->
            updateMinerPreferencesSerialized { it.copy(pauseOnThermal = enabled) }
        },
        onCopyPayoutAddress = { address ->
            _clipboardEvents.tryEmit(ClipboardEvent("Mining Payout Address", address, sensitive = false))
            postToast("Mining payout address copied")
        },
        onOpenWallet = {
            _selectedDestination.value = ScrupleDestination.WALLET
            val repoState = container.walletRepository.state.value
            if (repoState.wallets.isEmpty()) {
                walletActions.onOpenSheet(WalletSheetMode.CREATE)
            } else if (!repoState.isUnlocked) {
                val walletsUi = walletUiState.value.wallets
                val target = walletsUi.firstOrNull { it.isActive && it.isEncrypted }
                    ?: walletsUi.firstOrNull { it.isEncrypted }
                    ?: walletsUi.firstOrNull { it.isActive }
                    ?: walletsUi.firstOrNull()
                if (target != null && !target.isEncrypted) {
                    walletActions.onSelectWallet(target)
                } else {
                    _walletLocal.update {
                        it.copy(
                            activeSheet = WalletSheetMode.UNLOCK,
                            onboarding = WalletOnboardingUiState(unlockTarget = target),
                        )
                    }
                }
            }
        },
        onSelectPool = { poolId ->
            viewModelScope.launch(ioDispatcher) {
                container.settingsRepository.setActivePoolId(poolId)
                _visualizerLocal.update { it.copy(poolRest = null, poolRestError = null) }
                refreshPoolVisualizerRest()
            }
        },
        onOpenAddPool = {
            _poolEditor.value = PoolEditorUiState(isVisible = true, worker = "android")
        },
        onEditPool = { pool ->
            _poolEditor.value = PoolEditorUiState(
                isVisible = true,
                editingPoolId = pool.id,
                name = pool.name,
                url = pool.url,
                worker = pool.worker,
                customPayoutAddress = pool.customPayoutAddress,
            )
        },
        onDeletePool = { poolId ->
            viewModelScope.launch(ioDispatcher) {
                val cur = settingsState.value
                val nextPools = cur.savedPools.filterNot { it.id == poolId }
                val nextActive = if (cur.activePoolId == poolId) nextPools.firstOrNull()?.id else cur.activePoolId
                container.settingsRepository.savePoolProfiles(nextPools, nextActive)
                postToast("Pool removed")
            }
        },
        onPoolEditorNameChanged = { v -> _poolEditor.update { it.copy(name = v, error = null) } },
        onPoolEditorUrlChanged = { v -> _poolEditor.update { it.copy(url = v, error = null) } },
        onPoolEditorWorkerChanged = { v -> _poolEditor.update { it.copy(worker = v, error = null) } },
        onPoolEditorCustomAddressChanged = { v -> _poolEditor.update { it.copy(customPayoutAddress = v, error = null) } },
        onSavePoolEditor = { savePoolEditor() },
        onDismissPoolEditor = { _poolEditor.value = PoolEditorUiState() },
    )

    val visualizerActions: VisualizerActions = VisualizerActions(
        onRefresh = {
            viewModelScope.launch(ioDispatcher) {
                refreshVisualizerAnalytics(force = true)
                refreshPoolVisualizerRest()
            }
        },
        onScopeSelected = { nextScope ->
            _visualizerLocal.update { it.copy(scopeOverride = nextScope) }
            if (nextScope != VisualizerScopeUi.DEVICE) {
                viewModelScope.launch(ioDispatcher) { refreshPoolVisualizerRest() }
            }
        },
        onPoolSelected = { poolId ->
            viewModelScope.launch {
                container.settingsRepository.setActivePoolId(poolId)
                _visualizerLocal.update { it.copy(poolRest = null, poolRestError = null) }
                launch(ioDispatcher) { refreshPoolVisualizerRest() }
            }
        },
    )

    // -----------------------------------------------------------------------
    // NodeActions Implementation
    // -----------------------------------------------------------------------

    val nodeActions: NodeActions = NodeActions(
        onSelectNetwork = { badge ->
            selectNetwork(badge.toNetworkType())
        },
        onSelectTab = { tab ->
            _nodeLocal.update { it.copy(selectedTab = tab) }
        },
        onSyncNow = {
            _nodeLocal.update { it.copy(isSyncingNow = true) }
            viewModelScope.launch(ioDispatcher) {
                val res = container.nodeManager.syncNow()
                if (res.isSuccess && container.walletRepository.state.value.isUnlocked) {
                    container.walletRepository.syncWallet()
                }
                _nodeLocal.update { it.copy(isSyncingNow = false) }
                res.onFailure { err -> postToast(err.message ?: "Node sync failed") }
            }
        },
        onSwitchProfile = { profileId ->
            viewModelScope.launch(ioDispatcher) {
                container.nodeManager.setActiveProfile(profileId).fold(
                    onSuccess = { profile ->
                        _nodeLocal.update { it.copy(isSyncingNow = true, testConnectionResult = null) }
                        container.nodeManager.syncNow()
                        if (container.walletRepository.state.value.isUnlocked) {
                            container.walletRepository.syncWallet()
                        }
                        _nodeLocal.update { it.copy(isSyncingNow = false) }
                        postToast("Switched node to '${profile.name}'")
                    },
                    onFailure = { postToast(it.message ?: "Failed to switch node profile") },
                )
            }
        },
        onSaveProfile = { draft ->
            val profile = runCatching { draftToNodeProfile(draft) }.getOrElse { err ->
                postToast(err.message ?: "Invalid node profile")
                return@NodeActions
            }
            viewModelScope.launch(ioDispatcher) {
                container.nodeManager.addOrUpdateProfile(profile, activate = true)
                _nodeLocal.update { it.copy(isSyncingNow = true, testConnectionResult = null) }
                container.nodeManager.syncNow()
                if (container.walletRepository.state.value.isUnlocked) {
                    container.walletRepository.syncWallet()
                }
                _nodeLocal.update { it.copy(isSyncingNow = false) }
                postToast("Saved node '${profile.name}'")
            }
        },
        onDeleteProfile = { profileId ->
            viewModelScope.launch(ioDispatcher) {
                container.nodeManager.removeProfile(profileId)
                postToast("Removed node profile")
            }
        },
        onTestProfile = { draft ->
            if (draft.isEmbedded) {
                val netName = draft.network.displayName
                val port = draft.network.defaultRpcPort
                _nodeLocal.update {
                    it.copy(
                        isTestingConnection = false,
                        testConnectionResult = "On-Phone $netName node runs locally in-app (auto-managed 127.0.0.1:$port)",
                    )
                }
                return@NodeActions
            }
            val candidate = runCatching { draftToNodeProfile(draft) }.getOrElse { err ->
                _nodeLocal.update {
                    it.copy(isTestingConnection = false, testConnectionResult = "Error: ${err.message}")
                }
                return@NodeActions
            }
            _nodeLocal.update { it.copy(isTestingConnection = true, testConnectionResult = null) }
            viewModelScope.launch(ioDispatcher) {
                container.nodeManager.testConnection(candidate).fold(
                    onSuccess = { (info, latencyMs) ->
                        val net = info.network.ifBlank { candidate.network.rpcName }.uppercase(Locale.US)
                        _nodeLocal.update {
                            it.copy(
                                isTestingConnection = false,
                                testConnectionResult = "Connected · #$net height #${info.height} · ${latencyMs} ms",
                            )
                        }
                    },
                    onFailure = { err ->
                        _nodeLocal.update {
                            it.copy(
                                isTestingConnection = false,
                                testConnectionResult = "Failed: ${err.message ?: "Unreachable"}",
                            )
                        }
                    },
                )
            }
        },
        onAddPeer = { peerAddr ->
            val trimmed = peerAddr.trim()
            if (trimmed.isBlank()) return@NodeActions
            viewModelScope.launch(ioDispatcher) {
                container.nodeManager.addPeer(trimmed).fold(
                    onSuccess = { postToast("Connected peer ${it.peer}") },
                    onFailure = { postToast(it.message ?: "Failed to add peer") },
                )
            }
        },
        onUnbanPeer = { ip ->
            viewModelScope.launch(ioDispatcher) {
                container.nodeManager.unbanPeer(ip).fold(
                    onSuccess = { postToast("Unbanned $ip") },
                    onFailure = { postToast(it.message ?: "Failed to unban $ip") },
                )
            }
        },
        onThemeChanged = { option ->
            val mode = when (option) {
                ThemeOption.DARK -> ThemeMode.DARK
                ThemeOption.LIGHT -> ThemeMode.LIGHT
                ThemeOption.SYSTEM -> ThemeMode.SYSTEM
            }
            viewModelScope.launch(ioDispatcher) {
                container.settingsRepository.setThemeMode(mode)
            }
        },
        onScreenCaptureProtectionChanged = { enabled ->
            _screenCaptureProtection.value = enabled
            postToast(if (enabled) "Screen-capture protection enabled" else "Screen-capture protection disabled")
        },
        onRestartEmbeddedNode = {
            _nodeLocal.update { it.copy(isSyncingNow = true) }
            viewModelScope.launch(ioDispatcher) {
                val res = container.nodeManager.restartEmbeddedNode()
                if (res.isSuccess && container.walletRepository.state.value.isUnlocked) {
                    container.walletRepository.syncWallet()
                }
                _nodeLocal.update { it.copy(isSyncingNow = false) }
                res.fold(
                    onSuccess = { postToast("On-phone node restarted") },
                    onFailure = { err -> postToast(err.message ?: "Failed to restart on-phone node") },
                )
            }
        },
    )

    // -----------------------------------------------------------------------
    // Internal Orchestration Helpers
    // -----------------------------------------------------------------------

    private fun selectNetwork(networkType: NetworkType) {
        viewModelScope.launch(ioDispatcher) {
            val nodeState = container.nodeManager.state.value
            val currentActive = nodeState.activeProfile
            val existing = if (currentActive?.network == networkType) {
                currentActive
            } else {
                nodeState.profiles.firstOrNull { it.network == networkType }
            }

            if (existing != null) {
                if (currentActive?.id != existing.id) {
                    container.nodeManager.setActiveProfile(existing.id)
                }
            } else {
                container.nodeManager.addOrUpdateProfile(
                    profile = NodeProfile.defaultLocalhost(networkType),
                    activate = true,
                )
            }

            applyNetworkTransition(networkType.toCoreNetwork(), clearChainData = true)
            postToast("Switched to ${networkType.toDisplayName()}")

            _nodeLocal.update { it.copy(isSyncingNow = true, testConnectionResult = null) }
            val syncRes = container.nodeManager.syncNow()
            if (syncRes.isSuccess && container.walletRepository.state.value.isUnlocked) {
                container.walletRepository.syncWallet()
            }
            _nodeLocal.update { it.copy(isSyncingNow = false) }
        }
    }

    private suspend fun applyNetworkTransition(network: Network, clearChainData: Boolean) {
        networkTransitionMutex.withLock {
            val changed = lastAppliedNetwork != network
            lastAppliedNetwork = network
            if (changed && clearChainData) {
                lastSyncedTipHeight = -1L
                vaultUtxosCache.clear()
            }

            withContext(ioDispatcher) {
                container.walletRepository.onNetworkChanged(
                    network = network,
                    clearChainData = changed && clearChainData,
                )
            }

            // Re-encode cached multisig vault addresses (and clear stale balances on network change).
            _coinsLocal.update { cur ->
                val reencodedVaults = cur.multisig.vaults.map { vault ->
                    val cfg = vaultConfigs[vault.id]
                    val nextAddr = cfg?.bech32mAddress(network) ?: vault.vaultAddress
                    if (changed && clearChainData) {
                        vault.copy(vaultAddress = nextAddr, matureBalanceGrains = 0L, utxoCount = 0)
                    } else {
                        vault.copy(vaultAddress = nextAddr)
                    }
                }
                val reencodedActive = cur.multisig.activeVault?.let { active ->
                    reencodedVaults.firstOrNull { it.id == active.id } ?: active
                }
                cur.copy(
                    selectedUtxoKeys = if (changed && clearChainData) emptySet() else cur.selectedUtxoKeys,
                    selectedTxDetail = if (changed && clearChainData) null else cur.selectedTxDetail,
                    multisig = cur.multisig.copy(
                        vaults = reencodedVaults,
                        activeVault = reencodedActive,
                    ),
                )
            }

            if (container.walletRepository.state.value.isUnlocked) {
                refreshFallbackMiningPayout()
            } else {
                _fallbackPayout.value = null
            }

            if (_walletLocal.value.activeSheet == WalletSheetMode.SEND) {
                if (changed && clearChainData) {
                    _walletLocal.update { it.copy(sendPreview = null, sendShowConfirm = false) }
                }
                scheduleSendPreview()
            }
        }
    }

    private fun updateMinerPreferencesSerialized(transform: (MinerPreferences) -> MinerPreferences) {
        viewModelScope.launch(ioDispatcher) {
            minerPrefsMutex.withLock {
                container.minerRepository.updatePreferences(transform)
            }
        }
    }

    private fun startSoloMining(mode: MiningMode) {
        _requestNotificationPermissionEvents.tryEmit(Unit)
        viewModelScope.launch(ioDispatcher) {
            container.minerRepository.startMining(mode = mode).fold(
                onSuccess = { cfg ->
                    val label = if (cfg.mode == MiningMode.SINGLE_BLOCK) "1-block solo mining" else "Solo mining"
                    postToast("$label started (${cfg.threads} thread${if (cfg.threads == 1) "" else "s"})")
                },
                onFailure = { err ->
                    postToast(err.message ?: "Failed to start solo mining")
                },
            )
        }
    }

    private fun startPoolMining() {
        val currentSettings = settingsState.value
        val activePool = currentSettings.savedPools.firstOrNull { it.id == currentSettings.activePoolId }
            ?: currentSettings.savedPools.firstOrNull()
        if (activePool == null) {
            postToast("Add a scruple-pool-v1 endpoint first")
            return
        }
        _requestNotificationPermissionEvents.tryEmit(Unit)
        viewModelScope.launch(ioDispatcher) {
            container.minerRepository.startPoolMining(activePool).fold(
                onSuccess = { cfg ->
                    val name = cfg.poolName.ifBlank { cfg.poolUrl }
                    postToast("Pool mining '$name' started (${cfg.threads} thread${if (cfg.threads == 1) "" else "s"})")
                },
                onFailure = { err ->
                    postToast(err.message ?: "Failed to start pool mining")
                },
            )
        }
    }

    private fun savePoolEditor() {
        val draft = _poolEditor.value
        val validatedUrl = PoolProtocol.validatePoolUrl(draft.url).getOrElse { err ->
            _poolEditor.update { it.copy(error = err.message ?: "Invalid WebSocket pool URL") }
            return
        }
        val customAddr = draft.customPayoutAddress.trim()
        if (customAddr.isNotEmpty()) {
            val net = container.walletRepository.state.value.activeNetwork
            val parsed = runCatching { AddressCodec.parseAddressForNetwork(customAddr, net) }
            if (parsed.isFailure) {
                _poolEditor.update {
                    it.copy(
                        error = parsed.exceptionOrNull()?.message
                            ?: "Invalid ${net.name.lowercase(Locale.US)} payout address",
                    )
                }
                return
            }
        }
        val poolId = draft.editingPoolId ?: UUID.randomUUID().toString()
        val entry = SavedPoolProfile(
            id = poolId,
            name = draft.name.trim().ifEmpty { validatedUrl },
            url = validatedUrl,
            worker = draft.worker.trim().ifEmpty { "android" },
            customPayoutAddress = customAddr,
        )
        viewModelScope.launch(ioDispatcher) {
            val existing = settingsState.value.savedPools.toMutableList()
            val idx = existing.indexOfFirst { it.id == poolId }
            if (idx >= 0) existing[idx] = entry else existing.add(entry)
            container.settingsRepository.savePoolProfiles(existing, poolId, poolMiningSelected = true)
            _poolEditor.value = PoolEditorUiState()
            _visualizerLocal.update { it.copy(poolRest = null, poolRestError = null) }
            refreshPoolVisualizerRest()
            postToast("Saved pool '${entry.name}'")
        }
    }

    private suspend fun refreshVisualizerAnalytics(force: Boolean = false) {
        val rpc = container.nodeManager.activeClient.value ?: return
        val info = container.nodeManager.state.value.chainInfo ?: rpc.getInfo().getOrNull() ?: return
        val tipHeight = info.height
        if (tipHeight <= 0L) return
        if (!force && tipHeight == _visualizerLocal.value.fetchedHeight && _visualizerLocal.value.series.isNotEmpty()) {
            return
        }

        _visualizerLocal.update { it.copy(isRefreshing = true) }
        val resolvedNet = info.network
            .takeIf { it.isNotBlank() }
            ?.let { runCatching { Network.fromRpcName(it) }.getOrNull() }
            ?: container.walletRepository.state.value.activeNetwork
        val targetTime = NetworkParams.forNetwork(resolvedNet).targetBlockTimeSecs.coerceAtLeast(1L)

        val fromHeight = (tipHeight - 60L).coerceAtLeast(0L)
        val headers = runCatching { rpc.getHeaders(fromHeight = fromHeight, count = 62).getOrNull() }
            .getOrNull()
            ?.headers
            .orEmpty()
            .sortedBy { it.height }

        val points = if (headers.isEmpty()) {
            emptyList()
        } else {
            headers.mapIndexed { idx, hdr ->
                val solveSecs = if (idx > 0) {
                    (hdr.timestamp - headers[idx - 1].timestamp).coerceAtLeast(1L)
                } else {
                    targetTime
                }
                val bits = hdr.targetBits.removePrefix("0x").removePrefix("0X").toUIntOrNull(16)?.toInt()
                val work = if (bits != null && bits != 0) {
                    runCatching { PowTarget.workFromBits(bits).toDouble() }.getOrDefault(0.0)
                } else {
                    hdr.work.toDoubleOrNull() ?: 0.0
                }
                val impliedHps = if (work > 0.0) work / targetTime.toDouble() else 0.0
                BlockAnalyticsPointUi(
                    height = hdr.height,
                    timestampSecs = hdr.timestamp,
                    solveTimeSecs = solveSecs,
                    difficultyWork = work,
                    impliedHashrateHps = impliedHps,
                    txCount = hdr.txCount,
                )
            }
        }

        // Sample up to 12 most recent blocks for miner coinbase dominance without overloading RPC.
        val sampleCount = minOf(12L, tipHeight)
        val counts = LinkedHashMap<String, Int>()
        var sampledTotal = 0
        for (offset in 0L until sampleCount) {
            val h = tipHeight - offset
            val blk = runCatching { rpc.getBlockByHeight(h, verbose = true).getOrNull() }.getOrNull() ?: continue
            val minerAddr = blk.txs?.firstOrNull { it.isCoinbase }?.outputs?.firstOrNull()?.address
                ?.takeIf { it.isNotBlank() }
                ?: continue
            counts[minerAddr] = (counts[minerAddr] ?: 0) + 1
            sampledTotal += 1
        }
        val dominance = if (sampledTotal > 0) {
            counts.entries
                .sortedByDescending { it.value }
                .take(5)
                .map { (addr, cnt) ->
                    MinerDominanceUi(
                        address = addr,
                        blockCount = cnt,
                        sharePct = (cnt.toDouble() * 100.0) / sampledTotal.toDouble(),
                    )
                }
        } else {
            emptyList()
        }

        val tipTs = headers.lastOrNull()?.timestamp ?: 0L
        _visualizerLocal.update { cur ->
            cur.copy(
                fetchedHeight = tipHeight,
                tipTimestampSecs = tipTs,
                series = points,
                recentMiners = dominance,
                isRefreshing = false,
            )
        }
    }

    private suspend fun refreshPoolVisualizerRest() {
        val settings = runCatching { container.settingsRepository.getSettings() }
            .getOrElse { settingsState.value }
        val tel = container.minerRepository.telemetry.value
        val activePool = settings.savedPools.firstOrNull { it.id == settings.activePoolId }
            ?: settings.savedPools.firstOrNull()
        val poolUrl = tel.poolUrl.takeIf { tel.targetMode == MinerTargetMode.POOL && it.isNotBlank() }
            ?: activePool?.url?.takeIf { it.isNotBlank() }
            ?: return

        val payoutAddr = activePool?.customPayoutAddress?.trim()?.takeIf { it.isNotEmpty() }
            ?: tel.activePayoutAddress?.address?.trim()?.takeIf { it.isNotEmpty() }
            ?: container.walletRepository.state.value.addresses.firstOrNull { !it.isChange }?.bech32mAddress
        val net = container.walletRepository.state.value.activeNetwork

        val res = poolRestClient.fetchOverview(poolUrl, payoutAddr, net)
        _visualizerLocal.update { cur ->
            res.fold(
                onSuccess = { overview -> cur.copy(poolRest = overview, poolRestError = null) },
                onFailure = { err -> cur.copy(poolRestError = err.message) },
            )
        }
    }

    private fun openSendSheet(prefillRecipient: String?, enableCoinControl: Boolean) {
        val presets = container.walletRepository.state.value.feePresets
        val defaultRate = presets.normal.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
        _walletLocal.update { cur ->
            cur.copy(
                activeSheet = WalletSheetMode.SEND,
                sendRecipient = prefillRecipient ?: cur.sendRecipient,
                sendFeeRateGrPerByte = defaultRate,
                sendCustomFeeText = defaultRate.toString(),
                sendUseCoinControl = enableCoinControl || (cur.sendUseCoinControl && _coinsLocal.value.selectedUtxoKeys.isNotEmpty()),
                sendShowConfirm = false,
                sendPreviewError = null,
            )
        }
        scheduleSendPreview()
    }

    private fun openReceiveSheet() {
        val repo = container.walletRepository.state.value
        val nextUnusedReceive = repo.addresses.firstOrNull { !it.isChange && !it.isUsed }
            ?: repo.addresses.lastOrNull { !it.isChange }
            ?: repo.addresses.firstOrNull()
        _walletLocal.update {
            it.copy(
                activeSheet = WalletSheetMode.RECEIVE,
                receiveSelectedLegacyAddress = nextUnusedReceive?.legacyAddress,
                receiveLabelInput = nextUnusedReceive?.label.orEmpty(),
            )
        }
    }

    private fun scheduleSendPreview() {
        previewJob?.cancel()
        val local = _walletLocal.value
        val recipient = local.sendRecipient.trim()
        val network = container.walletRepository.state.value.activeNetwork
        if (recipient.isEmpty()) {
            _walletLocal.update { it.copy(sendPreview = null, sendPreviewError = null) }
            return
        }
        val parsedRecipient = runCatching { AddressCodec.parseAddressForNetwork(recipient, network) }
        if (parsedRecipient.isFailure) {
            _walletLocal.update {
                it.copy(
                    sendPreview = null,
                    sendPreviewError = parsedRecipient.exceptionOrNull()?.message ?: "Invalid recipient address",
                )
            }
            return
        }
        val amountGrains = if (local.sendMax) {
            null
        } else {
            val rawAmt = local.sendAmount.trim()
            if (rawAmt.isEmpty()) {
                _walletLocal.update { it.copy(sendPreview = null, sendPreviewError = null) }
                return
            }
            runCatching { ScrupleConstants.parseXslToGrains(rawAmt) }.getOrElse { err ->
                _walletLocal.update {
                    it.copy(sendPreview = null, sendPreviewError = err.message ?: "Invalid amount")
                }
                return
            }
        }

        val selectedOutpoints = resolveSelectedOutpoints(local.sendUseCoinControl)
        previewJob = viewModelScope.launch(defaultDispatcher) {
            container.walletRepository.previewSend(
                recipientAddress = recipient,
                amount = amountGrains,
                feeRateGrainsPerByte = local.sendFeeRateGrPerByte,
                selectedOutpoints = selectedOutpoints,
            ).fold(
                onSuccess = { preview ->
                    _walletLocal.update {
                        it.copy(
                            sendPreview = preview.toUi(),
                            sendPreviewError = null,
                        )
                    }
                },
                onFailure = { err ->
                    _walletLocal.update {
                        it.copy(
                            sendPreview = null,
                            sendPreviewError = err.message ?: "Cannot build transaction",
                        )
                    }
                },
            )
        }
    }

    private fun resolveSelectedOutpoints(useCoinControl: Boolean): Set<OutPoint>? {
        if (!useCoinControl) return null
        val keys = _coinsLocal.value.selectedUtxoKeys
        if (keys.isEmpty()) return emptySet()
        return keys.mapNotNull { runCatching { OutPoint.parse(it) }.getOrNull() }.toSet()
    }

    private fun resolveCurrentPartialTx(): PartialTx? {
        parsedPartialTx?.let { return it }
        val raw = _coinsLocal.value.multisig.partialJsonInput.trim()
        if (raw.isEmpty()) {
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(partialError = "Paste or propose a PartialTx JSON first"))
            }
            return null
        }
        return container.walletRepository.decodePartialTxJson(raw).getOrElse { err ->
            _coinsLocal.update {
                it.copy(multisig = it.multisig.copy(partialError = err.message ?: "Invalid PartialTx JSON"))
            }
            null
        }
    }

    private fun applyParsedPartialTx(
        partial: PartialTx,
        encodedJson: String,
        clearMerge: Boolean = false,
    ) {
        parsedPartialTx = partial
        val network = container.walletRepository.state.value.activeNetwork
        val progress = container.walletRepository.multisigSignatureProgress(partial)
            .getOrDefault(emptyList())
            .map { prog ->
                val displayAddr = runCatching {
                    val (ver, hash) = AddressCodec.parseAddress(prog.legacyAddress)
                    AddressCodec.formatBech32m(network, ver, hash)
                }.getOrDefault(prog.legacyAddress)
                SignatureProgressUi(
                    vaultAddress = displayAddr,
                    validSignatures = prog.validSignatures,
                    requiredSignatures = prog.requiredSignatures,
                )
            }
        val totalIn = partial.spentInputs.sumOf { it.utxo.output.amount }
        val totalOut = partial.outputs.sumOf { it.amount }
        val sighashHex = HexCodec.encode(Sighash.computeSighash(partial.unsignedTx(), partial.spentUtxos()))
        val summary = PartialTxSummaryUi(
            txidHex = HexCodec.encode(partial.txid()),
            sighashHex = sighashHex,
            totalInGrains = totalIn,
            totalOutGrains = totalOut,
            feeGrains = (totalIn - totalOut).coerceAtLeast(0L),
            outputs = partial.outputs.mapIndexed { idx, out ->
                PartialTxOutputUi(
                    index = idx,
                    address = AddressCodec.formatBech32m(network, out.addrVersion, out.addrHash),
                    amountGrains = out.amount,
                )
            },
            progress = progress,
            readyToFinalize = progress.isNotEmpty() && progress.all { it.isMet },
        )
        _coinsLocal.update { cur ->
            cur.copy(
                multisig = cur.multisig.copy(
                    partialJsonInput = encodedJson,
                    mergeJsonInput = if (clearMerge) "" else cur.multisig.mergeJsonInput,
                    partialSummary = summary,
                    partialError = null,
                    isBusy = false,
                ),
            )
        }
    }

    private fun refreshFallbackMiningPayout() {
        viewModelScope.launch(defaultDispatcher) {
            val payout = container.walletRepository.peekUnusedMiningPayoutAddress().getOrNull()
            _fallbackPayout.value = payout
        }
    }

    private fun draftToNodeProfile(draft: NodeProfileDraft): NodeProfile {
        val network = when (draft.network) {
            NodeNetworkBadge.MAINNET -> NetworkType.MAINNET
            NodeNetworkBadge.TESTNET -> NetworkType.TESTNET
            NodeNetworkBadge.DEVNET -> NetworkType.DEVNET
        }
        val existing = draft.id?.let { id ->
            container.nodeManager.state.value.profiles.firstOrNull { it.id == id }
        }
        if (draft.isEmbedded) {
            return NodeProfile(
                id = draft.id ?: UUID.randomUUID().toString(),
                name = draft.name.trim().ifBlank { "On-Phone ${network.displayName}" },
                rpcUrl = "http://127.0.0.1:${network.defaultRpcPort}",
                network = network,
                mode = NodeMode.EMBEDDED,
                authToken = "",
                pollIntervalSecs = existing?.pollIntervalSecs ?: NodeProfile.DEFAULT_POLL_INTERVAL_SECS,
            )
        }
        val url = draft.rpcUrl.trim()
        val parsed = RpcEndpointConfig.parseAndNormalizeUrl(url)
        val isLoopback = RpcEndpointConfig.isLoopbackHost(parsed.host)
        return NodeProfile(
            id = draft.id ?: UUID.randomUUID().toString(),
            name = draft.name.trim().ifBlank { "${network.displayLabel} Node" },
            rpcUrl = url,
            network = network,
            mode = if (isLoopback) NodeMode.LOCALHOST else NodeMode.REMOTE,
            authToken = draft.cookieToken.trim(),
            authUsername = existing?.authUsername ?: RpcEndpointConfig.DEFAULT_COOKIE_USERNAME,
            authMode = existing?.authMode ?: com.scruple.wallet.network.rpc.RpcAuthMode.BASIC_COOKIE,
            pollIntervalSecs = existing?.pollIntervalSecs ?: NodeProfile.DEFAULT_POLL_INTERVAL_SECS,
        )
    }

    private fun postToast(message: String) {
        _snackbarMessages.tryEmit(message)
    }

    // -----------------------------------------------------------------------
    // State Mappers
    // -----------------------------------------------------------------------

    private fun buildWalletUiState(
        repo: WalletRepoState,
        node: NodeConnectionState,
        miner: MinerTelemetry,
        local: WalletLocalState,
        coinsLocal: CoinsLocalState,
    ): WalletUiState {
        val activeWalletData = repo.activeWallet
        val wallets = repo.wallets.map { fileInfo ->
            val isActive = fileInfo.name == repo.activeWalletName
            val recvCount = if (isActive && activeWalletData != null) {
                activeWalletData.keys.count { !it.isChange }
            } else {
                0
            }
            val chgCount = if (isActive && activeWalletData != null) {
                activeWalletData.keys.count { it.isChange }
            } else {
                0
            }
            WalletSummaryUi(
                id = fileInfo.name,
                name = fileInfo.name,
                filePath = fileInfo.file.absolutePath,
                isEncrypted = fileInfo.encrypted,
                isActive = isActive,
                receiveKeyCount = recvCount,
                changeKeyCount = chgCount,
            )
        }
        val activeSummary = if (repo.isUnlocked) wallets.firstOrNull { it.isActive } else null
        val frozenCount = activeWalletData?.frozenOutpoints?.count { op ->
            repo.utxos.any { it.outpoint == op }
        } ?: 0

        val balanceUi = BalanceBreakdownUi(
            spendableGrains = repo.balance.spendable,
            frozenGrains = repo.balance.frozen,
            frozenCount = frozenCount,
            immatureGrains = repo.balance.immature,
            pendingOutgoingGrains = repo.balance.pendingOutgoing,
            utxoCount = repo.balance.utxoCount,
            unconfirmedChangeGrains = repo.balance.unconfirmedChange,
            unconfirmedReceivedGrains = repo.balance.unconfirmedReceived,
            unconfirmedTxCount = repo.balance.unconfirmedTxCount,
        )

        val nodeStatusUi = when (node.status) {
            ConnectionStatus.CONNECTED -> NodeStatusUi.CONNECTED
            ConnectionStatus.SYNCING -> NodeStatusUi.SYNCING
            ConnectionStatus.CONNECTING -> NodeStatusUi.CONNECTING
            ConnectionStatus.DISCONNECTED -> NodeStatusUi.DISCONNECTED
            ConnectionStatus.UNAUTHORIZED, ConnectionStatus.ERROR -> NodeStatusUi.ERROR
        }

        val minerStatusLabel = if (miner.targetMode == MinerTargetMode.POOL) {
            val poolLabel = miner.poolName.ifBlank { "pool" }
            "$poolLabel · ${miner.poolAcceptedShares} shares"
        } else {
            miner.status.name.lowercase(Locale.US).replace('_', ' ')
        }
        val minerBanner = ActiveMinerBannerUi(
            isActive = miner.status.isRunningOrPaused,
            isInitializing = miner.status == com.scruple.wallet.miner.MinerStatus.INITIALIZING_RANDOMX,
            hashrateHps = miner.liveHashrateHps.toLong(),
            blocksFoundSession = miner.blocksAccepted,
            statusText = minerStatusLabel,
        )

        val recentActivity = mapHistoryRows(repo).take(6)

        val selectedUtxos = repo.utxos.filter { it.outpoint.toKeyString() in coinsLocal.selectedUtxoKeys && it.mature }
        val recipientValidation = if (local.sendRecipient.isBlank()) {
            RecipientValidationUi.EMPTY
        } else {
            val parsed = runCatching { AddressCodec.parseAddressWithNetwork(local.sendRecipient) }.getOrNull()
            when {
                parsed == null -> RecipientValidationUi.INVALID
                parsed.network != null && parsed.network != repo.activeNetwork -> RecipientValidationUi.WRONG_NETWORK
                parsed.version == ScrupleConstants.ADDR_VERSION_SQISIGN_L1 -> RecipientValidationUi.VALID_V1_SINGLE_SIG
                parsed.version == ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1 -> RecipientValidationUi.VALID_V2_MULTISIG
                else -> RecipientValidationUi.INVALID
            }
        }

        val sendState = SendFormUiState(
            recipientInput = local.sendRecipient,
            recipientValidation = recipientValidation,
            amountInput = local.sendAmount,
            sendMax = local.sendMax,
            feeRateGrPerByte = local.sendFeeRateGrPerByte,
            customFeeRateText = local.sendCustomFeeText,
            feePresets = FeePresetsUi(
                minGrPerByte = repo.feePresets.min,
                normalGrPerByte = repo.feePresets.normal,
                priorityGrPerByte = repo.feePresets.priority,
                mempoolTxCount = repo.feePresets.mempoolTxs,
            ),
            spendableGrains = repo.balance.spendable,
            useCoinControl = local.sendUseCoinControl,
            selectedCoinCount = selectedUtxos.size,
            selectedCoinsSumGrains = selectedUtxos.sumOf { it.utxo.output.amount },
            preview = local.sendPreview,
            previewError = local.sendPreviewError,
            showConfirmStep = local.sendShowConfirm,
            isBroadcasting = local.sendIsBroadcasting,
            networkLabel = repo.activeNetwork.name,
        )

        val selectedReceive = repo.addresses.firstOrNull {
            it.legacyAddress == local.receiveSelectedLegacyAddress
        } ?: repo.addresses.firstOrNull { !it.isChange && !it.isUsed }
            ?: repo.addresses.lastOrNull { !it.isChange }
            ?: repo.addresses.firstOrNull()

        val recentAddresses = repo.addresses
            .filter { local.receiveShowChange || !it.isChange }
            .sortedByDescending { it.index ?: -1L }
            .take(15)
            .map { info ->
                RecentAddressUi(
                    hdIndex = info.index?.toInt(),
                    isChange = info.isChange,
                    bech32mAddress = info.bech32mAddress,
                    legacyAddress = info.legacyAddress,
                    label = info.label,
                    balanceGrains = info.balanceGrains,
                    isUsed = info.isUsed,
                )
            }

        val receiveState = ReceiveUiState(
            hdIndex = selectedReceive?.index?.toInt(),
            isChange = selectedReceive?.isChange ?: false,
            bech32mAddress = selectedReceive?.bech32mAddress.orEmpty(),
            legacyAddress = selectedReceive?.legacyAddress.orEmpty(),
            preferBech32m = local.receivePreferBech32m,
            labelInput = local.receiveLabelInput,
            showChangeAddresses = local.receiveShowChange,
            recentAddresses = recentAddresses,
            networkLabel = repo.activeNetwork.name,
        )

        return WalletUiState(
            activeWallet = activeSummary,
            wallets = wallets,
            balance = balanceUi,
            showGrainsUnit = local.showGrainsUnit,
            networkLabel = repo.activeNetwork.name,
            nodeStatus = nodeStatusUi,
            chainHeight = node.height.takeIf { it > 0L } ?: repo.chainHeight,
            headerHeight = node.headerHeight,
            activeMiner = minerBanner,
            recentActivity = recentActivity,
            isHistoryScanning = repo.isSyncing,
            activeSheet = local.activeSheet,
            sendState = sendState,
            receiveState = receiveState,
            onboardingState = local.onboarding,
            bannerMessage = local.bannerMessage ?: repo.lastError,
            bannerIsError = local.bannerIsError || (local.bannerMessage == null && repo.lastError != null),
        )
    }

    private fun buildCoinsUiState(
        repo: WalletRepoState,
        local: CoinsLocalState,
    ): CoinsUiState {
        val wallet = repo.activeWallet
        val network = repo.activeNetwork
        val activityRows = mapHistoryRows(repo)

        val addressByHash = repo.addresses.associateBy { it.addrHashHex.lowercase() }
        val utxoCountByHash = HashMap<String, Int>()
        for (u in repo.utxos) {
            val h = HexCodec.encode(u.utxo.output.addrHash).lowercase()
            utxoCountByHash[h] = (utxoCountByHash[h] ?: 0) + 1
        }

        val utxoItems = repo.utxos
            .sortedWith(
                compareByDescending<SpendableUtxo> { it.outpoint.height }
                    .thenByDescending { it.outpoint.txIndex }
                    .thenBy { it.outpoint.outIndex },
            )
            .map { item ->
                val opKey = item.outpoint.toKeyString()
                val hashHex = HexCodec.encode(item.utxo.output.addrHash).lowercase()
                val addrDisplay = addressByHash[hashHex]?.bech32mAddress
                    ?: AddressCodec.formatBech32m(network, item.utxo.output.addrVersion, item.utxo.output.addrHash)
                val addrLegacy = addressByHash[hashHex]?.legacyAddress
                    ?: AddressCodec.formatLegacy(item.utxo.output.addrVersion, item.utxo.output.addrHash)
                val isFrozen = wallet?.frozenOutpoints?.contains(item.outpoint) == true
                val isPending = wallet?.pendingSpent?.contains(item.outpoint) == true
                val confsRemaining = if (item.utxo.isCoinbase && !item.mature) {
                    val matureAt = item.outpoint.height + repo.coinbaseMaturity
                    (matureAt - (repo.chainHeight + 1L)).coerceAtLeast(1L)
                } else {
                    0L
                }
                UtxoItemUi(
                    outpointKey = opKey,
                    height = item.outpoint.height,
                    address = addrDisplay,
                    amountGrains = item.utxo.output.amount,
                    isCoinbase = item.utxo.isCoinbase,
                    isMature = item.mature,
                    confirmationsRemaining = confsRemaining,
                    isFrozen = isFrozen,
                    isPendingSpent = isPending,
                    isSelected = opKey in local.selectedUtxoKeys,
                    label = wallet?.getLabel(opKey)
                        ?: wallet?.getLabel(addrLegacy)
                        ?: wallet?.getLabel(addrDisplay),
                )
            }

        val addressItems = repo.addresses.map { info ->
            AddressItemUi(
                hdIndex = info.index?.toInt(),
                isChange = info.isChange,
                address = info.bech32mAddress,
                pubkeyHex = info.pubkeyHex,
                label = info.label,
                balanceGrains = info.balanceGrains,
                utxoCount = utxoCountByHash[info.addrHashHex.lowercase()] ?: 0,
                isUsed = info.isUsed,
            )
        }

        return CoinsUiState(
            walletOpen = repo.isUnlocked,
            activeSegment = local.activeSegment,
            activityQuery = local.activityQuery,
            activityFilter = local.activityFilter,
            activityRows = activityRows,
            isHistoryScanning = repo.isSyncing,
            selectedTxDetail = local.selectedTxDetail,
            rbfFeeRateInput = local.rbfFeeRateInput,
            utxos = utxoItems,
            addressQuery = local.addressQuery,
            addressFilter = local.addressFilter,
            addressUnusedOnly = local.addressUnusedOnly,
            addresses = addressItems,
            qrAddressModal = local.qrAddressModal,
            multisig = local.multisig.copy(localCosignerKeys = addressItems),
            editingLabelTargetKey = local.editingLabelTargetKey,
            editingLabelTitle = local.editingLabelTitle,
            editingLabelDraft = local.editingLabelDraft,
            statusBanner = local.statusBanner,
            statusIsError = local.statusIsError,
        )
    }

    private fun buildMinerUiState(
        telemetry: MinerTelemetry,
        appSettings: AppSettings,
        walletState: WalletRepoState,
        nodeState: NodeConnectionState,
        fallbackPayout: PayoutAddress?,
        poolEditor: PoolEditorUiState,
        poolRest: com.scruple.wallet.miner.pool.PoolRestOverview? = null,
    ): MinerUiState {
        val config = appSettings.minerPreferences.toMinerConfig(telemetry.mode)
        val walletActionLabel = if (walletState.wallets.isEmpty()) {
            "Create Wallet"
        } else {
            "Unlock Wallet"
        }
        return MinerUiState.fromTelemetry(
            telemetry = telemetry,
            config = config,
            memoryAssessment = memoryAssessment,
            walletReady = walletState.isUnlocked,
            walletActionLabel = walletActionLabel,
            nodeConnected = nodeState.isConnected,
            networkLabel = walletState.activeNetwork.name,
            fallbackPayoutIndex = fallbackPayout?.hdIndex,
            fallbackPayoutAddress = fallbackPayout?.displayAddress,
            selectedTargetMode = if (appSettings.poolMiningSelected) MinerTargetMode.POOL else MinerTargetMode.SOLO,
            savedPools = appSettings.savedPools,
            activePoolId = appSettings.activePoolId,
            poolEditor = poolEditor,
            poolRest = poolRest,
        )
    }

    private fun buildVisualizerUiState(
        nodeState: NodeConnectionState,
        walletState: WalletRepoState,
        telemetry: MinerTelemetry,
        visCache: VisualizerChainCache,
        appSettings: AppSettings,
    ): VisualizerUiState {
        val reportedNet = nodeState.chainInfo?.network
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Network.fromRpcName(it) }.getOrNull() }
            ?: walletState.activeNetwork
        val params = NetworkParams.forNetwork(reportedNet)
        val info = nodeState.chainInfo
        val rest = visCache.poolRest
        val chainHeight = info?.height?.takeIf { it > 0L }
            ?: telemetry.currentHeight.takeIf { it > 0L }
            ?: rest?.height?.takeIf { it > 0L }
            ?: walletState.chainHeight
        val targetBlockTime = params.targetBlockTimeSecs.coerceAtLeast(1L)

        val resolvedBits: Int = run {
            val rpcBits = info?.nextTargetBits?.removePrefix("0x")?.removePrefix("0X")?.toUIntOrNull(16)?.toInt()
            val restBits = rest?.networkTargetBits?.removePrefix("0x")?.removePrefix("0X")?.toUIntOrNull(16)?.toInt()
            rpcBits ?: telemetry.currentTargetBits.takeIf { it != 0 } ?: restBits ?: params.initialTargetBits.toInt()
        }
        val expectedHashes = if (resolvedBits != 0) {
            runCatching { PowTarget.workFromBits(resolvedBits).toDouble() }.getOrDefault(0.0)
        } else {
            0.0
        }
        val genesisExpected = runCatching {
            PowTarget.workFromBits(params.initialTargetBits.toInt()).toDouble()
        }.getOrDefault(1.0).coerceAtLeast(1.0)
        val genesisMultiple = if (expectedHashes > 0.0) expectedHashes / genesisExpected else 1.0

        val series = visCache.series
        val tipWork = series.lastOrNull()?.difficultyWork?.takeIf { it > 0.0 } ?: expectedHashes
        val nextDiffDeltaPct = if (tipWork > 0.0 && expectedHashes > 0.0) {
            ((expectedHashes - tipWork) / tipWork) * 100.0
        } else {
            0.0
        }

        val avgCadenceSecs = if (series.size >= 2) {
            val firstTs = series.first().timestampSecs
            val lastTs = series.last().timestampSecs
            val dt = (lastTs - firstTs).coerceAtLeast(1L).toDouble()
            dt / (series.size - 1).toDouble()
        } else {
            0.0
        }

        val activePool = appSettings.savedPools.firstOrNull { it.id == appSettings.activePoolId }
            ?: appSettings.savedPools.firstOrNull()
        val poolConfigured = activePool != null || (telemetry.targetMode == MinerTargetMode.POOL && telemetry.poolUrl.isNotBlank())
        val effectiveScope = visCache.scopeOverride ?: if (poolConfigured) {
            VisualizerScopeUi.BOTH
        } else {
            VisualizerScopeUi.DEVICE
        }

        val mergedPoolHps = when {
            telemetry.poolConnected && telemetry.poolHashrateHps > 0.0 -> telemetry.poolHashrateHps
            rest != null -> rest.poolHashrateHps
            else -> telemetry.poolHashrateHps
        }.coerceAtLeast(0.0)

        val networkHashrate = when {
            series.isNotEmpty() -> {
                val recent = series.takeLast(12)
                recent.sumOf { it.impliedHashrateHps } / recent.size.toDouble()
            }
            expectedHashes > 0.0 -> expectedHashes / targetBlockTime.toDouble()
            mergedPoolHps > 0.0 -> mergedPoolHps
            else -> 0.0
        }

        val yourHashrate = telemetry.liveHashrateHps.coerceAtLeast(0.0)
        val expectedTimeToBlock = if (yourHashrate > 0.0 && expectedHashes > 0.0) {
            expectedHashes / yourHashrate
        } else {
            0.0
        }
        val poolExpectedTimeToBlock = if (mergedPoolHps > 0.0 && expectedHashes > 0.0) {
            expectedHashes / mergedPoolHps
        } else {
            0.0
        }

        val nowSecs = System.currentTimeMillis() / 1_000L
        val lastBlockAgeSecs = if (visCache.tipTimestampSecs > 0L) {
            (nowSecs - visCache.tipTimestampSecs).coerceAtLeast(0L)
        } else {
            0L
        }

        val maturity = info?.coinbaseMaturity?.takeIf { it > 0L } ?: params.coinbaseMaturity
        val countdowns = if (chainHeight > 0L) {
            walletState.utxos
                .filter { it.utxo.isCoinbase }
                .mapNotNull { u ->
                    val unlockHeight = u.outpoint.height + maturity
                    val remBlocks = (unlockHeight - chainHeight).coerceAtLeast(0L)
                    if (remBlocks <= 0L) {
                        null
                    } else {
                        MaturityCountdownUi(
                            txidHex = HexCodec.encode(u.utxo.txid),
                            amountGrains = u.utxo.output.amount,
                            minedHeight = u.outpoint.height,
                            unlockHeight = unlockHeight,
                            remainingBlocks = remBlocks,
                            estimatedRemainingSecs = remBlocks * targetBlockTime,
                        )
                    }
                }
                .sortedBy { it.remainingBlocks }
        } else {
            emptyList()
        }

        val poolPendingGrains = if (telemetry.poolPendingGrains > 0uL) {
            telemetry.poolPendingGrains.toLong()
        } else {
            rest?.minerAccount?.pendingGrains ?: 0L
        }
        val poolPaidGrains = if (telemetry.poolPaidGrains > 0uL) {
            telemetry.poolPaidGrains.toLong()
        } else {
            rest?.minerAccount?.paidGrains ?: 0L
        }
        val poolAcceptedShares = if (telemetry.poolAcceptedShares > 0uL) {
            telemetry.poolAcceptedShares.toLong()
        } else {
            rest?.minerAccount?.acceptedShares ?: 0L
        }
        val poolRejectedShares = if (telemetry.poolRejectedShares > 0uL) {
            telemetry.poolRejectedShares.toLong()
        } else {
            rest?.minerAccount?.rejectedShares ?: 0L
        }
        val bestDiff = maxOf(
            telemetry.bestDifficultyRoll,
            rest?.minerAccount?.bestDifficulty ?: 0uL,
        )

        val sourceLabel = when {
            nodeState.isConnected && (telemetry.poolConnected || rest != null) -> "Node + Pool"
            nodeState.isConnected -> "Node RPC"
            telemetry.poolConnected -> "Pool Live"
            rest != null -> "Pool REST"
            else -> "Offline"
        }

        return VisualizerUiState(
            isConnectedOrPoolActive = nodeState.isConnected || telemetry.poolConnected || rest != null,
            dataSourceLabel = sourceLabel,
            networkLabel = reportedNet.name,
            scope = effectiveScope,
            savedPools = appSettings.savedPools.map { PoolOptionUi(it.id, it.name) },
            selectedPoolId = activePool?.id,
            poolConfigured = poolConfigured,
            poolConnectedOrRestOk = telemetry.poolConnected || rest != null,
            poolName = telemetry.poolName.ifBlank { rest?.poolName.orEmpty().ifBlank { activePool?.name.orEmpty() } },
            poolFeeBps = if (telemetry.poolFeeBps > 0) telemetry.poolFeeBps else (rest?.feeBps ?: 0),
            poolHashrateHps = mergedPoolHps,
            poolActiveWorkers = rest?.activeWorkers ?: telemetry.poolWorkers,
            poolUniqueMiners = rest?.uniqueMinersConnected ?: 0,
            poolBlocksFound = rest?.blocksFound ?: telemetry.blocksFound.toInt(),
            poolBlocksConfirmed = rest?.blocksConfirmed ?: 0,
            poolRoundShares = rest?.roundShares ?: 0L,
            poolMinPayoutGrains = telemetry.poolMinPayoutGrains.takeIf { it > 0uL }?.toLong()
                ?: (rest?.minPayoutGrains ?: 0L),
            poolTotalPaidGrains = rest?.totalPaidGrains ?: 0L,
            poolPendingGrains = poolPendingGrains,
            poolPaidGrains = poolPaidGrains,
            poolAcceptedShares = poolAcceptedShares,
            poolRejectedShares = poolRejectedShares,
            poolExpectedTimeToBlockSecs = poolExpectedTimeToBlock,
            poolWorkers = (rest?.minerWorkers?.ifEmpty { rest.activeWorkerList }).orEmpty().map { w ->
                PoolWorkerUi(
                    workerName = w.workerName,
                    addressShort = w.addressShort,
                    reportedHps = w.reportedHps,
                    shareDifficulty = w.shareDifficulty,
                    bestDifficulty = w.bestDifficulty,
                )
            },
            chainHeight = chainHeight,
            connectedPeers = info?.connectedPeers ?: 0,
            mempoolLen = info?.mempoolLen ?: 0,
            mempoolBytes = info?.mempoolBytes ?: 0L,
            lastBlockAgeSecs = lastBlockAgeSecs,
            targetBlockTimeSecs = targetBlockTime,
            yourHashrateHps = yourHashrate,
            networkHashrateHps = networkHashrate,
            expectedHashesPerBlock = expectedHashes,
            nextTargetBitsHex = if (resolvedBits != 0) PowTarget.formatTargetBitsHex(resolvedBits) else "",
            genesisDifficultyMultiple = genesisMultiple,
            nextDifficultyDeltaPct = nextDiffDeltaPct,
            expectedTimeToBlockSecs = expectedTimeToBlock,
            avgBlockCadenceSecs = avgCadenceSecs,
            bestDifficultyRoll = bestDiff,
            randomxEpoch = VisualizerUiState.computeRandomxEpoch(chainHeight),
            oddsHorizons = VisualizerUiState.defaultOddsHorizons(yourHashrate, expectedHashes, mergedPoolHps),
            hashrateSeries = series,
            maturityCountdowns = countdowns,
            recentMiners = visCache.recentMiners,
            isRefreshing = visCache.isRefreshing,
        )
    }

    private fun buildNodeUiState(
        node: NodeConnectionState,
        embedded: EmbeddedNodeState,
        appSettings: AppSettings,
        flagSecure: Boolean,
        local: NodeLocalState,
    ): NodeUiState {
        val profilesUi = node.profiles.map { profile ->
            NodeProfileItemUi(
                id = profile.id,
                name = profile.name,
                rpcUrl = profile.rpcUrl,
                network = profile.network.toBadge(),
                hasCookieAuth = profile.hasAuthConfigured || profile.isEmbeddedManaged,
                isHttps = profile.isHttps,
                isLoopback = profile.isLoopback,
                isActive = profile.id == node.activeProfile?.id,
                cookieToken = profile.authToken,
                isEmbedded = profile.isEmbeddedManaged,
            )
        }
        val activeUi = profilesUi.firstOrNull { it.isActive }
        val isEmbeddedNode = node.activeProfile?.isEmbeddedManaged == true
        val isEmbeddedStarting = isEmbeddedNode && embedded.status == EmbeddedNodeStatus.STARTING
        val embeddedStatusLabel = if (!isEmbeddedNode) {
            null
        } else {
            val activeNetName = node.activeProfile?.network?.displayName ?: "Scruple"
            when (embedded.status) {
                EmbeddedNodeStatus.STARTING -> "Starting on-phone $activeNetName node…"
                EmbeddedNodeStatus.RUNNING -> buildString {
                    append("On-Phone Node")
                    if (embedded.pruneBlocks >= 288) {
                        append(" · Pruned (%,d blks)".format(Locale.US, embedded.pruneBlocks))
                    }
                    if (embedded.rpcPort > 0) {
                        append(" · :${embedded.rpcPort}")
                    }
                }
                EmbeddedNodeStatus.ERROR -> embedded.errorMessage ?: "On-phone node error"
                EmbeddedNodeStatus.STOPPED -> "On-Phone Node · Stopped"
            }
        }
        val statusBadge = if (isEmbeddedStarting) {
            NodeConnectionBadge.CONNECTING
        } else {
            when (node.status) {
                ConnectionStatus.CONNECTED -> NodeConnectionBadge.CONNECTED
                ConnectionStatus.SYNCING -> NodeConnectionBadge.SYNCING
                ConnectionStatus.CONNECTING -> NodeConnectionBadge.CONNECTING
                ConnectionStatus.DISCONNECTED -> NodeConnectionBadge.DISCONNECTED
                ConnectionStatus.UNAUTHORIZED, ConnectionStatus.ERROR -> NodeConnectionBadge.ERROR
            }
        }

        val info = node.chainInfo
        val resolvedNetwork = info?.network
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Network.fromRpcName(it) }.getOrNull() }
            ?: node.activeProfile?.network?.let { runCatching { Network.fromRpcName(it.rpcName) }.getOrNull() }
            ?: Network.MAINNET
        val params = NetworkParams.forNetwork(resolvedNetwork)
        val epoch0SeedHex = HexCodec.encode(params.genesisRandomXSeed())
        val genesisHashHex = info?.genesisHash?.ifBlank { params.genesisHashHex() } ?: params.genesisHashHex()

        val themeOption = when (appSettings.themeMode) {
            ThemeMode.DARK -> ThemeOption.DARK
            ThemeMode.LIGHT -> ThemeOption.LIGHT
            ThemeMode.SYSTEM -> ThemeOption.SYSTEM
        }

        return NodeUiState(
            profiles = profilesUi,
            activeProfile = activeUi,
            connectionStatus = statusBadge,
            latencyMs = node.latencyMs,
            isSyncingNow = local.isSyncingNow,
            errorMessage = if (isEmbeddedStarting) null else (node.errorMessage ?: node.networkMismatchWarning),
            chainHeight = info?.height ?: 0L,
            headerHeight = info?.headerHeight ?: 0L,
            tipHashHex = info?.tipHash.orEmpty(),
            genesisHashHex = genesisHashHex,
            epoch0SeedHex = epoch0SeedHex,
            nextTargetBitsHex = info?.nextTargetBits ?: "0x00000000",
            prunedBelowHeight = info?.prunedBelowHeight ?: 0L,
            txIndexEnabled = info?.txindex ?: false,
            utxoCount = info?.utxoCount ?: 0,
            mempoolCount = node.mempool?.count ?: info?.mempoolLen ?: 0,
            mempoolBytes = node.mempool?.bytes ?: info?.mempoolBytes ?: 0L,
            feeTiers = NodeFeeTiersUi(
                minGrPerByte = node.feeTiers.minGrPerByte,
                normalGrPerByte = node.feeTiers.normalGrPerByte,
                priorityGrPerByte = node.feeTiers.priorityGrPerByte,
                mempoolTxCount = node.feeTiers.mempoolTxCount,
            ),
            recentBlocks = node.recentBlocks.map { hdr ->
                NodeBlockItemUi(
                    height = hdr.height,
                    hashHex = hdr.hash,
                    txCount = hdr.txCount,
                    sizeBytes = hdr.bytes,
                    timestampEpochSecs = hdr.timestamp,
                )
            },
            mempoolTxs = node.mempool?.txs.orEmpty().map { tx ->
                NodeMempoolTxItemUi(
                    txidHex = tx.txid,
                    inputCount = tx.inputs,
                    outputCount = tx.outputs,
                    sizeBytes = tx.bytes,
                    feeGrains = tx.fee,
                    feePerByte = tx.feePerByte,
                )
            },
            activePeers = node.peers.map { p ->
                NodePeerItemUi(
                    address = p.advertisedAddr ?: p.addr,
                    isOutbound = p.isOutbound,
                    bestHeight = p.bestHeight,
                    rttMs = p.rttMs,
                    connectedSecs = p.connectedSecs,
                    misbehaviorScore = p.misbehaviorScore,
                )
            },
            knownPeers = info?.peers.orEmpty(),
            bannedIps = node.banList.map { b ->
                NodeBanItemUi(
                    ip = b.ip,
                    score = b.score,
                    remainingSecs = b.remainingSecs,
                    reason = b.reason,
                )
            },
            selectedTab = local.selectedTab,
            themeOption = themeOption,
            screenCaptureProtectionEnabled = flagSecure,
            isTestingConnection = local.isTestingConnection,
            testConnectionResult = local.testConnectionResult,
            isEmbeddedNode = isEmbeddedNode,
            embeddedNodeStatus = embeddedStatusLabel,
            isEmbeddedStarting = isEmbeddedStarting,
        )
    }

    private fun mapHistoryRows(repo: WalletRepoState): List<WalletActivityRowUi> {
        val wallet = repo.activeWallet
        val network = repo.activeNetwork
        val seenTxids = HashSet<String>()
        val rows = ArrayList<WalletActivityRowUi>(repo.history.size + (wallet?.txHistory?.size ?: 0))

        for (entry in repo.history) {
            seenTxids.add(entry.txid.lowercase())
            val kind = entry.direction.toHistoryKind()
            val counterpartyHash = entry.externalOutputs.firstOrNull()?.addrHash
                ?: entry.walletOutputs.firstOrNull()?.addrHash
                ?: ""
            val counterpartyAddr = counterpartyHash.takeIf { it.length == 64 }?.let { hex ->
                runCatching {
                    AddressCodec.formatBech32m(
                        network,
                        ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
                        HexCodec.decodeStrict(hex),
                    )
                }.getOrDefault(hex)
            } ?: ""
            val label = wallet?.getLabel(entry.txid)
                ?: entry.walletOutputs.firstOrNull()?.let { out ->
                    wallet?.getLabel("xsl1:${out.addrHash.lowercase()}")
                }
            rows.add(
                WalletActivityRowUi(
                    txidHex = entry.txid,
                    kind = kind,
                    netAmountGrains = entry.amount,
                    feeGrains = entry.fee,
                    timestampLabel = formatTimestamp(entry.timestamp),
                    confirmed = entry.blockHeight != null && entry.confirmations > 0L,
                    blockHeight = entry.blockHeight,
                    confirmations = entry.confirmations,
                    counterparty = counterpartyAddr,
                    label = label,
                ),
            )
        }

        // Merge local pending / fallback tx_history entries not yet returned by RPC
        if (wallet != null) {
            for (localEntry in wallet.txHistory.asReversed()) {
                val txidLower = localEntry.txidHex.lowercase()
                if (txidLower in seenTxids) continue
                val statusNote = wallet.txStatuses[localEntry.txidHex] ?: wallet.txStatuses[txidLower]
                if (statusNote?.startsWith("replaced:", ignoreCase = true) == true) continue
                seenTxids.add(txidLower)
                val kind = localEntry.direction.name.toHistoryKind()
                val signedAmount = when (kind) {
                    WalletHistoryKind.MINED, WalletHistoryKind.RECEIVED -> localEntry.amount
                    WalletHistoryKind.SENT -> -(localEntry.amount + localEntry.fee)
                    WalletHistoryKind.SELF_TRANSFER -> -localEntry.fee
                }
                rows.add(
                    WalletActivityRowUi(
                        txidHex = localEntry.txidHex,
                        kind = kind,
                        netAmountGrains = signedAmount,
                        feeGrains = localEntry.fee,
                        timestampLabel = formatTimestamp(localEntry.timestamp),
                        confirmed = localEntry.confirmed,
                        blockHeight = null,
                        confirmations = if (localEntry.confirmed) 1L else 0L,
                        counterparty = localEntry.recipientAddress,
                        label = wallet.getLabel(localEntry.txidHex) ?: statusNote,
                    ),
                )
            }
        }
        val (unconfirmedRows, confirmedRows) = rows.partition { !it.confirmed }
        return unconfirmedRows + confirmedRows
    }

    private fun buildTxDetailUi(repo: WalletRepoState, txidHex: String): TxDetailUi? {
        val rpcEntry: AddressHistoryEntryDto? = repo.history.firstOrNull {
            it.txid.equals(txidHex, ignoreCase = true)
        }
        val wallet = repo.activeWallet
        if (rpcEntry != null) {
            val kind = rpcEntry.direction.toHistoryKind()
            val bytes = rpcEntry.rawHex.length / 2
            val confirmed = rpcEntry.blockHeight != null && rpcEntry.confirmations > 0L
            val currentRate = if (bytes > 0) {
                ((rpcEntry.fee + bytes - 1) / bytes).coerceAtLeast(1L)
            } else {
                1L
            }
            val canBump = !confirmed && (kind == WalletHistoryKind.SENT || kind == WalletHistoryKind.SELF_TRANSFER)
            return TxDetailUi(
                txidHex = rpcEntry.txid,
                wtxidHex = "",
                kind = kind,
                amountGrains = kotlin.math.abs(rpcEntry.amount),
                netAmountGrains = rpcEntry.amount,
                feeGrains = rpcEntry.fee,
                bytes = bytes,
                confirmed = confirmed,
                blockHeight = rpcEntry.blockHeight,
                confirmations = rpcEntry.confirmations,
                timestampLabel = formatTimestamp(rpcEntry.timestamp),
                isCoinbase = rpcEntry.coinbase,
                walletInputs = rpcEntry.walletInputs.map { inp ->
                    TxIoItemUi(
                        idLabel = inp.outpoint.key,
                        addressOrHash = inp.addrHash,
                        amountGrains = inp.amount,
                    )
                },
                walletOutputs = rpcEntry.walletOutputs.map { out ->
                    TxIoItemUi(
                        idLabel = "#${out.outIndex}",
                        addressOrHash = out.addrHash,
                        amountGrains = out.amount,
                    )
                },
                externalOutputs = rpcEntry.externalOutputs.map { out ->
                    TxIoItemUi(
                        idLabel = "#${out.outIndex}",
                        addressOrHash = out.addrHash,
                        amountGrains = out.amount,
                    )
                },
                rawHex = rpcEntry.rawHex,
                canBumpFee = canBump,
                currentFeeRateGrPerByte = currentRate,
                suggestedBumpFeeRateGrPerByte = (currentRate + 1L).coerceAtLeast(repo.feePresets.normal),
            )
        }

        val localEntry = wallet?.txHistory?.firstOrNull {
            it.txidHex.equals(txidHex, ignoreCase = true)
        } ?: return null
        val rawHex = wallet.pendingTxRaw[localEntry.txidHex] ?: ""
        val bytes = rawHex.length / 2
        val kind = localEntry.direction.name.toHistoryKind()
        val currentRate = if (bytes > 0) ((localEntry.fee + bytes - 1) / bytes).coerceAtLeast(1L) else 1L
        return TxDetailUi(
            txidHex = localEntry.txidHex,
            kind = kind,
            amountGrains = localEntry.amount,
            netAmountGrains = if (kind == WalletHistoryKind.SENT) -(localEntry.amount + localEntry.fee) else localEntry.amount,
            feeGrains = localEntry.fee,
            bytes = bytes,
            confirmed = localEntry.confirmed,
            timestampLabel = formatTimestamp(localEntry.timestamp),
            isCoinbase = kind == WalletHistoryKind.MINED,
            walletInputs = localEntry.spentOutpoints.map { op ->
                TxIoItemUi(idLabel = op.toKeyString(), addressOrHash = "", amountGrains = 0L)
            },
            externalOutputs = listOf(
                TxIoItemUi(idLabel = "#0", addressOrHash = localEntry.recipientAddress, amountGrains = localEntry.amount),
            ),
            rawHex = rawHex,
            canBumpFee = !localEntry.confirmed && kind == WalletHistoryKind.SENT,
            currentFeeRateGrPerByte = currentRate,
            suggestedBumpFeeRateGrPerByte = (currentRate + 1L).coerceAtLeast(repo.feePresets.normal),
        )
    }

    private fun evaluateByoeStatus(source: ByoeSourceUi, input: String, mixOsRng: Boolean): ByoeStatusUi {
        val status = ByoeEntropy.evaluateStatus(source.toCore(), input, mixOsRng)
        return ByoeStatusUi(
            valid = status.valid,
            bits = status.bits,
            ready = status.ready,
            message = status.message,
        )
    }

    private fun parsePubkeyLines(raw: String): List<String> = raw
        .lineSequence()
        .map { it.substringBefore('#').trim() }
        .filter { it.isNotEmpty() }
        .toList()

    private fun formatTimestamp(epochSecs: Long?): String {
        if (epochSecs == null || epochSecs <= 0L) return "Mempool"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return fmt.format(Date(epochSecs * 1_000L))
    }

    private data class WalletLocalState(
        val showGrainsUnit: Boolean = false,
        val activeSheet: WalletSheetMode = WalletSheetMode.NONE,
        val sendRecipient: String = "",
        val sendAmount: String = "",
        val sendMax: Boolean = false,
        val sendFeeRateGrPerByte: Long = ScrupleConstants.MIN_RELAY_FEE_PER_BYTE,
        val sendCustomFeeText: String = "1",
        val sendUseCoinControl: Boolean = false,
        val sendPreview: TxPreviewUi? = null,
        val sendPreviewError: String? = null,
        val sendShowConfirm: Boolean = false,
        val sendIsBroadcasting: Boolean = false,
        val receivePreferBech32m: Boolean = true,
        val receiveSelectedLegacyAddress: String? = null,
        val receiveLabelInput: String = "",
        val receiveShowChange: Boolean = false,
        val onboarding: WalletOnboardingUiState = WalletOnboardingUiState(),
        val bannerMessage: String? = null,
        val bannerIsError: Boolean = false,
    )

    private data class CoinsLocalState(
        val activeSegment: CoinsSegment = CoinsSegment.ACTIVITY,
        val activityQuery: String = "",
        val activityFilter: ActivityFilterUi = ActivityFilterUi.ALL,
        val selectedTxDetail: TxDetailUi? = null,
        val rbfFeeRateInput: String = "2",
        val selectedUtxoKeys: Set<String> = emptySet(),
        val addressQuery: String = "",
        val addressFilter: AddressFilterUi = AddressFilterUi.ALL,
        val addressUnusedOnly: Boolean = false,
        val qrAddressModal: String? = null,
        val multisig: MultisigUiState = MultisigUiState(),
        val editingLabelTargetKey: String? = null,
        val editingLabelTitle: String = "",
        val editingLabelDraft: String = "",
        val statusBanner: String? = null,
        val statusIsError: Boolean = false,
    )

    private data class NodeSyncSignal(
        val isConnected: Boolean,
        val height: Long,
        val activeProfileId: String?,
        val effectiveNetwork: String?,
    )

    private data class NodeLocalState(
        val selectedTab: NodeSubTab = NodeSubTab.BLOCKS,
        val isSyncingNow: Boolean = false,
        val isTestingConnection: Boolean = false,
        val testConnectionResult: String? = null,
    )

    private data class VisualizerChainCache(
        val fetchedHeight: Long = -1L,
        val tipTimestampSecs: Long = 0L,
        val series: List<BlockAnalyticsPointUi> = emptyList(),
        val recentMiners: List<MinerDominanceUi> = emptyList(),
        val isRefreshing: Boolean = false,
        val scopeOverride: VisualizerScopeUi? = null,
        val poolRest: PoolRestOverview? = null,
        val poolRestError: String? = null,
    )

    class Factory(
        private val container: AppContainer,
        private val memoryAssessment: MemoryGuard.MemoryAssessment? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MainViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return MainViewModel(
                container = container,
                memoryAssessment = memoryAssessment,
            ) as T
        }
    }

    companion object {
        private val SENSITIVE_SHEETS = setOf(
            WalletSheetMode.CREATE,
            WalletSheetMode.BACKUP,
            WalletSheetMode.RECOVER,
            WalletSheetMode.UNLOCK,
            WalletSheetMode.ENCRYPT,
        )

        private fun ByoeSourceUi.toCore(): EntropySource = when (this) {
            ByoeSourceUi.OS_RANDOM -> EntropySource.OS_RANDOM
            ByoeSourceUi.DICE_ROLLS -> EntropySource.DICE_ROLLS
            ByoeSourceUi.COIN_FLIPS -> EntropySource.COIN_FLIPS
            ByoeSourceUi.RAW_HEX -> EntropySource.RAW_HEX
            ByoeSourceUi.FREEFORM_TEXT -> EntropySource.FREEFORM_TEXT
        }

        private fun NetworkType.toBadge(): NodeNetworkBadge = when (this) {
            NetworkType.MAINNET -> NodeNetworkBadge.MAINNET
            NetworkType.TESTNET -> NodeNetworkBadge.TESTNET
            NetworkType.DEVNET -> NodeNetworkBadge.DEVNET
        }

        private fun NodeNetworkBadge.toNetworkType(): NetworkType = when (this) {
            NodeNetworkBadge.MAINNET -> NetworkType.MAINNET
            NodeNetworkBadge.TESTNET -> NetworkType.TESTNET
            NodeNetworkBadge.DEVNET -> NetworkType.DEVNET
        }

        private fun NetworkType.toCoreNetwork(): Network = when (this) {
            NetworkType.MAINNET -> Network.MAINNET
            NetworkType.TESTNET -> Network.TESTNET
            NetworkType.DEVNET -> Network.DEVNET
        }

        private fun NetworkType.toDisplayName(): String = when (this) {
            NetworkType.MAINNET -> "Mainnet"
            NetworkType.TESTNET -> "Testnet"
            NetworkType.DEVNET -> "Devnet"
        }

        private fun String.toHistoryKind(): WalletHistoryKind = when (trim().lowercase(Locale.US)) {
            "mined" -> WalletHistoryKind.MINED
            "received" -> WalletHistoryKind.RECEIVED
            "sent" -> WalletHistoryKind.SENT
            else -> WalletHistoryKind.SELF_TRANSFER
        }

        private fun TxBuildPreview.toUi(): TxPreviewUi = TxPreviewUi(
            sendAmountGrains = sendAmount,
            exactBytes = exactBytes,
            feeGrains = fee,
            effectiveFeeRate = effectiveFeeRate,
            changeGrains = changeAmount,
            changeAbsorbedAsFeeGrains = changeAbsorbedAsFee,
            inputCount = inputCount,
            outputCount = outputCount,
        )
    }
}
