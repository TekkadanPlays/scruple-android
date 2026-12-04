package com.scruple.wallet.network.rpc

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Authentication mode for Scruple JSON-RPC requests (`src/rpc.rs:verify_auth`).
 */
@Serializable
enum class RpcAuthMode {
    /** Sends `Authorization: Basic <base64("<username>:<token>")>` (default `__cookie__:<token>`). */
    BASIC_COOKIE,

    /** Sends `X-Scruple-Cookie: <token>`. */
    HEADER_COOKIE,

    /** Sends both `Authorization: Basic ...` and `X-Scruple-Cookie: <token>`. */
    BOTH
}

/**
 * Transport, URL, authentication, and timeout configuration for [ScrupleRpcClient].
 */
data class RpcEndpointConfig(
    val baseUrl: String,
    val authToken: String = "",
    val authUsername: String = DEFAULT_COOKIE_USERNAME,
    val authMode: RpcAuthMode = RpcAuthMode.BASIC_COOKIE,
    val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    val readTimeoutMs: Long = DEFAULT_READ_TIMEOUT_MS,
    val writeTimeoutMs: Long = DEFAULT_WRITE_TIMEOUT_MS,
    val callTimeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS
) {
    /** Parsed OkHttp URL for this endpoint, normalized so POST requests target the configured path (default `/`). */
    val parsedUrl: HttpUrl = parseAndNormalizeUrl(baseUrl)

    /** True when the endpoint uses TLS (`https://`). */
    val isHttps: Boolean
        get() = parsedUrl.isHttps

    /** True when the endpoint host is a loopback address (`localhost`, `127.0.0.0/8`, or `::1`). */
    val isLoopback: Boolean
        get() = isLoopbackHost(parsedUrl.host)

    /**
     * True when credentials/RPC traffic would traverse a non-loopback network over plaintext HTTP.
     * UI and node managers should display a clear security warning when this flag is true.
     */
    val hasPlaintextHttpWarning: Boolean
        get() = !isHttps && !isLoopback

    /** True when a non-blank RPC cookie or auth token has been configured. */
    val hasAuthToken: Boolean
        get() = authToken.isNotBlank()

    companion object {
        const val DEFAULT_COOKIE_USERNAME: String = "__cookie__"
        const val DEFAULT_CONNECT_TIMEOUT_MS: Long = 10_000L
        const val DEFAULT_READ_TIMEOUT_MS: Long = 30_000L
        const val DEFAULT_WRITE_TIMEOUT_MS: Long = 10_000L
        const val DEFAULT_CALL_TIMEOUT_MS: Long = 45_000L

        /**
         * Parses and validates an HTTP/HTTPS RPC URL.
         * Accepts inputs like `http://127.0.0.1:18332`, `https://node.example.com:18332/`, or `127.0.0.1:18332`
         * (defaulting bare `host:port` to `http://`).
         */
        fun parseAndNormalizeUrl(rawUrl: String): HttpUrl {
            val trimmed = rawUrl.trim()
            require(trimmed.isNotEmpty()) { "RPC URL must not be empty" }
            val withScheme = if (trimmed.contains("://")) trimmed else "http://$trimmed"
            val parsed = withScheme.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid RPC URL: '$rawUrl'")
            require(parsed.scheme == "http" || parsed.scheme == "https") {
                "RPC URL scheme must be http or https, got '${parsed.scheme}'"
            }
            return parsed
        }

        /**
         * Returns true if [host] is a standard loopback hostname or IP address
         * (`localhost`, `127.0.0.0/8`, or IPv6 `::1`).
         */
        fun isLoopbackHost(host: String): Boolean {
            val normalized = host.trim().lowercase().removePrefix("[").removeSuffix("]")
            if (normalized == "localhost" || normalized == "::1" || normalized == "0:0:0:0:0:0:0:1") {
                return true
            }
            val parts = normalized.split('.')
            if (parts.size == 4 && parts[0] == "127") {
                return parts.all { octet ->
                    val n = octet.toIntOrNull()
                    n != null && n in 0..255
                }
            }
            return false
        }
    }
}
