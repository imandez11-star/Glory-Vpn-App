package com.example

import com.example.model.ProxyProtocol
import com.example.model.ServerNode
import com.example.util.GloryJalaliCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GloryJalaliAndPinTest {

    @Test
    fun `gregorian to jalali exact known dates`() {
        // Nowruz 1404 = 2025-03-21
        assertEquals(Triple(1404, 1, 1), GloryJalaliCalendar.gregorianToJalali(2025, 3, 21))
        // Nowruz 1405 = 2026-03-21
        assertEquals(Triple(1405, 1, 1), GloryJalaliCalendar.gregorianToJalali(2026, 3, 21))
        // 2026-06-17 = 1405-03-27 (27 Khordad 1405)
        assertEquals(Triple(1405, 3, 27), GloryJalaliCalendar.gregorianToJalali(2026, 6, 17))
        // Leap year boundary: 2025-03-20 = 1403-12-30 (Esfand 30 in Jalali leap year 1403)
        assertEquals(Triple(1403, 12, 30), GloryJalaliCalendar.gregorianToJalali(2025, 3, 20))
    }

    @Test
    fun `epoch normalization handles 10-digit seconds and 13-digit millis`() {
        val sec = 1_781_654_400L
        val ms = 1_781_654_400_000L
        assertEquals(ms, GloryJalaliCalendar.normalizeEpochMillis(sec))
        assertEquals(ms, GloryJalaliCalendar.normalizeEpochMillis(ms))
        assertEquals(null, GloryJalaliCalendar.normalizeEpochMillis(0L))
    }

    @Test
    fun `persian digits and byte formatting work accurately`() {
        assertEquals("۱۴۰۵/۰۳/۲۷", GloryJalaliCalendar.toPersianDigits("1405/03/27"))
        assertTrue(GloryJalaliCalendar.formatBytes(1_073_741_824L, isPersian = true).contains("۱.۰۰ GB"))
        assertEquals("1.00 GB", GloryJalaliCalendar.formatBytes(1_073_741_824L, isPersian = false))
    }

    @Test
    fun `stable pin key stays identical across regenerated server ids`() {
        val nodeBeforeSync = ServerNode("rand-1", "Germany #1", ProxyProtocol.VLESS, "DE1.EXAMPLE.COM", 443, "REALITY", "TCP", "vless://a")
        val nodeAfterSync = ServerNode("rand-999", "Germany #1", ProxyProtocol.VLESS, "de1.example.com", 443, "REALITY", "TCP", "vless://a")
        assertEquals(nodeBeforeSync.stablePinKey, nodeAfterSync.stablePinKey)
    }
}
