package com.example.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Exact Gregorian-to-Jalali (Shamsi) calendar & Persian digit formatter.
 * Always renders Iranian subscription expiry timestamps in Asia/Tehran time.
 */
object GloryJalaliCalendar {

    private val TEHRAN_TZ: TimeZone = TimeZone.getTimeZone("Asia/Tehran")

    private val PERSIAN_MONTHS = arrayOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    )

    private val PERSIAN_DIGITS = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')

    data class JalaliDate(
        val year: Int,
        val month: Int,
        val day: Int,
        val hour: Int,
        val minute: Int
    )

    fun normalizeEpochMillis(raw: Long?): Long? {
        if (raw == null || raw <= 0L) return null
        // Support both Unix seconds (10 digits) and milliseconds (13 digits)
        return if (raw < 10_000_000_000L) raw * 1000L else raw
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

    fun gregorianToJalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + (33 * (days / 12053))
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
        return Triple(jy, jm, jd)
    }

    fun fromEpochMillis(epochMillis: Long): JalaliDate {
        val cal = Calendar.getInstance(TEHRAN_TZ).apply {
            timeInMillis = epochMillis
        }
        val (jy, jm, jd) = gregorianToJalali(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
        return JalaliDate(
            year = jy,
            month = jm,
            day = jd,
            hour = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE)
        )
    }

    /**
     * Exact expiry date string:
     * - Persian: "۱۵ خرداد ۱۴۰۵ (۱۴۰۵/۰۳/۱۵)" or with time "۱۵ خرداد ۱۴۰۵ • ۲۳:۵۹"
     * - English: "2026/06/05 • 23:59"
     */
    fun formatExpireDate(
        expireAtRaw: Long?,
        daysLeft: Int,
        isPersian: Boolean,
        unlimitedLabel: String
    ): String {
        val normalized = normalizeEpochMillis(expireAtRaw)
            ?: if (daysLeft in 1..998) System.currentTimeMillis() + daysLeft * 86_400_000L else null
        if (normalized == null || daysLeft >= 999) return unlimitedLabel

        return try {
            if (isPersian) {
                val j = fromEpochMillis(normalized)
                val monthName = PERSIAN_MONTHS.getOrElse(j.month - 1) { "${j.month}" }
                val numeric = String.format(Locale.US, "%04d/%02d/%02d", j.year, j.month, j.day)
                toPersianDigits("${j.day} $monthName ${j.year} ($numeric)")
            } else {
                val fmt = SimpleDateFormat("yyyy/MM/dd • HH:mm", Locale.US).apply {
                    timeZone = TEHRAN_TZ
                }
                fmt.format(Date(normalized))
            }
        } catch (_: Throwable) {
            unlimitedLabel
        }
    }

    /**
     * Compact exact date for dashboard strip: "۱۵ خرداد ۱۴۰۵" or "2026/06/05".
     */
    fun formatExpireDateShort(
        expireAtRaw: Long?,
        daysLeft: Int,
        isPersian: Boolean,
        unlimitedLabel: String
    ): String {
        val normalized = normalizeEpochMillis(expireAtRaw)
            ?: if (daysLeft in 1..998) System.currentTimeMillis() + daysLeft * 86_400_000L else null
        if (normalized == null || daysLeft >= 999) return unlimitedLabel

        return try {
            if (isPersian) {
                val j = fromEpochMillis(normalized)
                val monthName = PERSIAN_MONTHS.getOrElse(j.month - 1) { "${j.month}" }
                toPersianDigits("${j.day} $monthName ${j.year}")
            } else {
                val fmt = SimpleDateFormat("yyyy/MM/dd", Locale.US).apply {
                    timeZone = TEHRAN_TZ
                }
                fmt.format(Date(normalized))
            }
        } catch (_: Throwable) {
            unlimitedLabel
        }
    }

    fun formatRemainingDuration(
        expireAtRaw: Long?,
        daysLeft: Int,
        isPersian: Boolean,
        unlimitedLabel: String
    ): String {
        val normalized = normalizeEpochMillis(expireAtRaw)
        if ((normalized == null && daysLeft <= 0) || daysLeft >= 999) return unlimitedLabel
        val diffMs = if (normalized != null) (normalized - System.currentTimeMillis()).coerceAtLeast(0L) else daysLeft * 86_400_000L
        val totalHours = diffMs / 3_600_000L
        val d = totalHours / 24L
        val h = totalHours % 24L
        return if (isPersian) {
            when {
                d > 0 && h > 0 -> toPersianDigits("$d روز و $h ساعت")
                d > 0 -> toPersianDigits("$d روز")
                h > 0 -> toPersianDigits("$h ساعت")
                else -> "کمتر از ۱ ساعت"
            }
        } else {
            when {
                d > 0 && h > 0 -> "${d}d ${h}h"
                d > 0 -> "${d} days"
                h > 0 -> "${h}h"
                else -> "< 1h"
            }
        }
    }

    fun formatBytes(bytes: Long, isPersian: Boolean): String {
        val safe = bytes.coerceAtLeast(0L)
        val raw = when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
        return if (isPersian) "\u2066${toPersianDigits(raw)}\u2069" else raw
    }

    fun formatQuotaRatio(
        usedBytes: Long,
        totalGB: Double,
        isUnlimited: Boolean,
        isPersian: Boolean,
        unlimitedLabel: String
    ): String {
        val usedText = formatBytes(usedBytes, isPersian)
        if (isUnlimited || totalGB <= 0.0) {
            return if (isPersian) "$usedText از $unlimitedLabel" else "$usedText / $unlimitedLabel"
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
