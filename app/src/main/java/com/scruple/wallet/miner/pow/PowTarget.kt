package com.scruple.wallet.miner.pow

import java.math.BigInteger

/**
 * Exact unsigned 256-bit Proof-of-Work target, compact nBits conversion, work calculation,
 * RandomX epoch seed height, and 85-byte block header nonce patching matching `scruple/src/pow.rs`.
 */
object PowTarget {
    const val HEADER_SIZE = 85
    const val HASH_SIZE = 32

    const val VERSION_OFFSET = 0
    const val PREV_HASH_OFFSET = 1
    const val MERKLE_ROOT_OFFSET = 33
    const val TIMESTAMP_OFFSET = 65
    const val TARGET_BITS_OFFSET = 73
    const val NONCE_OFFSET = 77

    const val RANDOMX_EPOCH_LENGTH = 2_048L
    const val RANDOMX_EPOCH_LAG = 64L

    private val MAX_U256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
    private val ULONG_MAX_BIG: BigInteger = BigInteger("18446744073709551615")

    /**
     * Decode compact `target_bits` (Bitcoin nBits style) into a non-zero 32-byte big-endian target.
     *
     * Matches `bits_to_target` in `scruple/src/pow.rs` bit-for-bit.
     *
     * @throws IllegalArgumentException if `bits` is invalid or decodes to zero.
     */
    fun bitsToTarget(bits: UInt): ByteArray = bitsToTarget(bits.toInt())

    /**
     * Decode compact `target_bits` (stored in a signed 32-bit `Int` bit pattern) into a
     * non-zero 32-byte big-endian target.
     */
    fun bitsToTarget(bits: Int): ByteArray {
        val exp = bits ushr 24
        val mant = bits and 0x00ff_ffff
        if (exp == 0 || exp > 32 || mant == 0 || (mant and 0x0080_0000) != 0) {
            throw IllegalArgumentException(
                "invalid compact target bits: ${formatTargetBitsHex(bits)}"
            )
        }

        val bytes = ByteArray(HASH_SIZE)
        val mantBytes = byteArrayOf(
            (mant ushr 16).toByte(),
            (mant ushr 8).toByte(),
            mant.toByte(),
        )
        // Place the 3-byte mantissa so its MSB sits at byte index (32 - exp).
        val start = maxOf(0, HASH_SIZE - exp)
        for (i in 0 until 3) {
            val idx = start + i
            if (idx < HASH_SIZE) {
                bytes[idx] = mantBytes[i]
            }
        }

        var nonZero = false
        for (b in bytes) {
            if (b != 0.toByte()) {
                nonZero = true
                break
            }
        }
        if (!nonZero) {
            throw IllegalArgumentException(
                "invalid compact target bits (decodes to zero): ${formatTargetBitsHex(bits)}"
            )
        }
        return bytes
    }

    /**
     * Encode a 32-byte big-endian unsigned 256-bit target back into canonical compact `target_bits`.
     *
     * Matches `target_to_bits` in `scruple/src/pow.rs` bit-for-bit.
     */
    fun targetToBits(targetBe: ByteArray): UInt {
        require(targetBe.size == HASH_SIZE) {
            "target must be $HASH_SIZE bytes, got ${targetBe.size}"
        }
        val firstNonZero = targetBe.indexOfFirst { it != 0.toByte() }
        if (firstNonZero < 0) {
            // Encodes U256::ONE (smallest valid non-zero target).
            return 0x0101_0000u
        }
        var exp = HASH_SIZE - firstNonZero
        var mant = 0
        for (i in 0 until 3) {
            mant = mant shl 8
            if (firstNonZero + i < HASH_SIZE) {
                mant = mant or (targetBe[firstNonZero + i].toInt() and 0xFF)
            }
        }
        // Keep bit 23 clear (positive mantissa convention).
        if ((mant and 0x0080_0000) != 0) {
            mant = mant ushr 8
            exp += 1
        }
        if (exp > 32) {
            return 0x207f_ffffu
        }
        return ((exp shl 24) or (mant and 0x007f_ffff)).toUInt()
    }

    /**
     * Unsigned big-endian comparison of two 32-byte 256-bit values.
     *
     * Returns `< 0` if `a < b`, `0` if `a == b`, `> 0` if `a > b`.
     */
    fun compareUnsigned256(a: ByteArray, b: ByteArray): Int {
        require(a.size == HASH_SIZE) { "left hash must be $HASH_SIZE bytes, got ${a.size}" }
        require(b.size == HASH_SIZE) { "right target must be $HASH_SIZE bytes, got ${b.size}" }
        for (i in 0 until HASH_SIZE) {
            val ai = a[i].toInt() and 0xFF
            val bi = b[i].toInt() and 0xFF
            if (ai != bi) {
                return ai - bi
            }
        }
        return 0
    }

    /**
     * Check whether a 32-byte RandomX output hash satisfies `U256(hash) <= U256(targetBe)`.
     */
    fun hashMeetsTarget(hash: ByteArray, targetBe: ByteArray): Boolean =
        compareUnsigned256(hash, targetBe) <= 0

    /**
     * Check whether a 32-byte RandomX output hash meets compact `targetBits`.
     */
    fun hashMeetsTargetBits(hash: ByteArray, targetBits: UInt): Boolean =
        hashMeetsTarget(hash, bitsToTarget(targetBits))

    /**
     * Check whether a 32-byte RandomX output hash meets compact `targetBits`.
     */
    fun hashMeetsTargetBits(hash: ByteArray, targetBits: Int): Boolean =
        hashMeetsTarget(hash, bitsToTarget(targetBits))

    /**
     * Estimated expected hashes (work) for a block with `targetBits`:
     * `floor(2^256 / (target + 1))` matching `work_from_bits` in `scruple/src/pow.rs`.
     */
    fun workFromBits(targetBits: Int): BigInteger {
        val target = BigInteger(1, bitsToTarget(targetBits))
        if (target == MAX_U256) {
            return BigInteger.ONE
        }
        val denom = target.add(BigInteger.ONE)
        return MAX_U256.subtract(target).divide(denom).add(BigInteger.ONE)
    }

    fun workFromBits(targetBits: UInt): BigInteger = workFromBits(targetBits.toInt())

    /**
     * Convert a "1-in-N" pool share difficulty into a 32-byte big-endian unsigned target
     * (`floor(U256::MAX / difficulty)` matching `difficulty_to_target` in `scruple/src/pow.rs`).
     */
    fun difficultyToTarget(difficulty: ULong): ByteArray {
        if (difficulty <= 1uL) {
            return ByteArray(HASH_SIZE) { 0xFF.toByte() }
        }
        val denom = BigInteger(difficulty.toString())
        return bigIntTo32Be(MAX_U256.divide(denom))
    }

    /**
     * Effective pool share target: never harder than the network block target (`max(shareTarget, netTarget)`),
     * matching `effective_share_target` in `scruple/src/pow.rs`.
     */
    fun effectiveShareTarget(shareDifficulty: ULong, networkTargetBits: Int): ByteArray {
        val netTarget = BigInteger(1, bitsToTarget(networkTargetBits))
        val shareTarget = BigInteger(1, difficultyToTarget(maxOf(1uL, shareDifficulty)))
        return bigIntTo32Be(shareTarget.max(netTarget))
    }

    /**
     * Parse an explicit hex `share_target_hex` or fall back to `shareDifficulty`, always ensuring
     * the returned target is never harder than `networkTargetBits`.
     */
    fun parseShareTarget(
        shareTargetHex: String,
        shareDifficulty: ULong,
        networkTargetBits: Int,
    ): ByteArray {
        val trimmed = shareTargetHex.trim()
        if (trimmed.isEmpty()) {
            return effectiveShareTarget(shareDifficulty, networkTargetBits)
        }
        val raw = hexToBytes(trimmed)
        require(raw.size == HASH_SIZE) {
            "share_target_hex must decode to $HASH_SIZE bytes, got ${raw.size}"
        }
        val netTarget = BigInteger(1, bitsToTarget(networkTargetBits))
        return bigIntTo32Be(BigInteger(1, raw).max(netTarget))
    }

    /**
     * Approximate achieved difficulty ("1-in-N") for a 32-byte RandomX hash (`floor(U256::MAX / hash)`),
     * matching `hash_difficulty_approx` in `scruple/src/pow.rs`.
     */
    fun hashDifficultyApprox(hash: ByteArray): ULong {
        require(hash.size == HASH_SIZE) { "hash must be $HASH_SIZE bytes, got ${hash.size}" }
        var hi = 0uL
        for (i in 0 until 8) {
            hi = (hi shl 8) or (hash[i].toInt() and 0xFF).toULong()
        }
        if (hi != 0uL) {
            return ULong.MAX_VALUE / hi
        }
        val v = BigInteger(1, hash)
        if (v <= BigInteger.ONE) return ULong.MAX_VALUE
        val diff = MAX_U256.divide(v)
        return if (diff >= ULONG_MAX_BIG) ULong.MAX_VALUE else diff.toLong().toULong()
    }

    /** Format compact difficulty/roll counts concisely (e.g., `4.10K`, `1.25M`, `3.40G`). */
    fun formatDifficultyCount(diff: ULong): String {
        val d = diff.toDouble()
        return when {
            d >= 1_000_000_000_000.0 -> String.format(java.util.Locale.US, "%.2fT", d / 1_000_000_000_000.0)
            d >= 1_000_000_000.0 -> String.format(java.util.Locale.US, "%.2fG", d / 1_000_000_000.0)
            d >= 1_000_000.0 -> String.format(java.util.Locale.US, "%.2fM", d / 1_000_000.0)
            d >= 1_000.0 -> String.format(java.util.Locale.US, "%.1fK", d / 1_000.0)
            diff > 0uL -> diff.toString()
            else -> "—"
        }
    }

    private fun bigIntTo32Be(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(HASH_SIZE)
        val srcOffset = if (raw.size > HASH_SIZE) raw.size - HASH_SIZE else 0
        val copyLen = minOf(raw.size, HASH_SIZE)
        System.arraycopy(raw, srcOffset, out, HASH_SIZE - copyLen, copyLen)
        return out
    }

    /**
     * Format compact `target_bits` as canonical lowercase `0x%08x`.
     */
    fun formatTargetBitsHex(targetBits: Int): String =
        "0x%08x".format(targetBits)

    fun formatTargetBitsHex(targetBits: UInt): String =
        formatTargetBitsHex(targetBits.toInt())

    /**
     * Compute the RandomX seed key height for a given block height.
     * Returns `null` for Epoch 0 (`height < 2048 + 64`, i.e. heights `0..=2111`).
     */
    fun randomxSeedHeight(height: Long): Long? {
        require(height >= 0L) { "height must be non-negative, got $height" }
        return if (height < RANDOMX_EPOCH_LENGTH + RANDOMX_EPOCH_LAG) {
            null
        } else {
            ((height - RANDOMX_EPOCH_LAG) / RANDOMX_EPOCH_LENGTH) * RANDOMX_EPOCH_LENGTH
        }
    }

    /**
     * Read the 64-bit little-endian nonce from an 85-byte serialized block header (`offset 77..85`).
     */
    fun readNonceLe(header: ByteArray): Long {
        require(header.size == HEADER_SIZE) {
            "block header must be $HEADER_SIZE bytes, got ${header.size}"
        }
        return readU64Le(header, NONCE_OFFSET)
    }

    /**
     * Patch the 64-bit little-endian nonce in place at bytes `77..85` of an 85-byte block header.
     * Allocation-free for hot mining loops.
     */
    fun writeNonceLe(header: ByteArray, nonce: Long) {
        require(header.size == HEADER_SIZE) {
            "block header must be $HEADER_SIZE bytes, got ${header.size}"
        }
        header[NONCE_OFFSET] = (nonce and 0xFFL).toByte()
        header[NONCE_OFFSET + 1] = ((nonce ushr 8) and 0xFFL).toByte()
        header[NONCE_OFFSET + 2] = ((nonce ushr 16) and 0xFFL).toByte()
        header[NONCE_OFFSET + 3] = ((nonce ushr 24) and 0xFFL).toByte()
        header[NONCE_OFFSET + 4] = ((nonce ushr 32) and 0xFFL).toByte()
        header[NONCE_OFFSET + 5] = ((nonce ushr 40) and 0xFFL).toByte()
        header[NONCE_OFFSET + 6] = ((nonce ushr 48) and 0xFFL).toByte()
        header[NONCE_OFFSET + 7] = ((nonce ushr 56) and 0xFFL).toByte()
    }

    /**
     * Return a copy of an 85-byte block header with `nonce` written in little-endian at bytes `77..85`.
     */
    fun withNonce(header: ByteArray, nonce: Long): ByteArray {
        require(header.size == HEADER_SIZE) {
            "block header must be $HEADER_SIZE bytes, got ${header.size}"
        }
        return header.copyOf().also { writeNonceLe(it, nonce) }
    }

    /**
     * Patch a solved 85-byte header into bytes `0..85` of a full serialized block template,
     * leaving all transaction bytes intact for `submit_block`.
     */
    fun patchBlockHeader(blockBytes: ByteArray, solvedHeader: ByteArray): ByteArray {
        require(blockBytes.size >= HEADER_SIZE) {
            "block bytes must be at least $HEADER_SIZE bytes, got ${blockBytes.size}"
        }
        require(solvedHeader.size == HEADER_SIZE) {
            "solved header must be $HEADER_SIZE bytes, got ${solvedHeader.size}"
        }
        val out = blockBytes.copyOf()
        solvedHeader.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = HEADER_SIZE)
        return out
    }

    /**
     * Read `target_bits` (little-endian u32 at offset `73..77`) from an 85-byte block header.
     */
    fun readTargetBitsLe(header: ByteArray): Int {
        require(header.size == HEADER_SIZE) {
            "block header must be $HEADER_SIZE bytes, got ${header.size}"
        }
        return (header[TARGET_BITS_OFFSET].toInt() and 0xFF) or
            ((header[TARGET_BITS_OFFSET + 1].toInt() and 0xFF) shl 8) or
            ((header[TARGET_BITS_OFFSET + 2].toInt() and 0xFF) shl 16) or
            ((header[TARGET_BITS_OFFSET + 3].toInt() and 0xFF) shl 24)
    }

    /**
     * Read `timestamp` (little-endian u64 at offset `65..73`) from an 85-byte block header.
     */
    fun readTimestampLe(header: ByteArray): Long {
        require(header.size == HEADER_SIZE) {
            "block header must be $HEADER_SIZE bytes, got ${header.size}"
        }
        return readU64Le(header, TIMESTAMP_OFFSET)
    }

    /**
     * Read `prev_hash` (bytes `1..33`) from an 85-byte block header.
     */
    fun readPrevHash(header: ByteArray): ByteArray {
        require(header.size == HEADER_SIZE) {
            "block header must be $HEADER_SIZE bytes, got ${header.size}"
        }
        return header.copyOfRange(PREV_HASH_OFFSET, PREV_HASH_OFFSET + HASH_SIZE)
    }

    /**
     * Decode a lowercase/uppercase hex string (optional `0x` prefix) into bytes.
     */
    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().removePrefix("0x").removePrefix("0X")
        require(clean.length % 2 == 0) { "hex string must have even length, got ${clean.length}" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "invalid hex character at index ${i * 2}" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    /**
     * Encode bytes as lowercase hex.
     */
    fun bytesToHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = HEX_DIGITS
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(chars)
    }

    private fun readU64Le(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = value or ((bytes[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        return value
    }

    private val HEX_DIGITS = "0123456789abcdef".toCharArray()
}
