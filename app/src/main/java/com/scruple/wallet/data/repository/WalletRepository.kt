package com.scruple.wallet.data.repository

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.AddressInfo
import com.scruple.wallet.core.model.BalanceBreakdown
import com.scruple.wallet.core.model.FeeRatePresets
import com.scruple.wallet.core.model.KeyRecord
import com.scruple.wallet.core.model.MultisigConfig
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.PartialTx
import com.scruple.wallet.core.model.RescanSummary
import com.scruple.wallet.core.model.SpendableUtxo
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxBuildPreview
import com.scruple.wallet.core.model.TxBump
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.model.UnconfirmedTxInfo
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.model.WalletData
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.NetworkParams
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.core.tx.CoinSelector
import com.scruple.wallet.core.tx.FeeEstimator
import com.scruple.wallet.core.tx.MultisigBuilder
import com.scruple.wallet.core.tx.MultisigSignatureProgress
import com.scruple.wallet.core.tx.RbfBuilder
import com.scruple.wallet.core.tx.WalletManager
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.data.store.FileWalletStore
import com.scruple.wallet.data.store.UnlockedWalletSession
import com.scruple.wallet.data.store.WalletFileInfo
import com.scruple.wallet.data.store.WalletStore
import com.scruple.wallet.miner.PayoutAddress
import com.scruple.wallet.network.dto.AddressHistoryEntryDto
import com.scruple.wallet.network.dto.BumpTxResultDto
import com.scruple.wallet.network.dto.DoubleSpendProofDto
import com.scruple.wallet.network.dto.HistoryInputDto
import com.scruple.wallet.network.dto.HistoryOutputDto
import com.scruple.wallet.network.dto.MempoolSummaryDto
import com.scruple.wallet.network.dto.OutPointDto
import com.scruple.wallet.network.dto.OutputDto
import com.scruple.wallet.network.dto.SpendableUtxoDto
import com.scruple.wallet.network.dto.SubmitTxResultDto
import com.scruple.wallet.network.dto.TxDetailDto
import com.scruple.wallet.network.dto.UtxoDto
import com.scruple.wallet.network.node.FeeRateTiers
import com.scruple.wallet.network.node.NodeManager
import com.scruple.wallet.network.rpc.ScrupleRpcApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Snapshot of active wallet session, balance breakdown, synced UTXOs, history, addresses,
 * live mempool fee presets, and double-spend alerts exposed by [WalletRepository].
 */
data class WalletRepoState(
    val wallets: List<WalletFileInfo> = emptyList(),
    val activeWalletName: String? = null,
    val isLocked: Boolean = true,
    val isEncrypted: Boolean = false,
    val activeWallet: WalletData? = null,
    val activeNetwork: Network = Network.MAINNET,
    val chainHeight: Long = 0L,
    val coinbaseMaturity: Long = NetworkParams.Mainnet.coinbaseMaturity,
    val utxos: List<SpendableUtxo> = emptyList(),
    val balance: BalanceBreakdown = BalanceBreakdown(),
    val history: List<AddressHistoryEntryDto> = emptyList(),
    val addresses: List<AddressInfo> = emptyList(),
    val feePresets: FeeRatePresets = FeeRatePresets(),
    val dsProofs: List<DoubleSpendProofDto> = emptyList(),
    val isSyncing: Boolean = false,
    val lastSyncedEpochMs: Long? = null,
    val lastError: String? = null,
) {
    val hasWallets: Boolean get() = wallets.isNotEmpty()
    val isUnlocked: Boolean get() = !isLocked && activeWallet != null
}

/** Result returned when creating a brand-new HD wallet (includes the one-time 24-word mnemonic). */
data class CreatedWalletResult(
    val info: WalletFileInfo,
    val wallet: WalletData,
    val mnemonic: String,
)

/** Result returned after signing and broadcasting a standard or coin-control transaction. */
data class SendTxResult(
    val tx: Transaction,
    val preview: TxBuildPreview,
    val rpcResult: SubmitTxResultDto,
)

/** Result returned after building and broadcasting an Ownership-Proven FSS-RBF fee bump. */
data class BumpFeeResult(
    val bump: TxBump,
    val preview: TxBuildPreview,
    val rpcResult: BumpTxResultDto,
)

/**
 * Coordinates desktop-compatible multi-wallet storage ([WalletStore]), pure-Kotlin protocol
 * operations (`core/tx/`), persisted settings ([SettingsRepository]), and live node RPC sync
 * ([NodeManager] / [ScrupleRpcApi]).
 */
class WalletRepository(
    private val walletStore: WalletStore,
    private val nodeManager: NodeManager,
    private val settingsRepository: SettingsRepository,
    private val sqisignBackend: SqisignBackend = NativeSqisignBackend,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()

    @Volatile
    private var unlockedSession: UnlockedWalletSession? = null

    @Volatile
    private var lastObservedNodeNetwork: Network? = nodeReportedNetworkOrNull()

    @Volatile
    private var explicitNetworkOverride: Network? = null

    @Volatile
    private var hasInitialized: Boolean = false

    @Volatile
    private var explicitlyLockedByUser: Boolean = false

    private val _state: MutableStateFlow<WalletRepoState> = run {
        val initialNetwork = lastObservedNodeNetwork ?: Network.MAINNET
        MutableStateFlow(
            WalletRepoState(
                activeNetwork = initialNetwork,
                coinbaseMaturity = resolveCoinbaseMaturity(initialNetwork),
            ),
        )
    }
    val state: StateFlow<WalletRepoState> = _state.asStateFlow()

    /** Lowercase 64-hex address hashes known to have been seen on-chain or holding live UTXOs. */
    private val knownUsedHashes = LinkedHashSet<String>()

    /** Bounded cache of decoded mempool transactions for fallback `get_tx` scanning. */
    private val mempoolTxCache = LinkedHashMap<String, TxDetailDto>()

    // -----------------------------------------------------------------------
    // Lifecycle & Multi-Wallet Management
    // -----------------------------------------------------------------------

    /**
     * Load available wallets from disk and restore the previously active wallet from settings
     * (auto-opening if unencrypted, or marking locked if passphrase-protected).
     */
    suspend fun initialize(): WalletRepoState = mutex.withLock {
        val wallets = walletStore.listWallets()
        val savedName = settingsRepository.getSettings().activeWalletFilename
        val target = wallets.firstOrNull { it.name == savedName } ?: wallets.firstOrNull()
        val network = resolveActiveNetwork()
        val maturity = resolveCoinbaseMaturity(network)
        hasInitialized = true
        explicitlyLockedByUser = false

        if (target == null) {
            clearSessionLocked()
            _state.value = WalletRepoState(
                wallets = wallets,
                activeNetwork = network,
                coinbaseMaturity = maturity,
                feePresets = nodeManager.state.value.feeTiers.toCore(),
                dsProofs = nodeManager.state.value.dsProofs,
            )
            return@withLock _state.value
        }

        if (!target.encrypted) {
            val opened = runCatching { walletStore.openWallet(target.name, passphrase = null) }
            val session = opened.getOrNull()
            if (session != null) {
                replaceSessionLocked(session)
                settingsRepository.setActiveWalletFilename(session.name)
                knownUsedHashes.clear()
                _state.value = buildUnlockedStateLocked(
                    wallets = wallets,
                    session = session,
                    utxos = emptyList(),
                    history = emptyList(),
                    lastError = null,
                )
                return@withLock _state.value
            }
        }

        // Wallet is encrypted (or failed unencrypted auto-open): wait for user passphrase.
        clearSessionLocked()
        _state.value = WalletRepoState(
            wallets = wallets,
            activeWalletName = target.name,
            isLocked = true,
            isEncrypted = target.encrypted,
            activeWallet = null,
            activeNetwork = network,
            coinbaseMaturity = maturity,
            feePresets = nodeManager.state.value.feeTiers.toCore(),
            dsProofs = nodeManager.state.value.dsProofs,
        )
        _state.value
    }

    /**
     * Ensures local wallet state has been loaded at least once if it has not been initialized yet
     * and the user has not explicitly locked the wallet (prevents startup races with mining).
     */
    suspend fun ensureInitialized(): WalletRepoState {
        if (hasInitialized || explicitlyLockedByUser || _state.value.isUnlocked) {
            return _state.value
        }
        return initialize()
    }

    /** Reload wallet file list from storage without altering the unlocked session. */
    suspend fun refreshWalletList(): List<WalletFileInfo> = mutex.withLock {
        val wallets = walletStore.listWallets()
        _state.update { it.copy(wallets = wallets) }
        wallets
    }

    /**
     * Immediately apply a network switch (`MAINNET` / `TESTNET` / `DEVNET`) even while offline:
     * updates [WalletRepoState.activeNetwork] and `coinbaseMaturity`, re-encodes all wallet
     * [AddressInfo] Bech32m strings (`xsl1...` / `txsl1...` / `dxsl1...`), and when
     * [clearChainData] is `true` and the network actually changed, clears stale chain UTXOs,
     * history, double-spend proofs, and fee presets so funds from the prior chain never leak.
     */
    suspend fun onNetworkChanged(
        network: Network,
        clearChainData: Boolean = true,
    ): WalletRepoState = mutex.withLock {
        lastObservedNodeNetwork = nodeReportedNetworkOrNull()
        explicitNetworkOverride = network
        val cur = _state.value
        val networkChanged = cur.activeNetwork != network
        val shouldClear = clearChainData && networkChanged
        val maturity = NetworkParams.forNetwork(network).coinbaseMaturity

        if (shouldClear) {
            knownUsedHashes.clear()
            mempoolTxCache.clear()
        }

        val nextUtxos = if (shouldClear) emptyList() else cur.utxos
        val baseHistory = if (shouldClear) emptyList() else cur.history
        val nextDsProofs = if (shouldClear) emptyList() else cur.dsProofs
        val nextFeePresets = if (shouldClear) FeeRatePresets() else cur.feePresets
        val nextHeight = if (shouldClear) 0L else cur.chainHeight
        val nextSyncedAt = if (shouldClear) null else cur.lastSyncedEpochMs

        val wallet = unlockedSession?.wallet
        val utxoMap = nextUtxos.associate { it.outpoint to it.utxo }
        val nextHistory = if (wallet != null && !shouldClear) {
            mergeLocalPendingIntoHistory(wallet, utxoMap, baseHistory)
        } else {
            baseHistory
        }
        val unconfirmedTxs = extractUnconfirmedTxs(nextHistory)
        val nextBalance = if (wallet != null) {
            WalletManager.availableBalance(
                wallet = wallet,
                utxos = utxoMap,
                currentHeight = nextHeight,
                coinbaseMaturity = maturity,
                unconfirmedTxs = unconfirmedTxs,
            )
        } else {
            BalanceBreakdown()
        }
        val nextAddresses = if (wallet != null) {
            buildAddressInfoList(
                wallet = wallet,
                network = network,
                utxos = nextUtxos,
                usedHashes = knownUsedHashes,
            )
        } else {
            emptyList()
        }

        val updated = cur.copy(
            activeNetwork = network,
            chainHeight = nextHeight,
            coinbaseMaturity = maturity,
            utxos = nextUtxos,
            balance = nextBalance,
            history = nextHistory,
            addresses = nextAddresses,
            feePresets = nextFeePresets,
            dsProofs = nextDsProofs,
            lastSyncedEpochMs = nextSyncedAt,
            lastError = if (shouldClear) null else cur.lastError,
        )
        _state.value = updated
        updated
    }

    /** Create a new 24-word HD wallet (supporting optional 32-byte BYOE entropy and Argon2id passphrase). */
    suspend fun createWallet(
        name: String,
        entropy32: ByteArray? = null,
        passphrase: String? = null,
    ): Result<CreatedWalletResult> = mutex.withLock {
        runCatchingCancelSafe {
            val (wallet, mnemonic, info) = walletStore.createWallet(name, entropy32, passphrase)
            val session = UnlockedWalletSession(
                name = info.name,
                file = info.file,
                encrypted = info.encrypted,
                wallet = wallet,
                passphraseChars = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray(),
            )
            replaceSessionLocked(session)
            hasInitialized = true
            explicitlyLockedByUser = false
            settingsRepository.setActiveWalletFilename(info.name)
            knownUsedHashes.clear()
            val wallets = walletStore.listWallets()
            _state.value = buildUnlockedStateLocked(
                wallets = wallets,
                session = session,
                utxos = emptyList(),
                history = emptyList(),
                lastError = null,
            )
            CreatedWalletResult(info = info, wallet = wallet, mnemonic = mnemonic)
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to create wallet") }
        }
    }

    /** Recover a deterministic HD wallet from a BIP-39 mnemonic phrase. */
    suspend fun recoverFromMnemonic(
        name: String,
        mnemonic: String,
        passphrase: String? = null,
        gapLimit: Int = ScrupleConstants.DEFAULT_GAP_LIMIT,
    ): Result<WalletFileInfo> = mutex.withLock {
        runCatchingCancelSafe {
            val (wallet, info) = walletStore.importWalletFromMnemonic(name, mnemonic, passphrase, gapLimit)
            val session = UnlockedWalletSession(
                name = info.name,
                file = info.file,
                encrypted = info.encrypted,
                wallet = wallet,
                passphraseChars = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray(),
            )
            replaceSessionLocked(session)
            hasInitialized = true
            explicitlyLockedByUser = false
            settingsRepository.setActiveWalletFilename(info.name)
            knownUsedHashes.clear()
            val wallets = walletStore.listWallets()
            _state.value = buildUnlockedStateLocked(
                wallets = wallets,
                session = session,
                utxos = emptyList(),
                history = emptyList(),
                lastError = null,
            )
            info
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to recover wallet") }
        }
    }

    /** Import an existing desktop `wallet.json` (encrypted v1 envelope or plaintext). */
    suspend fun importDesktopWalletJson(
        name: String,
        rawJson: String,
        passphrase: String? = null,
    ): Result<WalletFileInfo> = mutex.withLock {
        runCatchingCancelSafe {
            val (wallet, info) = walletStore.importDesktopWalletJson(name, rawJson, passphrase)
            val session = UnlockedWalletSession(
                name = info.name,
                file = info.file,
                encrypted = info.encrypted,
                wallet = wallet,
                passphraseChars = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray(),
            )
            replaceSessionLocked(session)
            hasInitialized = true
            explicitlyLockedByUser = false
            settingsRepository.setActiveWalletFilename(info.name)
            knownUsedHashes.clear()
            val wallets = walletStore.listWallets()
            _state.value = buildUnlockedStateLocked(
                wallets = wallets,
                session = session,
                utxos = emptyList(),
                history = emptyList(),
                lastError = null,
            )
            info
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to import wallet JSON") }
        }
    }

    /** Export raw desktop-compatible JSON for [name] (defaults to the active wallet). */
    suspend fun exportWalletJson(name: String? = null): Result<String> = mutex.withLock {
        runCatchingCancelSafe {
            val target = name ?: _state.value.activeWalletName
                ?: throw IllegalStateException("No wallet selected for export")
            walletStore.exportWalletJson(target)
        }
    }

    /** Open/unlock a wallet by [name] using optional [passphrase]. */
    suspend fun openWallet(name: String, passphrase: String? = null): Result<WalletData> = mutex.withLock {
        runCatchingCancelSafe {
            val session = walletStore.openWallet(name, passphrase)
            val switching = unlockedSession?.name != session.name
            replaceSessionLocked(session)
            hasInitialized = true
            explicitlyLockedByUser = false
            settingsRepository.setActiveWalletFilename(session.name)
            if (switching) {
                knownUsedHashes.clear()
            }
            val wallets = walletStore.listWallets()
            _state.value = buildUnlockedStateLocked(
                wallets = wallets,
                session = session,
                utxos = if (switching) emptyList() else _state.value.utxos,
                history = if (switching) emptyList() else _state.value.history,
                lastError = null,
            )
            session.wallet
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to unlock wallet") }
        }
    }

    /** Lock the active wallet and zeroize in-memory passphrase characters. */
    suspend fun lockWallet() = mutex.withLock {
        explicitlyLockedByUser = true
        val activeName = _state.value.activeWalletName
        val encrypted = _state.value.isEncrypted
        val wallets = _state.value.wallets
        clearSessionLocked()
        knownUsedHashes.clear()
        mempoolTxCache.clear()
        val network = resolveActiveNetwork()
        _state.value = WalletRepoState(
            wallets = wallets,
            activeWalletName = activeName,
            isLocked = true,
            isEncrypted = encrypted,
            activeWallet = null,
            activeNetwork = network,
            coinbaseMaturity = resolveCoinbaseMaturity(network),
            feePresets = nodeManager.state.value.feeTiers.toCore(),
            dsProofs = nodeManager.state.value.dsProofs,
        )
    }

    /** Encrypt an unencrypted wallet or rotate the Argon2id + ChaCha20-Poly1305 passphrase. */
    suspend fun encryptOrChangePassphrase(
        currentPassphrase: String? = null,
        newPassphrase: String,
        name: String? = null,
    ): Result<Unit> = mutex.withLock {
        runCatchingCancelSafe {
            val target = name ?: _state.value.activeWalletName
                ?: throw IllegalStateException("No active wallet selected")
            val effectiveCurrent = currentPassphrase ?: unlockedSession
                ?.takeIf { it.name == target }
                ?.passphraseOrNull()
            walletStore.encryptOrChangePassphrase(target, effectiveCurrent, newPassphrase)
            val refreshed = walletStore.openWallet(target, newPassphrase)
            replaceSessionLocked(refreshed)
            val wallets = walletStore.listWallets()
            _state.value = buildUnlockedStateLocked(
                wallets = wallets,
                session = refreshed,
                utxos = _state.value.utxos,
                history = _state.value.history,
                lastError = null,
            )
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to update wallet passphrase") }
        }
    }

    /** Delete a wallet file from local storage. */
    suspend fun deleteWallet(name: String): Result<Boolean> = mutex.withLock {
        runCatchingCancelSafe {
            val deleted = walletStore.deleteWallet(name)
            val wallets = walletStore.listWallets()
            if (_state.value.activeWalletName == name) {
                clearSessionLocked()
                knownUsedHashes.clear()
                val fallback = wallets.firstOrNull()
                settingsRepository.setActiveWalletFilename(fallback?.name)
                val network = resolveActiveNetwork()
                _state.value = WalletRepoState(
                    wallets = wallets,
                    activeWalletName = fallback?.name,
                    isLocked = true,
                    isEncrypted = fallback?.encrypted ?: false,
                    activeNetwork = network,
                    coinbaseMaturity = resolveCoinbaseMaturity(network),
                    feePresets = nodeManager.state.value.feeTiers.toCore(),
                    dsProofs = nodeManager.state.value.dsProofs,
                )
            } else {
                _state.update { it.copy(wallets = wallets) }
            }
            deleted
        }
    }

    // -----------------------------------------------------------------------
    // Live RPC Sync & Dual-Chain BIP-44 Gap-Limit Rescan
    // -----------------------------------------------------------------------

    /**
     * Synchronize the unlocked wallet against the active node RPC:
     * 1. Fetch chain tip & network parameters (`info`).
     * 2. Run dual-chain even/odd gap-limit discovery (`utxos` + `seen_addresses`, auto-batched 1,000).
     * 3. Fetch paginated transaction history (`address_history`), mempool (`mempool`), & `dsproofs`.
     * 4. Reconcile `pendingSpent` & `txHistory`, persist any derived keys/reconciliation updates,
     *    and emit updated 5-part [BalanceBreakdown], [AddressInfo] list, and [FeeRatePresets].
     */
    suspend fun syncWallet(
        gapLimit: Int = ScrupleConstants.DEFAULT_GAP_LIMIT,
        historyLimit: Int = 100,
    ): Result<RescanSummary> = mutex.withLock {
        val session = unlockedSession
            ?: return@withLock Result.failure(IllegalStateException("Wallet is locked"))
        val rpc = nodeManager.activeClient.value
            ?: return@withLock Result.failure(IllegalStateException("No active Scruple node configured"))

        _state.update { it.copy(isSyncing = true, lastError = null) }

        val result = runCatchingCancelSafe {
            val chainInfo = rpc.getInfo().getOrThrow()
            val network = chainInfo.network
                .takeIf { it.isNotBlank() }
                ?.let { runCatching { Network.fromRpcName(it) }.getOrNull() }
                ?: resolveActiveNetwork()
            val maturity = chainInfo.coinbaseMaturity
                .takeIf { it > 0L }
                ?: NetworkParams.forNetwork(network).coinbaseMaturity

            val originalWallet = session.wallet
            val rescan = performDualChainRescan(
                wallet = originalWallet,
                rpc = rpc,
                gapLimit = gapLimit.coerceAtLeast(1),
            )

            val mempool = rpc.getMempool().getOrNull()
            if (mempool != null) {
                val activeMempoolIds = mempool.txs.map { it.txid.lowercase() }.toHashSet()
                mempoolTxCache.keys.retainAll(activeMempoolIds)
            }

            val utxoMap = rescan.utxos.associate { it.outpoint to it.utxo }
            val allAddrHexes = rescan.wallet.keys.map { it.addrHashHex.lowercase() }.distinct()
            val rpcHistory = if (allAddrHexes.isNotEmpty()) {
                val historyRes = rpc.getAddressHistory(
                    addrHashes = allAddrHexes,
                    includeMempool = true,
                    limit = historyLimit,
                    offset = 0,
                )
                historyRes.getOrElse {
                    fallbackMempoolHistoryFromGetTx(
                        rpc = rpc,
                        mempool = mempool,
                        wallet = rescan.wallet,
                        utxoMap = utxoMap,
                    )
                }
            } else {
                emptyList()
            }

            val feePresets = mempool?.let { FeeRateTiers.fromMempool(it).toCore() }
                ?: nodeManager.state.value.feeTiers.toCore()
            val dsProofs = rpc.getDsProofs().getOrDefault(nodeManager.state.value.dsProofs)

            val confirmedTxids = rpcHistory
                .filter { it.blockHeight != null && it.confirmations > 0L }
                .map { it.txid.lowercase() }
                .toHashSet()
            val mempoolTxids = rpcHistory
                .filter { it.blockHeight == null }
                .map { it.txid.lowercase() }
                .toHashSet()

            val reconciledWallet = WalletManager.reconcileWithUtxos(
                wallet = rescan.wallet,
                utxos = utxoMap,
                isTxConfirmed = { txidHex ->
                    val lower = txidHex.lowercase()
                    when {
                        lower in confirmedTxids -> true
                        lower in mempoolTxids -> null
                        else -> null
                    }
                },
            )

            val finalSession = if (reconciledWallet != originalWallet) {
                persistActiveWalletLocked(reconciledWallet)
            } else {
                session
            }

            knownUsedHashes.clear()
            knownUsedHashes.addAll(rescan.usedHashes)

            val mergedHistory = mergeLocalPendingIntoHistory(
                wallet = reconciledWallet,
                utxos = utxoMap,
                baseHistory = rpcHistory,
            )
            val unconfirmedTxs = extractUnconfirmedTxs(mergedHistory)

            val balance = WalletManager.availableBalance(
                wallet = reconciledWallet,
                utxos = utxoMap,
                currentHeight = chainInfo.height,
                coinbaseMaturity = maturity,
                unconfirmedTxs = unconfirmedTxs,
            )
            val addresses = buildAddressInfoList(
                wallet = reconciledWallet,
                network = network,
                utxos = rescan.utxos,
                usedHashes = knownUsedHashes,
            )
            val syncedAt = clockEpochMs()

            _state.update { cur ->
                cur.copy(
                    activeWalletName = finalSession.name,
                    isLocked = false,
                    isEncrypted = finalSession.encrypted,
                    activeWallet = reconciledWallet,
                    activeNetwork = network,
                    chainHeight = chainInfo.height,
                    coinbaseMaturity = maturity,
                    utxos = rescan.utxos,
                    balance = balance,
                    history = mergedHistory,
                    addresses = addresses,
                    feePresets = feePresets,
                    dsProofs = dsProofs,
                    isSyncing = false,
                    lastSyncedEpochMs = syncedAt,
                    lastError = null,
                )
            }

            rescan.summary
        }

        result.onFailure { err ->
            _state.update {
                it.copy(
                    isSyncing = false,
                    lastError = err.message ?: "Wallet sync failed",
                )
            }
        }
        result
    }

    /** Explicit BIP-44 gap-limit rescan alias for UI "Rescan Wallet" actions. */
    suspend fun rescanWallet(gapLimit: Int = ScrupleConstants.DEFAULT_GAP_LIMIT): Result<RescanSummary> =
        syncWallet(gapLimit = gapLimit)

    // -----------------------------------------------------------------------
    // Coin Control, Labels & Receive/Change Addresses
    // -----------------------------------------------------------------------

    /** Freeze or unfreeze an individual UTXO outpoint (excluded from automatic coin selection). */
    suspend fun setUtxoFrozen(outpoint: OutPoint, frozen: Boolean): Result<WalletData> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val updated = session.wallet.withFrozen(outpoint, frozen)
            val saved = persistActiveWalletLocked(updated)
            refreshDerivedStateLocked(saved)
            updated
        }
    }

    /** Set or clear a human-readable label on an address, outpoint (`h:t:o`), or txid. */
    suspend fun setLabel(key: String, label: String): Result<WalletData> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val updated = session.wallet.withLabel(key, label)
            val saved = persistActiveWalletLocked(updated)
            refreshDerivedStateLocked(saved)
            updated
        }
    }

    /** Emergency unlock of locally cached `pendingSpent` & `pendingTxRaw` locks. */
    suspend fun clearPendingLocks(): Result<WalletData> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val updated = WalletManager.clearPendingSpent(session.wallet)
            val saved = persistActiveWalletLocked(updated)
            refreshDerivedStateLocked(saved)
            updated
        }
    }

    /** Derive and persist the next even HD receive address (`0, 2, 4, ...`). */
    suspend fun generateNextReceiveAddress(skipUsed: Boolean = true): Result<AddressInfo> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val usedSet = if (skipUsed) fetchUsedHashesBestEffort(session.wallet) else emptySet()
            val (updated, rec) = if (skipUsed) {
                WalletManager.nextUnusedReceiveAddress(
                    wallet = session.wallet,
                    isUsed = { h -> HexCodec.encode(h) in usedSet },
                    backend = sqisignBackend,
                )
            } else {
                WalletManager.nextReceiveAddress(session.wallet, sqisignBackend)
            }
            val saved = persistActiveWalletLocked(updated)
            refreshDerivedStateLocked(saved)
            val network = resolveActiveNetwork()
            toAddressInfo(rec, updated, network, emptyMap(), usedSet)
        }
    }

    /** Derive and persist the next odd HD change address (`1, 3, 5, ...`). */
    suspend fun generateNextChangeAddress(skipUsed: Boolean = true): Result<AddressInfo> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val usedSet = if (skipUsed) fetchUsedHashesBestEffort(session.wallet) else emptySet()
            val (updated, rec) = if (skipUsed) {
                WalletManager.nextUnusedChangeAddress(
                    wallet = session.wallet,
                    isUsed = { h -> HexCodec.encode(h) in usedSet },
                    backend = sqisignBackend,
                )
            } else {
                WalletManager.nextChangeAddress(session.wallet, sqisignBackend)
            }
            val saved = persistActiveWalletLocked(updated)
            refreshDerivedStateLocked(saved)
            val network = resolveActiveNetwork()
            toAddressInfo(rec, updated, network, emptyMap(), usedSet)
        }
    }

    // -----------------------------------------------------------------------
    // Send (Auto, Manual Coin Control, Send Max, Fit-Max) & FSS-RBF Fee Bump
    // -----------------------------------------------------------------------

    /**
     * Dry-run exact serialized byte-size and fee preview before signing/broadcasting.
     * Pass `amount = null` for Send Max, and `selectedOutpoints` for explicit coin control.
     */
    suspend fun previewSend(
        recipientAddress: String,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        selectedOutpoints: Set<OutPoint>? = null,
        feeOverride: Long? = null,
        fitMax: Boolean = false,
    ): Result<TxBuildPreview> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val network = resolveActiveNetwork()
            val parsed = AddressCodec.parseAddressForNetwork(recipientAddress, network)
            val maturePairs = matureUtxoPairsLocked()

            when {
                selectedOutpoints != null -> {
                    val chosen = resolveSelectedUtxos(maturePairs, selectedOutpoints)
                    CoinSelector.previewCoinControlTx(
                        wallet = session.wallet,
                        selectedUtxos = chosen,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        amount = amount,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                    )
                }
                amount == null && fitMax -> {
                    CoinSelector.selectMaxFittingCoins(
                        wallet = session.wallet,
                        spendable = maturePairs,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                    ).second
                }
                else -> {
                    CoinSelector.selectCoinsForFeeRate(
                        wallet = session.wallet,
                        spendable = maturePairs,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        amount = amount,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                    ).second
                }
            }
        }
    }

    /**
     * Build, SQIsign-sign, broadcast (`submit_tx`), and persist a pending outgoing transaction.
     * Supports automatic coin selection, manual coin control (`selectedOutpoints`), Send Max
     * (`amount = null`), `--fit-max` consolidation, and Dandelion++ `fastFluff`.
     */
    suspend fun sendTransaction(
        recipientAddress: String,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        selectedOutpoints: Set<OutPoint>? = null,
        feeOverride: Long? = null,
        fitMax: Boolean = false,
        fastFluff: Boolean = false,
    ): Result<SendTxResult> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val rpc = requireActiveRpcClient()
            val network = resolveActiveNetwork()
            val parsed = AddressCodec.parseAddressForNetwork(recipientAddress, network)
            val maturePairs = matureUtxoPairsLocked()

            val usedSnapshot = knownUsedHashes.toHashSet()
            val isUsedAddr: (ByteArray) -> Boolean = { h -> HexCodec.encode(h) in usedSnapshot }

            val (walletWithChange, signedTx, preview) = when {
                selectedOutpoints != null -> {
                    val chosen = resolveSelectedUtxos(maturePairs, selectedOutpoints)
                    CoinSelector.buildAndSignTxCoinControl(
                        wallet = session.wallet,
                        selectedUtxos = chosen,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        amount = amount,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                        isUsedAddr = isUsedAddr,
                        backend = sqisignBackend,
                    )
                }
                amount == null && fitMax -> {
                    val (fitting, _, _) = CoinSelector.selectMaxFittingCoins(
                        wallet = session.wallet,
                        spendable = maturePairs,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                    )
                    CoinSelector.buildAndSignTxCoinControl(
                        wallet = session.wallet,
                        selectedUtxos = fitting,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        amount = null,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                        isUsedAddr = isUsedAddr,
                        backend = sqisignBackend,
                    )
                }
                else -> {
                    CoinSelector.buildAndSignAuto(
                        wallet = session.wallet,
                        spendable = maturePairs,
                        recipientVersion = parsed.version,
                        recipientHash = parsed.hash,
                        amount = amount,
                        feeRateGrainsPerByte = feeRateGrainsPerByte,
                        feeOverride = feeOverride,
                        isUsedAddr = isUsedAddr,
                        backend = sqisignBackend,
                    )
                }
            }

            val txHex = HexCodec.encode(signedTx.toBytes())
            val rpcResult = rpc.submitTx(txHex, fastFluff = fastFluff).getOrThrow()

            val recordedWallet = WalletManager.recordPendingTx(
                wallet = walletWithChange,
                tx = signedTx,
                recipientAddress = recipientAddress.trim(),
                amount = preview.sendAmount,
                fee = preview.fee,
                nowSecs = clockEpochMs() / 1_000L,
            )
            val saved = persistActiveWalletLocked(recordedWallet)
            refreshDerivedStateLocked(saved)

            SendTxResult(tx = signedTx, preview = preview, rpcResult = rpcResult)
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to send transaction") }
        }
    }

    /**
     * Build and broadcast an Ownership-Proven First-Seen-Safe RBF (`bump_tx`) replacement for an
     * unconfirmed outgoing transaction [oldTxidHex].
     */
    suspend fun bumpFee(
        oldTxidHex: String,
        newFeeRateGrainsPerByte: Long,
    ): Result<BumpFeeResult> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val rpc = requireActiveRpcClient()
            val normalizedOldTxid = oldTxidHex.trim().lowercase()

            val rawHex = session.wallet.pendingTxRaw[normalizedOldTxid]
                ?: session.wallet.pendingTxRaw.entries
                    .firstOrNull { it.key.equals(normalizedOldTxid, ignoreCase = true) }
                    ?.value
                ?: rpc.getTx(normalizedOldTxid).getOrThrow().rawHex

            val oldTx = Transaction.fromBytes(HexCodec.decodeStrict(rawHex))
            val maturePairs = matureUtxoPairsLocked().ifEmpty {
                val addrHexes = session.wallet.keys.map { it.addrHashHex.lowercase() }.distinct()
                rpc.getUtxos(addrHexes).getOrThrow()
                    .map { it.toCore() }
                    .filter { it.mature }
                    .map { it.outpoint to it.utxo }
            }

            val usedSnapshot = knownUsedHashes.toHashSet()
            val (walletWithChange, bump, preview) = RbfBuilder.buildFeeBumpTx(
                wallet = session.wallet,
                oldTx = oldTx,
                spendable = maturePairs,
                newFeeRate = newFeeRateGrainsPerByte,
                isUsedAddr = { h -> HexCodec.encode(h) in usedSnapshot },
                backend = sqisignBackend,
            )

            val bumpHex = HexCodec.encode(bump.toBytes())
            val rpcResult = rpc.bumpTx(bumpHex).getOrThrow()

            val network = resolveActiveNetwork()
            val ownedHashes = walletWithChange.keys.map { it.addrHashHex.lowercase() }.toHashSet()
            val recipientAddress = walletWithChange.txHistory
                .firstOrNull { it.txidHex.equals(normalizedOldTxid, ignoreCase = true) }
                ?.recipientAddress
                ?: bump.tx.outputs
                    .firstOrNull { HexCodec.encode(it.addrHash) !in ownedHashes }
                    ?.let { AddressCodec.formatBech32m(network, it.addrVersion, it.addrHash) }
                ?: ""

            val recordedWallet = WalletManager.recordRbfBump(
                wallet = walletWithChange,
                oldTxid = oldTx.txid(),
                newTx = bump.tx,
                recipientAddress = recipientAddress,
                amount = preview.sendAmount,
                fee = preview.fee,
                nowSecs = clockEpochMs() / 1_000L,
            )
            val saved = persistActiveWalletLocked(recordedWallet)
            refreshDerivedStateLocked(saved)

            BumpFeeResult(bump = bump, preview = preview, rpcResult = rpcResult)
        }.onFailure { err ->
            _state.update { it.copy(lastError = err.message ?: "Failed to bump transaction fee") }
        }
    }

    // -----------------------------------------------------------------------
    // Native M-of-N Multisig (`xsl2:`) Vaults & Offline Cosigning
    // -----------------------------------------------------------------------

    /** Derive a canonical sorted M-of-N SQIsign multisig descriptor (`N <= 15`). */
    fun createMultisigVault(threshold: Int, pubkeyHexes: List<String>): Result<MultisigConfig> =
        runCatching { MultisigConfig.fromHex(threshold, pubkeyHexes) }

    /** Fetch live UTXOs belonging to an `xsl2:` multisig vault from the active node. */
    suspend fun fetchMultisigUtxos(config: MultisigConfig): Result<List<SpendableUtxo>> =
        runCatchingCancelSafe {
            config.validate()
            val rpc = requireActiveRpcClient()
            val hashHex = HexCodec.encode(config.addrHash())
            rpc.getUtxos(listOf(hashHex)).getOrThrow().map { it.toCore() }
        }

    /** Propose an unsigned [PartialTx] spending from an `xsl2:` multisig vault with exact byte-rate fee. */
    suspend fun proposeMultisigTx(
        config: MultisigConfig,
        recipientAddress: String,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
        selectedOutpoints: Set<OutPoint>? = null,
        explicitUtxos: List<SpendableUtxo>? = null,
    ): Result<Pair<PartialTx, TxBuildPreview>> = runCatchingCancelSafe {
        config.validate()
        val network = resolveActiveNetwork()
        val parsed = AddressCodec.parseAddressForNetwork(recipientAddress, network)
        val utxos = explicitUtxos ?: fetchMultisigUtxos(config).getOrThrow()
        val maturePairs = utxos.filter { it.mature }.map { it.outpoint to it.utxo }
        val spendable = if (selectedOutpoints != null) {
            resolveSelectedUtxos(maturePairs, selectedOutpoints)
        } else {
            maturePairs
        }
        MultisigBuilder.proposeWithFeeRate(
            descriptor = config,
            spendable = spendable,
            recipientVersion = parsed.version,
            recipientHash = parsed.hash,
            amount = amount,
            feeRateGrainsPerByte = feeRateGrainsPerByte,
            feeOverride = feeOverride,
            explicitCoinControl = selectedOutpoints != null,
        )
    }

    /** Offline-sign [partial] with any matching cosigner keys present in the unlocked wallet. */
    suspend fun signPartialTx(partial: PartialTx): Result<Pair<PartialTx, Int>> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            MultisigBuilder.signWithWallet(partial, session.wallet, sqisignBackend)
        }
    }

    /** Merge verified cosigner signatures from [other] into [target]. */
    fun mergePartialTx(target: PartialTx, other: PartialTx): Result<Pair<PartialTx, Int>> =
        runCatching { MultisigBuilder.mergeSignatures(target, other, sqisignBackend) }

    /** Inspect verified signature progress (`validSignatures / requiredSignatures`) for each spent address. */
    fun multisigSignatureProgress(partial: PartialTx): Result<List<MultisigSignatureProgress>> =
        runCatching { MultisigBuilder.signatureProgress(partial, sqisignBackend) }

    fun encodePartialTxJson(partial: PartialTx): String = MultisigBuilder.encodePartialTxJson(partial)

    fun decodePartialTxJson(rawJson: String): Result<PartialTx> =
        runCatching { MultisigBuilder.decodePartialTxJson(rawJson) }

    /** Verify threshold signatures, assemble the canonical [Transaction], and broadcast via `submit_tx`. */
    suspend fun finalizeAndBroadcastPartialTx(
        partial: PartialTx,
        fastFluff: Boolean = false,
    ): Result<Pair<Transaction, SubmitTxResultDto>> = runCatchingCancelSafe {
        val rpc = requireActiveRpcClient()
        val finalized = MultisigBuilder.finalize(partial, sqisignBackend)
        val rpcResult = rpc.submitTx(HexCodec.encode(finalized.toBytes()), fastFluff = fastFluff).getOrThrow()
        finalized to rpcResult
    }

    // -----------------------------------------------------------------------
    // Mining Payout Non-Burn Resolution & Post-Acceptance Rotation
    // -----------------------------------------------------------------------

    /**
     * Resolve the lowest unused even receive address (`0, 2, 4, ...`) for solo mining WITHOUT
     * burning it if mining stops or is cancelled. Only derives & persists a fresh key if every
     * existing receive key in the wallet is already used.
     */
    suspend fun peekUnusedMiningPayoutAddress(): Result<PayoutAddress> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val usedSet = fetchUsedHashesBestEffort(session.wallet)
            val (updatedWallet, rec, derivedNew) = WalletManager.resolveUnusedMiningAddress(
                wallet = session.wallet,
                isUsed = { h -> HexCodec.encode(h) in usedSet },
                backend = sqisignBackend,
            )
            val activeSession = if (derivedNew) {
                val saved = persistActiveWalletLocked(updatedWallet)
                refreshDerivedStateLocked(saved)
                saved
            } else {
                session
            }
            val network = resolveActiveNetwork()
            PayoutAddress(
                hdIndex = rec.index?.toInt(),
                address = rec.address,
                displayAddress = rec.bech32mAddress(network),
            ).also {
                // Keep activeSession referenced so lint knows it was persisted intentionally.
                check(activeSession.name.isNotEmpty())
            }
        }
    }

    /**
     * Strictly called AFTER a mined block is accepted by the node:
     * auto-labels [payoutAddress] and coinbase outpoint `"<acceptedHeight>:0:0"` with
     * `"Mined block #<acceptedHeight>"`, rotates to the next unused even receive address,
     * and persists the updated wallet immediately.
     */
    suspend fun commitMinedBlockPayout(
        payoutAddress: PayoutAddress,
        acceptedHeight: Long,
    ): Result<PayoutAddress> = mutex.withLock {
        runCatchingCancelSafe {
            val session = requireUnlockedSessionLocked()
            val usedSet = fetchUsedHashesBestEffort(session.wallet).toMutableSet()
            runCatching { AddressCodec.parseAddress(payoutAddress.address).second }.getOrNull()?.let {
                val minedHex = HexCodec.encode(it)
                usedSet.add(minedHex)
                knownUsedHashes.add(minedHex)
            }
            val (updatedWallet, nextRec) = WalletManager.rotateMiningAddressAfterBlock(
                wallet = session.wallet,
                minedAddress = payoutAddress.address,
                height = acceptedHeight,
                isUsed = { h -> HexCodec.encode(h) in usedSet },
                backend = sqisignBackend,
            )
            val saved = persistActiveWalletLocked(updatedWallet)
            refreshDerivedStateLocked(saved)
            val network = resolveActiveNetwork()
            PayoutAddress(
                hdIndex = nextRec.index?.toInt(),
                address = nextRec.address,
                displayAddress = nextRec.bech32mAddress(network),
            )
        }
    }

    // -----------------------------------------------------------------------
    // Internal Helpers
    // -----------------------------------------------------------------------

    private data class RescanInternalResult(
        val wallet: WalletData,
        val utxos: List<SpendableUtxo>,
        val usedHashes: Set<String>,
        val summary: RescanSummary,
    )

    private suspend fun performDualChainRescan(
        wallet: WalletData,
        rpc: ScrupleRpcApi,
        gapLimit: Int,
    ): RescanInternalResult {
        val allFound = LinkedHashMap<OutPoint, SpendableUtxo>()
        val usedHashes = HashSet<String>()
        var derivedKeys = 0
        var highestUsedIndex: Long? = null
        val keys = wallet.keys.toMutableList()

        suspend fun queryBatch(addrHashes: List<String>) {
            if (addrHashes.isEmpty()) return
            val utxoDtos = rpc.getUtxos(addrHashes).getOrThrow()
            for (dto in utxoDtos) {
                val core = dto.toCore()
                usedHashes.add(HexCodec.encode(core.utxo.output.addrHash))
                allFound[core.outpoint] = core
            }
            val seen = rpc.getSeenAddresses(addrHashes).getOrThrow()
            for (h in seen) {
                usedHashes.add(h.trim().lowercase())
            }
        }

        queryBatch(keys.map { it.addrHashHex.lowercase() }.distinct())

        var nextRecv = wallet.nextReceiveIndex
        var nextChg = wallet.nextChangeIndex
        var nextIdx = wallet.nextIndex

        if (wallet.isHd) {
            val existingByIdx = HashMap<Long, String>(keys.size * 2)
            for (k in keys) {
                k.index?.let { existingByIdx[it] = k.addrHashHex.lowercase() }
            }
            val maxExistingEven = existingByIdx.keys.filter { (it and 1L) == 0L }.maxOrNull()
            val maxExistingOdd = existingByIdx.keys.filter { (it and 1L) == 1L }.maxOrNull()

            var curEven = 0L
            var curOdd = 1L
            var consecUnusedEven = 0
            var consecUnusedOdd = 0
            var highestUsedEven: Long? = null
            var highestUsedOdd: Long? = null

            while (existingByIdx.containsKey(curEven)) {
                val h = existingByIdx[curEven]!!
                if (h in usedHashes) {
                    consecUnusedEven = 0
                    highestUsedEven = curEven
                } else {
                    consecUnusedEven++
                }
                curEven = WalletData.checkedAddU32(curEven, 2L)
            }
            while (existingByIdx.containsKey(curOdd)) {
                val h = existingByIdx[curOdd]!!
                if (h in usedHashes) {
                    consecUnusedOdd = 0
                    highestUsedOdd = curOdd
                } else {
                    consecUnusedOdd++
                }
                curOdd = WalletData.checkedAddU32(curOdd, 2L)
            }

            while (consecUnusedEven < gapLimit ||
                consecUnusedOdd < gapLimit ||
                (maxExistingEven != null && curEven <= maxExistingEven) ||
                (maxExistingOdd != null && curOdd <= maxExistingOdd)
            ) {
                val needEven = when {
                    consecUnusedEven < gapLimit -> gapLimit - consecUnusedEven
                    maxExistingEven != null && curEven <= maxExistingEven ->
                        ((maxExistingEven - curEven) / 2L + 1L).toInt()
                    else -> 0
                }
                val needOdd = when {
                    consecUnusedOdd < gapLimit -> gapLimit - consecUnusedOdd
                    maxExistingOdd != null && curOdd <= maxExistingOdd ->
                        ((maxExistingOdd - curOdd) / 2L + 1L).toInt()
                    else -> 0
                }

                val evenBatch = ArrayList<Pair<Long, String>>(needEven.coerceAtMost(1024))
                val oddBatch = ArrayList<Pair<Long, String>>(needOdd.coerceAtMost(1024))
                val queryHexes = ArrayList<String>((needEven + needOdd).coerceAtMost(2048))

                repeat(needEven) {
                    val hHex = existingByIdx[curEven] ?: run {
                        val rec = WalletManager.deriveKeyAt(wallet, curEven, sqisignBackend)
                        keys.add(rec)
                        val lower = rec.addrHashHex.lowercase()
                        existingByIdx[curEven] = lower
                        derivedKeys++
                        queryHexes.add(lower)
                        lower
                    }
                    evenBatch.add(curEven to hHex)
                    curEven = WalletData.checkedAddU32(curEven, 2L)
                }

                repeat(needOdd) {
                    val hHex = existingByIdx[curOdd] ?: run {
                        val rec = WalletManager.deriveKeyAt(wallet, curOdd, sqisignBackend)
                        keys.add(rec)
                        val lower = rec.addrHashHex.lowercase()
                        existingByIdx[curOdd] = lower
                        derivedKeys++
                        queryHexes.add(lower)
                        lower
                    }
                    oddBatch.add(curOdd to hHex)
                    curOdd = WalletData.checkedAddU32(curOdd, 2L)
                }

                queryBatch(queryHexes)

                for ((idx, hHex) in evenBatch) {
                    if (hHex in usedHashes) {
                        consecUnusedEven = 0
                        highestUsedEven = idx
                    } else {
                        consecUnusedEven++
                    }
                }
                for ((idx, hHex) in oddBatch) {
                    if (hHex in usedHashes) {
                        consecUnusedOdd = 0
                        highestUsedOdd = idx
                    } else {
                        consecUnusedOdd++
                    }
                }
            }

            keys.sortWith(compareBy<KeyRecord> { it.index == null }.thenBy { it.index ?: Long.MAX_VALUE })

            nextRecv = when {
                highestUsedEven != null -> WalletData.checkedAddU32(highestUsedEven, 2L)
                existingByIdx.containsKey(0L) -> 2L
                else -> 0L
            }
            nextChg = when {
                highestUsedOdd != null -> WalletData.checkedAddU32(highestUsedOdd, 2L)
                else -> 1L
            }
            nextIdx = maxOf(nextRecv, nextChg)
            highestUsedIndex = listOfNotNull(highestUsedEven, highestUsedOdd).maxOrNull()
        }

        val updatedWallet = wallet.copy(
            keys = keys,
            nextReceiveIndex = nextRecv,
            nextChangeIndex = nextChg,
            nextIndex = nextIdx,
        )
        val sortedUtxos = allFound.values.sortedBy { it.outpoint }
        var totalBal = 0L
        for (u in sortedUtxos) {
            totalBal = FeeEstimator.saturatingAddU64(totalBal, u.utxo.output.amount)
        }
        return RescanInternalResult(
            wallet = updatedWallet,
            utxos = sortedUtxos,
            usedHashes = usedHashes,
            summary = RescanSummary(
                derivedKeys = derivedKeys,
                matchedUtxos = sortedUtxos.size,
                totalBalance = totalBal,
                highestUsedIndex = highestUsedIndex,
            ),
        )
    }

    private suspend fun fetchUsedHashesBestEffort(wallet: WalletData): Set<String> {
        val merged = HashSet<String>(knownUsedHashes)
        val rpc = nodeManager.activeClient.value ?: return merged
        val hashes = wallet.keys.map { it.addrHashHex.lowercase() }.distinct()
        if (hashes.isEmpty()) return merged
        rpc.getSeenAddresses(hashes).getOrNull()?.forEach { h ->
            merged.add(h.trim().lowercase())
        }
        rpc.getUtxos(hashes).getOrNull()?.forEach { dto ->
            merged.add(dto.utxo.output.addrHashHex.lowercase())
        }
        knownUsedHashes.addAll(merged)
        return merged
    }

    private suspend fun persistActiveWalletLocked(updated: WalletData): UnlockedWalletSession {
        val current = requireUnlockedSessionLocked()
        val passphrase = current.passphraseOrNull()
        walletStore.saveWallet(current.name, updated, passphrase)
        val nextSession = UnlockedWalletSession(
            name = current.name,
            file = current.file,
            encrypted = current.encrypted,
            wallet = updated,
            passphraseChars = passphrase?.toCharArray(),
        )
        replaceSessionLocked(nextSession)
        return nextSession
    }

    private fun refreshDerivedStateLocked(session: UnlockedWalletSession) {
        val cur = _state.value
        val network = resolveActiveNetwork()
        val maturity = resolveCoinbaseMaturity(network)
        val height = nodeManager.state.value.chainInfo?.height ?: cur.chainHeight
        val utxoMap = cur.utxos.associate { it.outpoint to it.utxo }
        val prunedBaseHistory = cur.history.filterNot { entry ->
            val id = entry.txid.lowercase()
            entry.blockHeight == null && (
                session.wallet.txStatuses[id]?.startsWith("replaced:") == true ||
                    session.wallet.txStatuses[id] == "dropped_reorg" ||
                    (session.wallet.pendingSpent.isEmpty() &&
                        session.wallet.pendingTxRaw.isEmpty() &&
                        !entry.direction.equals("received", ignoreCase = true))
                )
        }
        val mergedHistory = mergeLocalPendingIntoHistory(
            wallet = session.wallet,
            utxos = utxoMap,
            baseHistory = prunedBaseHistory,
        )
        val unconfirmedTxs = extractUnconfirmedTxs(mergedHistory)
        val balance = WalletManager.availableBalance(
            wallet = session.wallet,
            utxos = utxoMap,
            currentHeight = height,
            coinbaseMaturity = maturity,
            unconfirmedTxs = unconfirmedTxs,
        )
        val addresses = buildAddressInfoList(
            wallet = session.wallet,
            network = network,
            utxos = cur.utxos,
            usedHashes = knownUsedHashes,
        )
        _state.value = cur.copy(
            activeWalletName = session.name,
            isLocked = false,
            isEncrypted = session.encrypted,
            activeWallet = session.wallet,
            activeNetwork = network,
            chainHeight = height,
            coinbaseMaturity = maturity,
            balance = balance,
            history = mergedHistory,
            addresses = addresses,
            feePresets = nodeManager.state.value.feeTiers.toCore(),
            dsProofs = nodeManager.state.value.dsProofs,
            lastError = null,
        )
    }

    private fun buildUnlockedStateLocked(
        wallets: List<WalletFileInfo>,
        session: UnlockedWalletSession,
        utxos: List<SpendableUtxo>,
        history: List<AddressHistoryEntryDto>,
        lastError: String?,
    ): WalletRepoState {
        val network = resolveActiveNetwork()
        val maturity = resolveCoinbaseMaturity(network)
        val height = nodeManager.state.value.chainInfo?.height ?: 0L
        val utxoMap = utxos.associate { it.outpoint to it.utxo }
        val mergedHistory = mergeLocalPendingIntoHistory(
            wallet = session.wallet,
            utxos = utxoMap,
            baseHistory = history,
        )
        val unconfirmedTxs = extractUnconfirmedTxs(mergedHistory)
        val balance = WalletManager.availableBalance(
            wallet = session.wallet,
            utxos = utxoMap,
            currentHeight = height,
            coinbaseMaturity = maturity,
            unconfirmedTxs = unconfirmedTxs,
        )
        val addresses = buildAddressInfoList(
            wallet = session.wallet,
            network = network,
            utxos = utxos,
            usedHashes = knownUsedHashes,
        )
        return WalletRepoState(
            wallets = wallets,
            activeWalletName = session.name,
            isLocked = false,
            isEncrypted = session.encrypted,
            activeWallet = session.wallet,
            activeNetwork = network,
            chainHeight = height,
            coinbaseMaturity = maturity,
            utxos = utxos,
            balance = balance,
            history = mergedHistory,
            addresses = addresses,
            feePresets = nodeManager.state.value.feeTiers.toCore(),
            dsProofs = nodeManager.state.value.dsProofs,
            isSyncing = false,
            lastSyncedEpochMs = _state.value.lastSyncedEpochMs,
            lastError = lastError,
        )
    }

    private suspend fun fallbackMempoolHistoryFromGetTx(
        rpc: ScrupleRpcApi,
        mempool: MempoolSummaryDto?,
        wallet: WalletData,
        utxoMap: Map<OutPoint, Utxo>,
    ): List<AddressHistoryEntryDto> {
        val txs = mempool?.txs.orEmpty()
        if (txs.isEmpty()) return emptyList()

        val ownedHashes = wallet.keys.map { it.addrHashHex.lowercase() }.toHashSet()
        if (ownedHashes.isEmpty()) return emptyList()

        val out = ArrayList<AddressHistoryEntryDto>()
        var uncachedFetches = 0
        for (entry in txs) {
            val txidLower = entry.txid.trim().lowercase()
            if (txidLower.isEmpty()) continue
            val detail = mempoolTxCache[txidLower] ?: run {
                if (uncachedFetches >= MAX_UNCACHED_MEMPOOL_GET_TX) return@run null
                uncachedFetches++
                rpc.getTx(txidLower).getOrNull()?.also { fetched ->
                    mempoolTxCache[txidLower] = fetched
                }
            } ?: continue

            txDetailToUnconfirmedHistoryEntry(detail, ownedHashes, utxoMap)?.let { out.add(it) }
        }
        return out
    }

    private fun txDetailToUnconfirmedHistoryEntry(
        detail: TxDetailDto,
        ownedHashes: Set<String>,
        utxoMap: Map<OutPoint, Utxo>,
    ): AddressHistoryEntryDto? {
        val walletInputs = ArrayList<HistoryInputDto>()
        var walletInSum = 0L
        for (inp in detail.inputs) {
            val op = OutPoint(inp.height, inp.txIndex, inp.outIndex)
            val resolvedHash = inp.addrHash?.lowercase()
                ?: utxoMap[op]?.output?.addrHash?.let { HexCodec.encode(it) }
            val resolvedAmt = inp.amount ?: utxoMap[op]?.output?.amount ?: 0L
            if (resolvedHash != null && resolvedHash in ownedHashes) {
                walletInSum = FeeEstimator.saturatingAddU64(walletInSum, resolvedAmt)
                walletInputs.add(
                    HistoryInputDto(
                        outpoint = OutPointDto(inp.height, inp.txIndex, inp.outIndex),
                        addrHash = resolvedHash,
                        amount = resolvedAmt,
                    ),
                )
            }
        }

        val walletOutputs = ArrayList<HistoryOutputDto>()
        val externalOutputs = ArrayList<HistoryOutputDto>()
        var walletOutSum = 0L
        var externalOutSum = 0L
        for (o in detail.outputs) {
            val hLower = o.addrHash.lowercase()
            val item = HistoryOutputDto(outIndex = o.index, addrHash = hLower, amount = o.amount)
            if (hLower in ownedHashes) {
                walletOutSum = FeeEstimator.saturatingAddU64(walletOutSum, o.amount)
                walletOutputs.add(item)
            } else {
                externalOutSum = FeeEstimator.saturatingAddU64(externalOutSum, o.amount)
                externalOutputs.add(item)
            }
        }

        if (walletInputs.isEmpty() && walletOutputs.isEmpty()) return null

        val direction = when {
            walletInputs.isEmpty() -> "received"
            externalOutputs.isNotEmpty() -> "sent"
            else -> "self"
        }
        val displayAmount = when (direction) {
            "received" -> walletOutSum
            "sent" -> externalOutSum
            else -> walletOutSum
        }
        val fee = detail.fee ?: (walletInSum - walletOutSum - externalOutSum).coerceAtLeast(0L)
        return AddressHistoryEntryDto(
            txid = detail.txid.lowercase(),
            direction = direction,
            amount = displayAmount,
            fee = fee,
            blockHeight = null,
            timestamp = detail.timestamp,
            confirmations = 0L,
            coinbase = detail.isCoinbase,
            walletOutputs = walletOutputs,
            walletInputs = walletInputs,
            externalOutputs = externalOutputs,
            rawHex = detail.rawHex,
        )
    }

    internal fun mergeLocalPendingIntoHistory(
        wallet: WalletData,
        utxos: Map<OutPoint, Utxo>,
        baseHistory: List<AddressHistoryEntryDto>,
    ): List<AddressHistoryEntryDto> {
        val filteredBase = baseHistory.filterNot { entry ->
            val id = entry.txid.lowercase()
            entry.blockHeight == null && (
                wallet.txStatuses[id]?.startsWith("replaced:") == true ||
                    wallet.txStatuses[id] == "dropped_reorg"
                )
        }
        if (wallet.pendingTxRaw.isEmpty()) return filteredBase

        val ownedHashes = wallet.keys.map { it.addrHashHex.lowercase() }.toHashSet()
        if (ownedHashes.isEmpty()) return filteredBase

        val existingTxids = filteredBase.map { it.txid.lowercase() }.toHashSet()
        val localByTxid = wallet.txHistory.associateBy { it.txidHex.lowercase() }
        val syntheticRows = ArrayList<AddressHistoryEntryDto>()

        for ((rawTxid, rawHex) in wallet.pendingTxRaw) {
            val txidLower = rawTxid.trim().lowercase()
            if (txidLower.isEmpty() || txidLower in existingTxids) continue
            val status = wallet.txStatuses[txidLower]
            if (status != null && (status.startsWith("replaced:") || status == "dropped_reorg")) {
                continue
            }
            val localEntry = localByTxid[txidLower]
            if (localEntry?.confirmed == true) continue

            val tx = runCatching { Transaction.fromBytes(HexCodec.decodeStrict(rawHex)) }.getOrNull()
                ?: continue

            val walletInputs = ArrayList<HistoryInputDto>(tx.inputs.size)
            var walletInSum = 0L
            for (op in tx.inputs) {
                val u = utxos[op] ?: continue
                val hLower = HexCodec.encode(u.output.addrHash)
                if (hLower in ownedHashes) {
                    walletInSum = FeeEstimator.saturatingAddU64(walletInSum, u.output.amount)
                    walletInputs.add(
                        HistoryInputDto(
                            outpoint = OutPointDto(op.height, op.txIndex, op.outIndex),
                            addrHash = hLower,
                            amount = u.output.amount,
                        ),
                    )
                }
            }

            val walletOutputs = ArrayList<HistoryOutputDto>()
            val externalOutputs = ArrayList<HistoryOutputDto>()
            var walletOutSum = 0L
            var externalOutSum = 0L
            tx.outputs.forEachIndexed { idx, out ->
                val hLower = HexCodec.encode(out.addrHash)
                val item = HistoryOutputDto(outIndex = idx, addrHash = hLower, amount = out.amount)
                if (hLower in ownedHashes) {
                    walletOutSum = FeeEstimator.saturatingAddU64(walletOutSum, out.amount)
                    walletOutputs.add(item)
                } else {
                    externalOutSum = FeeEstimator.saturatingAddU64(externalOutSum, out.amount)
                    externalOutputs.add(item)
                }
            }

            val direction = when {
                walletInputs.isEmpty() && localEntry == null -> "received"
                externalOutputs.isNotEmpty() -> "sent"
                else -> "self"
            }
            val fee = localEntry?.fee ?: (walletInSum - walletOutSum - externalOutSum).coerceAtLeast(0L)
            val displayAmount = when (direction) {
                "received" -> walletOutSum
                "sent" -> externalOutSum.takeIf { it > 0L } ?: (localEntry?.amount ?: 0L)
                else -> walletOutSum
            }

            syntheticRows.add(
                AddressHistoryEntryDto(
                    txid = txidLower,
                    direction = direction,
                    amount = displayAmount,
                    fee = fee,
                    blockHeight = null,
                    timestamp = localEntry?.timestamp,
                    confirmations = 0L,
                    coinbase = false,
                    walletOutputs = walletOutputs,
                    walletInputs = walletInputs,
                    externalOutputs = externalOutputs,
                    rawHex = rawHex,
                ),
            )
            existingTxids.add(txidLower)
        }

        if (syntheticRows.isEmpty()) return filteredBase
        syntheticRows.sortByDescending { it.timestamp ?: 0L }
        return syntheticRows + filteredBase
    }

    private fun extractUnconfirmedTxs(history: List<AddressHistoryEntryDto>): List<UnconfirmedTxInfo> {
        val out = ArrayList<UnconfirmedTxInfo>()
        for (entry in history) {
            if (entry.blockHeight != null) continue
            val walletInputs = entry.walletInputs.map { it.outpoint.toCore() }
            val walletOutTotal = entry.walletOutputs.fold(0L) { acc, o ->
                FeeEstimator.saturatingAddU64(acc, o.amount)
            }
            out.add(
                UnconfirmedTxInfo(
                    txidHex = entry.txid.lowercase(),
                    direction = entry.direction.lowercase(),
                    walletInputs = walletInputs,
                    walletOutputTotal = walletOutTotal,
                ),
            )
        }
        return out
    }

    private fun buildAddressInfoList(
        wallet: WalletData,
        network: Network,
        utxos: List<SpendableUtxo>,
        usedHashes: Set<String>,
    ): List<AddressInfo> {
        val balanceByHash = HashMap<String, Long>()
        for (u in utxos) {
            val h = HexCodec.encode(u.utxo.output.addrHash)
            balanceByHash[h] = FeeEstimator.saturatingAddU64(balanceByHash[h] ?: 0L, u.utxo.output.amount)
        }
        return wallet.keys.map { rec ->
            toAddressInfo(rec, wallet, network, balanceByHash, usedHashes)
        }
    }

    private fun toAddressInfo(
        rec: KeyRecord,
        wallet: WalletData,
        network: Network,
        balanceByHash: Map<String, Long>,
        usedHashes: Set<String>,
    ): AddressInfo {
        val hashLower = rec.addrHashHex.lowercase()
        val bech32m = rec.bech32mAddress(network)
        val label = wallet.getLabel(rec.address) ?: wallet.getLabel(bech32m)
        val balance = balanceByHash[hashLower] ?: 0L
        return AddressInfo(
            index = rec.index,
            isChange = rec.isChange,
            legacyAddress = rec.address,
            bech32mAddress = bech32m,
            addrHashHex = hashLower,
            pubkeyHex = rec.pubkeyHex.lowercase(),
            label = label,
            isUsed = hashLower in usedHashes || balance > 0L,
            balanceGrains = balance,
        )
    }

    private fun matureUtxoPairsLocked(): List<Pair<OutPoint, Utxo>> =
        _state.value.utxos.filter { it.mature }.map { it.outpoint to it.utxo }

    private fun resolveSelectedUtxos(
        maturePairs: List<Pair<OutPoint, Utxo>>,
        selectedOutpoints: Set<OutPoint>,
    ): List<Pair<OutPoint, Utxo>> {
        require(selectedOutpoints.isNotEmpty()) { "No UTXOs selected for coin control" }
        val byOp = maturePairs.toMap()
        return selectedOutpoints.map { op ->
            val u = byOp[op] ?: throw IllegalArgumentException(
                "Selected UTXO ${op.toKeyString()} is not available or not mature",
            )
            op to u
        }
    }

    private fun nodeReportedNetworkOrNull(): Network? {
        val nodeState = nodeManager.state.value
        val reported = nodeState.chainInfo?.network?.takeIf { it.isNotBlank() }
        if (reported != null) {
            runCatching { Network.fromRpcName(reported) }.getOrNull()?.let { return it }
        }
        val profileNet = nodeState.activeProfile?.network?.rpcName
        if (profileNet != null) {
            runCatching { Network.fromRpcName(profileNet) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun resolveActiveNetwork(): Network {
        val nodeNet = nodeReportedNetworkOrNull()
        if (nodeNet != null) {
            if (nodeNet != lastObservedNodeNetwork) {
                lastObservedNodeNetwork = nodeNet
                explicitNetworkOverride = null
            }
            return explicitNetworkOverride ?: nodeNet
        }
        return explicitNetworkOverride ?: _state.value.activeNetwork
    }

    private fun resolveCoinbaseMaturity(network: Network): Long {
        val chainInfo = nodeManager.state.value.chainInfo
        val reported = chainInfo?.coinbaseMaturity ?: 0L
        val chainMatches = chainInfo?.network?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Network.fromRpcName(it) == network }.getOrDefault(false) }
            ?: false
        return if (reported > 0L && chainMatches) {
            reported
        } else {
            NetworkParams.forNetwork(network).coinbaseMaturity
        }
    }

    private fun requireUnlockedSessionLocked(): UnlockedWalletSession =
        unlockedSession ?: throw IllegalStateException("Wallet is locked")

    private fun requireActiveRpcClient(): ScrupleRpcApi =
        nodeManager.activeClient.value ?: throw IllegalStateException("No active Scruple node configured")

    private fun replaceSessionLocked(next: UnlockedWalletSession) {
        val prev = unlockedSession
        if (prev !== next) {
            prev?.zeroize()
            unlockedSession = next
        }
    }

    private fun clearSessionLocked() {
        unlockedSession?.zeroize()
        unlockedSession = null
        (walletStore as? FileWalletStore)?.lockActiveWallet()
    }

    private inline fun <T> runCatchingCancelSafe(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    companion object {
        private const val MAX_UNCACHED_MEMPOOL_GET_TX = 50

        fun OutPointDto.toCore(): OutPoint = OutPoint(
            height = height,
            txIndex = txIndex,
            outIndex = outIndex,
        )

        fun OutputDto.toCore(): TxOutput = TxOutput(
            addrVersion = addrVersion,
            addrHash = addrHash.copyOf(),
            amount = amount,
        )

        fun UtxoDto.toCore(): Utxo = Utxo(
            txid = txid.copyOf(),
            output = output.toCore(),
            isCoinbase = isCoinbase,
        )

        fun SpendableUtxoDto.toCore(): SpendableUtxo = SpendableUtxo(
            outpoint = outpoint.toCore(),
            utxo = utxo.toCore(),
            mature = mature,
        )

        fun FeeRateTiers.toCore(): FeeRatePresets = FeeRatePresets(
            min = minGrPerByte,
            normal = normalGrPerByte,
            priority = priorityGrPerByte,
            mempoolTxs = mempoolTxCount,
        )
    }
}
