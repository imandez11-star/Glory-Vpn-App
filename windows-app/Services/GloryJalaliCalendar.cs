using System.Globalization;
using System.Text;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Accurate Gregorian -> Jalali (Shamsi) date formatter locked to Asia/Tehran (UTC+03:30),
/// plus Persian digits, byte sizes, and speed formatting.
/// </summary>
public static class GloryJalaliCalendar
{
    private static readonly string[] PersianMonths =
    [
        "فروردین", "اردیبهشت", "خرداد",
        "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر",
        "دی", "بهمن", "اسفند"
    ];

    private static readonly char[] PersianDigits = ['۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'];

    private static readonly TimeZoneInfo TehranTz = ResolveTehranTimeZone();

    private static TimeZoneInfo ResolveTehranTimeZone()
    {
        try { return TimeZoneInfo.FindSystemTimeZoneById("Iran Standard Time"); } catch { }
        try { return TimeZoneInfo.FindSystemTimeZoneById("Asia/Tehran"); } catch { }
        return TimeZoneInfo.CreateCustomTimeZone("Iran Standard Time", TimeSpan.FromMinutes(210), "Iran Standard Time", "Iran Standard Time");
    }

    public static long NormalizeEpochMillis(long raw)
    {
        if (raw <= 0) return 0;
        return raw <= 9_999_999_999L ? raw * 1000L : raw;
    }

    public static string ToPersianDigits(string input)
    {
        var sb = new StringBuilder(input.Length);
        foreach (var ch in input)
        {
            sb.Append(ch is >= '0' and <= '9' ? PersianDigits[ch - '0'] : ch);
        }
        return sb.ToString();
    }

    public static (int Year, int Month, int Day) FromEpochMillis(long rawEpoch)
    {
        var ms = NormalizeEpochMillis(rawEpoch);
        var utc = DateTimeOffset.FromUnixTimeMilliseconds(ms).UtcDateTime;
        var tehran = TimeZoneInfo.ConvertTimeFromUtc(utc, TehranTz);
        var pc = new PersianCalendar();
        return (pc.GetYear(tehran), pc.GetMonth(tehran), pc.GetDayOfMonth(tehran));
    }

    public static string FormatExpireDate(long rawEpoch, bool isPersian)
    {
        var ms = NormalizeEpochMillis(rawEpoch);
        if (ms <= 0) return isPersian ? "نامحدود" : "Unlimited";

        if (isPersian)
        {
            var (y, m, d) = FromEpochMillis(ms);
            var monthName = PersianMonths[Math.Clamp(m - 1, 0, 11)];
            return ToPersianDigits($"{d} {monthName} {y}");
        }

        var utc = DateTimeOffset.FromUnixTimeMilliseconds(ms).UtcDateTime;
        var tehran = TimeZoneInfo.ConvertTimeFromUtc(utc, TehranTz);
        return tehran.ToString("MMM dd, yyyy", CultureInfo.InvariantCulture);
    }

    public static string FormatRemainingDuration(long rawEpoch, int fallbackDaysLeft, bool isPersian)
    {
        var ms = NormalizeEpochMillis(rawEpoch);
        if (ms <= 0)
        {
            if (fallbackDaysLeft >= 999) return isPersian ? "نامحدود" : "Unlimited";
            if (fallbackDaysLeft <= 0) return isPersian ? "منقضی شده" : "Expired";
            return isPersian ? ToPersianDigits($"{fallbackDaysLeft} روز") : $"{fallbackDaysLeft} days";
        }

        var diffMs = ms - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (diffMs <= 0) return isPersian ? "منقضی شده" : "Expired";

        var totalHours = diffMs / 3_600_000L;
        var days = totalHours / 24L;
        var hours = totalHours % 24L;
        if (days >= 3650) return isPersian ? "نامحدود" : "Unlimited";

        if (isPersian)
        {
            if (days > 0 && hours > 0) return ToPersianDigits($"{days} روز و {hours} ساعت");
            if (days > 0) return ToPersianDigits($"{days} روز");
            if (hours > 0) return ToPersianDigits($"{hours} ساعت");
            return "کمتر از ۱ ساعت";
        }

        if (days > 0 && hours > 0) return $"{days}d {hours}h left";
        if (days > 0) return $"{days} days left";
        if (hours > 0) return $"{hours}h left";
        return "< 1h left";
    }

    public static string FormatBytes(long bytes, bool isPersian)
    {
        var safe = Math.Max(0L, bytes);
        string raw = safe switch
        {
            >= 1_099_511_627_776L => string.Format(CultureInfo.InvariantCulture, "{0:F2} TB", safe / 1_099_511_627_776.0),
            >= 1_073_741_824L => string.Format(CultureInfo.InvariantCulture, "{0:F2} GB", safe / 1_073_741_824.0),
            >= 1_048_576L => string.Format(CultureInfo.InvariantCulture, "{0:F1} MB", safe / 1_048_576.0),
            >= 1_024L => string.Format(CultureInfo.InvariantCulture, "{0:F0} KB", safe / 1_024.0),
            _ => $"{safe} B"
        };
        return isPersian ? $"\u2066{ToPersianDigits(raw)}\u2069" : raw;
    }

    public static string FormatQuotaRatio(long usedBytes, long totalBytes, bool isUnlimited, bool isPersian)
    {
        var used = FormatBytes(usedBytes, isPersian);
        if (isUnlimited)
        {
            return isPersian ? $"{used} از نامحدود" : $"{used} / Unlimited";
        }
        var total = FormatBytes(totalBytes, isPersian);
        return isPersian ? $"{used} از {total}" : $"{used} / {total}";
    }

    public static string FormatSpeed(long bytesPerSec, bool isPersian)
    {
        var safe = Math.Max(0L, bytesPerSec);
        string raw = safe switch
        {
            >= 1_099_511_627_776L => string.Format(CultureInfo.InvariantCulture, "{0:F2} TB/s", safe / 1_099_511_627_776.0),
            >= 1_073_741_824L => string.Format(CultureInfo.InvariantCulture, "{0:F2} GB/s", safe / 1_073_741_824.0),
            >= 1_048_576L => string.Format(CultureInfo.InvariantCulture, "{0:F1} MB/s", safe / 1_048_576.0),
            >= 1_024L => string.Format(CultureInfo.InvariantCulture, "{0:F0} KB/s", safe / 1_024.0),
            _ => $"{safe} B/s"
        };
        return isPersian ? $"\u2066{ToPersianDigits(raw)}\u2069" : raw;
    }

    public static string FormatElapsed(long seconds, bool isPersian)
    {
        var h = seconds / 3600;
        var m = (seconds % 3600) / 60;
        var s = seconds % 60;
        var text = string.Format(CultureInfo.InvariantCulture, "{0:D2}:{1:D2}:{2:D2}", h, m, s);
        return isPersian ? $"\u2066{ToPersianDigits(text)}\u2069" : text;
    }
}
