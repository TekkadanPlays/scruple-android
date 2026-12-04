package com.scruple.wallet.core.crypto

/**
 * JNI bridge to the pure-Rust SQIsign Round-3 Level 1 + ChaCha20Rng native library
 * (`libscruple_sqisign.so`), matching desktop `scruple` (`sqisign-rs 0.6.1`, `rand_chacha 0.3.1`).
 */
object SqisignNative {
    const val PK_LEN = 83
    const val SK_LEN = 270
    const val SIG_LEN = 176
    const val SEED_LEN = 32

    private val loaded: Boolean = runCatching {
        System.loadLibrary("scruple_sqisign")
        true
    }.getOrDefault(false)

    fun isAvailable(): Boolean = loaded

    /**
     * Deterministically derives an SQIsign Level 1 keypair `(pk[83], sk[270])`
     * from a 32-byte seed using `ChaCha20Rng::from_seed(seed32)` + `sqisign_rs::generate`.
     */
    fun keypairFromSeed32(seed32: ByteArray): Pair<ByteArray, ByteArray> {
        check(loaded) { "Native library libscruple_sqisign is not loaded" }
        require(seed32.size == SEED_LEN) {
            "seed32 must be exactly $SEED_LEN bytes (got ${seed32.size})"
        }
        val combined = nativeKeypairFromSeed32(seed32)
            ?: error("Native SQIsign keypair derivation failed")
        try {
            check(combined.size == PK_LEN + SK_LEN) {
                "Unexpected native keypair size: ${combined.size} (expected ${PK_LEN + SK_LEN})"
            }
            val pk = combined.copyOfRange(0, PK_LEN)
            val sk = combined.copyOfRange(PK_LEN, PK_LEN + SK_LEN)
            return Pair(pk, sk)
        } finally {
            combined.fill(0)
        }
    }

    /**
     * Signs [message] with a serialized 270-byte SQIsign Level 1 secret key,
     * returning a 176-byte compressed signature.
     */
    fun sign(sk: ByteArray, message: ByteArray): ByteArray {
        check(loaded) { "Native library libscruple_sqisign is not loaded" }
        require(sk.size == SK_LEN) {
            "Secret key must be exactly $SK_LEN bytes (got ${sk.size})"
        }
        val sig = nativeSign(sk, message)
            ?: error("Native SQIsign signing failed")
        check(sig.size == SIG_LEN) {
            "Unexpected native signature size: ${sig.size} (expected $SIG_LEN)"
        }
        return sig
    }

    /**
     * Verifies a 176-byte compressed SQIsign Level 1 [signature] against an 83-byte [pk].
     */
    fun verify(pk: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        check(loaded) { "Native library libscruple_sqisign is not loaded" }
        if (pk.size != PK_LEN || signature.size != SIG_LEN) {
            return false
        }
        return nativeVerify(pk, message, signature)
    }

    @JvmStatic
    private external fun nativeKeypairFromSeed32(seed32: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeSign(sk: ByteArray, message: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeVerify(
        pk: ByteArray,
        message: ByteArray,
        signature: ByteArray,
    ): Boolean
}
