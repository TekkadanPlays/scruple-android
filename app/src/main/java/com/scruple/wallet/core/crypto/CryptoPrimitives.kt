package com.scruple.wallet.core.crypto

import java.security.MessageDigest

/**
 * Cryptographic primitives contract (hashing, domain-separated BLAKE3, SQIsign).
 */
interface CryptoEngine {
    fun sha256(data: ByteArray): ByteArray
    fun blake3(data: ByteArray): ByteArray
    fun blake3Domain(domain: String, data: ByteArray): ByteArray
}

object DefaultCryptoEngine : CryptoEngine {
    override fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    override fun blake3(data: ByteArray): ByteArray = Blake3.hash(data)

    override fun blake3Domain(domain: String, data: ByteArray): ByteArray =
        Blake3.domainHash(domain, data)
}
