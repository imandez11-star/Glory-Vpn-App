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
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class GloryV2rayNode(
    val guid: String,
    val remark: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val transport: String = "",
    val pingMs: Int? = null,
    val isTestingPing: Boolean = false
) {
    /**
     * Stable identifier across subscription refreshes (where MMKV regenerates random GUIDs)
     * so pinned favorite servers remain pinned after syncing.
     */
    val stablePinKey: String
        get() = "${host.lowercase(Locale.US)}:$port:${remark.trim()}"
}

/**
 * Type-safe bridge into official 2dust/v2rayNG (v2.x) core:
 * - Extracts geoip.dat, geosite.dat & geoip-only-cn-private.dat via SettingsManager.initAssets()
 * - Configures native Xray Direct Routing for Iranian sites & IPs (Bypass Iran)
 * - Imports ALL v2rayNG protocols via AngConfigManager
 * - Bridges native Split Tunneling (PREF_PER_APP_PROXY / PREF_BYPASS_APPS / PREF_PER_APP_PROXY_SET)
 * - Communicates with the :daemon process strictly via MessageHelper IPC
 */
object GlorySubscriptionBridge {

    private const val GLORY_SUB_ID = "glory_vpn_primary_sub"
    private const val GLORY_IRAN_RULE_REMARK = "GloryVPN - Bypass Iran"
    private const val GLORY_ADBLOCK_RULE_REMARK = "GloryVPN - Ad Blocker"
    private const val TAG_BLOCK = "block"
    private const val KEY_PREF_ROUTING_RULESET = "pref_routing_ruleset"
    private const val KEY_PREF_DOMAIN_STRATEGY = "pref_routing_domain_strategy"

    fun ensureAssetsInitialized(context: Context) {
        try {
            SettingsManager.initAssets(context.applicationContext, context.assets)
            // Enable live notification speed counter so Xray reports exact proxy outbound bytes
            if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_SPEED_ENABLED, false)) {
                MmkvManager.encodeSettings(AppConfig.PREF_SPEED_ENABLED, true)
            }
            syncRoutingRules(context)
            val dir = File(Utils.userAssetPath(context))
            val geoip = File(dir, AppConfig.GEOIP_DAT)
            val geosite = File(dir, AppConfig.GEOSITE_DAT)
            GloryDiagnosticsLog.log(
                "ASSETS",
                "geoip=${if (geoip.exists()) "${geoip.length() / 1024}KB" else "MISSING"}, " +
                    "geosite=${if (geosite.exists()) "${geosite.length() / 1024}KB" else "MISSING"}",
                if (geoip.exists() && geosite.exists()) GloryLogLevel.SUCCESS else GloryLogLevel.ERROR
            )
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("ASSETS", "initAssets error: ${e.message}", GloryLogLevel.ERROR)
        }
    }

    fun syncRoutingRules(context: Context) {
        applyRoutingRules(
            bypassIran = GlorySessionPrefs.isBypassIran(context),
            adBlockEnabled = GlorySessionPrefs.isAdBlockEnabled(context)
        )
    }

    /**
     * Backward-compatible wrapper preserving current Ad Blocker rule when only Bypass Iran changes.
     */
    fun applyIranBypassRules(enabled: Boolean) {
        val rawJson = try {
            MmkvManager.decodeSettingsString(KEY_PREF_ROUTING_RULESET).orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val adBlockCurrentlyPresent = rawJson.contains(GLORY_ADBLOCK_RULE_REMARK)
        applyRoutingRules(bypassIran = enabled, adBlockEnabled = adBlockCurrentlyPresent)
    }

    /**
     * Injects or removes Glory VPN's native Xray routing rules inside v2rayNG's `pref_routing_ruleset`:
     * 1. Ad Blocker (`geosite:category-ads-all` + curated ad/tracker domains -> `"block"` blackhole)
     * 2. Bypass Iran (`geosite:category-ir` + `geoip:ir` + `geoip:private` -> `"direct"`)
     */
    fun applyRoutingRules(bypassIran: Boolean, adBlockEnabled: Boolean) {
        try {
            val rawJson = MmkvManager.decodeSettingsString(KEY_PREF_ROUTING_RULESET).orEmpty()
            val existing = try {
                if (rawJson.isNotBlank()) JSONArray(rawJson) else JSONArray()
            } catch (_: Throwable) {
                JSONArray()
            }

            val updated = JSONArray()

            // 1. Ad Blocker rule placed first so ads on both global and local ad networks are cleanly blocked
            if (adBlockEnabled) {
                val adBlockRule = JSONObject().apply {
                    put("remarks", GLORY_ADBLOCK_RULE_REMARK)
                    put(
                        "domain",
                        JSONArray().apply {
                            put("geosite:category-ads-all")
                            put("domain:doubleclick.net")
                            put("domain:googlesyndication.com")
                            put("domain:googleadservices.com")
                            put("domain:adservice.google.com")
                            put("domain:pagead2.googlesyndication.com")
                            put("domain:admob.com")
                            put("domain:app-measurement.com")
                            put("domain:taboola.com")
                            put("domain:outbrain.com")
                            put("domain:unityads.unity3d.com")
                            put("domain:applovin.com")
                            put("domain:vungle.com")
                            put("domain:ironsrc.com")
                            put("domain:adjust.com")
                            put("domain:appsflyer.com")
                            put("domain:branch.io")
                            put("domain:ads.tiktok.com")
                            put("domain:ads.twitter.com")
                            put("domain:yektanet.com")
                            put("domain:tapsell.ir")
                            put("domain:mediaad.org")
                            put("domain:sabavision.com")
                            put("domain:kaprila.com")
                            put("domain:adivery.com")
                        }
                    )
                    put("outboundTag", TAG_BLOCK)
                    put("enabled", true)
                    put("locked", false)
                }
                updated.put(adBlockRule)
            }

            // 2. Bypass Iran direct rule
            if (bypassIran) {
                val iranRule = JSONObject().apply {
                    put("remarks", GLORY_IRAN_RULE_REMARK)
                    put(
                        "ip",
                        JSONArray().apply {
                            put("geoip:ir")
                            put("geoip:private")
                        }
                    )
                    put(
                        "domain",
                        JSONArray().apply {
                            put("geosite:category-ir")
                            put("domain:ir")
                            put("domain:shaparak.ir")
                            put("domain:digikala.com")
                            put("domain:snapp.ir")
                            put("domain:divar.ir")
                            put("domain:torob.com")
                            put("domain:aparat.com")
                            put("domain:filimo.com")
                            put("domain:ble.ir")
                            put("domain:eitaa.com")
                            put("domain:rubika.ir")
                        }
                    )
                    put("outboundTag", AppConfig.TAG_DIRECT)
                    put("enabled", true)
                    put("locked", false)
                }
                updated.put(iranRule)
            }

            for (i in 0 until existing.length()) {
                val item = existing.optJSONObject(i) ?: continue
                val remark = item.optString("remarks")
                if (remark == GLORY_IRAN_RULE_REMARK || remark == GLORY_ADBLOCK_RULE_REMARK) continue
                updated.put(item)
            }

            MmkvManager.encodeSettings(KEY_PREF_ROUTING_RULESET, updated.toString())
            if (bypassIran || adBlockEnabled) {
                MmkvManager.encodeSettings(KEY_PREF_DOMAIN_STRATEGY, "IPIfNonMatch")
            }
            GloryDiagnosticsLog.log(
                "ROUTING",
                "Routing updated: bypassIran=$bypassIran, adBlock=$adBlockEnabled",
                GloryLogLevel.INFO
            )
        } catch (t: Throwable) {
            GloryDiagnosticsLog.log("ROUTING", "applyRoutingRules warning: ${t.message}", GloryLogLevel.WARN)
        }
    }

    fun importAndSyncSubscription(context: Context, info: GlorySubInfo): Int {
        ensureAssetsInitialized(context)

        try {
            MmkvManager.removeServerViaSubid(GLORY_SUB_ID)
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("SUB", "removeServerViaSubid warning: ${e.message}", GloryLogLevel.WARN)
        }

        val subItem = SubscriptionItem(
            remarks = info.brandName.ifBlank { "Glory VPN" },
            url = info.subUrl,
            enabled = true,
            autoUpdate = true
        )
        MmkvManager.encodeSubscription(GLORY_SUB_ID, subItem)
        GlorySessionPrefs.saveV2raySubId(context, GLORY_SUB_ID)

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
                GloryDiagnosticsLog.log("SUB", "importBatchConfig imported=$count, subCount=$subCount", GloryLogLevel.SUCCESS)
            }
        }

        if (importedCount <= 0) {
            try {
                val res = AngConfigManager.updateConfigViaSubAll()
                GloryDiagnosticsLog.log("SUB", "updateConfigViaSubAll fallback result=$res", GloryLogLevel.INFO)
            } catch (e: Exception) {
                GloryDiagnosticsLog.log("SUB", "updateConfigViaSubAll error: ${e.message}", GloryLogLevel.ERROR)
            }
        }

        val nodes = listServers()
        val selected = MmkvManager.getSelectServer()
        if (nodes.isNotEmpty() && nodes.none { it.guid == selected }) {
            MmkvManager.setSelectServer(nodes.first().guid)
        }
        GloryDiagnosticsLog.log(
            "SUB",
            "Synced ${nodes.size} servers (${nodes.map { it.protocol }.distinct().joinToString(",")})",
            GloryLogLevel.SUCCESS
        )
        return nodes.size
    }

    fun listServers(): List<GloryV2rayNode> {
        return try {
            val subGuids = MmkvManager.decodeServerList(GLORY_SUB_ID)
            val guids = (if (subGuids.isNotEmpty()) subGuids else MmkvManager.decodeAllServerList()).distinct()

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
            result.distinctBy { it.guid }
        } catch (e: Throwable) {
            GloryDiagnosticsLog.log("SUB", "listServers error: ${e.message}", GloryLogLevel.ERROR)
            emptyList()
        }
    }

    fun sortNodesByPing(
        nodes: List<GloryV2rayNode>,
        pinnedKeys: Set<String> = emptySet()
    ): List<GloryV2rayNode> {
        return nodes.sortedWith(
            compareBy<GloryV2rayNode>(
                { n -> if (n.stablePinKey in pinnedKeys) 0 else 1 },
                { n ->
                    when {
                        n.pingMs != null && n.pingMs > 0 -> 0
                        n.pingMs == null -> 1
                        else -> 2
                    }
                },
                { n -> n.pingMs?.takeIf { it > 0 } ?: Int.MAX_VALUE }
            )
        )
    }

    fun findFastestNode(nodes: List<GloryV2rayNode>): GloryV2rayNode? {
        return nodes
            .filter { (it.pingMs ?: -1) > 0 }
            .minByOrNull { it.pingMs ?: Int.MAX_VALUE }
    }

    fun getSelectedServerGuid(): String? = try { MmkvManager.getSelectServer() } catch (_: Throwable) { null }

    fun selectServer(guid: String) {
        try {
            MmkvManager.setSelectServer(guid)
            val cfg = MmkvManager.decodeServerConfig(guid)
            GloryDiagnosticsLog.log("NODE", "Selected: ${cfg?.remarks ?: guid} (${cfg?.configType?.name ?: "?"})", GloryLogLevel.INFO)
        } catch (_: Throwable) {
        }
    }

    fun isVpnMode(): Boolean = try { SettingsManager.isVpnMode() } catch (_: Throwable) { true }

    // --- Native v2rayNG Split Tunneling (Per-App Proxy) MMKV Bridge ---
    fun isSplitTunnelEnabled(): Boolean = try { MmkvManager.decodeSettingsBool(AppConfig.PREF_PER_APP_PROXY, false) } catch (_: Throwable) { false }

    fun isSplitTunnelBypass(): Boolean = try { MmkvManager.decodeSettingsBool(AppConfig.PREF_BYPASS_APPS, true) } catch (_: Throwable) { true }

    fun getSplitTunnelPackages(): Set<String> = try {
        MmkvManager.decodeSettingsStringSet(AppConfig.PREF_PER_APP_PROXY_SET)?.toSet() ?: emptySet()
    } catch (_: Throwable) {
        emptySet()
    }

    fun saveSplitTunnelSettings(enabled: Boolean, bypassApps: Boolean, packages: Set<String>) {
        try {
            MmkvManager.encodeSettings(AppConfig.PREF_PER_APP_PROXY, enabled)
            MmkvManager.encodeSettings(AppConfig.PREF_BYPASS_APPS, bypassApps)
            MmkvManager.encodeSettings(AppConfig.PREF_PER_APP_PROXY_SET, packages.toMutableSet())
            GloryDiagnosticsLog.log(
                "SPLIT",
                "Updated Split Tunneling: enabled=$enabled, bypass=$bypassApps, apps=${packages.size}",
                GloryLogLevel.INFO
            )
        } catch (e: Throwable) {
            GloryDiagnosticsLog.log("SPLIT", "Failed saving split settings: ${e.message}", GloryLogLevel.ERROR)
        }
    }

    fun startV2Ray(context: Context): Boolean {
        ensureAssetsInitialized(context)
        val guid = MmkvManager.getSelectServer() ?: listServers().firstOrNull()?.guid
        if (guid.isNullOrBlank()) {
            GloryDiagnosticsLog.log("VPN", "startV2Ray aborted: no server selected", GloryLogLevel.ERROR)
            return false
        }
        MmkvManager.setSelectServer(guid)
        val cfg = MmkvManager.decodeServerConfig(guid)
        GloryDiagnosticsLog.log(
            "VPN",
            "Starting Xray -> ${cfg?.remarks} [${cfg?.configType?.name}] ${cfg?.server}:${cfg?.serverPort} (vpnMode=${isVpnMode()}, bypassIran=${GlorySessionPrefs.isBypassIran(context)}, adBlock=${GlorySessionPrefs.isAdBlockEnabled(context)})",
            GloryLogLevel.INFO
        )
        LauncherManager.startService(context, guid)
        return true
    }

    fun stopV2Ray(context: Context) {
        GloryDiagnosticsLog.log("VPN", "Stopping active VPN daemon", GloryLogLevel.INFO)
        LauncherManager.stopService(context)
    }

    fun restartV2Ray(context: Context) {
        syncRoutingRules(context)
        GloryDiagnosticsLog.log("VPN", "Restarting active VPN daemon", GloryLogLevel.INFO)
        LauncherManager.restartService(context)
    }

    fun registerUiClient(context: Context) {
        MessageHelper.sendMsg2Service(context.applicationContext, AppConfig.MSG_REGISTER_CLIENT, "")
    }

    fun unregisterUiClient(context: Context) {
        MessageHelper.sendMsg2Service(context.applicationContext, AppConfig.MSG_UNREGISTER_CLIENT, "")
    }

    fun requestRealDelayTest(context: Context) {
        GloryDiagnosticsLog.log("TEST", "Requesting real Xray tunnel delay test", GloryLogLevel.INFO)
        MessageHelper.sendMsg2Service(context.applicationContext, AppConfig.MSG_MEASURE_DELAY, "")
    }

    fun clearActiveSessionKeepLink(context: Context) {
        try {
            LauncherManager.stopService(context)
        } catch (_: Exception) {
        }
        try {
            MmkvManager.removeServerViaSubid(GLORY_SUB_ID)
            MmkvManager.removeSubscription(GLORY_SUB_ID)
        } catch (_: Exception) {
        }
        GloryTrafficTracker.clearAll()
        GlorySessionPrefs.clearActiveSessionKeepLink(context)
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
        GloryTrafficTracker.clearAll()
        GlorySessionPrefs.clear(context)
    }

    private fun downloadText(urlStr: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("User-Agent", "v2rayNG/2.4.6 GloryVPN/2.0")
            }
            if (conn.responseCode in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else {
                GloryDiagnosticsLog.log("SUB", "Download /sub failed with HTTP ${conn.responseCode}", GloryLogLevel.ERROR)
                ""
            }
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("SUB", "Download /sub error: ${e.message}", GloryLogLevel.ERROR)
            ""
        } finally {
            conn?.disconnect()
        }
    }
}
