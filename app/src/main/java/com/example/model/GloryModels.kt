package com.example.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

enum class AppLanguage {
    FA,
    EN
}

data class SubscriptionLinkParts(
    val origin: String,
    val token: String,
    val canonicalSubUrl: String
)

@JsonClass(generateAdapter = true)
data class AppCheckResponse(
    @Json(name = "status") val status: String? = null,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "username") val username: String? = null,
    @Json(name = "daysLeft") val daysLeft: Int? = null,
    @Json(name = "totalGB") val totalGB: Double? = null,
    @Json(name = "usedBytes") val usedBytes: Long? = null,
    @Json(name = "expireAt") val expireAt: Long? = null,
    @Json(name = "subUrl") val subUrl: String? = null
)

data class SubscriptionInfo(
    val username: String,
    val daysLeft: Int,
    val totalGB: Double,
    val usedBytes: Long,
    val expireAt: Long?,
    val subUrl: String,
    val panelOrigin: String,
    val token: String,
    val brandName: String = "GLORY VPN",
    val lastSyncedAt: Long = System.currentTimeMillis()
) {
    val totalBytes: Long
        get() = (totalGB * 1024.0 * 1024.0 * 1024.0).toLong().coerceAtLeast(0L)

    val usedGB: Double
        get() = usedBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)

    val usageProgress: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    val isUnlimitedTime: Boolean
        get() = expireAt == null || expireAt <= 0L || daysLeft >= 999
}

enum class ProxyProtocol(val label: String) {
    VLESS("VLESS"),
    VMESS("VMESS"),
    TROJAN("TROJAN"),
    SHADOWSOCKS("SS"),
    UNKNOWN("PROXY")
}

data class ServerNode(
    val id: String,
    val remark: String,
    val protocol: ProxyProtocol,
    val host: String,
    val port: Int,
    val security: String,
    val network: String,
    val rawUri: String,
    val pingMs: Int? = null,
    val isTestingPing: Boolean = false
)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val connectedSinceMs: Long, val serverName: String) : ConnectionState
    data object Disconnecting : ConnectionState
}

sealed interface AuthState {
    data object CheckingSession : AuthState
    data class LoggedOut(val errorMessage: String? = null) : AuthState
    data object Verifying : AuthState
    data object Authenticated : AuthState
}

enum class LinkValidationError {
    EMPTY,
    INVALID_URL,
    NOT_PANEL_SUB_LINK
}

sealed interface LinkParseResult {
    data class Success(val parts: SubscriptionLinkParts) : LinkParseResult
    data class Failure(val error: LinkValidationError) : LinkParseResult
}

data class PersistedSession(
    val subscription: SubscriptionInfo?,
    val rawNodesPayload: String,
    val selectedServerId: String?,
    val language: AppLanguage
)
