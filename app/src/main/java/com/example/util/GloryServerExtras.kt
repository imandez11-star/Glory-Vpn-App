package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

data class ActiveDeviceInfo(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val ip: String,
    val lastSeen: Long = 0L
)

data class PresenceStatus(
    val allowed: Boolean = true,
    val status: String = "ok",
    val maxDevices: Int = 0,
    val onlineCount: Int = 0,
    val clientIp: String = "",
    val reason: String? = null,
    val activeDevices: List<ActiveDeviceInfo> = emptyList(),
    val endpointNotEnabled: Boolean = false
)

data class AppUpdateInfo(
    val version: String,
    val versionCode: Int,
    val downloadUrl: String,
    val changelog: String,
    val force: Boolean
)

data class ServerAnnouncementInfo(
    val id: String,
    val title: String,
    val body: String,
    val actionLabel: String?,
    val actionUrl: String?,
    val notify: Boolean
)

data class AppMetaResult(
    val update: AppUpdateInfo? = null,
    val announcement: ServerAnnouncementInfo? = null,
    val supportUrl: String? = null,
    val renewUrl: String? = null,
    val endpointNotEnabled: Boolean = false,
    val errorMessage: String? = null
)

object GloryServerExtras {

    private const val CHANNEL_ANNOUNCEMENTS = "glory_announcements"

    /**
     * Validates that a URL is HTTPS and targets a public host (blocks localhost, loopback,
     * RFC1918 private IPs, link-local, and non-HTTPS schemes).
     */
    fun isSafeHttpsPublicUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return false
        val uri = try {
            URI(trimmed)
        } catch (_: Throwable) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        if (host.isBlank() || !host.contains('.')) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            return false
        }
        if (host.startsWith("[") || host.contains(':')) {
            // Reject raw IPv6 literals for update/action links
            return false
        }
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            if (a == 0 || a == 10 || a == 127) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 100 && b in 64..127) return false
        }
        return true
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
        val rParts = parseVersionParts(remoteVersion)
        val lParts = parseVersionParts(localVersion)
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore(' ').substringBefore('-')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }

    fun parseAppUpdate(root: JSONObject?): AppUpdateInfo? {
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
            return AppUpdateInfo(
                version = version.ifBlank { versionCode.toString() },
                versionCode = versionCode,
                downloadUrl = url,
                changelog = obj.optString("changelog", obj.optString("notes", obj.optString("message", ""))).trim(),
                force = obj.optBoolean("force", obj.optBoolean("mandatory", obj.optBoolean("required", false)))
            )
        }
        return null
    }

    fun parseAnnouncement(root: JSONObject?): ServerAnnouncementInfo? {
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
        val rawActionUrl = obj.optString("actionUrl", obj.optString("action_url", "")).trim().takeIf { it.isNotBlank() }
        val safeActionUrl = rawActionUrl?.takeIf { isSafeHttpsPublicUrl(it) }
        val actionLabel = obj.optString("actionLabel", obj.optString("action_label", "")).trim().takeIf { it.isNotBlank() && safeActionUrl != null }
        return ServerAnnouncementInfo(
            id = id,
            title = title.ifBlank { "Glory VPN" },
            body = body,
            actionLabel = actionLabel,
            actionUrl = safeActionUrl,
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

    fun parsePresenceResponse(root: JSONObject): PresenceStatus {
        val status = root.optString("status", "ok").trim()
        val allowed = if (root.has("allowed")) {
            root.optBoolean("allowed", true)
        } else {
            !status.equals("limit_exceeded", ignoreCase = true) && !status.equals("blocked", ignoreCase = true)
        }
        val devices = mutableListOf<ActiveDeviceInfo>()
        val arr: JSONArray? = root.optJSONArray("activeDevices")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                devices += ActiveDeviceInfo(
                    deviceId = item.optString("deviceId", ""),
                    deviceName = item.optString("deviceName", item.optString("name", "Device")),
                    platform = item.optString("platform", "unknown"),
                    ip = item.optString("ip", ""),
                    lastSeen = item.optLong("lastSeen", 0L)
                )
            }
        }
        return PresenceStatus(
            allowed = allowed,
            status = status,
            maxDevices = root.optInt("maxDevices", 0),
            onlineCount = root.optInt("onlineCount", devices.size),
            clientIp = root.optString("clientIp", root.optString("ip", "")).trim(),
            reason = root.optString("reason", "").trim().takeIf { it.isNotBlank() },
            activeDevices = devices,
            endpointNotEnabled = false
        )
    }

    fun postAnnouncementNotification(context: Context, announcement: ServerAnnouncementInfo) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ANNOUNCEMENTS,
                    "Glory VPN Announcements",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Server announcements and important subscription alerts"
                }
                nm.createNotificationChannel(channel)
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pendingIntent = PendingIntent.getActivity(context, 4201, openIntent, flags)

            val notification = NotificationCompat.Builder(context, CHANNEL_ANNOUNCEMENTS)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(announcement.title)
                .setContentText(announcement.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(announcement.body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context).notify(
                (announcement.id.hashCode() and 0x7FFFFFFF).coerceAtLeast(5000),
                notification
            )
        } catch (_: Throwable) {
            // Notification posting is best-effort
        }
    }
}
