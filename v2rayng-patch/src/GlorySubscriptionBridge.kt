package com.v2ray.ang.glory

import android.content.Context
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
 * Reflection-resilient bridge into 2dust/v2rayNG core (MmkvManager, AngConfigManager, V2RayServiceManager).
 * Works cleanly across v2rayNG 1.8.x / 1.9.x / 1.10.x without breaking on minor signature changes.
 */
object GlorySubscriptionBridge {

    private const val GLORY_SUB_ID = "glory_vpn_primary_sub"

    private fun findClass(vararg names: String): Class<*>? {
        for (name in names) {
            try {
                return Class.forName(name)
            } catch (_: ClassNotFoundException) {
            }
        }
        return null
    }

    private fun mmkvClass(): Class<*>? = findClass(
        "com.v2ray.ang.handler.MmkvManager",
        "com.v2ray.ang.util.MmkvManager"
    )

    private fun configManagerClass(): Class<*>? = findClass(
        "com.v2ray.ang.handler.AngConfigManager",
        "com.v2ray.ang.util.AngConfigManager"
    )

    private fun serviceManagerClass(): Class<*>? = findClass(
        "com.v2ray.ang.handler.V2RayServiceManager",
        "com.v2ray.ang.service.V2RayServiceManager"
    )

    private fun subItemClass(): Class<*>? = findClass(
        "com.v2ray.ang.dto.SubscriptionItem"
    )

    private fun objectInstance(cls: Class<*>): Any? {
        return try {
            cls.getDeclaredField("INSTANCE").get(null)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Registers or updates the verified Cloudflare /sub/{token} link inside v2rayNG's MMKV
     * subscription database, triggers v2rayNG's native subscription import/update, and selects
     * the first real proxy server.
     */
    fun importAndSyncSubscription(context: Context, info: GlorySubInfo): Int {
        val mmkv = mmkvClass() ?: return 0
        val mmkvInst = objectInstance(mmkv)
        val cfgMgr = configManagerClass()
        val cfgInst = cfgMgr?.let { objectInstance(it) }

        // 1. Remove previous Glory VPN subscription configs cleanly
        try {
            mmkv.methods.firstOrNull {
                it.name == "removeServerViaSubid" && it.parameterTypes.size == 1
            }?.invoke(mmkvInst, GLORY_SUB_ID)
        } catch (_: Exception) {
        }

        // 2. Encode SubscriptionItem into v2rayNG MMKV store
        val subCls = subItemClass()
        if (subCls != null) {
            try {
                val ctor = subCls.constructors.minByOrNull { it.parameterTypes.size }
                val subItem = if (ctor != null && ctor.parameterTypes.isEmpty()) {
                    ctor.newInstance()
                } else {
                    subCls.getDeclaredConstructor().newInstance()
                }
                setProperty(subItem, "remarks", info.brandName.ifBlank { "Glory VPN" })
                setProperty(subItem, "url", info.subUrl)
                setProperty(subItem, "enabled", true)
                setProperty(subItem, "autoUpdate", true)

                mmkv.methods.firstOrNull {
                    it.name == "encodeSubscription" && it.parameterTypes.size == 2
                }?.invoke(mmkvInst, GLORY_SUB_ID, subItem)
                GlorySessionPrefs.saveV2raySubId(context, GLORY_SUB_ID)
            } catch (_: Exception) {
            }
        }

        // 3. Fetch raw /sub/{token} body and import via AngConfigManager.importBatchConfig
        var importedCount = 0
        val rawBody = downloadText(info.subUrl)
        if (rawBody.isNotBlank() && cfgMgr != null) {
            val decoded = if (rawBody.contains("://")) rawBody else GloryCloudflareClient.decodeBase64Flexible(rawBody)
            val cleanedLines = decoded
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.contains("00000000-0000-0000-0000-000000000000@127.0.0.1") }
                .joinToString("\n")

            if (cleanedLines.isNotBlank()) {
                importedCount = invokeImportBatchConfig(cfgMgr, cfgInst, cleanedLines, GLORY_SUB_ID)
            }
        }

        // 4. Fallback: call native AngConfigManager.updateConfigViaSubAll if importBatchConfig returned 0
        if (importedCount <= 0 && cfgMgr != null) {
            try {
                val updateAll = cfgMgr.methods.firstOrNull {
                    it.name == "updateConfigViaSubAll" && it.parameterTypes.isEmpty()
                }
                val res = updateAll?.invoke(cfgInst)
                if (res is Int) importedCount = res
            } catch (_: Exception) {
            }
        }

        // 5. Auto-select first real imported server
        val nodes = listServers()
        val currentSelected = getSelectedServerGuid()
        if (nodes.isNotEmpty() && nodes.none { it.guid == currentSelected }) {
            selectServer(nodes.first().guid)
        }
        return nodes.size
    }

    private fun invokeImportBatchConfig(
        cfgMgr: Class<*>,
        cfgInst: Any?,
        configs: String,
        subId: String
    ): Int {
        val methods = cfgMgr.methods.filter { it.name == "importBatchConfig" }
        for (m in methods.sortedBy { it.parameterTypes.size }) {
            try {
                val params = m.parameterTypes
                val res = when (params.size) {
                    2 -> m.invoke(cfgInst, configs, subId)
                    3 -> m.invoke(cfgInst, configs, subId, false)
                    else -> continue
                }
                if (res is Pair<*, *>) {
                    return (res.first as? Int) ?: 0
                } else if (res is Int) {
                    return res
                }
            } catch (_: Exception) {
            }
        }
        return 0
    }

    fun listServers(): List<GloryV2rayNode> {
        val mmkv = mmkvClass() ?: return emptyList()
        val mmkvInst = objectInstance(mmkv)
        val guids = try {
            val res = mmkv.methods.firstOrNull {
                it.name == "decodeServerList" && it.parameterTypes.isEmpty()
            }?.invoke(mmkvInst)
            (res as? List<*>)?.mapNotNull { it as? String }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        val decodeConfigMethod = mmkv.methods.firstOrNull {
            it.name == "decodeServerConfig" && it.parameterTypes.size == 1
        } ?: return emptyList()

        val result = mutableListOf<GloryV2rayNode>()
        for (guid in guids) {
            try {
                val cfg = decodeConfigMethod.invoke(mmkvInst, guid) ?: continue
                val remarks = readStringProperty(cfg, "remarks").ifBlank { "Glory Server" }
                val server = readStringProperty(cfg, "server")
                val portStr = readStringProperty(cfg, "serverPort")
                val port = portStr.toIntOrNull() ?: 443
                val configType = readAnyProperty(cfg, "configType")?.toString()?.uppercase() ?: "VLESS"

                // Skip Cloudflare panel's dummy info/error notice nodes
                if (server == "127.0.0.1" && (remarks.startsWith("👤") || remarks.startsWith("⚠️"))) {
                    continue
                }

                result.add(
                    GloryV2rayNode(
                        guid = guid,
                        remark = remarks,
                        protocol = configType,
                        host = server,
                        port = port
                    )
                )
            } catch (_: Exception) {
            }
        }
        return result
    }

    fun getSelectedServerGuid(): String? {
        val mmkv = mmkvClass() ?: return null
        val mmkvInst = objectInstance(mmkv)
        return try {
            mmkv.methods.firstOrNull {
                it.name == "getSelectServer" && it.parameterTypes.isEmpty()
            }?.invoke(mmkvInst) as? String
        } catch (_: Exception) {
            null
        }
    }

    fun selectServer(guid: String) {
        val mmkv = mmkvClass() ?: return
        val mmkvInst = objectInstance(mmkv)
        try {
            mmkv.methods.firstOrNull {
                it.name == "setSelectServer" && it.parameterTypes.size == 1
            }?.invoke(mmkvInst, guid)
        } catch (_: Exception) {
        }
    }

    fun startV2Ray(context: Context): Boolean {
        val svc = serviceManagerClass() ?: return false
        val svcInst = objectInstance(svc)
        return try {
            val startMethod = svc.methods.firstOrNull {
                (it.name == "startVService" || it.name == "startVServiceFromToggle") &&
                    it.parameterTypes.size == 1 &&
                    Context::class.java.isAssignableFrom(it.parameterTypes[0])
            }
            if (startMethod != null) {
                startMethod.invoke(svcInst, context)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun stopV2Ray(context: Context) {
        val svc = serviceManagerClass() ?: return
        val svcInst = objectInstance(svc)
        try {
            val stopMethod = svc.methods.firstOrNull {
                it.name == "stopVService" &&
                    it.parameterTypes.size == 1 &&
                    Context::class.java.isAssignableFrom(it.parameterTypes[0])
            }
            stopMethod?.invoke(svcInst, context)
        } catch (_: Exception) {
        }
    }

    fun isV2RayRunning(): Boolean {
        val svc = serviceManagerClass() ?: return false
        val svcInst = objectInstance(svc)
        return try {
            val m = svc.methods.firstOrNull {
                (it.name == "isRunning" || it.name == "getIsRunning") && it.parameterTypes.isEmpty()
            }
            (m?.invoke(svcInst) as? Boolean) ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun clearAllGloryData(context: Context) {
        stopV2Ray(context)
        val mmkv = mmkvClass()
        val mmkvInst = mmkv?.let { objectInstance(it) }
        if (mmkv != null) {
            try {
                mmkv.methods.firstOrNull {
                    it.name == "removeSubscription" && it.parameterTypes.size == 1
                }?.invoke(mmkvInst, GLORY_SUB_ID)
            } catch (_: Exception) {
            }
            try {
                mmkv.methods.firstOrNull {
                    it.name == "removeServerViaSubid" && it.parameterTypes.size == 1
                }?.invoke(mmkvInst, GLORY_SUB_ID)
            } catch (_: Exception) {
            }
        }
        GlorySessionPrefs.clear(context)
    }

    private fun setProperty(target: Any, propName: String, value: Any?) {
        val setter = "set" + propName.replaceFirstChar { it.uppercaseChar() }
        try {
            val m = target.javaClass.methods.firstOrNull { it.name == setter && it.parameterTypes.size == 1 }
            if (m != null) {
                m.invoke(target, value)
                return
            }
        } catch (_: Exception) {
        }
        try {
            val f = target.javaClass.getDeclaredField(propName)
            f.isAccessible = true
            f.set(target, value)
        } catch (_: Exception) {
        }
    }

    private fun readAnyProperty(target: Any, propName: String): Any? {
        val getter = "get" + propName.replaceFirstChar { it.uppercaseChar() }
        try {
            val m = target.javaClass.methods.firstOrNull { it.name == getter && it.parameterTypes.isEmpty() }
            if (m != null) return m.invoke(target)
        } catch (_: Exception) {
        }
        return try {
            val f = target.javaClass.getDeclaredField(propName)
            f.isAccessible = true
            f.get(target)
        } catch (_: Exception) {
            null
        }
    }

    private fun readStringProperty(target: Any, propName: String): String {
        return readAnyProperty(target, propName)?.toString().orEmpty()
    }

    private fun downloadText(urlStr: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("User-Agent", "v2rayNG/1.9.34 GloryVPN/1.0")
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
