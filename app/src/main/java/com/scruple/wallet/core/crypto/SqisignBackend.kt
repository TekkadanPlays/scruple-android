package com.scruple.wallet.core.crypto

import com.scruple.wallet.core.params.ScrupleConstants
import java.security.SecureRandom
import java.util.Arrays

/**
 * Abstraction for SQIsign Round-3 Level 1 cryptographic operations (`83 B` pk, `270 B` sk, `176 B` compressed sig).
 * Allows unit tests to run cleanly with either native `SqisignNative` JNI or deterministic test doubles.
 */
interface SqisignBackend {
    fun isAvailable(): Boolean

    /** Deterministically derive `(pubkey[83], secretKey[270])` from a 32-byte seed (`ChaCha20Rng::from_seed`). */
    fun keypairFromSeed32(seed32: ByteArray): Pair<ByteArray, ByteArray>

    /** Generate a fresh random `(pubkey[83], secretKey[270])` using OS randomness. */
    fun generateKeypair(): Pair<ByteArray, ByteArray> {
        val seed = ByteArray(32)
        SecureRandom().nextBytes(seed)
        return try {
            keypairFromSeed32(seed)
        } finally {
            Arrays.fill(seed, 0)
        }
    }

    /** Sign [message] with [secretKey], returning a 176-byte compressed SQIsign signature. */
    fun sign(secretKey: ByteArray, message: ByteArray): ByteArray

    /** Verify a 176-byte compressed SQIsign signature against an 83-byte public key. */
    fun verify(pubkey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

/**
 * Production [SqisignBackend] delegating to `com.scruple.wallet.core.crypto.SqisignNative`
 * (backed by pure-Rust `sqisign-rs 0.6.1` + `rand_chacha 0.3.1` JNI library).
 *
 * Uses cached reflection so `core/crypto` compiles cleanly independently of native build order
 * and binds seamlessly to `SqisignNative` at runtime.
 */
object NativeSqisignBackend : SqisignBackend {
    private const val NATIVE_CLASS_NAME = "com.scruple.wallet.core.crypto.SqisignNative"

    private data class NativeHandles(
        val instance: Any,
        val isAvailableMethod: java.lang.reflect.Method,
        val keypairFromSeed32Method: java.lang.reflect.Method,
        val signMethod: java.lang.reflect.Method,
        val verifyMethod: java.lang.reflect.Method,
    )

    private val handles: NativeHandles? by lazy {
        runCatching {
            val clazz = Class.forName(NATIVE_CLASS_NAME)
            val instance = clazz.getField("INSTANCE").get(null)
                ?: return@runCatching null
            NativeHandles(
                instance = instance,
                isAvailableMethod = clazz.getMethod("isAvailable"),
                keypairFromSeed32Method = clazz.getMethod("keypairFromSeed32", ByteArray::class.java),
                signMethod = clazz.getMethod("sign", ByteArray::class.java, ByteArray::class.java),
                verifyMethod = clazz.getMethod(
                    "verify",
                    ByteArray::class.java,
                    ByteArray::class.java,
                    ByteArray::class.java,
                ),
            )
        }.getOrNull()
    }

    override fun isAvailable(): Boolean {
        val h = handles ?: return false
        return runCatching { h.isAvailableMethod.invoke(h.instance) as Boolean }.getOrDefault(false)
    }

    @Suppress("UNCHECKED_CAST")
    override fun keypairFromSeed32(seed32: ByteArray): Pair<ByteArray, ByteArray> {
        require(seed32.size == 32) { "SQIsign seed must be 32 bytes" }
        val h = handles ?: error("SqisignNative JNI class is not loaded")
        val result = h.keypairFromSeed32Method.invoke(h.instance, seed32) as Pair<ByteArray, ByteArray>
        require(result.first.size == ScrupleConstants.PK_LEN) { "Invalid SQIsign pk length" }
        return result
    }

    override fun sign(secretKey: ByteArray, message: ByteArray): ByteArray {
        val h = handles ?: error("SqisignNative JNI class is not loaded")
        val sig = h.signMethod.invoke(h.instance, secretKey, message) as ByteArray
        require(sig.size == ScrupleConstants.SIG_LEN) { "Invalid SQIsign sig length" }
        return sig
    }

    override fun verify(pubkey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (pubkey.size != ScrupleConstants.PK_LEN || signature.size != ScrupleConstants.SIG_LEN) return false
        val h = handles ?: return false
        return runCatching {
            h.verifyMethod.invoke(h.instance, pubkey, message, signature) as Boolean
        }.getOrDefault(false)
    }
}
