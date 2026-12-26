using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Net.Sockets;
using System.Reflection;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Shapes;
using System.Windows.Threading;
using GloryVpn.Windows.Models;
using GloryVpn.Windows.Services;
using Microsoft.Win32;
using WinForms = System.Windows.Forms;

namespace GloryVpn.Windows;

public partial class MainWindow : Window
{
    private const int SparklineCapacity = 36;

    private readonly GloryStateStore _store;
    private readonly GloryCloudflareClient _api;
    private readonly SingBoxCoreManager _core;
    private readonly DispatcherTimer _tickTimer;
    private readonly SemaphoreSlim _vpnOpLock = new(1, 1);

    private PersistedState _state;
    private readonly List<ServerNode> _allServers = new();
    private readonly ObservableCollection<ServerNode> _servers = new();
    private readonly ObservableCollection<AppSplitItem> _filteredApps = new();
    private readonly ObservableCollection<DomainRuleItem> _domainRules = new();
    private readonly ObservableCollection<SplitActivityEntry> _splitActivity = new();
    private readonly ObservableCollection<LogEntry> _logs = new();
    private readonly Queue<long> _downHistory = new();
    private readonly Queue<long> _upHistory = new();
    private List<AppSplitItem> _allScannedApps = new();

    private WinForms.NotifyIcon? _trayIcon;
    private System.Drawing.Icon? _trayGraphic;
    private bool _isConnected;
    private bool _isConnecting;
    private bool _isTestingPings;
    private bool _isScanningApps;
    private bool _isSyncingUsage;
    private bool _isDeviceLimitBlocked;
    private bool _isExplicitExit;
    private bool _offlineSentWhileHidden;
    private bool _isSplitDomainTabActive;
    private UIElement _activePage;
    private DateTimeOffset _connectedSinceUtc;
    private long _sessionTrafficBytes;
    private long _lastUsageSyncMs;
    private long _usageBackoffUntilMs;
    private long _lastPresenceMs;
    private long _presenceBackoffUntilMs;
    private long _lastStateSaveMs;
    private int _onlineCount;
    private int _maxDevices;
    private string _clientIp = string.Empty;
    private PresenceResult? _lastPresenceResult;
    private string? _kickingDeviceId;
    private AppUpdateInfo? _pendingUpdate;
    private ServerAnnouncementInfo? _activeAnnouncement;
    private CancellationTokenSource? _updateDownloadCts;
    private CancellationTokenSource? _pingCts;
    private string? _loginRenewUrl;
    private bool _isVerifyingLogin;
    private readonly string _appVersion;
    private readonly bool _isPortable;

    public MainWindow(bool startMinimized)
    {
        InitializeComponent();
        _activePage = HomePage;

        _store = new GloryStateStore();
        _api = new GloryCloudflareClient();
        _core = new SingBoxCoreManager(_store.DataDirectory);
        _core.CleanupStaleSystemProxyOnStartup();
        _state = _store.Load();
        _state.DirectDomains ??= new List<string>();
        _state.ProxyDomains ??= new List<string>();
        _state.SplitProcesses ??= new List<string>();

        var ver = Assembly.GetExecutingAssembly().GetName().Version;
        _appVersion = ver != null ? $"v{ver.Major}.{ver.Minor}.{ver.Build}" : "v2.0.0";
        _isPortable = File.Exists(System.IO.Path.Combine(AppContext.BaseDirectory, "portable.flag"));
        var portableTag = _isPortable ? "Portable" : "Installed";
        LoginVersionText.Text = $"{_appVersion} • {portableTag} • TUN + Xray v26";
        SidebarVersionText.Text = $"Glory VPN {_appVersion} ({portableTag})";
        SettingsVersionValue.Text = $"{_appVersion} ({portableTag}) • TUN + Xray v26";

        ServersListControl.ItemsSource = _servers;
        SplitAppsListControl.ItemsSource = _filteredApps;
        DomainRulesListControl.ItemsSource = _domainRules;
        SplitActivityListControl.ItemsSource = _splitActivity;
        LogsListControl.ItemsSource = _logs;

        _core.LogReceived += (msg, lvl) => Dispatcher.BeginInvoke(() => AppendLog("CORE", msg, lvl));
        _core.CoreExited += reason => Dispatcher.BeginInvoke(() => OnCoreUnexpectedExit(reason));
        _core.SplitActivityChanged += () => Dispatcher.BeginInvoke(RefreshSplitActivityUi);

        _tickTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _tickTimer.Tick += async (_, _) =>
        {
            try { await OnSecondTickAsync(); }
            catch (Exception ex) { AppendLog("TICK", ex.Message, LogLevel.Warn); }
        };

        SystemEvents.SessionEnding += OnWindowsSessionEnding;

        App.ApplyTheme(_state.IsDark);
        ApplyLanguageStrings();
        SyncSettingsTogglesToUi();
        UpdateEngineModeUi();
        RefreshDomainRulesList();
        UpdateSplitNavBadge();
        UpdateSplitTabVisuals();
        UpdateLocalPortsUi();
        SetupSystemTray();

        AppendLog("APP", $"Glory VPN Windows {_appVersion} ({portableTag}) initialized [Isolated TUN + Xray v26, Admin={SingBoxCoreManager.IsRunningAsAdministrator()}]", LogLevel.Info);

        Loaded += async (_, _) =>
        {
            try { await BootstrapSessionAsync(); }
            catch (Exception ex) { AppendLog("BOOT", ex.Message, LogLevel.Error); }
        };
        Closing += MainWindow_Closing;

        if (startMinimized)
        {
            Hide();
        }
    }

    private void OnWindowsSessionEnding(object sender, SessionEndingEventArgs e)
    {
        SendOfflinePresenceSyncBestEffort();
        _core.StopImmediateForExit();
    }

    private void SetupSystemTray()
    {
        try
        {
            var iconPath = System.IO.Path.Combine(AppContext.BaseDirectory, "Assets", "glory_vpn.ico");
            System.Drawing.Icon trayGraphic;
            if (File.Exists(iconPath))
            {
                trayGraphic = new System.Drawing.Icon(iconPath);
            }
            else
            {
                var uri = new Uri("pack://application:,,,/Assets/glory_vpn.ico");
                using var stream = System.Windows.Application.GetResourceStream(uri)?.Stream;
                trayGraphic = stream != null ? new System.Drawing.Icon(stream) : (System.Drawing.Icon)System.Drawing.SystemIcons.Shield.Clone();
            }
            _trayGraphic = trayGraphic;

            var menu = new WinForms.ContextMenuStrip();
            menu.Items.Add("Open Glory VPN", null, (_, _) => Dispatcher.BeginInvoke(RestoreFromTray));
            menu.Items.Add("Connect / Disconnect", null, (_, _) => Dispatcher.BeginInvoke(async () =>
            {
                try { await ToggleConnectionAsync(); }
                catch (Exception ex) { AppendLog("TRAY", ex.Message, LogLevel.Error); }
            }));
            menu.Items.Add("Best Server", null, (_, _) => Dispatcher.BeginInvoke(async () =>
            {
                try { await ConnectBestServerAsync(); }
                catch (Exception ex) { AppendLog("TRAY", ex.Message, LogLevel.Error); }
            }));
            menu.Items.Add(new WinForms.ToolStripSeparator());
            menu.Items.Add("Exit Glory VPN", null, (_, _) => Dispatcher.BeginInvoke(ExitApplicationCleanly));

            _trayIcon = new WinForms.NotifyIcon
            {
                Icon = trayGraphic,
                Text = "Glory VPN - Offline",
                ContextMenuStrip = menu,
                Visible = true
            };
            _trayIcon.DoubleClick += (_, _) => Dispatcher.BeginInvoke(RestoreFromTray);
        }
        catch (Exception ex)
        {
            AppendLog("TRAY", $"Tray icon skipped: {ex.Message}", LogLevel.Warn);
        }
    }

    private void SetTrayTooltipSafe(string text)
    {
        if (_trayIcon == null) return;
        try
        {
            var sb = new StringBuilder(60);
            foreach (var ch in text)
            {
                if (char.IsSurrogate(ch)) continue;
                if (sb.Length >= 58) break;
                sb.Append(ch);
            }
            _trayIcon.Text = sb.Length > 0 ? sb.ToString() : "Glory VPN";
        }
        catch { }
    }

    private void RestoreFromTray()
    {
        Show();
        WindowState = WindowState.Normal;
        Activate();
        if (_offlineSentWhileHidden && _state.Subscription != null)
        {
            _offlineSentWhileHidden = false;
            _ = ReportPresenceAsync("online", forceShowLimitModal: false);
        }
    }

    private void HideToTrayAndReleaseIfIdle()
    {
        Hide();
        if (!_isConnected && !_isConnecting && _state.Subscription != null && !_offlineSentWhileHidden)
        {
            _offlineSentWhileHidden = true;
            _ = ReportPresenceAsync("offline", forceShowLimitModal: false);
        }
    }

    private void MainWindow_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (!_isExplicitExit)
        {
            e.Cancel = true;
            HideToTrayAndReleaseIfIdle();
            return;
        }
        CleanupBeforeExit();
    }

    private void ExitApp_Click(object sender, RoutedEventArgs e) => ExitApplicationCleanly();

    private void ExitApplicationCleanly()
    {
        _isExplicitExit = true;
        CleanupBeforeExit();
        System.Windows.Application.Current.Shutdown();
    }

    private void CleanupBeforeExit()
    {
        try
        {
            SystemEvents.SessionEnding -= OnWindowsSessionEnding;
            _updateDownloadCts?.Cancel();
            _pingCts?.Cancel();
            _tickTimer.Stop();
            _core.StopImmediateForExit();
            SendOfflinePresenceSyncBestEffort();
            _store.Save(_state);
            if (_trayIcon != null)
            {
                _trayIcon.Visible = false;
                _trayIcon.Dispose();
                _trayIcon = null;
            }
            _trayGraphic?.Dispose();
            _trayGraphic = null;
            _core.Dispose();
        }
        catch { }
    }

    // ==================== PRESENCE (ONLINE / HEARTBEAT / OFFLINE + DEVICE LIMIT) ====================

    private async Task<bool> ReportPresenceAsync(string action, bool forceShowLimitModal = true)
    {
        var sub = _state.Subscription;
        if (sub == null) return true;

        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (action == "heartbeat" && now < _presenceBackoffUntilMs) return true;
        _lastPresenceMs = now;

        var res = await _api.ReportPresenceAsync(
            panelOrigin: sub.PanelOrigin,
            token: sub.Token,
            action: action,
            deviceId: _state.DeviceId,
            deviceName: Environment.MachineName,
            appVersion: _appVersion,
            vpnConnected: _isConnected
        );

        if (res.EndpointNotEnabled)
        {
            _presenceBackoffUntilMs = now + 15L * 60_000L;
            return true;
        }

        if (!res.IsOk) return true;

        _onlineCount = res.OnlineCount;
        _maxDevices = res.MaxDevices > 0 ? res.MaxDevices : sub.MaxDevices;
        _lastPresenceResult = res;
        if (!string.IsNullOrWhiteSpace(res.ClientIp)) _clientIp = res.ClientIp;
        UpdatePresenceBadge();

        if (!res.Allowed)
        {
            _isDeviceLimitBlocked = true;
            AppendLog("LIMIT", res.Reason ?? "Concurrent device limit exceeded", LogLevel.Error);
            if (_isConnected || _isConnecting)
            {
                await DisconnectAsync(sendOfflinePresence: false);
            }
            if (forceShowLimitModal)
            {
                ShowDeviceLimitModal(res, isBlockedMode: true);
            }
            return false;
        }

        _isDeviceLimitBlocked = false;
        if (DeviceLimitModalOverlay.Visibility == Visibility.Visible && action != "kick")
        {
            DeviceLimitModalOverlay.Visibility = Visibility.Collapsed;
        }
        return true;
    }

    private void SendOfflinePresenceSyncBestEffort()
    {
        var sub = _state.Subscription;
        if (sub == null || _offlineSentWhileHidden) return;
        _offlineSentWhileHidden = true;
        try
        {
            var task = Task.Run(async () =>
            {
                using var cts = new CancellationTokenSource(2500);
                await _api.ReportPresenceAsync(
                    panelOrigin: sub.PanelOrigin,
                    token: sub.Token,
                    action: "offline",
                    deviceId: _state.DeviceId,
                    deviceName: Environment.MachineName,
                    appVersion: _appVersion,
                    vpnConnected: false,
                    ct: cts.Token
                ).ConfigureAwait(false);
            });
            task.Wait(2800);
        }
        catch { }
    }

    private void UpdatePresenceBadge()
    {
        var parts = new List<string>();
        if (_maxDevices > 0)
        {
            parts.Add(_state.IsPersian
                ? GloryJalaliCalendar.ToPersianDigits($"دستگاه‌ها: {_onlineCount} از {_maxDevices}")
                : $"Devices: {_onlineCount}/{_maxDevices}");
        }
        else if (_onlineCount > 0)
        {
            parts.Add(_state.IsPersian
                ? GloryJalaliCalendar.ToPersianDigits($"آنلاین: {_onlineCount}")
                : $"Online: {_onlineCount}");
        }
        if (!string.IsNullOrWhiteSpace(_clientIp))
        {
            parts.Add($"IP: {_clientIp}");
        }

        if (parts.Count > 0)
        {
            SidebarPresenceText.Text = string.Join("  •  ", parts);
            SidebarPresenceBadge.Visibility = Visibility.Visible;
        }
        else
        {
            SidebarPresenceBadge.Visibility = Visibility.Collapsed;
        }
    }

    private void ShowDeviceLimitModal(PresenceResult res, bool isBlockedMode)
    {
        var fa = _state.IsPersian;
        DeviceLimitTitle.Text = isBlockedMode
            ? (fa ? "⛔ محدودیت تعداد کاربر همزمان" : "⛔ Concurrent Device Limit Reached")
            : (fa ? "📱 دستگاه‌های آنلاین اشتراک" : "📱 Active Subscription Devices");
        DeviceLimitReason.Text = isBlockedMode
            ? (!string.IsNullOrWhiteSpace(res.Reason)
                ? res.Reason
                : (fa
                    ? $"حداکثر تعداد دستگاه همزمان ({res.OnlineCount}/{res.MaxDevices}) پر شده است. می‌توانید یکی از دستگاه‌های زیر را قطع کنید."
                    : $"Maximum concurrent devices ({res.OnlineCount}/{res.MaxDevices}) reached. You can disconnect another device below."))
            : (fa
                ? "می‌توانید دستگاه‌های فعال روی این اشتراک را مشاهده کرده و در صورت نیاز اتصال دستگاه دیگر را قطع کنید."
                : "View active devices on this subscription and disconnect another device if needed.");

        var decorated = res.ActiveDevices.Select(d => new ActiveDeviceInfo
        {
            DeviceId = d.DeviceId,
            DeviceName = string.IsNullOrWhiteSpace(d.DeviceName) ? "Device" : d.DeviceName,
            Platform = d.Platform,
            Ip = d.Ip,
            LastSeenMs = d.LastSeenMs,
            IsCurrentDevice = !string.IsNullOrWhiteSpace(d.DeviceId) &&
                              string.Equals(d.DeviceId, _state.DeviceId, StringComparison.OrdinalIgnoreCase),
            IsKicking = !string.IsNullOrWhiteSpace(_kickingDeviceId) &&
                        string.Equals(d.DeviceId, _kickingDeviceId, StringComparison.OrdinalIgnoreCase),
            KickLabel = string.Equals(d.DeviceId, _kickingDeviceId, StringComparison.OrdinalIgnoreCase)
                ? (fa ? "در حال قطع..." : "Kicking...")
                : (fa ? "قطع اتصال" : "Kick"),
            CurrentBadgeLabel = fa ? "این دستگاه" : "This Device"
        }).ToList();

        ActiveDevicesListControl.ItemsSource = decorated;
        DeviceLimitModalOverlay.Visibility = Visibility.Visible;
    }

    private async void OpenDevicesModal_Click(object sender, RoutedEventArgs e)
    {
        CloseMenuDrawer();
        var res = _lastPresenceResult;
        if (res != null)
        {
            ShowDeviceLimitModal(res, isBlockedMode: _isDeviceLimitBlocked);
        }
        var sub = _state.Subscription;
        if (sub == null) return;
        var fresh = await _api.ReportPresenceAsync(
            panelOrigin: sub.PanelOrigin,
            token: sub.Token,
            action: "online",
            deviceId: _state.DeviceId,
            deviceName: Environment.MachineName,
            appVersion: _appVersion,
            vpnConnected: _isConnected
        );
        if (fresh.IsOk)
        {
            _lastPresenceResult = fresh;
            _onlineCount = fresh.OnlineCount;
            _maxDevices = fresh.MaxDevices > 0 ? fresh.MaxDevices : sub.MaxDevices;
            if (!string.IsNullOrWhiteSpace(fresh.ClientIp)) _clientIp = fresh.ClientIp;
            _isDeviceLimitBlocked = !fresh.Allowed;
            UpdatePresenceBadge();
            ShowDeviceLimitModal(fresh, isBlockedMode: !fresh.Allowed);
        }
        else if (res == null)
        {
            ShowBanner(_state.IsPersian ? "دریافت لیست دستگاه‌های آنلاین ممکن نشد." : "Could not fetch active devices.", isError: true);
        }
    }

    private async void KickDevice_Click(object sender, RoutedEventArgs e)
    {
        var sub = _state.Subscription;
        var targetId = sender switch
        {
            FrameworkElement { Tag: ActiveDeviceInfo dev } => dev.DeviceId,
            FrameworkElement { Tag: string id } => id,
            _ => null
        };
        if (sub == null || string.IsNullOrWhiteSpace(targetId))
            return;

        _kickingDeviceId = targetId;
        if (_lastPresenceResult != null)
        {
            ShowDeviceLimitModal(_lastPresenceResult, isBlockedMode: _isDeviceLimitBlocked);
        }

        try
        {
            var res = await _api.ReportPresenceAsync(
                panelOrigin: sub.PanelOrigin,
                token: sub.Token,
                action: "kick",
                deviceId: _state.DeviceId,
                deviceName: Environment.MachineName,
                appVersion: _appVersion,
                vpnConnected: _isConnected,
                targetDeviceId: targetId
            );

            _kickingDeviceId = null;

            if (res.EndpointNotEnabled)
            {
                ShowBanner(_state.IsPersian
                    ? "این قابلیت هنوز در پنل فعال نشده است."
                    : "Device kick is not enabled on the panel yet.", isError: true);
                return;
            }

            if (res.IsOk)
            {
                _lastPresenceResult = res;
                _onlineCount = res.OnlineCount;
                _maxDevices = res.MaxDevices > 0 ? res.MaxDevices : sub.MaxDevices;
                _isDeviceLimitBlocked = !res.Allowed;
                UpdatePresenceBadge();

                if (res.Allowed)
                {
                    AppendLog("PRESENCE", $"Kicked device {targetId}; slot is now free.", LogLevel.Success);
                    ShowBanner(_state.IsPersian
                        ? "دستگاه انتخابی با موفقیت قطع شد؛ اکنون می‌توانید متصل شوید."
                        : "Selected device disconnected; you can connect now.", isError: false);
                    if (res.ActiveDevices.Count <= 1)
                    {
                        DeviceLimitModalOverlay.Visibility = Visibility.Collapsed;
                    }
                    else
                    {
                        ShowDeviceLimitModal(res, isBlockedMode: false);
                    }
                }
                else
                {
                    ShowDeviceLimitModal(res, isBlockedMode: true);
                }
            }
            else if (_lastPresenceResult != null)
            {
                ShowDeviceLimitModal(_lastPresenceResult, isBlockedMode: _isDeviceLimitBlocked);
            }
        }
        catch (Exception ex)
        {
            _kickingDeviceId = null;
            AppendLog("PRESENCE", $"Kick failed: {ex.Message}", LogLevel.Warn);
        }
    }

    private void CloseDeviceLimitModal_Click(object sender, RoutedEventArgs e) =>
        DeviceLimitModalOverlay.Visibility = Visibility.Collapsed;

    private async void RetryDeviceLimit_Click(object sender, RoutedEventArgs e)
    {
        DeviceLimitRetryBtn.IsEnabled = false;
        var allowed = await ReportPresenceAsync("online", forceShowLimitModal: true);
        DeviceLimitRetryBtn.IsEnabled = true;
        if (allowed)
        {
            ShowBanner(_state.IsPersian ? "اسلات دستگاه آزاد شد؛ می‌توانید وصل شوید." : "Device slot available; you can connect now.", isError: false);
        }
    }

    // ==================== IN-APP UPDATE & ONE-TIME SERVER ANNOUNCEMENTS ====================

    private async Task CheckServerMetaAsync(AppUpdateInfo? embeddedUpdate, ServerAnnouncementInfo? embeddedAnnouncement, bool userInitiated = false)
    {
        var sub = _state.Subscription;
        if (sub == null) return;

        AppUpdateInfo? update = embeddedUpdate;
        ServerAnnouncementInfo? announcement = embeddedAnnouncement;

        if (update == null || announcement == null || string.IsNullOrWhiteSpace(sub.SupportUrl) || string.IsNullOrWhiteSpace(sub.RenewUrl))
        {
            var meta = await _api.FetchAppMetaAsync(sub.PanelOrigin, sub.Token, _appVersion);
            update ??= meta.Update;
            announcement ??= meta.Announcement;
            var changedLinks = false;
            if (!string.IsNullOrWhiteSpace(meta.SupportUrl) && string.IsNullOrWhiteSpace(sub.SupportUrl))
            {
                sub.SupportUrl = meta.SupportUrl;
                changedLinks = true;
            }
            if (!string.IsNullOrWhiteSpace(meta.RenewUrl) && string.IsNullOrWhiteSpace(sub.RenewUrl))
            {
                sub.RenewUrl = meta.RenewUrl;
                changedLinks = true;
            }
            if (changedLinks)
            {
                _store.Save(_state);
                UpdateSubscriptionWidgets();
            }
        }

        if (update != null && IsNewerVersion(update.Version, _appVersion))
        {
            _pendingUpdate = update;
            ShowUpdateModal(update);
        }
        else if (userInitiated)
        {
            ShowBanner(_state.IsPersian
                ? $"شما از آخرین نسخه ({_appVersion}) استفاده می‌کنید."
                : $"You are on the latest version ({_appVersion}).", isError: false);
        }

        if (announcement != null && !_state.SeenAnnouncementIds.Contains(announcement.Id, StringComparer.Ordinal))
        {
            ShowOneTimeAnnouncement(announcement);
        }
    }

    private static bool IsNewerVersion(string remoteRaw, string localRaw)
    {
        static int[] Parse(string s) => s.Trim().TrimStart('v', 'V')
            .Split('.', StringSplitOptions.RemoveEmptyEntries)
            .Select(p => int.TryParse(new string(p.TakeWhile(char.IsDigit).ToArray()), out var n) ? n : 0)
            .ToArray();

        var r = Parse(remoteRaw);
        var l = Parse(localRaw);
        var len = Math.Max(r.Length, l.Length);
        for (var i = 0; i < len; i++)
        {
            var rv = i < r.Length ? r[i] : 0;
            var lv = i < l.Length ? l[i] : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private void ShowUpdateModal(AppUpdateInfo update)
    {
        var fa = _state.IsPersian;
        UpdateModalTitle.Text = fa ? "🚀 نسخه جدید Glory VPN آماده است!" : "🚀 New Glory VPN Update Available!";
        UpdateModalVersion.Text = fa
            ? $"نسخه جدید: {update.Version}  (فعلی: {_appVersion})"
            : $"New version: {update.Version}  (Current: {_appVersion})";
        UpdateModalChangelog.Text = string.IsNullOrWhiteSpace(update.Changelog)
            ? (fa ? "بهبود سرعت اتصال، رفع خطاها و ارتقای امنیت." : "Performance improvements, bug fixes, and security updates.")
            : update.Changelog;
        UpdateLaterBtn.Visibility = update.Force ? Visibility.Collapsed : Visibility.Visible;
        UpdateDownloadProgress.Visibility = Visibility.Collapsed;
        UpdateDownloadStatus.Visibility = Visibility.Collapsed;
        UpdateDownloadBtn.IsEnabled = true;
        UpdateModalOverlay.Visibility = Visibility.Visible;
    }

    private async void CheckUpdateNow_Click(object sender, RoutedEventArgs e)
    {
        await CheckServerMetaAsync(null, null, userInitiated: true);
    }

    private void UpdateLater_Click(object sender, RoutedEventArgs e)
    {
        _updateDownloadCts?.Cancel();
        UpdateModalOverlay.Visibility = Visibility.Collapsed;
    }

    private async void UpdateDownload_Click(object sender, RoutedEventArgs e)
    {
        if (_pendingUpdate == null) return;
        UpdateDownloadBtn.IsEnabled = false;
        UpdateDownloadProgress.Visibility = Visibility.Visible;
        UpdateDownloadStatus.Visibility = Visibility.Visible;
        UpdateDownloadProgress.Value = 0;
        UpdateDownloadStatus.Text = _state.IsPersian ? "در حال دانلود فایل آپدیت..." : "Downloading update package...";

        _updateDownloadCts?.Cancel();
        _updateDownloadCts = new CancellationTokenSource();

        try
        {
            var tempDir = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "GloryVPN-Update");
            var isZip = _pendingUpdate.DownloadUrl.EndsWith(".zip", StringComparison.OrdinalIgnoreCase);
            var fileName = isZip ? $"GloryVPN-{_pendingUpdate.Version}-Portable.zip" : $"GloryVPN-{_pendingUpdate.Version}-Setup.exe";
            var targetFile = System.IO.Path.Combine(tempDir, fileName);

            var progress = new Progress<(double Percent, long Downloaded, long Total)>(p =>
            {
                UpdateDownloadProgress.Value = p.Percent;
                var dlFmt = GloryJalaliCalendar.FormatBytes(p.Downloaded, _state.IsPersian);
                var totFmt = p.Total > 0 ? GloryJalaliCalendar.FormatBytes(p.Total, _state.IsPersian) : "...";
                UpdateDownloadStatus.Text = _state.IsPersian
                    ? $"در حال دانلود ({p.Percent:F0}%): {dlFmt} از {totFmt}"
                    : $"Downloading ({p.Percent:F0}%): {dlFmt} / {totFmt}";
            });

            await _api.DownloadFileWithProgressAsync(_pendingUpdate.DownloadUrl, targetFile, progress, _updateDownloadCts.Token);

            UpdateDownloadStatus.Text = _state.IsPersian ? "دانلود کامل شد! در حال اجرای نصب‌کننده..." : "Download complete! Launching installer...";
            AppendLog("UPDATE", $"Downloaded update to {targetFile}", LogLevel.Success);

            await DisconnectAsync(sendOfflinePresence: true);

            if (isZip)
            {
                var extractDir = System.IO.Path.Combine(tempDir, "extracted");
                if (Directory.Exists(extractDir)) Directory.Delete(extractDir, recursive: true);
                ZipFile.ExtractToDirectory(targetFile, extractDir);
                Process.Start(new ProcessStartInfo("explorer.exe", $"\"{extractDir}\"") { UseShellExecute = true });
            }
            else
            {
                Process.Start(new ProcessStartInfo(targetFile) { UseShellExecute = true });
            }

            ExitApplicationCleanly();
        }
        catch (OperationCanceledException)
        {
            UpdateDownloadBtn.IsEnabled = true;
            UpdateDownloadProgress.Visibility = Visibility.Collapsed;
            UpdateDownloadStatus.Visibility = Visibility.Collapsed;
        }
        catch (Exception ex)
        {
            UpdateDownloadBtn.IsEnabled = true;
            UpdateDownloadStatus.Text = _state.IsPersian ? $"خطا در دانلود: {ex.Message}" : $"Download failed: {ex.Message}";
            AppendLog("UPDATE", $"Update download error: {ex.Message}", LogLevel.Error);
        }
    }

    private void ShowOneTimeAnnouncement(ServerAnnouncementInfo announcement)
    {
        _activeAnnouncement = announcement;
        if (!_state.SeenAnnouncementIds.Contains(announcement.Id, StringComparer.Ordinal))
        {
            _state.SeenAnnouncementIds.Add(announcement.Id);
            if (_state.SeenAnnouncementIds.Count > 100)
                _state.SeenAnnouncementIds.RemoveRange(0, _state.SeenAnnouncementIds.Count - 100);
            _store.Save(_state);
        }

        AnnounceTitle.Text = string.IsNullOrWhiteSpace(announcement.Title)
            ? (_state.IsPersian ? "📢 اطلاعیه جدید" : "📢 Announcement")
            : announcement.Title;
        AnnounceBody.Text = announcement.Body;

        if (!string.IsNullOrWhiteSpace(announcement.ActionUrl))
        {
            AnnounceActionBtn.Content = string.IsNullOrWhiteSpace(announcement.ActionLabel)
                ? (_state.IsPersian ? "باز کردن لینک" : "Open Link")
                : announcement.ActionLabel;
            AnnounceActionBtn.Visibility = Visibility.Visible;
        }
        else
        {
            AnnounceActionBtn.Visibility = Visibility.Collapsed;
        }

        AnnouncementModalOverlay.Visibility = Visibility.Visible;

        if (announcement.Notify && _trayIcon != null)
        {
            try
            {
                _trayIcon.ShowBalloonTip(
                    6000,
                    string.IsNullOrWhiteSpace(announcement.Title) ? "Glory VPN" : announcement.Title,
                    announcement.Body,
                    WinForms.ToolTipIcon.Info
                );
            }
            catch { }
        }
    }

    private void AnnounceAction_Click(object sender, RoutedEventArgs e)
    {
        var url = _activeAnnouncement?.ActionUrl;
        if (GloryCloudflareClient.IsSafeHttpsPublicUrl(url))
        {
            try { Process.Start(new ProcessStartInfo(url!) { UseShellExecute = true }); } catch { }
        }
        AnnouncementModalOverlay.Visibility = Visibility.Collapsed;
    }

    private void AnnounceDismiss_Click(object sender, RoutedEventArgs e) =>
        AnnouncementModalOverlay.Visibility = Visibility.Collapsed;

    // ==================== PRE-ENTRY ONLINE LOGIN & CLOUDFLARE PANEL ====================

    private async Task BootstrapSessionAsync()
    {
        var savedUrl = !string.IsNullOrWhiteSpace(_state.Subscription?.SubUrl)
            ? _state.Subscription!.SubUrl
            : _state.LastSubscriptionUrl;

        if (string.IsNullOrWhiteSpace(savedUrl))
        {
            ShowLoginView();
            return;
        }

        LoginLinkBox.Text = savedUrl.Trim();
        ShowLoginView();
        await VerifyAndSignInAsync(savedUrl.Trim(), isAutoBootstrap: true);
    }

    private async void SignIn_Click(object sender, RoutedEventArgs e)
    {
        await VerifyAndSignInAsync(LoginLinkBox.Text.Trim(), isAutoBootstrap: false);
    }

    private async void LoginRetry_Click(object sender, RoutedEventArgs e)
    {
        var raw = LoginLinkBox.Text.Trim();
        if (string.IsNullOrWhiteSpace(raw))
        {
            raw = !string.IsNullOrWhiteSpace(_state.LastSubscriptionUrl)
                ? _state.LastSubscriptionUrl
                : (_state.Subscription?.SubUrl ?? string.Empty);
            if (!string.IsNullOrWhiteSpace(raw))
                LoginLinkBox.Text = raw;
        }
        await VerifyAndSignInAsync(raw, isAutoBootstrap: false);
    }

    private void LoginRenew_Click(object sender, RoutedEventArgs e)
    {
        var url = ResolveBestRenewUrl(_loginRenewUrl, null);
        if (GloryCloudflareClient.IsSafeHttpsPublicUrl(url))
        {
            try { Process.Start(new ProcessStartInfo(url!) { UseShellExecute = true }); } catch { }
        }
    }

    private string? ResolveBestRenewUrl(string? primaryRenew, string? primarySupport)
    {
        var candidates = new[]
        {
            primaryRenew,
            primarySupport,
            _state.Subscription?.RenewUrl,
            _state.Subscription?.SupportUrl,
            _state.CachedRenewUrl,
            _state.CachedSupportUrl
        };
        return candidates.FirstOrDefault(GloryCloudflareClient.IsSafeHttpsPublicUrl);
    }

    private async Task VerifyAndSignInAsync(string rawInput, bool isAutoBootstrap)
    {
        if (_isVerifyingLogin) return;
        _isVerifyingLogin = true;

        try
        {
            LoginErrorBorder.Visibility = Visibility.Collapsed;
            var parts = GloryCloudflareClient.ParsePanelLink(rawInput);
            if (parts == null)
            {
                ShowLoginStatusCard(
                    SubscriptionCheckFailureKind.InvalidLink,
                    _state.IsPersian
                        ? "لطفاً لینک معتبر پنل (شروع با https:// و دارای /sub/ یا /info/) وارد کنید."
                        : "Please enter a valid panel link (https://.../sub/... or /info/...).",
                    renewUrl: null
                );
                return;
            }

            if (!string.Equals(_state.LastSubscriptionUrl, parts.CanonicalSubUrl, StringComparison.OrdinalIgnoreCase))
            {
                _state.LastSubscriptionUrl = parts.CanonicalSubUrl;
                _store.Save(_state);
            }

            SignInBtn.IsEnabled = false;
            LoginRetryBtn.IsEnabled = false;
            PasteLinkBtn.IsEnabled = false;
            SignInBtn.Content = _state.IsPersian
                ? (isAutoBootstrap ? "در حال بررسی اشتراک..." : "در حال بررسی...")
                : (isAutoBootstrap ? "Checking subscription..." : "Verifying...");

            AppendLog("AUTH", $"Verifying subscription online ({parts.Origin})...", LogLevel.Info);
            var res = await _api.VerifyAndFetchAsync(parts);

            if (res.IsOk && res.Subscription != null)
            {
                _state.Subscription = res.Subscription;
                _state.LastSubscriptionUrl = res.Subscription.SubUrl;
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.Subscription.RenewUrl))
                    _state.CachedRenewUrl = res.Subscription.RenewUrl;
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.Subscription.SupportUrl))
                    _state.CachedSupportUrl = res.Subscription.SupportUrl;
                if (res.Servers.Count > 0)
                {
                    _state.CachedServers = res.Servers;
                    if (string.IsNullOrWhiteSpace(_state.SelectedServerId) ||
                        res.Servers.All(s => s.Id != _state.SelectedServerId))
                    {
                        _state.SelectedServerId = res.Servers[0].Id;
                    }
                }
                _store.Save(_state);

                LoadServersIntoUi(_state.CachedServers);
                ShowDashboardView();
                UpdateSubscriptionWidgets();
                AppendLog("AUTH", $"Verified online as {res.Subscription.Username} ({_allServers.Count} servers)", LogLevel.Success);

                _offlineSentWhileHidden = false;
                _ = ReportPresenceAsync("online");
                _ = CheckServerMetaAsync(res.Update, res.Announcement);
                await TestAllPingsAsync(autoSelectFastest: _state.AutoBestServer);

                if (_state.PendingTxBytes + _state.PendingRxBytes >= 1L * 1024L * 1024L)
                {
                    _ = SyncPendingTrafficToPanelAsync(force: true);
                }
            }
            else if (res.IsRejected)
            {
                AppendLog("AUTH", $"Subscription blocked/expired ({res.FailureKind}): {res.ErrorMessage}", LogLevel.Error);
                await DisconnectAsync(sendOfflinePresence: false);
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.RenewUrl))
                    _state.CachedRenewUrl = res.RenewUrl!;
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.SupportUrl))
                    _state.CachedSupportUrl = res.SupportUrl!;
                _state.Subscription = null;
                _state.CachedServers.Clear();
                _store.Save(_state);

                LoginLinkBox.Text = parts.CanonicalSubUrl;
                ShowLoginView();
                ShowLoginStatusCard(
                    res.FailureKind,
                    res.ErrorMessage ?? (_state.IsPersian ? "اشتراک شما فعال نیست." : "Your subscription is not active."),
                    ResolveBestRenewUrl(res.RenewUrl, res.SupportUrl)
                );
            }
            else
            {
                AppendLog("AUTH", $"Online verification failed (offline/network): {res.ErrorMessage}", LogLevel.Warn);
                LoginLinkBox.Text = parts.CanonicalSubUrl;
                ShowLoginView();
                ShowLoginStatusCard(
                    SubscriptionCheckFailureKind.Offline,
                    _state.IsPersian
                        ? "برای بررسی وضعیت اشتراک و ورود به برنامه اتصال اینترنت الزامی است. پس از بررسی اینترنت، روی «تلاش مجدد» بزنید."
                        : "An active internet connection is required to verify your subscription before entering the app. Check your connection and click Retry.",
                    renewUrl: null
                );
            }
        }
        catch (Exception ex)
        {
            AppendLog("AUTH", $"Verification error: {ex.Message}", LogLevel.Error);
            ShowLoginStatusCard(
                SubscriptionCheckFailureKind.Offline,
                _state.IsPersian
                    ? $"خطا در برقراری ارتباط با سرور پنل: {ex.Message}"
                    : $"Could not reach subscription server: {ex.Message}",
                renewUrl: null
            );
        }
        finally
        {
            _isVerifyingLogin = false;
            SignInBtn.IsEnabled = true;
            LoginRetryBtn.IsEnabled = true;
            PasteLinkBtn.IsEnabled = true;
            ApplyLanguageStrings();
        }
    }

    private async void RefreshSub_Click(object sender, RoutedEventArgs e)
    {
        if (_state.Subscription == null) return;
        RefreshSubTopBtn.IsEnabled = false;
        try
        {
            var parts = new PanelLinkParts
            {
                Origin = _state.Subscription.PanelOrigin,
                Token = _state.Subscription.Token,
                CanonicalSubUrl = _state.Subscription.SubUrl
            };
            var res = await _api.VerifyAndFetchAsync(parts);

            if (res.IsOk && res.Subscription != null)
            {
                _state.Subscription = res.Subscription;
                _state.LastSubscriptionUrl = res.Subscription.SubUrl;
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.Subscription.RenewUrl))
                    _state.CachedRenewUrl = res.Subscription.RenewUrl;
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.Subscription.SupportUrl))
                    _state.CachedSupportUrl = res.Subscription.SupportUrl;
                if (res.Servers.Count > 0) _state.CachedServers = res.Servers;
                _store.Save(_state);
                LoadServersIntoUi(_state.CachedServers);
                UpdateSubscriptionWidgets();
                ShowBanner(_state.IsPersian ? "لیست سرورها و اطلاعات اشتراک بروزرسانی شد." : "Subscription & servers refreshed.", isError: false);
                _offlineSentWhileHidden = false;
                _ = ReportPresenceAsync("online", forceShowLimitModal: false);
                _ = CheckServerMetaAsync(res.Update, res.Announcement);
                await TestAllPingsAsync(autoSelectFastest: _state.AutoBestServer);
                _ = SyncPendingTrafficToPanelAsync(force: true);
            }
            else if (res.IsRejected)
            {
                var preservedLink = parts.CanonicalSubUrl;
                var renewUrl = ResolveBestRenewUrl(res.RenewUrl, res.SupportUrl);
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.RenewUrl))
                    _state.CachedRenewUrl = res.RenewUrl!;
                if (GloryCloudflareClient.IsSafeHttpsPublicUrl(res.SupportUrl))
                    _state.CachedSupportUrl = res.SupportUrl!;

                await DisconnectAsync(sendOfflinePresence: false);
                _state.LastSubscriptionUrl = preservedLink;
                _state.Subscription = null;
                _state.CachedServers.Clear();
                _store.Save(_state);

                LoginLinkBox.Text = preservedLink;
                ShowLoginView();
                ShowLoginStatusCard(
                    res.FailureKind,
                    res.ErrorMessage ?? (_state.IsPersian ? "اشتراک شما غیرفعال یا منقضی شده است." : "Your subscription has expired or been disabled."),
                    renewUrl
                );
            }
            else
            {
                ShowBanner(
                    _state.IsPersian
                        ? "اتصال اینترنت برای بروزرسانی اشتراک برقرار نیست."
                        : (res.ErrorMessage ?? "Network error"),
                    isError: true);
            }
        }
        catch (Exception ex)
        {
            ShowBanner(ex.Message, isError: true);
        }
        finally
        {
            RefreshSubTopBtn.IsEnabled = true;
        }
    }

    // ==================== CONNECTION (PURE XRAY v26 SYSTEM PROXY + SMART PID SPLITTER) ====================

    private async void ConnectToggle_Click(object sender, RoutedEventArgs e) => await ToggleConnectionAsync();

    private async Task ToggleConnectionAsync()
    {
        if (_isConnected || _isConnecting)
        {
            await DisconnectAsync(sendOfflinePresence: true);
            return;
        }
        var target = GetSelectedServer();
        if (target == null)
        {
            ShowBanner(_state.IsPersian ? "سروری برای اتصال یافت نشد." : "No servers available.", isError: true);
            return;
        }
        await ConnectToServerAsync(target);
    }

    private async void BestServerConnect_Click(object sender, MouseButtonEventArgs e)
    {
        ShowSubPage(HomePage);
        await ConnectBestServerAsync();
    }

    private async Task ConnectBestServerAsync()
    {
        if (_allServers.Count == 0) return;
        _state.AutoBestServer = true;
        _store.Save(_state);

        if (_allServers.All(s => !s.PingMs.HasValue || s.PingMs.Value < 0))
        {
            await TestAllPingsAsync(autoSelectFastest: true);
        }

        var fastest = _allServers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault()
                      ?? _allServers.FirstOrDefault();
        if (fastest == null) return;

        SelectServer(fastest);
        AppendLog("BEST", $"Smart Connect selected fastest server: {fastest.Remark} ({fastest.PingDisplay})", LogLevel.Success);
        await ConnectToServerAsync(fastest);
    }

    private async Task ConnectToServerAsync(ServerNode node)
    {
        await _vpnOpLock.WaitAsync();
        try
        {
            if (_state.Subscription is { IsUnlimitedQuota: false } sub)
            {
                var effective = sub.UsedBytes + _state.PendingTxBytes + _state.PendingRxBytes;
                if (sub.TotalBytes > 0 && effective >= sub.TotalBytes)
                {
                    ShowBanner(_state.IsPersian ? "حجم اشتراک شما به پایان رسیده است." : "Your subscription quota is exhausted.", isError: true);
                    return;
                }
            }

            if (!_isConnected || _offlineSentWhileHidden)
            {
                _offlineSentWhileHidden = false;
                var allowed = await ReportPresenceAsync("online", forceShowLimitModal: true);
                if (!allowed || _isDeviceLimitBlocked) return;
            }

            _tickTimer.Stop();
            _isConnecting = true;
            _isConnected = false;
            ResetSparklineHistory();
            UpdateConnectionUi();
            AppendLog("VPN", $"Connecting to {node.Remark} [{node.Protocol}/{node.Network}/{node.Security}] (Preferred={_state.ProxyMode})...", LogLevel.Info);

            var (ok, noticeOrErr) = await _core.StartAsync(
                node: node,
                bypassIran: _state.BypassIran,
                splitMode: _state.SplitMode,
                splitProcesses: _state.SplitProcesses,
                directDomains: _state.DirectDomains,
                proxyDomains: _state.ProxyDomains,
                preferredMode: _state.ProxyMode,
                adBlockEnabled: _state.AdBlockEnabled
            );

            _isConnecting = false;
            if (ok)
            {
                _isConnected = true;
                _connectedSinceUtc = DateTimeOffset.UtcNow;
                _sessionTrafficBytes = 0;
                _tickTimer.Start();
                if (!string.IsNullOrWhiteSpace(noticeOrErr))
                {
                    ShowBanner(noticeOrErr, isError: false);
                }
                else
                {
                    DismissBanner();
                }
                UpdateLocalPortsUi();
                UpdateEngineModeUi();
                UpdateConnectionUi();
                RefreshSplitActivityUi();

                _ = ReportPresenceAsync("online", forceShowLimitModal: false);
                _ = VerifyRealTunnelConnectivityAsync(node);
            }
            else
            {
                _isConnected = false;
                UpdateConnectionUi();
                ShowBanner(noticeOrErr ?? (_state.IsPersian ? "خطا در برقراری اتصال" : "Connection failed"), isError: true);
            }
        }
        catch (Exception ex)
        {
            _isConnecting = false;
            _isConnected = false;
            UpdateConnectionUi();
            AppendLog("VPN", $"Connect crash prevented: {ex.Message}", LogLevel.Error);
            ShowBanner(ex.Message, isError: true);
        }
        finally
        {
            _vpnOpLock.Release();
        }
    }

    private async Task VerifyRealTunnelConnectivityAsync(ServerNode node)
    {
        await Task.Delay(1000);
        if (!_isConnected) return;
        var (delay, probeErr) = await _core.TestRealTunnelDelayAsync();
        if (!_isConnected) return;

        if (delay > 0)
        {
            AppendLog("TEST", $"Real tunnel check OK -> {node.Remark} ({delay} ms)", LogLevel.Success);
            HomeServerPingText.Text = $"{delay} ms";
            HomeServerPingText.Foreground = (System.Windows.Media.Brush)FindResource("EmeraldBrush");
            ConnServerSubtitle.Text = $"{node.Subtitle}  •  ✓ {delay} ms";
            return;
        }

        var reasonSuffix = string.IsNullOrWhiteSpace(probeErr) ? string.Empty : $" ({probeErr})";
        AppendLog("TEST", $"Tunnel started but no internet response from {node.Remark}{reasonSuffix}", LogLevel.Warn);
        ShowBanner(_state.IsPersian
            ? $"اتصال به «{node.CleanDisplayName}» برقرار شد ولی پاسخی از اینترنت نیامد{reasonSuffix}."
            : $"Connected to {node.CleanDisplayName}, but remote server did not respond{reasonSuffix}.", isError: true);
    }

    private async Task DisconnectAsync(bool sendOfflinePresence)
    {
        await _vpnOpLock.WaitAsync();
        try
        {
            _tickTimer.Stop();
            _isConnected = false;
            _isConnecting = false;
            DownSpeedText.Text = "0 B/s";
            UpSpeedText.Text = "0 B/s";
            TimerValueText.Text = _state.IsPersian ? "۰۰:۰۰:۰۰" : "00:00:00";
            ResetSparklineHistory();
            UpdateConnectionUi();

            await _core.StopAsync();
            RefreshSplitActivityUi();
            AppendLog("VPN", "Disconnected cleanly", LogLevel.Info);

            _ = SyncPendingTrafficToPanelAsync(force: true);
            if (sendOfflinePresence)
            {
                _ = ReportPresenceAsync("offline", forceShowLimitModal: false);
            }
        }
        finally
        {
            _vpnOpLock.Release();
        }
    }

    private void OnCoreUnexpectedExit(string? reason)
    {
        if (!_isConnected && !_isConnecting) return;
        _tickTimer.Stop();
        _isConnected = false;
        _isConnecting = false;
        ResetSparklineHistory();
        UpdateConnectionUi();
        if (!string.IsNullOrWhiteSpace(reason))
        {
            AppendLog("CORE", reason, LogLevel.Error);
            ShowBanner(reason, isError: true);
        }
        _ = SyncPendingTrafficToPanelAsync(force: true);
        _ = ReportPresenceAsync("offline", forceShowLimitModal: false);
    }

    // ==================== 1-SECOND TELEMETRY, SPARKLINE & CLOUDFLARE USAGE SYNC ====================

    private void ResetSparklineHistory()
    {
        _downHistory.Clear();
        _upHistory.Clear();
        for (var i = 0; i < SparklineCapacity; i++)
        {
            _downHistory.Enqueue(0);
            _upHistory.Enqueue(0);
        }
        RenderSparklines();
    }

    private void PushSparklineSample(long downBps, long upBps)
    {
        _downHistory.Enqueue(Math.Max(0, downBps));
        _upHistory.Enqueue(Math.Max(0, upBps));
        while (_downHistory.Count > SparklineCapacity) _downHistory.Dequeue();
        while (_upHistory.Count > SparklineCapacity) _upHistory.Dequeue();
        RenderSparklines();
    }

    private void RenderSparklines()
    {
        try
        {
            var width = SpeedSparklineCanvas.ActualWidth > 20 ? SpeedSparklineCanvas.ActualWidth : 316.0;
            var height = SpeedSparklineCanvas.ActualHeight > 10 ? SpeedSparklineCanvas.ActualHeight : 40.0;
            var maxVal = Math.Max(4096L, Math.Max(_downHistory.DefaultIfEmpty(0).Max(), _upHistory.DefaultIfEmpty(0).Max()));

            System.Windows.Media.PointCollection BuildPts(Queue<long> series)
            {
                var arr = series.ToArray();
                var pts = new System.Windows.Media.PointCollection(arr.Length);
                if (arr.Length < 2) return pts;
                var stepX = width / (arr.Length - 1);
                for (var i = 0; i < arr.Length; i++)
                {
                    var norm = Math.Clamp((double)arr[i] / maxVal, 0.0, 1.0);
                    var y = height - 3.0 - (norm * (height - 8.0));
                    pts.Add(new System.Windows.Point(i * stepX, y));
                }
                return pts;
            }

            DownSparkline.Points = BuildPts(_downHistory);
            UpSparkline.Points = BuildPts(_upHistory);
        }
        catch { }
    }

    private async Task OnSecondTickAsync()
    {
        if (!_isConnected) return;

        var secs = (long)Math.Max(0, (DateTimeOffset.UtcNow - _connectedSinceUtc).TotalSeconds);
        TimerValueText.Text = GloryJalaliCalendar.FormatElapsed(secs, _state.IsPersian);

        var sample = await _core.SampleTrafficAsync();
        DownSpeedText.Text = GloryJalaliCalendar.FormatSpeed(sample.DownloadBytesPerSec, _state.IsPersian);
        UpSpeedText.Text = GloryJalaliCalendar.FormatSpeed(sample.UploadBytesPerSec, _state.IsPersian);
        PushSparklineSample(sample.DownloadBytesPerSec, sample.UploadBytesPerSec);

        if (sample.ProxyDeltaTxBytes > 0 || sample.ProxyDeltaRxBytes > 0)
        {
            _state.PendingTxBytes += sample.ProxyDeltaTxBytes;
            _state.PendingRxBytes += sample.ProxyDeltaRxBytes;
            _sessionTrafficBytes += sample.ProxyDeltaTxBytes + sample.ProxyDeltaRxBytes;
            UpdateSubscriptionWidgets();

            var nowMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            if (nowMs - _lastStateSaveMs >= 15_000L)
            {
                _lastStateSaveMs = nowMs;
                _store.Save(_state);
            }
        }

        if (_state.Subscription is { IsUnlimitedQuota: false } sub)
        {
            var effectiveUsed = sub.UsedBytes + _state.PendingTxBytes + _state.PendingRxBytes;
            if (sub.TotalBytes > 0 && effectiveUsed >= sub.TotalBytes)
            {
                AppendLog("QUOTA", "Local data quota reached -> disconnecting", LogLevel.Warn);
                await DisconnectAsync(sendOfflinePresence: true);
                ShowBanner(_state.IsPersian ? "حجم اشتراک شما به پایان رسیده است." : "Your subscription data quota has been reached.", isError: true);
                _ = SyncPendingTrafficToPanelAsync(force: true, bypassMinThreshold: true);
                return;
            }
        }

        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (now - _lastPresenceMs >= 4L * 60_000L)
        {
            _ = ReportPresenceAsync("heartbeat", forceShowLimitModal: true);
        }

        var pendingTotal = _state.PendingTxBytes + _state.PendingRxBytes;
        var isUnlimited = _state.Subscription?.IsUnlimitedQuota ?? true;
        var minIntervalMs = isUnlimited ? 30L * 60_000L : 15L * 60_000L;
        var minPeriodicBytes = isUnlimited ? 20L * 1024L * 1024L : 5L * 1024L * 1024L;
        var burstBytes = isUnlimited ? 250L * 1024L * 1024L : 100L * 1024L * 1024L;
        var burstCooldownMs = isUnlimited ? 120_000L : 60_000L;

        var shouldPeriodic = pendingTotal >= minPeriodicBytes && (now - _lastUsageSyncMs >= minIntervalMs);
        var shouldBurst = pendingTotal >= burstBytes && (now - _lastUsageSyncMs >= burstCooldownMs);
        if (shouldPeriodic || shouldBurst)
        {
            _ = SyncPendingTrafficToPanelAsync(force: false);
        }
    }

    private async Task SyncPendingTrafficToPanelAsync(bool force, bool bypassMinThreshold = false)
    {
        if (_isSyncingUsage || _state.Subscription == null) return;
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (!force && now < _usageBackoffUntilMs) return;

        var tx = _state.PendingTxBytes;
        var rx = _state.PendingRxBytes;
        var minBytes = bypassMinThreshold ? 1L : force ? 1L * 1024L * 1024L : 5L * 1024L * 1024L;
        if (tx + rx < minBytes) return;

        _isSyncingUsage = true;
        _lastUsageSyncMs = now;
        if (string.IsNullOrWhiteSpace(_state.ActiveBatchId)) _state.ActiveBatchId = Guid.NewGuid().ToString();
        var batchId = _state.ActiveBatchId;
        _store.Save(_state);

        try
        {
            var res = await _api.ReportUsageAsync(
                panelOrigin: _state.Subscription.PanelOrigin,
                token: _state.Subscription.Token,
                txBytes: tx,
                rxBytes: rx,
                batchId: batchId,
                deviceId: _state.DeviceId,
                appVersion: _appVersion
            );

            if (res.IsSynced)
            {
                _state.PendingTxBytes = Math.Max(0, _state.PendingTxBytes - tx);
                _state.PendingRxBytes = Math.Max(0, _state.PendingRxBytes - rx);
                _state.ActiveBatchId = string.Empty;
                if (res.ServerUsedBytes >= 0) _state.Subscription.UsedBytes = res.ServerUsedBytes;
                if (res.TotalGB >= 0) _state.Subscription.TotalGB = res.TotalGB;
                _store.Save(_state);
                UpdateSubscriptionWidgets();
                AppendLog("USAGE", $"Synced {GloryJalaliCalendar.FormatBytes(tx + rx, false)} to panel", LogLevel.Success);

                if (res.QuotaExceeded && _isConnected)
                {
                    await DisconnectAsync(sendOfflinePresence: true);
                    ShowBanner(res.Message ?? (_state.IsPersian ? "حجم اشتراک شما تمام شده است." : "Quota exhausted."), isError: true);
                }
            }
            else if (res.EndpointNotEnabled)
            {
                _usageBackoffUntilMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + 15L * 60_000L;
            }
            else if (res.IsRejected)
            {
                if (_isConnected) await DisconnectAsync(sendOfflinePresence: false);
                ShowBanner(res.Message ?? "Subscription disabled.", isError: true);
            }
        }
        finally
        {
            _isSyncingUsage = false;
        }
    }

    // ==================== AUTO-PING, SEARCH & PIN FAVORITE SERVERS ====================

    private async void PingAll_Click(object sender, RoutedEventArgs e) => await TestAllPingsAsync(autoSelectFastest: false);

    private async Task TestAllPingsAsync(bool autoSelectFastest)
    {
        if (_isTestingPings || _allServers.Count == 0) return;
        _isTestingPings = true;
        PingAllBtn.IsEnabled = false;
        _pingCts?.Cancel();
        _pingCts?.Dispose();
        _pingCts = new CancellationTokenSource();
        var ct = _pingCts.Token;
        AppendLog("PING", $"Testing latency for {_allServers.Count} servers...", LogLevel.Info);

        try
        {
            var snapshot = _allServers.ToList();
            foreach (var s in snapshot) s.IsTesting = true;

            using var sem = new SemaphoreSlim(8);
            var tasks = snapshot.Select(async node =>
            {
                await sem.WaitAsync(ct);
                try
                {
                    var ping = await MeasureTcpPingAsync(node.Host, node.Port);
                    if (!ct.IsCancellationRequested)
                    {
                        node.PingMs = ping;
                        node.IsTesting = false;
                    }
                }
                catch { }
                finally
                {
                    sem.Release();
                }
            });

            await Task.WhenAll(tasks);

            if (!ct.IsCancellationRequested)
            {
                SortServersByPinnedAndPing();
                if (autoSelectFastest && !_isConnected)
                {
                    var fastest = _allServers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault();
                    if (fastest != null) SelectServer(fastest);
                }

                UpdateBestServerCard();
                AppendLog("PING", "Latency test finished and servers sorted.", LogLevel.Success);
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            AppendLog("PING", ex.Message, LogLevel.Warn);
        }
        finally
        {
            _isTestingPings = false;
            PingAllBtn.IsEnabled = true;
        }
    }

    private static async Task<int> MeasureTcpPingAsync(string host, int port)
    {
        try
        {
            using var cts = new CancellationTokenSource(2800);
            using var client = new TcpClient();
            var sw = Stopwatch.StartNew();
            await client.ConnectAsync(host, port, cts.Token);
            sw.Stop();
            return (int)Math.Max(1, sw.ElapsedMilliseconds);
        }
        catch
        {
            return -1;
        }
    }

    private void LoadServersIntoUi(List<ServerNode> nodes)
    {
        var pinnedSet = new HashSet<string>(_state.PinnedServerKeys, StringComparer.OrdinalIgnoreCase);
        _allServers.Clear();
        foreach (var n in nodes)
        {
            n.IsPinned = pinnedSet.Contains(n.PinKey);
            n.IsSelected = n.Id == _state.SelectedServerId;
            _allServers.Add(n);
        }
        if (_allServers.Count > 0 && _allServers.All(s => !s.IsSelected))
        {
            _allServers[0].IsSelected = true;
            _state.SelectedServerId = _allServers[0].Id;
        }
        SortServersByPinnedAndPing();
        ServersCountText.Text = _state.IsPersian
            ? GloryJalaliCalendar.ToPersianDigits(_allServers.Count.ToString())
            : _allServers.Count.ToString();
        UpdateBestServerCard();
        UpdateConnectionUi();
    }

    private void SortServersByPinnedAndPing()
    {
        var sorted = _allServers
            .OrderByDescending(s => s.IsPinned)
            .ThenBy(s => s.PingMs is > 0 ? 0 : (s.PingMs == null ? 1 : 2))
            .ThenBy(s => s.PingMs is > 0 ? s.PingMs.Value : int.MaxValue)
            .ToList();

        var fastestId = sorted.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault()?.Id;
        _allServers.Clear();
        foreach (var s in sorted)
        {
            s.IsFastest = fastestId != null && s.Id == fastestId;
            _allServers.Add(s);
        }
        FilterServersList();
    }

    private void FilterServersList()
    {
        var q = (ServerSearchBox?.Text ?? string.Empty).Trim();
        _servers.Clear();
        foreach (var s in _allServers)
        {
            if (string.IsNullOrEmpty(q) ||
                s.Remark.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                s.Protocol.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                s.Network.Contains(q, StringComparison.OrdinalIgnoreCase))
            {
                _servers.Add(s);
            }
        }
    }

    private void ServerSearchBox_TextChanged(object sender, TextChangedEventArgs e) => FilterServersList();

    private void SelectServer(ServerNode node)
    {
        foreach (var s in _allServers) s.IsSelected = s.Id == node.Id;
        _state.SelectedServerId = node.Id;
        _store.Save(_state);
        UpdateConnectionUi();
    }

    private ServerNode? GetSelectedServer() =>
        _allServers.FirstOrDefault(s => s.IsSelected) ?? _allServers.FirstOrDefault();

    private async void ServerRow_Click(object sender, MouseButtonEventArgs e)
    {
        try
        {
            if (sender is FrameworkElement { Tag: ServerNode node })
            {
                var wasConnected = _isConnected;
                SelectServer(node);
                ShowSubPage(HomePage);
                if (wasConnected)
                {
                    await ConnectToServerAsync(node);
                }
            }
        }
        catch (Exception ex)
        {
            AppendLog("UI", $"Server switch error: {ex.Message}", LogLevel.Error);
        }
    }

    private void TogglePin_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if (sender is FrameworkElement { Tag: ServerNode node })
        {
            node.IsPinned = !node.IsPinned;
            if (node.IsPinned)
            {
                if (!_state.PinnedServerKeys.Contains(node.PinKey, StringComparer.OrdinalIgnoreCase))
                    _state.PinnedServerKeys.Add(node.PinKey);
            }
            else
            {
                _state.PinnedServerKeys.RemoveAll(k => string.Equals(k, node.PinKey, StringComparison.OrdinalIgnoreCase));
            }
            _store.Save(_state);
            SortServersByPinnedAndPing();
        }
    }

    // ==================== DUAL-LAYER SPLIT TUNNELING (APPS PID + DOMAINS/SITES) ====================

    private void SwitchSplitTabApps_Click(object sender, RoutedEventArgs e)
    {
        _isSplitDomainTabActive = false;
        UpdateSplitTabVisuals();
    }

    private void SwitchSplitTabDomains_Click(object sender, RoutedEventArgs e)
    {
        _isSplitDomainTabActive = true;
        RefreshDomainRulesList();
        UpdateSplitTabVisuals();
    }

    private void UpdateSplitTabVisuals()
    {
        SplitAppsPanel.Visibility = _isSplitDomainTabActive ? Visibility.Collapsed : Visibility.Visible;
        SplitDomainsPanel.Visibility = _isSplitDomainTabActive ? Visibility.Visible : Visibility.Collapsed;

        var activeBg = (System.Windows.Media.Brush)FindResource("CyanSoftBrush");
        var activeFg = (System.Windows.Media.Brush)FindResource("CyanBrush");
        var inactiveBg = System.Windows.Media.Brushes.Transparent;
        var inactiveFg = (System.Windows.Media.Brush)FindResource("TextSecondaryBrush");

        SplitTabAppsBtn.Background = !_isSplitDomainTabActive ? activeBg : inactiveBg;
        SplitTabAppsBtn.Foreground = !_isSplitDomainTabActive ? activeFg : inactiveFg;
        SplitTabDomainsBtn.Background = _isSplitDomainTabActive ? activeBg : inactiveBg;
        SplitTabDomainsBtn.Foreground = _isSplitDomainTabActive ? activeFg : inactiveFg;
    }

    private async void LoadSplitTunnelApps()
    {
        if (_isScanningApps) return;
        _isScanningApps = true;
        try
        {
            UpdateSplitModeButtons();
            RefreshSplitActivityUi();
            var selectedCopy = _state.SplitProcesses.ToList();
            var scanned = await Task.Run(() => WindowsAppScanner.ScanApps(selectedCopy));
            _allScannedApps = scanned;
            FilterSplitApps();
        }
        catch (Exception ex)
        {
            AppendLog("SPLIT", $"App scan failed: {ex.Message}", LogLevel.Warn);
        }
        finally
        {
            _isScanningApps = false;
        }
    }

    private void FilterSplitApps()
    {
        var q = (SplitSearchBox.Text ?? string.Empty).Trim();
        _filteredApps.Clear();
        foreach (var item in _allScannedApps)
        {
            if (string.IsNullOrEmpty(q) ||
                item.DisplayName.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                item.ProcessName.Contains(q, StringComparison.OrdinalIgnoreCase))
            {
                _filteredApps.Add(item);
            }
        }
    }

    private void SplitSearchBox_TextChanged(object sender, TextChangedEventArgs e) => FilterSplitApps();

    private void SplitAppItemToggle_Click(object sender, RoutedEventArgs e) => SaveAndHotReloadSplitApps();

    private void SaveAndHotReloadSplitApps()
    {
        _state.SplitProcesses = _allScannedApps
            .Where(a => a.IsSelected)
            .Select(a => a.ProcessName)
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
        _store.Save(_state);
        _core.UpdateSplitAppsLive(_state.SplitMode, _state.SplitProcesses);
        UpdateSplitNavBadge();
    }

    private void SetSplitModeOff_Click(object sender, RoutedEventArgs e) => SetSplitMode(SplitTunnelMode.Off);
    private void SetSplitModeBypass_Click(object sender, RoutedEventArgs e) => SetSplitMode(SplitTunnelMode.BypassSelected);
    private void SetSplitModeProxy_Click(object sender, RoutedEventArgs e) => SetSplitMode(SplitTunnelMode.ProxySelected);

    private void SetSplitMode(SplitTunnelMode mode)
    {
        _state.SplitMode = mode;
        _store.Save(_state);
        _core.UpdateSplitAppsLive(_state.SplitMode, _state.SplitProcesses);
        UpdateSplitModeButtons();
        UpdateSplitNavBadge();
        AppendLog("SPLIT", $"Per-app Split Mode switched live -> {mode} ({_state.SplitProcesses.Count} apps)", LogLevel.Info);
    }

    private void UpdateSplitModeButtons()
    {
        var cyanSoft = (System.Windows.Media.Brush)FindResource("CyanSoftBrush");
        var cyan = (System.Windows.Media.Brush)FindResource("CyanBrush");
        var elevated = (System.Windows.Media.Brush)FindResource("ElevatedBrush");
        var border = (System.Windows.Media.Brush)FindResource("BorderBrushTheme");
        var primary = (System.Windows.Media.Brush)FindResource("TextPrimaryBrush");

        void StyleBtn(System.Windows.Controls.Button btn, bool active)
        {
            btn.Background = active ? cyanSoft : elevated;
            btn.BorderBrush = active ? cyan : border;
            btn.Foreground = active ? cyan : primary;
        }

        StyleBtn(SplitModeOffBtn, _state.SplitMode == SplitTunnelMode.Off);
        StyleBtn(SplitModeBypassBtn, _state.SplitMode == SplitTunnelMode.BypassSelected);
        StyleBtn(SplitModeProxyBtn, _state.SplitMode == SplitTunnelMode.ProxySelected);
        UpdateSplitModeGuideText();
    }

    private void UpdateSplitModeGuideText()
    {
        var fa = _state.IsPersian;
        SplitModeGuideText.Text = _state.SplitMode switch
        {
            SplitTunnelMode.BypassSelected => fa
                ? "🟢 عبور مستقیم (Bypass): همه برنامه‌ها از VPN عبور می‌کنند به جز برنامه‌های تیک‌خورده (مستقیم و بدون VPN باز می‌شوند). مناسب بازی‌ها و اپ‌های بانکی — پس از تغییر، «✓ اعمال» را بزنید."
                : "🟢 Bypass Selected: All apps use VPN EXCEPT checked apps (which connect directly). Great for games & local apps — click '✓ Apply' when connected.",
            SplitTunnelMode.ProxySelected => fa
                ? "🔵 فقط انتخابی VPN (ایزوله): فقط برنامه‌های تیک‌خورده (مثلاً دیسکورد، مرورگر یا تلگرام) با TCP+UDP از VPN عبور می‌کنند و سایر برنامه‌های ویندوز کاملاً مستقیم و دست‌نخورده می‌مانند."
                : "🔵 Only Selected via VPN (Isolated): ONLY checked apps (e.g. Discord, Chrome, Telegram) tunnel TCP+UDP via VPN; all other Windows apps stay 100% direct & untouched.",
            _ => fa
                ? "⚪ خاموش: ترافیک همه برنامه‌های ویندوز از VPN عبور می‌کند (سایت‌های ایرانی در صورت فعال بودن گزینه عبور مستقیم ایران، بدون VPN باز می‌شوند)."
                : "⚪ Off: All Windows apps route through VPN (Iranian sites still bypass directly when Bypass Iran is enabled)."
        };
    }

    private void UpdateSplitNavBadge()
    {
        var hasCustomDomains = (_state.DirectDomains?.Count ?? 0) + (_state.ProxyDomains?.Count ?? 0) > 0;
        var active = _state.SplitMode != SplitTunnelMode.Off || hasCustomDomains;
        var label = active ? "ON" : "OFF";
        var bg = (System.Windows.Media.Brush)FindResource(active ? "CyanSoftBrush" : "ElevatedBrush");
        var fg = (System.Windows.Media.Brush)FindResource(active ? "CyanBrush" : "TextMutedBrush");

        NavSplitStateText.Text = label;
        NavSplitStatePill.Background = bg;
        NavSplitStateText.Foreground = fg;

        HomeSplitQuickState.Text = label;
        HomeSplitQuickPill.Background = bg;
        HomeSplitQuickState.Foreground = fg;
    }

    private void RefreshSplitActivityUi()
    {
        try
        {
            var snapshot = _core.GetRecentSplitActivity(12);
            _splitActivity.Clear();
            foreach (var entry in snapshot) _splitActivity.Add(entry);
            SplitActivityListControl.Visibility = _splitActivity.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            SplitActivityEmptyText.Visibility = _splitActivity.Count > 0 ? Visibility.Collapsed : Visibility.Visible;
        }
        catch { }
    }

    private void PresetBrowsers_Click(object sender, RoutedEventArgs e) =>
        AddPresetProcesses(["chrome.exe", "msedge.exe", "firefox.exe", "brave.exe"], defaultModeIfOff: SplitTunnelMode.BypassSelected);

    private void PresetTelegram_Click(object sender, RoutedEventArgs e) =>
        AddPresetProcesses(["Telegram.exe"], defaultModeIfOff: SplitTunnelMode.ProxySelected);

    private void PresetDiscord_Click(object sender, RoutedEventArgs e)
    {
        // Discord Voice & Go Live Streaming works best when ONLY Discord goes through Isolated TUN
        // so every other Windows app stays 100% untouched!
        AddPresetProcesses(["Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe"], defaultModeIfOff: SplitTunnelMode.ProxySelected);
        ShowBanner(_state.IsPersian
            ? "دیسکورد به لیست تفکیک اضافه شد (حالت فقط انتخابی VPN). روی «اعمال» بزنید تا ویس و استریم بدون تاثیر روی برنامه‌های دیگر فعال شود."
            : "Discord added (Only Selected via VPN). Click Apply so Discord Voice & Streaming runs via TUN without affecting other apps.", isError: false);
    }

    private void PresetSteam_Click(object sender, RoutedEventArgs e) =>
        AddPresetProcesses(["steam.exe"], defaultModeIfOff: SplitTunnelMode.BypassSelected);

    private void AddPresetProcesses(string[] procs, SplitTunnelMode defaultModeIfOff = SplitTunnelMode.BypassSelected)
    {
        if (_state.SplitMode == SplitTunnelMode.Off)
        {
            _state.SplitMode = defaultModeIfOff;
            UpdateSplitModeButtons();
        }
        foreach (var p in procs)
        {
            if (!_state.SplitProcesses.Contains(p, StringComparer.OrdinalIgnoreCase))
                _state.SplitProcesses.Add(p);
        }
        _store.Save(_state);
        _core.UpdateSplitAppsLive(_state.SplitMode, _state.SplitProcesses);
        UpdateSplitNavBadge();
        LoadSplitTunnelApps();
    }

    private void BrowseCustomExe_Click(object sender, RoutedEventArgs e)
    {
        var dlg = new Microsoft.Win32.OpenFileDialog
        {
            Title = _state.IsPersian ? "انتخاب فایل اجرایی برنامه (.exe)" : "Select Application Executable (.exe)",
            Filter = "Executable Files (*.exe)|*.exe"
        };
        if (dlg.ShowDialog() == true)
        {
            var exeName = SmartProxyDispatcher.NormalizeExeName(dlg.FileName);
            if (!string.IsNullOrWhiteSpace(exeName))
            {
                if (_state.SplitMode == SplitTunnelMode.Off)
                {
                    _state.SplitMode = SplitTunnelMode.BypassSelected;
                    UpdateSplitModeButtons();
                }
                if (!_state.SplitProcesses.Contains(exeName, StringComparer.OrdinalIgnoreCase))
                    _state.SplitProcesses.Add(exeName);
                _store.Save(_state);
                _core.UpdateSplitAppsLive(_state.SplitMode, _state.SplitProcesses);
                UpdateSplitNavBadge();
                LoadSplitTunnelApps();
            }
        }
    }

    private void RescanApps_Click(object sender, RoutedEventArgs e) => LoadSplitTunnelApps();

    // --- Per-Domain / Website Split Rules ---

    private void AddDirectDomain_Click(object sender, RoutedEventArgs e) => AddCustomDomainRule(routeViaProxy: false);
    private void AddProxyDomain_Click(object sender, RoutedEventArgs e) => AddCustomDomainRule(routeViaProxy: true);

    private void AddCustomDomainRule(bool routeViaProxy)
    {
        var parsed = XrayConfigBuilder.NormalizeUserRuleInput(DomainRuleInputBox.Text);
        if (parsed == null)
        {
            ShowBanner(_state.IsPersian
                ? "لطفاً دامنه یا آی‌پی معتبر وارد کنید (مثلاً digikala.com یا 192.168.1.0/24)."
                : "Please enter a valid domain or IP/CIDR (e.g. example.com or 192.168.1.0/24).", isError: true);
            return;
        }

        var value = parsed.Value.Normalized;
        _state.DirectDomains.RemoveAll(d => string.Equals(d, value, StringComparison.OrdinalIgnoreCase));
        _state.ProxyDomains.RemoveAll(d => string.Equals(d, value, StringComparison.OrdinalIgnoreCase));

        if (routeViaProxy) _state.ProxyDomains.Add(value);
        else _state.DirectDomains.Add(value);

        DomainRuleInputBox.Text = string.Empty;
        _store.Save(_state);
        _core.UpdateSystemProxyBypassDomainsLive(_state.DirectDomains);
        RefreshDomainRulesList();
        UpdateSplitNavBadge();
        AppendLog("SPLIT", $"Added domain/IP rule: {value} -> {(routeViaProxy ? "VPN" : "DIRECT")}", LogLevel.Success);
    }

    private void PresetAiDomains_Click(object sender, RoutedEventArgs e) =>
        AddDomainPresets(["openai.com", "chatgpt.com", "claude.ai", "gemini.google.com", "perplexity.ai"], routeViaProxy: true);

    private void PresetSocialDomains_Click(object sender, RoutedEventArgs e) =>
        AddDomainPresets(["youtube.com", "googlevideo.com", "t.me", "telegram.org", "instagram.com", "x.com"], routeViaProxy: true);

    private void PresetIranBanks_Click(object sender, RoutedEventArgs e) =>
        AddDomainPresets(["ir", "shaparak.ir", "digikala.com", "snapp.ir", "divar.ir", "aparat.com", "blubank.com"], routeViaProxy: false);

    private void AddDomainPresets(string[] entries, bool routeViaProxy)
    {
        foreach (var raw in entries)
        {
            _state.DirectDomains.RemoveAll(d => string.Equals(d, raw, StringComparison.OrdinalIgnoreCase));
            _state.ProxyDomains.RemoveAll(d => string.Equals(d, raw, StringComparison.OrdinalIgnoreCase));
            if (routeViaProxy) _state.ProxyDomains.Add(raw);
            else _state.DirectDomains.Add(raw);
        }
        _store.Save(_state);
        _core.UpdateSystemProxyBypassDomainsLive(_state.DirectDomains);
        RefreshDomainRulesList();
        UpdateSplitNavBadge();
        ShowBanner(_state.IsPersian
            ? "دامنه‌های پیشنهادی اضافه شدند. برای اعمال روی Xray روی «اعمال تغییرات» بزنید."
            : "Preset domains added. Click Apply Changes to reload Xray routing.", isError: false);
    }

    private void RemoveDomainRule_Click(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: DomainRuleItem item })
        {
            _state.DirectDomains.RemoveAll(d => string.Equals(d, item.Pattern, StringComparison.OrdinalIgnoreCase));
            _state.ProxyDomains.RemoveAll(d => string.Equals(d, item.Pattern, StringComparison.OrdinalIgnoreCase));
            _store.Save(_state);
            _core.UpdateSystemProxyBypassDomainsLive(_state.DirectDomains);
            RefreshDomainRulesList();
            UpdateSplitNavBadge();
        }
    }

    private void RefreshDomainRulesList()
    {
        _domainRules.Clear();
        var fa = _state.IsPersian;

        foreach (var d in _state.DirectDomains)
        {
            var parsed = XrayConfigBuilder.NormalizeUserRuleInput(d);
            _domainRules.Add(new DomainRuleItem
            {
                Pattern = d,
                RouteViaProxy = false,
                ActionBadge = "DIRECT",
                RuleKindLabel = parsed?.IsIpOrCidr == true ? (fa ? "آی‌پی / CIDR" : "IP / CIDR") : (fa ? "دامنه" : "Domain")
            });
        }
        foreach (var p in _state.ProxyDomains)
        {
            var parsed = XrayConfigBuilder.NormalizeUserRuleInput(p);
            _domainRules.Add(new DomainRuleItem
            {
                Pattern = p,
                RouteViaProxy = true,
                ActionBadge = "VPN",
                RuleKindLabel = parsed?.IsIpOrCidr == true ? (fa ? "آی‌پی / CIDR" : "IP / CIDR") : (fa ? "دامنه" : "Domain")
            });
        }

        DomainRulesEmptyText.Visibility = _domainRules.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private async void ApplySplitChanges_Click(object sender, RoutedEventArgs e)
    {
        ApplySplitReconnectBtn.IsEnabled = false;
        try
        {
            SaveAndHotReloadSplitApps();
            AppendLog("SPLIT", $"Applied Split Tunneling (Mode={_state.SplitMode}, Apps={_state.SplitProcesses.Count}, DirectDomains={_state.DirectDomains.Count}, ProxyDomains={_state.ProxyDomains.Count})", LogLevel.Success);
            if (_isConnected && GetSelectedServer() is { } current)
            {
                await ConnectToServerAsync(current);
                ShowBanner(_state.IsPersian ? "تنظیمات اسپلیت تانلینگ روی اتصال فعال اعمال شد." : "Split Tunneling applied to active connection.", isError: false);
            }
            else
            {
                ShowBanner(_state.IsPersian ? "تنظیمات اسپلیت تانلینگ ذخیره شد." : "Split Tunneling settings saved.", isError: false);
            }
        }
        catch (Exception ex)
        {
            AppendLog("SPLIT", $"Apply failed: {ex.Message}", LogLevel.Error);
            ShowBanner(ex.Message, isError: true);
        }
        finally
        {
            ApplySplitReconnectBtn.IsEnabled = true;
        }
    }

    // ==================== NAVIGATION, SETTINGS, CLIPBOARD & LOGS ====================

    private async void HomeBypassIranToggle_Click(object sender, RoutedEventArgs e)
    {
        await ApplyBypassIranAsync(HomeBypassIranToggle.IsChecked == true);
    }

    private async void BypassIranToggle_Click(object sender, RoutedEventArgs e)
    {
        await ApplyBypassIranAsync(SplitBypassIranToggle.IsChecked == true);
    }

    private async void SettingsBypassIranToggle_Click(object sender, RoutedEventArgs e)
    {
        await ApplyBypassIranAsync(SettingsBypassIranToggle.IsChecked == true);
    }

    private async Task ApplyBypassIranAsync(bool enabled)
    {
        try
        {
            _state.BypassIran = enabled;
            _store.Save(_state);
            SyncSettingsTogglesToUi();
            AppendLog("ROUTING", $"Auto-Bypass Iran Sites & IPs = {_state.BypassIran}", LogLevel.Info);
            if (_isConnected && GetSelectedServer() is { } current)
            {
                await ConnectToServerAsync(current);
            }
        }
        catch (Exception ex)
        {
            AppendLog("ROUTING", ex.Message, LogLevel.Error);
        }
    }

    private async void SettingsAdBlockToggle_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            _state.AdBlockEnabled = SettingsAdBlockToggle.IsChecked == true;
            _store.Save(_state);
            SyncSettingsTogglesToUi();
            AppendLog("ADBLOCK", $"Ad Blocker & Trackers = {_state.AdBlockEnabled}", LogLevel.Info);
            if (_isConnected && GetSelectedServer() is { } current)
            {
                await ConnectToServerAsync(current);
            }
        }
        catch (Exception ex)
        {
            AppendLog("ADBLOCK", ex.Message, LogLevel.Error);
        }
    }

    private async void SetEngineTun_Click(object sender, RoutedEventArgs e)
    {
        _state.ProxyMode = WindowsProxyMode.Tun;
        _store.Save(_state);
        UpdateEngineModeUi();
        if (!SingBoxCoreManager.IsRunningAsAdministrator())
        {
            ShowBanner(_state.IsPersian
                ? "برای فعال‌سازی تانل ایزوله (ویس دیسکورد)، روی دکمه «اجرای مجدد با دسترسی مدیر» بزنید."
                : "Click 'Restart as Administrator' to enable Isolated TUN (TCP+UDP).", isError: false);
            return;
        }
        if (_isConnected && GetSelectedServer() is { } current)
        {
            await ConnectToServerAsync(current);
        }
    }

    private async void SetEngineSystemProxy_Click(object sender, RoutedEventArgs e)
    {
        _state.ProxyMode = WindowsProxyMode.SystemProxy;
        _store.Save(_state);
        UpdateEngineModeUi();
        if (_isConnected && GetSelectedServer() is { } current)
        {
            await ConnectToServerAsync(current);
        }
    }

    private async void RestartAsAdmin_Click(object sender, RoutedEventArgs e)
    {
        _state.ProxyMode = WindowsProxyMode.Tun;
        _store.Save(_state);

        if (_isConnected || _isConnecting)
        {
            await DisconnectAsync(sendOfflinePresence: false);
        }

        if (SingBoxCoreManager.TryRestartAsAdministrator(out var err))
        {
            // Release the single-instance mutex immediately so the elevated instance acquires it with zero conflict
            (System.Windows.Application.Current as App)?.ReleaseSingleInstanceMutex();
            ExitApplicationCleanly();
        }
        else if (!string.IsNullOrWhiteSpace(err))
        {
            GloryDialogWindow.ShowError(
                message: err,
                title: _state.IsPersian ? "خطای اجرای مدیر (Administrator)" : "Administrator Elevation Error",
                isPersian: _state.IsPersian
            );
        }
    }

    private void UpdateEngineModeUi()
    {
        var isAdmin = SingBoxCoreManager.IsRunningAsAdministrator();
        var wantsTun = _state.ProxyMode == WindowsProxyMode.Tun;
        var hasTunFiles = _core.IsTunBinaryAvailable();

        var cyanSoft = (System.Windows.Media.Brush)FindResource("CyanSoftBrush");
        var cyan = (System.Windows.Media.Brush)FindResource("CyanBrush");
        var elevated = (System.Windows.Media.Brush)FindResource("ElevatedBrush");
        var border = (System.Windows.Media.Brush)FindResource("BorderBrushTheme");
        var primary = (System.Windows.Media.Brush)FindResource("TextPrimaryBrush");

        ModeTunBtn.Background = wantsTun ? cyanSoft : elevated;
        ModeTunBtn.BorderBrush = wantsTun ? cyan : border;
        ModeTunBtn.Foreground = wantsTun ? cyan : primary;

        ModeSysProxyBtn.Background = !wantsTun ? cyanSoft : elevated;
        ModeSysProxyBtn.BorderBrush = !wantsTun ? cyan : border;
        ModeSysProxyBtn.Foreground = !wantsTun ? cyan : primary;

        var needsAdminPrompt = wantsTun && !isAdmin && hasTunFiles;
        EnableAdminTunPillBtn.Visibility = needsAdminPrompt ? Visibility.Visible : Visibility.Collapsed;
        SettingsRestartAdminBtn.Visibility = needsAdminPrompt ? Visibility.Visible : Visibility.Collapsed;
        HomeEngineShortBadge.Text = _isConnected
            ? (_core.IsTunActive ? "TUN • UDP" : "PROXY")
            : (wantsTun && isAdmin ? "TUN" : "PROXY");
    }

    private void CopySocksPort_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var addr = $"127.0.0.1:{_core.ActiveSocksProxyPort}";
            System.Windows.Clipboard.SetText(addr);
            ShowBanner(_state.IsPersian
                ? $"آدرس پروکسی SOCKS5 ({addr}) کپی شد."
                : $"SOCKS5 Proxy address ({addr}) copied.", isError: false);
        }
        catch { }
    }

    private void UpdateLocalPortsUi()
    {
        SettingsProxyPortsValue.Text = $"HTTP :{_core.ActiveHttpProxyPort}  •  SOCKS5 :{_core.ActiveSocksProxyPort}";
    }

    private void OpenRenewUrl_Click(object sender, RoutedEventArgs e)
    {
        CloseMenuDrawer();
        var sub = _state.Subscription;
        var url = !string.IsNullOrWhiteSpace(sub?.RenewUrl) ? sub!.RenewUrl : sub?.SupportUrl;
        if (GloryCloudflareClient.IsSafeHttpsPublicUrl(url))
        {
            try { Process.Start(new ProcessStartInfo(url!) { UseShellExecute = true }); } catch { }
        }
    }

    private void OpenSupportUrl_Click(object sender, RoutedEventArgs e)
    {
        CloseMenuDrawer();
        var url = _state.Subscription?.SupportUrl;
        if (GloryCloudflareClient.IsSafeHttpsPublicUrl(url))
        {
            try { Process.Start(new ProcessStartInfo(url!) { UseShellExecute = true }); } catch { }
        }
    }

    private void ToggleTheme_Click(object sender, RoutedEventArgs e)
    {
        _state.IsDark = !_state.IsDark;
        _store.Save(_state);
        App.ApplyTheme(_state.IsDark);
        SyncSettingsTogglesToUi();
        UpdateEngineModeUi();
        UpdateSplitModeButtons();
        UpdateSplitTabVisuals();
        UpdateSplitNavBadge();
        UpdateActiveSidebarNavStyle();
        UpdateConnectionUi();
    }

    private void ToggleLang_Click(object sender, RoutedEventArgs e)
    {
        _state.IsPersian = !_state.IsPersian;
        _store.Save(_state);
        ApplyLanguageStrings();
        RefreshDomainRulesList();
        UpdateSubscriptionWidgets();
        UpdatePresenceBadge();
        UpdateBestServerCard();
        UpdateEngineModeUi();
        UpdateConnectionUi();
    }

    private void StartupToggle_Click(object sender, RoutedEventArgs e)
    {
        _state.LaunchOnStartup = SettingsStartupToggle.IsChecked == true;
        GloryStateStore.SetLaunchOnStartup(_state.LaunchOnStartup);
        _store.Save(_state);
    }

    private async void SignOut_Click(object sender, RoutedEventArgs e)
    {
        CloseMenuDrawer();
        var confirmed = GloryDialogWindow.ShowConfirm(
            message: _state.IsPersian
                ? "آیا می‌خواهید از حساب اشتراک فعلی خود خارج شوید؟"
                : "Sign out of your current subscription?",
            title: _state.IsPersian ? "خروج از حساب" : "Sign Out",
            confirmText: _state.IsPersian ? "بله، خروج" : "Sign Out",
            cancelText: _state.IsPersian ? "انصراف" : "Cancel",
            isPersian: _state.IsPersian
        );
        if (!confirmed) return;

        await DisconnectAsync(sendOfflinePresence: true);
        _state.Subscription = null;
        _state.LastSubscriptionUrl = string.Empty;
        _state.CachedRenewUrl = string.Empty;
        _state.CachedSupportUrl = string.Empty;
        _state.CachedServers.Clear();
        _state.SelectedServerId = null;
        _store.Save(_state);
        _allServers.Clear();
        _servers.Clear();
        _loginRenewUrl = null;
        LoginLinkBox.Text = string.Empty;
        LoginErrorBorder.Visibility = Visibility.Collapsed;
        ShowLoginView();
    }

    private void TitleBar_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ChangedButton == MouseButton.Left)
        {
            try { DragMove(); } catch { }
        }
    }

    private void OpenMenuDrawer_Click(object sender, RoutedEventArgs e) =>
        MenuDrawerOverlay.Visibility = MenuDrawerOverlay.Visibility == Visibility.Visible
            ? Visibility.Collapsed
            : Visibility.Visible;

    private void CloseMenuDrawer_Click(object sender, MouseButtonEventArgs e) => CloseMenuDrawer();
    private void CloseMenuDrawer_BtnClick(object sender, RoutedEventArgs e) => CloseMenuDrawer();
    private void CloseMenuDrawer() => MenuDrawerOverlay.Visibility = Visibility.Collapsed;

    private void NavHome_Click(object sender, RoutedEventArgs e) => ShowSubPage(HomePage);

    private void OpenServersPage_Click(object sender, MouseButtonEventArgs e) => ShowSubPage(ServersPage);

    private void NavServers_Click(object sender, RoutedEventArgs e) => ShowSubPage(ServersPage);

    private void NavSplit_Click(object sender, RoutedEventArgs e)
    {
        LoadSplitTunnelApps();
        RefreshDomainRulesList();
        ShowSubPage(SplitTunnelPage);
    }

    private void NavSplit_MouseClick(object sender, MouseButtonEventArgs e)
    {
        LoadSplitTunnelApps();
        RefreshDomainRulesList();
        ShowSubPage(SplitTunnelPage);
    }

    private void NavLogs_Click(object sender, RoutedEventArgs e) => ShowSubPage(LogsPage);

    private void NavSettings_Click(object sender, RoutedEventArgs e)
    {
        SyncSettingsTogglesToUi();
        UpdateEngineModeUi();
        UpdateLocalPortsUi();
        ShowSubPage(SettingsPage);
    }

    private void NavSettings_MouseClick(object sender, MouseButtonEventArgs e)
    {
        SyncSettingsTogglesToUi();
        UpdateEngineModeUi();
        UpdateLocalPortsUi();
        ShowSubPage(SettingsPage);
    }

    private void ShowSubPage(UIElement active)
    {
        CloseMenuDrawer();
        _activePage = active;
        HomePage.Visibility = active == HomePage ? Visibility.Visible : Visibility.Collapsed;
        ServersPage.Visibility = active == ServersPage ? Visibility.Visible : Visibility.Collapsed;
        SplitTunnelPage.Visibility = active == SplitTunnelPage ? Visibility.Visible : Visibility.Collapsed;
        LogsPage.Visibility = active == LogsPage ? Visibility.Visible : Visibility.Collapsed;
        SettingsPage.Visibility = active == SettingsPage ? Visibility.Visible : Visibility.Collapsed;
        UpdateActiveSidebarNavStyle();
    }

    private void UpdateActiveSidebarNavStyle()
    {
        var activeBg = (System.Windows.Media.Brush)FindResource("CyanSoftBrush");
        var activeBorder = (System.Windows.Media.Brush)FindResource("CyanBrush");
        var activeFg = (System.Windows.Media.Brush)FindResource("CyanBrush");
        var inactiveBg = System.Windows.Media.Brushes.Transparent;
        var inactiveBorder = System.Windows.Media.Brushes.Transparent;
        var inactiveFg = (System.Windows.Media.Brush)FindResource("TextSecondaryBrush");

        void StyleNav(System.Windows.Controls.Button btn, bool isActive)
        {
            btn.Background = isActive ? activeBg : inactiveBg;
            btn.BorderBrush = isActive ? activeBorder : inactiveBorder;
            btn.Foreground = isActive ? activeFg : inactiveFg;
        }

        StyleNav(NavHomeBtn, _activePage == HomePage);
        StyleNav(NavServersBtn, _activePage == ServersPage);
        StyleNav(NavSplitBtn, _activePage == SplitTunnelPage);
        StyleNav(NavLogsBtn, _activePage == LogsPage);
        StyleNav(NavSettingsBtn, _activePage == SettingsPage);
        StyleNav(NavDevicesBtn, false);
    }

    private void PasteLink_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            if (System.Windows.Clipboard.ContainsText())
                LoginLinkBox.Text = System.Windows.Clipboard.GetText().Trim();
        }
        catch { }
    }

    private void CopyLogs_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var text = string.Join(Environment.NewLine, _logs.Select(l => l.FormattedLine));
            System.Windows.Clipboard.SetText(text);
            ShowBanner(_state.IsPersian ? "لاگ‌ها در کلیپ‌بورد کپی شدند." : "Logs copied to clipboard.", isError: false);
        }
        catch { }
    }

    private void ClearLogs_Click(object sender, RoutedEventArgs e)
    {
        _logs.Clear();
        AppendLog("LOG", "Logs cleared", LogLevel.Info);
    }

    private void Minimize_Click(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    private void CloseToTray_Click(object sender, RoutedEventArgs e) => HideToTrayAndReleaseIfIdle();
    private void DismissBanner_Click(object sender, RoutedEventArgs e) => DismissBanner();

    // ==================== UI HELPERS ====================

    private void ShowLoginView(string? error = null)
    {
        CloseMenuDrawer();
        LoginView.Visibility = Visibility.Visible;
        DashboardShell.Visibility = Visibility.Collapsed;
        RefreshSubTopBtn.Visibility = Visibility.Collapsed;
        MenuToggleBtn.Visibility = Visibility.Collapsed;
        if (!string.IsNullOrWhiteSpace(error))
        {
            ShowLoginStatusCard(SubscriptionCheckFailureKind.InvalidLink, error, ResolveBestRenewUrl(null, null));
        }
    }

    private void ShowDashboardView()
    {
        LoginView.Visibility = Visibility.Collapsed;
        DashboardShell.Visibility = Visibility.Visible;
        RefreshSubTopBtn.Visibility = Visibility.Visible;
        MenuToggleBtn.Visibility = Visibility.Visible;
        ShowSubPage(HomePage);
        UpdateEngineModeUi();
        ResetSparklineHistory();
    }

    private void ShowLoginStatusCard(SubscriptionCheckFailureKind kind, string message, string? renewUrl)
    {
        var fa = _state.IsPersian;
        var isOffline = kind == SubscriptionCheckFailureKind.Offline;

        var title = kind switch
        {
            SubscriptionCheckFailureKind.Offline => fa ? "📡 اتصال اینترنت برقرار نیست" : "📡 No Internet Connection",
            SubscriptionCheckFailureKind.Expired => fa ? "⏳ اشتراک شما منقضی شده است" : "⏳ Subscription Expired",
            SubscriptionCheckFailureKind.QuotaExceeded => fa ? "📊 حجم اشتراک شما تمام شده است" : "📊 Data Quota Exhausted",
            SubscriptionCheckFailureKind.Banned => fa ? "⛔ اشتراک مسدود یا غیرفعال است" : "⛔ Subscription Suspended",
            _ => fa ? "⚠ خطا در اعتبارسنجی اشتراک" : "⚠ Subscription Verification Failed"
        };

        LoginErrorTitle.Text = title;
        LoginErrorText.Text = message;

        var softKey = isOffline ? "WarningSoftBrush" : "DangerSoftBrush";
        var accentKey = isOffline ? "WarningBrush" : "DangerBrush";
        LoginErrorBorder.Background = (System.Windows.Media.Brush)FindResource(softKey);
        LoginErrorBorder.BorderBrush = (System.Windows.Media.Brush)FindResource(accentKey);
        LoginErrorTitle.Foreground = (System.Windows.Media.Brush)FindResource(accentKey);

        _loginRenewUrl = GloryCloudflareClient.IsSafeHttpsPublicUrl(renewUrl) ? renewUrl : null;
        var showRenew = !isOffline && !string.IsNullOrWhiteSpace(_loginRenewUrl);
        LoginRenewBtn.Visibility = showRenew ? Visibility.Visible : Visibility.Collapsed;
        LoginRetryBtn.Visibility = Visibility.Visible;
        Grid.SetColumn(LoginRetryBtn, showRenew ? 2 : 0);
        Grid.SetColumnSpan(LoginRetryBtn, showRenew ? 1 : 3);

        LoginErrorBorder.Visibility = Visibility.Visible;
    }

    private void ShowBanner(string msg, bool isError)
    {
        TopBannerText.Text = msg;
        TopBanner.Background = (System.Windows.Media.Brush)FindResource(isError ? "DangerSoftBrush" : "EmeraldSoftBrush");
        TopBanner.BorderBrush = (System.Windows.Media.Brush)FindResource(isError ? "DangerBrush" : "EmeraldBrush");
        TopBannerText.Foreground = (System.Windows.Media.Brush)FindResource(isError ? "DangerBrush" : "EmeraldBrush");
        TopBanner.Visibility = Visibility.Visible;
    }

    private void DismissBanner() => TopBanner.Visibility = Visibility.Collapsed;

    private void SyncSettingsTogglesToUi()
    {
        HomeBypassIranToggle.IsChecked = _state.BypassIran;
        SplitBypassIranToggle.IsChecked = _state.BypassIran;
        SettingsBypassIranToggle.IsChecked = _state.BypassIran;
        SettingsAdBlockToggle.IsChecked = _state.AdBlockEnabled;
        SettingsThemeToggle.IsChecked = _state.IsDark;
        SettingsStartupToggle.IsChecked = _state.LaunchOnStartup;
        ThemeTopIcon.Text = _state.IsDark ? "☀" : "🌙";
    }

    private void UpdateSubscriptionWidgets()
    {
        var sub = _state.Subscription;
        if (sub == null) return;
        var fa = _state.IsPersian;

        HomeSubUserText.Text = sub.Username;
        SidebarUserName.Text = sub.Username;
        SidebarBrandSub.Text = sub.BrandName;

        var expDate = GloryJalaliCalendar.FormatExpireDate(sub.ExpireAtMs, fa);
        var remDuration = GloryJalaliCalendar.FormatRemainingDuration(sub.ExpireAtMs, sub.DaysLeft, fa);
        HomeSubRemainText.Text = remDuration;
        SidebarExpireText.Text = fa ? $"انقضا: {expDate} ({remDuration})" : $"Expires: {expDate} ({remDuration})";

        var effectiveUsed = sub.UsedBytes + _state.PendingTxBytes + _state.PendingRxBytes;
        var quotaStr = GloryJalaliCalendar.FormatQuotaRatio(effectiveUsed, sub.TotalBytes, sub.IsUnlimitedQuota, fa);
        HomeQuotaValue.Text = quotaStr;
        SidebarQuotaText.Text = fa ? $"حجم: {quotaStr}" : $"Quota: {quotaStr}";
        var quotaPct = 0.0;
        if (sub.IsUnlimitedQuota)
        {
            HomeQuotaProgress.Value = 0;
            SidebarQuotaBar.Value = 0;
        }
        else
        {
            quotaPct = sub.TotalBytes > 0 ? Math.Clamp(effectiveUsed * 100.0 / sub.TotalBytes, 0, 100) : 0;
            HomeQuotaProgress.Value = quotaPct;
            SidebarQuotaBar.Value = quotaPct;
        }

        var hasRenew = GloryCloudflareClient.IsSafeHttpsPublicUrl(sub.RenewUrl);
        var hasSupport = GloryCloudflareClient.IsSafeHttpsPublicUrl(sub.SupportUrl);
        SidebarRenewBtn.Visibility = hasRenew ? Visibility.Visible : Visibility.Collapsed;
        SidebarSupportBtn.Visibility = hasSupport ? Visibility.Visible : Visibility.Collapsed;

        var lowQuota = !sub.IsUnlimitedQuota && quotaPct >= 80.0;
        var lowDays = sub.DaysLeft is >= 0 and <= 3 && (sub.ExpireAtMs > 0 || sub.DaysLeft < 999);
        if ((lowQuota || lowDays) && (hasRenew || hasSupport))
        {
            HomeRenewBannerText.Text = lowQuota
                ? (fa ? "حجم اشتراک رو به اتمام است" : "Less than 20% data quota remains")
                : (fa ? "زمان اشتراک رو به اتمام است" : "Subscription expires soon");
            HomeRenewBanner.Visibility = Visibility.Visible;
        }
        else
        {
            HomeRenewBanner.Visibility = Visibility.Collapsed;
        }
    }

    private void UpdateBestServerCard()
    {
        var fastest = _allServers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault();
        BestServerSubtitle.Text = fastest != null
            ? $"{fastest.CleanDisplayName} • {fastest.PingDisplay}"
            : (_state.IsPersian ? "کمترین پینگ خودکار انتخاب می‌شود" : "Auto-picks lowest latency server");
        UpdateHomeServerCard();
    }

    private void UpdateHomeServerCard()
    {
        var fa = _state.IsPersian;
        var selected = GetSelectedServer();
        if (selected != null)
        {
            HomeServerFlagImage.Source = selected.FlagImage;
            HomeServerNameText.Text = selected.CleanDisplayName;
            HomeBestBadge.Visibility = selected.IsFastest ? Visibility.Visible : Visibility.Collapsed;
            HomeBestBadgeText.Text = fa ? "⚡ بهترین" : "⚡ Best";
            ConnServerSubtitle.Text = selected.Subtitle;
            HomeServerPingText.Text = selected.PingDisplay;
            try
            {
                HomeServerPingText.Foreground = (System.Windows.Media.Brush)new BrushConverter().ConvertFromString(selected.PingColorHex)!;
            }
            catch { }
        }
        else
        {
            HomeServerFlagImage.Source = CountryFlagHelper.GetFlagImage("GL");
            HomeServerNameText.Text = fa ? "انتخاب سرور" : "Select Server";
            HomeBestBadge.Visibility = Visibility.Collapsed;
            ConnServerSubtitle.Text = fa ? "برای مشاهده لیست سرورها کلیک کنید" : "Click to choose a location";
            HomeServerPingText.Text = "--";
        }
    }

    private void UpdateConnectionUi()
    {
        var fa = _state.IsPersian;
        var selected = GetSelectedServer();
        UpdateHomeServerCard();
        UpdateEngineModeUi();

        var brandGrad = (System.Windows.Media.Brush)FindResource("BrandGradientBrush");
        var emeraldGrad = (System.Windows.Media.Brush)FindResource("EmeraldGradientBrush");
        var cyan = (System.Windows.Media.Brush)FindResource("CyanBrush");
        var emerald = (System.Windows.Media.Brush)FindResource("EmeraldBrush");
        var warning = (System.Windows.Media.Brush)FindResource("WarningBrush");
        var muted = (System.Windows.Media.Brush)FindResource("TextMutedBrush");

        if (_isConnecting)
        {
            ConnStateTitle.Text = fa ? "در حال اتصال..." : "Connecting...";
            TitleStatusText.Text = fa ? "در حال اتصال" : "Connecting";
            TitleStatusText.Foreground = warning;
            TitleStatusDot.Fill = warning;
            SetPowerButtonVisual(warning, warning, "#F59E0B", fa ? "صبر کنید" : "Wait");
            SetTrayTooltipSafe("Glory VPN - Connecting...");
        }
        else if (_isConnected)
        {
            var modeTag = _core.IsTunActive
                ? (fa ? "متصل • TUN (TCP+UDP)" : "Connected • TUN (TCP+UDP)")
                : (fa ? "متصل • System Proxy" : "Connected • System Proxy");
            ConnStateTitle.Text = fa ? "متصل و ایمن" : "Connected";
            TitleStatusText.Text = modeTag;
            TitleStatusText.Foreground = emerald;
            TitleStatusDot.Fill = emerald;
            SetPowerButtonVisual(emeraldGrad, emerald, "#10B981", fa ? "قطع" : "Stop");
            SetTrayTooltipSafe($"Glory VPN - Connected ({selected?.CleanDisplayName ?? "VPN"})");
        }
        else
        {
            ConnStateTitle.Text = fa ? "قطع است" : "Disconnected";
            var readyTag = _state.ProxyMode == WindowsProxyMode.Tun && SingBoxCoreManager.IsRunningAsAdministrator()
                ? (fa ? "آماده • TUN" : "Ready • TUN")
                : (fa ? "آفلاین" : "Offline");
            TitleStatusText.Text = readyTag;
            TitleStatusText.Foreground = muted;
            TitleStatusDot.Fill = muted;
            SetPowerButtonVisual(brandGrad, cyan, "#22D3EE", fa ? "اتصال" : "Connect");
            SetTrayTooltipSafe("Glory VPN - Offline");
        }
    }

    private void SetPowerButtonVisual(System.Windows.Media.Brush fill, System.Windows.Media.Brush ring, string glowHex, string subLabel)
    {
        try
        {
            if (ConnectPowerBtn.Template == null) ConnectPowerBtn.ApplyTemplate();
            var tpl = ConnectPowerBtn.Template;
            if (tpl == null) return;
            if (tpl.FindName("InnerCircle", ConnectPowerBtn) is Ellipse inner)
            {
                inner.Fill = fill;
                if (inner.Effect is DropShadowEffect fx)
                {
                    fx.Color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(glowHex);
                }
            }
            if (tpl.FindName("OuterRing", ConnectPowerBtn) is Ellipse outer)
                outer.Stroke = ring;
            if (tpl.FindName("PowerSubLabel", ConnectPowerBtn) is TextBlock lbl)
                lbl.Text = subLabel;
        }
        catch { }
    }

    private void ApplyLanguageStrings()
    {
        var fa = _state.IsPersian;
        RootGrid.FlowDirection = fa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        LangTopText.Text = fa ? "EN" : "FA";

        LoginTitleText.Text = fa ? "خوش آمدید به Glory VPN" : "Welcome to Glory VPN";
        LoginSubtitleText.Text = fa
            ? "لینک اشتراک خود را وارد کنید تا وضعیت حساب آنلاین بررسی شود"
            : "Enter your subscription link to verify your account online";
        PasteLinkBtn.Content = fa ? "جای‌گذاری" : "Paste";
        SignInBtn.Content = fa ? "ورود به اشتراک" : "Sign In";
        LoginRenewBtn.Content = fa ? "⚡ تمدید" : "⚡ Renew";
        LoginRetryBtn.Content = fa ? "↻ تلاش مجدد" : "↻ Retry";

        // Drawer Navigation
        NavHomeLabel.Text = fa ? "صفحه اصلی" : "Home";
        NavServersLabel.Text = fa ? "لیست سرورها" : "Locations";
        NavSplitLabel.Text = fa ? "اسپلیت تانلینگ" : "Split Tunneling";
        NavDevicesLabel.Text = fa ? "دستگاه‌های آنلاین" : "Active Devices";
        NavLogsLabel.Text = fa ? "لاگ زنده" : "Live Logs";
        NavSettingsLabel.Text = fa ? "تنظیمات" : "Settings";
        SidebarRenewBtn.Content = fa ? "⚡ تمدید اشتراک" : "⚡ Renew Plan";
        SidebarSupportBtn.Content = fa ? "💬 پشتیبانی مستقیم" : "💬 Support";
        SidebarSignOutBtn.Content = fa ? "خروج حساب" : "Sign Out";
        SidebarExitBtn.Content = fa ? "بستن برنامه" : "Exit";

        // Home
        EnableAdminTunPillBtn.Content = fa ? "🛡 فعال‌سازی تانل (Admin)" : "🛡 Enable TUN (Admin)";
        HomeBypassIranLabel.Text = fa ? "سایت ایران" : "Bypass Iran";
        HomeSplitQuickLabel.Text = fa ? "اسپلیت تانل" : "Split Tunnel";
        HomeRenewBtn.Content = fa ? "تمدید" : "Renew";

        // Servers Picker
        ServersHeaderTitle.Text = fa ? "انتخاب سرور" : "Locations";
        PingAllBtn.Content = fa ? "⚡ تست پینگ" : "⚡ Ping All";
        BestServerTitle.Text = fa ? "بهترین سرور خودکار" : "Best Location (Auto)";
        BestServerPill.Text = fa ? "خودکار" : "Auto";

        // Split Tunneling
        SplitPageTitle.Text = fa ? "اسپلیت تانلینگ" : "Split Tunneling";
        SplitPageSubtitle.Text = fa
            ? "تفکیک دقیق برنامه‌ها (TCP+UDP / دیسکورد) و سایت‌ها"
            : "Isolated per-app (TCP+UDP / Discord) & domain routing";
        ApplySplitReconnectBtn.Content = fa ? "✓ اعمال" : "✓ Apply";
        SplitTabAppsBtn.Content = fa ? "💻 برنامه‌ها (.exe)" : "💻 Apps (.exe)";
        SplitTabDomainsBtn.Content = fa ? "🌐 سایت‌ها و IP" : "🌐 Sites & IPs";
        SplitModeOffBtn.Content = fa ? "خاموش" : "Off";
        SplitModeBypassBtn.Content = fa ? "عبور مستقیم" : "Bypass";
        SplitModeProxyBtn.Content = fa ? "فقط انتخابی VPN" : "Only VPN";
        PresetDiscordBtn.Content = fa ? "🎙 + Discord (ویس + استریم)" : "🎙 + Discord (Voice + Stream)";
        BrowseExeBtn.Content = "+ .exe";
        SplitActivityHeader.Text = fa ? "📡 وضعیت تفکیک زنده" : "📡 Live Split Monitor";
        SplitActivityEmptyText.Text = fa
            ? "در حالت TUN ایزوله، فقط ترافیک TCP و UDP برنامه‌های انتخابی از تانل عبور می‌کند و سایر برنامه‌ها بدون مزاحمت کار می‌کنند."
            : "In Isolated TUN mode, only selected apps use TCP+UDP VPN while all other apps stay untouched.";

        SplitBypassIranTitle.Text = fa ? "🇮🇷 عبور مستقیم سایت‌های ایران" : "🇮🇷 Bypass Iranian Sites";
        SplitBypassIranSub.Text = fa
            ? "سایت‌های .ir و بانک‌ها بدون VPN باز می‌شوند"
            : ".ir domains & local banks connect directly";
        AddDirectDomainBtn.Content = fa ? "+ مستقیم (Direct)" : "+ Direct";
        AddProxyDomainBtn.Content = fa ? "+ از VPN (Proxy)" : "+ Force VPN";
        PresetAiDomainsBtn.Content = fa ? "+ هوش مصنوعی" : "+ AI Tools";
        PresetSocialDomainsBtn.Content = fa ? "+ یوتیوب/تلگرام" : "+ YouTube/TG";
        PresetIranBanksBtn.Content = fa ? "+ ایران (Direct)" : "+ Iran Sites";
        DomainRulesEmptyText.Text = fa
            ? "دامنه یا آی‌پی اختصاصی ثبت نشده است."
            : "No custom domain or IP rules added yet.";

        // Settings
        SettingsPageTitle.Text = fa ? "تنظیمات" : "Settings";
        SettingsEngineSection.Text = fa ? "حالت اتصال (TUN ایزوله / پروکسی)" : "Connection Mode (TUN / Proxy)";
        ModeTunBtn.Content = fa ? "🛡 TUN (ویس/UDP)" : "🛡 TUN (Voice/UDP)";
        ModeSysProxyBtn.Content = fa ? "🌐 System Proxy" : "🌐 System Proxy";
        SettingsEngineHint.Text = fa
            ? "حالت TUN ایزوله ترافیک TCP و UDP (ویس و استریم دیسکورد) را بدون تاثیر روی برنامه‌های دیگر منتقل می‌کند."
            : "Isolated TUN tunnels full TCP+UDP (Discord Voice & Streaming) without disturbing other apps.";
        SettingsRestartAdminBtn.Content = fa ? "🛡 اجرای مجدد با دسترسی مدیر (برای تانل)" : "🛡 Restart as Admin (Enable TUN)";
        SettingsBypassIranTitle.Text = fa ? "دور زدن سایت‌های ایران" : "Bypass Iran Sites & IPs";
        SettingsBypassIranSub.Text = fa ? "سایت‌های .ir و بانک‌ها مستقیم" : ".ir sites & local banks direct";
        SettingsAdBlockTitle.Text = fa ? "مسدودسازی تبلیغات (Ad Blocker)" : "Ad Blocker & Trackers";
        SettingsAdBlockSub.Text = fa ? "حذف تبلیغات سایت‌ها، پاپ‌آپ‌ها و ردیاب‌ها" : "Blocks web ads, popups & trackers";
        SettingsProxyPortsTitle.Text = fa ? "پورت پروکسی محلی" : "Local Proxy Ports";
        UpdateSplitModeGuideText();
        SettingsCopyPortsBtn.Content = fa ? "کپی SOCKS5" : "Copy SOCKS5";
        SettingsThemeLabel.Text = fa ? "حالت تاریک شیشه‌ای" : "Neo-Glass Dark Theme";
        SettingsStartupLabel.Text = fa ? "اجرا با شروع ویندوز" : "Launch on Windows Startup";
        SettingsLangBtn.Content = fa ? "🌐 تغییر زبان (English)" : "🌐 Switch Language (فارسی)";
        SettingsVersionLabel.Text = fa ? "نسخه برنامه" : "App Version";
        SettingsCheckUpdateBtn.Content = fa ? "⬇ آپدیت" : "⬇ Updates";

        // Logs & Modals
        LogsPageTitle.Text = fa ? "لاگ زنده سیستم" : "Live Core Logs";
        CopyLogsBtn.Content = fa ? "کپی" : "Copy";
        ClearLogsBtn.Content = fa ? "پاک" : "Clear";
        UpdateLaterBtn.Content = fa ? "بعداً" : "Later";
        UpdateDownloadBtn.Content = fa ? "دانلود و نصب" : "Download";
        AnnounceOkBtn.Content = fa ? "متوجه شدم" : "Got it";
        DeviceLimitCloseBtn.Content = fa ? "بستن" : "Close";
        DeviceLimitRetryBtn.Content = fa ? "بررسی مجدد" : "Retry";
    }

    private void AppendLog(string tag, string message, LogLevel level)
    {
        var entry = new LogEntry
        {
            Timestamp = DateTime.Now.ToString("HH:mm:ss"),
            Tag = tag,
            Message = message,
            Level = level
        };
        _logs.Add(entry);
        while (_logs.Count > 300) _logs.RemoveAt(0);
        if (LogsPage.Visibility == Visibility.Visible)
        {
            LogsScrollViewer?.ScrollToEnd();
        }
    }
}
