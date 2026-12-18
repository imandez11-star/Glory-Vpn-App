using System.Collections.ObjectModel;
using System.IO;
using System.Net.Sockets;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;
using GloryVpn.Windows.Models;
using GloryVpn.Windows.Services;
using WinForms = System.Windows.Forms;

namespace GloryVpn.Windows;

public partial class MainWindow : Window
{
    private readonly GloryStateStore _store;
    private readonly GloryCloudflareClient _api;
    private readonly SingBoxCoreManager _core;
    private readonly DispatcherTimer _tickTimer;

    private PersistedState _state;
    private readonly ObservableCollection<ServerNode> _servers = new();
    private readonly ObservableCollection<AppSplitItem> _filteredApps = new();
    private readonly ObservableCollection<LogEntry> _logs = new();
    private List<AppSplitItem> _allScannedApps = new();

    private WinForms.NotifyIcon? _trayIcon;
    private bool _isConnected;
    private bool _isConnecting;
    private bool _isTestingPings;
    private bool _isSyncingUsage;
    private bool _isExplicitExit;
    private DateTimeOffset _connectedSinceUtc;
    private long _sessionTrafficBytes;
    private long _lastUsageSyncMs;
    private long _usageBackoffUntilMs;
    private long _lastStateSaveMs;
    private readonly string _appVersion;

    public MainWindow(bool startMinimized)
    {
        InitializeComponent();

        _store = new GloryStateStore();
        _api = new GloryCloudflareClient();
        _core = new SingBoxCoreManager(_store.DataDirectory);
        _state = _store.Load();

        var ver = Assembly.GetExecutingAssembly().GetName().Version;
        _appVersion = ver != null ? $"v{ver.Major}.{ver.Minor}.{ver.Build}" : "v2.0.0";
        var portableTag = File.Exists(System.IO.Path.Combine(AppContext.BaseDirectory, "portable.flag")) ? "Portable" : "Installed";
        LoginVersionText.Text = $"{_appVersion} • {portableTag}";
        DrawerVersionText.Text = $"Glory VPN {_appVersion} • Windows ({portableTag})";

        ServersListControl.ItemsSource = _servers;
        SplitAppsListControl.ItemsSource = _filteredApps;
        LogsListControl.ItemsSource = _logs;

        _core.LogReceived += (msg, lvl) => Dispatcher.Invoke(() => AppendLog("CORE", msg, lvl));
        _core.CoreExited += reason => Dispatcher.Invoke(() => OnCoreUnexpectedExit(reason));

        _tickTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _tickTimer.Tick += async (_, _) => await OnSecondTickAsync();

        App.ApplyTheme(_state.IsDark);
        ApplyLanguageStrings();
        SyncSettingsTogglesToUi();
        SetupSystemTray();

        AppendLog("APP", $"Glory VPN Windows {_appVersion} ({portableTag}) initialized", LogLevel.Info);

        Loaded += async (_, _) => await BootstrapSessionAsync();
        Closing += MainWindow_Closing;

        if (startMinimized)
        {
            Hide();
        }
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
                trayGraphic = stream != null ? new System.Drawing.Icon(stream) : System.Drawing.SystemIcons.Shield;
            }

            var menu = new WinForms.ContextMenuStrip();
            menu.Items.Add("Open Glory VPN", null, (_, _) => Dispatcher.Invoke(RestoreFromTray));
            menu.Items.Add("Connect / Disconnect", null, (_, _) => Dispatcher.Invoke(async () => await ToggleConnectionAsync()));
            menu.Items.Add("Best Server", null, (_, _) => Dispatcher.Invoke(async () => await ConnectBestServerAsync()));
            menu.Items.Add(new WinForms.ToolStripSeparator());
            menu.Items.Add("Exit Glory VPN", null, (_, _) => Dispatcher.Invoke(ExitApplicationCleanly));

            _trayIcon = new WinForms.NotifyIcon
            {
                Icon = trayGraphic,
                Text = "Glory VPN • Offline",
                ContextMenuStrip = menu,
                Visible = true
            };
            _trayIcon.DoubleClick += (_, _) => Dispatcher.Invoke(RestoreFromTray);
        }
        catch (Exception ex)
        {
            AppendLog("TRAY", $"Tray icon skipped: {ex.Message}", LogLevel.Warn);
        }
    }

    private void RestoreFromTray()
    {
        Show();
        WindowState = WindowState.Normal;
        Activate();
    }

    private void MainWindow_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (!_isExplicitExit)
        {
            e.Cancel = true;
            Hide();
            return;
        }
        CleanupBeforeExit();
    }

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
            _tickTimer.Stop();
            _core.Stop();
            _store.Save(_state);
            if (_trayIcon != null)
            {
                _trayIcon.Visible = false;
                _trayIcon.Dispose();
                _trayIcon = null;
            }
            _core.Dispose();
        }
        catch { }
    }

    // ==================== SESSION & CLOUDFLARE PANEL ====================

    private async Task BootstrapSessionAsync()
    {
        if (_state.Subscription == null || string.IsNullOrWhiteSpace(_state.Subscription.Token))
        {
            ShowLoginView();
            return;
        }

        // Show cached dashboard immediately while refreshing silently in background
        LoadServersIntoUi(_state.CachedServers);
        ShowDashboardView();
        UpdateSubscriptionWidgets();

        var parts = new PanelLinkParts
        {
            Origin = _state.Subscription.PanelOrigin,
            Token = _state.Subscription.Token,
            CanonicalSubUrl = _state.Subscription.SubUrl
        };

        AppendLog("AUTH", $"Refreshing saved subscription for {_state.Subscription.Username}...", LogLevel.Info);
        var res = await _api.VerifyAndFetchAsync(parts);
        if (res.IsOk && res.Subscription != null)
        {
            _state.Subscription = res.Subscription;
            if (res.Servers.Count > 0) _state.CachedServers = res.Servers;
            _store.Save(_state);
            LoadServersIntoUi(_state.CachedServers);
            UpdateSubscriptionWidgets();
            AppendLog("SUB", $"Loaded {_servers.Count} servers ({res.Subscription.Username})", LogLevel.Success);
            await TestAllPingsAsync(autoSelectFastest: _state.AutoBestServer);
            if (_state.PendingTxBytes + _state.PendingRxBytes >= 1L * 1024L * 1024L)
            {
                _ = SyncPendingTrafficToPanelAsync(force: true);
            }
        }
        else if (res.IsRejected)
        {
            AppendLog("AUTH", $"Subscription rejected: {res.ErrorMessage}", LogLevel.Error);
            DisconnectNow();
            _state.Subscription = null;
            _state.CachedServers.Clear();
            _store.Save(_state);
            ShowLoginView(res.ErrorMessage);
        }
        else
        {
            AppendLog("SUB", $"Offline mode using cached servers ({res.ErrorMessage})", LogLevel.Warn);
            await TestAllPingsAsync(autoSelectFastest: _state.AutoBestServer);
        }
    }

    private async void SignIn_Click(object sender, RoutedEventArgs e)
    {
        LoginErrorBorder.Visibility = Visibility.Collapsed;
        var raw = LoginLinkBox.Text.Trim();
        var parts = GloryCloudflareClient.ParsePanelLink(raw);
        if (parts == null)
        {
            ShowLoginError(_state.IsPersian
                ? "لطفاً لینک معتبر پنل (شروع با https:// و دارای /sub/ یا /info/) وارد کنید."
                : "Please enter a valid panel link (https://.../sub/... or /info/...).");
            return;
        }

        SignInBtn.IsEnabled = false;
        SignInBtn.Content = _state.IsPersian ? "در حال بررسی..." : "Verifying...";

        var res = await _api.VerifyAndFetchAsync(parts);
        SignInBtn.IsEnabled = true;
        ApplyLanguageStrings();

        if (res.IsOk && res.Subscription != null)
        {
            _state.Subscription = res.Subscription;
            _state.CachedServers = res.Servers;
            _state.SelectedServerId = res.Servers.FirstOrDefault()?.Id;
            _store.Save(_state);

            LoadServersIntoUi(res.Servers);
            ShowDashboardView();
            UpdateSubscriptionWidgets();
            AppendLog("AUTH", $"Signed in as {res.Subscription.Username} ({res.Servers.Count} servers)", LogLevel.Success);
            await TestAllPingsAsync(autoSelectFastest: _state.AutoBestServer);
        }
        else
        {
            ShowLoginError(res.ErrorMessage ?? (_state.IsPersian ? "خطا در اتصال به پنل" : "Connection error"));
        }
    }

    private async void RefreshSub_Click(object sender, RoutedEventArgs e)
    {
        if (_state.Subscription == null) return;
        RefreshSubTopBtn.IsEnabled = false;
        var parts = new PanelLinkParts
        {
            Origin = _state.Subscription.PanelOrigin,
            Token = _state.Subscription.Token,
            CanonicalSubUrl = _state.Subscription.SubUrl
        };
        var res = await _api.VerifyAndFetchAsync(parts);
        RefreshSubTopBtn.IsEnabled = true;

        if (res.IsOk && res.Subscription != null)
        {
            _state.Subscription = res.Subscription;
            if (res.Servers.Count > 0) _state.CachedServers = res.Servers;
            _store.Save(_state);
            LoadServersIntoUi(_state.CachedServers);
            UpdateSubscriptionWidgets();
            ShowBanner(_state.IsPersian ? "لیست سرورها و اطلاعات اشتراک بروزرسانی شد." : "Subscription & servers refreshed.", isError: false);
            await TestAllPingsAsync(autoSelectFastest: _state.AutoBestServer);
            _ = SyncPendingTrafficToPanelAsync(force: true);
        }
        else if (res.IsRejected)
        {
            DisconnectNow();
            _state.Subscription = null;
            _state.CachedServers.Clear();
            _store.Save(_state);
            ShowLoginView(res.ErrorMessage);
        }
        else
        {
            ShowBanner(res.ErrorMessage ?? "Network error", isError: true);
        }
    }

    // ==================== CONNECTION & TUN CORE ====================

    private async void ConnectToggle_Click(object sender, RoutedEventArgs e)
    {
        await ToggleConnectionAsync();
    }

    private async Task ToggleConnectionAsync()
    {
        if (_isConnected || _isConnecting)
        {
            DisconnectNow();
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
        await ConnectBestServerAsync();
    }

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

        _isConnecting = true;
        _isConnected = false;
        UpdateConnectionUi();
        AppendLog("VPN", $"Connecting to {node.Remark} [{node.Protocol}]...", LogLevel.Info);

        var (ok, error) = await _core.StartAsync(
            node: node,
            bypassIran: _state.BypassIran,
            splitMode: _state.SplitMode,
            splitProcesses: _state.SplitProcesses,
            discordVoiceBoost: _state.DiscordVoiceBoost
        );

        _isConnecting = false;
        if (ok)
        {
            _isConnected = true;
            _connectedSinceUtc = DateTimeOffset.UtcNow;
            _sessionTrafficBytes = 0;
            _tickTimer.Start();
            DismissBanner();
        }
        else
        {
            _isConnected = false;
            ShowBanner(error ?? (_state.IsPersian ? "خطا در برقراری اتصال" : "Connection failed"), isError: true);
        }
        UpdateConnectionUi();
    }

    private void DisconnectNow()
    {
        _tickTimer.Stop();
        _core.Stop();
        _isConnected = false;
        _isConnecting = false;
        DownSpeedText.Text = "0 B/s";
        UpSpeedText.Text = "0 B/s";
        TimerValueText.Text = _state.IsPersian ? "۰۰:۰۰:۰۰" : "00:00:00";
        UpdateConnectionUi();
        AppendLog("VPN", "Disconnected", LogLevel.Info);

        // Sync pending bytes on disconnect only if >= 1 MB (Cloudflare Free KV-friendly)
        _ = SyncPendingTrafficToPanelAsync(force: true);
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
    }

    // ==================== 1-SECOND TICK & CLOUDFLARE FREE KV-FRIENDLY TRAFFIC SYNC ====================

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
                DisconnectNow();
                ShowBanner(_state.IsPersian ? "حجم اشتراک شما به پایان رسیده است." : "Your subscription data quota has been reached.", isError: true);
                _ = SyncPendingTrafficToPanelAsync(force: true, bypassMinThreshold: true);
                return;
            }
        }

        // Cloudflare Free KV-friendly batching (1,000 KV writes/day limit):
        // Limited accounts: every 15 min (>=5 MB) or 100 MB burst
        // Unlimited accounts: every 30 min (>=20 MB) or 250 MB burst
        var pendingTotal = _state.PendingTxBytes + _state.PendingRxBytes;
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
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
        var minBytes = bypassMinThreshold
            ? 1L
            : force
                ? 1L * 1024L * 1024L
                : 5L * 1024L * 1024L;

        if (tx + rx < minBytes) return;

        _isSyncingUsage = true;
        _lastUsageSyncMs = now;
        if (string.IsNullOrWhiteSpace(_state.ActiveBatchId))
        {
            _state.ActiveBatchId = Guid.NewGuid().ToString();
        }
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
                    DisconnectNow();
                    ShowBanner(res.Message ?? (_state.IsPersian ? "حجم اشتراک شما تمام شده است." : "Quota exhausted."), isError: true);
                }
            }
            else if (res.EndpointNotEnabled)
            {
                _usageBackoffUntilMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + 15L * 60_000L;
            }
            else if (res.IsRejected)
            {
                if (_isConnected) DisconnectNow();
                ShowBanner(res.Message ?? "Subscription disabled.", isError: true);
            }
        }
        finally
        {
            _isSyncingUsage = false;
        }
    }

    // ==================== AUTO-PING & PIN FAVORITE SERVERS ====================

    private async void PingAll_Click(object sender, RoutedEventArgs e)
    {
        await TestAllPingsAsync(autoSelectFastest: false);
    }

    private async Task TestAllPingsAsync(bool autoSelectFastest)
    {
        if (_isTestingPings || _servers.Count == 0) return;
        _isTestingPings = true;
        PingAllBtn.IsEnabled = false;
        AppendLog("PING", $"Testing latency for {_servers.Count} servers...", LogLevel.Info);

        var snapshot = _servers.ToList();
        foreach (var s in snapshot) s.IsTesting = true;

        using var sem = new SemaphoreSlim(8);
        var tasks = snapshot.Select(async node =>
        {
            await sem.WaitAsync();
            try
            {
                var ping = await MeasureTcpPingAsync(node.Host, node.Port);
                Dispatcher.Invoke(() =>
                {
                    node.PingMs = ping;
                    node.IsTesting = false;
                });
            }
            finally
            {
                sem.Release();
            }
        });

        await Task.WhenAll(tasks);

        SortServersByPinnedAndPing();
        if (autoSelectFastest && !_isConnected)
        {
            var fastest = _servers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault();
            if (fastest != null) SelectServer(fastest);
        }

        UpdateBestServerCard();
        _isTestingPings = false;
        PingAllBtn.IsEnabled = true;
        AppendLog("PING", "Latency test finished and servers sorted.", LogLevel.Success);
    }

    private static async Task<int> MeasureTcpPingAsync(string host, int port)
    {
        try
        {
            using var cts = new CancellationTokenSource(2800);
            using var client = new TcpClient();
            var sw = System.Diagnostics.Stopwatch.StartNew();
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
        if (sender is FrameworkElement { Tag: ServerNode node })
        {
            SelectServer(node);
            if (_isConnected)
            {
                await ConnectToServerAsync(node);
            }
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

    // ==================== PRO SPLIT TUNNELING (DISCORD VOICE + GO LIVE) ====================

    private void LoadSplitTunnelApps()
    {
        _allScannedApps = WindowsAppScanner.ScanApps(_state.SplitProcesses);
        FilterSplitApps();
        UpdateSplitModeButtons();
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
        SaveSelectedSplitProcesses();
        AppendLog("SPLIT", $"Saved Split Tunneling mode={_state.SplitMode} ({_state.SplitProcesses.Count} apps, DiscordBoost={_state.DiscordVoiceBoost})", LogLevel.Success);
        if (_isConnected && GetSelectedServer() is { } current)
        {
            await ConnectToServerAsync(current);
        }
        else
        {
            ShowBanner(_state.IsPersian ? "تنظیمات اسپلیت تانلینگ ذخیره شد." : "Split Tunneling settings saved.", isError: false);
        }
    }

    // ==================== DRAWER, SETTINGS, NAVIGATION & LOGS ====================

    private async void BypassIranToggle_Click(object sender, RoutedEventArgs e)
    {
        _state.BypassIran = DrawerBypassIranToggle.IsChecked == true;
        _store.Save(_state);
        AppendLog("ROUTING", $"Auto-Bypass Iran Sites & IPs = {_state.BypassIran}", LogLevel.Info);
        if (_isConnected && GetSelectedServer() is { } current)
        {
            await ConnectToServerAsync(current);
        }
    }

    private void ToggleTheme_Click(object sender, RoutedEventArgs e)
    {
        _state.IsDark = !_state.IsDark;
        _store.Save(_state);
        App.ApplyTheme(_state.IsDark);
        SyncSettingsTogglesToUi();
        UpdateSplitModeButtons();
        UpdateConnectionUi();
    }

    private void ToggleLang_Click(object sender, RoutedEventArgs e)
    {
        _state.IsPersian = !_state.IsPersian;
        _store.Save(_state);
        ApplyLanguageStrings();
        UpdateSubscriptionWidgets();
        UpdateBestServerCard();
        UpdateConnectionUi();
    }

    private void StartupToggle_Click(object sender, RoutedEventArgs e)
    {
        _state.LaunchOnStartup = DrawerStartupToggle.IsChecked == true;
        GloryStateStore.SetLaunchOnStartup(_state.LaunchOnStartup);
        _store.Save(_state);
    }

    private void SignOut_Click(object sender, RoutedEventArgs e)
    {
        var confirm = System.Windows.MessageBox.Show(
            _state.IsPersian ? "آیا می‌خواهید از حساب اشتراک خود خارج شوید؟" : "Sign out of your current subscription?",
            "Glory VPN",
            MessageBoxButton.YesNo,
            MessageBoxImage.Question
        );
        if (confirm != MessageBoxResult.Yes) return;

        DisconnectNow();
        DrawerOverlay.Visibility = Visibility.Collapsed;
        _state.Subscription = null;
        _state.CachedServers.Clear();
        _state.SelectedServerId = null;
        _store.Save(_state);
        _servers.Clear();
        LoginLinkBox.Text = string.Empty;
        ShowLoginView();
    }

    private void OpenDrawer_Click(object sender, RoutedEventArgs e)
    {
        UpdateSubscriptionWidgets();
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
    }

    private void PasteLink_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            if (System.Windows.Clipboard.ContainsText())
            {
                LoginLinkBox.Text = System.Windows.Clipboard.GetText().Trim();
            }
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
    private void CloseToTray_Click(object sender, RoutedEventArgs e) => Hide();
    private void DismissBanner_Click(object sender, RoutedEventArgs e) => DismissBanner();

    // ==================== UI HELPERS ====================

    private void ShowLoginView(string? error = null)
    {
        LoginView.Visibility = Visibility.Visible;
        DashboardShell.Visibility = Visibility.Collapsed;
        DrawerMenuBtn.Visibility = Visibility.Collapsed;
        RefreshSubTopBtn.Visibility = Visibility.Collapsed;
        TitleStatusPill.Visibility = Visibility.Collapsed;
        if (!string.IsNullOrWhiteSpace(error)) ShowLoginError(error);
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

    private void ShowLoginError(string msg)
    {
        LoginErrorText.Text = msg;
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
        var usedFmt = GloryJalaliCalendar.FormatBytes(effectiveUsed, fa);
        if (sub.IsUnlimitedQuota)
        {
            var quotaStr = fa ? $"{usedFmt} / نامحدود" : $"{usedFmt} / Unlimited";
            HomeQuotaValue.Text = quotaStr;
            DrawerQuotaText.Text = fa ? $"مصرف: {quotaStr}" : $"Usage: {quotaStr}";
            HomeQuotaProgress.Value = 0;
        }
        else
        {
            var totalFmt = GloryJalaliCalendar.FormatBytes(sub.TotalBytes, fa);
            var pct = sub.TotalBytes > 0 ? Math.Clamp(effectiveUsed * 100.0 / sub.TotalBytes, 0, 100) : 0;
            var quotaStr = $"{usedFmt} / {totalFmt}";
            HomeQuotaValue.Text = quotaStr;
            DrawerQuotaText.Text = fa ? $"حجم: {quotaStr}" : $"Quota: {quotaStr}";
            HomeQuotaProgress.Value = pct;
        }
    }

    private void UpdateBestServerCard()
    {
        var fastest = _servers.Where(s => s.PingMs is > 0).OrderBy(s => s.PingMs!.Value).FirstOrDefault();
        if (fastest != null)
        {
            BestServerSubtitle.Text = $"{fastest.Remark} • {fastest.PingDisplay}";
        }
        else
        {
            BestServerSubtitle.Text = _state.IsPersian
                ? "کمترین پینگ به‌صورت خودکار انتخاب می‌شود"
                : "Automatically picks lowest-latency server";
        }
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
            if (_trayIcon != null) _trayIcon.Text = "Glory VPN • Connecting...";
        }
        else if (_isConnected)
        {
            ConnStateTitle.Text = fa ? "متصل و ایمن (TUN)" : "Connected & Protected (TUN)";
            TitleStatusText.Text = fa ? "متصل" : "Connected";
            TitleStatusText.Foreground = emerald;
            SetPowerButtonVisual(emerald, fa ? "قطع" : "Stop");
            if (_trayIcon != null) _trayIcon.Text = $"Glory VPN • Connected ({selected?.Remark})"[..Math.Min(60, $"Glory VPN • Connected ({selected?.Remark})".Length)];
        }
        else
        {
            ConnStateTitle.Text = fa ? "قطع است" : "Disconnected";
            TitleStatusText.Text = fa ? "آفلاین" : "Offline";
            TitleStatusText.Foreground = muted;
            SetPowerButtonVisual(accent, fa ? "اتصال" : "Connect");
            if (_trayIcon != null) _trayIcon.Text = "Glory VPN • Offline";
        }
    }

    private void SetPowerButtonVisual(System.Windows.Media.Brush color, string subLabel)
    {
        ConnectPowerBtn.ApplyTemplate();
        if (ConnectPowerBtn.Template.FindName("InnerCircle", ConnectPowerBtn) is Ellipse inner)
            inner.Fill = color;
        if (ConnectPowerBtn.Template.FindName("OuterRing", ConnectPowerBtn) is Ellipse outer)
            outer.Stroke = color;
        if (ConnectPowerBtn.Template.FindName("PowerSubLabel", ConnectPowerBtn) is TextBlock lbl)
            lbl.Text = subLabel;
    }

    private void ApplyLanguageStrings()
    {
        var fa = _state.IsPersian;
        RootGrid.FlowDirection = fa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        LangTopText.Text = fa ? "EN" : "FA";

        PasteLinkBtn.Content = fa ? "جای‌گذاری" : "Paste";
        SignInBtn.Content = fa ? "ورود به اشتراک" : "Sign In";
        TimerCaption.Text = fa ? "مدت" : "Duration";
        DownCaption.Text = fa ? "↓ دانلود" : "↓ Down";
        UpCaption.Text = fa ? "↑ آپلود" : "↑ Up";
        BestServerTitle.Text = fa ? "⚡ اتصال هوشمند به بهترین سرور" : "⚡ Smart Connect Best Server";
        BestServerPill.Text = fa ? "بهترین" : "Best";
        HomeExpireLabel.Text = fa ? "تاریخ انقضا:" : "Expires:";
        HomeQuotaLabel.Text = fa ? "حجم مصرفی:" : "Data Usage:";
        ServersHeaderTitle.Text = fa ? "سرورهای اشتراک" : "Subscription Servers";
        PingAllBtn.Content = fa ? "⚡ تست پینگ همه" : "⚡ Ping All";

        NavHomeBtn.Content = fa ? "🏠  صفحه اصلی" : "🏠  Dashboard";
        NavSplitBtn.Content = fa ? "🔀  اسپلیت تانلینگ (Discord Pro)" : "🔀  Split Tunneling (Discord Pro)";
        NavLogsBtn.Content = fa ? "📜  لاگ زنده و عیب‌یابی" : "📜  Live Diagnostics Logs";
        DrawerBypassIranTitle.Text = fa ? "دور زدن سایت‌ها و آی‌پی‌های ایران" : "Auto-Bypass Iran Sites & IPs";
        DrawerBypassIranSub.Text = fa ? "سایت‌های ایرانی و بانکی مستقیم باز می‌شوند" : ".ir sites & local banks connect directly";
        DrawerThemeLabel.Text = fa ? "حالت تاریک (Dark Mode)" : "Dark Mode";
        DrawerStartupLabel.Text = fa ? "اجرا با روشن شدن ویندوز" : "Launch on Windows Startup";
        DrawerLangBtn.Content = fa ? "🌐  تغییر زبان (English)" : "🌐  Switch Language (فارسی)";
        DrawerSignOutBtn.Content = fa ? "خروج از حساب کاربری" : "Sign Out";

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
        LogsScrollViewer.ScrollToEnd();
    }
}
