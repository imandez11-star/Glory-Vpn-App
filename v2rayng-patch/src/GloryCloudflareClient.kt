package com.v2ray.ang.glory

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.v2ray.ang.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID

data class GloryPanelParts(
    val origin: String,
    val token: String,
    val canonicalSubUrl: String
)

data class GloryActiveDevice(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val ip: String,
    val lastSeen: Long = 0L
)

data class GloryPresenceResult(
    val allowed: Boolean = true,
    val status: String = "ok",
    val maxDevices: Int = 0,
    val onlineCount: Int = 0,
    val clientIp: String = "",
    val reason: String? = null,
    val activeDevices: List<GloryActiveDevice> = emptyList(),
    val endpointNotEnabled: Boolean = false
)

data class GloryAppUpdate(
    val version: String,
    val versionCode: Int,
    val downloadUrl: String,
    val changelog: String,
    val force: Boolean
)

data class GloryAnnouncement(
    val id: String,
    val title: String,
    val body: String,
    val actionLabel: String?,
    val actionUrl: String?,
    val notify: Boolean
)

data class GloryMetaResult(
    val update: GloryAppUpdate? = null,
    val announcement: GloryAnnouncement? = null,
    val supportUrl: String? = null,
    val renewUrl: String? = null,
    val endpointNotEnabled: Boolean = false,
    val errorDetail: String? = null
)

data class GlorySubInfo(
    val username: String,
    val daysLeft: Int,
    val totalGB: Double,
    val usedBytes: Long,
    val expireAt: Long,
    val subUrl: String,
    val panelOrigin: String,
    val token: String,
    val brandName: String = "GLORY VPN",
    val maxDevices: Int = 0,
    val supportUrl: String? = null,
    val renewUrl: String? = null
) {
    val isUnlimitedQuota: Boolean
        get() = totalGB <= 0.0 || totalGB >= 9999.0
}

enum class GloryCheckFailureKind {
    NONE,
    OFFLINE,
    EXPIRED,
    QUOTA_EXCEEDED,
    BANNED,
    INVALID_LINK
}

sealed class GloryCheckResult {
    data class Ok(
        val info: GlorySubInfo,
        val embeddedUpdate: GloryAppUpdate? = null,
        val embeddedAnnouncement: GloryAnnouncement? = null
    ) : GloryCheckResult()
    data class Rejected(
        val reason: String,
        val kind: GloryCheckFailureKind = GloryCheckFailureKind.INVALID_LINK,
        val renewUrl: String? = null,
        val supportUrl: String? = null
    ) : GloryCheckResult()
    data class NetworkError(val detail: String) : GloryCheckResult()
}

sealed class GloryUsageSyncResult {
    data class Synced(
        val usedBytes: Long,
        val totalGB: Double,
        val quotaExceeded: Boolean,
        val serverMessage: String?
    ) : GloryUsageSyncResult()

    data object EndpointNotEnabledYet : GloryUsageSyncResult()
    data class Rejected(val reason: String) : GloryUsageSyncResult()
    data class NetworkError(val detail: String) : GloryUsageSyncResult()
}

object GlorySessionPrefs {
    private const val PREFS_NAME = "glory_vpn_session"
    private const val KEY_SUB_URL = "sub_url"
    private const val KEY_ORIGIN = "origin"
    private const val KEY_TOKEN = "token"
    private const val KEY_USERNAME = "username"
    private const val KEY_DAYS_LEFT = "days_left"
    private const val KEY_TOTAL_GB = "total_gb"
    private const val KEY_USED_BYTES = "used_bytes"
    private const val KEY_EXPIRE_AT = "expire_at"
    private const val KEY_BRAND = "brand_name"
    private const val KEY_LANG = "lang"
    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_AUTO_BEST = "auto_best_server"
    private const val KEY_BYPASS_IRAN = "bypass_iran"
    private const val KEY_AD_BLOCK = "ad_block_enabled"
    private const val KEY_PINNED_SERVERS = "pinned_server_keys"
    private const val KEY_SEEN_ANNOUNCEMENTS = "seen_announcement_ids"
    private const val KEY_MAX_DEVICES = "max_devices"
    private const val KEY_SUPPORT_URL = "support_url"
    private const val KEY_RENEW_URL = "renew_url"
    private const val KEY_DEVICE_ID = "glory_device_id"
    private const val KEY_SUB_ID = "v2rayng_sub_id"
    private const val KEY_LAST_SUB_URL = "last_sub_url"
    private const val KEY_CACHED_RENEW_URL = "cached_renew_url"
    private const val KEY_CACHED_SUPPORT_URL = "cached_support_url"

    fun save(context: Context, info: GlorySubInfo) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SUB_URL, info.subUrl)
            .putString(KEY_LAST_SUB_URL, info.subUrl)
            .putString(KEY_ORIGIN, info.panelOrigin)
            .putString(KEY_TOKEN, info.token)
            .putString(KEY_USERNAME, info.username)
            .putInt(KEY_DAYS_LEFT, info.daysLeft)
            .putFloat(KEY_TOTAL_GB, info.totalGB.toFloat())
            .putLong(KEY_USED_BYTES, info.usedBytes)
            .putLong(KEY_EXPIRE_AT, GloryJalali.normalizeEpochMillis(info.expireAt))
            .putString(KEY_BRAND, info.brandName)
            .putInt(KEY_MAX_DEVICES, info.maxDevices)
            .apply {
                if (!info.supportUrl.isNullOrBlank()) {
                    putString(KEY_SUPPORT_URL, info.supportUrl)
                    putString(KEY_CACHED_SUPPORT_URL, info.supportUrl)
                } else {
                    remove(KEY_SUPPORT_URL)
                }
                if (!info.renewUrl.isNullOrBlank()) {
                    putString(KEY_RENEW_URL, info.renewUrl)
                    putString(KEY_CACHED_RENEW_URL, info.renewUrl)
                } else {
                    remove(KEY_RENEW_URL)
                }
            }
            .apply()
    }

    fun saveLastLinkAndUrls(
        context: Context,
        subUrl: String? = null,
        renewUrl: String? = null,
        supportUrl: String? = null
    ) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .apply {
                if (!subUrl.isNullOrBlank()) putString(KEY_LAST_SUB_URL, subUrl.trim())
                if (!renewUrl.isNullOrBlank()) putString(KEY_CACHED_RENEW_URL, renewUrl.trim())
                if (!supportUrl.isNullOrBlank()) putString(KEY_CACHED_SUPPORT_URL, supportUrl.trim())
            }
            .apply()
    }

    fun getLastSubUrl(context: Context): String? {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return sp.getString(KEY_SUB_URL, null)?.takeIf { it.isNotBlank() }
            ?: sp.getString(KEY_LAST_SUB_URL, null)?.takeIf { it.isNotBlank() }
    }

    fun getBestRenewUrl(context: Context, primaryRenew: String? = null, primarySupport: String? = null): String? {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val candidates = listOf(
            primaryRenew,
            primarySupport,
            sp.getString(KEY_RENEW_URL, null),
            sp.getString(KEY_SUPPORT_URL, null),
            sp.getString(KEY_CACHED_RENEW_URL, null),
            sp.getString(KEY_CACHED_SUPPORT_URL, null)
        )
        return candidates.firstOrNull { GloryCloudflareClient.isSafeHttpsPublicUrl(it) }
    }

    fun updateSupportRenewUrls(context: Context, supportUrl: String?, renewUrl: String?) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .apply {
                if (!supportUrl.isNullOrBlank()) {
                    putString(KEY_SUPPORT_URL, supportUrl)
                    putString(KEY_CACHED_SUPPORT_URL, supportUrl)
                }
                if (!renewUrl.isNullOrBlank()) {
                    putString(KEY_RENEW_URL, renewUrl)
                    putString(KEY_CACHED_RENEW_URL, renewUrl)
                }
            }
            .apply()
    }

    fun updateUsageCache(context: Context, usedBytes: Long, totalGB: Double) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_USED_BYTES, usedBytes.coerceAtLeast(0L))
            .apply {
                if (totalGB >= 0.0) {
                    putFloat(KEY_TOTAL_GB, totalGB.toFloat())
                }
            }
            .apply()
    }

    fun load(context: Context): GlorySubInfo? {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val subUrl = sp.getString(KEY_SUB_URL, null) ?: return null
        val origin = sp.getString(KEY_ORIGIN, null) ?: return null
        val token = sp.getString(KEY_TOKEN, null) ?: return null
        return GlorySubInfo(
            username = sp.getString(KEY_USERNAME, "Glory User") ?: "Glory User",
            daysLeft = sp.getInt(KEY_DAYS_LEFT, 0),
            totalGB = sp.getFloat(KEY_TOTAL_GB, 0f).toDouble(),
            usedBytes = sp.getLong(KEY_USED_BYTES, 0L),
            expireAt = GloryJalali.normalizeEpochMillis(sp.getLong(KEY_EXPIRE_AT, 0L)),
            subUrl = subUrl,
            panelOrigin = origin,
            token = token,
            brandName = sp.getString(KEY_BRAND, "GLORY VPN") ?: "GLORY VPN",
            maxDevices = sp.getInt(KEY_MAX_DEVICES, 0),
            supportUrl = sp.getString(KEY_SUPPORT_URL, null)?.takeIf { it.isNotBlank() },
            renewUrl = sp.getString(KEY_RENEW_URL, null)?.takeIf { it.isNotBlank() }
        )
    }

    fun saveV2raySubId(context: Context, subId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SUB_ID, subId)
            .apply()
    }

    fun getV2raySubId(context: Context): String? {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SUB_ID, null)
    }

    fun isPersian(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANG, "FA") != "EN"
    }

    fun toggleLanguage(context: Context): Boolean {
        val nextFa = !isPersian(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_LANG, if (nextFa) "FA" else "EN")
            .apply()
        return nextFa
    }

    fun isDarkMode(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DARK_MODE, true)
    }

    fun toggleDarkMode(context: Context): Boolean {
        val nextDark = !isDarkMode(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DARK_MODE, nextDark)
            .apply()
        return nextDark
    }

    fun isAutoBestServer(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_BEST, true)
    }

    fun setAutoBestServer(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_BEST, enabled)
            .apply()
    }

    fun isBypassIran(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BYPASS_IRAN, true)
    }

    fun setBypassIran(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BYPASS_IRAN, enabled)
            .apply()
    }

    fun isAdBlockEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AD_BLOCK, true)
    }

    fun setAdBlockEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AD_BLOCK, enabled)
            .apply()
    }

    fun getPinnedServerKeys(context: Context): Set<String> {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_PINNED_SERVERS, emptySet())
            ?.toSet()
            ?: emptySet()
    }

    fun togglePinnedServer(context: Context, stablePinKey: String): Set<String> {
        val next = getPinnedServerKeys(context).toMutableSet()
        if (stablePinKey in next) {
            next.remove(stablePinKey)
        } else {
            next.add(stablePinKey)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_PINNED_SERVERS, next)
            .apply()
        return next
    }

    fun getSeenAnnouncementIds(context: Context): Set<String> {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_SEEN_ANNOUNCEMENTS, emptySet())
            ?.toSet()
            ?: emptySet()
    }

    fun markAnnouncementSeen(context: Context, id: String): Set<String> {
        val next = (getSeenAnnouncementIds(context) + id).toList().takeLast(60).toSet()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_SEEN_ANNOUNCEMENTS, next)
            .apply()
        return next
    }

    fun getOrCreateDeviceId(context: Context): String {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = sp.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "android-" + UUID.randomUUID().toString().replace("-", "").take(16)
        sp.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    /**
     * Clears active session credentials on subscription expiry/quota/ban while PRESERVING
     * the user's saved subscription link and cached renew/support URLs so they can renew and retry.
     */
    fun clearActiveSessionKeepLink(context: Context) {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val preservedLink = getLastSubUrl(context)
        val preservedRenew = sp.getString(KEY_CACHED_RENEW_URL, null) ?: sp.getString(KEY_RENEW_URL, null)
        val preservedSupport = sp.getString(KEY_CACHED_SUPPORT_URL, null) ?: sp.getString(KEY_SUPPORT_URL, null)
        sp.edit()
            .remove(KEY_SUB_URL)
            .remove(KEY_ORIGIN)
            .remove(KEY_TOKEN)
            .remove(KEY_USERNAME)
            .remove(KEY_DAYS_LEFT)
            .remove(KEY_TOTAL_GB)
            .remove(KEY_USED_BYTES)
            .remove(KEY_EXPIRE_AT)
            .remove(KEY_MAX_DEVICES)
            .remove(KEY_SUB_ID)
            .apply {
                if (!preservedLink.isNullOrBlank()) putString(KEY_LAST_SUB_URL, preservedLink)
                if (!preservedRenew.isNullOrBlank()) putString(KEY_CACHED_RENEW_URL, preservedRenew)
                if (!preservedSupport.isNullOrBlank()) putString(KEY_CACHED_SUPPORT_URL, preservedSupport)
            }
            .apply()
    }

    fun clear(context: Context) {
        val lang = if (isPersian(context)) "FA" else "EN"
        val dark = isDarkMode(context)
        val autoBest = isAutoBestServer(context)
        val bypassIran = isBypassIran(context)
        val adBlock = isAdBlockEnabled(context)
        val deviceId = getOrCreateDeviceId(context)
        val seenIds = getSeenAnnouncementIds(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .clear()
            .putString(KEY_LANG, lang)
            .putBoolean(KEY_DARK_MODE, dark)
            .putBoolean(KEY_AUTO_BEST, autoBest)
            .putBoolean(KEY_BYPASS_IRAN, bypassIran)
            .putBoolean(KEY_AD_BLOCK, adBlock)
            .putString(KEY_DEVICE_ID, deviceId)
            .putStringSet(KEY_SEEN_ANNOUNCEMENTS, seenIds)
            .apply()
    }
}

object GloryCloudflareClient {

    fun parsePanelLink(rawInput: String): GloryPanelParts? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }

        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (scheme != "https" || host.isBlank() || isPrivateOrLoopbackHost(host)) return null

        val portPart = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
        val origin = "$scheme://$host$portPart"
        val segments = (uri.rawPath ?: "").split("/").filter { it.isNotBlank() }

        val token = when {
            segments.size >= 2 && (segments[0].equals("sub", true) || segments[0].equals("info", true)) ->
                decodePart(segments[1]).trim()
            segments.size >= 4 &&
                segments[0].equals("api", true) &&
                segments[1].equals("app", true) &&
                segments[2].equals("check", true) ->
                decodePart(segments[3]).trim()
            else -> ""
        }

        if (token.isBlank() || !SAFE_TOKEN_REGEX.matches(token)) return null
        return GloryPanelParts(
            origin = origin,
            token = token,
            canonicalSubUrl = "$origin/sub/$token"
        )
    }

    private val SAFE_TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{3,128}$")

    private fun isPrivateOrLoopbackHost(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        return h == "localhost" ||
            h == "::1" ||
            h == "0.0.0.0" ||
            h.startsWith("127.") ||
            h.startsWith("10.") ||
            h.startsWith("192.168.") ||
            h.startsWith("169.254.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\.").containsMatchIn(h) ||
            h.endsWith(".local") ||
            h.endsWith(".internal")
    }

    fun verifySubscription(parts: GloryPanelParts): GloryCheckResult {
        val checkUrl = "${parts.origin}/api/app/check/${parts.token}"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(checkUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "GloryVPN-Android/2.0")
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()

            val json = try {
                if (body.isNotBlank()) JSONObject(body) else null
            } catch (_: Exception) {
                null
            }

            val rejectedSupportUrl = parseSupportUrl(json)
            val rejectedRenewUrl = parseRenewUrl(json)

            if (code !in 200..299) {
                val statusStr = json?.optString("status").orEmpty()
                val reason = json?.optString("reason").orEmpty()
                val quotaFlag = json?.optBoolean("quotaExceeded", false) == true
                return if (reason.isNotBlank()) {
                    GloryCheckResult.Rejected(
                        reason = reason,
                        kind = classifyFailureKind(statusStr, reason, quotaFlag),
                        renewUrl = rejectedRenewUrl,
                        supportUrl = rejectedSupportUrl
                    )
                } else if (code == 403 || code == 404) {
                    GloryCheckResult.Rejected(
                        reason = "کد یا لینک اشتراک معتبر نیست، غیرفعال شده یا مسدود شده است.",
                        kind = GloryCheckFailureKind.INVALID_LINK,
                        renewUrl = rejectedRenewUrl,
                        supportUrl = rejectedSupportUrl
                    )
                } else {
                    GloryCheckResult.NetworkError("HTTP $code")
                }
            }

            val statusStr = json?.optString("status").orEmpty()
            if (json == null || !statusStr.equals("ok", ignoreCase = true)) {
                val quotaFlag = json?.optBoolean("quotaExceeded", false) == true
                val rawReason = json?.optString("reason").orEmpty()
                val kind = classifyFailureKind(statusStr, rawReason, quotaFlag)
                val resolvedReason = rawReason.ifBlank {
                    when (kind) {
                        GloryCheckFailureKind.QUOTA_EXCEEDED -> "📊 حجم اشتراک شما به پایان رسیده است."
                        GloryCheckFailureKind.EXPIRED -> "⏳ اعتبار اشتراک شما به پایان رسیده است."
                        GloryCheckFailureKind.BANNED -> "⛔ اشتراک شما مسدود یا غیرفعال شده است."
                        else -> "پاسخ نامعتبر از سرور دریافت شد."
                    }
                }
                return GloryCheckResult.Rejected(
                    reason = resolvedReason,
                    kind = kind,
                    renewUrl = rejectedRenewUrl,
                    supportUrl = rejectedSupportUrl
                )
            }

            val subUrl = json.optString("subUrl").takeIf { it.startsWith("https://") }
                ?: parts.canonicalSubUrl

            val resolvedUsername = listOf(
                json.optString("username"),
                json.optString("name"),
                json.optString("user"),
                json.optString("email")
            ).firstOrNull { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                ?: "Glory User"

            val rawExpire = json.optLong("expireAt", 0L).let { v ->
                if (v > 0L) v else json.optLong("expire", 0L)
            }
            val normalizedExpire = GloryJalali.normalizeEpochMillis(rawExpire)

            val rawUsedBytes = json.optLong("usedBytes", -1L).let { ub ->
                if (ub >= 0L) ub
                else {
                    val usedGb = json.optDouble("usedGB", -1.0)
                    if (usedGb >= 0.0) (usedGb * 1_073_741_824.0).toLong() else 0L
                }
            }

            val totalGb = json.optDouble("totalGB", 0.0).takeIf { !it.isNaN() } ?: 0.0
            val daysLeft = json.optInt("daysLeft", -1).let { d ->
                if (d >= 0) d
                else if (normalizedExpire > 0L) {
                    ((normalizedExpire - System.currentTimeMillis()) / 86_400_000L).toInt().coerceAtLeast(0)
                } else 999
            }

            val maxDevices = json.optInt("maxDevices", 0).coerceAtLeast(0)
            val info = GlorySubInfo(
                username = resolvedUsername.trim(),
                daysLeft = daysLeft,
                totalGB = totalGb,
                usedBytes = rawUsedBytes.coerceAtLeast(0L),
                expireAt = normalizedExpire,
                subUrl = subUrl,
                panelOrigin = parts.origin,
                token = parts.token,
                maxDevices = maxDevices,
                supportUrl = rejectedSupportUrl,
                renewUrl = rejectedRenewUrl
            )

            // Client-side strict enforcement even if an older panel returned status="ok"
            val nowMs = System.currentTimeMillis()
            if (info.expireAt > 0L && nowMs > info.expireAt) {
                return GloryCheckResult.Rejected(
                    reason = "⏳ اعتبار اشتراک شما به پایان رسیده است.",
                    kind = GloryCheckFailureKind.EXPIRED,
                    renewUrl = rejectedRenewUrl,
                    supportUrl = rejectedSupportUrl
                )
            }
            val totalBytes = if (info.isUnlimitedQuota) 0L else (info.totalGB * 1_073_741_824.0).toLong()
            if (!info.isUnlimitedQuota && totalBytes > 0L && info.usedBytes >= totalBytes) {
                return GloryCheckResult.Rejected(
                    reason = "📊 حجم اشتراک شما به پایان رسیده است.",
                    kind = GloryCheckFailureKind.QUOTA_EXCEEDED,
                    renewUrl = rejectedRenewUrl,
                    supportUrl = rejectedSupportUrl
                )
            }

            GloryCheckResult.Ok(
                info = info,
                embeddedUpdate = parseAppUpdate(json),
                embeddedAnnouncement = parseAnnouncement(json)
            )
        } catch (e: Exception) {
            GloryCheckResult.NetworkError(e.localizedMessage ?: "Connection failed")
        } finally {
            conn?.disconnect()
        }
    }

    private fun classifyFailureKind(status: String, reason: String, quotaFlag: Boolean): GloryCheckFailureKind {
        if (quotaFlag || status.equals("quota_exceeded", ignoreCase = true)) {
            return GloryCheckFailureKind.QUOTA_EXCEEDED
        }
        val combined = "$status $reason".lowercase(Locale.US)
        return when {
            combined.contains("حجم") || combined.contains("ترافیک") || combined.contains("quota") || combined.contains("traffic") ->
                GloryCheckFailureKind.QUOTA_EXCEEDED
            combined.contains("منقضی") || combined.contains("اعتبار") || combined.contains("expire") || combined.contains("پایان") ->
                GloryCheckFailureKind.EXPIRED
            combined.contains("مسدود") || combined.contains("غیرفعال") || combined.contains("ban") || combined.contains("suspend") || combined.contains("disabled") ->
                GloryCheckFailureKind.BANNED
            else -> GloryCheckFailureKind.INVALID_LINK
        }
    }

    /**
     * Reports client-measured Xray proxy traffic delta to the Cloudflare panel.
     * Endpoint: POST {panelOrigin}/api/app/usage/{token}
     * Returns EndpointNotEnabledYet gracefully on HTTP 404/405/501 when the panel
     * does not yet implement traffic accounting.
     */
    fun reportTrafficUsage(
        panelOrigin: String,
        token: String,
        txBytes: Long,
        rxBytes: Long,
        batchId: String,
        deviceId: String,
        appVersion: String
    ): GloryUsageSyncResult {
        val deltaBytes = (txBytes + rxBytes).coerceAtLeast(0L)
        if (deltaBytes <= 0L) return GloryUsageSyncResult.EndpointNotEnabledYet

        val usageUrl = "$panelOrigin/api/app/usage/$token"
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("deltaBytes", deltaBytes)
                put("txBytes", txBytes.coerceAtLeast(0L))
                put("rxBytes", rxBytes.coerceAtLeast(0L))
                put("batchId", batchId)
                put("deviceId", deviceId)
                put("appVersion", appVersion)
                put("timestamp", System.currentTimeMillis())
            }

            conn = (URL(usageUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 12000
                readTimeout = 12000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "GloryVPN-Android/$appVersion")
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            if (code == 404 || code == 405 || code == 501) {
                return GloryUsageSyncResult.EndpointNotEnabledYet
            }

            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            val json = try {
                if (body.isNotBlank()) JSONObject(body) else null
            } catch (_: Exception) {
                null
            }

            if (code == 401 || code == 403) {
                val reason = json?.optString("reason").orEmpty()
                    .ifBlank { "اشتراک شما مسدود یا منقضی شده است." }
                return GloryUsageSyncResult.Rejected(reason)
            }

            if (code !in 200..299) {
                return GloryUsageSyncResult.NetworkError("HTTP $code")
            }

            val status = json?.optString("status").orEmpty()
            val quotaExceeded = json?.optBoolean("quotaExceeded", false) == true ||
                status.equals("quota_exceeded", ignoreCase = true)
            val usedBytes = json?.optLong("usedBytes", -1L) ?: -1L
            val totalGB = json?.optDouble("totalGB", -1.0)?.takeIf { !it.isNaN() } ?: -1.0
            val reason = json?.optString("reason")?.takeIf { it.isNotBlank() }

            GloryUsageSyncResult.Synced(
                usedBytes = usedBytes,
                totalGB = totalGB,
                quotaExceeded = quotaExceeded,
                serverMessage = reason
            )
        } catch (e: Exception) {
            GloryUsageSyncResult.NetworkError(e.localizedMessage ?: "Usage sync failed")
        } finally {
            conn?.disconnect()
        }
    }

    fun measureTcpPing(host: String, port: Int, timeoutMs: Int = 2500): Int {
        if (host.isBlank() || port <= 0) return -1
        val start = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        }
    }

    fun decodeBase64Flexible(input: String): String {
        val compact = input.replace("\\s".toRegex(), "")
        if (compact.isEmpty()) return ""
        val padded = when (compact.length % 4) {
            2 -> "$compact=="
            3 -> "$compact="
            else -> compact
        }
        return try {
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Exception) {
            try {
                String(Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
            } catch (_: Exception) {
                input
            }
        }
    }

    fun isSafeHttpsPublicUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        if (host.isBlank() || !host.contains('.')) return false
        if (host.startsWith("[") || host.contains(':')) return false
        return !isPrivateOrLoopbackHost(host)
    }

    fun isNewerVersion(
        remoteVersion: String,
        remoteVersionCode: Int,
        localVersion: String,
        localVersionCode: Int
    ): Boolean {
        if (remoteVersionCode > 0 && localVersionCode > 0 && remoteVersionCode > localVersionCode) {
            return true
        }
        val r = parseVersionParts(remoteVersion)
        val l = parseVersionParts(localVersion)
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore(' ').substringBefore('-')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    }

    fun parseAppUpdate(root: JSONObject?): GloryAppUpdate? {
        if (root == null) return null
        val dataObj = root.optJSONObject("data")
        val candidates = listOfNotNull(
            root.optJSONObject("androidUpdate"),
            root.optJSONObject("update"),
            root.optJSONObject("appUpdate"),
            root.optJSONObject("latestUpdate"),
            root.optJSONObject("release"),
            dataObj?.optJSONObject("androidUpdate"),
            dataObj?.optJSONObject("update"),
            dataObj?.optJSONObject("appUpdate"),
            dataObj?.optJSONObject("latestUpdate"),
            dataObj?.optJSONObject("release"),
            dataObj,
            root
        )
        for (obj in candidates) {
            val version = obj.optString("version", obj.optString("latestVersion", "")).trim()
            val versionCode = obj.optInt("versionCode", obj.optInt("version_code", 0))
            val url = obj.optString(
                "downloadUrl",
                obj.optString("download_url", obj.optString("apkUrl", if (obj !== root && obj !== dataObj) obj.optString("url", "") else ""))
            ).trim()
            if (!isSafeHttpsPublicUrl(url)) continue
            if (version.isBlank() && versionCode <= 0) continue
            return GloryAppUpdate(
                version = version.ifBlank { versionCode.toString() },
                versionCode = versionCode,
                downloadUrl = url,
                changelog = obj.optString("changelog", obj.optString("notes", obj.optString("message", ""))).trim(),
                force = obj.optBoolean("force", obj.optBoolean("mandatory", obj.optBoolean("required", false)))
            )
        }
        return null
    }

    fun parseAnnouncement(root: JSONObject?): GloryAnnouncement? {
        if (root == null) return null
        val dataObj = root.optJSONObject("data")
        val obj = root.optJSONObject("announcement")
            ?: root.optJSONObject("message")
            ?: dataObj?.optJSONObject("announcement")
            ?: dataObj?.optJSONObject("message")
            ?: return null
        val title = obj.optString("title", "").trim()
        val body = obj.optString("body", obj.optString("text", obj.optString("message", ""))).trim()
        if (title.isBlank() && body.isBlank()) return null
        val rawId = obj.optString("id", "").trim()
        val id = rawId.ifBlank { "msg_${(title + "|" + body).hashCode().toUInt().toString(16)}" }
        val rawUrl = obj.optString("actionUrl", obj.optString("action_url", "")).trim().takeIf { it.isNotBlank() }
        val safeUrl = rawUrl?.takeIf { isSafeHttpsPublicUrl(it) }
        val label = obj.optString("actionLabel", obj.optString("action_label", "")).trim().takeIf { it.isNotBlank() && safeUrl != null }
        return GloryAnnouncement(
            id = id,
            title = title.ifBlank { "Glory VPN" },
            body = body,
            actionLabel = label,
            actionUrl = safeUrl,
            notify = obj.optBoolean("notify", true)
        )
    }

    fun parseSupportUrl(root: JSONObject?): String? = parseSafeUrlField(
        root,
        listOf("supportUrl", "support_url", "telegramUrl", "telegram_url", "supportLink", "support")
    )

    fun parseRenewUrl(root: JSONObject?): String? = parseSafeUrlField(
        root,
        listOf("renewUrl", "renew_url", "buyUrl", "buy_url", "shopUrl", "subscribeUrl", "renewLink", "renew")
    )

    private fun parseSafeUrlField(root: JSONObject?, keys: List<String>): String? {
        if (root == null) return null
        val dataObj = root.optJSONObject("data")
        val containers = listOfNotNull(
            root,
            dataObj,
            root.optJSONObject("links"),
            dataObj?.optJSONObject("links")
        )
        for (obj in containers) {
            for (key in keys) {
                val raw = obj.optString(key, "").trim()
                if (raw.isNotBlank() && !raw.equals("null", ignoreCase = true) && isSafeHttpsPublicUrl(raw)) {
                    return raw
                }
            }
        }
        return null
    }

    fun parsePresence(root: JSONObject): GloryPresenceResult {
        val status = root.optString("status", "ok").trim()
        val allowed = if (root.has("allowed")) {
            root.optBoolean("allowed", true)
        } else {
            !status.equals("limit_exceeded", ignoreCase = true) && !status.equals("blocked", ignoreCase = true)
        }
        val list = mutableListOf<GloryActiveDevice>()
        val arr: JSONArray? = root.optJSONArray("activeDevices")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                list += GloryActiveDevice(
                    deviceId = item.optString("deviceId", ""),
                    deviceName = item.optString("deviceName", item.optString("name", "Device")),
                    platform = item.optString("platform", "unknown"),
                    ip = item.optString("ip", ""),
                    lastSeen = item.optLong("lastSeen", 0L)
                )
            }
        }
        return GloryPresenceResult(
            allowed = allowed,
            status = status,
            maxDevices = root.optInt("maxDevices", 0),
            onlineCount = root.optInt("onlineCount", list.size),
            clientIp = root.optString("clientIp", root.optString("ip", "")).trim(),
            reason = root.optString("reason", "").trim().takeIf { it.isNotBlank() },
            activeDevices = list,
            endpointNotEnabled = false
        )
    }

    fun reportPresence(
        panelOrigin: String,
        token: String,
        action: String,
        deviceId: String,
        deviceName: String,
        appVersion: String,
        vpnConnected: Boolean,
        targetDeviceId: String? = null
    ): GloryPresenceResult? {
        val presenceUrl = "$panelOrigin/api/app/presence/$token"
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("action", action)
                put("deviceId", deviceId)
                put("deviceName", deviceName)
                put("platform", "android")
                put("appVersion", appVersion)
                put("vpnConnected", vpnConnected)
                if (!targetDeviceId.isNullOrBlank()) {
                    put("targetDeviceId", targetDeviceId)
                }
                put("ts", System.currentTimeMillis())
            }
            conn = (URL(presenceUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = if (action == "offline") 3500 else 10000
                readTimeout = if (action == "offline") 3500 else 10000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (action == "offline") {
                    setRequestProperty("Connection", "close")
                }
                setRequestProperty("User-Agent", "GloryVPN-Android/$appVersion")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }
            val code = conn.responseCode
            if (code == 404 || code == 405 || code == 501) {
                return GloryPresenceResult(endpointNotEnabled = true)
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            val json = try {
                if (body.isNotBlank()) JSONObject(body) else null
            } catch (_: Exception) {
                null
            }
            if (code == 403 || code == 429) {
                return if (json != null) {
                    parsePresence(json).copy(allowed = false)
                } else {
                    GloryPresenceResult(
                        allowed = false,
                        status = "limit_exceeded",
                        reason = "تعداد دستگاه‌های مجاز این اشتراک تکمیل شده است."
                    )
                }
            }
            if (code !in 200..299 || json == null) return null
            parsePresence(json)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchAppMeta(
        panelOrigin: String,
        token: String,
        appVersion: String,
        versionCode: Int
    ): GloryMetaResult {
        val qVer = URLEncoder.encode(appVersion, "UTF-8")
        val qTok = URLEncoder.encode(token, "UTF-8")
        val metaUrl = "$panelOrigin/api/app/meta?platform=android&version=$qVer&versionCode=$versionCode&token=$qTok"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(metaUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "GloryVPN-Android/$appVersion")
            }
            val code = conn.responseCode
            if (code == 404 || code == 405 || code == 501) {
                return GloryMetaResult(endpointNotEnabled = true)
            }
            if (code !in 200..299) {
                return GloryMetaResult(errorDetail = "HTTP $code")
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val json = try {
                if (body.isNotBlank()) JSONObject(body) else null
            } catch (_: Exception) {
                null
            } ?: return GloryMetaResult()
            GloryMetaResult(
                update = parseAppUpdate(json),
                announcement = parseAnnouncement(json),
                supportUrl = parseSupportUrl(json),
                renewUrl = parseRenewUrl(json)
            )
        } catch (e: Exception) {
            GloryMetaResult(errorDetail = e.localizedMessage ?: "Connection failed")
        } finally {
            conn?.disconnect()
        }
    }

    fun downloadApkWithProgress(
        url: String,
        destFile: File,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> {
        if (!isSafeHttpsPublicUrl(url)) {
            return Result.failure(IllegalArgumentException("Invalid or insecure download URL"))
        }
        var conn: HttpURLConnection? = null
        return try {
            destFile.parentFile?.mkdirs()
            if (destFile.exists()) destFile.delete()
            var currentUrl = url
            var redirects = 0
            while (redirects < 5) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15000
                    readTimeout = 45000
                    setRequestProperty("User-Agent", "GloryVPN-Android-Updater/2.0")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    if (!isSafeHttpsPublicUrl(loc)) {
                        return Result.failure(IllegalStateException("Unsafe redirect URL"))
                    }
                    currentUrl = loc
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return Result.failure(IllegalStateException("HTTP $code"))
                }
                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                val buf = ByteArray(16 * 1024)
                var lastPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(destFile).use { out ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            downloaded += read
                            val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
                            if (pct != lastPct || totalBytes <= 0L) {
                                lastPct = pct
                                onProgress(pct, downloaded, totalBytes)
                            }
                        }
                        out.flush()
                    }
                }
                onProgress(100, downloaded, if (totalBytes > 0L) totalBytes else downloaded)
                return Result.success(destFile)
            }
            Result.failure(IllegalStateException("Too many redirects"))
        } catch (e: Exception) {
            try {
                if (destFile.exists()) destFile.delete()
            } catch (_: Throwable) {
            }
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun installApkOrOpenBrowser(
        activity: Activity,
        apkFile: File?,
        downloadUrl: String,
        isPersian: Boolean
    ) {
        if (apkFile != null && apkFile.exists() && apkFile.length() > 10_000L) {
            val isValidZip = try {
                apkFile.inputStream().use { ins ->
                    val hdr = ByteArray(2)
                    ins.read(hdr) == 2 && hdr[0] == 0x50.toByte() && hdr[1] == 0x4B.toByte()
                }
            } catch (_: Throwable) {
                false
            }
            if (!isValidZip) {
                Toast.makeText(
                    activity,
                    if (isPersian) "لینک ارسال‌شده فایل مستقیم APK نیست؛ در حال باز کردن در مرورگر..."
                    else "Download link is not a direct APK file; opening in browser...",
                    Toast.LENGTH_LONG
                ).show()
                if (isSafeHttpsPublicUrl(downloadUrl)) {
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)))
                    } catch (_: Throwable) {
                    }
                }
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(
                    activity,
                    if (isPersian) "مجوز نصب از این برنامه را فعال کنید و سپس دوباره روی نصب بزنید."
                    else "Allow install unknown apps for Glory VPN, then tap Install again.",
                    Toast.LENGTH_LONG
                ).show()
                try {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(permIntent)
                    return
                } catch (_: Throwable) {
                }
            }

            try {
                val apkUri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.gloryupdater",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(installIntent)
                return
            } catch (e: Throwable) {
                GloryDiagnosticsLog.log("UPDATE", "Package installer intent failed: ${e.message}", GloryLogLevel.ERROR)
                Toast.makeText(
                    activity,
                    if (isPersian) "خطا در باز کردن نصب‌کننده: ${e.localizedMessage ?: "نامشخص"}"
                    else "Installer error: ${e.localizedMessage ?: "unknown"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        if (isSafeHttpsPublicUrl(downloadUrl)) {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)))
            } catch (_: Throwable) {
            }
        }
    }

    fun postAnnouncementNotification(context: Context, announcement: GloryAnnouncement) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = "glory_announcements"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Glory VPN Announcements",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Server messages and update alerts"
                }
                nm.createNotificationChannel(channel)
            }
            val openIntent = Intent(context, GloryDashboardActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pending = PendingIntent.getActivity(context, 4205, openIntent, flags)
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(announcement.title)
                .setContentText(announcement.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(announcement.body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            NotificationManagerCompat.from(context).notify(
                (announcement.id.hashCode() and 0x7FFFFFFF).coerceAtLeast(5200),
                notification
            )
        } catch (_: Throwable) {
        }
    }

    private fun decodePart(value: String): String {
        return try {
            URLDecoder.decode(value, Charsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
    }
}
