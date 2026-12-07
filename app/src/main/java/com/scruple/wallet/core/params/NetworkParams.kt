package com.scruple.wallet.core.params

import com.scruple.wallet.core.codec.BinaryEncoder
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.crypto.MerkleTree
import com.scruple.wallet.core.model.Block
import com.scruple.wallet.core.model.BlockHeader
import com.scruple.wallet.core.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Frozen Scruple (XSL / ℈) consensus and policy constants matching `scruple/src/params.rs`.
 */
object ScrupleConstants {
    const val NAME: String = "Scruple"
    const val TICKER: String = "XSL"
    const val SYMBOL: String = "℈"
    const val BASE_UNIT: String = "grains"

    /** 1 full Scruple (℈ / XSL) in grains (8 decimal places). */
    const val GRAINS_PER_SCRUPLE: Long = 100_000_000L

    /** Fixed tail emission: 1 XSL per block forever (no halvings, no premine). */
    const val BLOCK_REWARD: Long = GRAINS_PER_SCRUPLE

    /** Target block interval in seconds (5 minutes across all networks). */
    const val TARGET_BLOCK_TIME_SECS: Long = 300L

    /** Strict maximum serialized block size in bytes (1 MB decimal, 1:1 weight). */
    const val MAX_BLOCK_SIZE: Int = 1_000_000

    /** Maximum serialized transaction size in bytes. */
    const val MAX_TX_SIZE: Int = 100_000

    /** Consensus minimum output value: 1 grain. */
    const val CONSENSUS_MIN_OUTPUT: Long = 1L

    /** Non-consensus mempool/wallet dust policy floor: 5,000 grains (0.00005 XSL). */
    const val DUST_FLOOR: Long = 5_000L

    /** Maximum inputs, outputs, and auth entries per transaction. */
    const val MAX_TX_IO: Int = 1_024

    /** Maximum outputs allowed by standard mempool/wallet relay policy. */
    const val MAX_STANDARD_TX_OUTPUTS: Int = 64

    /** Maximum transactions per block (wire decode upper bound). */
    const val MAX_TX_PER_BLOCK: Int = 10_000

    /** Minimum transaction relay fee rate in grains per serialized byte. */
    const val MIN_RELAY_FEE_PER_BYTE: Long = 1L

    /** Maximum total serialized mempool bytes (50 MB). */
    const val MAX_MEMPOOL_BYTES: Int = 50_000_000

    /** Default mempool expiration TTL (72 hours). */
    const val DEFAULT_MEMPOOL_TTL_SECS: Long = 72L * 3_600L

    /** Number of blocks in the LWMA difficulty window. */
    const val LWMA_WINDOW: Int = 60

    /** RandomX epoch length (blocks). */
    const val RANDOMX_EPOCH_LENGTH: Long = 2_048L

    /** RandomX epoch activation lag (blocks). */
    const val RANDOMX_EPOCH_LAG: Long = 64L

    /** Maximum seconds a block timestamp may be ahead of local wall clock (20 minutes). */
    const val MAX_FUTURE_BLOCK_TIME: Long = 1_200L

    /** Supported block version (strict equality required). */
    const val BLOCK_VERSION: Int = 1

    /** Address version 1: SQIsign Round-3 Level 1 single-key. */
    const val ADDR_VERSION_SQISIGN_L1: Int = 1

    /** Address version 2: Native M-of-N SQIsign Round-3 Level 1 multisig. */
    const val ADDR_VERSION_MULTISIG_SQISIGN_L1: Int = 2

    /** Maximum cosigner public keys in a v2 multisig address/auth entry. */
    const val MAX_MULTISIG_KEYS: Int = 15

    /** Maximum shrink proofs allowed in an off-chain FSS-RBF TxBump. */
    const val MAX_RBF_SHRINK_PROOFS: Int = 4

    /** Maximum serialized TxBump payload size. */
    const val MAX_TX_BUMP_LEN: Int = MAX_TX_SIZE + MAX_RBF_SHRINK_PROOFS * 4_096

    /** Cryptographic byte sizes (SQIsign Round-3 Level 1 compressed + BLAKE3). */
    const val PK_LEN: Int = 83
    const val SIG_LEN: Int = 176
    const val SK_LEN: Int = 270
    const val HASH_LEN: Int = 32
    const val MIN_TX_AUTH_BYTES: Int = 1 + PK_LEN + SIG_LEN // 260 bytes
    const val HEADER_BYTE_LEN: Int = 85

    /** Wallet storage & HD derivation constants. */
    const val WALLET_FORMAT_VERSION: Int = 1
    const val DEFAULT_GAP_LIMIT: Int = 20
    const val MAX_UNUSED_SKIP: Int = 1_000
    const val MIN_DICE_ROLLS_PURE: Int = 99
    const val MIN_COIN_FLIPS_PURE: Int = 256
    const val MIN_FREEFORM_BYTES_PURE: Int = 32

    /** Argon2id KDF defaults & load DoS bounds. */
    const val ARGON2_M_COST: Int = 19_456
    const val ARGON2_T_COST: Int = 2
    const val ARGON2_P_COST: Int = 1
    const val MAX_ARGON2_M_COST: Int = 1_048_576
    const val MAX_ARGON2_T_COST: Int = 100
    const val MAX_ARGON2_P_COST: Int = 16
    const val SALT_LEN: Int = 16
    const val NONCE_LEN: Int = 12

    fun isSupportedAddrVersion(version: Int): Boolean =
        version == ADDR_VERSION_SQISIGN_L1 || version == ADDR_VERSION_MULTISIG_SQISIGN_L1

    /** Format atomic grains as exact 8-decimal XSL string (e.g. `100_000_000 -> "1.00000000"`). */
    fun formatXsl(grains: Long, trimTrailingZeros: Boolean = false): String {
        val sign = if (grains < 0) "-" else ""
        val abs = if (grains == Long.MIN_VALUE) {
            BigDecimal("9223372036854775808").divide(BigDecimal(GRAINS_PER_SCRUPLE))
        } else {
            BigDecimal.valueOf(kotlin.math.abs(grains), 8)
        }
        val formatted = if (trimTrailingZeros) {
            val stripped = abs.stripTrailingZeros()
            if (stripped.scale() < 0) stripped.setScale(0).toPlainString() else stripped.toPlainString()
        } else {
            abs.setScale(8, RoundingMode.UNNECESSARY).toPlainString()
        }
        return "$sign$formatted"
    }

    /** Parse a decimal XSL string (up to 8 decimal places) into atomic grains without float drift. */
    fun parseXslToGrains(input: String): Long {
        val trimmed = input.trim()
        require(trimmed.isNotEmpty()) { "Amount cannot be empty" }
        val bd = try {
            BigDecimal(trimmed)
        } catch (e: NumberFormatException) {
            throw IllegalArgumentException("Invalid XSL amount: '$trimmed'", e)
        }
        require(bd >= BigDecimal.ZERO) { "Amount cannot be negative" }
        val scaled = bd.movePointRight(8)
        require(scaled.stripTrailingZeros().scale() <= 0) {
            "Amount has more than 8 decimal places: '$trimmed'"
        }
        return try {
            scaled.longValueExact()
        } catch (e: ArithmeticException) {
            throw IllegalArgumentException("Amount overflows u64 grains: '$trimmed'", e)
        }
    }
}

enum class Network(val rpcName: String, val hrp: String) {
    MAINNET("mainnet", "xsl"),
    TESTNET("testnet", "txsl"),
    DEVNET("devnet", "dxsl");

    companion object {
        fun fromRpcName(name: String): Network = when (name.trim().lowercase()) {
            "mainnet", "main" -> MAINNET
            "testnet", "test" -> TESTNET
            "devnet", "dev" -> DEVNET
            else -> throw IllegalArgumentException("Unknown Scruple network: '$name'")
        }

        fun fromHrp(hrp: String): Network? = when (hrp.lowercase()) {
            "xsl" -> MAINNET
            "txsl" -> TESTNET
            "dxsl" -> DEVNET
            else -> null
        }
    }
}

/** Backward-compatible alias for scaffold callers. */
typealias ScrupleNetwork = Network

data class NetworkParams(
    val network: Network,
    val targetBlockTimeSecs: Long,
    val coinbaseMaturity: Long,
    val initialTargetBits: Long,
    val maxTargetBits: Long,
    val genesisTimestamp: Long,
    val genesisSeed: String,
    val p2pMagic: ByteArray,
    val defaultP2pPort: Int,
    val defaultRpcPort: Int,
    val defaultDnsSeeds: List<String>,
) {
    val hrp: String get() = network.hrp

    /** Compute the 32-byte `scruple-genesis-v1` commitment for this network. */
    fun genesisCommitment(): ByteArray {
        val enc = BinaryEncoder(genesisSeed.length + 8)
        enc.writeBytes(genesisSeed.toByteArray(Charsets.US_ASCII))
        enc.writeU64Le(genesisTimestamp)
        return Blake3.domainHash("scruple-genesis-v1", enc.toByteArray())
    }

    /** Compute the 32-byte RandomX Epoch-0 seed (`scruple-rx-genesis`) for heights `1..=2111`. */
    fun genesisRandomXSeed(): ByteArray {
        val enc = BinaryEncoder(genesisSeed.length + 8)
        enc.writeBytes(genesisSeed.toByteArray(Charsets.US_ASCII))
        enc.writeU64Le(genesisTimestamp)
        return Blake3.domainHash("scruple-rx-genesis", enc.toByteArray())
    }

    /** Construct the deterministic Genesis Block (Height 0, 126 bytes). */
    fun genesisBlock(): Block {
        val commitment = genesisCommitment()
        val coinbase = Transaction.newCoinbase(
            height = 0L,
            rewardAddrHash = commitment,
            amount = ScrupleConstants.BLOCK_REWARD,
        )
        val txs = listOf(coinbase)
        val merkleRoot = MerkleTree.blockMerkleRoot(txs)
        val header = BlockHeader(
            version = ScrupleConstants.BLOCK_VERSION,
            prevHash = commitment,
            merkleRoot = merkleRoot,
            timestamp = genesisTimestamp,
            targetBits = initialTargetBits,
            nonce = 0L,
        )
        return Block(header = header, transactions = txs)
    }

    /** Canonical 32-byte Genesis Block hash. */
    fun genesisHash(): ByteArray = genesisBlock().header.blockHash()

    /** Canonical lowercase 64-char hex Genesis Block hash. */
    fun genesisHashHex(): String = HexCodec.encode(genesisHash())

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NetworkParams) return false
        return network == other.network &&
            targetBlockTimeSecs == other.targetBlockTimeSecs &&
            coinbaseMaturity == other.coinbaseMaturity &&
            initialTargetBits == other.initialTargetBits &&
            maxTargetBits == other.maxTargetBits &&
            genesisTimestamp == other.genesisTimestamp &&
            genesisSeed == other.genesisSeed &&
            p2pMagic.contentEquals(other.p2pMagic) &&
            defaultP2pPort == other.defaultP2pPort &&
            defaultRpcPort == other.defaultRpcPort &&
            defaultDnsSeeds == other.defaultDnsSeeds
    }

    override fun hashCode(): Int {
        var result = network.hashCode()
        result = 31 * result + targetBlockTimeSecs.hashCode()
        result = 31 * result + coinbaseMaturity.hashCode()
        result = 31 * result + initialTargetBits.hashCode()
        result = 31 * result + maxTargetBits.hashCode()
        result = 31 * result + genesisTimestamp.hashCode()
        result = 31 * result + genesisSeed.hashCode()
        result = 31 * result + p2pMagic.contentHashCode()
        result = 31 * result + defaultP2pPort
        result = 31 * result + defaultRpcPort
        result = 31 * result + defaultDnsSeeds.hashCode()
        return result
    }

    companion object {
        val MAINNET_DNS_SEEDS: List<String> = listOf(
            "seed1.scruple.money:18333",
            "seed2.scruple.money:18333",
            "seed3.scruple.money:18333",
            "vm-2294.lnvps.cloud:18333",
        )

        val TESTNET_DNS_SEEDS: List<String> = listOf(
            "seed1.testnet.scruple.money:28333",
            "seed2.testnet.scruple.money:28333",
            "seed3.testnet.scruple.money:28333",
        )

        val Mainnet: NetworkParams = NetworkParams(
            network = Network.MAINNET,
            targetBlockTimeSecs = 300L,
            coinbaseMaturity = 24L,
            initialTargetBits = 0x1e0f_ffffL,
            maxTargetBits = 0x1f7f_ffffL,
            genesisTimestamp = 1_796_421_600L, // 2026-12-04 22:00:00 UTC (2026-12-04 17:00:00 EST)
            genesisSeed = "scruple-mainnet-genesis-v1",
            p2pMagic = "XSL1".toByteArray(Charsets.US_ASCII),
            defaultP2pPort = 18333,
            defaultRpcPort = 18332,
            defaultDnsSeeds = MAINNET_DNS_SEEDS,
        )

        val Testnet: NetworkParams = NetworkParams(
            network = Network.TESTNET,
            targetBlockTimeSecs = 300L,
            coinbaseMaturity = 6L,
            initialTargetBits = 0x1f0f_ffffL,
            maxTargetBits = 0x207f_ffffL,
            genesisTimestamp = 1_796_256_000L, // 2026-12-03 00:00:00 UTC
            genesisSeed = "scruple-testnet-genesis-v1",
            p2pMagic = "XSLT".toByteArray(Charsets.US_ASCII),
            defaultP2pPort = 28333,
            defaultRpcPort = 28332,
            defaultDnsSeeds = TESTNET_DNS_SEEDS,
        )

        val Devnet: NetworkParams = NetworkParams(
            network = Network.DEVNET,
            targetBlockTimeSecs = 300L,
            coinbaseMaturity = 2L,
            initialTargetBits = 0x200f_ffffL,
            maxTargetBits = 0x207f_ffffL,
            genesisTimestamp = 1_796_256_000L, // 2026-12-03 00:00:00 UTC
            genesisSeed = "scruple-devnet-genesis-v1",
            p2pMagic = "XSLD".toByteArray(Charsets.US_ASCII),
            defaultP2pPort = 18333,
            defaultRpcPort = 18332,
            defaultDnsSeeds = emptyList(),
        )

        fun forNetwork(network: Network): NetworkParams = when (network) {
            Network.MAINNET -> Mainnet
            Network.TESTNET -> Testnet
            Network.DEVNET -> Devnet
        }

        /**
         * Compute the RandomX seed block height for a given block height.
         * Returns `null` for heights `< 2048 + 64` (Epoch 0 uses `genesisRandomXSeed`).
         */
        fun randomXSeedHeight(height: Long): Long? {
            return if (height < ScrupleConstants.RANDOMX_EPOCH_LENGTH + ScrupleConstants.RANDOMX_EPOCH_LAG) {
                null
            } else {
                ((height - ScrupleConstants.RANDOMX_EPOCH_LAG) / ScrupleConstants.RANDOMX_EPOCH_LENGTH) *
                    ScrupleConstants.RANDOMX_EPOCH_LENGTH
            }
        }
    }
}
