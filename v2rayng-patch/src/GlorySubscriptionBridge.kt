package com.v2ray.ang.glory

import android.content.Context
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class GloryV2rayNode(
    val guid: String,
    val remark: String,
    val protocol: String,
    val host: String,
    val port: Int,
    var pingMs: Int? = null
)

/**
 * Direct, type-safe bridge into official 2dust/v2rayNG (v2.x) core:
 * - Registers & updates the verified Cloudflare /sub/{token} inside MmkvManager + AngConfigManager
 * - Controls the real Xray + libhev-socks5-tunnel.so tunnel via LauncherManager & CoreServiceManager
 */
object GlorySubscriptionBridge {

    private const val GLORY_SUB_ID = "glory_vpn_primary_sub"

    fun importAndSyncSubscription(context: Context, info: GlorySubInfo): Int {
        // 1. Clear old servers belonging to the Glory VPN subscription
        try {
            MmkvManager.removeServerViaSubid(GLORY_SUB_ID)
        } catch (_: Exception) {
        }

        // 2. Register/update the subscription in v2rayNG's native MMKV store
        val subItem = SubscriptionItem(
            remarks = info.brandName.ifBlank { "Glory VPN" },
            url = info.subUrl,
            enabled = true,
            autoUpdate = true
        )
        MmkvManager.encodeSubscription(GLORY_SUB_ID, subItem)
        GlorySessionPrefs.saveV2raySubId(context, GLORY_SUB_ID)

        // 3. Download /sub/{token} and import real nodes cleanly (filtering dummy status lines)
        val rawBody = downloadText(info.subUrl)
        var importedCount = 0
        if (rawBody.isNotBlank()) {
            val decoded = if (rawBody.contains("://")) {
                rawBody
            } else {
                GloryCloudflareClient.decodeBase64Flexible(rawBody)
            }
            val cleanedLines = decoded
                .lineSequence()
                .map { it.trim() }
                .filter {
                    it.isNotEmpty() &&
                        !it.contains("00000000-0000-0000-0000-000000000000@127.0.0.1")
                }
                .joinToString("\n")

            if (cleanedLines.isNotBlank()) {
                val (count, _) = AngConfigManager.importBatchConfig(cleanedLines, GLORY_SUB_ID, false)
                importedCount = count
            }
        }

        // 4. Fallback to v2rayNG's built-in subscription updater if direct import returned 0
        if (importedCount <= 0) {
            try {
                AngConfigManager.updateConfigViaSubAll()
            } catch (_: Exception) {
            }
        }

        // 5. Ensure a valid real server is selected
        val nodes = listServers()
        val selected = MmkvManager.getSelectServer()
        if (nodes.isNotEmpty() && nodes.none { it.guid == selected }) {
            MmkvManager.setSelectServer(nodes.first().guid)
        }
        return nodes.size
    }

    fun listServers(): List<GloryV2rayNode> {
        val subGuids = MmkvManager.decodeServerList(GLORY_SUB_ID)
        val guids = if (subGuids.isNotEmpty()) subGuids else MmkvManager.decodeAllServerList()

        val result = mutableListOf<GloryV2rayNode>()
        for (guid in guids) {
            val cfg = MmkvManager.decodeServerConfig(guid) ?: continue
            val remarks = cfg.remarks.ifBlank { "Glory Server" }
            val server = cfg.server.orEmpty()
            val port = cfg.serverPort?.toIntOrNull() ?: 443
            val protocol = cfg.configType.name.uppercase()

            // Skip Cloudflare panel's info/error notice rows
            if (server == "127.0.0.1" && (remarks.startsWith("👤") || remarks.startsWith("⚠️"))) {
                continue
            }

            result.add(
                GloryV2rayNode(
                    guid = guid,
                    remark = remarks,
                    protocol = protocol,
                    host = server,
                    port = port
                )
            )
        }
        return result
    }

    fun getSelectedServerGuid(): String? = MmkvManager.getSelectServer()

    fun selectServer(guid: String) {
        MmkvManager.setSelectServer(guid)
    }

    fun startV2Ray(context: Context): Boolean {
        val guid = MmkvManager.getSelectServer() ?: listServers().firstOrNull()?.guid ?: return false
        MmkvManager.setSelectServer(guid)
        LauncherManager.startService(context, guid)
        return true
    }

    fun stopV2Ray(context: Context) {
        LauncherManager.stopService(context)
    }

    fun isV2RayRunning(): Boolean = CoreServiceManager.isRunning()

    fun clearAllGloryData(context: Context) {
        try {
            LauncherManager.stopService(context)
        } catch (_: Exception) {
        }
        try {
            MmkvManager.removeServerViaSubid(GLORY_SUB_ID)
            MmkvManager.removeSubscription(GLORY_SUB_ID)
        } catch (_: Exception) {
        }
        GlorySessionPrefs.clear(context)
    }

    private fun downloadText(urlStr: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("User-Agent", "v2rayNG/2.4.6 GloryVPN/1.0")
            }
            if (conn.responseCode in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else ""
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }
}
