using System.Collections.Concurrent;
using System.Globalization;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Media;
using Color = System.Windows.Media.Color;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Parses ISO-2 country codes from VPN server remarks (Regional Indicator flag emojis,
/// explicit ISO codes, English or Persian country/city names) and renders crisp, multi-color
/// WPF vector DrawingImages so Windows never falls back to monochrome Unicode flag letters.
/// </summary>
public static class CountryFlagHelper
{
    private static readonly ConcurrentDictionary<string, DrawingImage> FlagCache =
        new(StringComparer.OrdinalIgnoreCase);

    private static readonly Regex IsoTokenRegex = new(
        @"(?:^|[\s\[\(\|\-_/#•·])([A-Z]{2})(?:$|[\s\]\)\|\-_/#•·0-9])",
        RegexOptions.Compiled
    );

    private static readonly HashSet<string> ValidIsoCodes = new(StringComparer.OrdinalIgnoreCase)
    {
        "DE", "FI", "NL", "US", "GB", "UK", "FR", "SE", "CH", "TR",
        "SG", "CA", "JP", "AE", "PL", "IT", "ES", "AT", "NO", "DK",
        "CZ", "LT", "RO", "UA", "IN", "HK", "KR", "AU", "BR", "IE",
        "RU", "IR", "BE", "PT", "HU", "BG", "GR", "LV", "EE", "LU"
    };

    private static readonly (string Keyword, string Iso)[] KeywordMap =
    [
        // Germany
        ("germany", "DE"), ("frankfurt", "DE"), ("falkenstein", "DE"), ("nuremberg", "DE"), ("berlin", "DE"), ("munich", "DE"), ("آلمان", "DE"), ("المان", "DE"), ("فرانکفورت", "DE"),
        // Finland
        ("finland", "FI"), ("helsinki", "FI"), ("فنلاند", "FI"), ("هلسینکی", "FI"),
        // Netherlands
        ("netherlands", "NL"), ("holland", "NL"), ("amsterdam", "NL"), ("هلند", "NL"), ("آمستردام", "NL"),
        // United States
        ("united states", "US"), ("america", "US"), ("usa", "US"), ("new york", "US"), ("dallas", "US"), ("los angeles", "US"), ("ashburn", "US"), ("miami", "US"), ("chicago", "US"), ("آمریکا", "US"), ("امریکا", "US"),
        // United Kingdom
        ("united kingdom", "GB"), ("england", "GB"), ("britain", "GB"), ("london", "GB"), ("انگلیس", "GB"), ("لندن", "GB"), ("بریتانیا", "GB"),
        // France
        ("france", "FR"), ("paris", "FR"), ("strasbourg", "FR"), ("فرانسه", "FR"), ("پاریس", "FR"),
        // Sweden
        ("sweden", "SE"), ("stockholm", "SE"), ("سوئد", "SE"), ("استکهلم", "SE"),
        // Switzerland
        ("switzerland", "CH"), ("zurich", "CH"), ("سوئیس", "CH"), ("زوریخ", "CH"),
        // Turkey
        ("turkey", "TR"), ("turkiye", "TR"), ("istanbul", "TR"), ("ترکیه", "TR"), ("استانبول", "TR"),
        // Singapore
        ("singapore", "SG"), ("سنگاپور", "SG"),
        // Canada
        ("canada", "CA"), ("toronto", "CA"), ("montreal", "CA"), ("کانادا", "CA"),
        // Japan
        ("japan", "JP"), ("tokyo", "JP"), ("ژاپن", "JP"), ("توکیو", "JP"),
        // UAE
        ("emirates", "AE"), ("dubai", "AE"), ("uae", "AE"), ("امارات", "AE"), ("دبی", "AE"),
        // Poland
        ("poland", "PL"), ("warsaw", "PL"), ("لهستان", "PL"),
        // Italy
        ("italy", "IT"), ("milan", "IT"), ("rome", "IT"), ("ایتالیا", "IT"), ("میلان", "IT"),
        // Spain
        ("spain", "ES"), ("madrid", "ES"), ("اسپانیا", "ES"),
        // Austria
        ("austria", "AT"), ("vienna", "AT"), ("اتریش", "AT"), ("وین", "AT"),
        // Norway
        ("norway", "NO"), ("oslo", "NO"), ("نروژ", "NO"),
        // Denmark
        ("denmark", "DK"), ("copenhagen", "DK"), ("دانمارک", "DK"),
        // Czechia
        ("czech", "CZ"), ("prague", "CZ"), ("چک", "CZ"),
        // Lithuania
        ("lithuania", "LT"), ("vilnius", "LT"), ("لیتوانی", "LT"),
        // Romania
        ("romania", "RO"), ("bucharest", "RO"), ("رومانی", "RO"),
        // Ukraine
        ("ukraine", "UA"), ("kyiv", "UA"), ("اوکراین", "UA"),
        // India
        ("india", "IN"), ("mumbai", "IN"), ("هند", "IN"),
        // Hong Kong
        ("hong kong", "HK"), ("هنگ کنگ", "HK"),
        // South Korea
        ("korea", "KR"), ("seoul", "KR"), ("کره", "KR"),
        // Australia
        ("australia", "AU"), ("sydney", "AU"), ("استرالیا", "AU"),
        // Brazil
        ("brazil", "BR"), ("sao paulo", "BR"), ("برزیل", "BR"),
        // Ireland
        ("ireland", "IE"), ("dublin", "IE"), ("ایرلند", "IE"),
        // Russia
        ("russia", "RU"), ("moscow", "RU"), ("روسیه", "RU"),
        // Iran
        ("iran", "IR"), ("tehran", "IR"), ("ایران", "IR"), ("تهران", "IR"),
        // Belgium
        ("belgium", "BE"), ("brussels", "BE"), ("بلژیک", "BE"),
        // Portugal
        ("portugal", "PT"), ("lisbon", "PT"), ("پرتغال", "PT"),
        // Hungary
        ("hungary", "HU"), ("budapest", "HU"), ("مجارستان", "HU"),
        // Bulgaria
        ("bulgaria", "BG"), ("sofia", "BG"), ("بلغارستان", "BG"),
        // Greece
        ("greece", "GR"), ("athens", "GR"), ("یونان", "GR"),
        // Latvia / Estonia / Luxembourg
        ("latvia", "LV"), ("لتونی", "LV"),
        ("estonia", "EE"), ("استونی", "EE"),
        ("luxembourg", "LU"), ("لوکزامبورگ", "LU")
    ];

    public static string DetectCountryCode(string? remark)
    {
        if (string.IsNullOrWhiteSpace(remark)) return "GL";

        // 1. Detect Unicode Regional Indicator flag emoji pair (e.g., 🇩🇪 -> DE)
        var enumerator = StringInfo.GetTextElementEnumerator(remark);
        var prevRi = -1;
        for (var i = 0; i < remark.Length; i++)
        {
            if (char.IsHighSurrogate(remark[i]) && i + 1 < remark.Length && char.IsLowSurrogate(remark[i + 1]))
            {
                var cp = char.ConvertToUtf32(remark[i], remark[i + 1]);
                if (cp is >= 0x1F1E6 and <= 0x1F1FF)
                {
                    var letter = cp - 0x1F1E6;
                    if (prevRi >= 0)
                    {
                        var iso = new string([(char)('A' + prevRi), (char)('A' + letter)]);
                        return iso == "UK" ? "GB" : iso;
                    }
                    prevRi = letter;
                    i++;
                    continue;
                }
                i++;
            }
            prevRi = -1;
        }
        _ = enumerator;

        // 2. Check English & Persian country/city keywords
        var lower = remark.ToLowerInvariant();
        foreach (var (kw, iso) in KeywordMap)
        {
            if (lower.Contains(kw, StringComparison.Ordinal))
            {
                return iso;
            }
        }

        // 3. Check standalone uppercase ISO-2 tokens (e.g. "DE-1", "[NL]", "| FI")
        foreach (Match m in IsoTokenRegex.Matches(remark))
        {
            var token = m.Groups[1].Value;
            if (ValidIsoCodes.Contains(token))
            {
                return token == "UK" ? "GB" : token;
            }
        }

        return "GL";
    }

    /// <summary>
    /// Removes leading Unicode Regional Indicator flag emojis from server names so the
    /// monochrome Windows emoji letters don't duplicate next to our crisp vector flag badge.
    /// </summary>
    public static string StripLeadingFlagEmoji(string? remark)
    {
        if (string.IsNullOrWhiteSpace(remark)) return "Server";
        var sb = new System.Text.StringBuilder(remark.Length);
        for (var i = 0; i < remark.Length; i++)
        {
            if (char.IsHighSurrogate(remark[i]) && i + 1 < remark.Length && char.IsLowSurrogate(remark[i + 1]))
            {
                var cp = char.ConvertToUtf32(remark[i], remark[i + 1]);
                if (cp is >= 0x1F1E6 and <= 0x1F1FF)
                {
                    i++;
                    continue;
                }
            }
            sb.Append(remark[i]);
        }
        var cleaned = sb.ToString().Trim();
        return string.IsNullOrWhiteSpace(cleaned) ? remark.Trim() : cleaned;
    }

    public static DrawingImage GetFlagImage(string? isoCode)
    {
        var code = string.IsNullOrWhiteSpace(isoCode) ? "GL" : isoCode.Trim().ToUpperInvariant();
        if (code == "UK") code = "GB";
        return FlagCache.GetOrAdd(code, BuildFlagDrawingImage);
    }

    private static DrawingImage BuildFlagDrawingImage(string code)
    {
        const double w = 36.0;
        const double h = 24.0;
        var group = new DrawingGroup
        {
            ClipGeometry = new RectangleGeometry(new Rect(0, 0, w, h), 4.5, 4.5)
        };

        switch (code)
        {
            case "DE":
                AddHorizontalStripes(group, w, h, "#111827", "#DD0000", "#FFCE00");
                break;
            case "NL":
                AddHorizontalStripes(group, w, h, "#AE1C28", "#FFFFFF", "#21468B");
                break;
            case "FR":
                AddVerticalStripes(group, w, h, "#002395", "#FFFFFF", "#ED2939");
                break;
            case "IT":
                AddVerticalStripes(group, w, h, "#009246", "#FFFFFF", "#CE2B37");
                break;
            case "IE":
                AddVerticalStripes(group, w, h, "#169B62", "#FFFFFF", "#FF883E");
                break;
            case "BE":
                AddVerticalStripes(group, w, h, "#111827", "#FDDA24", "#EF3340");
                break;
            case "RO":
                AddVerticalStripes(group, w, h, "#002B7F", "#FCD116", "#CE1126");
                break;
            case "AT":
                AddHorizontalStripes(group, w, h, "#ED2939", "#FFFFFF", "#ED2939");
                break;
            case "PL":
                AddHorizontalStripes(group, w, h, "#FFFFFF", "#DC143C");
                break;
            case "UA":
                AddHorizontalStripes(group, w, h, "#005BBB", "#FFD500");
                break;
            case "RU":
                AddHorizontalStripes(group, w, h, "#FFFFFF", "#0039A6", "#D52B1E");
                break;
            case "HU":
                AddHorizontalStripes(group, w, h, "#CD2A3E", "#FFFFFF", "#436F4D");
                break;
            case "BG":
                AddHorizontalStripes(group, w, h, "#FFFFFF", "#00966E", "#D62612");
                break;
            case "LT":
                AddHorizontalStripes(group, w, h, "#FDB913", "#006A44", "#C1272D");
                break;
            case "EE":
                AddHorizontalStripes(group, w, h, "#0072CE", "#111827", "#FFFFFF");
                break;
            case "LV":
                AddRect(group, 0, 0, w, h, "#9E3039");
                AddRect(group, 0, h * 0.4, w, h * 0.2, "#FFFFFF");
                break;
            case "LU":
                AddHorizontalStripes(group, w, h, "#EA141D", "#FFFFFF", "#00A1DE");
                break;
            case "ES":
                AddRect(group, 0, 0, w, h * 0.25, "#AA151B");
                AddRect(group, 0, h * 0.25, w, h * 0.5, "#F1BF00");
                AddRect(group, 0, h * 0.75, w, h * 0.25, "#AA151B");
                break;
            case "IR":
                AddHorizontalStripes(group, w, h, "#239F40", "#FFFFFF", "#DA0000");
                AddCircle(group, w * 0.5, h * 0.5, 2.3, "#DA0000");
                break;
            case "IN":
                AddHorizontalStripes(group, w, h, "#FF9933", "#FFFFFF", "#138808");
                AddCircle(group, w * 0.5, h * 0.5, 2.5, "#000080");
                break;
            case "FI":
                AddNordicCross(group, w, h, "#FFFFFF", "#003580");
                break;
            case "SE":
                AddNordicCross(group, w, h, "#006AA7", "#FECC02");
                break;
            case "DK":
                AddNordicCross(group, w, h, "#C60C30", "#FFFFFF");
                break;
            case "NO":
                AddRect(group, 0, 0, w, h, "#BA0C2F");
                AddRect(group, w * 0.27, 0, 6.2, h, "#FFFFFF");
                AddRect(group, 0, h * 0.5 - 3.1, w, 6.2, "#FFFFFF");
                AddRect(group, w * 0.27 + 1.4, 0, 3.4, h, "#00205B");
                AddRect(group, 0, h * 0.5 - 1.7, w, 3.4, "#00205B");
                break;
            case "CH":
                AddRect(group, 0, 0, w, h, "#D52B1E");
                AddRect(group, w * 0.5 - 2.3, h * 0.2, 4.6, h * 0.6, "#FFFFFF");
                AddRect(group, w * 0.5 - 7.2, h * 0.5 - 2.3, 14.4, 4.6, "#FFFFFF");
                break;
            case "JP":
                AddRect(group, 0, 0, w, h, "#FFFFFF");
                AddCircle(group, w * 0.5, h * 0.5, 6.2, "#BC002D");
                break;
            case "TR":
                AddRect(group, 0, 0, w, h, "#E30A17");
                AddCircle(group, w * 0.39, h * 0.5, 5.8, "#FFFFFF");
                AddCircle(group, w * 0.43, h * 0.5, 4.7, "#E30A17");
                AddCircle(group, w * 0.59, h * 0.5, 2.2, "#FFFFFF");
                break;
            case "CA":
                AddRect(group, 0, 0, w * 0.26, h, "#D80621");
                AddRect(group, w * 0.26, 0, w * 0.48, h, "#FFFFFF");
                AddRect(group, w * 0.74, 0, w * 0.26, h, "#D80621");
                AddCircle(group, w * 0.5, h * 0.5, 4.2, "#D80621");
                break;
            case "US":
                for (var s = 0; s < 7; s++)
                {
                    AddRect(group, 0, s * (h / 7.0), w, (h / 7.0) + 0.2, s % 2 == 0 ? "#B22234" : "#FFFFFF");
                }
                AddRect(group, 0, 0, w * 0.44, h * 0.56, "#3C3B6E");
                AddCircle(group, w * 0.12, h * 0.18, 1.3, "#FFFFFF");
                AddCircle(group, w * 0.22, h * 0.18, 1.3, "#FFFFFF");
                AddCircle(group, w * 0.32, h * 0.18, 1.3, "#FFFFFF");
                AddCircle(group, w * 0.17, h * 0.36, 1.3, "#FFFFFF");
                AddCircle(group, w * 0.27, h * 0.36, 1.3, "#FFFFFF");
                break;
            case "GB":
                AddRect(group, 0, 0, w, h, "#012169");
                AddLine(group, 0, 0, w, h, "#FFFFFF", 4.2);
                AddLine(group, w, 0, 0, h, "#FFFFFF", 4.2);
                AddLine(group, 0, 0, w, h, "#C8102E", 1.9);
                AddLine(group, w, 0, 0, h, "#C8102E", 1.9);
                AddRect(group, w * 0.5 - 3.6, 0, 7.2, h, "#FFFFFF");
                AddRect(group, 0, h * 0.5 - 3.6, w, 7.2, "#FFFFFF");
                AddRect(group, w * 0.5 - 2.1, 0, 4.2, h, "#C8102E");
                AddRect(group, 0, h * 0.5 - 2.1, w, 4.2, "#C8102E");
                break;
            case "SG":
                AddHorizontalStripes(group, w, h, "#EF3340", "#FFFFFF");
                AddCircle(group, w * 0.26, h * 0.26, 3.7, "#FFFFFF");
                AddCircle(group, w * 0.30, h * 0.26, 3.0, "#EF3340");
                break;
            case "AE":
                AddRect(group, w * 0.26, 0, w * 0.74, h / 3.0, "#00732F");
                AddRect(group, w * 0.26, h / 3.0, w * 0.74, h / 3.0, "#FFFFFF");
                AddRect(group, w * 0.26, (h / 3.0) * 2.0, w * 0.74, h / 3.0, "#111827");
                AddRect(group, 0, 0, w * 0.26, h, "#FF0000");
                break;
            case "CZ":
                AddHorizontalStripes(group, w, h, "#FFFFFF", "#D7141A");
                AddTriangle(group, new Point(0, 0), new Point(w * 0.48, h * 0.5), new Point(0, h), "#11457E");
                break;
            case "HK":
                AddRect(group, 0, 0, w, h, "#DE2910");
                AddCircle(group, w * 0.5, h * 0.5, 4.6, "#FFFFFF");
                AddCircle(group, w * 0.5, h * 0.5, 1.5, "#DE2910");
                break;
            case "KR":
                AddRect(group, 0, 0, w, h, "#FFFFFF");
                AddCircle(group, w * 0.5, h * 0.5, 5.6, "#CD2E3A");
                AddRect(group, w * 0.5 - 5.6, h * 0.5, 11.2, 5.6, "#0047A0");
                break;
            case "AU":
                AddRect(group, 0, 0, w, h, "#00008B");
                AddRect(group, 0, 0, w * 0.48, h * 0.52, "#012169");
                AddRect(group, w * 0.21, 0, 3.2, h * 0.52, "#FFFFFF");
                AddRect(group, 0, h * 0.22, w * 0.48, 3.2, "#FFFFFF");
                AddRect(group, w * 0.225, 0, 1.6, h * 0.52, "#C8102E");
                AddRect(group, 0, h * 0.24, w * 0.48, 1.6, "#C8102E");
                AddCircle(group, w * 0.74, h * 0.32, 1.6, "#FFFFFF");
                AddCircle(group, w * 0.80, h * 0.60, 1.8, "#FFFFFF");
                AddCircle(group, w * 0.65, h * 0.70, 1.5, "#FFFFFF");
                break;
            case "BR":
                AddRect(group, 0, 0, w, h, "#009C3B");
                AddDiamond(group, w * 0.5, h * 0.5, w * 0.36, h * 0.36, "#FFDF00");
                AddCircle(group, w * 0.5, h * 0.5, 4.6, "#002776");
                break;
            case "PT":
                AddRect(group, 0, 0, w * 0.4, h, "#006600");
                AddRect(group, w * 0.4, 0, w * 0.6, h, "#FF0000");
                AddCircle(group, w * 0.4, h * 0.5, 4.4, "#FFCC00");
                break;
            case "GR":
                for (var s = 0; s < 5; s++)
                {
                    AddRect(group, 0, s * (h / 5.0), w, (h / 5.0) + 0.2, s % 2 == 0 ? "#0D5EAF" : "#FFFFFF");
                }
                AddRect(group, 0, 0, w * 0.42, h * 0.58, "#0D5EAF");
                AddRect(group, w * 0.18, 0, 2.8, h * 0.58, "#FFFFFF");
                AddRect(group, 0, h * 0.24, w * 0.42, 2.8, "#FFFFFF");
                break;
            default:
                // Clean cyan/indigo global node badge fallback
                AddRect(group, 0, 0, w, h, "#0F2942");
                AddCircleOutline(group, w * 0.5, h * 0.5, 7.2, "#38BDF8", 1.5);
                AddLine(group, w * 0.5 - 7.2, h * 0.5, w * 0.5 + 7.2, h * 0.5, "#38BDF8", 1.2);
                AddLine(group, w * 0.5, h * 0.5 - 7.2, w * 0.5, h * 0.5 + 7.2, "#38BDF8", 1.2);
                break;
        }

        // Crisp inner glass frame border
        var borderPen = new Pen(new SolidColorBrush(Color.FromArgb(64, 255, 255, 255)), 1.0);
        group.Children.Add(new GeometryDrawing(null, borderPen, new RectangleGeometry(new Rect(0.5, 0.5, w - 1, h - 1), 4.2, 4.2)));

        var image = new DrawingImage(group);
        image.Freeze();
        return image;
    }

    private static SolidColorBrush Brush(string hex)
    {
        var b = (SolidColorBrush)new BrushConverter().ConvertFromString(hex)!;
        b.Freeze();
        return b;
    }

    private static void AddRect(DrawingGroup g, double x, double y, double w, double h, string hex) =>
        g.Children.Add(new GeometryDrawing(Brush(hex), null, new RectangleGeometry(new Rect(x, y, w, h))));

    private static void AddHorizontalStripes(DrawingGroup g, double w, double h, params string[] colors)
    {
        var sh = h / colors.Length;
        for (var i = 0; i < colors.Length; i++)
        {
            AddRect(g, 0, i * sh, w, sh + 0.25, colors[i]);
        }
    }

    private static void AddVerticalStripes(DrawingGroup g, double w, double h, params string[] colors)
    {
        var sw = w / colors.Length;
        for (var i = 0; i < colors.Length; i++)
        {
            AddRect(g, i * sw, 0, sw + 0.25, h, colors[i]);
        }
    }

    private static void AddNordicCross(DrawingGroup g, double w, double h, string bg, string cross)
    {
        AddRect(g, 0, 0, w, h, bg);
        AddRect(g, w * 0.30, 0, 4.8, h, cross);
        AddRect(g, 0, h * 0.5 - 2.4, w, 4.8, cross);
    }

    private static void AddCircle(DrawingGroup g, double cx, double cy, double r, string hex) =>
        g.Children.Add(new GeometryDrawing(Brush(hex), null, new EllipseGeometry(new Point(cx, cy), r, r)));

    private static void AddCircleOutline(DrawingGroup g, double cx, double cy, double r, string hex, double thickness)
    {
        var pen = new Pen(Brush(hex), thickness);
        pen.Freeze();
        g.Children.Add(new GeometryDrawing(null, pen, new EllipseGeometry(new Point(cx, cy), r, r)));
    }

    private static void AddLine(DrawingGroup g, double x1, double y1, double x2, double y2, string hex, double thickness)
    {
        var pen = new Pen(Brush(hex), thickness);
        pen.Freeze();
        g.Children.Add(new GeometryDrawing(null, pen, new LineGeometry(new Point(x1, y1), new Point(x2, y2))));
    }

    private static void AddTriangle(DrawingGroup g, Point p1, Point p2, Point p3, string hex)
    {
        var geom = new StreamGeometry();
        using (var ctx = geom.Open())
        {
            ctx.BeginFigure(p1, true, true);
            ctx.LineTo(p2, true, false);
            ctx.LineTo(p3, true, false);
        }
        geom.Freeze();
        g.Children.Add(new GeometryDrawing(Brush(hex), null, geom));
    }

    private static void AddDiamond(DrawingGroup g, double cx, double cy, double rx, double ry, string hex)
    {
        var geom = new StreamGeometry();
        using (var ctx = geom.Open())
        {
            ctx.BeginFigure(new Point(cx, cy - ry), true, true);
            ctx.LineTo(new Point(cx + rx, cy), true, false);
            ctx.LineTo(new Point(cx, cy + ry), true, false);
            ctx.LineTo(new Point(cx - rx, cy), true, false);
        }
        geom.Freeze();
        g.Children.Add(new GeometryDrawing(Brush(hex), null, geom));
    }
}
