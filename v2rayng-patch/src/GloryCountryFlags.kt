package com.v2ray.ang.glory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Parses ISO-2 country codes from VPN server remarks (emoji flags, ISO tokens,
 * English & Persian country/city names) and renders crisp vector country flags
 * via Compose Canvas so server rows display a clean, consistent flag on the LEFT.
 */
object GloryCountryFlagParser {

    private val isoTokenRegex = Regex("""(?:^|[\s\[\(\|\-_/#•·])([A-Z]{2})(?:$|[\s\]\)\|\-_/#•·0-9])""")

    private val validIsoCodes = setOf(
        "DE", "FI", "NL", "US", "GB", "UK", "FR", "SE", "CH", "TR",
        "SG", "CA", "JP", "AE", "PL", "IT", "ES", "AT", "NO", "DK",
        "CZ", "LT", "RO", "UA", "IN", "HK", "KR", "AU", "BR", "IE",
        "RU", "IR", "BE", "PT", "HU", "BG", "GR", "LV", "EE", "LU"
    )

    private val keywordMap: List<Pair<String, String>> = listOf(
        "germany" to "DE", "frankfurt" to "DE", "falkenstein" to "DE", "nuremberg" to "DE", "berlin" to "DE", "munich" to "DE", "آلمان" to "DE", "المان" to "DE", "فرانکفورت" to "DE",
        "finland" to "FI", "helsinki" to "FI", "فنلاند" to "FI", "هلسینکی" to "FI",
        "netherlands" to "NL", "holland" to "NL", "amsterdam" to "NL", "هلند" to "NL", "آمستردام" to "NL",
        "united states" to "US", "america" to "US", "usa" to "US", "new york" to "US", "dallas" to "US", "los angeles" to "US", "ashburn" to "US", "miami" to "US", "chicago" to "US", "آمریکا" to "US", "امریکا" to "US",
        "united kingdom" to "GB", "england" to "GB", "britain" to "GB", "london" to "GB", "انگلیس" to "GB", "لندن" to "GB", "بریتانیا" to "GB",
        "france" to "FR", "paris" to "FR", "strasbourg" to "FR", "فرانسه" to "FR", "پاریس" to "FR",
        "sweden" to "SE", "stockholm" to "SE", "سوئد" to "SE", "استکهلم" to "SE",
        "switzerland" to "CH", "zurich" to "CH", "سوئیس" to "CH", "زوریخ" to "CH",
        "turkey" to "TR", "turkiye" to "TR", "istanbul" to "TR", "ترکیه" to "TR", "استانبول" to "TR",
        "singapore" to "SG", "سنگاپور" to "SG",
        "canada" to "CA", "toronto" to "CA", "montreal" to "CA", "کانادا" to "CA",
        "japan" to "JP", "tokyo" to "JP", "ژاپن" to "JP", "توکیو" to "JP",
        "emirates" to "AE", "dubai" to "AE", "uae" to "AE", "امارات" to "AE", "دبی" to "AE",
        "poland" to "PL", "warsaw" to "PL", "لهستان" to "PL",
        "italy" to "IT", "milan" to "IT", "rome" to "IT", "ایتالیا" to "IT", "میلان" to "IT",
        "spain" to "ES", "madrid" to "ES", "اسپانیا" to "ES",
        "austria" to "AT", "vienna" to "AT", "اتریش" to "AT", "وین" to "AT",
        "norway" to "NO", "oslo" to "NO", "نروژ" to "NO",
        "denmark" to "DK", "copenhagen" to "DK", "دانمارک" to "DK",
        "czech" to "CZ", "prague" to "CZ", "چک" to "CZ",
        "lithuania" to "LT", "vilnius" to "LT", "لیتوانی" to "LT",
        "romania" to "RO", "bucharest" to "RO", "رومانی" to "RO",
        "ukraine" to "UA", "kyiv" to "UA", "اوکراین" to "UA",
        "india" to "IN", "mumbai" to "IN", "هند" to "IN",
        "hong kong" to "HK", "هنگ کنگ" to "HK",
        "korea" to "KR", "seoul" to "KR", "کره" to "KR",
        "australia" to "AU", "sydney" to "AU", "استرالیا" to "AU",
        "brazil" to "BR", "sao paulo" to "BR", "برزیل" to "BR",
        "ireland" to "IE", "dublin" to "IE", "ایرلند" to "IE",
        "russia" to "RU", "moscow" to "RU", "روسیه" to "RU",
        "iran" to "IR", "tehran" to "IR", "ایران" to "IR", "تهران" to "IR",
        "belgium" to "BE", "brussels" to "BE", "بلژیک" to "BE",
        "portugal" to "PT", "lisbon" to "PT", "پرتغال" to "PT",
        "hungary" to "HU", "budapest" to "HU", "مجارستان" to "HU",
        "bulgaria" to "BG", "sofia" to "BG", "بلغارستان" to "BG",
        "greece" to "GR", "athens" to "GR", "یونان" to "GR",
        "latvia" to "LV", "لتونی" to "LV",
        "estonia" to "EE", "استونی" to "EE",
        "luxembourg" to "LU", "لوکزامبورگ" to "LU"
    )

    fun detectCountryCode(remark: String?): String {
        if (remark.isNullOrBlank()) return "GL"

        // 1. Detect Unicode Regional Indicator flag emoji pair
        var prevRi = -1
        var i = 0
        while (i < remark.length) {
            val cp = Character.codePointAt(remark, i)
            val charCount = Character.charCount(cp)
            if (cp in 0x1F1E6..0x1F1FF) {
                val letter = cp - 0x1F1E6
                if (prevRi >= 0) {
                    val iso = "${('A' + prevRi)}${('A' + letter)}"
                    return if (iso == "UK") "GB" else iso
                }
                prevRi = letter
            } else {
                prevRi = -1
            }
            i += charCount
        }

        // 2. Match English & Persian country/city keywords
        val lower = remark.lowercase()
        for ((kw, iso) in keywordMap) {
            if (lower.contains(kw)) return iso
        }

        // 3. Match standalone uppercase ISO-2 codes
        for (match in isoTokenRegex.findAll(remark)) {
            val token = match.groupValues[1]
            if (token in validIsoCodes) {
                return if (token == "UK") "GB" else token
            }
        }

        return "GL"
    }

    fun stripFlagEmoji(remark: String?): String {
        if (remark.isNullOrBlank()) return "Server"
        val sb = StringBuilder(remark.length)
        var i = 0
        while (i < remark.length) {
            val cp = Character.codePointAt(remark, i)
            val charCount = Character.charCount(cp)
            if (cp !in 0x1F1E6..0x1F1FF) {
                sb.append(remark, i, i + charCount)
            }
            i += charCount
        }
        val cleaned = sb.toString().trim()
        return cleaned.ifEmpty { remark.trim() }
    }
}

@Composable
fun GloryCountryFlagBadge(
    remark: String,
    modifier: Modifier = Modifier.size(width = 36.dp, height = 24.dp)
) {
    val iso = remember(remark) { GloryCountryFlagParser.detectCountryCode(remark) }
    val shape = RoundedCornerShape(6.dp)
    Canvas(
        modifier = modifier
            .clip(shape)
            .border(0.75.dp, Color.White.copy(alpha = 0.22f), shape)
    ) {
        drawFlag(iso)
    }
}

private fun DrawScope.drawFlag(iso: String) {
    val w = size.width
    val h = size.height
    when (iso) {
        "DE" -> hStripes(Color(0xFF111827), Color(0xFFDD0000), Color(0xFFFFCE00))
        "NL" -> hStripes(Color(0xFFAE1C28), Color.White, Color(0xFF21468B))
        "FR" -> vStripes(Color(0xFF002395), Color.White, Color(0xFFED2939))
        "IT" -> vStripes(Color(0xFF009246), Color.White, Color(0xFFCE2B37))
        "IE" -> vStripes(Color(0xFF169B62), Color.White, Color(0xFFFF883E))
        "BE" -> vStripes(Color(0xFF111827), Color(0xFFFDDA24), Color(0xFFEF3340))
        "RO" -> vStripes(Color(0xFF002B7F), Color(0xFFFCD116), Color(0xFFCE1126))
        "AT" -> hStripes(Color(0xFFED2939), Color.White, Color(0xFFED2939))
        "PL" -> hStripes(Color.White, Color(0xFFDC143C))
        "UA" -> hStripes(Color(0xFF005BBB), Color(0xFFFFD500))
        "RU" -> hStripes(Color.White, Color(0xFF0039A6), Color(0xFFD52B1E))
        "HU" -> hStripes(Color(0xFFCD2A3E), Color.White, Color(0xFF436F4D))
        "BG" -> hStripes(Color.White, Color(0xFF00966E), Color(0xFFD62612))
        "LT" -> hStripes(Color(0xFFFDB913), Color(0xFF006A44), Color(0xFFC1272D))
        "EE" -> hStripes(Color(0xFF0072CE), Color(0xFF111827), Color.White)
        "LU" -> hStripes(Color(0xFFEA141D), Color.White, Color(0xFF00A1DE))
        "LV" -> {
            drawRect(Color(0xFF9E3039))
            drawRect(Color.White, Offset(0f, h * 0.4f), Size(w, h * 0.2f))
        }
        "ES" -> {
            drawRect(Color(0xFFAA151B), Offset(0f, 0f), Size(w, h * 0.25f))
            drawRect(Color(0xFFF1BF00), Offset(0f, h * 0.25f), Size(w, h * 0.5f))
            drawRect(Color(0xFFAA151B), Offset(0f, h * 0.75f), Size(w, h * 0.25f))
        }
        "IR" -> {
            hStripes(Color(0xFF239F40), Color.White, Color(0xFFDA0000))
            drawCircle(Color(0xFFDA0000), radius = h * 0.10f, center = Offset(w * 0.5f, h * 0.5f))
        }
        "IN" -> {
            hStripes(Color(0xFFFF9933), Color.White, Color(0xFF138808))
            drawCircle(Color(0xFF000080), radius = h * 0.11f, center = Offset(w * 0.5f, h * 0.5f))
        }
        "FI" -> nordicCross(Color.White, Color(0xFF003580))
        "SE" -> nordicCross(Color(0xFF006AA7), Color(0xFFFECC02))
        "DK" -> nordicCross(Color(0xFFC60C30), Color.White)
        "NO" -> {
            drawRect(Color(0xFFBA0C2F))
            drawRect(Color.White, Offset(w * 0.27f, 0f), Size(w * 0.18f, h))
            drawRect(Color.White, Offset(0f, h * 0.36f), Size(w, h * 0.28f))
            drawRect(Color(0xFF00205B), Offset(w * 0.31f, 0f), Size(w * 0.10f, h))
            drawRect(Color(0xFF00205B), Offset(0f, h * 0.42f), Size(w, h * 0.16f))
        }
        "CH" -> {
            drawRect(Color(0xFFD52B1E))
            drawRect(Color.White, Offset(w * 0.43f, h * 0.2f), Size(w * 0.14f, h * 0.6f))
            drawRect(Color.White, Offset(w * 0.30f, h * 0.40f), Size(w * 0.40f, h * 0.20f))
        }
        "JP" -> {
            drawRect(Color.White)
            drawCircle(Color(0xFFBC002D), radius = h * 0.27f, center = Offset(w * 0.5f, h * 0.5f))
        }
        "TR" -> {
            drawRect(Color(0xFFE30A17))
            drawCircle(Color.White, radius = h * 0.25f, center = Offset(w * 0.39f, h * 0.5f))
            drawCircle(Color(0xFFE30A17), radius = h * 0.20f, center = Offset(w * 0.43f, h * 0.5f))
            drawCircle(Color.White, radius = h * 0.09f, center = Offset(w * 0.60f, h * 0.5f))
        }
        "CA" -> {
            drawRect(Color(0xFFD80621), Offset(0f, 0f), Size(w * 0.26f, h))
            drawRect(Color.White, Offset(w * 0.26f, 0f), Size(w * 0.48f, h))
            drawRect(Color(0xFFD80621), Offset(w * 0.74f, 0f), Size(w * 0.26f, h))
            drawCircle(Color(0xFFD80621), radius = h * 0.18f, center = Offset(w * 0.5f, h * 0.5f))
        }
        "US" -> {
            val sh = h / 7f
            for (s in 0 until 7) {
                drawRect(if (s % 2 == 0) Color(0xFFB22234) else Color.White, Offset(0f, s * sh), Size(w, sh + 0.5f))
            }
            drawRect(Color(0xFF3C3B6E), Offset(0f, 0f), Size(w * 0.45f, h * 0.56f))
            val r = h * 0.045f
            for (cx in listOf(0.12f, 0.23f, 0.34f)) {
                drawCircle(Color.White, r, Offset(w * cx, h * 0.18f))
            }
            for (cx in listOf(0.17f, 0.28f)) {
                drawCircle(Color.White, r, Offset(w * cx, h * 0.37f))
            }
        }
        "GB" -> {
            drawRect(Color(0xFF012169))
            drawLine(Color.White, Offset(0f, 0f), Offset(w, h), strokeWidth = h * 0.18f)
            drawLine(Color.White, Offset(w, 0f), Offset(0f, h), strokeWidth = h * 0.18f)
            drawLine(Color(0xFFC8102E), Offset(0f, 0f), Offset(w, h), strokeWidth = h * 0.08f)
            drawLine(Color(0xFFC8102E), Offset(w, 0f), Offset(0f, h), strokeWidth = h * 0.08f)
            drawRect(Color.White, Offset(w * 0.40f, 0f), Size(w * 0.20f, h))
            drawRect(Color.White, Offset(0f, h * 0.35f), Size(w, h * 0.30f))
            drawRect(Color(0xFFC8102E), Offset(w * 0.44f, 0f), Size(w * 0.12f, h))
            drawRect(Color(0xFFC8102E), Offset(0f, h * 0.41f), Size(w, h * 0.18f))
        }
        "SG" -> {
            hStripes(Color(0xFFEF3340), Color.White)
            drawCircle(Color.White, h * 0.16f, Offset(w * 0.26f, h * 0.26f))
            drawCircle(Color(0xFFEF3340), h * 0.13f, Offset(w * 0.30f, h * 0.26f))
        }
        "AE" -> {
            drawRect(Color(0xFF00732F), Offset(w * 0.26f, 0f), Size(w * 0.74f, h / 3f))
            drawRect(Color.White, Offset(w * 0.26f, h / 3f), Size(w * 0.74f, h / 3f))
            drawRect(Color(0xFF111827), Offset(w * 0.26f, h * 2f / 3f), Size(w * 0.74f, h / 3f))
            drawRect(Color(0xFFFF0000), Offset(0f, 0f), Size(w * 0.26f, h))
        }
        "CZ" -> {
            hStripes(Color.White, Color(0xFFD7141A))
            val tri = Path().apply {
                moveTo(0f, 0f); lineTo(w * 0.48f, h * 0.5f); lineTo(0f, h); close()
            }
            drawPath(tri, Color(0xFF11457E))
        }
        "HK" -> {
            drawRect(Color(0xFFDE2910))
            drawCircle(Color.White, h * 0.20f, Offset(w * 0.5f, h * 0.5f))
            drawCircle(Color(0xFFDE2910), h * 0.06f, Offset(w * 0.5f, h * 0.5f))
        }
        "KR" -> {
            drawRect(Color.White)
            drawCircle(Color(0xFFCD2E3A), h * 0.24f, Offset(w * 0.5f, h * 0.5f))
            drawRect(Color(0xFF0047A0), Offset(w * 0.5f - h * 0.24f, h * 0.5f), Size(h * 0.48f, h * 0.24f))
        }
        "AU" -> {
            drawRect(Color(0xFF00008B))
            drawRect(Color(0xFF012169), Offset(0f, 0f), Size(w * 0.48f, h * 0.52f))
            drawRect(Color.White, Offset(w * 0.20f, 0f), Size(w * 0.09f, h * 0.52f))
            drawRect(Color.White, Offset(0f, h * 0.20f), Size(w * 0.48f, h * 0.13f))
            drawRect(Color(0xFFC8102E), Offset(w * 0.22f, 0f), Size(w * 0.05f, h * 0.52f))
            drawRect(Color(0xFFC8102E), Offset(0f, h * 0.23f), Size(w * 0.48f, h * 0.07f))
            drawCircle(Color.White, h * 0.06f, Offset(w * 0.74f, h * 0.32f))
            drawCircle(Color.White, h * 0.07f, Offset(w * 0.80f, h * 0.62f))
            drawCircle(Color.White, h * 0.055f, Offset(w * 0.65f, h * 0.72f))
        }
        "BR" -> {
            drawRect(Color(0xFF009C3B))
            val diamond = Path().apply {
                moveTo(w * 0.5f, h * 0.14f)
                lineTo(w * 0.86f, h * 0.5f)
                lineTo(w * 0.5f, h * 0.86f)
                lineTo(w * 0.14f, h * 0.5f)
                close()
            }
            drawPath(diamond, Color(0xFFFFDF00))
            drawCircle(Color(0xFF002776), h * 0.19f, Offset(w * 0.5f, h * 0.5f))
        }
        "PT" -> {
            drawRect(Color(0xFF006600), Offset(0f, 0f), Size(w * 0.4f, h))
            drawRect(Color(0xFFFF0000), Offset(w * 0.4f, 0f), Size(w * 0.6f, h))
            drawCircle(Color(0xFFFFCC00), h * 0.18f, Offset(w * 0.4f, h * 0.5f))
        }
        "GR" -> {
            val sh = h / 5f
            for (s in 0 until 5) {
                drawRect(if (s % 2 == 0) Color(0xFF0D5EAF) else Color.White, Offset(0f, s * sh), Size(w, sh + 0.5f))
            }
            drawRect(Color(0xFF0D5EAF), Offset(0f, 0f), Size(w * 0.42f, h * 0.58f))
            drawRect(Color.White, Offset(w * 0.17f, 0f), Size(w * 0.08f, h * 0.58f))
            drawRect(Color.White, Offset(0f, h * 0.24f), Size(w * 0.42f, h * 0.11f))
        }
        else -> {
            drawRect(Color(0xFF0F2942))
            val r = h * 0.30f
            val c = Offset(w * 0.5f, h * 0.5f)
            drawCircle(Color(0xFF38BDF8), radius = r, center = c, style = Stroke(width = 1.6f))
            drawLine(Color(0xFF38BDF8), Offset(c.x - r, c.y), Offset(c.x + r, c.y), strokeWidth = 1.3f)
            drawLine(Color(0xFF38BDF8), Offset(c.x, c.y - r), Offset(c.x, c.y + r), strokeWidth = 1.3f)
        }
    }
}

private fun DrawScope.hStripes(c1: Color, c2: Color) {
    val sh = size.height / 2f
    drawRect(c1, Offset(0f, 0f), Size(size.width, sh + 0.5f))
    drawRect(c2, Offset(0f, sh), Size(size.width, sh + 0.5f))
}

private fun DrawScope.hStripes(c1: Color, c2: Color, c3: Color) {
    val sh = size.height / 3f
    drawRect(c1, Offset(0f, 0f), Size(size.width, sh + 0.5f))
    drawRect(c2, Offset(0f, sh), Size(size.width, sh + 0.5f))
    drawRect(c3, Offset(0f, sh * 2f), Size(size.width, sh + 0.5f))
}

private fun DrawScope.vStripes(c1: Color, c2: Color, c3: Color) {
    val sw = size.width / 3f
    drawRect(c1, Offset(0f, 0f), Size(sw + 0.5f, size.height))
    drawRect(c2, Offset(sw, 0f), Size(sw + 0.5f, size.height))
    drawRect(c3, Offset(sw * 2f, 0f), Size(sw + 0.5f, size.height))
}

private fun DrawScope.nordicCross(bg: Color, cross: Color) {
    val w = size.width
    val h = size.height
    drawRect(bg)
    drawRect(cross, Offset(w * 0.29f, 0f), Size(w * 0.14f, h))
    drawRect(cross, Offset(0f, h * 0.40f), Size(w, h * 0.20f))
}
