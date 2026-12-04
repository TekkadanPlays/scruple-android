package com.scruple.wallet.network.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * Wire request envelope accepted by Scruple's hardened HTTP JSON-RPC server (`src/rpc.rs`):
 * `{"method": "<name>", "params": { ... }}`.
 *
 * `params` MUST always be a JSON object (arrays are rejected by the node).
 */
@Serializable
data class RpcRequest(
    val method: String,
    val params: JsonObject = buildJsonObject {}
)

/**
 * Wire response envelope returned by Scruple's HTTP JSON-RPC server:
 * `{"ok": true, "result": <any>}` or `{"ok": false, "error": "<message>"}`.
 */
@Serializable
data class RpcResponse(
    val ok: Boolean,
    val result: JsonElement? = null,
    val error: String? = null
)

/**
 * Typed exception hierarchy for all Scruple JSON-RPC transport, authentication,
 * serialization, and method-level errors.
 */
sealed class RpcException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause) {

    /** HTTP 401 Unauthorized — `.cookie` token missing, wrong, or rotated after node restart. */
    class Unauthorized(
        message: String = "Unauthorized: missing or invalid RPC cookie"
    ) : RpcException(message)

    /** Non-2xx HTTP response (other than 401), e.g., 400, 405, 408, 413, 431, 503. */
    class HttpError(
        val statusCode: Int,
        val rpcError: String? = null,
        message: String = buildString {
            append("HTTP $statusCode")
            if (!rpcError.isNullOrBlank()) {
                append(": ")
                append(rpcError)
            }
        }
    ) : RpcException(message)

    /** JSON-RPC method-level failure (`{"ok": false, "error": "..."}`). */
    class MethodError(
        val method: String,
        val rpcError: String
    ) : RpcException("RPC '$method' failed: $rpcError")

    /** Remote node reported an unknown/unsupported RPC method. */
    class UnsupportedMethod(
        val method: String,
        message: String
    ) : RpcException(message)

    /** Network/transport failure: DNS, refused connection, TLS error, socket timeout. */
    class NetworkError(
        message: String,
        cause: Throwable? = null
    ) : RpcException(message, cause)

    /** Failed to serialize request, exceeded body size limit, or failed to decode JSON response. */
    class SerializationError(
        message: String,
        cause: Throwable? = null
    ) : RpcException(message, cause)
}
