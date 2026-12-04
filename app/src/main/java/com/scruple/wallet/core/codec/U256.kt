package com.scruple.wallet.core.codec

import com.scruple.wallet.core.model.BlockHeader
import com.scruple.wallet.core.params.NetworkParams
import com.scruple.wallet.core.params.ScrupleConstants
import java.math.BigInteger

/**
 * Exact unsigned 256-bit integer & compact target / work / LWMA-1 difficulty math
 * matching `scruple/src/pow.rs` bit-for-bit (zero floating-point operations).
 */
class U256 private constructor(val value: BigInteger) : Comparable<U256> {

    init {
        require(value.signum() >= 0 && value <= MAX_BI) { "U256 out of range" }
    }

    val isZero: Boolean get() = value.signum() == 0

    override fun compareTo(other: U256): Int = value.compareTo(other.value)

    override fun equals(other: Any?): Boolean = other is U256 && value == other.value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = HexCodec.encode(toBeBytes())

    fun toBeBytes(): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        if (raw.size <= 32) {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        } else {
            // BigInteger prepends a 0x00 sign byte when bit 255 is set.
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        }
        return out
    }

    fun saturatingAdd(rhs: U256): U256 {
        val sum = value.add(rhs.value)
        return if (sum > MAX_BI) MAX else U256(sum)
    }

    fun saturatingMulU64(rhs: Long): U256 {
        val prod = value.multiply(unsignedLongToBigInt(rhs))
        return if (prod > MAX_BI) MAX else U256(prod)
    }

    fun divU64(rhs: Long): U256 {
        require(rhs != 0L) { "Division by zero" }
        return U256(value.divide(unsignedLongToBigInt(rhs)))
    }

    /** Exact `(self * mul) / div` with unbounded intermediate, saturating only on final result > MAX. */
    fun mulDivU64(mul: Long, div: Long): U256 {
        require(div != 0L) { "Division by zero" }
        val q = value.multiply(unsignedLongToBigInt(mul)).divide(unsignedLongToBigInt(div))
        return if (q > MAX_BI) MAX else U256(q)
    }

    fun subChecked(rhs: U256): U256? {
        return if (value < rhs.value) null else U256(value.subtract(rhs.value))
    }

    fun divU256(rhs: U256): U256 {
        require(!rhs.isZero) { "Division by zero" }
        return U256(value.divide(rhs.value))
    }

    fun min(other: U256): U256 = if (this <= other) this else other

    fun max(other: U256): U256 = if (this >= other) this else other

    fun clamp(minVal: U256, maxVal: U256): U256 = when {
        this < minVal -> minVal
        this > maxVal -> maxVal
        else -> this
    }

    companion object {
        private val MAX_BI: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)

        val ZERO = U256(BigInteger.ZERO)
        val ONE = U256(BigInteger.ONE)
        val MAX = U256(MAX_BI)

        fun fromU64(v: Long): U256 = U256(unsignedLongToBigInt(v))

        fun fromBeBytes(bytes: ByteArray): U256 {
            require(bytes.size == 32) { "U256 requires exactly 32 bytes, got ${bytes.size}" }
            return U256(BigInteger(1, bytes))
        }

        private fun unsignedLongToBigInt(v: Long): BigInteger {
            return if (v >= 0L) {
                BigInteger.valueOf(v)
            } else {
                val bytes = ByteArray(8)
                var x = v
                for (i in 7 downTo 0) {
                    bytes[i] = (x and 0xFFL).toByte()
                    x = x ushr 8
                }
                BigInteger(1, bytes)
            }
        }
    }
}

/**
 * Compact PoW target, work, and LWMA-1 difficulty adjustment functions matching `scruple/src/pow.rs`.
 */
object PowMath {
    /** Decode compact `target_bits` (Bitcoin nBits style) into a non-zero 256-bit target. */
    fun bitsToTarget(bits: Long): U256 {
        val b = bits and 0xFFFF_FFFFL
        val exp = (b ushr 24).toInt()
        val mant = b and 0x00FF_FFFFL
        require(exp in 1..32 && mant != 0L && (mant and 0x0080_0000L) == 0L) {
            "Invalid compact target bits: 0x${b.toString(16).padStart(8, '0')}"
        }
        val bytes = ByteArray(32)
        val mantBytes = byteArrayOf(
            ((mant ushr 16) and 0xFF).toByte(),
            ((mant ushr 8) and 0xFF).toByte(),
            (mant and 0xFF).toByte(),
        )
        val start = (32 - exp).coerceAtLeast(0)
        for (i in 0 until 3) {
            val idx = start + i
            if (idx < 32) {
                bytes[idx] = mantBytes[i]
            }
        }
        val target = U256.fromBeBytes(bytes)
        require(!target.isZero) {
            "Invalid compact target bits (decodes to zero): 0x${b.toString(16).padStart(8, '0')}"
        }
        return target
    }

    /** Encode a 256-bit target back into canonical compact `target_bits` (unsigned 32-bit in Long). */
    fun targetToBits(target: U256): Long {
        val bytes = target.toBeBytes()
        val firstNonZero = bytes.indexOfFirst { it != 0.toByte() }
        if (firstNonZero < 0) {
            return 0x0101_0000L // Encodes U256.ONE (smallest valid non-zero target).
        }
        var exp = 32 - firstNonZero
        var mant = 0L
        for (i in 0 until 3) {
            mant = mant shl 8
            if (firstNonZero + i < 32) {
                mant = mant or (bytes[firstNonZero + i].toLong() and 0xFFL)
            }
        }
        if ((mant and 0x0080_0000L) != 0L) {
            mant = mant ushr 8
            exp += 1
        }
        if (exp > 32) {
            return 0x207F_FFFFL
        }
        return ((exp.toLong() shl 24) or (mant and 0x007F_FFFFL)) and 0xFFFF_FFFFL
    }

    /** Estimated expected hashes (work) for a block with `target_bits`: `floor(2^256 / (target + 1))`. */
    fun workFromBits(bits: Long): U256 {
        val target = bitsToTarget(bits)
        if (target == U256.MAX) return U256.ONE
        val denom = target.saturatingAdd(U256.ONE)
        val num = U256.MAX.subChecked(target)!!
        return num.divU256(denom).saturatingAdd(U256.ONE)
    }

    /** Check whether a 32-byte RandomX hash meets `target_bits` (unsigned big-endian `hash <= target`). */
    fun hashMeetsTarget(hash: ByteArray, targetBits: Long): Boolean {
        val target = bitsToTarget(targetBits)
        return U256.fromBeBytes(hash) <= target
    }

    /**
     * Per-block integer LWMA-1 difficulty adjustment with monotonic `previous_ts` rule and
     * smooth 2x single-block clamp (`scruple/src/pow.rs::next_target_bits`).
     *
     * @param recentHeaders ordered oldest -> newest, containing tip and up to `LWMA_WINDOW` preceding headers.
     */
    fun nextTargetBits(params: NetworkParams, recentHeaders: List<BlockHeader>): Long {
        if (recentHeaders.size < 2) {
            return params.initialTargetBits
        }
        val maxTarget = bitsToTarget(params.maxTargetBits)
        val t = params.targetBlockTimeSecs.coerceAtLeast(1L)
        val maxDt = (t * 6L).coerceAtLeast(1L)

        val slice = if (recentHeaders.size > ScrupleConstants.LWMA_WINDOW + 1) {
            recentHeaders.subList(recentHeaders.size - (ScrupleConstants.LWMA_WINDOW + 1), recentHeaders.size)
        } else {
            recentHeaders
        }
        val n = (slice.size - 1).toLong()

        var weightedSolvetimes = 0L
        var sumWork = U256.ZERO
        var previousTs = slice[0].timestamp
        for (k in 1 until slice.size) {
            val minNextTs = if (previousTs == Long.MAX_VALUE) Long.MAX_VALUE else previousTs + 1L
            val thisTs = maxOf(slice[k].timestamp, minNextTs)
            val dt = (thisTs - previousTs).coerceIn(1L, maxDt)
            previousTs = thisTs
            val term = k.toLong() * dt
            weightedSolvetimes = if (Long.MAX_VALUE - weightedSolvetimes < term) Long.MAX_VALUE else weightedSolvetimes + term
            val w = runCatching { workFromBits(slice[k].targetBits) }.getOrDefault(U256.ONE)
            sumWork = sumWork.saturatingAdd(w)
        }

        val expectedWeighted = (t * n * (n + 1L)) / 2L
        val avgWork = sumWork.divU64(n)
        val nextWork = avgWork.mulDivU64(expectedWeighted.coerceAtLeast(1L), weightedSolvetimes.coerceAtLeast(1L))

        val rawTarget = if (nextWork.isZero) {
            maxTarget
        } else {
            U256.MAX.divU256(nextWork).max(U256.ONE)
        }

        val tipTarget = runCatching { bitsToTarget(slice.last().targetBits) }
            .getOrDefault(maxTarget)
            .min(maxTarget)
        val minStep = tipTarget.divU64(2L).max(U256.ONE).min(maxTarget)
        val maxStep = tipTarget.saturatingMulU64(2L).min(maxTarget).max(minStep)
        val clamped = rawTarget.clamp(minStep, maxStep).min(maxTarget)

        return targetToBits(clamped)
    }
}
