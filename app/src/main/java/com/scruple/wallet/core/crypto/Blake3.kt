package com.scruple.wallet.core.crypto

/**
 * Pure-Kotlin implementation of the official BLAKE3-256 cryptographic hash function
 * (matches Rust `blake3 = "1.8.9"` bit-for-bit, including single-chunk and multi-chunk trees).
 */
object Blake3 {
    private const val OUT_LEN = 32
    private const val BLOCK_LEN = 64
    private const val CHUNK_LEN = 1024

    private const val CHUNK_START = 1 shl 0
    private const val CHUNK_END = 1 shl 1
    private const val PARENT = 1 shl 2
    private const val ROOT = 1 shl 3

    private val IV = intArrayOf(
        0x6A09E667,
        0xBB67AE85.toInt(),
        0x3C6EF372,
        0xA54FF53A.toInt(),
        0x510E527F,
        0x9B05688C.toInt(),
        0x1F83D9AB,
        0x5BE0CD19,
    )

    private val MSG_PERMUTATION = intArrayOf(
        2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8
    )

    /** Standard unkeyed BLAKE3-256 hash. */
    fun hash(data: ByteArray): ByteArray {
        val hasher = Hasher()
        hasher.update(data)
        return hasher.finalizeHash()
    }

    /**
     * Scruple domain-separated BLAKE3-256: `BLAKE3(domain_ascii || data)`.
     * Matches `scruple/src/crypto.rs::blake3_domain`.
     */
    fun domainHash(domain: String, data: ByteArray): ByteArray =
        domainHash(domain.toByteArray(Charsets.US_ASCII), data)

    fun domainHash(domain: ByteArray, data: ByteArray): ByteArray {
        val hasher = Hasher()
        hasher.update(domain)
        hasher.update(data)
        return hasher.finalizeHash()
    }

    fun domainHash(domain: String, vararg parts: ByteArray): ByteArray {
        val hasher = Hasher()
        hasher.update(domain.toByteArray(Charsets.US_ASCII))
        for (p in parts) {
            hasher.update(p)
        }
        return hasher.finalizeHash()
    }

    class Hasher {
        private var chunkState = ChunkState(IV.copyOf(), 0L, 0)
        private val cvStack = Array(54) { IntArray(8) }
        private var cvStackLen = 0

        fun update(input: ByteArray, offset: Int = 0, length: Int = input.size - offset): Hasher {
            var pos = offset
            val end = offset + length
            while (pos < end) {
                if (chunkState.len() == CHUNK_LEN) {
                    val chunkCv = chunkState.output().chainingValue()
                    val totalChunks = chunkState.chunkCounter + 1L
                    addChunkChainingValue(chunkCv, totalChunks)
                    chunkState = ChunkState(IV.copyOf(), totalChunks, 0)
                }
                val want = CHUNK_LEN - chunkState.len()
                val take = minOf(want, end - pos)
                chunkState.update(input, pos, take)
                pos += take
            }
            return this
        }

        fun updateByte(b: Byte): Hasher = update(byteArrayOf(b))

        fun updateAscii(s: String): Hasher = update(s.toByteArray(Charsets.US_ASCII))

        fun finalizeHash(): ByteArray {
            var output = chunkState.output()
            var parentNodesRemaining = cvStackLen
            while (parentNodesRemaining > 0) {
                parentNodesRemaining--
                output = parentOutput(
                    leftChildCv = cvStack[parentNodesRemaining],
                    rightChildCv = output.chainingValue(),
                    keyWords = IV,
                    flags = 0,
                )
            }
            return output.rootOutputBytes(OUT_LEN)
        }

        private fun addChunkChainingValue(firstCv: IntArray, totalChunks: Long) {
            var newCv = firstCv
            var tc = totalChunks
            while ((tc and 1L) == 0L) {
                newCv = parentCv(popStack(), newCv, IV, 0)
                tc = tc ushr 1
            }
            pushStack(newCv)
        }

        private fun pushStack(cv: IntArray) {
            cvStack[cvStackLen] = cv
            cvStackLen++
        }

        private fun popStack(): IntArray {
            cvStackLen--
            return cvStack[cvStackLen]
        }
    }

    private class ChunkState(
        private var chainingValue: IntArray,
        val chunkCounter: Long,
        private val flags: Int,
    ) {
        private val block = ByteArray(BLOCK_LEN)
        private var blockLen: Int = 0
        private var blocksCompressed: Int = 0

        fun len(): Int = BLOCK_LEN * blocksCompressed + blockLen

        private fun startFlag(): Int = if (blocksCompressed == 0) CHUNK_START else 0

        fun update(input: ByteArray, offset: Int, length: Int) {
            var pos = offset
            val end = offset + length
            while (pos < end) {
                if (blockLen == BLOCK_LEN) {
                    val blockWords = wordsFromLittleEndianBytes(block)
                    val out = compress(
                        chainingValue = chainingValue,
                        blockWords = blockWords,
                        counter = chunkCounter,
                        blockLen = BLOCK_LEN,
                        flags = flags or startFlag(),
                    )
                    chainingValue = out.copyOfRange(0, 8)
                    blocksCompressed++
                    block.fill(0)
                    blockLen = 0
                }
                val want = BLOCK_LEN - blockLen
                val take = minOf(want, end - pos)
                System.arraycopy(input, pos, block, blockLen, take)
                blockLen += take
                pos += take
            }
        }

        fun output(): Output {
            val padded = ByteArray(BLOCK_LEN)
            System.arraycopy(block, 0, padded, 0, blockLen)
            return Output(
                inputChainingValue = chainingValue,
                blockWords = wordsFromLittleEndianBytes(padded),
                counter = chunkCounter,
                blockLen = blockLen,
                flags = flags or startFlag() or CHUNK_END,
            )
        }
    }

    private class Output(
        private val inputChainingValue: IntArray,
        private val blockWords: IntArray,
        private val counter: Long,
        private val blockLen: Int,
        private val flags: Int,
    ) {
        fun chainingValue(): IntArray {
            val out = compress(inputChainingValue, blockWords, counter, blockLen, flags)
            return out.copyOfRange(0, 8)
        }

        fun rootOutputBytes(outLen: Int): ByteArray {
            val result = ByteArray(outLen)
            var outPos = 0
            var outputBlockCounter = 0L
            while (outPos < outLen) {
                val words = compress(
                    inputChainingValue,
                    blockWords,
                    outputBlockCounter,
                    blockLen,
                    flags or ROOT,
                )
                val blockBytes = ByteArray(64)
                for (i in 0 until 16) {
                    val w = words[i]
                    val off = i * 4
                    blockBytes[off] = (w and 0xFF).toByte()
                    blockBytes[off + 1] = ((w ushr 8) and 0xFF).toByte()
                    blockBytes[off + 2] = ((w ushr 16) and 0xFF).toByte()
                    blockBytes[off + 3] = ((w ushr 24) and 0xFF).toByte()
                }
                val take = minOf(64, outLen - outPos)
                System.arraycopy(blockBytes, 0, result, outPos, take)
                outPos += take
                outputBlockCounter++
            }
            return result
        }
    }

    private fun parentOutput(
        leftChildCv: IntArray,
        rightChildCv: IntArray,
        keyWords: IntArray,
        flags: Int,
    ): Output {
        val blockWords = IntArray(16)
        System.arraycopy(leftChildCv, 0, blockWords, 0, 8)
        System.arraycopy(rightChildCv, 0, blockWords, 8, 8)
        return Output(
            inputChainingValue = keyWords,
            blockWords = blockWords,
            counter = 0L,
            blockLen = BLOCK_LEN,
            flags = PARENT or flags,
        )
    }

    private fun parentCv(
        leftChildCv: IntArray,
        rightChildCv: IntArray,
        keyWords: IntArray,
        flags: Int,
    ): IntArray = parentOutput(leftChildCv, rightChildCv, keyWords, flags).chainingValue()

    private fun wordsFromLittleEndianBytes(bytes: ByteArray): IntArray {
        val words = IntArray(16)
        for (i in 0 until 16) {
            val off = i * 4
            words[i] = (bytes[off].toInt() and 0xFF) or
                ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                ((bytes[off + 2].toInt() and 0xFF) shl 16) or
                ((bytes[off + 3].toInt() and 0xFF) shl 24)
        }
        return words
    }

    private fun g(state: IntArray, a: Int, b: Int, c: Int, d: Int, mx: Int, my: Int) {
        state[a] = state[a] + state[b] + mx
        state[d] = Integer.rotateRight(state[d] xor state[a], 16)
        state[c] = state[c] + state[d]
        state[b] = Integer.rotateRight(state[b] xor state[c], 12)
        state[a] = state[a] + state[b] + my
        state[d] = Integer.rotateRight(state[d] xor state[a], 8)
        state[c] = state[c] + state[d]
        state[b] = Integer.rotateRight(state[b] xor state[c], 7)
    }

    private fun round(state: IntArray, m: IntArray) {
        // Columns
        g(state, 0, 4, 8, 12, m[0], m[1])
        g(state, 1, 5, 9, 13, m[2], m[3])
        g(state, 2, 6, 10, 14, m[4], m[5])
        g(state, 3, 7, 11, 15, m[6], m[7])
        // Diagonals
        g(state, 0, 5, 10, 15, m[8], m[9])
        g(state, 1, 6, 11, 12, m[10], m[11])
        g(state, 2, 7, 8, 13, m[12], m[13])
        g(state, 3, 4, 9, 14, m[14], m[15])
    }

    private fun permute(m: IntArray) {
        val permuted = IntArray(16)
        for (i in 0 until 16) {
            permuted[i] = m[MSG_PERMUTATION[i]]
        }
        System.arraycopy(permuted, 0, m, 0, 16)
    }

    private fun compress(
        chainingValue: IntArray,
        blockWords: IntArray,
        counter: Long,
        blockLen: Int,
        flags: Int,
    ): IntArray {
        val state = intArrayOf(
            chainingValue[0], chainingValue[1], chainingValue[2], chainingValue[3],
            chainingValue[4], chainingValue[5], chainingValue[6], chainingValue[7],
            IV[0], IV[1], IV[2], IV[3],
            counter.toInt(), (counter ushr 32).toInt(), blockLen, flags,
        )
        val m = blockWords.copyOf()
        round(state, m); permute(m)
        round(state, m); permute(m)
        round(state, m); permute(m)
        round(state, m); permute(m)
        round(state, m); permute(m)
        round(state, m); permute(m)
        round(state, m)

        for (i in 0 until 8) {
            state[i] = state[i] xor state[i + 8]
            state[i + 8] = state[i + 8] xor chainingValue[i]
        }
        return state
    }
}
