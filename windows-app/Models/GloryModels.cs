using System.ComponentModel;
using System.Runtime.CompilerServices;
using System.Text.Json.Serialization;
using System.Windows.Media;
using GloryVpn.Windows.Services;

namespace GloryVpn.Windows.Models;

public enum SplitTunnelMode
{
    Off = 0,
    ProxySelected = 1,
    BypassSelected = 2
}

public enum WindowsProxyMode
{
    Tun = 0,
    SystemProxy = 1
}

public enum LogLevel
{
    Info,
    Success,
    Warn,
    Error
}

public enum SubscriptionCheckFailureKind
{
    None = 0,
    Offline = 1,
    Expired = 2,
    QuotaExceeded = 3,
    Banned = 4,
    InvalidLink = 5
}

public class PanelLinkParts
{
    public string Origin { get; set; } = string.Empty;
    public string Token { get; set; } = string.Empty;
    public string CanonicalSubUrl { get; set; } = string.Empty;
}

public class SubscriptionInfo
{
    public string Username { get; set; } = "Glory User";
    public string BrandName { get; set; } = "GLORY VPN";
    public string PanelOrigin { get; set; } = string.Empty;
    public string Token { get; set; } = string.Empty;
    public string SubUrl { get; set; } = string.Empty;
    public long ExpireAtMs { get; set; }
    public int DaysLeft { get; set; }
    public double TotalGB { get; set; }
    public long UsedBytes { get; set; }
    public int MaxDevices { get; set; }
    public string SupportUrl { get; set; } = string.Empty;
    public string RenewUrl { get; set; } = string.Empty;

    [JsonIgnore]
    public bool IsUnlimitedQuota => TotalGB <= 0.0 || TotalGB >= 9999.0;

    [JsonIgnore]
    public long TotalBytes => IsUnlimitedQuota ? 0L : (long)(TotalGB * 1_073_741_824.0);
}

public class ActiveDeviceInfo
{
    public string DeviceId { get; set; } = string.Empty;
    public string DeviceName { get; set; } = string.Empty;
    public string Platform { get; set; } = string.Empty;
    public string Ip { get; set; } = string.Empty;
    public long LastSeenMs { get; set; }

    [JsonIgnore]
    public bool IsCurrentDevice { get; set; }

    [JsonIgnore]
    public bool IsKicking { get; set; }

    [JsonIgnore]
    public string KickLabel { get; set; } = "قطع اتصال";

    [JsonIgnore]
    public string CurrentBadgeLabel { get; set; } = "این دستگاه";

    [JsonIgnore]
    public string MetaLine => string.IsNullOrWhiteSpace(Ip)
        ? Platform.ToUpperInvariant()
        : $"{Platform.ToUpperInvariant()}  •  {Ip}";

    [JsonIgnore]
    public System.Windows.Visibility KickButtonVisibility =>
        IsCurrentDevice || string.IsNullOrWhiteSpace(DeviceId)
            ? System.Windows.Visibility.Collapsed
            : System.Windows.Visibility.Visible;

    [JsonIgnore]
    public System.Windows.Visibility CurrentBadgeVisibility =>
        IsCurrentDevice
            ? System.Windows.Visibility.Visible
            : System.Windows.Visibility.Collapsed;

    [JsonIgnore]
    public bool CanKick => !IsCurrentDevice && !IsKicking && !string.IsNullOrWhiteSpace(DeviceId);
}

public class PresenceResult
{
    public bool IsOk { get; set; }
    public bool EndpointNotEnabled { get; set; }
    public bool Allowed { get; set; } = true;
    public int MaxDevices { get; set; }
    public int OnlineCount { get; set; }
    public string ClientIp { get; set; } = string.Empty;
    public string? Reason { get; set; }
    public List<ActiveDeviceInfo> ActiveDevices { get; set; } = new();
}

public class AppUpdateInfo
{
    public string Version { get; set; } = string.Empty;
    public int VersionCode { get; set; }
    public string DownloadUrl { get; set; } = string.Empty;
    public string Changelog { get; set; } = string.Empty;
    public bool Force { get; set; }
}

public class ServerAnnouncementInfo
{
    public string Id { get; set; } = string.Empty;
    public string Title { get; set; } = string.Empty;
    public string Body { get; set; } = string.Empty;
    public string ActionLabel { get; set; } = string.Empty;
    public string ActionUrl { get; set; } = string.Empty;
    public bool Notify { get; set; } = true;
}

public class ServerNode : INotifyPropertyChanged
{
    private int? _pingMs;
    private bool _isSelected;
    private bool _isPinned;
    private bool _isFastest;
    private bool _isTesting;

    public string Id { get; set; } = string.Empty;
    public string PinKey { get; set; } = string.Empty;
    public string Remark { get; set; } = string.Empty;
    public string Protocol { get; set; } = "VLESS";
    public string Host { get; set; } = string.Empty;
    public int Port { get; set; } = 443;
    public string Security { get; set; } = "TLS";
    public string Network { get; set; } = "TCP";
    public string RawUri { get; set; } = string.Empty;

    [JsonIgnore]
    public int? PingMs
    {
        get => _pingMs;
        set
        {
            if (_pingMs != value)
            {
                _pingMs = value;
                OnPropertyChanged();
                OnPropertyChanged(nameof(PingDisplay));
                OnPropertyChanged(nameof(PingColorHex));
            }
        }
    }

    [JsonIgnore]
    public bool IsSelected
    {
        get => _isSelected;
        set { if (_isSelected != value) { _isSelected = value; OnPropertyChanged(); } }
    }

    [JsonIgnore]
    public bool IsPinned
    {
        get => _isPinned;
        set
        {
            if (_isPinned != value)
            {
                _isPinned = value;
                OnPropertyChanged();
                OnPropertyChanged(nameof(PinGlyph));
            }
        }
    }

    [JsonIgnore]
    public bool IsFastest
    {
        get => _isFastest;
        set { if (_isFastest != value) { _isFastest = value; OnPropertyChanged(); } }
    }

    [JsonIgnore]
    public bool IsTesting
    {
        get => _isTesting;
        set
        {
            if (_isTesting != value)
            {
                _isTesting = value;
                OnPropertyChanged();
                OnPropertyChanged(nameof(PingDisplay));
            }
        }
    }

    [JsonIgnore]
    public string CountryCode => CountryFlagHelper.DetectCountryCode(Remark);

    [JsonIgnore]
    public string CleanDisplayName => CountryFlagHelper.StripLeadingFlagEmoji(Remark);

    [JsonIgnore]
    public DrawingImage FlagImage => CountryFlagHelper.GetFlagImage(CountryCode);

    [JsonIgnore]
    public string Subtitle => $"{Protocol} • {Network} • {Security}";

    [JsonIgnore]
    public string PinGlyph => IsPinned ? "★" : "☆";

    [JsonIgnore]
    public string PingDisplay
    {
        get
        {
            if (IsTesting) return "...";
            if (!PingMs.HasValue) return "--";
            if (PingMs.Value < 0) return "Timeout";
            return $"{PingMs.Value} ms";
        }
    }

    [JsonIgnore]
    public string PingColorHex
    {
        get
        {
            if (!PingMs.HasValue) return "#94A3B8";
            if (PingMs.Value < 0) return "#F43F5E";
            if (PingMs.Value < 180) return "#10B981";
            if (PingMs.Value < 400) return "#F59E0B";
            return "#F43F5E";
        }
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    protected void OnPropertyChanged([CallerMemberName] string? name = null) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

public class AppSplitItem : INotifyPropertyChanged
{
    private bool _isSelected;

    public string DisplayName { get; set; } = string.Empty;
    public string ProcessName { get; set; } = string.Empty;
    public string ExecutablePath { get; set; } = string.Empty;
    public string Category { get; set; } = "App";
    public bool IsRunning { get; set; }

    public bool IsSelected
    {
        get => _isSelected;
        set { if (_isSelected != value) { _isSelected = value; OnPropertyChanged(); } }
    }

    public string DetailLine => IsRunning
        ? $"{ProcessName} • Running"
        : ProcessName;

    public event PropertyChangedEventHandler? PropertyChanged;
    protected void OnPropertyChanged([CallerMemberName] string? name = null) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

public class DomainRuleItem
{
    public string Pattern { get; set; } = string.Empty;
    public bool RouteViaProxy { get; set; }
    public string ActionBadge { get; set; } = "DIRECT";
    public string BadgeColorHex => RouteViaProxy ? "#22D3EE" : "#10B981";
    public string BadgeBgHex => RouteViaProxy ? "#2222D3EE" : "#2210B981";
    public string RuleKindLabel { get; set; } = "Domain";
}

public class SplitActivityEntry
{
    public string ProcessName { get; set; } = string.Empty;
    public bool IsDirect { get; set; }
    public int HitCount { get; set; }
    public string LastSeen { get; set; } = string.Empty;

    public string ActionBadge => IsDirect ? "DIRECT" : "VPN";
    public string BadgeColorHex => IsDirect ? "#10B981" : "#22D3EE";
    public string BadgeBgHex => IsDirect ? "#2410B981" : "#2422D3EE";
    public string SummaryLine => $"{ProcessName}  •  ×{HitCount}  •  {LastSeen}";
}

public class LogEntry
{
    public string Timestamp { get; set; } = string.Empty;
    public string Tag { get; set; } = "INFO";
    public string Message { get; set; } = string.Empty;
    public LogLevel Level { get; set; } = LogLevel.Info;

    public string BadgeColorHex => Level switch
    {
        LogLevel.Success => "#10B981",
        LogLevel.Warn => "#F59E0B",
        LogLevel.Error => "#F43F5E",
        _ => "#22D3EE"
    };

    public string FormattedLine => $"[{Timestamp}] [{Tag}] {Message}";
}

public class PersistedState
{
    public bool IsPersian { get; set; } = true;
    public bool IsDark { get; set; } = true;
    public bool AutoBestServer { get; set; } = true;
    public bool BypassIran { get; set; } = true;
    public bool AdBlockEnabled { get; set; } = true;
    public WindowsProxyMode ProxyMode { get; set; } = WindowsProxyMode.Tun;
    public bool LaunchOnStartup { get; set; } = false;
    public SplitTunnelMode SplitMode { get; set; } = SplitTunnelMode.Off;
    public bool DiscordVoiceBoost { get; set; } = false;
    public List<string> SplitProcesses { get; set; } = new();
    public List<string> DirectDomains { get; set; } = new();
    public List<string> ProxyDomains { get; set; } = new();
    public List<string> PinnedServerKeys { get; set; } = new();
    public List<string> SeenAnnouncementIds { get; set; } = new();
    public string? SelectedServerId { get; set; }
    public string LastSubscriptionUrl { get; set; } = string.Empty;
    public string CachedRenewUrl { get; set; } = string.Empty;
    public string CachedSupportUrl { get; set; } = string.Empty;
    public SubscriptionInfo? Subscription { get; set; }
    public List<ServerNode> CachedServers { get; set; } = new();
    public long PendingTxBytes { get; set; }
    public long PendingRxBytes { get; set; }
    public string ActiveBatchId { get; set; } = string.Empty;
    public string DeviceId { get; set; } = string.Empty;
}
