package com.scruple.wallet.miner.pool

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI
import kotlin.math.roundToLong

/**
 * Wire protocol (`scruple-pool-v1`) shared between `scruple` desktop, `scruple-pool`,
 * and `scruple-android`.
 *
 * All unsigned 64-bit integers (`nonce`, `nonce_start`, `nonce_end`, `share_difficulty`,
 * `pending_grains`, `paid_grains`, `req_id`, `ts`) are parsed and serialized as exact
 * unquoted JSON integers via [ULong] so high worker nonce slices (>= 2^63) never lose precision.
 */
@OptIn(ExperimentalSerializationApi::class)
object PoolProtocol {
    const val PROTOCOL_VERSION: String = "scruple-pool-v1"
    const val PING_INTERVAL_MS: Long = 12_000L
    const val INITIAL_HANDSHAKE_TIMEOUT_MS: Long = 10_000L
    const val BASE_RECONNECT_DELAY_MS: Long = 1_500L
    const val MAX_RECONNECT_DELAY_MS: Long = 30_000L

    private val json = Json {
        ignoreUnknownKeys = true
    }

    sealed class ClientMsg {
        data class Hello(
            val protocol: String = PROTOCOL_VERSION,
            val address: String,
            val worker: String,
            val agent: String,
            val reportedHps: Double = 0.0,
        ) : ClientMsg()

        data class Submit(
            val reqId: ULong,
            val jobId: String,
            val nonce: ULong,
            val hashHex: String,
            val reportedHps: Double = 0.0,
        ) : ClientMsg()

        data class Ping(
            val ts: ULong,
            val reportedHps: Double = 0.0,
        ) : ClientMsg()
    }

    sealed class ServerMsg {
        data class Welcome(
            val protocol: String,
            val poolName: String,
            val network: String,
            val feeBps: Int,
            val maturity: ULong,
            val minPayoutGrains: ULong,
            val workerId: String,
            val shareDifficulty: ULong,
        ) : ServerMsg()

        data class Job(
            val jobId: String,
            val height: Long,
            val headerHex: String,
            val seedHash: String,
            val networkTargetBits: UInt,
            val shareTargetHex: String,
            val shareDifficulty: ULong,
            val nonceStart: ULong,
            val nonceEnd: ULong,
            val cleanJobs: Boolean,
        ) : ServerMsg()

        data class ShareAck(
            val reqId: ULong,
            val accepted: Boolean,
            val blockFound: Boolean,
            val shareDifficulty: ULong,
            val pendingGrains: ULong,
            val paidGrains: ULong,
            val acceptedShares: ULong,
            val rejectedShares: ULong,
            val reason: String? = null,
        ) : ServerMsg()

        data class Pong(
            val ts: ULong,
            val poolHps: Double,
            val workers: Int,
            val pendingGrains: ULong,
        ) : ServerMsg()

        data class Error(
            val code: String,
            val message: String,
        ) : ServerMsg()
    }

    fun encodeClientMsg(msg: ClientMsg): String {
        val obj: JsonObject = when (msg) {
            is ClientMsg.Hello -> buildJsonObject {
                put("type", JsonPrimitive("hello"))
                put("protocol", JsonPrimitive(msg.protocol))
                put("address", JsonPrimitive(msg.address))
                put("worker", JsonPrimitive(msg.worker))
                put("agent", JsonPrimitive(msg.agent))
                put("reported_hps", JsonUnquotedLiteral(sanitizeHpsU64(msg.reportedHps).toString()))
            }
            is ClientMsg.Submit -> buildJsonObject {
                put("type", JsonPrimitive("submit"))
                put("req_id", JsonUnquotedLiteral(msg.reqId.toString()))
                put("job_id", JsonPrimitive(msg.jobId))
                put("nonce", JsonUnquotedLiteral(msg.nonce.toString()))
                put("hash_hex", JsonPrimitive(msg.hashHex))
                put("reported_hps", JsonUnquotedLiteral(sanitizeHpsU64(msg.reportedHps).toString()))
            }
            is ClientMsg.Ping -> buildJsonObject {
                put("type", JsonPrimitive("ping"))
                put("ts", JsonUnquotedLiteral(msg.ts.toString()))
                put("reported_hps", JsonUnquotedLiteral(sanitizeHpsU64(msg.reportedHps).toString()))
            }
        }
        return obj.toString()
    }

    fun decodeServerMsg(raw: String): Result<ServerMsg> = runCatching {
        val obj = json.parseToJsonElement(raw).jsonObject
        val msgType = (obj.optString("type") ?: obj.reqString("op")).lowercase()
        when (msgType) {
            "welcome" -> ServerMsg.Welcome(
                protocol = obj.optString("protocol") ?: PROTOCOL_VERSION,
                poolName = obj.optString("pool_name") ?: "Scruple Pool",
                network = obj.optString("network") ?: "mainnet",
                feeBps = obj.optInt("fee_bps") ?: 0,
                maturity = obj.optULong("maturity") ?: 0uL,
                minPayoutGrains = obj.optULong("min_payout_grains") ?: 0uL,
                workerId = obj.reqString("worker_id"),
                shareDifficulty = obj.optULong("share_difficulty") ?: 1uL,
            )
            "job" -> ServerMsg.Job(
                jobId = obj.reqString("job_id"),
                height = obj.reqLong("height"),
                headerHex = obj.reqString("header_hex"),
                seedHash = obj.reqString("seed_hash"),
                networkTargetBits = obj.reqUInt("network_target_bits"),
                shareTargetHex = obj.optString("share_target_hex") ?: "",
                shareDifficulty = obj.optULong("share_difficulty") ?: 1uL,
                nonceStart = obj.reqULong("nonce_start"),
                nonceEnd = obj.reqULong("nonce_end"),
                cleanJobs = obj.optBoolean("clean_jobs") ?: false,
            )
            "share_ack" -> ServerMsg.ShareAck(
                reqId = obj.optULong("req_id") ?: 0uL,
                accepted = obj.optBoolean("accepted") ?: false,
                blockFound = obj.optBoolean("block_found") ?: false,
                shareDifficulty = obj.optULong("share_difficulty") ?: 0uL,
                pendingGrains = obj.optULong("pending_grains") ?: 0uL,
                paidGrains = obj.optULong("paid_grains") ?: 0uL,
                acceptedShares = obj.optULong("accepted_shares") ?: 0uL,
                rejectedShares = obj.optULong("rejected_shares") ?: 0uL,
                reason = obj.optString("reason"),
            )
            "pong" -> ServerMsg.Pong(
                ts = obj.optULong("ts") ?: 0uL,
                poolHps = obj.optDouble("pool_hps") ?: 0.0,
                workers = obj.optInt("workers") ?: 0,
                pendingGrains = obj.optULong("pending_grains") ?: 0uL,
            )
            "error" -> ServerMsg.Error(
                code = obj.optString("code") ?: "error",
                message = obj.optString("message") ?: "Unknown pool error",
            )
            else -> throw IllegalArgumentException("Unknown pool message type: $msgType")
        }
    }

    /**
     * Validates an open WebSocket pool URL (`ws://` or `wss://`), returning its normalized URI string.
     */
    fun validatePoolUrl(rawUrl: String): Result<String> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "Pool WebSocket URL is required (ws:// or wss://)" }
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase()
            ?: throw IllegalArgumentException("Pool URL must begin with ws:// or wss://")
        require(scheme == "ws" || scheme == "wss") {
            "Pool URL scheme must be ws:// or wss:// (got $scheme://)"
        }
        val host = uri.host
        require(!host.isNullOrBlank()) { "Pool URL must contain a valid host" }
        trimmed
    }

    private fun sanitizeHpsU64(hps: Double): ULong =
        if (hps.isFinite() && hps >= 0.0) hps.roundToLong().coerceAtLeast(0L).toULong() else 0uL

    private fun JsonObject.optElement(key: String): JsonElement? =
        this[key]?.takeUnless { it is JsonPrimitive && it.isString && it.content == "null" }

    private fun JsonObject.optString(key: String): String? {
        val el = optElement(key) as? JsonPrimitive ?: return null
        return if (el.isString) el.content else el.content.takeIf { it != "null" }
    }

    private fun JsonObject.reqString(key: String): String =
        optString(key) ?: throw IllegalArgumentException("Missing string field '$key'")

    private fun JsonObject.optBoolean(key: String): Boolean? =
        (optElement(key) as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.optInt(key: String): Int? =
        (optElement(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject.optDouble(key: String): Double? =
        (optElement(key) as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.reqLong(key: String): Long =
        (optElement(key) as? JsonPrimitive)?.longOrNull
            ?: throw IllegalArgumentException("Missing integer field '$key'")

    private fun JsonObject.reqUInt(key: String): UInt {
        val raw = (optElement(key) as? JsonPrimitive)?.content
            ?: throw IllegalArgumentException("Missing u32 field '$key'")
        return raw.toUInt()
    }

    private fun JsonObject.optULong(key: String): ULong? {
        val el = optElement(key) as? JsonPrimitive ?: return null
        if (el.content == "null") return null
        return el.content.toULongOrNull()
    }

    private fun JsonObject.reqULong(key: String): ULong =
        optULong(key) ?: throw IllegalArgumentException("Missing u64 field '$key'")
}
