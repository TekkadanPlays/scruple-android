package com.scruple.wallet.network.node

/**
 * JNI bridge to the embedded Scruple full node (`libscruple_node.so`),
 * running `scruple` (`ChainState` + `redb` + P2P + localhost JSON-RPC) in-process.
 */
object EmbeddedNodeNative {

    private val loaded: Boolean = run {
        // Avoid loading the native cdylib inside Robolectric's isolated SandboxClassLoader:
        // (1) prevents UI/service tests from spawning live P2P/RPC sockets on port 18332, and
        // (2) prevents JVM UnsatisfiedLinkError ("already loaded in another classloader")
        //     when JVM integration tests load libscruple_node.so in the system classloader.
        val loaderName = EmbeddedNodeNative::class.java.classLoader?.javaClass?.name.orEmpty()
        if (loaderName.contains("robolectric", ignoreCase = true)) {
            false
        } else {
            runCatching {
                System.loadLibrary("scruple_node")
                true
            }.getOrDefault(false)
        }
    }

    fun isAvailable(): Boolean = loaded

    /**
     * Starts the embedded Scruple node for [network] (`"mainnet"`, `"testnet"`, or `"devnet"`),
     * storing `chain.redb`, `peers.json`, and `.cookie` inside [dataDir].
     *
     * If a node is already running, it is stopped gracefully first.
     * Passing `0` for [rpcPort] or [p2pPort] binds an ephemeral port on `127.0.0.1`.
     * Passing [pruneBlocks] >= 288 enables pruning; `< 288` (e.g. `0`) runs unpruned.
     *
     * @return the fresh 64-char hex RPC cookie token required for localhost JSON-RPC requests.
     * @throws RuntimeException if starting the node fails.
     */
    fun startNode(
        network: String,
        dataDir: String,
        rpcPort: Int,
        p2pPort: Int,
        pruneBlocks: Int,
    ): String {
        check(loaded) { "Native library libscruple_node is not loaded" }
        require(network.isNotBlank()) { "network must not be blank" }
        require(dataDir.isNotBlank()) { "dataDir must not be blank" }
        require(rpcPort in 0..65535) { "rpcPort out of range: $rpcPort" }
        require(p2pPort in 0..65535) { "p2pPort out of range: $p2pPort" }
        return nativeStartNode(network, dataDir, rpcPort, p2pPort, pruneBlocks)
    }

    /**
     * Gracefully shuts down the active embedded node and waits until its TCP sockets
     * and `chain.redb` file lock are fully released.
     */
    fun stopNode() {
        if (!loaded) return
        nativeStopNode()
    }

    fun isRunning(): Boolean = loaded && nativeIsRunning()

    fun getActiveNetwork(): String? = if (!loaded) null else nativeGetActiveNetwork()

    fun getRpcPort(): Int = if (!loaded) 0 else nativeGetRpcPort()

    fun getRpcCookie(): String? = if (!loaded) null else nativeGetRpcCookie()

    fun getLastError(): String? = if (!loaded) null else nativeGetLastError()

    @JvmStatic
    private external fun nativeStartNode(
        network: String,
        dataDir: String,
        rpcPort: Int,
        p2pPort: Int,
        pruneBlocks: Int,
    ): String

    @JvmStatic
    private external fun nativeStopNode()

    @JvmStatic
    private external fun nativeIsRunning(): Boolean

    @JvmStatic
    private external fun nativeGetActiveNetwork(): String?

    @JvmStatic
    private external fun nativeGetRpcPort(): Int

    @JvmStatic
    private external fun nativeGetRpcCookie(): String?

    @JvmStatic
    private external fun nativeGetLastError(): String?
}
