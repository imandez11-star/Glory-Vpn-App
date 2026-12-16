package com.v2ray.ang.glory

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder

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
)

sealed class GloryCheckResult {
    data class Ok(val info: GlorySubInfo) : GloryCheckResult()
    data class Rejected(val reason: String) : GloryCheckResult()
    data class NetworkError(val detail: String) : GloryCheckResult()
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
            .putLong(KEY_EXPIRE_AT, info.expireAt)
            .putString(KEY_BRAND, info.brandName)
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
            expireAt = sp.getLong(KEY_EXPIRE_AT, 0L),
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

    fun clear(context: Context) {
        val lang = if (isPersian(context)) "FA" else "EN"
        val dark = isDarkMode(context)
        val autoBest = isAutoBestServer(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .clear()
            .putString(KEY_LANG, lang)
            .putBoolean(KEY_DARK_MODE, dark)
            .putBoolean(KEY_AUTO_BEST, autoBest)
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
        val host = uri.host ?: return null
        if (scheme != "https" || host.isBlank()) return null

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

        if (token.isBlank()) return null
        return GloryPanelParts(
            origin = origin,
            token = token,
            canonicalSubUrl = "$origin/sub/$token"
        )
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
                setRequestProperty("User-Agent", "GloryVPN-Android/1.0")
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

            val info = GlorySubInfo(
                username = json.optString("username", "Glory User").ifBlank { "Glory User" },
                daysLeft = json.optInt("daysLeft", 0),
                totalGB = json.optDouble("totalGB", 0.0),
                usedBytes = json.optLong("usedBytes", 0L),
                expireAt = json.optLong("expireAt", 0L),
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
