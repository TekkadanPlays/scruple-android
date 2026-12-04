package com.scruple.wallet.miner.pow

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class PowTargetTest {

    @Test
    fun compactTargetAndWorkMatchReferenceVectors() {
        data class Vector(
            val bits: UInt,
            val expectedTargetHex: String,
            val expectedWorkDecimal: String,
        )

        val vectors = listOf(
            Vector(
                bits = 0x1e0f_ffffu,
                expectedTargetHex = "00000fffff000000000000000000000000000000000000000000000000000000",
                expectedWorkDecimal = "1048577",
            ),
            Vector(
                bits = 0x1f0f_ffffu,
                expectedTargetHex = "000fffff00000000000000000000000000000000000000000000000000000000",
                expectedWorkDecimal = "4096",
            ),
            Vector(
                bits = 0x200f_ffffu,
                expectedTargetHex = "0fffff0000000000000000000000000000000000000000000000000000000000",
                expectedWorkDecimal = "16",
            ),
            Vector(
                bits = 0x1f7f_ffffu,
                expectedTargetHex = "007fffff00000000000000000000000000000000000000000000000000000000",
                expectedWorkDecimal = "512",
            ),
            Vector(
                bits = 0x207f_ffffu,
                expectedTargetHex = "7fffff0000000000000000000000000000000000000000000000000000000000",
                expectedWorkDecimal = "2",
            ),
            Vector(
                bits = 0x0101_0000u,
                expectedTargetHex = "0000000000000000000000000000000000000000000000000000000000000001",
                expectedWorkDecimal = BigInteger.ONE.shiftLeft(255).toString(),
            ),
        )

        for (v in vectors) {
            val target = PowTarget.bitsToTarget(v.bits)
            assertEquals("target mismatch for ${PowTarget.formatTargetBitsHex(v.bits)}", v.expectedTargetHex, PowTarget.bytesToHex(target))
            assertEquals("roundtrip mismatch for ${PowTarget.formatTargetBitsHex(v.bits)}", v.bits, PowTarget.targetToBits(target))
            assertEquals("work mismatch for ${PowTarget.formatTargetBitsHex(v.bits)}", BigInteger(v.expectedWorkDecimal), PowTarget.workFromBits(v.bits))
        }
    }

    @Test
    fun invalidCompactTargetBitsAreRejected() {
        val invalidBits = listOf(
            0x0000_0000u, // exp == 0
            0x0100_0001u, // mantissa shifted past byte 31 -> decodes to zero
            0x1e80_0000u, // negative mantissa bit (0x0080_0000) set
            0x2100_0001u, // exp > 32
            0x1e00_0000u, // mant == 0
        )
        for (bits in invalidBits) {
            assertThrows(IllegalArgumentException::class.java) {
                PowTarget.bitsToTarget(bits)
            }
        }

        // Encoding all-zero target produces smallest valid non-zero target (U256::ONE).
        val minBits = PowTarget.targetToBits(ByteArray(32))
        assertEquals(0x0101_0000u, minBits)
        assertEquals(
            "0000000000000000000000000000000000000000000000000000000000000001",
            PowTarget.bytesToHex(PowTarget.bitsToTarget(minBits)),
        )
    }

    @Test
    fun unsigned256TargetComparisonEdgeCases() {
        val target = PowTarget.bitsToTarget(0x200f_ffffu)

        // Exact equality MUST pass (hash <= target).
        assertTrue(PowTarget.hashMeetsTarget(target.copyOf(), target))

        // Target - 1 MUST pass.
        val below = target.copyOf()
        below[2] = 0xfe.toByte()
        below[3] = 0xff.toByte()
        assertTrue(PowTarget.hashMeetsTarget(below, target))

        // Target + 1 (at least-significant byte) MUST fail.
        val aboveLsb = target.copyOf()
        aboveLsb[31] = 0x01
        assertFalse(PowTarget.hashMeetsTarget(aboveLsb, target))

        // High-bit signed byte check: 0x80.. MUST be strictly GREATER than 0x7f.. (unsigned!).
        val maxSignedPositive = ByteArray(32).apply { this[0] = 0x7f.toByte() }
        val highBitSet = ByteArray(32).apply { this[0] = 0x80.toByte() }
        assertTrue(PowTarget.compareUnsigned256(highBitSet, maxSignedPositive) > 0)
        assertFalse(PowTarget.hashMeetsTarget(highBitSet, maxSignedPositive))
        assertTrue(PowTarget.hashMeetsTarget(maxSignedPositive, highBitSet))

        // All 0x00 always meets any valid non-zero target; all 0xff never meets target < MAX.
        assertTrue(PowTarget.hashMeetsTarget(ByteArray(32), target))
        assertFalse(PowTarget.hashMeetsTarget(ByteArray(32) { 0xff.toByte() }, target))

        // Reference Devnet RandomX vector hashes from protocol-spec.md Section 6.6:
        val nonce0Hash = PowTarget.hexToBytes("82472846786cb8a184a1bbf15854c495d7ab95cfae1fc3ba2d99d0e6d09de234")
        val nonce22Hash = PowTarget.hexToBytes("045c304f4fa2ace74b0ad068256e713da9d3006a097ba4cba84e50f8021c754c")
        assertFalse(PowTarget.hashMeetsTargetBits(nonce0Hash, 0x200f_ffffu))
        assertTrue(PowTarget.hashMeetsTargetBits(nonce22Hash, 0x200f_ffffu))
    }

    @Test
    fun headerNoncePatchingAndBlockPatchingMatchWireLayout() {
        val header0Hex =
            "01" +
                "aa".repeat(32) +
                "bb".repeat(32) +
                "0ab1106b00000000" + // timestamp = 1796256010
                "ffff0f20" +         // target_bits = 0x200fffff
                "0000000000000000"   // nonce = 0
        val header0 = PowTarget.hexToBytes(header0Hex)
        assertEquals(PowTarget.HEADER_SIZE, header0.size)
        assertEquals(0L, PowTarget.readNonceLe(header0))
        assertEquals(1_796_256_010L, PowTarget.readTimestampLe(header0))
        assertEquals(0x200f_ffff, PowTarget.readTargetBitsLe(header0))
        assertEquals("aa".repeat(32), PowTarget.bytesToHex(PowTarget.readPrevHash(header0)))

        // Patch nonce = 22 (0x16 LE) -> exact vector from protocol-spec.md Section 6.6.
        val header22 = PowTarget.withNonce(header0, 22L)
        val expectedHeader22Hex =
            "01" +
                "aa".repeat(32) +
                "bb".repeat(32) +
                "0ab1106b00000000" +
                "ffff0f20" +
                "1600000000000000"
        assertEquals(expectedHeader22Hex, PowTarget.bytesToHex(header22))
        assertEquals(22L, PowTarget.readNonceLe(header22))
        // Original header0 must remain untouched by withNonce.
        assertEquals(0L, PowTarget.readNonceLe(header0))

        // Unsigned 64-bit max nonce roundtrip.
        val maxNonce = -1L // 0xFFFF_FFFF_FFFF_FFFFu
        val headerMax = PowTarget.withNonce(header0, maxNonce)
        assertEquals("ffffffffffffffff", PowTarget.bytesToHex(headerMax.copyOfRange(77, 85)))
        assertEquals(maxNonce, PowTarget.readNonceLe(headerMax))

        // Block header patching preserves trailing serialized transaction bytes identically.
        val txTail = byteArrayOf(0x01, 0x01, 0x00, 0x42, 0x7f.toByte(), 0xfe.toByte())
        val templateBlock = header0 + txTail
        val solvedBlock = PowTarget.patchBlockHeader(templateBlock, header22)
        assertEquals(templateBlock.size, solvedBlock.size)
        assertArrayEquals(header22, solvedBlock.copyOfRange(0, PowTarget.HEADER_SIZE))
        assertArrayEquals(txTail, solvedBlock.copyOfRange(PowTarget.HEADER_SIZE, solvedBlock.size))
    }

    @Test
    fun randomxEpochSeedHeightBoundaries() {
        assertNull(PowTarget.randomxSeedHeight(0L))
        assertNull(PowTarget.randomxSeedHeight(1L))
        assertNull(PowTarget.randomxSeedHeight(2111L))
        assertEquals(2048L, PowTarget.randomxSeedHeight(2112L))
        assertEquals(2048L, PowTarget.randomxSeedHeight(4159L))
        assertEquals(4096L, PowTarget.randomxSeedHeight(4160L))
    }
}
