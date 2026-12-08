package com.scruple.wallet.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.scruple.wallet.ScrupleDestination
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.data.repository.AppContainer
import com.scruple.wallet.data.repository.MinerRepository
import com.scruple.wallet.data.repository.WalletRepository
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.data.settings.ThemeMode
import com.scruple.wallet.data.store.FileWalletStore
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.pow.MemoryGuard
import com.scruple.wallet.miner.pow.RandomXHasher
import com.scruple.wallet.network.node.EmbeddedNodeBackend
import com.scruple.wallet.network.node.EmbeddedNodeController
import com.scruple.wallet.network.node.NodeManager
import com.scruple.wallet.network.rpc.ScrupleRpcClient
import com.scruple.wallet.ui.coins.CoinsSegment
import com.scruple.wallet.ui.node.NodeConnectionBadge
import com.scruple.wallet.ui.node.NodeNetworkBadge
import com.scruple.wallet.ui.node.NodeProfileDraft
import com.scruple.wallet.ui.node.ThemeOption
import com.scruple.wallet.ui.wallet.ByoeSourceUi
import com.scruple.wallet.ui.wallet.RecipientValidationUi
import com.scruple.wallet.ui.wallet.WalletSheetMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var dsScope: CoroutineScope
    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        server = MockWebServer()
        server.start()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    @After
    fun tearDown() {
        dsScope.cancel()
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun createContainer(
        memoryAssessment: MemoryGuard.MemoryAssessment = MemoryGuard.assess(
            totalRamBytes = 8L * 1024L * 1024L * 1024L,
            availableRamBytes = 4L * 1024L * 1024L * 1024L,
            lowMemory = false,
        ),
        embeddedNodeController: EmbeddedNodeController? = null,
    ): Pair<AppContainer, MainViewModel> {
        val dsFile = tempFolder.newFile("vm_settings_${System.nanoTime()}.preferences_pb")
        dsFile.delete()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { dsFile },
        )
        val settingsRepo = SettingsRepository(dataStore)
        val nodeManager = NodeManager(
            store = settingsRepo,
            clientFactory = { profile -> ScrupleRpcClient(profile.toEndpointConfig()) },
            embeddedNodeController = embeddedNodeController,
        )
        val walletsDir = File(tempFolder.root, "wallets_${System.nanoTime()}").apply { mkdirs() }
        val walletStore = FileWalletStore(walletsDir = walletsDir, sqisignBackend = FakeSqisignBackend)
        val walletRepo = WalletRepository(
            walletStore = walletStore,
            nodeManager = nodeManager,
            settingsRepository = settingsRepo,
            sqisignBackend = FakeSqisignBackend,
        )
        val minerController = MinerController(hasherFactory = { FakeHasher() })
        val minerRepo = MinerRepository(
            nodeManager = nodeManager,
            walletRepository = walletRepo,
            settingsRepository = settingsRepo,
            minerController = minerController,
            appContext = null,
            useForegroundService = false,
        )
        val container = AppContainer(
            settingsRepository = settingsRepo,
            nodeManager = nodeManager,
            walletStore = walletStore,
            walletRepository = walletRepo,
            minerController = minerController,
            minerRepository = minerRepo,
        )
        val viewModel = MainViewModel(
            container = container,
            memoryAssessment = memoryAssessment,
            ioDispatcher = Dispatchers.IO,
            defaultDispatcher = Dispatchers.Default,
        )
        return container to viewModel
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            mainDispatcher.scheduler.runCurrent()
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out after ${timeoutMs}ms waiting for condition")
            }
            delay(15L)
        }
        mainDispatcher.scheduler.runCurrent()
    }

    @Test
    fun nodeProfileTestSaveSyncThemeAndFlagSecureWorkEndToEnd() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = Json.parseToJsonElement(request.body.readUtf8())
                    .jsonObject["method"]!!.jsonPrimitive.content
                return when (method) {
                    "info" -> okJson(
                        """{"height":55,"header_height":55,"tip_hash":"${"aa".repeat(32)}","genesis_hash":"a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b","mempool_len":1,"mempool_bytes":350,"utxo_count":10,"pruned_below_height":0,"next_target_bits":"0x1f0fffff","peers":["192.168.1.5:28333"],"connected_peers":1,"ban_count":0,"network":"testnet","coinbase_maturity":6,"block_reward":100000000,"dust_floor":5000,"txindex":true,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "mempool" -> okJson(
                        """{"count":1,"bytes":350,"txs":[{"txid":"${"11".repeat(32)}","fee":1050,"bytes":350,"fee_per_byte":3.0,"inputs":1,"outputs":2}]}"""
                    )
                    "peers" -> okJson(
                        """[{"id":1,"addr":"192.168.1.5:28333","advertised_addr":null,"direction":"outbound","best_height":55,"misbehavior_score":0,"connected_secs":30,"last_seen_secs":1,"rtt_ms":11}]"""
                    )
                    "ban_list", "dsproofs" -> okJson("[]")
                    "get_headers" -> okJson(
                        """{"tip_height":55,"headers":[{"height":55,"hash":"${"aa".repeat(32)}","prev_hash":"${"99".repeat(32)}","merkle_root":"${"22".repeat(32)}","timestamp":1796268600,"target_bits":"0x1f0fffff","nonce":9,"work":"${"00".repeat(32)}","tx_count":1,"bytes":126}]}"""
                    )
                    "add_peer" -> okJson("""{"peer":"192.168.1.9:28333","added":true}""")
                    else -> okJson("{}")
                }
            }
        }

        val (container, vm) = createContainer()
        container.initialize(seedDefaultNodeIfEmpty = false)

        val draft = NodeProfileDraft(
            name = "Testnet Mock",
            rpcUrl = server.url("/").toString(),
            cookieToken = "abcdef123456",
            network = NodeNetworkBadge.TESTNET,
        )

        // Test connection before saving
        vm.nodeActions.onTestProfile(draft)
        waitUntil { vm.nodeUiState.value.testConnectionResult != null }
        assertTrue(vm.nodeUiState.value.testConnectionResult!!.contains("Connected"))
        assertTrue(vm.nodeUiState.value.testConnectionResult!!.contains("#55"))

        // Save profile -> activates & syncs
        vm.nodeActions.onSaveProfile(draft)
        waitUntil {
            vm.nodeUiState.value.connectionStatus == NodeConnectionBadge.CONNECTED &&
                vm.nodeUiState.value.chainHeight == 55L
        }
        assertEquals(1, vm.nodeUiState.value.profiles.size)
        assertEquals(1, vm.nodeUiState.value.recentBlocks.size)
        assertEquals(3L, vm.nodeUiState.value.feeTiers.normalGrPerByte)
        assertEquals(4L, vm.nodeUiState.value.feeTiers.priorityGrPerByte)

        // Theme switching persists via SettingsRepository
        vm.nodeActions.onThemeChanged(ThemeOption.LIGHT)
        waitUntil { vm.themeMode.value == ThemeMode.LIGHT }
        assertEquals(ThemeOption.LIGHT, vm.nodeUiState.value.themeOption)

        // FLAG_SECURE toggle + forced true during sensitive Backup/Create sheets
        assertTrue(vm.requireFlagSecure.value)
        vm.nodeActions.onScreenCaptureProtectionChanged(false)
        waitUntil { !vm.requireFlagSecure.value }
        vm.walletActions.onOpenSheet(WalletSheetMode.CREATE)
        waitUntil { vm.requireFlagSecure.value }
        vm.walletActions.onDismissSheet()
        waitUntil { !vm.requireFlagSecure.value }
    }

    @Test
    fun createWalletSyncCoinControlSendAndMultisigNavigationWorkEndToEnd() = runBlocking {
        val activeAddrHashHex = AtomicReference<String?>(null)
        val broadcastCount = AtomicReference(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = Json.parseToJsonElement(request.body.readUtf8())
                    .jsonObject["method"]!!.jsonPrimitive.content
                return when (method) {
                    "info" -> okJson(
                        """{"height":20,"header_height":20,"tip_hash":"${"cc".repeat(32)}","genesis_hash":"a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b","mempool_len":0,"mempool_bytes":0,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1f0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"testnet","coinbase_maturity":6,"block_reward":100000000,"dust_floor":5000,"txindex":true,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "utxos" -> {
                        val h = activeAddrHashHex.get()
                        if (h != null && broadcastCount.get() == 0) {
                            val ints = HexCodec.decodeStrict(h).joinToString(",") { (it.toInt() and 0xFF).toString() }
                            val txidInts = List(32) { 7 }.joinToString(",")
                            okJson(
                                """[{"outpoint":{"height":5,"tx_index":0,"out_index":0},"utxo":{"txid":[$txidInts],"output":{"addr_version":1,"addr_hash":[$ints],"amount":100000000},"is_coinbase":true},"mature":true}]"""
                            )
                        } else {
                            okJson("[]")
                        }
                    }
                    "seen_addresses", "address_history", "peers", "ban_list", "dsproofs" -> okJson("[]")
                    "mempool" -> okJson("""{"count":0,"bytes":0,"txs":[]}""")
                    "get_headers" -> okJson("""{"tip_height":20,"headers":[]}""")
                    "submit_tx" -> {
                        broadcastCount.set(broadcastCount.get() + 1)
                        okJson("""{"txid":"${"ee".repeat(32)}","fee":682,"bytes":341,"fast_fluff":false}""")
                    }
                    else -> okJson("{}")
                }
            }
        }

        val (container, vm) = createContainer()
        container.initialize(seedDefaultNodeIfEmpty = false)

        // Connect node first
        vm.nodeActions.onSaveProfile(
            NodeProfileDraft(
                name = "Mock Testnet",
                rpcUrl = server.url("/").toString(),
                cookieToken = "tok123",
                network = NodeNetworkBadge.TESTNET,
            ),
        )
        waitUntil { vm.nodeUiState.value.connectionStatus == NodeConnectionBadge.CONNECTED }

        // Create wallet with BYOE Dice + OS RNG mix
        vm.walletActions.onOpenSheet(WalletSheetMode.CREATE)
        vm.walletActions.onOnboardingNameChanged("main-vault")
        vm.walletActions.onByoeSourceSelected(ByoeSourceUi.DICE_ROLLS)
        vm.walletActions.onByoeAppendToken("6")
        vm.walletActions.onByoeAppendToken("2")
        waitUntil { vm.walletUiState.value.onboardingState.byoeStatus.ready }

        vm.walletActions.onCreateWalletSubmit()
        waitUntil { vm.walletUiState.value.activeSheet == WalletSheetMode.BACKUP }
        assertEquals(24, vm.walletUiState.value.onboardingState.backupWords.size)
        vm.walletActions.onBackupConfirmed()
        waitUntil { vm.walletUiState.value.activeSheet == WalletSheetMode.NONE }

        // Fund wallet #0 address on mock server and trigger rescan
        val addr0Record = container.walletRepository.state.value.activeWallet!!.keys.first()
        activeAddrHashHex.set(addr0Record.addrHashHex)
        vm.walletActions.onRescanWallet()
        waitUntil { vm.walletUiState.value.balance.spendableGrains == 100_000_000L }
        assertEquals(1, vm.coinsUiState.value.utxos.size)

        // Verify legacy xsl1:<hex> address labels (e.g. from ReceiveSheet / mining payout) resolve on UtxoItemUi
        container.walletRepository.setLabel(addr0Record.address, "Mining Vault #0").getOrThrow()
        waitUntil { vm.coinsUiState.value.utxos.first().label == "Mining Vault #0" }

        // Select UTXO on Coins tab -> Send Selected -> switches to Wallet tab + opens SendSheet
        val opKey = vm.coinsUiState.value.utxos.first().outpointKey
        vm.coinsActions.onToggleUtxoSelection(opKey)
        vm.coinsActions.onSendSelectedUtxos()
        waitUntil {
            vm.selectedDestination.value == ScrupleDestination.WALLET &&
                vm.walletUiState.value.activeSheet == WalletSheetMode.SEND &&
                vm.walletUiState.value.sendState.useCoinControl
        }

        // Fill valid Testnet recipient & amount -> live preview -> 2-step confirm -> broadcast!
        val recipientAddr = AddressCodec.formatBech32m(
            Network.TESTNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            ByteArray(32) { 0x42 },
        )
        vm.walletActions.onSendRecipientChanged(recipientAddr)
        vm.walletActions.onSendAmountChanged("0.5")
        waitUntil { vm.walletUiState.value.sendState.canReview }
        assertEquals(RecipientValidationUi.VALID_V1_SINGLE_SIG, vm.walletUiState.value.sendState.recipientValidation)
        assertNotNull(vm.walletUiState.value.sendState.preview)

        vm.walletActions.onSendReviewClicked()
        waitUntil { vm.walletUiState.value.sendState.showConfirmStep }
        vm.walletActions.onSendBroadcastConfirmed()
        waitUntil { broadcastCount.get() == 1 && vm.walletUiState.value.activeSheet == WalletSheetMode.NONE }
        assertEquals(ScrupleDestination.COINS, vm.selectedDestination.value)
        assertEquals(CoinsSegment.ACTIVITY, vm.coinsUiState.value.activeSegment)

        // Multisig vault creation + Fund Vault navigates to SendSheet pre-filled with xsl2 vault address
        val pk1 = container.walletRepository.state.value.activeWallet!!.keys.first().pubkeyHex
        val pk2 = HexCodec.encode(FakeSqisignBackend.keypairFromSeed32(ByteArray(32) { 9 }).first)
        vm.coinsActions.onOpenCreateVaultSheet()
        vm.coinsActions.onMultisigThresholdChanged(2)
        vm.coinsActions.onMultisigPubkeysInputChanged("$pk1\n$pk2")
        vm.coinsActions.onMultisigDeriveVault()
        waitUntil { vm.coinsUiState.value.multisig.activeVault != null }
        val vaultAddr = vm.coinsUiState.value.multisig.activeVault!!.vaultAddress
        assertTrue(vaultAddr.startsWith("txsl1z"))

        vm.coinsActions.onMultisigFundVault(vaultAddr)
        waitUntil {
            vm.selectedDestination.value == ScrupleDestination.WALLET &&
                vm.walletUiState.value.activeSheet == WalletSheetMode.SEND &&
                vm.walletUiState.value.sendState.recipientInput == vaultAddr
        }
    }

    @Test
    fun minerActionsPersistPreferencesAndRespectRamGate() = runBlocking {
        // Low-RAM device (4 GB) -> Full-Memory toggle must be blocked cleanly
        val lowRam = MemoryGuard.assess(
            totalRamBytes = 4L * 1024L * 1024L * 1024L,
            availableRamBytes = 1_500L * 1024L * 1024L,
            lowMemory = false,
        )
        val (container, vm) = createContainer(memoryAssessment = lowRam)
        container.initialize(seedDefaultNodeIfEmpty = false)

        vm.minerActions.onThreadsChanged(3)
        vm.minerActions.onRequireChargingChanged(false)
        vm.minerActions.onPauseOnThermalChanged(false)
        vm.minerActions.onFullMemoryChanged(true) // gated by 4 GB RAM!

        waitUntil {
            vm.minerUiState.value.threads == 3 &&
                !vm.minerUiState.value.requireCharging &&
                !vm.minerUiState.value.pauseOnThermalThrottle
        }
        assertFalse(vm.minerUiState.value.pauseOnThermalThrottle)
        assertFalse("Full-Memory must stay disabled on 4 GB RAM device", vm.minerUiState.value.fullMemoryRequested)
        assertFalse(vm.minerUiState.value.fullMemorySupported)
    }

    @Test
    fun oneTapTestnetSwitchOfflineReencodesAllSurfacesAndRejectsWrongNetworkSend() = runBlocking {
        val mainnetAddrHash = AtomicReference<String?>(null)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = Json.parseToJsonElement(request.body.readUtf8())
                    .jsonObject["method"]!!.jsonPrimitive.content
                return when (method) {
                    "info" -> okJson(
                        """{"height":50,"header_height":50,"tip_hash":"${"11".repeat(32)}","genesis_hash":"d8e64c7500b36853a63af1ce775ab29f8cd748670388ce232f5894d8590da512","mempool_len":0,"mempool_bytes":0,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1e0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"mainnet","coinbase_maturity":24,"block_reward":100000000,"dust_floor":5000,"txindex":true,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "utxos" -> {
                        val h = mainnetAddrHash.get()
                        if (h != null) {
                            val ints = HexCodec.decodeStrict(h).joinToString(",") { (it.toInt() and 0xFF).toString() }
                            val txidInts = List(32) { 3 }.joinToString(",")
                            okJson(
                                """[{"outpoint":{"height":5,"tx_index":0,"out_index":0},"utxo":{"txid":[$txidInts],"output":{"addr_version":1,"addr_hash":[$ints],"amount":100000000},"is_coinbase":true},"mature":true}]"""
                            )
                        } else {
                            okJson("[]")
                        }
                    }
                    "seen_addresses", "address_history", "peers", "ban_list", "dsproofs" -> okJson("[]")
                    "mempool" -> okJson("""{"count":0,"bytes":0,"txs":[]}""")
                    "get_headers" -> okJson("""{"tip_height":50,"headers":[]}""")
                    else -> okJson("{}")
                }
            }
        }

        val (container, vm) = createContainer()
        // Seed default profiles (Mainnet + Testnet localhost)
        container.initialize(seedDefaultNodeIfEmpty = true)
        waitUntil { vm.nodeUiState.value.profiles.size == 2 }
        assertTrue(vm.nodeUiState.value.profiles.any { it.network == NodeNetworkBadge.TESTNET })

        // Point Mainnet profile to MockWebServer, create wallet, sync Mainnet UTXO, derive multisig vault
        vm.nodeActions.onSaveProfile(
            NodeProfileDraft(
                id = "localhost-mainnet",
                name = "Mainnet Mock",
                rpcUrl = server.url("/").toString(),
                cookieToken = "main-tok",
                network = NodeNetworkBadge.MAINNET,
            ),
        )
        waitUntil { vm.nodeUiState.value.connectionStatus == NodeConnectionBadge.CONNECTED }

        container.walletRepository.createWallet(name = "multi-net-wallet", passphrase = null).getOrThrow()
        val key0 = container.walletRepository.state.value.activeWallet!!.keys.first()
        mainnetAddrHash.set(key0.addrHashHex)
        container.walletRepository.syncWallet().getOrThrow()
        waitUntil {
            vm.walletUiState.value.balance.spendableGrains == 100_000_000L &&
                vm.walletUiState.value.receiveState.bech32mAddress.startsWith("xsl1p") &&
                vm.minerUiState.value.activePayoutAddress?.startsWith("xsl1p") == true
        }
        assertEquals("MAINNET", vm.walletUiState.value.networkLabel)
        assertEquals("MAINNET", vm.walletUiState.value.receiveState.networkLabel)
        assertEquals("MAINNET", vm.minerUiState.value.networkLabel)

        val pk2 = HexCodec.encode(FakeSqisignBackend.keypairFromSeed32(ByteArray(32) { 12 }).first)
        vm.coinsActions.onMultisigThresholdChanged(2)
        vm.coinsActions.onMultisigPubkeysInputChanged("${key0.pubkeyHex}\n$pk2")
        vm.coinsActions.onMultisigDeriveVault()
        waitUntil { vm.coinsUiState.value.multisig.activeVault?.vaultAddress?.startsWith("xsl1z") == true }

        // 1-tap switch to TESTNET while Testnet node (127.0.0.1:28332) is OFFLINE!
        vm.walletActions.onSelectNetwork("TESTNET")
        waitUntil {
            vm.walletUiState.value.networkLabel == "TESTNET" &&
                vm.walletUiState.value.receiveState.networkLabel == "TESTNET" &&
                vm.walletUiState.value.receiveState.bech32mAddress.startsWith("txsl1p") &&
                vm.minerUiState.value.networkLabel == "TESTNET" &&
                vm.minerUiState.value.activePayoutAddress?.startsWith("txsl1p") == true &&
                vm.nodeUiState.value.activeProfile?.network == NodeNetworkBadge.TESTNET &&
                vm.coinsUiState.value.utxos.isEmpty() &&
                vm.coinsUiState.value.multisig.activeVault?.vaultAddress?.startsWith("txsl1z") == true
        }
        assertEquals("TESTNET", vm.walletUiState.value.sendState.networkLabel)
        assertEquals(0L, vm.walletUiState.value.balance.spendableGrains)
        assertTrue(vm.coinsUiState.value.addresses.first().address.startsWith("txsl1p"))

        // On Testnet, pasting a Mainnet xsl1... address MUST produce WRONG_NETWORK (never green valid!)
        val mainnetAddr = AddressCodec.formatBech32m(
            Network.MAINNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            ByteArray(32) { 0x24 },
        )
        val testnetAddr = AddressCodec.formatBech32m(
            Network.TESTNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            ByteArray(32) { 0x24 },
        )
        vm.walletActions.onOpenSheet(WalletSheetMode.SEND)
        vm.walletActions.onSendRecipientChanged(mainnetAddr)
        waitUntil { vm.walletUiState.value.sendState.recipientValidation == RecipientValidationUi.WRONG_NETWORK }
        assertFalse(vm.walletUiState.value.sendState.canReview)

        // Pasting a Testnet txsl1... address produces VALID_V1_SINGLE_SIG
        vm.walletActions.onSendRecipientChanged(testnetAddr)
        waitUntil { vm.walletUiState.value.sendState.recipientValidation == RecipientValidationUi.VALID_V1_SINGLE_SIG }

        // 1-tap switch to DEVNET on Node tab creates & activates Devnet localhost profile and re-encodes to dxsl1...
        vm.nodeActions.onSelectNetwork(NodeNetworkBadge.DEVNET)
        waitUntil {
            vm.walletUiState.value.networkLabel == "DEVNET" &&
                vm.walletUiState.value.receiveState.bech32mAddress.startsWith("dxsl1p") &&
                vm.coinsUiState.value.multisig.activeVault?.vaultAddress?.startsWith("dxsl1z") == true &&
                vm.nodeUiState.value.activeProfile?.network == NodeNetworkBadge.DEVNET
        }
    }

    @Test
    fun embeddedNodeStatusAndRestartActionWorkThroughMainViewModel() = runBlocking {
        val starts = AtomicReference(0)
        val activeCookie = AtomicReference("")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = Json.parseToJsonElement(request.body.readUtf8())
                    .jsonObject["method"]!!.jsonPrimitive.content
                return when (method) {
                    "info" -> okJson(
                        """{"height":8,"header_height":8,"tip_hash":"${"aa".repeat(32)}","genesis_hash":"a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b","mempool_len":0,"mempool_bytes":0,"utxo_count":0,"pruned_below_height":0,"next_target_bits":"0x1f0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"testnet","coinbase_maturity":6,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "mempool" -> okJson("""{"count":0,"bytes":0,"txs":[]}""")
                    "peers", "ban_list", "dsproofs" -> okJson("[]")
                    "get_headers" -> okJson("""{"tip_height":8,"headers":[]}""")
                    else -> okJson("{}")
                }
            }
        }
        val fakeBackend = object : EmbeddedNodeBackend {
            @Volatile private var running = false
            @Volatile private var net: String? = null
            override fun isAvailable(): Boolean = true
            override fun startNode(network: String, dataDir: String, rpcPort: Int, p2pPort: Int, pruneBlocks: Int): String {
                val n = starts.get() + 1
                starts.set(n)
                running = true
                net = network
                val tok = "embedded_tok_$n"
                activeCookie.set(tok)
                return tok
            }
            override fun stopNode() { running = false }
            override fun isRunning(): Boolean = running
            override fun getActiveNetwork(): String? = net
            override fun getRpcPort(): Int = server.port
            override fun getRpcCookie(): String? = activeCookie.get()
            override fun getLastError(): String? = null
        }

        val controller = EmbeddedNodeController(
            baseDataDir = File(tempFolder.root, "vm_embedded_node"),
            backend = fakeBackend,
        )
        val (container, vm) = createContainer(embeddedNodeController = controller)
        container.initialize(seedDefaultNodeIfEmpty = true)

        vm.nodeActions.onSaveProfile(
            NodeProfileDraft(
                name = "Phone Testnet",
                network = NodeNetworkBadge.TESTNET,
                isEmbedded = true,
            ),
        )
        waitUntil {
            vm.nodeUiState.value.isEmbeddedNode &&
                vm.nodeUiState.value.connectionStatus == NodeConnectionBadge.CONNECTED &&
                vm.nodeUiState.value.embeddedNodeStatus?.contains("On-Phone Node") == true
        }
        val startsBeforeRestart = starts.get()
        vm.nodeActions.onRestartEmbeddedNode()
        waitUntil { starts.get() > startsBeforeRestart && !vm.nodeUiState.value.isSyncingNow }
        assertTrue(vm.nodeUiState.value.isEmbeddedNode)
    }

    @Test
    fun minerOpenWalletCtaRoutesToCreateOrUnlockSheet() = runBlocking {
        val (container, vm) = createContainer()
        container.initialize(seedDefaultNodeIfEmpty = false)

        // 1. No wallets exist -> label is "Create Wallet", onOpenWallet navigates to WALLET + opens CREATE
        vm.selectDestination(ScrupleDestination.MINER)
        waitUntil {
            !vm.minerUiState.value.walletReady &&
                vm.minerUiState.value.walletActionLabel == "Create Wallet"
        }
        vm.minerActions.onOpenWallet()
        waitUntil {
            vm.selectedDestination.value == ScrupleDestination.WALLET &&
                vm.walletUiState.value.activeSheet == WalletSheetMode.CREATE
        }

        // 2. Encrypted wallet exists and is locked -> label is "Unlock Wallet", onOpenWallet navigates to WALLET + opens UNLOCK
        container.walletRepository.createWallet(name = "locked-vault", passphrase = "correct-password").getOrThrow()
        container.walletRepository.lockWallet()
        vm.walletActions.onDismissSheet()
        vm.selectDestination(ScrupleDestination.MINER)
        waitUntil {
            !vm.minerUiState.value.walletReady &&
                vm.minerUiState.value.walletActionLabel == "Unlock Wallet"
        }
        vm.minerActions.onOpenWallet()
        waitUntil {
            vm.selectedDestination.value == ScrupleDestination.WALLET &&
                vm.walletUiState.value.activeSheet == WalletSheetMode.UNLOCK &&
                vm.walletUiState.value.onboardingState.unlockTarget?.name == "locked-vault"
        }
    }

    @Test
    fun sendScanQrOpensScannerAndPopulatesRecipientAndAmount() = runBlocking {
        val (container, vm) = createContainer()
        container.initialize(seedDefaultNodeIfEmpty = true)

        vm.walletActions.onSelectNetwork("TESTNET")
        waitUntil { vm.walletUiState.value.networkLabel == "TESTNET" }

        vm.walletActions.onOpenSheet(WalletSheetMode.SEND)
        assertFalse(vm.showQrScanner.value)

        // Tapping Scan QR opens QrScannerDialog
        vm.walletActions.onSendScanQr()
        assertTrue(vm.showQrScanner.value)

        // Dismiss closes scanner cleanly
        vm.onQrScannerDismissed()
        assertFalse(vm.showQrScanner.value)

        // Scanning a scruple:<txsl1...>?amount=1.5 URI closes scanner and populates recipient + amount
        val testnetAddr = AddressCodec.formatBech32m(
            Network.TESTNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            ByteArray(32) { 0x33 },
        )
        vm.walletActions.onSendScanQr()
        assertTrue(vm.showQrScanner.value)

        vm.onQrCodeScanned("scruple:$testnetAddr?amount=1.5")
        waitUntil {
            !vm.showQrScanner.value &&
                vm.walletUiState.value.sendState.recipientInput == testnetAddr &&
                vm.walletUiState.value.sendState.amountInput == "1.5" &&
                vm.walletUiState.value.sendState.recipientValidation == RecipientValidationUi.VALID_V1_SINGLE_SIG
        }
    }

    @Test
    fun unconfirmedChangeIncomingAndMempoolActivityPropagateToUiStates() = runBlocking {
        val walletAddrHash = AtomicReference<String?>(null)
        val mempoolReceivedTxid = "99".repeat(32)
        val broadcastTxid = AtomicReference<String?>(null)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val bodyJson = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val method = bodyJson["method"]!!.jsonPrimitive.content
                val h = walletAddrHash.get() ?: "aa".repeat(32)
                return when (method) {
                    "info" -> okJson(
                        """{"height":50,"header_height":50,"tip_hash":"${"aa".repeat(32)}","genesis_hash":"a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b","mempool_len":1,"mempool_bytes":341,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1f0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"testnet","coinbase_maturity":6,"block_reward":100000000,"dust_floor":5000,"txindex":true,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "utxos" -> {
                        val ints = HexCodec.decodeStrict(h).joinToString(",") { (it.toInt() and 0xFF).toString() }
                        val txidInts = List(32) { 5 }.joinToString(",")
                        okJson(
                            """[{"outpoint":{"height":10,"tx_index":0,"out_index":0},"utxo":{"txid":[$txidInts],"output":{"addr_version":1,"addr_hash":[$ints],"amount":1000000000},"is_coinbase":false},"mature":true}]"""
                        )
                    }
                    "address_history" -> {
                        // 1 incoming unconfirmed mempool payment (+2.5 XSL) + 6 confirmed historical txs
                        val confirmedItems = (1..6).joinToString(",") { idx ->
                            """{"txid":"${"%064x".format(idx)}","direction":"received","amount":100000000,"fee":341,"block_height":${40 - idx},"timestamp":${1796260000 - idx * 300},"confirmations":${10 + idx},"coinbase":false,"wallet_outputs":[{"out_index":0,"addr_hash":"$h","amount":100000000}],"wallet_inputs":[],"external_outputs":[],"raw_hex":""}"""
                        }
                        val mempoolIncoming =
                            """{"txid":"$mempoolReceivedTxid","direction":"received","amount":250000000,"fee":341,"block_height":null,"timestamp":null,"confirmations":0,"coinbase":false,"wallet_outputs":[{"out_index":0,"addr_hash":"$h","amount":250000000}],"wallet_inputs":[],"external_outputs":[],"raw_hex":""}"""
                        // Intentionally place confirmed items first in JSON to verify MainViewModel partitions unconfirmed strictly to top!
                        okJson("[$confirmedItems,$mempoolIncoming]")
                    }
                    "seen_addresses", "peers", "ban_list", "dsproofs" -> okJson("[]")
                    "mempool" -> okJson("""{"count":1,"bytes":341,"txs":[{"txid":"$mempoolReceivedTxid","fee":341,"bytes":341,"fee_per_byte":1.0,"inputs":1,"outputs":2}]}""")
                    "get_headers" -> okJson("""{"tip_height":50,"headers":[]}""")
                    "submit_tx" -> {
                        val txHex = bodyJson["params"]!!.jsonObject["tx_hex"]!!.jsonPrimitive.content
                        val tx = com.scruple.wallet.core.model.Transaction.fromBytes(HexCodec.decodeStrict(txHex))
                        val idHex = HexCodec.encode(tx.txid())
                        broadcastTxid.set(idHex)
                        okJson("""{"txid":"$idHex","fee":682,"bytes":${txHex.length / 2},"fast_fluff":false}""")
                    }
                    else -> okJson("{}")
                }
            }
        }

        val (container, vm) = createContainer()
        container.initialize(seedDefaultNodeIfEmpty = false)
        vm.nodeActions.onSaveProfile(
            NodeProfileDraft(
                name = "Testnet Mempool Mock",
                rpcUrl = server.url("/").toString(),
                cookieToken = "tok",
                network = NodeNetworkBadge.TESTNET,
            ),
        )
        waitUntil { vm.nodeUiState.value.connectionStatus == NodeConnectionBadge.CONNECTED }

        container.walletRepository.createWallet(name = "mempool-wallet", passphrase = null).getOrThrow()
        walletAddrHash.set(container.walletRepository.state.value.activeWallet!!.keys.first().addrHashHex)
        container.walletRepository.syncWallet().getOrThrow()

        // 1. Incoming unconfirmed payment propagates to balance + sits strictly at top of Recent & Coins Activity
        waitUntil {
            vm.walletUiState.value.balance.unconfirmedReceivedGrains == 250_000_000L &&
                vm.walletUiState.value.recentActivity.firstOrNull()?.txidHex == mempoolReceivedTxid
        }
        assertFalse(vm.walletUiState.value.recentActivity.first().confirmed)
        assertEquals(mempoolReceivedTxid, vm.coinsUiState.value.activityRows.first().txidHex)
        assertEquals(1, vm.walletUiState.value.balance.unconfirmedTxCount)

        // 2. Spend 1.0 XSL from the 10.0 XSL UTXO -> returning ~8.999 XSL change immediately appears!
        val recipient = AddressCodec.formatBech32m(
            Network.TESTNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            ByteArray(32) { 0x77 },
        )
        vm.walletActions.onOpenSheet(WalletSheetMode.SEND)
        vm.walletActions.onSendRecipientChanged(recipient)
        vm.walletActions.onSendAmountChanged("1.0")
        waitUntil { vm.walletUiState.value.sendState.canReview }
        vm.walletActions.onSendReviewClicked()
        vm.walletActions.onSendBroadcastConfirmed()

        waitUntil {
            broadcastTxid.get() != null &&
                vm.walletUiState.value.balance.unconfirmedChangeGrains > 800_000_000L &&
                vm.walletUiState.value.balance.unconfirmedTxCount == 2
        }
        val bal = vm.walletUiState.value.balance
        assertEquals(250_000_000L, bal.unconfirmedReceivedGrains)
        assertEquals(bal.unconfirmedChangeGrains + bal.unconfirmedReceivedGrains, bal.unconfirmedIncomingGrains)
        assertEquals(bal.spendableGrains + bal.unconfirmedIncomingGrains, bal.estimatedAfterConfirmGrains)

        // Both unconfirmed rows MUST sit strictly above all confirmed rows in BOTH Wallet recentActivity and Coins activityRows!
        val recent = vm.walletUiState.value.recentActivity
        assertTrue(recent.size >= 2)
        assertFalse(recent[0].confirmed)
        assertFalse(recent[1].confirmed)
        assertTrue(recent.drop(2).all { it.confirmed })

        val allRows = vm.coinsUiState.value.activityRows
        assertFalse(allRows[0].confirmed)
        assertFalse(allRows[1].confirmed)
        assertTrue(allRows.drop(2).all { it.confirmed })
    }

    @Test
    fun openPoolProfileCreationDoesNotRequireRpcNode() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = okJson("{}")
        }
        val (container, vm) = createContainer()
        container.initialize(seedDefaultNodeIfEmpty = false)
        container.walletRepository.createWallet(name = "pool-wallet", passphrase = null).getOrThrow()
        waitUntil { vm.minerUiState.value.walletReady }

        // Default savedPools must be empty (zero pool lock-in)
        assertTrue(vm.minerUiState.value.savedPools.isEmpty())

        vm.minerActions.onOpenAddPool()
        waitUntil { vm.minerUiState.value.poolEditor.isVisible }

        vm.minerActions.onPoolEditorNameChanged("Self-Hosted Pool")
        vm.minerActions.onPoolEditorUrlChanged("wss://my-pool.example.com/ws")
        vm.minerActions.onPoolEditorWorkerChanged("galaxy-s25")
        vm.minerActions.onSavePoolEditor()

        waitUntil { vm.minerUiState.value.savedPools.size == 1 && !vm.minerUiState.value.poolEditor.isVisible }

        val minerState = vm.minerUiState.value
        assertEquals(MinerTargetMode.POOL, minerState.targetMode)
        assertEquals("Self-Hosted Pool", minerState.activePool?.name)
        assertFalse(minerState.nodeConnected)
        assertTrue("Pool mining must be startable without an active RPC node", minerState.canStartMining)

        // Visualizer tab renders cleanly even offline
        vm.selectDestination(ScrupleDestination.VISUALIZER)
        waitUntil { vm.selectedDestination.value == ScrupleDestination.VISUALIZER }
        assertEquals("Offline", vm.visualizerUiState.value.dataSourceLabel)
    }

    @Test
    fun poolRestTelemetryPopulatesMinPayoutAndMinerWorkersWhenPublicListRedacted() = runBlocking {
        val poolServer = MockWebServer()
        val addrHashHex = "33".repeat(32)
        val poolPayoutAddr = AddressCodec.formatBech32m(
            Network.TESTNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            HexCodec.decodeStrict(addrHashHex),
        )
        poolServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/v1/stats") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "pool_name": "Redacted Public Pool",
                          "network": "testnet",
                          "fee_bps": 100,
                          "coinbase_maturity": 24,
                          "min_payout_grains": 10000000,
                          "height": 42,
                          "active_workers": 3,
                          "unique_miners_connected": 2,
                          "pool_hashrate_hps": 2400.0,
                          "round_shares": 12,
                          "blocks_found": 1,
                          "blocks_confirmed": 1,
                          "total_paid_grains": 99000000,
                          "active_worker_list": []
                        }
                        """.trimIndent(),
                    )
                    path.startsWith("/api/v1/miner/") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "found": true,
                          "account": {
                            "address": "$poolPayoutAddr",
                            "pending_grains": 3400000,
                            "paid_grains": 0,
                            "accepted_shares": 7,
                            "rejected_shares": 0,
                            "best_difficulty": 512,
                            "blocks_found": 0
                          },
                          "active_workers": [
                            {
                              "worker_id": "w-mob",
                              "address_short": "txsl1p...00000",
                              "worker_name": "pixel-9",
                              "reported_hps": 185.0,
                              "share_difficulty": 256,
                              "best_difficulty": 512
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        poolServer.start()
        try {
            val (container, vm) = createContainer()
            container.initialize(seedDefaultNodeIfEmpty = false)
            vm.walletActions.onSelectNetwork("TESTNET")
            waitUntil { vm.minerUiState.value.networkLabel == "TESTNET" }

            val poolHttpUrl = poolServer.url("/ws").toString().replaceFirst("http://", "ws://")
            vm.minerActions.onOpenAddPool()
            waitUntil { vm.minerUiState.value.poolEditor.isVisible }
            vm.minerActions.onPoolEditorNameChanged("Redacted Public Pool")
            vm.minerActions.onPoolEditorUrlChanged(poolHttpUrl)
            vm.minerActions.onPoolEditorWorkerChanged("pixel-9")
            vm.minerActions.onPoolEditorCustomAddressChanged(poolPayoutAddr)
            vm.minerActions.onSavePoolEditor()

            waitUntil {
                vm.minerUiState.value.poolMinPayoutGrains == 10_000_000uL &&
                    vm.minerUiState.value.poolPendingGrains == 3_400_000uL &&
                    vm.visualizerUiState.value.poolWorkers.any { it.workerName == "pixel-9" }
            }
            assertEquals(10_000_000L, vm.visualizerUiState.value.poolMinPayoutGrains)
            assertEquals(3_400_000L, vm.visualizerUiState.value.poolPendingGrains)
            assertEquals(1, vm.visualizerUiState.value.poolWorkers.size)
            assertEquals("pixel-9", vm.visualizerUiState.value.poolWorkers.first().workerName)
        } finally {
            runCatching { poolServer.shutdown() }
        }
    }

    private fun okJson(resultJson: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody("""{"ok":true,"result":$resultJson}""")

    private object FakeSqisignBackend : SqisignBackend {
        override fun isAvailable(): Boolean = true

        override fun keypairFromSeed32(seed32: ByteArray): Pair<ByteArray, ByteArray> {
            val pk = ByteArray(ScrupleConstants.PK_LEN)
            val sk = ByteArray(ScrupleConstants.SK_LEN)
            val h1 = Blake3.domainHash("fake-pk-1", seed32)
            val h2 = Blake3.domainHash("fake-pk-2", seed32)
            val h3 = Blake3.domainHash("fake-pk-3", seed32)
            System.arraycopy(h1, 0, pk, 0, 32)
            System.arraycopy(h2, 0, pk, 32, 32)
            System.arraycopy(h3, 0, pk, 64, 19)
            System.arraycopy(pk, 0, sk, 0, pk.size)
            System.arraycopy(seed32, 0, sk, pk.size, 32)
            return pk to sk
        }

        override fun sign(secretKey: ByteArray, message: ByteArray): ByteArray {
            val pk = secretKey.copyOfRange(0, ScrupleConstants.PK_LEN)
            val tag = Blake3.domainHash("fake-sig", pk, message)
            return ByteArray(ScrupleConstants.SIG_LEN).also { sig ->
                System.arraycopy(tag, 0, sig, 0, 32)
            }
        }

        override fun verify(pubkey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
            if (pubkey.size != ScrupleConstants.PK_LEN || signature.size != ScrupleConstants.SIG_LEN) return false
            val expected = Blake3.domainHash("fake-sig", pubkey, message)
            return signature.copyOfRange(0, 32).contentEquals(expected)
        }
    }

    private class FakeHasher : RandomXHasher {
        override var isFullMemory: Boolean = false
            private set
        override val isJitActive: Boolean = true
        override var currentSeedHash: ByteArray? = null
            private set

        override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
            currentSeedHash = seedHash.copyOf()
            isFullMemory = fullMemory
        }

        override fun hash(input: ByteArray): ByteArray = ByteArray(32)
        override fun close() {}
    }
}
