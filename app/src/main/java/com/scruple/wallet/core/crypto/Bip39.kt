package com.scruple.wallet.core.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Arrays
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Standard BIP-39 English mnemonic generator, validator, and 64-byte master seed derivation
 * (PBKDF2-HMAC-SHA512, 2048 iterations, empty passphrase `"mnemonic"` matching `scruple/src/wallet.rs`).
 */
object Bip39 {
    private val secureRandom = SecureRandom()

    /** Generate fresh 256-bit (32-byte) entropy and convert to a 24-word English mnemonic. */
    fun generateMnemonic24(): String {
        val entropy = ByteArray(32)
        secureRandom.nextBytes(entropy)
        return try {
            fromEntropy(entropy)
        } finally {
            Arrays.fill(entropy, 0)
        }
    }

    /**
     * Encode 16, 20, 24, 28, or 32 bytes of entropy into a canonical space-separated BIP-39 mnemonic.
     * Scruple uses 32 bytes (256 bits) -> 24 words.
     */
    fun fromEntropy(entropy: ByteArray): String {
        val entBits = entropy.size * 8
        require(entBits in setOf(128, 160, 192, 224, 256)) {
            "Invalid BIP-39 entropy length: ${entropy.size} bytes"
        }
        val checksumBits = entBits / 32
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        val totalBits = entBits + checksumBits
        val wordCount = totalBits / 11

        val words = ArrayList<String>(wordCount)
        var bitPos = 0
        for (w in 0 until wordCount) {
            var idx = 0
            for (b in 0 until 11) {
                val bit = if (bitPos < entBits) {
                    val byteVal = entropy[bitPos / 8].toInt() and 0xFF
                    (byteVal ushr (7 - (bitPos % 8))) and 1
                } else {
                    val csPos = bitPos - entBits
                    val byteVal = hash[csPos / 8].toInt() and 0xFF
                    (byteVal ushr (7 - (csPos % 8))) and 1
                }
                idx = (idx shl 1) or bit
                bitPos++
            }
            words.add(Bip39Wordlist.WORDS[idx])
        }
        return words.joinToString(" ")
    }

    /**
     * Validate a BIP-39 English mnemonic (word count, wordlist membership, and SHA-256 checksum).
     * Returns the normalized space-separated mnemonic or throws [IllegalArgumentException].
     */
    fun validateAndNormalize(phrase: String): String {
        val nfkd = Normalizer.normalize(phrase.trim(), Normalizer.Form.NFKD)
        val words = nfkd.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.lowercase() }
        require(words.size in setOf(12, 15, 18, 21, 24)) {
            "Invalid BIP-39 mnemonic word count: ${words.size} (expected 12, 15, 18, 21, or 24)"
        }
        val indices = IntArray(words.size) { i ->
            Bip39Wordlist.WORD_TO_INDEX[words[i]]
                ?: throw IllegalArgumentException("Unknown BIP-39 word: '${words[i]}'")
        }
        val totalBits = words.size * 11
        val checksumBits = totalBits / 33
        val entBits = totalBits - checksumBits
        val entropy = ByteArray(entBits / 8)
        var checksumExtracted = 0
        var bitPos = 0
        for (idx in indices) {
            for (b in 10 downTo 0) {
                val bit = (idx ushr b) and 1
                if (bitPos < entBits) {
                    if (bit == 1) {
                        val byteIdx = bitPos / 8
                        entropy[byteIdx] = (entropy[byteIdx].toInt() or (1 shl (7 - (bitPos % 8)))).toByte()
                    }
                } else {
                    checksumExtracted = (checksumExtracted shl 1) or bit
                }
                bitPos++
            }
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        Arrays.fill(entropy, 0)
        val expectedChecksum = (hash[0].toInt() and 0xFF) ushr (8 - checksumBits)
        require(checksumExtracted == expectedChecksum) {
            "Invalid BIP-39 mnemonic checksum"
        }
        return words.joinToString(" ")
    }

    fun isValid(phrase: String): Boolean = runCatching { validateAndNormalize(phrase) }.isSuccess

    /**
     * Derive the 64-byte BIP-39 master seed using PBKDF2-HMAC-SHA512 (2048 iterations).
     * Scruple always passes empty passphrase `""` (salt = `"mnemonic"`).
     */
    fun toSeed(phrase: String, passphrase: String = ""): ByteArray {
        val normalized = validateAndNormalize(phrase)
        val salt = Normalizer.normalize("mnemonic$passphrase", Normalizer.Form.NFKD)
            .toByteArray(Charsets.UTF_8)
        val chars = normalized.toCharArray()
        val spec = PBEKeySpec(chars, salt, 2048, 512)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).encoded
        } finally {
            Arrays.fill(chars, '\u0000')
            Arrays.fill(salt, 0)
            spec.clearPassword()
        }
    }
}
