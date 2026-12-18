package com.v2ray.ang.glory

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.UUID

data class GloryPanelParts(
    val origin: String,
    val token: String,
    val canonicalSubUrl: String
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
    val brandName: String = "GLORY VPN"
) {
    val isUnlimitedQuota: Boolean
        get() = totalGB <= 0.0 || totalGB >= 9999.0
}

sealed class GloryCheckResult {
    data class Ok(val info: GlorySubInfo) : GloryCheckResult()
    data class Rejected(val reason: String) : GloryCheckResult()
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
    private const val KEY_PINNED_SERVERS = "pinned_server_keys"
    private const val KEY_DEVICE_ID = "glory_device_id"
    private const val KEY_SUB_ID = "v2rayng_sub_id"

    fun save(context: Context, info: GlorySubInfo) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SUB_URL, info.subUrl)
            .putString(KEY_ORIGIN, info.panelOrigin)
            .putString(KEY_TOKEN, info.token)
            .putString(KEY_USERNAME, info.username)
            .putInt(KEY_DAYS_LEFT, info.daysLeft)
            .putFloat(KEY_TOTAL_GB, info.totalGB.toFloat())
            .putLong(KEY_USED_BYTES, info.usedBytes)
            .putLong(KEY_EXPIRE_AT, GloryJalali.normalizeEpochMillis(info.expireAt))
            .putString(KEY_BRAND, info.brandName)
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
            brandName = sp.getString(KEY_BRAND, "GLORY VPN") ?: "GLORY VPN"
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

    fun getOrCreateDeviceId(context: Context): String {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = sp.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "android-" + UUID.randomUUID().toString().replace("-", "").take(16)
        sp.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun clear(context: Context) {
        val lang = if (isPersian(context)) "FA" else "EN"
        val dark = isDarkMode(context)
        val autoBest = isAutoBestServer(context)
        val bypassIran = isBypassIran(context)
        val deviceId = getOrCreateDeviceId(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .clear()
            .putString(KEY_LANG, lang)
            .putBoolean(KEY_DARK_MODE, dark)
            .putBoolean(KEY_AUTO_BEST, autoBest)
            .putBoolean(KEY_BYPASS_IRAN, bypassIran)
            .putString(KEY_DEVICE_ID, deviceId)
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

            if (code !in 200..299) {
                val reason = json?.optString("reason").orEmpty()
                return if (reason.isNotBlank()) {
                    GloryCheckResult.Rejected(reason)
                } else if (code == 403 || code == 404) {
                    GloryCheckResult.Rejected("کد یا لینک اشتراک معتبر نیست یا مسدود شده است.")
                } else {
                    GloryCheckResult.NetworkError("HTTP $code")
                }
            }

            if (json == null || !json.optString("status").equals("ok", ignoreCase = true)) {
                val reason = json?.optString("reason").orEmpty()
                    .ifBlank { "پاسخ نامعتبر از سرور دریافت شد." }
                return GloryCheckResult.Rejected(reason)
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

            val info = GlorySubInfo(
                username = resolvedUsername.trim(),
                daysLeft = daysLeft,
                totalGB = totalGb,
                usedBytes = rawUsedBytes.coerceAtLeast(0L),
                expireAt = normalizedExpire,
                subUrl = subUrl,
                panelOrigin = parts.origin,
                token = parts.token
            )
            GloryCheckResult.Ok(info)
        } catch (e: Exception) {
            GloryCheckResult.NetworkError(e.localizedMessage ?: "Connection failed")
        } finally {
            conn?.disconnect()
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

    private fun decodePart(value: String): String {
        return try {
            URLDecoder.decode(value, Charsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
    }
}
