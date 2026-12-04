package com.scruple.wallet.core.crypto

import com.scruple.wallet.core.codec.BinaryEncoder
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.params.ScrupleConstants
import java.security.SecureRandom
import java.util.Arrays
import kotlin.math.ln

enum class EntropySource(val label: String) {
    OS_RANDOM("OS Random"),
    DICE_ROLLS("Dice Rolls (1-6)"),
    COIN_FLIPS("Coin Flips (H/T)"),
    RAW_HEX("Raw Hex (64)"),
    FREEFORM_TEXT("Freeform Text"),
}

data class EntropyStatus(
    val valid: Boolean,
    val bits: Double,
    val ready: Boolean,
    val message: String,
)

/**
 * Bring-Your-Own-Entropy (BYOE) seed engine matching `scruple/src/wallet.rs` and `gui/src/byoe.rs` bit-for-bit.
 */
object ByoeEntropy {
    const val TARGET_ENTROPY_BITS: Double = 256.0
    private val LOG2_6: Double = ln(6.0) / ln(2.0)
    private val secureRandom = SecureRandom()

    fun estimateDiceEntropyBits(rolls: String): Pair<Int, Double> {
        var count = 0
        for (ch in rolls) {
            if (ch.isWhitespace()) continue
            if (ch in '1'..'6') {
                count++
            } else {
                throw IllegalArgumentException(
                    "invalid dice roll character '$ch': expected digits '1'..'6' (whitespace ignored)"
                )
            }
        }
        return count to (count.toDouble() * LOG2_6)
    }

    fun estimateCoinEntropyBits(flips: String): Pair<Int, Double> {
        var count = 0
        for (ch in flips) {
            if (ch.isWhitespace()) continue
            if (ch == '0' || ch == '1' || ch == 'H' || ch == 'T' || ch == 'h' || ch == 't') {
                count++
            } else {
                throw IllegalArgumentException(
                    "invalid coin flip character '$ch': expected '0', '1', 'H', 'T', 'h', or 't' (whitespace ignored)"
                )
            }
        }
        return count to count.toDouble()
    }

    fun entropyFromDiceRolls(rolls: String, mixOsRng: Boolean = true): ByteArray {
        val normalized = ArrayList<Byte>(rolls.length)
        for (ch in rolls) {
            if (ch.isWhitespace()) continue
            if (ch in '1'..'6') {
                normalized.add(ch.code.toByte())
            } else {
                throw IllegalArgumentException(
                    "invalid dice roll character '$ch': expected digits '1'..'6' (whitespace ignored)"
                )
            }
        }
        val normBytes = normalized.toByteArray()
        try {
            require(normBytes.isNotEmpty()) { "dice entropy input cannot be empty" }
            if (!mixOsRng && normBytes.size < ScrupleConstants.MIN_DICE_ROLLS_PURE) {
                val bits = normBytes.size * LOG2_6
                throw IllegalArgumentException(
                    "pure dice entropy requires at least ${ScrupleConstants.MIN_DICE_ROLLS_PURE} rolls (~256 bits), " +
                        "got ${normBytes.size} (${String.format("%.1f", bits)} bits)"
                )
            }
            val hasher = Blake3.Hasher()
            hasher.updateAscii("scruple-byoe-dice-v1")
            hasher.update(normBytes)
            if (mixOsRng) {
                val osRand = ByteArray(32)
                try {
                    secureRandom.nextBytes(osRand)
                    hasher.updateByte(0)
                    hasher.update(osRand)
                } finally {
                    Arrays.fill(osRand, 0)
                }
            }
            return hasher.finalizeHash()
        } finally {
            Arrays.fill(normBytes, 0)
        }
    }

    fun entropyFromCoinFlips(flips: String, mixOsRng: Boolean = true): ByteArray {
        val normalized = ArrayList<Byte>(flips.length)
        for (ch in flips) {
            if (ch.isWhitespace()) continue
            when (ch) {
                '0', 'T', 't' -> normalized.add('0'.code.toByte())
                '1', 'H', 'h' -> normalized.add('1'.code.toByte())
                else -> throw IllegalArgumentException(
                    "invalid coin flip character '$ch': expected '0', '1', 'H', 'T', 'h', or 't' (whitespace ignored)"
                )
            }
        }
        val normBytes = normalized.toByteArray()
        try {
            require(normBytes.isNotEmpty()) { "coin flip entropy input cannot be empty" }
            if (!mixOsRng && normBytes.size < ScrupleConstants.MIN_COIN_FLIPS_PURE) {
                throw IllegalArgumentException(
                    "pure coin flip entropy requires at least ${ScrupleConstants.MIN_COIN_FLIPS_PURE} flips (256 bits), got ${normBytes.size}"
                )
            }
            val hasher = Blake3.Hasher()
            hasher.updateAscii("scruple-byoe-coins-v1")
            hasher.update(normBytes)
            if (mixOsRng) {
                val osRand = ByteArray(32)
                try {
                    secureRandom.nextBytes(osRand)
                    hasher.updateByte(0)
                    hasher.update(osRand)
                } finally {
                    Arrays.fill(osRand, 0)
                }
            }
            return hasher.finalizeHash()
        } finally {
            Arrays.fill(normBytes, 0)
        }
    }

    fun entropyFromHex(hexStr: String, mixOsRng: Boolean = true): ByteArray {
        val compact = hexStr.filterNot { it.isWhitespace() }
        val cleaned = compact.removePrefix("0x").removePrefix("0X")
        require(cleaned.length == 64) {
            "hex entropy must be exactly 64 hex characters (32 bytes), got ${cleaned.length} characters"
        }
        val decoded = HexCodec.decodeStrict(cleaned)
        if (!mixOsRng) return decoded
        val osRand = ByteArray(32)
        return try {
            secureRandom.nextBytes(osRand)
            Blake3.domainHash("scruple-byoe-hex-v1", decoded, osRand)
        } finally {
            Arrays.fill(decoded, 0)
            Arrays.fill(osRand, 0)
        }
    }

    fun entropyFromText(text: String, mixOsRng: Boolean = true): ByteArray {
        require(text.isNotEmpty()) { "text entropy input cannot be empty" }
        val utf8 = text.toByteArray(Charsets.UTF_8)
        try {
            if (!mixOsRng && utf8.size < ScrupleConstants.MIN_FREEFORM_BYTES_PURE) {
                throw IllegalArgumentException(
                    "pure text entropy requires at least ${ScrupleConstants.MIN_FREEFORM_BYTES_PURE} bytes, " +
                        "got ${utf8.size} bytes (or enable OS RNG mixing)"
                )
            }
            return if (mixOsRng) {
                val osRand = ByteArray(32)
                try {
                    secureRandom.nextBytes(osRand)
                    val lenEnc = BinaryEncoder(8).apply { writeU64Le(utf8.size.toLong()) }.toByteArray()
                    Blake3.domainHash("scruple-byoe-text-v1-mixed", lenEnc, utf8, osRand)
                } finally {
                    Arrays.fill(osRand, 0)
                }
            } else {
                Blake3.domainHash("scruple-byoe-text-v1", utf8)
            }
        } finally {
            Arrays.fill(utf8, 0)
        }
    }

    /** Evaluate live progress status for the Create Wallet BYOE UI (mirrors `gui/src/byoe.rs`). */
    fun evaluateStatus(source: EntropySource, input: String, mixOsRng: Boolean): EntropyStatus {
        return when (source) {
            EntropySource.OS_RANDOM -> EntropyStatus(
                valid = true,
                bits = TARGET_ENTROPY_BITS,
                ready = true,
                message = "256-bit OS CSPRNG (recommended default)",
            )
            EntropySource.DICE_ROLLS -> runCatching { estimateDiceEntropyBits(input) }.fold(
                onSuccess = { (count, bits) ->
                    val ready = if (mixOsRng) count > 0 else count >= ScrupleConstants.MIN_DICE_ROLLS_PURE
                    val msg = when {
                        mixOsRng -> "$count rolls (${String.format("%.1f", bits)} / 256 bits) + 256-bit OS RNG"
                        count >= ScrupleConstants.MIN_DICE_ROLLS_PURE ->
                            "$count / ${ScrupleConstants.MIN_DICE_ROLLS_PURE} rolls (${String.format("%.1f", bits)} bits) — ready (deterministic)"
                        else ->
                            "$count / ${ScrupleConstants.MIN_DICE_ROLLS_PURE} rolls (${String.format("%.1f", bits)} / 256 bits) — need ${ScrupleConstants.MIN_DICE_ROLLS_PURE - count} more"
                    }
                    EntropyStatus(valid = true, bits = bits.coerceAtMost(TARGET_ENTROPY_BITS), ready = ready, message = msg)
                },
                onFailure = { e ->
                    EntropyStatus(valid = false, bits = 0.0, ready = false, message = e.message ?: "Invalid dice input")
                },
            )
            EntropySource.COIN_FLIPS -> runCatching { estimateCoinEntropyBits(input) }.fold(
                onSuccess = { (count, bits) ->
                    val ready = if (mixOsRng) count > 0 else count >= ScrupleConstants.MIN_COIN_FLIPS_PURE
                    val msg = when {
                        mixOsRng -> "$count flips (${bits.toInt()} / 256 bits) + 256-bit OS RNG"
                        count >= ScrupleConstants.MIN_COIN_FLIPS_PURE ->
                            "$count / ${ScrupleConstants.MIN_COIN_FLIPS_PURE} flips (${bits.toInt()} bits) — ready (deterministic)"
                        else ->
                            "$count / ${ScrupleConstants.MIN_COIN_FLIPS_PURE} flips (${bits.toInt()} / 256 bits) — need ${ScrupleConstants.MIN_COIN_FLIPS_PURE - count} more"
                    }
                    EntropyStatus(valid = true, bits = bits.coerceAtMost(TARGET_ENTROPY_BITS), ready = ready, message = msg)
                },
                onFailure = { e ->
                    EntropyStatus(valid = false, bits = 0.0, ready = false, message = e.message ?: "Invalid coin flip input")
                },
            )
            EntropySource.RAW_HEX -> {
                val cleaned = input.filterNot { it.isWhitespace() }.removePrefix("0x").removePrefix("0X")
                val badChar = cleaned.any { Character.digit(it, 16) < 0 }
                if (badChar) {
                    EntropyStatus(valid = false, bits = 0.0, ready = false, message = "Invalid hex character (expected 0-9, a-f)")
                } else {
                    val len = cleaned.length
                    val bits = (len * 4.0).coerceAtMost(TARGET_ENTROPY_BITS)
                    val ready = len == 64
                    val msg = when {
                        ready && mixOsRng -> "64 / 64 hex chars (256 bits) + 256-bit OS RNG"
                        ready -> "64 / 64 hex chars (256 bits) — exact BIP-39 vector (deterministic)"
                        else -> "$len / 64 hex chars (${bits.toInt()} / 256 bits)"
                    }
                    EntropyStatus(valid = true, bits = bits, ready = ready, message = msg)
                }
            }
            EntropySource.FREEFORM_TEXT -> {
                val bytes = input.toByteArray(Charsets.UTF_8).size
                val ready = if (mixOsRng) bytes > 0 else bytes >= ScrupleConstants.MIN_FREEFORM_BYTES_PURE
                val bits = (bytes * 8.0).coerceAtMost(TARGET_ENTROPY_BITS)
                val msg = when {
                    mixOsRng -> "$bytes bytes entered + 256-bit OS RNG"
                    bytes >= ScrupleConstants.MIN_FREEFORM_BYTES_PURE ->
                        "$bytes / ${ScrupleConstants.MIN_FREEFORM_BYTES_PURE}+ bytes — ready (deterministic)"
                    else ->
                        "$bytes / ${ScrupleConstants.MIN_FREEFORM_BYTES_PURE} bytes minimum in pure deterministic mode"
                }
                EntropyStatus(valid = true, bits = bits, ready = ready, message = msg)
            }
        }
    }

    /** Derive the 32-byte BIP-39 entropy for [source] (uses OS CSPRNG for [EntropySource.OS_RANDOM]). */
    fun deriveEntropy32(source: EntropySource, input: String, mixOsRng: Boolean = true): ByteArray {
        return when (source) {
            EntropySource.OS_RANDOM -> ByteArray(32).also { secureRandom.nextBytes(it) }
            EntropySource.DICE_ROLLS -> entropyFromDiceRolls(input, mixOsRng)
            EntropySource.COIN_FLIPS -> entropyFromCoinFlips(input, mixOsRng)
            EntropySource.RAW_HEX -> entropyFromHex(input, mixOsRng)
            EntropySource.FREEFORM_TEXT -> entropyFromText(input, mixOsRng)
        }
    }
}
