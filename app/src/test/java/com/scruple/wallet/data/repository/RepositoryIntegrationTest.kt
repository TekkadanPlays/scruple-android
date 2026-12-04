package com.scruple.wallet.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.Block
import com.scruple.wallet.core.model.BlockHeader
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.TxBump
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.NetworkParams
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.core.tx.Sighash
import com.scruple.wallet.data.settings.MinerPreferences
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.data.store.FileWalletStore
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.miner.pow.RandomXHasher
import com.scruple.wallet.network.node.ConnectionStatus
import com.scruple.wallet.network.node.EmbeddedNodeBackend
import com.scruple.wallet.network.node.EmbeddedNodeController
import com.scruple.wallet.network.node.EmbeddedNodeStatus
import com.scruple.wallet.network.node.NetworkType
import com.scruple.wallet.network.node.NodeManager
import com.scruple.wallet.network.node.NodeMode
import com.scruple.wallet.network.node.NodeProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class RepositoryIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var mockServer: MockWebServer

    @Before
    fun setUp() {
        dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        mockServer = MockWebServer()
    }

    @After
    fun tearDown() {
        runCatching { mockServer.shutdown() }
        dataStoreScope.cancel()
    }

    // -----------------------------------------------------------------------
    // Deterministic Fake SQIsign Backend (fast for multi-key/gap-limit tests)
    // -----------------------------------------------------------------------

    private class DeterministicFakeSqisign : SqisignBackend {
        private val counter = AtomicInteger(1)

        override fun isAvailable(): Boolean = true

        override fun generateKeypair(): Pair<ByteArray, ByteArray> {
            val seed = ByteArray(32)
            val c = counter.getAndIncrement()
            seed[0] = (c and 0xFF).toByte()
            seed[1] = ((c ushr 8) and 0xFF).toByte()
            return keypairFromSeed32(seed)
        }

        override fun keypairFromSeed32(seed32: ByteArray): Pair<ByteArray, ByteArray> {
            require(seed32.size == 32)
            val pk = expandBytes("fake-sqisign-pk", seed32, ScrupleConstants.PK_LEN)
            val sk = ByteArray(ScrupleConstants.SK_LEN)
            System.arraycopy(pk, 0, sk, 0, ScrupleConstants.PK_LEN)
            System.arraycopy(seed32, 0, sk, ScrupleConstants.PK_LEN, 32)
            return pk to sk
        }

        override fun sign(secretKey: ByteArray, message: ByteArray): ByteArray {
            val pk = secretKey.copyOfRange(0, ScrupleConstants.PK_LEN)
            return expandBytes("fake-sqisign-sig", pk + message, ScrupleConstants.SIG_LEN)
        }

        override fun verify(pubkey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
            if (pubkey.size != ScrupleConstants.PK_LEN || signature.size != ScrupleConstants.SIG_LEN) {
                return false
            }
            val expected = expandBytes("fake-sqisign-sig", pubkey + message, ScrupleConstants.SIG_LEN)
            return expected.contentEquals(signature)
        }

        private fun expandBytes(domain: String, input: ByteArray, len: Int): ByteArray {
            val out = ByteArray(len)
            var offset = 0
            var block = 0
            while (offset < len) {
                val h = Blake3.domainHash("$domain-$block", input)
                val take = minOf(h.size, len - offset)
                System.arraycopy(h, 0, out, offset, take)
                offset += take
                block++
            }
            return out
        }
    }

    private class WinningFakeRandomXHasher(
        private val winOnFirstHash: Boolean = true,
    ) : RandomXHasher {
        override var isFullMemory: Boolean = false
            private set
        override var isJitActive: Boolean = false
            private set
        override var currentSeedHash: ByteArray? = null
            private set
        var closed: Boolean = false
            private set

        override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
            currentSeedHash = seedHash.copyOf()
            isFullMemory = fullMemory
        }

        override fun hash(input: ByteArray): ByteArray {
            return if (winOnFirstHash) {
                ByteArray(32) // 0x00..00 beats every non-zero target immediately
            } else {
                ByteArray(32) { 0xFF.toByte() }
            }
        }

        override fun close() {
            closed = true
        }
    }

    private fun createContainer(
        walletsDir: File = tempFolder.newFolder("wallets-${System.nanoTime()}"),
        prefsFile: File = File(tempFolder.root, "settings-${System.nanoTime()}.preferences_pb"),
        sqisignBackend: SqisignBackend = DeterministicFakeSqisign(),
        hasherFactory: () -> RandomXHasher = { WinningFakeRandomXHasher() },
        scope: CoroutineScope = dataStoreScope,
    ): AppContainer {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { prefsFile },
        )
        val settingsRepository = SettingsRepository(dataStore)
        val nodeManager = NodeManager(store = settingsRepository)
        val walletStore = FileWalletStore(walletsDir = walletsDir, sqisignBackend = sqisignBackend)
        val walletRepository = WalletRepository(
            walletStore = walletStore,
            nodeManager = nodeManager,
            settingsRepository = settingsRepository,
            sqisignBackend = sqisignBackend,
            clockEpochMs = { 1_796_256_500_000L },
        )
        val minerController = MinerController(hasherFactory = hasherFactory)
        val minerRepository = MinerRepository(
            nodeManager = nodeManager,
            walletRepository = walletRepository,
            settingsRepository = settingsRepository,
            minerController = minerController,
            appContext = null,
            useForegroundService = false,
        )
        return AppContainer(
            settingsRepository = settingsRepository,
            nodeManager = nodeManager,
            walletStore = walletStore,
            walletRepository = walletRepository,
            minerController = minerController,
            minerRepository = minerRepository,
        )
    }

    private fun bytesToJsonIntArray(bytes: ByteArray): String =
        bytes.joinToString(prefix = "[", postfix = "]") { (it.toInt() and 0xFF).toString() }

    private fun rpcOk(id: Int, resultJson: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody("""{"ok":true,"result":$resultJson}""")

    private fun rpcErr(id: Int, code: Int, message: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody("""{"ok":false,"error":"$message"}""")

    private fun parseRpcRequest(request: RecordedRequest): Triple<Int, String, JsonObject?> {
        val body = request.body.readUtf8()
        val obj = Json.parseToJsonElement(body).jsonObject
        val id = obj["id"]?.jsonPrimitive?.content?.toIntOrNull() ?: 1
        val method = obj["method"]!!.jsonPrimitive.content
        val params = obj["params"] as? JsonObject
        return Triple(id, method, params)
    }

    // -----------------------------------------------------------------------
    // 1. Multi-Wallet Lifecycle, Encryption, Desktop JSON Import/Export & AppContainer Restore
    // -----------------------------------------------------------------------

    @Test
    fun walletLifecycleEncryptionDesktopImportAndRestartRestore() = runBlocking {
        val walletsDir = tempFolder.newFolder("wallets-lifecycle")
        val prefsFile = File(tempFolder.root, "settings-lifecycle.preferences_pb")
        val backend = DeterministicFakeSqisign()

        val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val container1 = createContainer(walletsDir, prefsFile, backend, scope = scope1)
        container1.initialize()
        assertFalse(container1.walletRepository.state.value.hasWallets)

        val entropy = ByteArray(32) { (it + 1).toByte() }
        val created = container1.walletRepository.createWallet(
            name = "Primary Vault",
            entropy32 = entropy,
            passphrase = "correct horse battery staple",
        ).getOrThrow()

        assertEquals(24, created.mnemonic.split(" ").size)
        assertTrue(created.info.encrypted)
        assertTrue(container1.walletRepository.state.value.isUnlocked)
        assertEquals(created.info.name, container1.settingsRepository.getSettings().activeWalletFilename)

        // Export desktop-compatible encrypted JSON and import under another wallet name.
        val exportedJson = container1.walletRepository.exportWalletJson().getOrThrow()
        assertTrue(exportedJson.contains("\"encrypted\": true"))
        assertTrue(exportedJson.contains("\"argon2id\""))

        val imported = container1.walletRepository.importDesktopWalletJson(
            name = "Desktop Copy",
            rawJson = exportedJson,
            passphrase = "correct horse battery staple",
        ).getOrThrow()
        assertEquals(created.wallet.keys.first().address, container1.walletRepository.state.value.activeWallet!!.keys.first().address)

        // Switch back to primary, rotate passphrase, lock, and verify restart keeps encrypted wallet locked.
        container1.walletRepository.openWallet(created.info.name, "correct horse battery staple").getOrThrow()
        container1.walletRepository.encryptOrChangePassphrase(
            currentPassphrase = "correct horse battery staple",
            newPassphrase = "new-strong-passphrase",
        ).getOrThrow()
        container1.close()
        assertTrue(container1.walletRepository.state.value.isLocked)
        scope1.coroutineContext[Job]?.cancelAndJoin()

        // Cold restart with a fresh AppContainer over the same storage.
        val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val container2 = createContainer(walletsDir, prefsFile, backend, scope = scope2)
            container2.initialize()
            assertEquals(2, container2.walletRepository.state.value.wallets.size)
            assertEquals(created.info.name, container2.walletRepository.state.value.activeWalletName)
            assertTrue(container2.walletRepository.state.value.isLocked)
            assertTrue(container2.walletRepository.state.value.isEncrypted)

            // Old passphrase must fail; new passphrase must unlock.
            assertTrue(container2.walletRepository.openWallet(created.info.name, "correct horse battery staple").isFailure)
            val unlocked = container2.walletRepository.openWallet(created.info.name, "new-strong-passphrase").getOrThrow()
            assertEquals(created.wallet.keys.first().addrHashHex, unlocked.keys.first().addrHashHex)
            assertTrue(container2.walletRepository.deleteWallet(imported.name).getOrThrow())
            assertEquals(1, container2.walletRepository.state.value.wallets.size)
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    // -----------------------------------------------------------------------
    // 2. Live RPC Sync, Dual-Chain Rescan, Coin Control, Send, FSS-RBF Bump & Reconciliation
    // -----------------------------------------------------------------------

    @Test
    fun liveRpcSyncCoinControlSendRbfBumpAndReconciliation() = runBlocking {
        val backend = DeterministicFakeSqisign()
        val container = createContainer(sqisignBackend = backend)
        container.initialize()

        val created = container.walletRepository.createWallet(
            name = "main",
            entropy32 = ByteArray(32) { (0x20 + it).toByte() },
            passphrase = null,
        ).getOrThrow()

        // Precompute HD receive #0, odd change #1, and receive #2 to simulate funds on #0 and #2.
        val key0 = created.wallet.keys.first()
        val key1 = com.scruple.wallet.core.tx.WalletManager.deriveKeyAt(created.wallet, 1L, backend)
        val key2 = com.scruple.wallet.core.tx.WalletManager.deriveKeyAt(created.wallet, 2L, backend)
        val recipientHash = ByteArray(32) { 0x77.toByte() }
        val recipientBech32m = AddressCodec.formatBech32m(
            Network.MAINNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            recipientHash,
        )

        val utxo0Txid = ByteArray(32) { 0x11.toByte() }
        val utxo2Txid = ByteArray(32) { 0x22.toByte() }
        val immatureTxid = ByteArray(32) { 0x33.toByte() }

        val submittedTxHexes = CopyOnWriteArrayList<String>()
        val submittedBumpHexes = CopyOnWriteArrayList<String>()
        val confirmedPhase = AtomicBoolean(false)
        var lastBumpedTxid: String? = null

        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (id, method, params) = parseRpcRequest(request)
                return when (method) {
                    "info" -> rpcOk(
                        id,
                        """{
                            "height": 100,
                            "header_height": 100,
                            "tip_hash": "${"aa".repeat(32)}",
                            "genesis_hash": "${NetworkParams.Mainnet.genesisHashHex()}",
                            "mempool_len": 3,
                            "mempool_bytes": 1800,
                            "utxo_count": 3,
                            "pruned_below_height": 0,
                            "next_target_bits": "0x1e0fffff",
                            "peers": ["10.0.0.2:18333"],
                            "connected_peers": 1,
                            "ban_count": 0,
                            "network": "mainnet",
                            "coinbase_maturity": 24,
                            "block_reward": 100000000,
                            "dust_floor": 5000,
                            "txindex": true,
                            "clock_skew_warnings": 0,
                            "dsproof_count": 1
                        }""",
                    )
                    "utxos" -> {
                        val queried = params?.get("addr_hashes")?.jsonArray
                            ?.map { it.jsonPrimitive.content.lowercase() }
                            ?.toSet()
                            .orEmpty()
                        val entries = mutableListOf<String>()
                        if (!confirmedPhase.get() && key0.addrHashHex in queried) {
                            entries.add(
                                """{
                                    "outpoint":{"height":10,"tx_index":0,"out_index":0},
                                    "utxo":{"txid":${bytesToJsonIntArray(utxo0Txid)},"output":{"addr_version":1,"addr_hash":${bytesToJsonIntArray(key0.addrHashBytes())},"amount":100000000},"is_coinbase":true},
                                    "mature":true
                                }""",
                            )
                        }
                        if (key2.addrHashHex in queried) {
                            entries.add(
                                """{
                                    "outpoint":{"height":50,"tx_index":1,"out_index":0},
                                    "utxo":{"txid":${bytesToJsonIntArray(utxo2Txid)},"output":{"addr_version":1,"addr_hash":${bytesToJsonIntArray(key2.addrHashBytes())},"amount":50000000},"is_coinbase":false},
                                    "mature":true
                                }""",
                            )
                            entries.add(
                                """{
                                    "outpoint":{"height":95,"tx_index":0,"out_index":0},
                                    "utxo":{"txid":${bytesToJsonIntArray(immatureTxid)},"output":{"addr_version":1,"addr_hash":${bytesToJsonIntArray(key2.addrHashBytes())},"amount":100000000},"is_coinbase":true},
                                    "mature":false
                                }""",
                            )
                        }
                        rpcOk(id, "[${entries.joinToString(",")}]")
                    }
                    "seen_addresses" -> {
                        val queried = params?.get("addr_hashes")?.jsonArray
                            ?.map { it.jsonPrimitive.content.lowercase() }
                            ?.toSet()
                            .orEmpty()
                        val seen = listOf(key0.addrHashHex, key1.addrHashHex, key2.addrHashHex)
                            .filter { it in queried }
                        rpcOk(id, seen.joinToString(prefix = "[", postfix = "]") { "\"$it\"" })
                    }
                    "address_history" -> {
                        val bumped = lastBumpedTxid
                        if (confirmedPhase.get() && bumped != null) {
                            rpcOk(
                                id,
                                """[{
                                    "txid":"$bumped",
                                    "direction":"sent",
                                    "amount":20000000,
                                    "fee":4000,
                                    "block_height":101,
                                    "timestamp":1796256600,
                                    "confirmations":1,
                                    "coinbase":false,
                                    "wallet_outputs":[],
                                    "wallet_inputs":[],
                                    "external_outputs":[],
                                    "raw_hex":""
                                }]""",
                            )
                        } else {
                            rpcOk(
                                id,
                                """[{
                                    "txid":"${HexCodec.encode(utxo0Txid)}",
                                    "direction":"mined",
                                    "amount":100000000,
                                    "fee":0,
                                    "block_height":10,
                                    "timestamp":1796256100,
                                    "confirmations":91,
                                    "coinbase":true,
                                    "wallet_outputs":[{"out_index":0,"addr_hash":"${key0.addrHashHex}","amount":100000000}],
                                    "wallet_inputs":[],
                                    "external_outputs":[],
                                    "raw_hex":""
                                }]""",
                            )
                        }
                    }
                    "mempool" -> rpcOk(
                        id,
                        """{
                            "count":3,
                            "bytes":1200,
                            "txs":[
                                {"txid":"${"01".repeat(32)}","fee":400,"bytes":400,"fee_per_byte":1.0,"inputs":1,"outputs":2},
                                {"txid":"${"02".repeat(32)}","fee":1200,"bytes":400,"fee_per_byte":3.0,"inputs":1,"outputs":2},
                                {"txid":"${"03".repeat(32)}","fee":2800,"bytes":400,"fee_per_byte":7.0,"inputs":1,"outputs":2}
                            ]
                        }""",
                    )
                    "dsproofs" -> rpcOk(
                        id,
                        """[{"outpoint":"10:0:0","original_txid":"${"01".repeat(32)}","conflicting_txid":"${"02".repeat(32)}"}]""",
                    )
                    "peers" -> rpcOk(id, "[]")
                    "ban_list" -> rpcOk(id, "[]")
                    "get_headers" -> rpcOk(id, """{"tip_height":100,"headers":[]}""")
                    "submit_tx" -> {
                        val txHex = params!!["tx_hex"]!!.jsonPrimitive.content
                        val fastFluff = params["fast_fluff"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
                        submittedTxHexes.add(txHex)
                        val decoded = Transaction.fromBytes(HexCodec.decodeStrict(txHex))
                        rpcOk(
                            id,
                            """{"txid":"${decoded.txidHex()}","fee":1000,"bytes":${txHex.length / 2},"fast_fluff":$fastFluff}""",
                        )
                    }
                    "bump_tx" -> {
                        val bumpHex = params!!["bump_hex"]!!.jsonPrimitive.content
                        submittedBumpHexes.add(bumpHex)
                        val bump = TxBump.fromBytes(HexCodec.decodeStrict(bumpHex))
                        lastBumpedTxid = bump.tx.txidHex()
                        val oldTxidHex = bump.shrinkProofs.firstOrNull()?.let { HexCodec.encode(it.oldTxid) } ?: ""
                        rpcOk(
                            id,
                            """{"txid":"${bump.tx.txidHex()}","fee":4000,"bytes":${bump.tx.toBytes().size},"replaced_txids":["$oldTxidHex"]}""",
                        )
                    }
                    else -> rpcErr(id, -32601, "unknown RPC method: $method")
                }
            }
        }
        mockServer.start()

        val profile = NodeProfile(
            id = "test-mainnet",
            name = "Test Mainnet",
            rpcUrl = mockServer.url("/").toString().trimEnd('/'),
            network = NetworkType.MAINNET,
            mode = NodeMode.LOCALHOST,
        )
        container.nodeManager.addOrUpdateProfile(profile, activate = true)
        val nodeSynced = container.nodeManager.syncNow().getOrThrow()
        assertEquals(ConnectionStatus.CONNECTED, nodeSynced.status)

        // Sync wallet with gapLimit=2: must discover key #2 (even) and key #1 (odd) + gap keys.
        val summary = container.walletRepository.syncWallet(gapLimit = 2).getOrThrow()
        assertEquals(3, summary.matchedUtxos)
        assertEquals(250_000_000L, summary.totalBalance)
        assertEquals(2L, summary.highestUsedIndex)
        assertTrue(summary.derivedKeys >= 4)

        val stateAfterSync = container.walletRepository.state.value
        assertEquals(150_000_000L, stateAfterSync.balance.spendable)
        assertEquals(100_000_000L, stateAfterSync.balance.immature)
        assertEquals(0L, stateAfterSync.balance.frozen)
        assertEquals(3, stateAfterSync.feePresets.normal)
        assertEquals(7, stateAfterSync.feePresets.priority)
        assertEquals(1, stateAfterSync.dsProofs.size)
        assertEquals(1, stateAfterSync.history.size)
        assertTrue(stateAfterSync.addresses.any { it.index == 2L && it.isUsed && it.balanceGrains == 150_000_000L })

        // Coin control: freeze UTXO on #2 (50:1:0) and attach a label.
        val op0 = OutPoint(10L, 0, 0)
        val op2 = OutPoint(50L, 1, 0)
        container.walletRepository.setUtxoFrozen(op2, true).getOrThrow()
        container.walletRepository.setLabel(op0.toKeyString(), "Genesis mining reward").getOrThrow()
        assertEquals(50_000_000L, container.walletRepository.state.value.balance.frozen)
        assertEquals(100_000_000L, container.walletRepository.state.value.balance.spendable)
        assertEquals("Genesis mining reward", container.walletRepository.state.value.activeWallet!!.getLabel("10:0:0"))

        // Preview and send 0.2 XSL via coin control using ONLY op0 (with fastFluff=true).
        val preview = container.walletRepository.previewSend(
            recipientAddress = recipientBech32m,
            amount = 20_000_000L,
            feeRateGrainsPerByte = 2L,
            selectedOutpoints = setOf(op0),
        ).getOrThrow()
        assertEquals(20_000_000L, preview.sendAmount)
        assertTrue(preview.changeAmount > 0L)

        val sendRes = container.walletRepository.sendTransaction(
            recipientAddress = recipientBech32m,
            amount = 20_000_000L,
            feeRateGrainsPerByte = 2L,
            selectedOutpoints = setOf(op0),
            fastFluff = true,
        ).getOrThrow()
        assertTrue(sendRes.rpcResult.fastFluff)
        assertEquals(1, submittedTxHexes.size)
        assertEquals(sendRes.tx.txidHex(), sendRes.rpcResult.txid)
        assertTrue(op0 in container.walletRepository.state.value.activeWallet!!.pendingSpent)
        assertEquals(100_000_000L, container.walletRepository.state.value.balance.pendingOutgoing)

        // Verify submitted transaction SQIsign auth against sighash.
        val decodedSent = Transaction.fromBytes(HexCodec.decodeStrict(submittedTxHexes.single()))
        val spentUtxo0 = stateAfterSync.utxos.first { it.outpoint == op0 }.utxo
        val shSent = decodedSent.sighash(listOf(spentUtxo0))
        val singleAuth = decodedSent.auth.single() as TxAuth.SingleSig
        assertTrue(backend.verify(singleAuth.pubkey, shSent, singleAuth.sig))

        // FSS-RBF fee bump via change-shrink proof.
        val bumpRes = container.walletRepository.bumpFee(
            oldTxidHex = sendRes.tx.txidHex(),
            newFeeRateGrainsPerByte = 10L,
        ).getOrThrow()
        assertEquals(1, submittedBumpHexes.size)
        assertTrue(bumpRes.preview.fee > sendRes.preview.fee)
        assertEquals(1, bumpRes.bump.shrinkProofs.size)

        // Verify shrink proof signature over `scruple-rbf-shrink-v1`.
        val decodedBump = TxBump.fromBytes(HexCodec.decodeStrict(submittedBumpHexes.single()))
        val proof = decodedBump.shrinkProofs.single()
        val shrinkDigest = Sighash.computeRbfShrinkSighash(proof.oldTxid, decodedBump.tx.txid())
        val proofAuth = proof.auth as TxAuth.SingleSig
        assertTrue(backend.verify(proofAuth.pubkey, shrinkDigest, proofAuth.sig))

        val walletAfterBump = container.walletRepository.state.value.activeWallet!!
        assertEquals("replaced:${bumpRes.bump.tx.txidHex()}", walletAfterBump.txStatuses[sendRes.tx.txidHex()])

        // Reconcile after block confirmation: op0 disappears and bumped tx is confirmed.
        confirmedPhase.set(true)
        container.walletRepository.syncWallet(gapLimit = 2).getOrThrow()
        val walletAfterConfirm = container.walletRepository.state.value.activeWallet!!
        assertFalse(op0 in walletAfterConfirm.pendingSpent)
        assertTrue(walletAfterConfirm.txHistory.first { it.txidHex == bumpRes.bump.tx.txidHex() }.confirmed)
    }

    // -----------------------------------------------------------------------
    // 3. Real Native SQIsign JNI End-to-End Send & Verification through WalletRepository
    // -----------------------------------------------------------------------

    @Test
    fun nativeSqisignEndToEndSendAndVerifyThroughWalletRepository() = runBlocking {
        if (!NativeSqisignBackend.isAvailable()) return@runBlocking

        val container = createContainer(sqisignBackend = NativeSqisignBackend)
        container.initialize()

        val created = container.walletRepository.createWallet(
            name = "native-sqisign-wallet",
            entropy32 = ByteArray(32) { (0x55 xor it).toByte() },
        ).getOrThrow()
        val key0 = created.wallet.keys.first()
        val utxoTxid = ByteArray(32) { 0x44.toByte() }
        val submitted = CopyOnWriteArrayList<String>()

        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (id, method, params) = parseRpcRequest(request)
                return when (method) {
                    "info" -> rpcOk(
                        id,
                        """{"height":50,"header_height":50,"tip_hash":"${"bb".repeat(32)}","genesis_hash":"${NetworkParams.Mainnet.genesisHashHex()}","mempool_len":0,"mempool_bytes":0,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1e0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"mainnet","coinbase_maturity":24,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":0}""",
                    )
                    "utxos" -> {
                        val queried = params?.get("addr_hashes")?.jsonArray?.map { it.jsonPrimitive.content.lowercase() }.orEmpty()
                        if (key0.addrHashHex in queried) {
                            rpcOk(
                                id,
                                """[{"outpoint":{"height":5,"tx_index":0,"out_index":0},"utxo":{"txid":${bytesToJsonIntArray(utxoTxid)},"output":{"addr_version":1,"addr_hash":${bytesToJsonIntArray(key0.addrHashBytes())},"amount":100000000},"is_coinbase":true},"mature":true}]""",
                            )
                        } else {
                            rpcOk(id, "[]")
                        }
                    }
                    "seen_addresses" -> rpcOk(id, "[]")
                    "address_history" -> rpcOk(id, "[]")
                    "mempool" -> rpcOk(id, """{"count":0,"bytes":0,"txs":[]}""")
                    "dsproofs" -> rpcOk(id, "[]")
                    "submit_tx" -> {
                        val txHex = params!!["tx_hex"]!!.jsonPrimitive.content
                        submitted.add(txHex)
                        val tx = Transaction.fromBytes(HexCodec.decodeStrict(txHex))
                        rpcOk(id, """{"txid":"${tx.txidHex()}","fee":500,"bytes":${txHex.length / 2},"fast_fluff":false}""")
                    }
                    else -> rpcErr(id, -32601, "unknown RPC method: $method")
                }
            }
        }
        mockServer.start()

        container.nodeManager.addOrUpdateProfile(
            NodeProfile(
                id = "native-node",
                name = "Native Test Node",
                rpcUrl = mockServer.url("/").toString().trimEnd('/'),
                network = NetworkType.MAINNET,
                mode = NodeMode.LOCALHOST,
            ),
            activate = true,
        )
        container.walletRepository.syncWallet(gapLimit = 1).getOrThrow()

        val recipient = AddressCodec.formatBech32m(Network.MAINNET, 1, ByteArray(32) { 0x99.toByte() })
        val res = container.walletRepository.sendTransaction(
            recipientAddress = recipient,
            amount = 10_000_000L,
            feeRateGrainsPerByte = 1L,
        ).getOrThrow()

        val decoded = Transaction.fromBytes(HexCodec.decodeStrict(submitted.single()))
        assertEquals(res.tx.txidHex(), decoded.txidHex())
        val spentUtxo = container.walletRepository.state.value.utxos.single().utxo
        val sighash = decoded.sighash(listOf(spentUtxo))
        val auth = decoded.auth.single() as TxAuth.SingleSig
        assertTrue(NativeSqisignBackend.verify(auth.pubkey, sighash, auth.sig))
    }

    // -----------------------------------------------------------------------
    // 4. Native 2-of-3 Multisig Vault Propose -> Sign -> Merge -> Finalize -> Broadcast
    // -----------------------------------------------------------------------

    @Test
    fun nativeMultisig2Of3WorkflowEndToEnd() = runBlocking {
        val backend = DeterministicFakeSqisign()
        val container = createContainer(sqisignBackend = backend)
        container.initialize()

        val w1 = container.walletRepository.createWallet("cosigner1", ByteArray(32) { (0x10 + it).toByte() }).getOrThrow()
        val w2 = container.walletRepository.createWallet("cosigner2", ByteArray(32) { (0x40 + it).toByte() }).getOrThrow()
        val w3 = container.walletRepository.createWallet("cosigner3", ByteArray(32) { (0x70 + it).toByte() }).getOrThrow()

        val vault = container.walletRepository.createMultisigVault(
            threshold = 2,
            pubkeyHexes = listOf(
                w1.wallet.keys.first().pubkeyHex,
                w2.wallet.keys.first().pubkeyHex,
                w3.wallet.keys.first().pubkeyHex,
            ),
        ).getOrThrow()
        val vaultHashHex = HexCodec.encode(vault.addrHash())
        val vaultUtxoTxid = ByteArray(32) { 0xAB.toByte() }
        val submitted = CopyOnWriteArrayList<String>()

        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (id, method, params) = parseRpcRequest(request)
                return when (method) {
                    "utxos" -> {
                        val queried = params?.get("addr_hashes")?.jsonArray?.map { it.jsonPrimitive.content.lowercase() }.orEmpty()
                        if (vaultHashHex in queried) {
                            rpcOk(
                                id,
                                """[{"outpoint":{"height":25,"tx_index":1,"out_index":0},"utxo":{"txid":${bytesToJsonIntArray(vaultUtxoTxid)},"output":{"addr_version":2,"addr_hash":${bytesToJsonIntArray(vault.addrHash())},"amount":80000000},"is_coinbase":false},"mature":true}]""",
                            )
                        } else {
                            rpcOk(id, "[]")
                        }
                    }
                    "submit_tx" -> {
                        val txHex = params!!["tx_hex"]!!.jsonPrimitive.content
                        submitted.add(txHex)
                        val tx = Transaction.fromBytes(HexCodec.decodeStrict(txHex))
                        rpcOk(id, """{"txid":"${tx.txidHex()}","fee":1500,"bytes":${txHex.length / 2},"fast_fluff":false}""")
                    }
                    else -> rpcErr(id, -32601, "unknown RPC method: $method")
                }
            }
        }
        mockServer.start()

        container.nodeManager.addOrUpdateProfile(
            NodeProfile(
                id = "ms-node",
                name = "MS Node",
                rpcUrl = mockServer.url("/").toString().trimEnd('/'),
                network = NetworkType.MAINNET,
                mode = NodeMode.LOCALHOST,
            ),
            activate = true,
        )

        val recipient = AddressCodec.formatBech32m(Network.MAINNET, 1, ByteArray(32) { 0x66.toByte() })
        val (proposed, preview) = container.walletRepository.proposeMultisigTx(
            config = vault,
            recipientAddress = recipient,
            amount = 30_000_000L,
            feeRateGrainsPerByte = 2L,
        ).getOrThrow()
        assertEquals(30_000_000L, preview.sendAmount)

        // Cosigner 1 signs and exports offline JSON.
        container.walletRepository.openWallet(w1.info.name).getOrThrow()
        val (signedBy1, added1) = container.walletRepository.signPartialTx(proposed).getOrThrow()
        assertEquals(1, added1)
        val jsonForCosigner2 = container.walletRepository.encodePartialTxJson(signedBy1)

        // Cosigner 2 imports JSON, signs, merges back, verifies 2/2 progress, and broadcasts.
        val decodedPartial = container.walletRepository.decodePartialTxJson(jsonForCosigner2).getOrThrow()
        container.walletRepository.openWallet(w2.info.name).getOrThrow()
        val (signedBy2Only, added2) = container.walletRepository.signPartialTx(proposed).getOrThrow()
        assertEquals(1, added2)
        val (merged, mergedAdded) = container.walletRepository.mergePartialTx(decodedPartial, signedBy2Only).getOrThrow()
        assertEquals(1, mergedAdded)

        val progress = container.walletRepository.multisigSignatureProgress(merged).getOrThrow()
        assertEquals(2, progress.single().validSignatures)
        assertEquals(2, progress.single().requiredSignatures)

        val (finalTx, rpcResult) = container.walletRepository.finalizeAndBroadcastPartialTx(merged).getOrThrow()
        assertEquals(finalTx.txidHex(), rpcResult.txid)
        val decodedBroadcast = Transaction.fromBytes(HexCodec.decodeStrict(submitted.single()))
        val msAuth = decodedBroadcast.auth.single() as TxAuth.Multisig
        assertEquals(2, msAuth.threshold)
        assertEquals(3, msAuth.pubkeys.size)
        assertEquals(2, msAuth.sigs.size)
    }

    // -----------------------------------------------------------------------
    // 5. MinerRepository Integration: Non-Burn on Reject/Cancel + Single-Block Accept & Rotation
    // -----------------------------------------------------------------------

    @Test
    fun minerRepositoryNonBurnOnRejectionAndAutoLabelRotationOnAcceptance() = runBlocking {
        val backend = DeterministicFakeSqisign()
        val container = createContainer(
            sqisignBackend = backend,
            hasherFactory = { WinningFakeRandomXHasher(winOnFirstHash = true) },
        )
        container.initialize()

        container.walletRepository.createWallet(
            name = "miner-wallet",
            entropy32 = ByteArray(32) { (0x80 + it).toByte() },
        ).getOrThrow()

        // Verify persisted MinerPreferences bridge to MinerConfig.
        container.minerRepository.updatePreferences(
            MinerPreferences(
                threads = 1,
                fullMemory = false,
                chargingOnly = false,
                pauseOnThermal = true,
                thermalLimitCelsius = 44.0f,
                backgroundNotification = false,
            ),
        )
        val resolvedCfg = container.minerRepository.currentMinerConfig(MiningMode.SINGLE_BLOCK)
        assertEquals(1, resolvedCfg.threads)
        assertFalse(resolvedCfg.requireCharging)
        assertEquals(44.0f, resolvedCfg.maxBatteryTempC, 0.01f)

        val acceptSubmissions = AtomicBoolean(false)
        val submittedBlocks = CopyOnWriteArrayList<ByteArray>()
        val templateAddresses = CopyOnWriteArrayList<String>()

        val seedHash = NetworkParams.Devnet.genesisRandomXSeed()
        val prevHash = NetworkParams.Devnet.genesisHash()

        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (id, method, params) = parseRpcRequest(request)
                return when (method) {
                    "info" -> rpcOk(
                        id,
                        """{"height":41,"header_height":41,"tip_hash":"${HexCodec.encode(prevHash)}","genesis_hash":"${HexCodec.encode(prevHash)}","mempool_len":0,"mempool_bytes":0,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x200fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"devnet","coinbase_maturity":2,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":0}""",
                    )
                    "seen_addresses" -> rpcOk(id, "[]")
                    "utxos" -> rpcOk(id, "[]")
                    "get_block_template" -> {
                        val addr = params!!["address"]!!.jsonPrimitive.content
                        templateAddresses.add(addr)
                        val (_, addrHash) = AddressCodec.parseAddress(addr)
                        val coinbase = Transaction.newCoinbase(42L, addrHash, ScrupleConstants.BLOCK_REWARD)
                        val header = BlockHeader(
                            version = ScrupleConstants.BLOCK_VERSION,
                            prevHash = prevHash,
                            merkleRoot = com.scruple.wallet.core.crypto.MerkleTree.blockMerkleRoot(listOf(coinbase)),
                            timestamp = 1_796_256_500L,
                            targetBits = 0x207f_ffffL,
                            nonce = 0L,
                        )
                        val block = Block(header = header, transactions = listOf(coinbase))
                        val headerBytes = header.toBytes()
                        val blockBytes = block.toBytes()
                        rpcOk(
                            id,
                            """{
                                "height":42,
                                "prev_hash":"${HexCodec.encode(prevHash)}",
                                "merkle_root":"${HexCodec.encode(header.merkleRoot)}",
                                "timestamp":1796256500,
                                "target_bits":"0x207fffff",
                                "target_bits_u32":${0x207f_ffffL},
                                "seed_hash":"${HexCodec.encode(seedHash)}",
                                "tx_count":1,
                                "header_hex":"${HexCodec.encode(headerBytes)}",
                                "block_hex":"${HexCodec.encode(blockBytes)}"
                            }""",
                        )
                    }
                    "submit_block" -> {
                        val blockHex = params!!["block_hex"]!!.jsonPrimitive.content
                        val bytes = HexCodec.decodeStrict(blockHex)
                        submittedBlocks.add(bytes)
                        if (acceptSubmissions.get()) {
                            val block = Block.fromBytes(bytes)
                            rpcOk(
                                id,
                                """{"height":42,"hash":"${block.header.blockHashHex()}","became_tip":true}""",
                            )
                        } else {
                            rpcErr(id, -32000, "stale template rejected")
                        }
                    }
                    else -> rpcErr(id, -32601, "unknown RPC method: $method")
                }
            }
        }
        mockServer.start()

        container.nodeManager.addOrUpdateProfile(
            NodeProfile(
                id = "devnet-miner",
                name = "Devnet Miner",
                rpcUrl = mockServer.url("/").toString().trimEnd('/'),
                network = NetworkType.DEVNET,
                mode = NodeMode.LOCALHOST,
            ),
            activate = true,
        )

        // Phase A: Peek candidate payout address #0; reject submission and stop -> MUST NOT burn #0!
        val initialPayout = container.minerRepository.peekNextPayoutAddress()
        assertEquals(0, initialPayout.hdIndex)
        assertTrue(initialPayout.displayAddress.startsWith("dxsl1"))

        val rejectedResult = container.minerRepository.submitBlock(ByteArray(PowTarget.HEADER_SIZE), 42L)
        assertTrue(rejectedResult is com.scruple.wallet.miner.BlockSubmissionResult.Rejected)
        container.minerRepository.onMiningCancelled(initialPayout)

        val afterCancelPayout = container.minerRepository.peekNextPayoutAddress()
        assertEquals(initialPayout, afterCancelPayout)
        assertNull(container.walletRepository.state.value.activeWallet!!.getLabel(initialPayout.address))

        // Phase B: Accept submission in SINGLE_BLOCK solo mining mode -> auto-labels & rotates to #2!
        acceptSubmissions.set(true)
        submittedBlocks.clear()
        val cfg = MinerConfig(
            mode = MiningMode.SINGLE_BLOCK,
            threads = 1,
            fullMemory = false,
            requireCharging = false,
            pauseOnThermalThrottle = false,
            tipPollIntervalMs = 500L,
            hashrateSampleWindowMs = 100L,
        )
        container.minerRepository.startMining(MiningMode.SINGLE_BLOCK, configOverride = cfg).getOrThrow()
        container.minerRepository.awaitSessionCompletion()

        val finalTelemetry = container.minerRepository.telemetry.value
        assertEquals(MinerStatus.IDLE, finalTelemetry.status)
        assertEquals(1L, finalTelemetry.blocksFound)
        assertEquals(1L, finalTelemetry.blocksAccepted)
        assertEquals(0L, finalTelemetry.blocksRejected)
        assertTrue(submittedBlocks.isNotEmpty())
        assertTrue(templateAddresses.contains(initialPayout.displayAddress))

        // Verify auto-labels on both mined address and coinbase outpoint `42:0:0`.
        val updatedWallet = container.walletRepository.state.value.activeWallet!!
        assertEquals("Mined block #42", updatedWallet.getLabel(initialPayout.address))
        assertEquals("Mined block #42", updatedWallet.getLabel("42:0:0"))

        // Next payout address MUST have rotated to unused even index #2.
        val rotatedPayout = container.minerRepository.peekNextPayoutAddress()
        assertEquals(2, rotatedPayout.hdIndex)
        assertNotEquals(initialPayout.address, rotatedPayout.address)
        assertNotNull(updatedWallet.keys.firstOrNull { it.index == 2L })
    }

    // -----------------------------------------------------------------------
    // 6. Testnet Default Seeding & Offline Network Switching (txsl1... + Stale Chain Reset)
    // -----------------------------------------------------------------------

    @Test
    fun seedDefaultProfilesIncludesTestnetAndOfflineNetworkSwitchReencodesAndClearsStaleData() = runBlocking {
        val backend = DeterministicFakeSqisign()
        val container = createContainer(sqisignBackend = backend)
        container.initialize(seedDefaultNodeIfEmpty = true)

        // Both Mainnet (active default) and Testnet (127.0.0.1:28332) must be seeded out of the box.
        val profiles = container.nodeManager.state.value.profiles
        assertEquals(2, profiles.size)
        val mainnetProfile = profiles.firstOrNull { it.network == NetworkType.MAINNET }
        val testnetProfile = profiles.firstOrNull { it.network == NetworkType.TESTNET }
        assertNotNull(mainnetProfile)
        assertNotNull(testnetProfile)
        assertEquals(mainnetProfile!!.id, container.nodeManager.state.value.activeProfile?.id)
        assertEquals("http://127.0.0.1:28332", testnetProfile!!.rpcUrl)

        // Create wallet and sync a real Mainnet UTXO + history + dsProof so stale state exists.
        val created = container.walletRepository.createWallet(
            name = "network-switch-wallet",
            entropy32 = ByteArray(32) { (0x30 + it).toByte() },
        ).getOrThrow()
        val key0 = created.wallet.keys.first()
        val utxoTxid = ByteArray(32) { 0x5A.toByte() }

        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (id, method, params) = parseRpcRequest(request)
                return when (method) {
                    "info" -> rpcOk(
                        id,
                        """{"height":50,"header_height":50,"tip_hash":"${"cc".repeat(32)}","genesis_hash":"${NetworkParams.Mainnet.genesisHashHex()}","mempool_len":1,"mempool_bytes":400,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1e0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"mainnet","coinbase_maturity":24,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":1}""",
                    )
                    "utxos" -> {
                        val queried = params?.get("addr_hashes")?.jsonArray?.map { it.jsonPrimitive.content.lowercase() }.orEmpty()
                        if (key0.addrHashHex in queried) {
                            rpcOk(
                                id,
                                """[{"outpoint":{"height":5,"tx_index":0,"out_index":0},"utxo":{"txid":${bytesToJsonIntArray(utxoTxid)},"output":{"addr_version":1,"addr_hash":${bytesToJsonIntArray(key0.addrHashBytes())},"amount":100000000},"is_coinbase":true},"mature":true}]""",
                            )
                        } else {
                            rpcOk(id, "[]")
                        }
                    }
                    "seen_addresses" -> rpcOk(id, """["${key0.addrHashHex}"]""")
                    "address_history" -> rpcOk(
                        id,
                        """[{"txid":"${HexCodec.encode(utxoTxid)}","direction":"mined","amount":100000000,"fee":0,"block_height":5,"timestamp":1796256100,"confirmations":46,"coinbase":true,"wallet_outputs":[],"wallet_inputs":[],"external_outputs":[],"raw_hex":""}]""",
                    )
                    "mempool" -> rpcOk(
                        id,
                        """{"count":1,"bytes":400,"txs":[{"txid":"${"09".repeat(32)}","fee":2000,"bytes":400,"fee_per_byte":5.0,"inputs":1,"outputs":2}]}""",
                    )
                    "dsproofs" -> rpcOk(
                        id,
                        """[{"outpoint":"5:0:0","original_txid":"${"01".repeat(32)}","conflicting_txid":"${"02".repeat(32)}"}]""",
                    )
                    else -> rpcErr(id, -32601, "unknown RPC method: $method")
                }
            }
        }
        mockServer.start()

        container.nodeManager.addOrUpdateProfile(
            mainnetProfile.copy(rpcUrl = mockServer.url("/").toString().trimEnd('/')),
            activate = true,
        )
        container.walletRepository.syncWallet(gapLimit = 1).getOrThrow()

        val mainnetState = container.walletRepository.state.value
        assertEquals(Network.MAINNET, mainnetState.activeNetwork)
        assertEquals(24L, mainnetState.coinbaseMaturity)
        assertEquals(100_000_000L, mainnetState.balance.spendable)
        assertEquals(1, mainnetState.utxos.size)
        assertEquals(1, mainnetState.history.size)
        assertEquals(1, mainnetState.dsProofs.size)
        assertTrue(mainnetState.addresses.all { it.bech32mAddress.startsWith("xsl1p") })

        // Switch offline to the seeded Testnet profile (unreachable node) and invoke onNetworkChanged.
        container.nodeManager.setActiveProfile(testnetProfile.id).getOrThrow()
        val testnetState = container.walletRepository.onNetworkChanged(Network.TESTNET, clearChainData = true)

        assertEquals(Network.TESTNET, testnetState.activeNetwork)
        assertEquals(NetworkParams.Testnet.coinbaseMaturity, testnetState.coinbaseMaturity)
        assertTrue(testnetState.utxos.isEmpty())
        assertTrue(testnetState.history.isEmpty())
        assertTrue(testnetState.dsProofs.isEmpty())
        assertEquals(0L, testnetState.balance.total)
        assertEquals(0L, testnetState.chainHeight)
        assertTrue(testnetState.addresses.isNotEmpty())
        assertTrue(testnetState.addresses.all { it.bech32mAddress.startsWith("txsl1p") })

        // Mining payout address also immediately uses Testnet HRP even while offline.
        val testnetPayout = container.walletRepository.peekUnusedMiningPayoutAddress().getOrThrow()
        assertTrue(testnetPayout.displayAddress.startsWith("txsl1p"))

        // Switching to Devnet re-encodes to dxsl1p... with Devnet maturity (2).
        val devnetState = container.walletRepository.onNetworkChanged(Network.DEVNET, clearChainData = true)
        assertEquals(Network.DEVNET, devnetState.activeNetwork)
        assertEquals(NetworkParams.Devnet.coinbaseMaturity, devnetState.coinbaseMaturity)
        assertTrue(devnetState.addresses.all { it.bech32mAddress.startsWith("dxsl1p") })
    }

    @Test
    fun appContainerUpgradesLegacyLocalhostToEmbeddedAndStopsOnClose() = runBlocking {
        val startedNetworks = CopyOnWriteArrayList<String>()
        val stopCount = AtomicInteger(0)
        val running = AtomicBoolean(false)
        var activeNet: String? = null
        var activePort = 0

        val fakeBackend = object : EmbeddedNodeBackend {
            override fun isAvailable(): Boolean = true
            override fun startNode(
                network: String,
                dataDir: String,
                rpcPort: Int,
                p2pPort: Int,
                pruneBlocks: Int,
            ): String {
                startedNetworks.add(network)
                activeNet = network
                activePort = if (rpcPort > 0) rpcPort else 18332
                running.set(true)
                return "deadbeef".repeat(8)
            }

            override fun stopNode() {
                stopCount.incrementAndGet()
                running.set(false)
                activeNet = null
            }

            override fun isRunning(): Boolean = running.get()
            override fun getActiveNetwork(): String? = activeNet
            override fun getRpcPort(): Int = activePort
            override fun getRpcCookie(): String? = if (running.get()) "deadbeef".repeat(8) else null
            override fun getLastError(): String? = null
        }

        val prefsFile = File(tempFolder.root, "settings-embedded-${System.nanoTime()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { prefsFile },
        )
        val settingsRepository = SettingsRepository(dataStore)
        // Simulate pre-upgrade APK saved legacy localhost profiles.
        settingsRepository.saveNodeProfiles(
            profiles = listOf(
                NodeProfile(
                    id = "localhost-mainnet",
                    name = "Localhost (MAINNET)",
                    rpcUrl = "http://127.0.0.1:18332",
                    network = NetworkType.MAINNET,
                    mode = NodeMode.LOCALHOST,
                    authToken = "",
                ),
                NodeProfile(
                    id = "localhost-testnet",
                    name = "Localhost (TESTNET)",
                    rpcUrl = "http://127.0.0.1:28332",
                    network = NetworkType.TESTNET,
                    mode = NodeMode.LOCALHOST,
                    authToken = "",
                ),
            ),
            activeNodeId = "localhost-mainnet",
        )

        val embeddedController = EmbeddedNodeController(
            baseDataDir = tempFolder.newFolder("node-data-${System.nanoTime()}"),
            backend = fakeBackend,
        )
        val nodeManager = NodeManager(
            store = settingsRepository,
            embeddedNodeController = embeddedController,
        )
        val walletsDir = tempFolder.newFolder("wallets-embedded-${System.nanoTime()}")
        val sqisign = DeterministicFakeSqisign()
        val walletStore = FileWalletStore(walletsDir = walletsDir, sqisignBackend = sqisign)
        val walletRepository = WalletRepository(
            walletStore = walletStore,
            nodeManager = nodeManager,
            settingsRepository = settingsRepository,
            sqisignBackend = sqisign,
        )
        val minerController = MinerController(hasherFactory = { WinningFakeRandomXHasher() })
        val minerRepository = MinerRepository(
            nodeManager = nodeManager,
            walletRepository = walletRepository,
            settingsRepository = settingsRepository,
            minerController = minerController,
            appContext = null,
            useForegroundService = false,
        )
        val container = AppContainer(
            settingsRepository = settingsRepository,
            nodeManager = nodeManager,
            walletStore = walletStore,
            walletRepository = walletRepository,
            minerController = minerController,
            minerRepository = minerRepository,
            embeddedNodeController = embeddedController,
        )

        container.initialize(seedDefaultNodeIfEmpty = true)

        val upgraded = container.nodeManager.state.value.profiles
        assertEquals(2, upgraded.size)
        assertTrue(upgraded.all { it.mode == NodeMode.EMBEDDED })
        assertEquals(listOf("mainnet"), startedNetworks.toList())
        assertEquals(EmbeddedNodeStatus.RUNNING, embeddedController.state.value.status)

        container.close()
        assertTrue(stopCount.get() >= 1)
        assertEquals(EmbeddedNodeStatus.STOPPED, embeddedController.state.value.status)
    }

    @Test
    fun appContainerUnlocksPlaintextWalletBeforeNodeBootAndMinerDistinguishesMissingVsLockedWallet() = runBlocking {
        val sqisign = DeterministicFakeSqisign()
        val walletsDir = tempFolder.newFolder("wallets-boot-order-${System.nanoTime()}")
        val prefsFile = File(tempFolder.root, "settings-boot-order-${System.nanoTime()}.preferences_pb")

        // Pre-populate disk with a plaintext wallet and an active Testnet embedded node profile.
        val seedStore = FileWalletStore(walletsDir = walletsDir, sqisignBackend = sqisign)
        val (_, _, info) = seedStore.createWallet(
            name = "hello",
            entropy32 = ByteArray(32) { (0x12 + it).toByte() },
            passphrase = null,
        )

        val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore1 = PreferenceDataStoreFactory.create(
            scope = scope1,
            produceFile = { prefsFile },
        )
        val settings1 = SettingsRepository(dataStore1)
        settings1.setActiveWalletFilename(info.name)
        settings1.saveNodeProfiles(
            profiles = listOf(NodeProfile.defaultEmbedded(NetworkType.TESTNET)),
            activeNodeId = "localhost-testnet",
        )
        scope1.coroutineContext[Job]?.cancelAndJoin()

        // Cold boot: verify walletRepository is ALREADY unlocked before EmbeddedNodeBackend.startNode runs!
        val walletUnlockedBeforeNodeStart = AtomicBoolean(false)
        lateinit var walletRepoRef: WalletRepository

        val observingBackend = object : EmbeddedNodeBackend {
            private var running = false
            override fun isAvailable(): Boolean = true
            override fun startNode(
                network: String,
                dataDir: String,
                rpcPort: Int,
                p2pPort: Int,
                pruneBlocks: Int,
            ): String {
                walletUnlockedBeforeNodeStart.set(walletRepoRef.state.value.isUnlocked)
                running = true
                return "cafebabe".repeat(8)
            }

            override fun stopNode() {
                running = false
            }

            override fun isRunning(): Boolean = running
            override fun getActiveNetwork(): String? = if (running) "testnet" else null
            override fun getRpcPort(): Int = 28332
            override fun getRpcCookie(): String? = if (running) "cafebabe".repeat(8) else null
            override fun getLastError(): String? = null
        }

        val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore2 = PreferenceDataStoreFactory.create(
                scope = scope2,
                produceFile = { prefsFile },
            )
            val settings2 = SettingsRepository(dataStore2)
            val embeddedController = EmbeddedNodeController(
                baseDataDir = tempFolder.newFolder("node-boot-order-${System.nanoTime()}"),
                backend = observingBackend,
            )
            val nodeManager = NodeManager(
                store = settings2,
                embeddedNodeController = embeddedController,
            )
            val walletStore2 = FileWalletStore(walletsDir = walletsDir, sqisignBackend = sqisign)
            val walletRepo2 = WalletRepository(
                walletStore = walletStore2,
                nodeManager = nodeManager,
                settingsRepository = settings2,
                sqisignBackend = sqisign,
            )
            walletRepoRef = walletRepo2
            val minerController = MinerController(hasherFactory = { WinningFakeRandomXHasher() })
            val minerRepo = MinerRepository(
                nodeManager = nodeManager,
                walletRepository = walletRepo2,
                settingsRepository = settings2,
                minerController = minerController,
                appContext = null,
                useForegroundService = false,
            )
            val container = AppContainer(
                settingsRepository = settings2,
                nodeManager = nodeManager,
                walletStore = walletStore2,
                walletRepository = walletRepo2,
                minerController = minerController,
                minerRepository = minerRepo,
                embeddedNodeController = embeddedController,
            )

            container.initialize(seedDefaultNodeIfEmpty = true)

            // Plaintext wallet MUST have been unlocked BEFORE slow node boot ran.
            assertTrue(walletUnlockedBeforeNodeStart.get())
            assertTrue(walletRepo2.state.value.isUnlocked)
            assertEquals(Network.TESTNET, walletRepo2.state.value.activeNetwork)
            assertTrue(walletRepo2.state.value.addresses.all { it.bech32mAddress.startsWith("txsl1p") })

            // Explicit user lock MUST be respected by MinerRepository (shows locked error, not missing).
            walletRepo2.lockWallet()
            val lockedErr = minerRepo.startMining(MiningMode.SINGLE_BLOCK).exceptionOrNull()
            assertNotNull(lockedErr)
            assertEquals("Wallet is locked — unlock your wallet to mine", lockedErr!!.message)

            // Deleting the only wallet MUST yield the "Create a wallet first" error.
            walletRepo2.deleteWallet(info.name).getOrThrow()
            val missingErr = minerRepo.startMining(MiningMode.SINGLE_BLOCK).exceptionOrNull()
            assertNotNull(missingErr)
            assertEquals("Create a wallet first to start mining", missingErr!!.message)

            container.close()
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
        }

        // Also verify uninitialized MinerRepository auto-initializes a plaintext wallet on peekNextPayoutAddress().
        val freshWalletsDir = tempFolder.newFolder("wallets-lazy-init-${System.nanoTime()}")
        val freshStore = FileWalletStore(walletsDir = freshWalletsDir, sqisignBackend = sqisign)
        freshStore.createWallet(name = "plain", entropy32 = ByteArray(32) { 0x42 })
        val freshContainer = createContainer(walletsDir = freshWalletsDir, sqisignBackend = sqisign)
        // Intentionally skip freshContainer.initialize() to simulate cold service race.
        val payout = freshContainer.minerRepository.peekNextPayoutAddress()
        assertEquals(0, payout.hdIndex)
        assertTrue(freshContainer.walletRepository.state.value.isUnlocked)

        // And an encrypted wallet on disk produces the locked error rather than missing-wallet error.
        val encWalletsDir = tempFolder.newFolder("wallets-enc-miner-${System.nanoTime()}")
        val encStore = FileWalletStore(walletsDir = encWalletsDir, sqisignBackend = sqisign)
        encStore.createWallet(name = "locked-vault", entropy32 = ByteArray(32) { 0x21 }, passphrase = "secret")
        val encContainer = createContainer(walletsDir = encWalletsDir, sqisignBackend = sqisign)
        encContainer.nodeManager.addOrUpdateProfile(NodeProfile.defaultEmbedded(NetworkType.TESTNET), activate = true)
        val encErr = encContainer.minerRepository.startMining(MiningMode.SINGLE_BLOCK).exceptionOrNull()
        assertNotNull(encErr)
        assertEquals("Wallet is locked — unlock your wallet to mine", encErr!!.message)
    }

    // -----------------------------------------------------------------------
    // 8. Unconfirmed Mempool Balance (Change + Incoming), 0ms Local Pending, & get_tx Fallback
    // -----------------------------------------------------------------------

    @Test
    fun unconfirmedMempoolChangeIncomingDeduplicationAndGetTxFallback() = runBlocking {
        val backend = DeterministicFakeSqisign()
        val container = createContainer(sqisignBackend = backend)
        container.initialize()

        val created = container.walletRepository.createWallet(
            name = "mempool-balance-wallet",
            entropy32 = ByteArray(32) { (0x60 + it).toByte() },
        ).getOrThrow()
        val key0 = created.wallet.keys.first()
        val tenXslTxid = ByteArray(32) { 0x1A.toByte() }
        val incomingTxidHex = "2b".repeat(32)
        val recipientHash = ByteArray(32) { 0x88.toByte() }
        val recipientBech32m = AddressCodec.formatBech32m(
            Network.MAINNET,
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
            recipientHash,
        )

        val failAddressHistory = AtomicBoolean(false)
        val includeRpcMempoolSent = AtomicBoolean(false)
        val includeRpcMempoolIncoming = AtomicBoolean(false)
        var lastSentTxHex: String? = null
        var lastSentTxidHex: String? = null
        var lastSentFee: Long = 0L
        var lastChangeHashHex: String? = null
        var lastChangeAmount: Long = 0L
        val getTxCallCount = AtomicInteger(0)

        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (id, method, params) = parseRpcRequest(request)
                return when (method) {
                    "info" -> rpcOk(
                        id,
                        """{"height":80,"header_height":80,"tip_hash":"${"dd".repeat(32)}","genesis_hash":"${NetworkParams.Mainnet.genesisHashHex()}","mempool_len":2,"mempool_bytes":900,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1e0fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"mainnet","coinbase_maturity":24,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":0}""",
                    )
                    "utxos" -> {
                        val queried = params?.get("addr_hashes")?.jsonArray
                            ?.map { it.jsonPrimitive.content.lowercase() }
                            .orEmpty()
                        if (key0.addrHashHex in queried) {
                            rpcOk(
                                id,
                                """[{"outpoint":{"height":20,"tx_index":0,"out_index":0},"utxo":{"txid":${bytesToJsonIntArray(tenXslTxid)},"output":{"addr_version":1,"addr_hash":${bytesToJsonIntArray(key0.addrHashBytes())},"amount":1000000000},"is_coinbase":false},"mature":true}]""",
                            )
                        } else {
                            rpcOk(id, "[]")
                        }
                    }
                    "seen_addresses" -> rpcOk(id, """["${key0.addrHashHex}"]""")
                    "address_history" -> {
                        if (failAddressHistory.get()) {
                            return rpcErr(id, -32000, "address_history temporarily unavailable")
                        }
                        val entries = mutableListOf<String>()
                        if (includeRpcMempoolIncoming.get()) {
                            entries.add(
                                """{
                                    "txid":"$incomingTxidHex",
                                    "direction":"received",
                                    "amount":250000000,
                                    "fee":500,
                                    "block_height":null,
                                    "timestamp":1796256550,
                                    "confirmations":0,
                                    "coinbase":false,
                                    "wallet_outputs":[{"out_index":0,"addr_hash":"${key0.addrHashHex}","amount":250000000}],
                                    "wallet_inputs":[],
                                    "external_outputs":[],
                                    "raw_hex":""
                                }""",
                            )
                        }
                        val sentId = lastSentTxidHex
                        if (includeRpcMempoolSent.get() && sentId != null) {
                            entries.add(
                                """{
                                    "txid":"$sentId",
                                    "direction":"sent",
                                    "amount":100000000,
                                    "fee":$lastSentFee,
                                    "block_height":null,
                                    "timestamp":1796256500,
                                    "confirmations":0,
                                    "coinbase":false,
                                    "wallet_outputs":[{"out_index":0,"addr_hash":"$lastChangeHashHex","amount":$lastChangeAmount}],
                                    "wallet_inputs":[{"outpoint":{"height":20,"tx_index":0,"out_index":0},"addr_hash":"${key0.addrHashHex}","amount":1000000000}],
                                    "external_outputs":[{"out_index":1,"addr_hash":"${HexCodec.encode(recipientHash)}","amount":100000000}],
                                    "raw_hex":"${lastSentTxHex.orEmpty()}"
                                }""",
                            )
                        }
                        // Add a confirmed baseline tx so ordering (unconfirmed strictly first) is verified.
                        entries.add(
                            """{
                                "txid":"${HexCodec.encode(tenXslTxid)}",
                                "direction":"received",
                                "amount":1000000000,
                                "fee":400,
                                "block_height":20,
                                "timestamp":1796256000,
                                "confirmations":61,
                                "coinbase":false,
                                "wallet_outputs":[{"out_index":0,"addr_hash":"${key0.addrHashHex}","amount":1000000000}],
                                "wallet_inputs":[],
                                "external_outputs":[],
                                "raw_hex":""
                            }""",
                        )
                        rpcOk(id, "[${entries.joinToString(",")}]")
                    }
                    "mempool" -> {
                        val mp = mutableListOf<String>()
                        val sentId = lastSentTxidHex
                        if (sentId != null) {
                            mp.add("""{"txid":"$sentId","fee":$lastSentFee,"bytes":450,"fee_per_byte":2.0,"inputs":1,"outputs":2}""")
                        }
                        if (includeRpcMempoolIncoming.get()) {
                            mp.add("""{"txid":"$incomingTxidHex","fee":500,"bytes":400,"fee_per_byte":1.25,"inputs":1,"outputs":1}""")
                        }
                        rpcOk(id, """{"count":${mp.size},"bytes":${mp.size * 425},"txs":[${mp.joinToString(",")}]}""")
                    }
                    "get_tx" -> {
                        getTxCallCount.incrementAndGet()
                        val reqTxid = params!!["txid"]!!.jsonPrimitive.content.lowercase()
                        when (reqTxid) {
                            incomingTxidHex -> rpcOk(
                                id,
                                """{
                                    "txid":"$incomingTxidHex",
                                    "wtxid":"$incomingTxidHex",
                                    "status":"mempool",
                                    "confirmations":0,
                                    "block_height":null,
                                    "block_hash":null,
                                    "tx_index":null,
                                    "timestamp":1796256550,
                                    "is_coinbase":false,
                                    "bytes":400,
                                    "fee":500,
                                    "fee_per_byte":1.25,
                                    "double_spend_detected":false,
                                    "inputs":[{"height":15,"tx_index":0,"out_index":0,"amount":250000500,"address":"xsl1:${"99".repeat(32)}","addr_version":1,"addr_hash":"${"99".repeat(32)}"}],
                                    "outputs":[{"index":0,"address":"${key0.address}","addr_version":1,"addr_hash":"${key0.addrHashHex}","amount":250000000}],
                                    "raw_hex":""
                                }""",
                            )
                            lastSentTxidHex -> rpcOk(
                                id,
                                """{
                                    "txid":"$lastSentTxidHex",
                                    "wtxid":"$lastSentTxidHex",
                                    "status":"mempool",
                                    "confirmations":0,
                                    "block_height":null,
                                    "block_hash":null,
                                    "tx_index":null,
                                    "timestamp":1796256500,
                                    "is_coinbase":false,
                                    "bytes":450,
                                    "fee":$lastSentFee,
                                    "fee_per_byte":2.0,
                                    "double_spend_detected":false,
                                    "inputs":[{"height":20,"tx_index":0,"out_index":0,"amount":1000000000,"address":"${key0.address}","addr_version":1,"addr_hash":"${key0.addrHashHex}"}],
                                    "outputs":[
                                        {"index":0,"address":"xsl1:$lastChangeHashHex","addr_version":1,"addr_hash":"$lastChangeHashHex","amount":$lastChangeAmount},
                                        {"index":1,"address":"$recipientBech32m","addr_version":1,"addr_hash":"${HexCodec.encode(recipientHash)}","amount":100000000}
                                    ],
                                    "raw_hex":"${lastSentTxHex.orEmpty()}"
                                }""",
                            )
                            else -> rpcErr(id, -32000, "tx not found")
                        }
                    }
                    "dsproofs" -> rpcOk(id, "[]")
                    "submit_tx" -> {
                        val txHex = params!!["tx_hex"]!!.jsonPrimitive.content
                        val tx = Transaction.fromBytes(HexCodec.decodeStrict(txHex))
                        lastSentTxHex = txHex
                        lastSentTxidHex = tx.txidHex()
                        val recipHex = HexCodec.encode(recipientHash)
                        val chgOut = tx.outputs.first { HexCodec.encode(it.addrHash) != recipHex }
                        lastChangeHashHex = HexCodec.encode(chgOut.addrHash)
                        lastChangeAmount = chgOut.amount
                        lastSentFee = 1_000_000_000L - tx.outputs.sumOf { it.amount }
                        rpcOk(id, """{"txid":"${tx.txidHex()}","fee":$lastSentFee,"bytes":${txHex.length / 2},"fast_fluff":false}""")
                    }
                    else -> rpcErr(id, -32601, "unknown RPC method: $method")
                }
            }
        }
        mockServer.start()

        container.nodeManager.addOrUpdateProfile(
            NodeProfile(
                id = "mp-node",
                name = "Mempool Node",
                rpcUrl = mockServer.url("/").toString().trimEnd('/'),
                network = NetworkType.MAINNET,
                mode = NodeMode.LOCALHOST,
            ),
            activate = true,
        )
        container.walletRepository.syncWallet(gapLimit = 1).getOrThrow()
        assertEquals(1_000_000_000L, container.walletRepository.state.value.balance.spendable)

        // (a) Spend 1 XSL from the single 10 XSL UTXO -> 0ms instant returning change (~8.9999 XSL)
        //     and unconfirmed Sent row at index 0 BEFORE any follow-up syncWallet()!
        val sendRes = container.walletRepository.sendTransaction(
            recipientAddress = recipientBech32m,
            amount = 100_000_000L,
            feeRateGrainsPerByte = 2L,
        ).getOrThrow()
        val expectedChange = sendRes.preview.changeAmount
        assertTrue(expectedChange > 899_000_000L)

        val immediateState = container.walletRepository.state.value
        assertEquals(0L, immediateState.balance.spendable)
        assertEquals(1_000_000_000L, immediateState.balance.pendingOutgoing)
        assertEquals(expectedChange, immediateState.balance.unconfirmedChange)
        assertEquals(0L, immediateState.balance.unconfirmedReceived)
        assertEquals(expectedChange, immediateState.balance.unconfirmedIncoming)
        assertEquals(expectedChange, immediateState.balance.estimatedAfterConfirm)
        assertEquals(1, immediateState.balance.unconfirmedTxCount)
        assertEquals(sendRes.tx.txidHex(), immediateState.history.first().txid)
        assertNull(immediateState.history.first().blockHeight)
        assertEquals("sent", immediateState.history.first().direction)
        assertEquals(expectedChange, immediateState.history.first().walletOutputs.single().amount)

        // (b) & (d) Sync when address_history returns BOTH our mempool spend AND a 2.5 XSL incoming payment:
        //           MUST NOT double-count our mempool spend against pendingTxRaw!
        includeRpcMempoolSent.set(true)
        includeRpcMempoolIncoming.set(true)
        container.walletRepository.syncWallet(gapLimit = 1).getOrThrow()

        val syncedState = container.walletRepository.state.value
        assertEquals(expectedChange, syncedState.balance.unconfirmedChange)
        assertEquals(250_000_000L, syncedState.balance.unconfirmedReceived)
        assertEquals(expectedChange + 250_000_000L, syncedState.balance.unconfirmedIncoming)
        assertEquals(expectedChange + 250_000_000L, syncedState.balance.estimatedAfterConfirm)
        assertEquals(2, syncedState.balance.unconfirmedTxCount)
        assertEquals(1, syncedState.history.count { it.txid == sendRes.tx.txidHex() })
        assertEquals(1, syncedState.history.count { it.txid == incomingTxidHex && it.direction == "received" && it.blockHeight == null })

        // (c) Fallback via mempool + cached get_tx when address_history fails:
        failAddressHistory.set(true)
        getTxCallCount.set(0)
        container.walletRepository.syncWallet(gapLimit = 1).getOrThrow()
        assertEquals(2, getTxCallCount.get())

        val fallbackState = container.walletRepository.state.value
        assertEquals(expectedChange, fallbackState.balance.unconfirmedChange)
        assertEquals(250_000_000L, fallbackState.balance.unconfirmedReceived)
        assertEquals(2, fallbackState.balance.unconfirmedTxCount)

        // Second sync while mempool is unchanged MUST hit mempoolTxCache (0 additional get_tx calls!).
        container.walletRepository.syncWallet(gapLimit = 1).getOrThrow()
        assertEquals(2, getTxCallCount.get())
    }
}
