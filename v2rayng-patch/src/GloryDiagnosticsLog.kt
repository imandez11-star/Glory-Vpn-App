package com.v2ray.ang.glory

import android.content.Context
import android.os.Build
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.util.Utils
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * In-app diagnostic logger for Glory VPN (v2rayNG build).
 * Captures connection lifecycle events, Xray core errors (MSG_STATE_START_FAILURE),
 * geoip/geosite asset checks, and live Android logcat lines for troubleshooting.
 */
object GloryDiagnosticsLog {

    private const val MAX_LINES = 250
    private val entries = CopyOnWriteArrayList<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(tag: String, message: String) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val line = "[$ts][$tag] $message"
        entries.add(line)
        while (entries.size > MAX_LINES) {
            entries.removeAt(0)
        }
    }

    fun getAppLogs(): String {
        return if (entries.isEmpty()) "(No events recorded yet)" else entries.joinToString("\n")
    }

    fun clear() {
        entries.clear()
        log("LOG", "Logs cleared")
    }

    fun collectFullReport(context: Context): String {
        val sb = StringBuilder()
        sb.appendLine("=== GLORY VPN DIAGNOSTICS ===")
        sb.appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(",")}")

        // Verify geo assets presence
        val assetDir = File(Utils.userAssetPath(context))
        val geoip = File(assetDir, "geoip.dat")
        val geosite = File(assetDir, "geosite.dat")
        val geoipCn = File(assetDir, "geoip-only-cn-private.dat")
        sb.appendLine("AssetDir: ${assetDir.absolutePath}")
        sb.appendLine("geoip.dat: ${if (geoip.exists()) "${geoip.length() / 1024} KB" else "MISSING!"}")
        sb.appendLine("geosite.dat: ${if (geosite.exists()) "${geosite.length() / 1024} KB" else "MISSING!"}")
        sb.appendLine("geoip-only-cn-private.dat: ${if (geoipCn.exists()) "${geoipCn.length() / 1024} KB" else "not present"}")

        // Verify native libs presence
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val hevLib = File(nativeDir, "libhev-socks5-tunnel.so")
        val gojniLib = File(nativeDir, "libgojni.so")
        sb.appendLine("NativeLibDir: ${nativeDir.absolutePath}")
        sb.appendLine("libhev-socks5-tunnel.so: ${if (hevLib.exists()) "${hevLib.length() / 1024} KB" else "MISSING!"}")
        sb.appendLine("libgojni.so (Xray core): ${if (gojniLib.exists()) "${gojniLib.length() / 1024} KB" else "MISSING!"}")
        sb.appendLine()
        sb.appendLine("--- APP EVENTS ---")
        sb.appendLine(getAppLogs())
        sb.appendLine()
        sb.appendLine("--- RECENT XRAY / V2RAY LOGCAT ---")
        sb.appendLine(readRecentLogcat())
        return sb.toString()
    }

    private fun readRecentLogcat(): String {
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
