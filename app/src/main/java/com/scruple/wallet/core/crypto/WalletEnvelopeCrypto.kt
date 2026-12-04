package com.scruple.wallet.core.crypto

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.model.WalletData
import com.scruple.wallet.core.model.WalletFileEnvelope
import com.scruple.wallet.core.params.ScrupleConstants
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.SecureRandom
import java.util.Arrays

class WalletEnvelopeException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
class EncryptedWalletPassphraseRequiredException :
    RuntimeException("wallet is encrypted; passphrase required")
class WalletDecryptionFailedException(cause: Throwable? = null) :
    RuntimeException("decryption failed (wrong passphrase or corrupted wallet file)", cause)

/**
 * Desktop-compatible `WalletFileEnvelope` v1 encryption/decryption using Argon2id
 * (`v0x13`, `m=19456`, `t=2`, `p=1`) + IETF ChaCha20-Poly1305 AEAD via BouncyCastle 1.81.
 *
 * Matches `scruple/src/wallet.rs` bit-for-bit, including exact AAD string and legacy JSON fallback.
 */
object WalletEnvelopeCrypto {
    private val secureRandom = SecureRandom()

    @OptIn(ExperimentalSerializationApi::class)
    val compactJson = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @OptIn(ExperimentalSerializationApi::class)
    val prettyJson = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    fun buildEnvelopeAad(
        version: Int,
        mCost: Int,
        tCost: Int,
        pCost: Int,
        saltHex: String,
    ): String = "scruple-wallet-v$version:argon2id:$mCost:$tCost:$pCost:$saltHex"

    fun deriveArgon2idKey(
        passphrase: ByteArray,
        salt: ByteArray,
        mCost: Int = ScrupleConstants.ARGON2_M_COST,
        tCost: Int = ScrupleConstants.ARGON2_T_COST,
        pCost: Int = ScrupleConstants.ARGON2_P_COST,
    ): ByteArray {
        require(salt.size == ScrupleConstants.SALT_LEN) { "Salt must be ${ScrupleConstants.SALT_LEN} bytes" }
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(mCost)
            .withIterations(tCost)
            .withParallelism(pCost)
            .withSalt(salt)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(32)
        gen.generateBytes(passphrase, out, 0, out.size)
        return out
    }

    /** Check whether a raw wallet JSON string is passphrase-encrypted without needing the passphrase. */
    fun isEncryptedJson(rawJson: String): Boolean {
        val elem = compactJson.parseToJsonElement(rawJson)
        val obj = elem as? JsonObject ?: return false
        return obj["encrypted"]?.jsonPrimitive?.booleanOrNull == true
    }

    /** Serialize an unencrypted wallet into a desktop-compatible pretty-printed `WalletFileEnvelope` JSON. */
    fun encodeUnencrypted(wallet: WalletData): String {
        val env = WalletFileEnvelope(
            version = ScrupleConstants.WALLET_FORMAT_VERSION,
            encrypted = false,
            wallet = wallet,
        )
        return prettyJson.encodeToString(WalletFileEnvelope.serializer(), env)
    }

    /** Encrypt [wallet] with Argon2id + ChaCha20-Poly1305 AEAD into desktop-compatible `WalletFileEnvelope` JSON. */
    fun encodeEncrypted(wallet: WalletData, passphrase: String): String {
        if (passphrase.isEmpty()) {
            throw WalletEnvelopeException("passphrase cannot be empty")
        }
        val salt = ByteArray(ScrupleConstants.SALT_LEN).also { secureRandom.nextBytes(it) }
        val nonce = ByteArray(ScrupleConstants.NONCE_LEN).also { secureRandom.nextBytes(it) }
        val passBytes = passphrase.toByteArray(Charsets.UTF_8)
        var derivedKey: ByteArray? = null
        var plaintext: ByteArray? = null
        return try {
            derivedKey = deriveArgon2idKey(
                passphrase = passBytes,
                salt = salt,
                mCost = ScrupleConstants.ARGON2_M_COST,
                tCost = ScrupleConstants.ARGON2_T_COST,
                pCost = ScrupleConstants.ARGON2_P_COST,
            )
            val saltHex = HexCodec.encode(salt)
            val nonceHex = HexCodec.encode(nonce)
            val aad = buildEnvelopeAad(
                version = ScrupleConstants.WALLET_FORMAT_VERSION,
                mCost = ScrupleConstants.ARGON2_M_COST,
                tCost = ScrupleConstants.ARGON2_T_COST,
                pCost = ScrupleConstants.ARGON2_P_COST,
                saltHex = saltHex,
            ).toByteArray(Charsets.UTF_8)

            plaintext = compactJson.encodeToString(WalletData.serializer(), wallet).toByteArray(Charsets.UTF_8)
            val ciphertext = aeadEncrypt(derivedKey, nonce, plaintext, aad)
            val env = WalletFileEnvelope(
                version = ScrupleConstants.WALLET_FORMAT_VERSION,
                encrypted = true,
                kdf = "argon2id",
                kdfMCost = ScrupleConstants.ARGON2_M_COST,
                kdfTCost = ScrupleConstants.ARGON2_T_COST,
                kdfPCost = ScrupleConstants.ARGON2_P_COST,
                saltHex = saltHex,
                nonceHex = nonceHex,
                ciphertextHex = HexCodec.encode(ciphertext),
                wallet = null,
            )
            prettyJson.encodeToString(WalletFileEnvelope.serializer(), env)
        } finally {
            Arrays.fill(passBytes, 0)
            derivedKey?.let { Arrays.fill(it, 0) }
            plaintext?.let { Arrays.fill(it, 0) }
        }
    }

    /**
     * Unified wallet decoder supporting encrypted envelopes, unencrypted envelopes, and legacy raw
     * `WalletData` JSON files (mirrors `scruple/src/wallet.rs::Wallet::load`).
     */
    fun decodeWallet(rawJson: String, passphrase: String? = null): WalletData {
        val elem = compactJson.parseToJsonElement(rawJson)
        val obj = elem as? JsonObject ?: throw WalletEnvelopeException("wallet JSON must be an object")

        if (obj.containsKey("encrypted")) {
            val env = compactJson.decodeFromString(WalletFileEnvelope.serializer(), rawJson)
            if (env.encrypted) {
                val pass = passphrase ?: throw EncryptedWalletPassphraseRequiredException()
                return decryptEnvelope(env, pass)
            }
            if (env.version != ScrupleConstants.WALLET_FORMAT_VERSION) {
                throw WalletEnvelopeException("unsupported wallet format version ${env.version}")
            }
            val wallet = env.wallet
                ?: throw WalletEnvelopeException("unencrypted wallet envelope missing payload")
            return wallet.validateAndNormalize()
        }

        // Legacy raw Wallet JSON (pre-envelope format without top-level `encrypted`).
        val wallet = compactJson.decodeFromString(WalletData.serializer(), rawJson)
        return wallet.validateAndNormalize()
    }

    fun decryptEnvelope(env: WalletFileEnvelope, passphrase: String): WalletData {
        if (env.version != ScrupleConstants.WALLET_FORMAT_VERSION) {
            throw WalletEnvelopeException("unsupported wallet format version ${env.version}")
        }
        if (env.kdf != "argon2id") throw WalletDecryptionFailedException()
        val mCost = env.kdfMCost ?: throw WalletDecryptionFailedException()
        val tCost = env.kdfTCost ?: throw WalletDecryptionFailedException()
        val pCost = env.kdfPCost ?: throw WalletDecryptionFailedException()
        if (mCost <= 0 || mCost > ScrupleConstants.MAX_ARGON2_M_COST ||
            tCost <= 0 || tCost > ScrupleConstants.MAX_ARGON2_T_COST ||
            pCost <= 0 || pCost > ScrupleConstants.MAX_ARGON2_P_COST
        ) {
            throw WalletDecryptionFailedException()
        }

        val saltHex = env.saltHex ?: throw WalletDecryptionFailedException()
        val nonceHex = env.nonceHex ?: throw WalletDecryptionFailedException()
        val ciphertextHex = env.ciphertextHex ?: throw WalletDecryptionFailedException()

        val salt = runCatching { HexCodec.decodeStrict(saltHex) }.getOrNull()
            ?.takeIf { it.size == ScrupleConstants.SALT_LEN }
            ?: throw WalletDecryptionFailedException()
        val nonce = runCatching { HexCodec.decodeStrict(nonceHex) }.getOrNull()
            ?.takeIf { it.size == ScrupleConstants.NONCE_LEN }
            ?: throw WalletDecryptionFailedException()
        val ciphertext = runCatching { HexCodec.decodeStrict(ciphertextHex) }.getOrNull()
            ?: throw WalletDecryptionFailedException()

        val passBytes = passphrase.toByteArray(Charsets.UTF_8)
        var derivedKey: ByteArray? = null
        var plaintext: ByteArray? = null
        return try {
            derivedKey = runCatching {
                deriveArgon2idKey(passBytes, salt, mCost, tCost, pCost)
            }.getOrElse { throw WalletDecryptionFailedException(it) }

            val aad = buildEnvelopeAad(env.version, mCost, tCost, pCost, saltHex).toByteArray(Charsets.UTF_8)
            plaintext = aeadDecrypt(derivedKey, nonce, ciphertext, aad)
            val jsonStr = String(plaintext, Charsets.UTF_8)
            val wallet = runCatching {
                compactJson.decodeFromString(WalletData.serializer(), jsonStr)
            }.getOrElse { throw WalletDecryptionFailedException(it) }
            wallet.validateAndNormalize()
        } finally {
            Arrays.fill(passBytes, 0)
            derivedKey?.let { Arrays.fill(it, 0) }
            plaintext?.let { Arrays.fill(it, 0) }
        }
    }

    private fun aeadEncrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), 128, nonce, aad))
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        val len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        val finalLen = cipher.doFinal(out, len)
        return out.copyOf(len + finalLen)
    }

    private fun aeadDecrypt(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), 128, nonce, aad))
        val out = ByteArray(cipher.getOutputSize(ciphertext.size))
        return try {
            val len = cipher.processBytes(ciphertext, 0, ciphertext.size, out, 0)
            val finalLen = cipher.doFinal(out, len)
            out.copyOf(len + finalLen)
        } catch (e: InvalidCipherTextException) {
            Arrays.fill(out, 0)
            throw WalletDecryptionFailedException(e)
        } catch (e: Exception) {
            Arrays.fill(out, 0)
            throw WalletDecryptionFailedException(e)
        }
    }
}
