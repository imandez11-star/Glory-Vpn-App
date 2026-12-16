package com.v2ray.ang.glory

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.Utils
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class GloryV2rayNode(
    val guid: String,
    val remark: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val transport: String = "",
    var pingMs: Int? = null
)

/**
 * Type-safe bridge into official 2dust/v2rayNG (v2.x) core:
 * - Extracts geoip.dat & geosite.dat via SettingsManager.initAssets() so Xray core never fails on routing rules
 * - Imports ALL protocols supported by v2rayNG (VLESS/Reality/XHTTP/WS/gRPC, VMess, Trojan, SS, WireGuard, Hysteria2, Socks, HTTP, Masque, Custom)
 * - Communicates with the :bg daemon strictly via MessageHelper IPC (never loads native core in UI process!)
 */
object GlorySubscriptionBridge {

    private const val GLORY_SUB_ID = "glory_vpn_primary_sub"

    /**
     * Copies geoip.dat and geosite.dat from APK assets into Utils.userAssetPath(context)
     * identically to MainViewModel.initialize() in official v2rayNG.
     */
    fun ensureAssetsInitialized(context: Context) {
        try {
            SettingsManager.initAssets(context.applicationContext, context.assets)
            val dir = File(Utils.userAssetPath(context))
            val geoip = File(dir, AppConfig.GEOIP_DAT)
            val geosite = File(dir, AppConfig.GEOSITE_DAT)
            GloryDiagnosticsLog.log(
                "ASSETS",
                "geoip=${if (geoip.exists()) "${geoip.length() / 1024}KB" else "MISSING"}, " +
                    "geosite=${if (geosite.exists()) "${geosite.length() / 1024}KB" else "MISSING"}"
            )
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("ASSETS", "initAssets error: ${e.message}")
        }
    }

    fun importAndSyncSubscription(context: Context, info: GlorySubInfo): Int {
        ensureAssetsInitialized(context)

        // 1. Clear old servers belonging to the Glory VPN subscription
        try {
            MmkvManager.removeServerViaSubid(GLORY_SUB_ID)
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("SUB", "removeServerViaSubid warning: ${e.message}")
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

        // 3. Download /sub/{token} and import ALL v2rayNG-supported protocols via AngConfigManager
        val rawBody = downloadText(info.subUrl)
        var importedCount = 0
        if (rawBody.isNotBlank()) {
            val trimmed = rawBody.trim()
            val decoded = if (trimmed.contains("://") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
                trimmed
            } else {
                GloryCloudflareClient.decodeBase64Flexible(trimmed)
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
                val (count, subCount) = AngConfigManager.importBatchConfig(cleanedLines, GLORY_SUB_ID, false)
                importedCount = count
                GloryDiagnosticsLog.log("SUB", "importBatchConfig imported=$count, subCount=$subCount")
            }
        }

        // 4. Fallback to v2rayNG's native subscription updater if direct import returned 0
        if (importedCount <= 0) {
            try {
                val res = AngConfigManager.updateConfigViaSubAll()
                GloryDiagnosticsLog.log("SUB", "updateConfigViaSubAll fallback result=$res")
            } catch (e: Exception) {
                GloryDiagnosticsLog.log("SUB", "updateConfigViaSubAll error: ${e.message}")
            }
        }

        // 5. Ensure a valid real server is selected
        val nodes = listServers()
        val selected = MmkvManager.getSelectServer()
        if (nodes.isNotEmpty() && nodes.none { it.guid == selected }) {
            MmkvManager.setSelectServer(nodes.first().guid)
        }
        GloryDiagnosticsLog.log("SUB", "Synced ${nodes.size} servers (${nodes.map { it.protocol }.distinct().joinToString(",")})")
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
            val net = cfg.network.orEmpty().uppercase()
            val sec = cfg.security.orEmpty().uppercase()
            val transport = listOf(net, sec).filter { it.isNotBlank() && it != "NONE" }.joinToString(" • ")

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
                    port = port,
                    transport = transport
                )
            )
        }
        return result
    }

    fun getSelectedServerGuid(): String? = MmkvManager.getSelectServer()

    fun selectServer(guid: String) {
        MmkvManager.setSelectServer(guid)
        val cfg = MmkvManager.decodeServerConfig(guid)
        GloryDiagnosticsLog.log("NODE", "Selected: ${cfg?.remarks ?: guid} (${cfg?.configType?.name ?: "?"})")
    }

    fun isVpnMode(): Boolean = SettingsManager.isVpnMode()

    fun startV2Ray(context: Context): Boolean {
        ensureAssetsInitialized(context)
        val guid = MmkvManager.getSelectServer() ?: listServers().firstOrNull()?.guid
        if (guid.isNullOrBlank()) {
            GloryDiagnosticsLog.log("VPN", "startV2Ray aborted: no server selected")
            return false
        }
        MmkvManager.setSelectServer(guid)
        val cfg = MmkvManager.decodeServerConfig(guid)
        GloryDiagnosticsLog.log(
            "VPN",
            "Starting LauncherManager.startService -> ${cfg?.remarks} [${cfg?.configType?.name}] ${cfg?.server}:${cfg?.serverPort} (vpnMode=${isVpnMode()})"
        )
        LauncherManager.startService(context, guid)
        return true
    }

    fun stopV2Ray(context: Context) {
        GloryDiagnosticsLog.log("VPN", "Sending MSG_STATE_STOP via LauncherManager.stopService")
        LauncherManager.stopService(context)
    }

    fun restartV2Ray(context: Context) {
        GloryDiagnosticsLog.log("VPN", "Restarting active daemon via LauncherManager.restartService")
        LauncherManager.restartService(context)
    }

    fun registerUiClient(context: Context) {
        MessageHelper.sendMsg2Service(context.applicationContext, AppConfig.MSG_REGISTER_CLIENT, "")
    }

    fun unregisterUiClient(context: Context) {
        MessageHelper.sendMsg2Service(context.applicationContext, AppConfig.MSG_UNREGISTER_CLIENT, "")
    }

    fun requestRealDelayTest(context: Context) {
        GloryDiagnosticsLog.log("TEST", "Requesting real Xray tunnel delay test (MSG_MEASURE_DELAY)")
        MessageHelper.sendMsg2Service(context.applicationContext, AppConfig.MSG_MEASURE_DELAY, "")
    }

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
            } else {
                GloryDiagnosticsLog.log("SUB", "Download /sub failed with HTTP ${conn.responseCode}")
                ""
            }
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("SUB", "Download /sub error: ${e.message}")
            ""
        } finally {
            conn?.disconnect()
        }
    }
}
