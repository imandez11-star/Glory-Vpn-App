package com.example.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

enum class AppLanguage {
    FA,
    EN
}

enum class AppThemeMode {
    DARK,
    LIGHT
}

enum class SplitTunnelMode {
    /** Selected apps bypass VPN (direct connection). */
    BYPASS_SELECTED,
    /** Only selected apps use VPN; everything else goes direct. */
    ALLOW_SELECTED
}

data class SplitTunnelConfig(
    val enabled: Boolean = false,
    val mode: SplitTunnelMode = SplitTunnelMode.BYPASS_SELECTED,
    val selectedPackages: Set<String> = emptySet()
)

data class InstalledAppItem(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean
)

enum class LogLevel {
    INFO,
    SUCCESS,
    WARN,
    ERROR
}

data class AppLogEntry(
    val id: Long,
    val timestamp: String,
    val tag: String,
    val message: String,
    val level: LogLevel = LogLevel.INFO
)

enum class DashboardDestination {
    HOME,
    LOGS,
    SPLIT_TUNNELING,
    SETTINGS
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
    @Json(name = "name") val name: String? = null,
    @Json(name = "user") val user: String? = null,
    @Json(name = "daysLeft") val daysLeft: Int? = null,
    @Json(name = "totalGB") val totalGB: Double? = null,
    @Json(name = "usedBytes") val usedBytes: Long? = null,
    @Json(name = "expireAt") val expireAt: Long? = null,
    @Json(name = "subUrl") val subUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class UsageReportResponse(
    @Json(name = "status") val status: String? = null,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "usedBytes") val usedBytes: Long? = null,
    @Json(name = "totalGB") val totalGB: Double? = null,
    @Json(name = "quotaExceeded") val quotaExceeded: Boolean? = null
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
    val maxDevices: Int = 0,
    val supportUrl: String? = null,
    val renewUrl: String? = null,
    val lastSyncedAt: Long = System.currentTimeMillis()
) {
    val totalBytes: Long
        get() = (totalGB * 1024.0 * 1024.0 * 1024.0).toLong().coerceAtLeast(0L)

    val usedGB: Double
        get() = usedBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)

    val usageProgress: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    val isUnlimitedTime: Boolean
        get() = (expireAt == null || expireAt <= 0L) && (daysLeft <= 0 || daysLeft >= 999)

    val isUnlimitedQuota: Boolean
        get() = totalGB <= 0.0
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
) {
    /** Stable identity key that survives subscription refreshes. */
    val stablePinKey: String
        get() = "${host.lowercase()}:$port:${remark.trim()}"
}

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
    val language: AppLanguage,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val autoBestServer: Boolean = true,
    val bypassIran: Boolean = true,
    val pinnedServerKeys: Set<String> = emptySet(),
    val seenAnnouncementIds: Set<String> = emptySet(),
    val pendingTrafficTxBytes: Long = 0L,
    val pendingTrafficRxBytes: Long = 0L,
    val splitTunnelConfig: SplitTunnelConfig = SplitTunnelConfig()
)
