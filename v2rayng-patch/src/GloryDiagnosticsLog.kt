package com.v2ray.ang.glory

import android.content.Context
import android.os.Build
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

enum class GloryLogLevel {
    INFO,
    SUCCESS,
    WARN,
    ERROR
}

data class GloryLogEntry(
    val id: Long,
    val timestamp: String,
    val tag: String,
    val message: String,
    val level: GloryLogLevel
)

data class GloryAssetHealth(
    val geoipKb: Long,
    val geositeKb: Long,
    val geoipCnKb: Long,
    val hevLibKb: Long,
    val gojniLibKb: Long
)

/**
 * Real-time structured diagnostic logger for Glory VPN (v2rayNG build).
 */
object GloryDiagnosticsLog {

    private const val MAX_LINES = 250
    private val entries = CopyOnWriteArrayList<GloryLogEntry>()
    private val idCounter = AtomicLong(1L)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _entriesFlow = MutableStateFlow<List<GloryLogEntry>>(emptyList())
    val entriesFlow: StateFlow<List<GloryLogEntry>> = _entriesFlow.asStateFlow()

    fun log(tag: String, message: String, level: GloryLogLevel? = null) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val resolvedLevel = level ?: when {
            tag == "ERROR" || message.contains("fail", true) || message.contains("error", true) || message.contains("missing", true) ->
                GloryLogLevel.ERROR
            tag == "WARN" || message.contains("warn", true) || message.contains("timeout", true) ->
                GloryLogLevel.WARN
            message.contains("SUCCESS", true) || message.contains("OK", true) || message.contains("active", true) ->
                GloryLogLevel.SUCCESS
            else -> GloryLogLevel.INFO
        }
        val entry = GloryLogEntry(
            id = idCounter.getAndIncrement(),
            timestamp = ts,
            tag = tag,
            message = message,
            level = resolvedLevel
        )
        entries.add(entry)
        while (entries.size > MAX_LINES) {
            entries.removeAt(0)
        }
        _entriesFlow.value = entries.toList()
    }

    fun getAppLogs(): String {
        return if (entries.isEmpty()) "(No events recorded yet)"
        else entries.joinToString("\n") { "[${it.timestamp}][${it.tag}] ${it.message}" }
    }

    fun clear() {
        entries.clear()
        _entriesFlow.value = emptyList()
        log("LOG", "Logs cleared", GloryLogLevel.INFO)
    }

    fun inspectHealth(context: Context): GloryAssetHealth {
        val assetDir = File(Utils.userAssetPath(context))
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        fun kb(file: File): Long = if (file.exists()) (file.length() / 1024L).coerceAtLeast(1L) else -1L
        return GloryAssetHealth(
            geoipKb = kb(File(assetDir, "geoip.dat")),
            geositeKb = kb(File(assetDir, "geosite.dat")),
            geoipCnKb = kb(File(assetDir, "geoip-only-cn-private.dat")),
            hevLibKb = kb(File(nativeDir, "libhev-socks5-tunnel.so")),
            gojniLibKb = kb(File(nativeDir, "libgojni.so"))
        )
    }

    fun collectFullReport(context: Context): String {
        val health = inspectHealth(context)
        val sb = StringBuilder()
        sb.appendLine("=== GLORY VPN DIAGNOSTICS ===")
        sb.appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(",")}")
        sb.appendLine("geoip.dat: ${if (health.geoipKb > 0) "${health.geoipKb} KB" else "MISSING!"}")
        sb.appendLine("geosite.dat: ${if (health.geositeKb > 0) "${health.geositeKb} KB" else "MISSING!"}")
        sb.appendLine("geoip-only-cn-private.dat: ${if (health.geoipCnKb > 0) "${health.geoipCnKb} KB" else "not present"}")
        sb.appendLine("libhev-socks5-tunnel.so: ${if (health.hevLibKb > 0) "${health.hevLibKb} KB" else "MISSING!"}")
        sb.appendLine("libgojni.so (Xray core): ${if (health.gojniLibKb > 0) "${health.gojniLibKb} KB" else "MISSING!"}")
        sb.appendLine()
        sb.appendLine("--- APP EVENTS ---")
        sb.appendLine(getAppLogs())
        sb.appendLine()
        sb.appendLine("--- RECENT XRAY / V2RAY LOGCAT ---")
        sb.appendLine(readRecentLogcat())
        return sb.toString()
    }

    fun readRecentLogcat(): String {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "120"))
            val filtered = mutableListOf<String>()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val lower = line.lowercase(Locale.US)
                    if (lower.contains("gloryvpn") ||
                        lower.contains("v2ray") ||
                        lower.contains("xray") ||
                        lower.contains("startcore") ||
                        lower.contains("launchermanager") ||
                        lower.contains("tproxy") ||
                        lower.contains("hev") ||
                        lower.contains("corevpn") ||
                        lower.contains("go:") ||
                        lower.contains("exception") ||
                        lower.contains("fatal")
                    ) {
                        filtered.add(line)
                    }
                    line = reader.readLine()
                }
            }
            if (filtered.isEmpty()) "(No matching logcat lines yet)"
            else filtered.takeLast(80).joinToString("\n")
        } catch (e: Exception) {
            "Unable to read logcat: ${e.message}"
        }
    }
}
