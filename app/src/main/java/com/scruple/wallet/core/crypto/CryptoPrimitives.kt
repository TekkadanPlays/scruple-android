package com.scruple.wallet.core.crypto

/**
 * Cryptographic primitives contract (hashing, keypairs, signing, address encoding).
 * Concrete algorithms will be implemented against protocol-spec test vectors.
 */
interface CryptoEngine {
    fun sha256(data: ByteArray): ByteArray
}
