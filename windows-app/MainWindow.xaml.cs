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
using System.Windows.Shapes;
using System.Windows.Threading;
using GloryVpn.Windows.Models;
using GloryVpn.Windows.Services;
using Microsoft.Win32;
using WinForms = System.Windows.Forms;

namespace GloryVpn.Windows;

public partial class MainWindow : Window
{
    private readonly GloryStateStore _store;
    private readonly GloryCloudflareClient _api;
    private readonly SingBoxCoreManager _core;
    private readonly DispatcherTimer _tickTimer;
    private readonly SemaphoreSlim _vpnOpLock = new(1, 1);

    private PersistedState _state;
    private readonly ObservableCollection<ServerNode> _servers = new();
    private readonly ObservableCollection<AppSplitItem> _filteredApps = new();
    private readonly ObservableCollection<LogEntry> _logs = new();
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

        _store = new GloryStateStore();
        _api = new GloryCloudflareClient();
        _core = new SingBoxCoreManager(_store.DataDirectory);
        _core.CleanupStaleSystemProxyOnStartup();
        _state = _store.Load();

        var ver = Assembly.GetExecutingAssembly().GetName().Version;
        _appVersion = ver != null ? $"v{ver.Major}.{ver.Minor}.{ver.Build}" : "v2.0.0";
        _isPortable = File.Exists(System.IO.Path.Combine(AppContext.BaseDirectory, "portable.flag"));
        var portableTag = _isPortable ? "Portable" : "Installed";
        LoginVersionText.Text = $"{_appVersion} • {portableTag}";
        DrawerVersionText.Text = $"Glory VPN {_appVersion} • Windows ({portableTag})";
        SettingsVersionValue.Text = $"{_appVersion} ({portableTag})";

        ServersListControl.ItemsSource = _servers;
        SplitAppsListControl.ItemsSource = _filteredApps;
        LogsListControl.ItemsSource = _logs;

        // CRITICAL CRASH FIX: Always use non-blocking BeginInvoke (NEVER synchronous Invoke!)
        _core.LogReceived += (msg, lvl) => Dispatcher.BeginInvoke(() => AppendLog("CORE", msg, lvl));
        _core.CoreExited += reason => Dispatcher.BeginInvoke(() => OnCoreUnexpectedExit(reason));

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
        UpdateProxyModeButtons();
        SetupSystemTray();

        AppendLog("APP", $"Glory VPN Windows {_appVersion} ({portableTag}) initialized", LogLevel.Info);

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
            // Strip surrogate emoji characters and clamp cleanly to <= 58 chars (NotifyIcon max is 63)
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
            // Run on thread-pool thread so the WPF UI SynchronizationContext can NEVER deadlock on exit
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
                ? GloryJalaliCalendar.ToPersianDigits($"دستگاه‌های آنلاین: {_onlineCount} از {_maxDevices}")
                : $"Online devices: {_onlineCount}/{_maxDevices}");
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
            DrawerPresenceText.Text = string.Join("  •  ", parts);
            DrawerPresenceText.Visibility = Visibility.Visible;
        }
        else
        {
            DrawerPresenceText.Visibility = Visibility.Collapsed;
        }

        DrawerManageDevicesBtn.Visibility = (_onlineCount > 0 || _maxDevices > 0 || (_lastPresenceResult?.ActiveDevices.Count ?? 0) > 0)
            ? Visibility.Visible
            : Visibility.Collapsed;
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

        DeviceLimitItemsControl.ItemsSource = decorated;
        if (decorated.Count > 0)
        {
            DeviceLimitEmptyText.Visibility = Visibility.Collapsed;
        }
        else
        {
            DeviceLimitEmptyText.Text = !string.IsNullOrWhiteSpace(res.ClientIp)
                ? $"IP: {res.ClientIp}"
                : (fa ? "اطلاعات جزئی دستگاهی ثبت نشده است." : "No active device details reported yet.");
            DeviceLimitEmptyText.Visibility = Visibility.Visible;
        }

        DeviceLimitModalOverlay.Visibility = Visibility.Visible;
    }

    private async void OpenManageDevices_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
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
    }

    private async void KickDevice_Click(object sender, RoutedEventArgs e)
    {
        var sub = _state.Subscription;
        if (sub == null || sender is not FrameworkElement { Tag: string targetId } || string.IsNullOrWhiteSpace(targetId))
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

    private void DismissDeviceLimit_Click(object sender, RoutedEventArgs e) =>
        DeviceLimitModalOverlay.Visibility = Visibility.Collapsed;

    private async void RetryPresenceCheck_Click(object sender, RoutedEventArgs e)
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
        UpdateProgressPanel.Visibility = Visibility.Collapsed;
        UpdateDownloadBtn.IsEnabled = true;
        UpdateModalOverlay.Visibility = Visibility.Visible;
    }

    private async void CheckUpdateManual_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
        await CheckServerMetaAsync(null, null, userInitiated: true);
    }

    private void DismissUpdateModal_Click(object sender, RoutedEventArgs e)
    {
        _updateDownloadCts?.Cancel();
        UpdateModalOverlay.Visibility = Visibility.Collapsed;
    }

    private async void StartInAppUpdate_Click(object sender, RoutedEventArgs e)
    {
        if (_pendingUpdate == null) return;
        UpdateDownloadBtn.IsEnabled = false;
        UpdateProgressPanel.Visibility = Visibility.Visible;
        UpdateProgressBar.Value = 0;
        UpdateProgressPercent.Text = "0%";
        UpdateProgressStatus.Text = _state.IsPersian ? "در حال دانلود فایل آپدیت..." : "Downloading update package...";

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
                UpdateProgressBar.Value = p.Percent;
                UpdateProgressPercent.Text = $"{p.Percent:F0}%";
                var dlFmt = GloryJalaliCalendar.FormatBytes(p.Downloaded, _state.IsPersian);
                var totFmt = p.Total > 0 ? GloryJalaliCalendar.FormatBytes(p.Total, _state.IsPersian) : "...";
                UpdateProgressStatus.Text = _state.IsPersian
                    ? $"در حال دانلود: {dlFmt} از {totFmt}"
                    : $"Downloading: {dlFmt} / {totFmt}";
            });

            await _api.DownloadFileWithProgressAsync(_pendingUpdate.DownloadUrl, targetFile, progress, _updateDownloadCts.Token);

            UpdateProgressStatus.Text = _state.IsPersian ? "دانلود کامل شد! در حال اجرای نصب‌کننده..." : "Download complete! Launching installer...";
            AppendLog("UPDATE", $"Downloaded update to {targetFile}", LogLevel.Success);

            // Disconnect cleanly & notify panel offline before launching installer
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
            UpdateProgressPanel.Visibility = Visibility.Collapsed;
        }
        catch (Exception ex)
        {
            UpdateDownloadBtn.IsEnabled = true;
            UpdateProgressStatus.Text = _state.IsPersian ? $"خطا در دانلود: {ex.Message}" : $"Download failed: {ex.Message}";
            AppendLog("UPDATE", $"Update download error: {ex.Message}", LogLevel.Error);
        }
    }

    private void ShowOneTimeAnnouncement(ServerAnnouncementInfo announcement)
    {
        _activeAnnouncement = announcement;
        // Mark as seen immediately so it is guaranteed NEVER to repeat on next launch
        if (!_state.SeenAnnouncementIds.Contains(announcement.Id, StringComparer.Ordinal))
        {
            _state.SeenAnnouncementIds.Add(announcement.Id);
            if (_state.SeenAnnouncementIds.Count > 100)
                _state.SeenAnnouncementIds.RemoveRange(0, _state.SeenAnnouncementIds.Count - 100);
            _store.Save(_state);
        }

        AnnounceModalTitle.Text = string.IsNullOrWhiteSpace(announcement.Title)
            ? (_state.IsPersian ? "📢 اطلاعیه جدید" : "📢 Announcement")
            : announcement.Title;
        AnnounceModalBody.Text = announcement.Body;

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

    private void AnnouncementAction_Click(object sender, RoutedEventArgs e)
    {
        var url = _activeAnnouncement?.ActionUrl;
        if (GloryCloudflareClient.IsSafeHttpsPublicUrl(url))
        {
            try { Process.Start(new ProcessStartInfo(url!) { UseShellExecute = true }); } catch { }
        }
        AnnouncementModalOverlay.Visibility = Visibility.Collapsed;
    }

    private void DismissAnnouncement_Click(object sender, RoutedEventArgs e) =>
        AnnouncementModalOverlay.Visibility = Visibility.Collapsed;

    // ==================== SESSION & CLOUDFLARE PANEL ====================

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

        // Strict pre-entry gate: ALWAYS stay on LoginView until online verification succeeds!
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

            // Always persist the user's link so it is NEVER lost on offline/expiry/quota errors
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
                AppendLog("AUTH", $"Verified online as {res.Subscription.Username} ({_servers.Count} servers)", LogLevel.Success);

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
                // Clear active servers/session ONLY — NEVER erase LastSubscriptionUrl or LoginLinkBox!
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
                // Strict offline block: NEVER enter dashboard offline; stay on Login with link intact!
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

    // ==================== CRASH-FREE CONNECTION & TUN CORE ====================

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

    private async void BestServerConnect_Click(object sender, MouseButtonEventArgs e) => await ConnectBestServerAsync();

    private async Task ConnectBestServerAsync()
    {
        if (_servers.Count == 0) return;
        _state.AutoBestServer = true;
        _store.Save(_state);

        if (_servers.All(s => !s.PingMs.HasValue || s.PingMs.Value < 0))
        {
            await TestAllPingsAsync(autoSelectFastest: true);
        }

        var fastest = _servers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault()
                      ?? _servers.FirstOrDefault();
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
            // Local quota pre-check
            if (_state.Subscription is { IsUnlimitedQuota: false } sub)
            {
                var effective = sub.UsedBytes + _state.PendingTxBytes + _state.PendingRxBytes;
                if (sub.TotalBytes > 0 && effective >= sub.TotalBytes)
                {
                    ShowBanner(_state.IsPersian ? "حجم اشتراک شما به پایان رسیده است." : "Your subscription quota is exhausted.", isError: true);
                    return;
                }
            }

            // Skip blocking presence round-trip when rapidly switching between servers while already connected
            if (!_isConnected || _offlineSentWhileHidden)
            {
                _offlineSentWhileHidden = false;
                var allowed = await ReportPresenceAsync("online", forceShowLimitModal: true);
                if (!allowed || _isDeviceLimitBlocked) return;
            }

            _tickTimer.Stop();
            _isConnecting = true;
            _isConnected = false;
            UpdateConnectionUi();
            AppendLog("VPN", $"Connecting to {node.Remark} [{node.Protocol}/{node.Network}/{node.Security}]...", LogLevel.Info);

            var (ok, error) = await _core.StartAsync(
                node: node,
                bypassIran: _state.BypassIran,
                splitMode: _state.SplitMode,
                splitProcesses: _state.SplitProcesses,
                discordVoiceBoost: _state.DiscordVoiceBoost,
                proxyMode: _state.ProxyMode
            );

            _isConnecting = false;
            if (ok)
            {
                _isConnected = true;
                _connectedSinceUtc = DateTimeOffset.UtcNow;
                _sessionTrafficBytes = 0;
                _tickTimer.Start();
                if (_core.DidAutoFallback && !string.IsNullOrWhiteSpace(_core.AutoFallbackNotice))
                {
                    ShowBanner(_core.AutoFallbackNotice!, isError: false);
                }
                else
                {
                    DismissBanner();
                }
                UpdateConnectionUi();

                // Notify panel that VPN is actively connected + verify real end-to-end tunnel latency
                _ = ReportPresenceAsync("online", forceShowLimitModal: false);
                _ = VerifyRealTunnelConnectivityAsync(node);
            }
            else
            {
                _isConnected = false;
                UpdateConnectionUi();
                ShowBanner(error ?? (_state.IsPersian ? "خطا در برقراری اتصال" : "Connection failed"), isError: true);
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
        await Task.Delay(1200);
        if (!_isConnected) return;
        var (delay, probeErr) = await _core.TestRealTunnelDelayAsync();
        if (!_isConnected) return;

        if (delay > 0)
        {
            AppendLog("TEST", $"Real tunnel check OK -> {node.Remark} [{_core.ActiveEngineLabel}] ({delay} ms)", LogLevel.Success);
            ConnServerSubtitle.Text = $"{node.Remark}  •  ✓ {delay} ms";
            return;
        }

        // If TUN failed to pass traffic while underlying Xray/proxy works, auto-fallback to System Proxy!
        if (_core.ActiveProxyMode == WindowsProxyMode.Tun)
        {
            var (fallbackOk, fallbackNotice) = await _core.FallbackToSystemProxyIfTunAsync();
            if (fallbackOk && _isConnected)
            {
                UpdateConnectionUi();
                if (!string.IsNullOrWhiteSpace(fallbackNotice))
                {
                    ShowBanner(fallbackNotice, isError: false);
                }
                var (retryDelay, _) = await _core.TestRealTunnelDelayAsync();
                if (retryDelay > 0 && _isConnected)
                {
                    AppendLog("TEST", $"Fallback System Proxy check OK -> {node.Remark} ({retryDelay} ms)", LogLevel.Success);
                    ConnServerSubtitle.Text = $"{node.Remark}  •  ✓ {retryDelay} ms";
                    return;
                }
            }
        }

        var reasonSuffix = string.IsNullOrWhiteSpace(probeErr) ? string.Empty : $" ({probeErr})";
        AppendLog("TEST", $"Tunnel started but no internet response from {node.Remark}{reasonSuffix}", LogLevel.Warn);
        ShowBanner(_state.IsPersian
            ? $"اتصال به «{node.Remark}» برقرار شد ولی پاسخی از اینترنت نیامد{reasonSuffix}. سرور دیگری را امتحان کنید یا بخش لاگ را ببینید."
            : $"Connected to {node.Remark}, but remote server did not respond{reasonSuffix}.", isError: true);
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
            UpdateConnectionUi();

            await _core.StopAsync();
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
        UpdateConnectionUi();
        if (!string.IsNullOrWhiteSpace(reason))
        {
            AppendLog("CORE", reason, LogLevel.Error);
            ShowBanner(reason, isError: true);
        }
        _ = SyncPendingTrafficToPanelAsync(force: true);
        _ = ReportPresenceAsync("offline", forceShowLimitModal: false);
    }

    // ==================== 1-SECOND TICK, HEARTBEAT & CLOUDFLARE FREE KV-FRIENDLY TRAFFIC SYNC ====================

    private async Task OnSecondTickAsync()
    {
        if (!_isConnected) return;

        var secs = (long)Math.Max(0, (DateTimeOffset.UtcNow - _connectedSinceUtc).TotalSeconds);
        TimerValueText.Text = GloryJalaliCalendar.FormatElapsed(secs, _state.IsPersian);

        var sample = await _core.SampleTrafficAsync();
        DownSpeedText.Text = GloryJalaliCalendar.FormatSpeed(sample.DownloadBytesPerSec, _state.IsPersian);
        UpSpeedText.Text = GloryJalaliCalendar.FormatSpeed(sample.UploadBytesPerSec, _state.IsPersian);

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

        // Local 1-second quota cutoff (ZERO KV writes!)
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

        // Presence heartbeat every 4 minutes while connected
        if (now - _lastPresenceMs >= 4L * 60_000L)
        {
            _ = ReportPresenceAsync("heartbeat", forceShowLimitModal: true);
        }

        // Cloudflare Free KV-friendly traffic batching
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

    // ==================== AUTO-PING & PIN FAVORITE SERVERS ====================

    private async void PingAll_Click(object sender, RoutedEventArgs e) => await TestAllPingsAsync(autoSelectFastest: false);

    private async Task TestAllPingsAsync(bool autoSelectFastest)
    {
        if (_isTestingPings || _servers.Count == 0) return;
        _isTestingPings = true;
        PingAllBtn.IsEnabled = false;
        _pingCts?.Cancel();
        _pingCts?.Dispose();
        _pingCts = new CancellationTokenSource();
        var ct = _pingCts.Token;
        AppendLog("PING", $"Testing latency for {_servers.Count} servers...", LogLevel.Info);

        try
        {
            var snapshot = _servers.ToList();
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
                    var fastest = _servers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault();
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
        _servers.Clear();
        foreach (var n in nodes)
        {
            n.IsPinned = pinnedSet.Contains(n.PinKey);
            n.IsSelected = n.Id == _state.SelectedServerId;
            _servers.Add(n);
        }
        if (_servers.Count > 0 && _servers.All(s => !s.IsSelected))
        {
            _servers[0].IsSelected = true;
            _state.SelectedServerId = _servers[0].Id;
        }
        SortServersByPinnedAndPing();
        ServersCountText.Text = _state.IsPersian
            ? GloryJalaliCalendar.ToPersianDigits(_servers.Count.ToString())
            : _servers.Count.ToString();
        UpdateBestServerCard();
        UpdateConnectionUi();
    }

    private void SortServersByPinnedAndPing()
    {
        var sorted = _servers
            .OrderByDescending(s => s.IsPinned)
            .ThenBy(s => s.PingMs is > 0 ? 0 : (s.PingMs == null ? 1 : 2))
            .ThenBy(s => s.PingMs is > 0 ? s.PingMs.Value : int.MaxValue)
            .ToList();

        var fastestId = sorted.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault()?.Id;
        _servers.Clear();
        foreach (var s in sorted)
        {
            s.IsFastest = fastestId != null && s.Id == fastestId;
            _servers.Add(s);
        }
    }

    private void SelectServer(ServerNode node)
    {
        foreach (var s in _servers) s.IsSelected = s.Id == node.Id;
        _state.SelectedServerId = node.Id;
        _store.Save(_state);
        UpdateConnectionUi();
    }

    private ServerNode? GetSelectedServer() =>
        _servers.FirstOrDefault(s => s.IsSelected) ?? _servers.FirstOrDefault();

    private async void ServerRow_Click(object sender, MouseButtonEventArgs e)
    {
        try
        {
            if (sender is FrameworkElement { Tag: ServerNode node })
            {
                var wasConnected = _isConnected;
                SelectServer(node);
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

    // ==================== PRO SPLIT TUNNELING (DISCORD VOICE + GO LIVE + TELEGRAM) ====================

    private async void LoadSplitTunnelApps()
    {
        if (_isScanningApps) return;
        _isScanningApps = true;
        try
        {
            UpdateSplitModeButtons();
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

    private void SplitAppItemToggle_Click(object sender, RoutedEventArgs e) => SaveSelectedSplitProcesses();

    private void SaveSelectedSplitProcesses()
    {
        _state.SplitProcesses = _allScannedApps
            .Where(a => a.IsSelected)
            .Select(a => a.ProcessName)
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
        _store.Save(_state);
    }

    private void SetSplitModeOff_Click(object sender, RoutedEventArgs e)
    {
        _state.SplitMode = SplitTunnelMode.Off;
        _store.Save(_state);
        UpdateSplitModeButtons();
    }

    private void SetSplitModeProxy_Click(object sender, RoutedEventArgs e)
    {
        _state.SplitMode = SplitTunnelMode.ProxySelected;
        _store.Save(_state);
        UpdateSplitModeButtons();
    }

    private void SetSplitModeBypass_Click(object sender, RoutedEventArgs e)
    {
        _state.SplitMode = SplitTunnelMode.BypassSelected;
        _store.Save(_state);
        UpdateSplitModeButtons();
    }

    private void UpdateSplitModeButtons()
    {
        var accent = (System.Windows.Media.Brush)FindResource("AccentBrush");
        var elevated = (System.Windows.Media.Brush)FindResource("ElevatedBrush");
        var white = System.Windows.Media.Brushes.White;
        var primary = (System.Windows.Media.Brush)FindResource("TextPrimaryBrush");

        void StyleBtn(System.Windows.Controls.Button btn, bool active)
        {
            btn.Background = active ? accent : elevated;
            btn.Foreground = active ? white : primary;
        }

        StyleBtn(SplitModeOffBtn, _state.SplitMode == SplitTunnelMode.Off);
        StyleBtn(SplitModeProxyBtn, _state.SplitMode == SplitTunnelMode.ProxySelected);
        StyleBtn(SplitModeBypassBtn, _state.SplitMode == SplitTunnelMode.BypassSelected);
    }

    private void DiscordBoostToggle_Click(object sender, RoutedEventArgs e)
    {
        _state.DiscordVoiceBoost = DiscordBoostToggle.IsChecked == true;
        _store.Save(_state);
    }

    private void PresetDiscord_Click(object sender, RoutedEventArgs e)
    {
        AddPresetProcesses(["Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe"], autoEnableProxyMode: true);
        _state.DiscordVoiceBoost = true;
        DiscordBoostToggle.IsChecked = true;
        _store.Save(_state);
        ShowBanner(_state.IsPersian
            ? "پریست حرفه‌ای Discord (صدا + لایو + Full-Cone UDP) فعال شد. روی «اعمال تغییرات» بزنید."
            : "Discord Pro Preset (Voice + Go Live + Full-Cone UDP) enabled. Click Apply Changes.", isError: false);
    }

    private void PresetTelegram_Click(object sender, RoutedEventArgs e) =>
        AddPresetProcesses(["Telegram.exe"], autoEnableProxyMode: false);

    private void PresetBrowsers_Click(object sender, RoutedEventArgs e) =>
        AddPresetProcesses(["chrome.exe", "msedge.exe", "firefox.exe", "brave.exe"], autoEnableProxyMode: false);

    private void PresetSteam_Click(object sender, RoutedEventArgs e) =>
        AddPresetProcesses(["steam.exe"], autoEnableProxyMode: false);

    private void AddPresetProcesses(string[] procs, bool autoEnableProxyMode)
    {
        if (autoEnableProxyMode && _state.SplitMode == SplitTunnelMode.Off)
        {
            _state.SplitMode = SplitTunnelMode.ProxySelected;
            UpdateSplitModeButtons();
        }
        foreach (var p in procs)
        {
            if (!_state.SplitProcesses.Contains(p, StringComparer.OrdinalIgnoreCase))
                _state.SplitProcesses.Add(p);
        }
        _store.Save(_state);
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
            var exeName = System.IO.Path.GetFileName(dlg.FileName);
            if (!string.IsNullOrWhiteSpace(exeName))
            {
                if (!_state.SplitProcesses.Contains(exeName, StringComparer.OrdinalIgnoreCase))
                    _state.SplitProcesses.Add(exeName);
                _store.Save(_state);
                LoadSplitTunnelApps();
            }
        }
    }

    private void RescanApps_Click(object sender, RoutedEventArgs e) => LoadSplitTunnelApps();

    private async void ApplySplitChanges_Click(object sender, RoutedEventArgs e)
    {
        ApplySplitReconnectBtn.IsEnabled = false;
        try
        {
            SaveSelectedSplitProcesses();
            AppendLog("SPLIT", $"Saved Split Tunneling mode={_state.SplitMode} ({_state.SplitProcesses.Count} apps, DiscordBoost={_state.DiscordVoiceBoost})", LogLevel.Success);
            if (_isConnected && GetSelectedServer() is { } current)
            {
                await ConnectToServerAsync(current);
                ShowBanner(_state.IsPersian ? "تنظیمات اسپلیت تانلینگ روی اتصال فعال اعمال شد." : "Split Tunneling applied to active tunnel.", isError: false);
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

    // ==================== DRAWER, SETTINGS, NAVIGATION & LOGS ====================

    private async void BypassIranToggle_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            _state.BypassIran = DrawerBypassIranToggle.IsChecked == true;
            _store.Save(_state);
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

    private async void SetProxyModeTun_Click(object sender, RoutedEventArgs e) =>
        await SetProxyModeAsync(WindowsProxyMode.Tun);

    private async void SetProxyModeSys_Click(object sender, RoutedEventArgs e) =>
        await SetProxyModeAsync(WindowsProxyMode.SystemProxy);

    private async Task SetProxyModeAsync(WindowsProxyMode mode)
    {
        if (_state.ProxyMode == mode) return;
        _state.ProxyMode = mode;
        _store.Save(_state);
        UpdateProxyModeButtons();
        AppendLog("MODE", $"Connection mode switched to {mode}", LogLevel.Info);

        if (_isConnected && GetSelectedServer() is { } current)
        {
            await ConnectToServerAsync(current);
        }
        else
        {
            UpdateConnectionUi();
        }
    }

    private void UpdateProxyModeButtons()
    {
        try
        {
            var accent = (System.Windows.Media.Brush)FindResource("AccentBrush");
            var elevated = (System.Windows.Media.Brush)FindResource("ElevatedBrush");
            var white = System.Windows.Media.Brushes.White;
            var primary = (System.Windows.Media.Brush)FindResource("TextPrimaryBrush");

            void StyleBtn(System.Windows.Controls.Button btn, bool active)
            {
                btn.Background = active ? accent : elevated;
                btn.Foreground = active ? white : primary;
            }

            var isTun = _state.ProxyMode == WindowsProxyMode.Tun;
            StyleBtn(ProxyModeTunBtn, isTun);
            StyleBtn(ProxyModeSysBtn, !isTun);
            StyleBtn(SettingsProxyModeTunBtn, isTun);
            StyleBtn(SettingsProxyModeSysBtn, !isTun);
        }
        catch { }
    }

    private void OpenRenewUrl_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
        var sub = _state.Subscription;
        var url = !string.IsNullOrWhiteSpace(sub?.RenewUrl) ? sub!.RenewUrl : sub?.SupportUrl;
        if (GloryCloudflareClient.IsSafeHttpsPublicUrl(url))
        {
            try { Process.Start(new ProcessStartInfo(url!) { UseShellExecute = true }); } catch { }
        }
    }

    private void OpenSupportUrl_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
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
        UpdateSplitModeButtons();
        UpdateProxyModeButtons();
        UpdateConnectionUi();
    }

    private void ToggleLang_Click(object sender, RoutedEventArgs e)
    {
        _state.IsPersian = !_state.IsPersian;
        _store.Save(_state);
        ApplyLanguageStrings();
        UpdateSubscriptionWidgets();
        UpdatePresenceBadge();
        UpdateBestServerCard();
        UpdateConnectionUi();
    }

    private void StartupToggle_Click(object sender, RoutedEventArgs e)
    {
        _state.LaunchOnStartup = DrawerStartupToggle.IsChecked == true;
        GloryStateStore.SetLaunchOnStartup(_state.LaunchOnStartup);
        _store.Save(_state);
    }

    private async void SignOut_Click(object sender, RoutedEventArgs e)
    {
        var confirm = System.Windows.MessageBox.Show(
            _state.IsPersian ? "آیا می‌خواهید از حساب اشتراک خود خارج شوید؟" : "Sign out of your current subscription?",
            "Glory VPN",
            MessageBoxButton.YesNo,
            MessageBoxImage.Question
        );
        if (confirm != MessageBoxResult.Yes) return;

        await DisconnectAsync(sendOfflinePresence: true);
        DrawerOverlay.Visibility = Visibility.Collapsed;
        _state.Subscription = null;
        _state.LastSubscriptionUrl = string.Empty;
        _state.CachedRenewUrl = string.Empty;
        _state.CachedSupportUrl = string.Empty;
        _state.CachedServers.Clear();
        _state.SelectedServerId = null;
        _store.Save(_state);
        _servers.Clear();
        _loginRenewUrl = null;
        LoginLinkBox.Text = string.Empty;
        LoginErrorBorder.Visibility = Visibility.Collapsed;
        ShowLoginView();
    }

    private void OpenDrawer_Click(object sender, RoutedEventArgs e)
    {
        UpdateSubscriptionWidgets();
        UpdatePresenceBadge();
        SyncSettingsTogglesToUi();
        DrawerOverlay.Visibility = Visibility.Visible;
    }

    private void CloseDrawer_Click(object sender, RoutedEventArgs e) => DrawerOverlay.Visibility = Visibility.Collapsed;
    private void BackdropCloseDrawer_Click(object sender, MouseButtonEventArgs e) => DrawerOverlay.Visibility = Visibility.Collapsed;

    private void NavHome_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
        ShowSubPage(HomePage);
    }

    private void NavSettings_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
        SyncSettingsTogglesToUi();
        ShowSubPage(SettingsPage);
    }

    private void NavSplit_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
        LoadSplitTunnelApps();
        ShowSubPage(SplitTunnelPage);
    }

    private void NavLogs_Click(object sender, RoutedEventArgs e)
    {
        DrawerOverlay.Visibility = Visibility.Collapsed;
        ShowSubPage(LogsPage);
    }

    private void BackToHome_Click(object sender, RoutedEventArgs e) => ShowSubPage(HomePage);

    private void ShowSubPage(UIElement active)
    {
        HomePage.Visibility = active == HomePage ? Visibility.Visible : Visibility.Collapsed;
        SplitTunnelPage.Visibility = active == SplitTunnelPage ? Visibility.Visible : Visibility.Collapsed;
        LogsPage.Visibility = active == LogsPage ? Visibility.Visible : Visibility.Collapsed;
        SettingsPage.Visibility = active == SettingsPage ? Visibility.Visible : Visibility.Collapsed;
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
        LoginView.Visibility = Visibility.Visible;
        DashboardShell.Visibility = Visibility.Collapsed;
        DrawerMenuBtn.Visibility = Visibility.Collapsed;
        RefreshSubTopBtn.Visibility = Visibility.Collapsed;
        TitleStatusPill.Visibility = Visibility.Collapsed;
        if (!string.IsNullOrWhiteSpace(error))
        {
            ShowLoginStatusCard(SubscriptionCheckFailureKind.InvalidLink, error, ResolveBestRenewUrl(null, null));
        }
    }

    private void ShowDashboardView()
    {
        LoginView.Visibility = Visibility.Collapsed;
        DashboardShell.Visibility = Visibility.Visible;
        DrawerMenuBtn.Visibility = Visibility.Visible;
        RefreshSubTopBtn.Visibility = Visibility.Visible;
        TitleStatusPill.Visibility = Visibility.Visible;
        ShowSubPage(HomePage);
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
        DrawerBypassIranToggle.IsChecked = _state.BypassIran;
        DrawerThemeToggle.IsChecked = _state.IsDark;
        DrawerStartupToggle.IsChecked = _state.LaunchOnStartup;
        DiscordBoostToggle.IsChecked = _state.DiscordVoiceBoost;
        ThemeTopIcon.Text = _state.IsDark ? "☀" : "🌙";
    }

    private void UpdateSubscriptionWidgets()
    {
        var sub = _state.Subscription;
        if (sub == null) return;
        var fa = _state.IsPersian;

        HomeSubUserText.Text = sub.Username;
        DrawerUserName.Text = sub.Username;
        DrawerBrandSub.Text = sub.BrandName;

        var expDate = GloryJalaliCalendar.FormatExpireDate(sub.ExpireAtMs, fa);
        var remDuration = GloryJalaliCalendar.FormatRemainingDuration(sub.ExpireAtMs, sub.DaysLeft, fa);
        HomeExpireValue.Text = expDate;
        HomeSubRemainText.Text = remDuration;
        DrawerExpireText.Text = fa ? $"انقضا: {expDate} ({remDuration})" : $"Expires: {expDate} ({remDuration})";

        var effectiveUsed = sub.UsedBytes + _state.PendingTxBytes + _state.PendingRxBytes;
        var quotaStr = GloryJalaliCalendar.FormatQuotaRatio(effectiveUsed, sub.TotalBytes, sub.IsUnlimitedQuota, fa);
        HomeQuotaValue.Text = quotaStr;
        DrawerQuotaText.Text = fa ? $"حجم: {quotaStr}" : $"Quota: {quotaStr}";
        var quotaPct = 0.0;
        if (sub.IsUnlimitedQuota)
        {
            HomeQuotaProgress.Value = 0;
        }
        else
        {
            quotaPct = sub.TotalBytes > 0 ? Math.Clamp(effectiveUsed * 100.0 / sub.TotalBytes, 0, 100) : 0;
            HomeQuotaProgress.Value = quotaPct;
        }

        var hasRenew = GloryCloudflareClient.IsSafeHttpsPublicUrl(sub.RenewUrl);
        var hasSupport = GloryCloudflareClient.IsSafeHttpsPublicUrl(sub.SupportUrl);
        DrawerRenewBtn.Visibility = hasRenew ? Visibility.Visible : Visibility.Collapsed;
        DrawerSupportBtn.Visibility = hasSupport ? Visibility.Visible : Visibility.Collapsed;

        var lowQuota = !sub.IsUnlimitedQuota && quotaPct >= 80.0;
        var lowDays = sub.DaysLeft is >= 0 and <= 3 && (sub.ExpireAtMs > 0 || sub.DaysLeft < 999);
        if ((lowQuota || lowDays) && (hasRenew || hasSupport))
        {
            HomeRenewBannerText.Text = lowQuota
                ? (fa ? "حجم اشتراک شما کمتر از ۲۰٪ مانده است" : "Less than 20% of your data quota remains")
                : (fa ? "زمان اشتراک شما رو به اتمام است" : "Your subscription expires soon");
            HomeRenewBanner.Visibility = Visibility.Visible;
        }
        else
        {
            HomeRenewBanner.Visibility = Visibility.Collapsed;
        }
    }

    private void UpdateBestServerCard()
    {
        var fastest = _servers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault();
        BestServerSubtitle.Text = fastest != null
            ? $"{fastest.Remark} • {fastest.PingDisplay}"
            : (_state.IsPersian ? "کمترین پینگ به‌صورت خودکار انتخاب می‌شود" : "Automatically picks lowest-latency server");
    }

    private void UpdateConnectionUi()
    {
        var fa = _state.IsPersian;
        var selected = GetSelectedServer();
        ConnServerSubtitle.Text = selected?.Remark ?? (fa ? "سروری انتخاب نشده" : "No server selected");

        var accent = (System.Windows.Media.Brush)FindResource("AccentBrush");
        var emerald = (System.Windows.Media.Brush)FindResource("EmeraldBrush");
        var warning = (System.Windows.Media.Brush)FindResource("WarningBrush");
        var muted = (System.Windows.Media.Brush)FindResource("TextMutedBrush");

        if (_isConnecting)
        {
            ConnStateTitle.Text = fa ? "در حال اتصال..." : "Connecting...";
            TitleStatusText.Text = fa ? "در حال اتصال" : "Connecting";
            TitleStatusText.Foreground = warning;
            SetPowerButtonVisual(warning, fa ? "صبر کنید" : "Wait");
            SetTrayTooltipSafe("Glory VPN - Connecting...");
        }
        else if (_isConnected)
        {
            var modeTag = _core.ActiveEngineLabel;
            ConnStateTitle.Text = fa ? $"متصل و ایمن ({modeTag})" : $"Connected & Protected ({modeTag})";
            TitleStatusText.Text = fa ? $"متصل ({modeTag})" : $"Connected ({modeTag})";
            TitleStatusText.Foreground = emerald;
            SetPowerButtonVisual(emerald, fa ? "قطع" : "Stop");
            SetTrayTooltipSafe($"Glory VPN - Connected ({selected?.Remark ?? modeTag})");
        }
        else
        {
            ConnStateTitle.Text = fa ? "قطع است" : "Disconnected";
            TitleStatusText.Text = fa ? "آفلاین" : "Offline";
            TitleStatusText.Foreground = muted;
            SetPowerButtonVisual(accent, fa ? "اتصال" : "Connect");
            SetTrayTooltipSafe("Glory VPN - Offline");
        }
    }

    private void SetPowerButtonVisual(System.Windows.Media.Brush color, string subLabel)
    {
        try
        {
            if (ConnectPowerBtn.Template == null) ConnectPowerBtn.ApplyTemplate();
            var tpl = ConnectPowerBtn.Template;
            if (tpl == null) return;
            if (tpl.FindName("InnerCircle", ConnectPowerBtn) is Ellipse inner)
                inner.Fill = color;
            if (tpl.FindName("OuterRing", ConnectPowerBtn) is Ellipse outer)
                outer.Stroke = color;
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

        PasteLinkBtn.Content = fa ? "جای‌گذاری" : "Paste";
        SignInBtn.Content = fa ? "ورود به اشتراک" : "Sign In";
        LoginRenewBtn.Content = fa ? "⚡ تمدید اشتراک" : "⚡ Renew Plan";
        LoginRetryBtn.Content = fa ? "↻ تلاش مجدد" : "↻ Retry";
        TimerCaption.Text = fa ? "مدت" : "Duration";
        DownCaption.Text = fa ? "↓ دانلود" : "↓ Down";
        UpCaption.Text = fa ? "↑ آپلود" : "↑ Up";
        BestServerTitle.Text = fa ? "⚡ اتصال هوشمند به بهترین سرور" : "⚡ Smart Connect Best Server";
        BestServerPill.Text = fa ? "بهترین" : "Best";
        HomeExpireLabel.Text = fa ? "تاریخ انقضا:" : "Expires:";
        HomeQuotaLabel.Text = fa ? "حجم مصرفی:" : "Data Usage:";
        ServersHeaderTitle.Text = fa ? "سرورهای اشتراک" : "Subscription Servers";
        PingAllBtn.Content = fa ? "⚡ تست پینگ همه" : "⚡ Ping All";

        ProxyModeTunBtn.Content = fa ? "🛡 حالت TUN" : "🛡 TUN Mode";
        ProxyModeSysBtn.Content = fa ? "🌐 پروکسی سیستم" : "🌐 System Proxy";
        SettingsProxyModeTitle.Text = fa ? "حالت اتصال ویندوز (TUN / System Proxy)" : "Windows Connection Mode (TUN / System Proxy)";
        SettingsProxyModeDesc.Text = fa
            ? "حالت TUN تمام دستگاه و Discord Voice را پوشش می‌دهد؛ حالت System Proxy بدون نیاز به درایور Wintun برای مرورگرها و تلگرام عالی است."
            : "TUN routes all apps & Discord Voice; System Proxy works without Wintun driver for browsers & Telegram.";
        SettingsProxyModeTunBtn.Content = fa ? "🛡 حالت TUN (کل سیستم)" : "🛡 TUN Mode (Full Device)";
        SettingsProxyModeSysBtn.Content = fa ? "🌐 حالت System Proxy" : "🌐 System Proxy Mode";
        HomeRenewBtn.Content = fa ? "تمدید اشتراک" : "Renew Plan";

        NavHomeBtn.Content = fa ? "🏠  صفحه اصلی" : "🏠  Dashboard";
        NavSettingsBtn.Content = fa ? "⚙  تنظیمات" : "⚙  Settings";
        DrawerManageDevicesBtn.Content = fa ? "📱  مدیریت دستگاه‌های آنلاین" : "📱  Manage Active Devices";
        DrawerRenewBtn.Content = fa ? "⚡  تمدید اشتراک" : "⚡  Renew Subscription";
        DrawerSupportBtn.Content = fa ? "💬  پشتیبانی مستقیم" : "💬  Direct Support";
        SettingsPageTitle.Text = fa ? "تنظیمات" : "Settings";
        SettingsPageSubtitle.Text = fa
            ? "مدیریت مسیریابی، ابزارها، ظاهر و بروزرسانی برنامه"
            : "Manage routing, tools, appearance & updates";
        SettingsRoutingSection.Text = fa ? "مسیریابی و ابزارها" : "Routing & Tools";
        SettingsAppearanceSection.Text = fa ? "ظاهر و سیستم" : "Appearance & System";
        SettingsAboutSection.Text = fa ? "بروزرسانی و درباره برنامه" : "Updates & About";
        SettingsVersionLabel.Text = fa ? "نسخه برنامه" : "App Version";
        NavSplitBtn.Content = fa ? "🔀  اسپلیت تانلینگ (Discord Pro)" : "🔀  Split Tunneling (Discord Pro)";
        NavLogsBtn.Content = fa ? "📜  لاگ زنده و عیب‌یابی" : "📜  Live Diagnostics Logs";
        DrawerBypassIranTitle.Text = fa ? "دور زدن سایت‌ها و آی‌پی‌های ایران" : "Auto-Bypass Iran Sites & IPs";
        DrawerBypassIranSub.Text = fa ? "سایت‌های ایرانی و بانکی مستقیم باز می‌شوند" : ".ir sites & local banks connect directly";
        DrawerThemeLabel.Text = fa ? "حالت تاریک (Dark Mode)" : "Dark Mode";
        DrawerStartupLabel.Text = fa ? "اجرا با روشن شدن ویندوز" : "Launch on Windows Startup";
        DrawerLangBtn.Content = fa ? "🌐  تغییر زبان (English)" : "🌐  Switch Language (فارسی)";
        DrawerCheckUpdateBtn.Content = fa ? "⬇  بررسی آپدیت جدید" : "⬇  Check for Updates";
        DrawerSignOutBtn.Content = fa ? "خروج از حساب کاربری" : "Sign Out";
        DrawerExitBtn.Content = fa ? "بستن کامل برنامه" : "Exit Glory VPN";

        UpdateLaterBtn.Content = fa ? "بعداً" : "Later";
        UpdateDownloadBtn.Content = fa ? "دانلود و نصب" : "Download & Install";
        AnnounceOkBtn.Content = fa ? "متوجه شدم" : "Got it";
        DeviceLimitCloseBtn.Content = fa ? "بستن" : "Close";
        DeviceLimitRetryBtn.Content = fa ? "بررسی مجدد" : "Retry";

        SplitPageTitle.Text = fa ? "اسپلیت تانلینگ حرفه‌ای (Split Tunneling)" : "Pro Split Tunneling (TUN)";
        SplitPageSubtitle.Text = fa
            ? "انتخاب دقیق برنامه‌ها برای عبور از VPN با پشتیبانی کامل از Discord Voice و Go Live"
            : "Per-process TUN routing with Full-Cone UDP for Discord Voice & Go Live streaming";
        ApplySplitReconnectBtn.Content = fa ? "اعمال تغییرات" : "Apply Changes";
        SplitModeOffBtn.Content = fa ? "خاموش (همه برنامه‌ها از VPN)" : "Off (All Apps via VPN)";
        SplitModeProxyBtn.Content = fa ? "فقط برنامه‌های انتخابی از VPN" : "Only Selected Apps via VPN";
        SplitModeBypassBtn.Content = fa ? "همه به‌جز برنامه‌های انتخابی" : "Bypass Selected Apps";
        DiscordBoostTitle.Text = fa
            ? "🎮 بهینه‌سازی حرفه‌ای Discord (Voice + Go Live + Full-Cone UDP)"
            : "🎮 Discord Pro Boost (Voice + Go Live + Full-Cone UDP)";
        DiscordBoostDesc.Text = fa
            ? "تمام پروسه‌های کمکی Discord، تماس صوتی WebRTC و استریم لایو را بدون افت کیفیت از تانل عبور می‌دهد."
            : "Routes all Discord child helpers, WebRTC UDP voice, and Go Live screen share cleanly via TUN.";
        BrowseExeBtn.Content = fa ? "📁 انتخاب فایل .exe دلخواه" : "📁 Browse .exe";
        RescanAppsBtn.Content = fa ? "↻ اسکن برنامه‌های باز" : "↻ Rescan Apps";

        LogsPageTitle.Text = fa ? "لاگ زنده سیستم و هسته VPN" : "Live System & Core Diagnostics Logs";
        CopyLogsBtn.Content = fa ? "کپی همه" : "Copy All";
        ClearLogsBtn.Content = fa ? "پاک کردن" : "Clear";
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
