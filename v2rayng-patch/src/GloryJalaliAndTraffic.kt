package com.v2ray.ang.glory

import android.net.TrafficStats
import com.tencent.mmkv.MMKV
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToLong

data class GloryJalaliDate(
    val year: Int,
    val month: Int,
    val day: Int
)

/**
 * Accurate Gregorian -> Jalali (Shamsi / Solar Hijri) converter locked to Asia/Tehran timezone,
 * plus Persian digit and byte-size formatting for Glory VPN.
 */
object GloryJalali {

    private val TEHRAN_TZ: TimeZone = TimeZone.getTimeZone("Asia/Tehran")

    private val PERSIAN_MONTHS = arrayOf(
        "فروردین", "اردیبهشت", "خرداد",
        "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر",
        "دی", "بهمن", "اسفند"
    )

    private val PERSIAN_DIGITS = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')

    fun normalizeEpochMillis(rawEpoch: Long): Long {
        if (rawEpoch <= 0L) return 0L
        return if (rawEpoch in 1L..9_999_999_999L) rawEpoch * 1000L else rawEpoch
    }

    fun toPersianDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '0'..'9') {
                sb.append(PERSIAN_DIGITS[ch - '0'])
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun fromEpochMillis(epochMillisRaw: Long): GloryJalaliDate {
        val cal = Calendar.getInstance(TEHRAN_TZ).apply {
            timeInMillis = normalizeEpochMillis(epochMillisRaw)
        }
        return gregorianToJalali(
            gy = cal.get(Calendar.YEAR),
            gm = cal.get(Calendar.MONTH) + 1,
            gd = cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun gregorianToJalali(gy: Int, gm: Int, gd: Int): GloryJalaliDate {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm: Int
        val jd: Int
        if (days < 186) {
            jm = 1 + (days / 31)
            jd = 1 + (days % 31)
        } else {
            jm = 7 + ((days - 186) / 30)
            jd = 1 + ((days - 186) % 30)
        }
        return GloryJalaliDate(jy, jm, jd)
    }

    fun formatExpireDate(epochMillisRaw: Long, isPersian: Boolean): String {
        val normalized = normalizeEpochMillis(epochMillisRaw)
        if (normalized <= 0L) {
            return if (isPersian) "نامحدود" else "Unlimited"
        }
        return if (isPersian) {
            val j = fromEpochMillis(normalized)
            val monthName = PERSIAN_MONTHS[(j.month - 1).coerceIn(0, 11)]
            toPersianDigits("${j.day} $monthName ${j.year}")
        } else {
            try {
                SimpleDateFormat("MMM dd, yyyy", Locale.US).apply {
                    timeZone = TEHRAN_TZ
                }.format(Date(normalized))
            } catch (_: Throwable) {
                "-"
            }
        }
    }

    fun formatExpireDateShort(epochMillisRaw: Long, isPersian: Boolean): String {
        val normalized = normalizeEpochMillis(epochMillisRaw)
        if (normalized <= 0L) {
            return if (isPersian) "نامحدود" else "Unlimited"
        }
        return if (isPersian) {
            val j = fromEpochMillis(normalized)
            toPersianDigits(String.format(Locale.US, "%04d/%02d/%02d", j.year, j.month, j.day))
        } else {
            try {
                SimpleDateFormat("yyyy/MM/dd", Locale.US).apply {
                    timeZone = TEHRAN_TZ
                }.format(Date(normalized))
            } catch (_: Throwable) {
                "-"
            }
        }
    }

    fun formatRemainingDuration(
        expireAtRaw: Long,
        fallbackDaysLeft: Int,
        isPersian: Boolean
    ): String {
        val normalized = normalizeEpochMillis(expireAtRaw)
        if (normalized <= 0L) {
            if (fallbackDaysLeft >= 999) return if (isPersian) "نامحدود" else "Unlimited"
            if (fallbackDaysLeft <= 0) return if (isPersian) "منقضی شده" else "Expired"
            return if (isPersian) toPersianDigits("$fallbackDaysLeft روز") else "$fallbackDaysLeft days"
        }
        val diffMs = normalized - System.currentTimeMillis()
        if (diffMs <= 0L) return if (isPersian) "منقضی شده" else "Expired"
        val totalHours = diffMs / 3_600_000L
        val days = totalHours / 24L
        val hours = totalHours % 24L
        if (days >= 3650L) return if (isPersian) "نامحدود" else "Unlimited"
        return if (isPersian) {
            when {
                days > 0L && hours > 0L -> toPersianDigits("$days روز و $hours ساعت")
                days > 0L -> toPersianDigits("$days روز")
                hours > 0L -> toPersianDigits("$hours ساعت")
                else -> "کمتر از ۱ ساعت"
            }
        } else {
            when {
                days > 0L && hours > 0L -> "${days}d ${hours}h left"
                days > 0L -> "$days days left"
                hours > 0L -> "${hours}h left"
                else -> "< 1h left"
            }
        }
    }

    fun formatBytes(bytes: Long, isPersian: Boolean): String {
        val safe = bytes.coerceAtLeast(0L)
        val raw = when {
            safe >= 1_099_511_627_776L -> String.format(Locale.US, "%.2f TB", safe / 1_099_511_627_776.0)
            safe >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", safe / 1_073_741_824.0)
            safe >= 1_048_576L -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
            safe >= 1_024L -> String.format(Locale.US, "%.0f KB", safe / 1_024.0)
            else -> "$safe B"
        }
        return if (isPersian) "\u2066${toPersianDigits(raw)}\u2069" else raw
    }

    fun formatQuotaRatio(
        usedBytes: Long,
        totalGB: Double,
        isUnlimited: Boolean,
        isPersian: Boolean
    ): String {
        val usedText = formatBytes(usedBytes, isPersian)
        if (isUnlimited || totalGB <= 0.0) {
            return if (isPersian) "$usedText از نامحدود" else "$usedText / Unlimited"
        }
        val totalFmt = if (totalGB % 1.0 == 0.0) {
            totalGB.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", totalGB)
        }
        val totalDisplay = if (isPersian) {
            "\u2066${toPersianDigits("$totalFmt GB")}\u2069"
        } else {
            "$totalFmt GB"
        }
        return if (isPersian) "$usedText از $totalDisplay" else "$usedText / $totalDisplay"
    }

    /**
     * Compact ratio designed for narrow two-column summary cards (e.g. "۴۲.۸ / ۱۰۰ GB" or "۱۸۰ MB / ۱۰۰ GB")
     * so the value never overflows its card bounds at any screen width or system font scale.
     */
    fun formatCompactQuota(
        usedBytes: Long,
        totalGB: Double,
        isUnlimited: Boolean,
        isPersian: Boolean
    ): String {
        val safe = usedBytes.coerceAtLeast(0L)
        if (isUnlimited || totalGB <= 0.0) {
            val usedRaw = when {
                safe >= 1_099_511_627_776L -> String.format(Locale.US, "%.1f TB", safe / 1_099_511_627_776.0)
                safe >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", safe / 1_073_741_824.0)
                safe >= 1_048_576L -> String.format(Locale.US, "%.0f MB", safe / 1_048_576.0)
                safe >= 1_024L -> String.format(Locale.US, "%.0f KB", safe / 1_024.0)
                else -> "0 MB"
            }
            val combined = "$usedRaw / ∞"
            return if (isPersian) "\u2066${toPersianDigits(combined)}\u2069" else combined
        }

        val totalFmt = if (totalGB % 1.0 == 0.0) {
            totalGB.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", totalGB)
        }
        val compactRaw = when {
            safe == 0L -> "0 / $totalFmt GB"
            safe >= 1_099_511_627_776L -> String.format(Locale.US, "%.1f TB / %s GB", safe / 1_099_511_627_776.0, totalFmt)
            safe >= 1_073_741_824L -> String.format(Locale.US, "%.1f / %s GB", safe / 1_073_741_824.0, totalFmt)
            safe >= 1_048_576L -> String.format(Locale.US, "%.0f MB / %s GB", safe / 1_048_576.0, totalFmt)
            else -> String.format(Locale.US, "%.0f KB / %s GB", safe / 1_024.0, totalFmt)
        }
        return if (isPersian) "\u2066${toPersianDigits(compactRaw)}\u2069" else compactRaw
    }

    fun formatDeviceRatio(onlineCount: Int, maxDevices: Int, isPersian: Boolean): String {
        return if (maxDevices > 0) {
            if (isPersian) {
                "${toPersianDigits(onlineCount.toString())} از ${toPersianDigits(maxDevices.toString())}"
            } else {
                "$onlineCount / $maxDevices"
            }
        } else {
            if (isPersian) toPersianDigits(onlineCount.toString()) else onlineCount.toString()
        }
    }
}

data class GloryPendingBatch(
    val batchId: String,
    val txBytes: Long,
    val rxBytes: Long
) {
    val totalBytes: Long get() = txBytes + rxBytes
}

/**
 * Multi-process MMKV traffic meter shared between :daemon (NotificationManager.kt / Xray proxy outbound)
 * and the main UI process (GloryDashboardActivity).
 *
 * - Primary source: exact Xray `proxy` outbound speed reported by :daemon (automatically excludes
 *   bypassed Iranian `direct` traffic!).
 * - Fallback source: Android `TrafficStats.getUidTxBytes/RxBytes` sampled in UI only if :daemon
 *   hasn't reported speed in the last 8 seconds.
 * - Crash-safe & idempotent: pending unsynced bytes + active `batchId` are persisted in MMKV so
 *   retrying after network hiccups never double-counts on the Cloudflare panel.
 */
object GloryTrafficTracker {

    private const val MMKV_ID = "glory_traffic_meter"
    private const val KEY_PENDING_TX = "pending_tx_bytes"
    private const val KEY_PENDING_RX = "pending_rx_bytes"
    private const val KEY_SESSION_TX = "session_tx_bytes"
    private const val KEY_SESSION_RX = "session_rx_bytes"
    private const val KEY_ACTIVE_BATCH_ID = "active_batch_id"
    private const val KEY_LAST_DAEMON_TICK_MS = "last_daemon_tick_ms"

    private val lock = Any()
    private var lastUidTx = -1L
    private var lastUidRx = -1L

    private fun store(): MMKV? {
        return try {
            MMKV.mmkvWithID(MMKV_ID, MMKV.MULTI_PROCESS_MODE)
        } catch (_: Throwable) {
            null
        }
    }

    fun onSessionStarted(uid: Int) {
        synchronized(lock) {
            val mmkv = store()
            mmkv?.encode(KEY_SESSION_TX, 0L)
            mmkv?.encode(KEY_SESSION_RX, 0L)
            mmkv?.encode(KEY_LAST_DAEMON_TICK_MS, 0L)
            lastUidTx = safeUidTx(uid)
            lastUidRx = safeUidRx(uid)
        }
    }

    fun onSessionStopped() {
        synchronized(lock) {
            lastUidTx = -1L
            lastUidRx = -1L
            store()?.encode(KEY_LAST_DAEMON_TICK_MS, 0L)
        }
    }

    /**
     * Hook invoked directly from :daemon's NotificationManager.kt whenever Xray Core reports
     * `proxy` outbound upload/download speed (bytes/sec).
     */
    @JvmStatic
    fun recordDaemonProxySpeed(upBytesPerSec: Long, downBytesPerSec: Long) {
        synchronized(lock) {
            val mmkv = store() ?: return
            val now = System.currentTimeMillis()
            val prevTick = mmkv.decodeLong(KEY_LAST_DAEMON_TICK_MS, 0L)
            mmkv.encode(KEY_LAST_DAEMON_TICK_MS, now)

            val elapsedSec = if (prevTick in 1L until now) {
                ((now - prevTick) / 1000.0).coerceIn(0.25, 10.0)
            } else {
                1.0
            }

            val txDelta = if (upBytesPerSec > 0L) (upBytesPerSec * elapsedSec).roundToLong() else 0L
            val rxDelta = if (downBytesPerSec > 0L) (downBytesPerSec * elapsedSec).roundToLong() else 0L
            if (txDelta <= 0L && rxDelta <= 0L) return

            mmkv.encode(KEY_PENDING_TX, mmkv.decodeLong(KEY_PENDING_TX, 0L) + txDelta)
            mmkv.encode(KEY_PENDING_RX, mmkv.decodeLong(KEY_PENDING_RX, 0L) + rxDelta)
            mmkv.encode(KEY_SESSION_TX, mmkv.decodeLong(KEY_SESSION_TX, 0L) + txDelta)
            mmkv.encode(KEY_SESSION_RX, mmkv.decodeLong(KEY_SESSION_RX, 0L) + rxDelta)
        }
    }

    /**
     * Fallback UID TrafficStats sampler invoked periodically in UI while connected.
     * Skips automatically whenever :daemon is actively reporting exact Xray proxy stats.
     */
    fun sampleUidFallbackIfNeeded(uid: Int, isConnected: Boolean) {
        if (!isConnected) return
        synchronized(lock) {
            val mmkv = store() ?: return
            val curTx = safeUidTx(uid)
            val curRx = safeUidRx(uid)
            val now = System.currentTimeMillis()
            val lastDaemon = mmkv.decodeLong(KEY_LAST_DAEMON_TICK_MS, 0L)

            if (now - lastDaemon <= 8_000L && lastDaemon > 0L) {
                // Daemon proxy accounting is healthy -> just keep UID baseline current, do not double-count
                lastUidTx = curTx
                lastUidRx = curRx
                return
            }

            if (lastUidTx < 0L || lastUidRx < 0L || curTx < lastUidTx || curRx < lastUidRx) {
                lastUidTx = curTx
                lastUidRx = curRx
                return
            }

            val txDelta = (curTx - lastUidTx).coerceAtLeast(0L)
            val rxDelta = (curRx - lastUidRx).coerceAtLeast(0L)
            lastUidTx = curTx
            lastUidRx = curRx

            if (txDelta > 0L || rxDelta > 0L) {
                mmkv.encode(KEY_PENDING_TX, mmkv.decodeLong(KEY_PENDING_TX, 0L) + txDelta)
                mmkv.encode(KEY_PENDING_RX, mmkv.decodeLong(KEY_PENDING_RX, 0L) + rxDelta)
                mmkv.encode(KEY_SESSION_TX, mmkv.decodeLong(KEY_SESSION_TX, 0L) + txDelta)
                mmkv.encode(KEY_SESSION_RX, mmkv.decodeLong(KEY_SESSION_RX, 0L) + rxDelta)
            }
        }
    }

    fun getPendingBytes(): Long {
        val mmkv = store() ?: return 0L
        return (mmkv.decodeLong(KEY_PENDING_TX, 0L) + mmkv.decodeLong(KEY_PENDING_RX, 0L)).coerceAtLeast(0L)
    }

    fun getSessionBytes(): Long {
        val mmkv = store() ?: return 0L
        return (mmkv.decodeLong(KEY_SESSION_TX, 0L) + mmkv.decodeLong(KEY_SESSION_RX, 0L)).coerceAtLeast(0L)
    }

    fun snapshotPendingBatch(): GloryPendingBatch? {
        synchronized(lock) {
            val mmkv = store() ?: return null
            val tx = mmkv.decodeLong(KEY_PENDING_TX, 0L).coerceAtLeast(0L)
            val rx = mmkv.decodeLong(KEY_PENDING_RX, 0L).coerceAtLeast(0L)
            if (tx + rx <= 0L) return null
            var batchId = mmkv.decodeString(KEY_ACTIVE_BATCH_ID, "").orEmpty()
            if (batchId.isBlank()) {
                batchId = UUID.randomUUID().toString()
                mmkv.encode(KEY_ACTIVE_BATCH_ID, batchId)
            }
            return GloryPendingBatch(batchId = batchId, txBytes = tx, rxBytes = rx)
        }
    }

    fun commitSyncedBatch(syncedBatchId: String, syncedTx: Long, syncedRx: Long) {
        synchronized(lock) {
            val mmkv = store() ?: return
            val curTx = mmkv.decodeLong(KEY_PENDING_TX, 0L)
            val curRx = mmkv.decodeLong(KEY_PENDING_RX, 0L)
            mmkv.encode(KEY_PENDING_TX, (curTx - syncedTx).coerceAtLeast(0L))
            mmkv.encode(KEY_PENDING_RX, (curRx - syncedRx).coerceAtLeast(0L))
            if (mmkv.decodeString(KEY_ACTIVE_BATCH_ID, "") == syncedBatchId) {
                mmkv.encode(KEY_ACTIVE_BATCH_ID, "")
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            lastUidTx = -1L
            lastUidRx = -1L
            store()?.clearAll()
        }
    }

    private fun safeUidTx(uid: Int): Long {
        return try {
            val v = TrafficStats.getUidTxBytes(uid)
            if (v == TrafficStats.UNSUPPORTED.toLong() || v < 0L) 0L else v
        } catch (_: Throwable) {
            0L
        }
    }

    private fun safeUidRx(uid: Int): Long {
        return try {
            val v = TrafficStats.getUidRxBytes(uid)
            if (v == TrafficStats.UNSUPPORTED.toLong() || v < 0L) 0L else v
        } catch (_: Throwable) {
            0L
        }
    }
}
