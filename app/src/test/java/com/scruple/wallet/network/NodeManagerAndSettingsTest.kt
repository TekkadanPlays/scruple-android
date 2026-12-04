package com.scruple.wallet.network

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.scruple.wallet.data.settings.MinerPreferences
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.data.settings.ThemeMode
import com.scruple.wallet.network.dto.MempoolEntryDto
import com.scruple.wallet.network.dto.MempoolSummaryDto
import com.scruple.wallet.network.dto.RpcException
import com.scruple.wallet.network.node.ConnectionStatus
import com.scruple.wallet.network.node.EmbeddedNodeBackend
import com.scruple.wallet.network.node.EmbeddedNodeController
import com.scruple.wallet.network.node.EmbeddedNodeStatus
import com.scruple.wallet.network.node.FeeRateTiers
import com.scruple.wallet.network.node.InMemoryNodeProfileStore
import com.scruple.wallet.network.node.NetworkType
import com.scruple.wallet.network.node.NodeManager
import com.scruple.wallet.network.node.NodeMode
import com.scruple.wallet.network.node.NodeProfile
import com.scruple.wallet.network.rpc.RpcAuthMode
import com.scruple.wallet.network.rpc.ScrupleRpcClient
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NodeManagerAndSettingsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    // -----------------------------------------------------------------------
    // FeeRateTiers exact parity with scruple/gui/src/fees.rs
    // -----------------------------------------------------------------------

    @Test
    fun feeRateTiersEmptyMempoolDefaults() {
        val tiers = FeeRateTiers.fromMempool(MempoolSummaryDto())
        assertEquals(1L, tiers.minGrPerByte)
        assertEquals(2L, tiers.normalGrPerByte)
        assertEquals(5L, tiers.priorityGrPerByte)
        assertEquals(0, tiers.mempoolTxCount)
    }

    @Test
    fun feeRateTiersCongestedMempoolMatchesRustReferenceVector() {
        // Exact vector from scruple/gui/src/fees.rs::fee_presets_from_congested_mempool
        val rates = listOf(1.0, 2.0, 3.0, 5.0, 10.0, 12.0, 20.0)
        val txs = rates.mapIndexed { i, rate ->
            MempoolEntryDto(
                txid = "%064x".format(i),
                fee = (rate.toLong()) * 350L,
                bytes = 350,
                feePerByte = rate,
                inputs = 1,
                outputs = 2
            )
        }
        val tiers = FeeRateTiers.fromMempool(
            MempoolSummaryDto(count = 7, bytes = 7 * 350L, txs = txs)
        )
        assertEquals(1L, tiers.minGrPerByte)
        assertEquals(5L, tiers.normalGrPerByte)
        assertEquals(20L, tiers.priorityGrPerByte)
        assertEquals(7, tiers.mempoolTxCount)
    }

    @Test
    fun feeRateTiersPriorityAlwaysExceedsNormalByAtLeastOne() {
        val txs = listOf(
            MempoolEntryDto(txid = "0".repeat(64), fee = 341, bytes = 341, feePerByte = 1.0, inputs = 1, outputs = 1)
        )
        val tiers = FeeRateTiers.fromMempool(MempoolSummaryDto(count = 1, bytes = 341, txs = txs))
        assertEquals(1L, tiers.minGrPerByte)
        assertEquals(1L, tiers.normalGrPerByte)
        assertEquals(2L, tiers.priorityGrPerByte)
    }

    // -----------------------------------------------------------------------
    // NodeManager: Multi-profile, syncNow, Fee Tiers, addPeer, unbanPeer
    // -----------------------------------------------------------------------

    @Test
    fun nodeManagerSyncsNodeStateAndManagesProfilesAndPeers() = runTest {
        var supportsUnban = false
        var peerAdded = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                val method = Json.parseToJsonElement(body).jsonObject["method"]!!.jsonPrimitive.content
                return when (method) {
                    "info" -> okJson(
                        """
                        {
                          "height": 100,
                          "header_height": 105,
                          "tip_hash": "${"aa".repeat(32)}",
                          "genesis_hash": "${"bb".repeat(32)}",
                          "mempool_len": 2,
                          "mempool_bytes": 700,
                          "utxo_count": 200,
                          "pruned_below_height": 0,
                          "next_target_bits": "0x1f0fffff",
                          "peers": ["192.168.1.20:28333"],
                          "connected_peers": ${if (peerAdded) 2 else 1},
                          "ban_count": 1,
                          "network": "testnet",
                          "coinbase_maturity": 6,
                          "block_reward": 100000000,
                          "dust_floor": 5000,
                          "txindex": true,
                          "clock_skew_warnings": 0,
                          "dsproof_count": 0
                        }
                        """.trimIndent()
                    )
                    "mempool" -> okJson(
                        """
                        {
                          "count": 2,
                          "bytes": 700,
                          "txs": [
                            {"txid":"${"01".repeat(32)}","fee":1050,"bytes":350,"fee_per_byte":3.0,"inputs":1,"outputs":2},
                            {"txid":"${"02".repeat(32)}","fee":3500,"bytes":350,"fee_per_byte":10.0,"inputs":1,"outputs":2}
                          ]
                        }
                        """.trimIndent()
                    )
                    "peers" -> okJson(
                        if (peerAdded) {
                            """
                            [
                              {"id":1,"addr":"192.168.1.20:28333","advertised_addr":null,"direction":"outbound","best_height":105,"misbehavior_score":0,"connected_secs":60,"last_seen_secs":1,"rtt_ms":12},
                              {"id":2,"addr":"192.168.1.21:28333","advertised_addr":null,"direction":"outbound","best_height":105,"misbehavior_score":0,"connected_secs":1,"last_seen_secs":0,"rtt_ms":8}
                            ]
                            """.trimIndent()
                        } else {
                            """[{"id":1,"addr":"192.168.1.20:28333","advertised_addr":null,"direction":"outbound","best_height":105,"misbehavior_score":0,"connected_secs":60,"last_seen_secs":1,"rtt_ms":12}]"""
                        }
                    )
                    "ban_list" -> okJson(
                        """[{"ip":"198.51.100.4","score":100,"reason":"bad pow","banned_at":1796268000,"expires_at":1796271600,"remaining_secs":3000}]"""
                    )
                    "get_headers" -> okJson(
                        """
                        {
                          "tip_height": 100,
                          "headers": [
                            {"height":99,"hash":"${"99".repeat(32)}","prev_hash":"${"98".repeat(32)}","merkle_root":"${"11".repeat(32)}","timestamp":1796268300,"target_bits":"0x1f0fffff","nonce":1,"work":"${"00".repeat(32)}","tx_count":1,"bytes":126},
                            {"height":100,"hash":"${"aa".repeat(32)}","prev_hash":"${"99".repeat(32)}","merkle_root":"${"22".repeat(32)}","timestamp":1796268600,"target_bits":"0x1f0fffff","nonce":2,"work":"${"00".repeat(32)}","tx_count":2,"bytes":468}
                          ]
                        }
                        """.trimIndent()
                    )
                    "dsproofs" -> okJson("[]")
                    "add_peer" -> {
                        peerAdded = true
                        okJson("""{"peer":"192.168.1.21:28333","added":true}""")
                    }
                    "unban_peer" -> {
                        if (supportsUnban) {
                            okJson("""{"unbanned":true}""")
                        } else {
                            MockResponse()
                                .setResponseCode(200)
                                .setBody("""{"ok":false,"error":"unknown RPC method: unban_peer"}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(200).setBody("""{"ok":false,"error":"unknown RPC method: $method"}""")
                }
            }
        }

        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val repo = createTempSettingsRepository(dsScope)
        val manager = NodeManager(store = repo)

        val localProfile = NodeProfile(
            id = "local-testnet",
            name = "Mock Testnet Node",
            rpcUrl = server.url("/").toString(),
            network = NetworkType.TESTNET,
            mode = NodeMode.LOCALHOST,
            authToken = "abcdef0123456789"
        )
        val mainnetRemote = NodeProfile(
            id = "remote-mainnet",
            name = "Remote Mainnet",
            rpcUrl = "http://192.168.1.99:18332",
            network = NetworkType.MAINNET,
            mode = NodeMode.REMOTE,
            authToken = "feedface"
        )

        manager.addOrUpdateProfile(localProfile, activate = true)
        manager.addOrUpdateProfile(mainnetRemote, activate = false)
        assertEquals(2, manager.state.value.profiles.size)
        assertEquals("local-testnet", manager.state.value.activeProfile?.id)

        // Sync active profile
        val synced = manager.syncNow().getOrThrow()
        assertEquals(ConnectionStatus.SYNCING, synced.status) // header_height 105 > height 100
        assertEquals(100L, synced.height)
        assertEquals(105L, synced.headerHeight)
        assertNull(synced.networkMismatchWarning)
        assertEquals(2, synced.recentBlocks.size)
        assertEquals(100L, synced.recentBlocks[0].height) // newest first!
        assertEquals(99L, synced.recentBlocks[1].height)
        assertEquals(1L, synced.feeTiers.minGrPerByte)
        assertEquals(10L, synced.feeTiers.normalGrPerByte) // ceil(p50 of [3, 10]) = 10
        assertEquals(11L, synced.feeTiers.priorityGrPerByte) // max(ceil(10), 10+1) = 11
        assertEquals(1, synced.peers.size)
        assertEquals(1, synced.banList.size)

        // addPeer refreshes peers list
        val addRes = manager.addPeer("192.168.1.21:28333").getOrThrow()
        assertTrue(addRes.added)
        assertEquals(2, manager.state.value.peers.size)

        // unbanPeer against standard v0.1.0-alpha.1 node maps cleanly to UnsupportedMethod
        val unbanUnsupported = manager.unbanPeer("198.51.100.4")
        assertTrue(unbanUnsupported.isFailure)
        assertTrue(unbanUnsupported.exceptionOrNull() is RpcException.UnsupportedMethod)

        // unbanPeer succeeds if remote node supports it
        supportsUnban = true
        assertTrue(manager.unbanPeer("198.51.100.4").isSuccess)

        // Switching profile updates active node & plaintext HTTP warning
        manager.setActiveProfile("remote-mainnet").getOrThrow()
        assertEquals("remote-mainnet", manager.state.value.activeProfile?.id)
        assertTrue(manager.state.value.hasPlaintextHttpWarning)
        assertEquals(ConnectionStatus.DISCONNECTED, manager.state.value.status)

        // Verify persistence via SettingsRepository into a brand new NodeManager
        val restoredManager = NodeManager(store = repo)
        val restoredState = restoredManager.initialize()
        assertEquals(2, restoredState.profiles.size)
        assertEquals("remote-mainnet", restoredState.activeProfile?.id)

        dsScope.cancel()
    }

    @Test
    fun nodeManagerDetectsNetworkMismatchAndUnauthorized() = runTest {
        var unauthorized = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (unauthorized) {
                    return MockResponse()
                        .setResponseCode(401)
                        .setBody("""{"ok":false,"error":"unauthorized: cookie rotated"}""")
                }
                val method = Json.parseToJsonElement(request.body.readUtf8())
                    .jsonObject["method"]!!.jsonPrimitive.content
                return when (method) {
                    "info" -> okJson(
                        """{"height":5,"header_height":5,"tip_hash":"${"00".repeat(32)}","genesis_hash":"${"11".repeat(32)}","mempool_len":0,"mempool_bytes":0,"utxo_count":5,"pruned_below_height":0,"next_target_bits":"0x200fffff","peers":[],"connected_peers":0,"ban_count":0,"network":"devnet","coinbase_maturity":2,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "mempool" -> okJson("""{"count":0,"bytes":0,"txs":[]}""")
                    "peers", "ban_list", "dsproofs" -> okJson("[]")
                    "get_headers" -> okJson("""{"tip_height":5,"headers":[]}""")
                    else -> okJson("{}")
                }
            }
        }

        val manager = NodeManager()
        // Profile configured for MAINNET, but node reports "devnet"
        manager.addOrUpdateProfile(
            NodeProfile(
                id = "mismatch",
                name = "Mainnet Profile",
                rpcUrl = server.url("/").toString(),
                network = NetworkType.MAINNET,
                mode = NodeMode.LOCALHOST
            ),
            activate = true
        )

        val state = manager.syncNow().getOrThrow()
        assertEquals(ConnectionStatus.CONNECTED, state.status)
        assertNotNull(state.networkMismatchWarning)
        assertTrue(state.networkMismatchWarning!!.contains("DEVNET"))

        // Rotate cookie -> HTTP 401 -> ConnectionStatus.UNAUTHORIZED
        unauthorized = true
        val authFail = manager.syncNow()
        assertTrue(authFail.isFailure)
        assertEquals(ConnectionStatus.UNAUTHORIZED, manager.state.value.status)
    }

    @Test
    fun embeddedNodeAutoStartsInjectsCookieSwitchesNetworkAndStopsOnRemote() = runTest {
        val activeCookie = AtomicReference("")
        val activeNetwork = AtomicReference("mainnet")
        val startCount = AtomicInteger(0)
        val stopCount = AtomicInteger(0)
        val startedDataDirs = mutableListOf<String>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val expectedAuth = ScrupleRpcClient.formatBasicAuthHeader(token = activeCookie.get())
                if (request.getHeader("Authorization") != expectedAuth) {
                    return MockResponse()
                        .setResponseCode(401)
                        .setBody("""{"ok":false,"error":"unauthorized: cookie mismatch"}""")
                }
                val method = Json.parseToJsonElement(request.body.readUtf8())
                    .jsonObject["method"]!!.jsonPrimitive.content
                val net = activeNetwork.get()
                return when (method) {
                    "info" -> okJson(
                        """{"height":12,"header_height":12,"tip_hash":"${"aa".repeat(32)}","genesis_hash":"${"bb".repeat(32)}","mempool_len":0,"mempool_bytes":0,"utxo_count":1,"pruned_below_height":0,"next_target_bits":"0x1f0fffff","peers":[],"connected_peers":1,"ban_count":0,"network":"$net","coinbase_maturity":6,"block_reward":100000000,"dust_floor":5000,"txindex":false,"clock_skew_warnings":0,"dsproof_count":0}"""
                    )
                    "mempool" -> okJson("""{"count":0,"bytes":0,"txs":[]}""")
                    "peers", "ban_list", "dsproofs" -> okJson("[]")
                    "get_headers" -> okJson("""{"tip_height":12,"headers":[]}""")
                    else -> okJson("{}")
                }
            }
        }

        val fakeBackend = object : EmbeddedNodeBackend {
            @Volatile private var running = false
            @Volatile private var currentNet: String? = null
            @Volatile private var currentCookie: String? = null

            override fun isAvailable(): Boolean = true

            override fun startNode(
                network: String,
                dataDir: String,
                rpcPort: Int,
                p2pPort: Int,
                pruneBlocks: Int
            ): String {
                val n = startCount.incrementAndGet()
                val cookie = "cookie_${network}_$n"
                running = true
                currentNet = network
                currentCookie = cookie
                activeNetwork.set(network)
                activeCookie.set(cookie)
                startedDataDirs.add(dataDir)
                return cookie
            }

            override fun stopNode() {
                stopCount.incrementAndGet()
                running = false
                currentNet = null
                currentCookie = null
            }

            override fun isRunning(): Boolean = running
            override fun getActiveNetwork(): String? = currentNet
            override fun getRpcPort(): Int = server.port
            override fun getRpcCookie(): String? = currentCookie
            override fun getLastError(): String? = null
        }

        val baseDir = File(tempFolder.root, "embedded_node_test")
        val controller = EmbeddedNodeController(
            baseDataDir = baseDir,
            backend = fakeBackend,
            defaultPruneBlocks = 1_000,
        )

        // Seed a legacy NodeMode.LOCALHOST default profile (simulating APK upgrade from previous install!)
        val legacyMainnet = NodeProfile(
            id = "localhost-mainnet",
            name = "Localhost (MAINNET)",
            rpcUrl = "http://127.0.0.1:18332",
            network = NetworkType.MAINNET,
            mode = NodeMode.LOCALHOST,
            authToken = "",
        )
        val testnetEmbedded = NodeProfile.defaultLocalhost(NetworkType.TESTNET)
        val remoteProfile = NodeProfile(
            id = "remote-vps",
            name = "Remote VPS",
            rpcUrl = "https://node.example.com:18332",
            network = NetworkType.MAINNET,
            mode = NodeMode.REMOTE,
            authToken = "remote-token",
        )
        val store = InMemoryNodeProfileStore(
            initialProfiles = listOf(legacyMainnet, testnetEmbedded, remoteProfile),
            initialActiveId = legacyMainnet.id,
        )
        val manager = NodeManager(
            store = store,
            embeddedNodeController = controller,
        )

        // 1. initialize() upgrades legacy default localhost profile -> EMBEDDED and auto-starts Mainnet!
        val initState = manager.initialize()
        assertEquals(NodeMode.EMBEDDED, initState.activeProfile?.mode)
        assertEquals("On-Phone Mainnet", initState.activeProfile?.name)
        assertEquals(EmbeddedNodeStatus.RUNNING, manager.embeddedNodeState.value.status)
        assertEquals(NetworkType.MAINNET, manager.embeddedNodeState.value.activeNetwork)
        assertEquals(1, startCount.get())
        assertTrue(startedDataDirs.last().endsWith("/mainnet"))

        // 2. syncNow() authenticates using the injected fresh cookie
        val syncedMainnet = manager.syncNow().getOrThrow()
        assertEquals(ConnectionStatus.CONNECTED, syncedMainnet.status)
        assertEquals("mainnet", syncedMainnet.chainInfo?.network)

        // 3. Switch to Testnet embedded profile -> starts Testnet in isolated testnet/ dir with new cookie
        manager.setActiveProfile(testnetEmbedded.id).getOrThrow()
        assertEquals(NetworkType.TESTNET, manager.embeddedNodeState.value.activeNetwork)
        assertEquals(2, startCount.get())
        assertTrue(startedDataDirs.last().endsWith("/testnet"))
        val syncedTestnet = manager.syncNow().getOrThrow()
        assertEquals(ConnectionStatus.CONNECTED, syncedTestnet.status)
        assertEquals("testnet", syncedTestnet.chainInfo?.network)

        // 4. restartEmbeddedNode() stops & restarts with fresh cookie
        val prevCookie = activeCookie.get()
        assertTrue(manager.restartEmbeddedNode().isSuccess)
        assertEquals(3, startCount.get())
        assertTrue(stopCount.get() >= 1)
        assertFalse(prevCookie == activeCookie.get())

        // 5. Switch to REMOTE profile -> stops embedded node cleanly
        val stopsBeforeRemote = stopCount.get()
        manager.setActiveProfile(remoteProfile.id).getOrThrow()
        assertEquals(EmbeddedNodeStatus.STOPPED, manager.embeddedNodeState.value.status)
        assertEquals(stopsBeforeRemote + 1, stopCount.get())
    }

    // -----------------------------------------------------------------------
    // SettingsRepository DataStore Persistence
    // -----------------------------------------------------------------------

    @Test
    fun settingsRepositoryPersistsAllPreferences() = runTest {
        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val repo = createTempSettingsRepository(dsScope)

        // Verify defaults
        val defaults = repo.getSettings()
        assertTrue(defaults.nodeProfiles.isEmpty())
        assertNull(defaults.activeNodeId)
        assertNull(defaults.activeWalletFilename)
        assertEquals(ThemeMode.DARK, defaults.themeMode)
        assertEquals(2, defaults.minerPreferences.threads)
        assertFalse(defaults.minerPreferences.fullMemory)
        assertTrue(defaults.minerPreferences.chargingOnly)
        assertTrue(defaults.minerPreferences.pauseOnThermal)
        assertEquals(42.0f, defaults.minerPreferences.thermalLimitCelsius, 0.001f)
        assertTrue(defaults.minerPreferences.backgroundNotification)

        // Mutate every setting
        val profile1 = NodeProfile(
            id = "home-node",
            name = "Home HTTPS",
            rpcUrl = "https://node.home.arpa:18332",
            network = NetworkType.MAINNET,
            mode = NodeMode.REMOTE,
            authToken = "secret-cookie-token",
            authMode = RpcAuthMode.BOTH,
            pollIntervalSecs = 30
        )
        repo.saveNodeProfiles(listOf(profile1), activeNodeId = "home-node")
        repo.setActiveWalletFilename("vault-main.json")
        repo.setThemeMode(ThemeMode.LIGHT)
        repo.updateMinerPreferences(
            MinerPreferences(
                threads = 4,
                fullMemory = true,
                chargingOnly = false,
                pauseOnThermal = true,
                thermalLimitCelsius = 45.5f,
                backgroundNotification = false
            )
        )

        val updated = repo.getSettings()
        assertEquals(listOf(profile1), updated.nodeProfiles)
        assertEquals("home-node", updated.activeNodeId)
        assertEquals("vault-main.json", updated.activeWalletFilename)
        assertEquals(ThemeMode.LIGHT, updated.themeMode)
        assertEquals(4, updated.minerPreferences.threads)
        assertTrue(updated.minerPreferences.fullMemory)
        assertFalse(updated.minerPreferences.chargingOnly)
        assertTrue(updated.minerPreferences.pauseOnThermal)
        assertEquals(45.5f, updated.minerPreferences.thermalLimitCelsius, 0.001f)
        assertFalse(updated.minerPreferences.backgroundNotification)

        // Switch theme to SYSTEM and verify clamping on out-of-range miner prefs
        repo.setThemeMode(ThemeMode.SYSTEM)
        repo.setMinerThreads(999)
        repo.setMinerThermalLimit(100f, pauseOnThermal = false)
        val clamped = repo.getSettings()
        assertEquals(ThemeMode.SYSTEM, clamped.themeMode)
        assertEquals(MinerPreferences.MAX_THREADS, clamped.minerPreferences.threads)
        assertEquals(MinerPreferences.MAX_THERMAL_LIMIT_C, clamped.minerPreferences.thermalLimitCelsius, 0.001f)
        assertFalse(clamped.minerPreferences.pauseOnThermal)

        dsScope.cancel()
    }

    private fun createTempSettingsRepository(scope: CoroutineScope): SettingsRepository {
        val file = tempFolder.newFile("test_settings_${System.nanoTime()}.preferences_pb")
        file.delete()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file }
        )
        return SettingsRepository(dataStore)
    }

    private fun okJson(resultJson: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .setBody("""{"ok":true,"result":$resultJson}""")
}
