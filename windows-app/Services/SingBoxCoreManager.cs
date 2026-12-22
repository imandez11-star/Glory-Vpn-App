using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.Json;
using System.Text.RegularExpressions;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

public sealed record LiveTrafficSample(
    long UploadBytesPerSec,
    long DownloadBytesPerSec,
    long ProxyDeltaTxBytes,
    long ProxyDeltaRxBytes
);

/// <summary>
/// Dual-core Windows VPN engine matching v2rayN architecture:
/// - Official Xray-core (`core\xray.exe`) handles VLESS (Reality/Vision/XHTTP/WS/gRPC/HTTPUpgrade),
///   VMess, Trojan, and Shadowsocks with 100% parity with v2rayN / Android v2rayNG.
/// - Official sing-box (`core\sing-box.exe`) + Wintun (`core\wintun.dll`) handles system-wide TUN (`GloryTUN`),
///   per-process Split Tunneling, Discord Voice Boost, and native Hysteria2/TUIC outbounds.
/// - Automatic TUN -> System Proxy fallback when Wintun driver, TUN adapter, or TUN routing fails while
///   the underlying proxy tunnel is healthy.
/// </summary>
public sealed class SingBoxCoreManager : IDisposable
{
    private static readonly Regex XrayStatBlockRegex = new(
        @"""name""\s*:\s*""outbound>>>proxy>>>traffic>>>(uplink|downlink)""[\s\S]*?""value""\s*:\s*""?(\d+)""?",
        RegexOptions.Compiled | RegexOptions.IgnoreCase
    );

    private readonly string _coreDir;
    private readonly string _runtimeDir;
    private readonly WindowsSystemProxyManager _systemProxy;
    private readonly HttpClient _clashHttp;
    private readonly object _procLock = new();

    private Process? _xrayProcess;
    private Process? _singBoxProcess;
    private volatile bool _intentionalStop;
    private volatile bool _firewallRulesAttempted;

    private int _xraySocksPort = 10808;
    private int _xrayHttpPort = 10809;
    private int _xrayApiPort = 10810;
    private int _clashPort = 19090;
    private int _mixedPort = 10828;
    private string _clashSecret = string.Empty;

    private WindowsProxyMode _activeProxyMode = WindowsProxyMode.Tun;
    private string _activeEngineLabel = "Xray + TUN";
    private bool _didAutoFallback;
    private string? _autoFallbackNotice;
    private bool _usesXray;
    private bool _usesSingBox;

    private long _lastObservedProxyUpload = -1;
    private long _lastObservedProxyDownload = -1;
    private DateTimeOffset _lastTrafficSampleUtc = DateTimeOffset.MinValue;
    private int _xrayStatsBusy;
    private volatile string? _lastCoreError;

    // Saved launch params for on-demand TUN -> System Proxy fallback
    private ServerNode? _activeNode;
    private bool _activeBypassIran = true;
    private SplitTunnelMode _activeSplitMode = SplitTunnelMode.Off;
    private List<string> _activeSplitProcesses = new();
    private bool _activeDiscordVoiceBoost = true;
    private string _activePhysicalDnsIp = "223.5.5.5";
    private string? _activeResolvedServerIp;

    public event Action<string, LogLevel>? LogReceived;
    public event Action<string?>? CoreExited;

    public int MixedPort => ActiveHttpProxyPort;
    public int ActiveHttpProxyPort => _usesSingBox ? _mixedPort : _xrayHttpPort;
    public int ActiveSocksProxyPort => _usesSingBox ? _mixedPort : _xraySocksPort;
    public WindowsProxyMode ActiveProxyMode => _activeProxyMode;
    public string ActiveEngineLabel => _activeEngineLabel;
    public bool DidAutoFallback => _didAutoFallback;
    public string? AutoFallbackNotice => _autoFallbackNotice;

    public bool IsRunning
    {
        get
        {
            lock (_procLock)
            {
                var xrayAlive = IsProcessAlive(_xrayProcess);
                var sbAlive = IsProcessAlive(_singBoxProcess);
                if (_usesXray && _usesSingBox) return xrayAlive && sbAlive;
                if (_usesXray) return xrayAlive;
                if (_usesSingBox) return sbAlive;
                return xrayAlive || sbAlive;
            }
        }
    }

    public SingBoxCoreManager(string dataDir)
    {
        _coreDir = Path.Combine(AppContext.BaseDirectory, "core");
        _runtimeDir = Path.Combine(dataDir, "runtime");
        Directory.CreateDirectory(_runtimeDir);
        _systemProxy = new WindowsSystemProxyManager(_runtimeDir);

        _clashHttp = new HttpClient(new HttpClientHandler { UseProxy = false })
        {
            Timeout = TimeSpan.FromSeconds(2)
        };
    }

    public string CoreDirectory => _coreDir;

    public void CleanupStaleSystemProxyOnStartup()
    {
        _systemProxy.CleanupStaleProxyOnStartup();
    }

    public bool IsCoreBinaryAvailable(WindowsProxyMode proxyMode, out string missingMessage)
    {
        var xrayExe = Path.Combine(_coreDir, "xray.exe");
        var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
        if (!File.Exists(xrayExe) && !File.Exists(singBoxExe))
        {
            missingMessage = $"فایل هسته VPN (xray.exe / sing-box.exe) در مسیر {_coreDir} یافت نشد.";
            return false;
        }
        missingMessage = string.Empty;
        return true;
    }

    public async Task<(bool Ok, string? Error)> StartAsync(
        ServerNode node,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses,
        bool discordVoiceBoost,
        WindowsProxyMode proxyMode = WindowsProxyMode.Tun)
    {
        // Stop cleanly on background thread first (never deadlocks UI thread!)
        await StopAsync();

        if (!IsCoreBinaryAvailable(proxyMode, out var missing))
        {
            LogReceived?.Invoke(missing, LogLevel.Error);
            return (false, missing);
        }

        var xrayExe = Path.Combine(_coreDir, "xray.exe");
        var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
        var wintunDll = Path.Combine(_coreDir, "wintun.dll");

        var hasXray = File.Exists(xrayExe);
        var hasSingBox = File.Exists(singBoxExe);
        var hasWintun = File.Exists(wintunDll);
        var preferXray = hasXray && XrayConfigBuilder.SupportsXray(node);

        if (!preferXray && !hasSingBox)
        {
            var err = $"پروتکل {node.Protocol} نیازمند فایل sing-box.exe است که در مسیر {_coreDir} یافت نشد.";
            LogReceived?.Invoke(err, LogLevel.Error);
            return (false, err);
        }

        try
        {
            await Task.Run(() =>
            {
                KillStaleCoreProcesses();
                EnsureWindowsFirewallRulesOnce(xrayExe, singBoxExe);
            });

            // Allow Windows Wintun adapter handle to release completely before recreating GloryTUN
            if (proxyMode == WindowsProxyMode.Tun)
            {
                await Task.Delay(250);
            }

            // Detect physical NIC IPv4 DNS & pre-resolve server hostname WHILE TUN/SystemProxy are DOWN
            var physicalDnsIp = await Task.Run(DetectPhysicalDnsServerIp);
            var resolvedServerIp = await PreResolveServerIpv4Async(node.Host);
            LogReceived?.Invoke(
                $"Bootstrap DNS={physicalDnsIp}, Server={(resolvedServerIp ?? node.Host)}:{node.Port}, RequestedMode={proxyMode}, Engine={(preferXray ? "Xray" : "sing-box")}",
                LogLevel.Info
            );

            _xraySocksPort = FindFreeLoopbackPort(10808);
            _xrayHttpPort = FindFreeLoopbackPort(_xraySocksPort + 1);
            _xrayApiPort = FindFreeLoopbackPort(_xrayHttpPort + 1);
            _clashPort = FindFreeLoopbackPort(19090);
            _mixedPort = FindFreeLoopbackPort(10828);
            _clashSecret = Guid.NewGuid().ToString("N");

            _activeProxyMode = proxyMode;
            _didAutoFallback = false;
            _autoFallbackNotice = null;
            _usesXray = false;
            _usesSingBox = false;
            _lastObservedProxyUpload = -1;
            _lastObservedProxyDownload = -1;
            _lastTrafficSampleUtc = DateTimeOffset.MinValue;
            _lastCoreError = null;
            _intentionalStop = false;

            _activeNode = node;
            _activeBypassIran = bypassIran;
            _activeSplitMode = splitMode;
            _activeSplitProcesses = splitProcesses.ToList();
            _activeDiscordVoiceBoost = discordVoiceBoost;
            _activePhysicalDnsIp = physicalDnsIp;
            _activeResolvedServerIp = resolvedServerIp;

            if (preferXray)
            {
                // =========================================================================
                // PATH A: Official Xray-core (v2rayN parity) + optional sing-box Wintun TUN
                // =========================================================================
                var canTryTun = proxyMode == WindowsProxyMode.Tun && hasSingBox && hasWintun;

                // Start Xray-core first (handles VLESS/XHTTP/Reality/Vision/WS/gRPC/VMess/Trojan/SS)
                var (xrayOk, xrayErr) = await StartXrayCoreAsync(
                    xrayExe: xrayExe,
                    node: node,
                    bypassIran: bypassIran,
                    physicalDnsIp: physicalDnsIp,
                    resolvedServerIp: resolvedServerIp
                );
                if (!xrayOk)
                {
                    await StopAsync();
                    return (false, xrayErr ?? "اجرای هسته Xray-core ناموفق بود.");
                }

                if (proxyMode == WindowsProxyMode.Tun)
                {
                    if (!canTryTun)
                    {
                        var reason = !hasWintun
                            ? "درایور wintun.dll یافت نشد؛ اتصال به صورت خودکار به حالت System Proxy منتقل شد."
                            : "فایل sing-box.exe برای TUN یافت نشد؛ اتصال به صورت خودکار به حالت System Proxy منتقل شد.";
                        return await ActivateXraySystemProxyFallbackAsync(node, reason);
                    }

                    // Start sing-box Wintun TUN chained into Xray SOCKS5 inbound
                    var tunBypassServerIp = resolvedServerIp ?? (IPAddress.TryParse(node.Host?.Trim('[', ']'), out var literalIp) && literalIp.AddressFamily == AddressFamily.InterNetwork ? literalIp.ToString() : null);
                    var (tunOk, tunErr) = await StartSingBoxTunToXrayAsync(
                        singBoxExe: singBoxExe,
                        bypassIran: bypassIran,
                        splitMode: splitMode,
                        splitProcesses: _activeSplitProcesses,
                        discordVoiceBoost: discordVoiceBoost,
                        physicalDnsIp: physicalDnsIp,
                        resolvedServerIp: tunBypassServerIp
                    );

                    if (!tunOk)
                    {
                        LogReceived?.Invoke($"TUN layer failed ({tunErr}); falling back automatically to Xray System Proxy...", LogLevel.Warn);
                        StopSingBoxOnly();
                        var notice = "حالت TUN روی این ویندوز فعال نشد؛ اتصال به صورت خودکار روی System Proxy (Xray) برقرار شد.";
                        return await ActivateXraySystemProxyFallbackAsync(node, notice);
                    }

                    _activeProxyMode = WindowsProxyMode.Tun;
                    _activeEngineLabel = "Xray + TUN";
                    LogReceived?.Invoke(
                        $"Xray + Wintun TUN active (xray=127.0.0.1:{_xraySocksPort}, mixed=127.0.0.1:{_mixedPort}) -> {node.Remark} [{node.Protocol}] (Split={splitMode}, BypassIran={bypassIran})",
                        LogLevel.Success
                    );
                    return (true, null);
                }
                else
                {
                    // Explicit System Proxy mode directly on Xray-core (exactly like v2rayN!)
                    if (!_systemProxy.Enable(_xrayHttpPort, out var spErr))
                    {
                        await StopAsync();
                        return (false, $"فعال‌سازی System Proxy ناموفق بود: {spErr}");
                    }
                    _activeProxyMode = WindowsProxyMode.SystemProxy;
                    _activeEngineLabel = "Xray + Proxy";
                    LogReceived?.Invoke(
                        $"Xray System Proxy active on 127.0.0.1:{_xrayHttpPort} -> {node.Remark} [{node.Protocol}] (BypassIran={bypassIran})",
                        LogLevel.Success
                    );
                    return (true, null);
                }
            }
            else
            {
                // =========================================================================
                // PATH B: Direct sing-box core (Hysteria2 / TUIC or when xray.exe absent)
                // =========================================================================
                var requestedMode = proxyMode;
                if (requestedMode == WindowsProxyMode.Tun && !hasWintun)
                {
                    LogReceived?.Invoke("wintun.dll missing for sing-box TUN; auto-falling back to System Proxy.", LogLevel.Warn);
                    requestedMode = WindowsProxyMode.SystemProxy;
                    _didAutoFallback = true;
                    _autoFallbackNotice = "درایور wintun.dll یافت نشد؛ اتصال به صورت خودکار روی System Proxy برقرار شد.";
                }

                var (sbOk, sbErr) = await StartDirectSingBoxAsync(
                    singBoxExe: singBoxExe,
                    node: node,
                    bypassIran: bypassIran,
                    splitMode: splitMode,
                    splitProcesses: _activeSplitProcesses,
                    discordVoiceBoost: discordVoiceBoost,
                    proxyMode: requestedMode,
                    physicalDnsIp: physicalDnsIp,
                    resolvedServerIp: resolvedServerIp
                );

                if (!sbOk && requestedMode == WindowsProxyMode.Tun)
                {
                    LogReceived?.Invoke($"Direct sing-box TUN failed ({sbErr}); retrying automatically in System Proxy mode...", LogLevel.Warn);
                    StopSingBoxOnly();
                    _didAutoFallback = true;
                    _autoFallbackNotice = "حالت TUN روی این ویندوز فعال نشد؛ اتصال به صورت خودکار روی System Proxy برقرار شد.";

                    (sbOk, sbErr) = await StartDirectSingBoxAsync(
                        singBoxExe: singBoxExe,
                        node: node,
                        bypassIran: bypassIran,
                        splitMode: splitMode,
                        splitProcesses: _activeSplitProcesses,
                        discordVoiceBoost: discordVoiceBoost,
                        proxyMode: WindowsProxyMode.SystemProxy,
                        physicalDnsIp: physicalDnsIp,
                        resolvedServerIp: resolvedServerIp
                    );
                }

                if (!sbOk)
                {
                    await StopAsync();
                    return (false, sbErr ?? "اجرای هسته sing-box ناموفق بود.");
                }

                return (true, null);
            }
        }
        catch (Exception ex)
        {
            await StopAsync();
            LogReceived?.Invoke($"Start error: {ex.Message}", LogLevel.Error);
            return (false, ex.Message);
        }
    }

    /// <summary>
    /// Called by MainWindow when post-connect TUN probe fails while underlying Xray/proxy may work:
    /// cleanly drops the Wintun TUN layer and activates Windows System Proxy without disconnecting Xray.
    /// </summary>
    public async Task<(bool Ok, string? Notice)> FallbackToSystemProxyIfTunAsync(CancellationToken ct = default)
    {
        if (!IsRunning || _activeProxyMode != WindowsProxyMode.Tun)
            return (false, null);

        if (_usesXray && IsProcessAlive(_xrayProcess))
        {
            // Verify direct Xray HTTP/SOCKS proxy actually reaches the internet first
            var (directDelay, _) = await ProbeProxyEndpointsAsync(_xrayHttpPort, _xraySocksPort, ct).ConfigureAwait(false);
            if (directDelay <= 0) return (false, null);

            StopSingBoxOnly();
            await Task.Delay(150, ct).ConfigureAwait(false);
            if (!_systemProxy.Enable(_xrayHttpPort, out _))
                return (false, null);

            _activeProxyMode = WindowsProxyMode.SystemProxy;
            _activeEngineLabel = "Xray + Proxy";
            _didAutoFallback = true;
            _autoFallbackNotice = "مسیریابی TUN پاسخ نداد؛ اتصال به صورت خودکار به System Proxy (Xray) منتقل شد.";
            LogReceived?.Invoke($"Auto-fallback to Xray System Proxy succeeded ({directDelay} ms).", LogLevel.Warn);
            return (true, _autoFallbackNotice);
        }

        if (_usesSingBox && _activeNode != null)
        {
            var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
            StopSingBoxOnly();
            await Task.Delay(200, ct).ConfigureAwait(false);
            var (ok, _) = await StartDirectSingBoxAsync(
                singBoxExe: singBoxExe,
                node: _activeNode,
                bypassIran: _activeBypassIran,
                splitMode: _activeSplitMode,
                splitProcesses: _activeSplitProcesses,
                discordVoiceBoost: _activeDiscordVoiceBoost,
                proxyMode: WindowsProxyMode.SystemProxy,
                physicalDnsIp: _activePhysicalDnsIp,
                resolvedServerIp: _activeResolvedServerIp
            ).ConfigureAwait(false);

            if (ok)
            {
                _didAutoFallback = true;
                _autoFallbackNotice = "مسیریابی TUN پاسخ نداد؛ اتصال به صورت خودکار به System Proxy منتقل شد.";
                return (true, _autoFallbackNotice);
            }
        }

        return (false, null);
    }

    private async Task<(bool Ok, string? Error)> ActivateXraySystemProxyFallbackAsync(ServerNode node, string notice)
    {
        if (!_systemProxy.Enable(_xrayHttpPort, out var spErr))
        {
            await StopAsync();
            return (false, $"فعال‌سازی System Proxy ناموفق بود: {spErr}");
        }
        _activeProxyMode = WindowsProxyMode.SystemProxy;
        _activeEngineLabel = "Xray + Proxy";
        _didAutoFallback = true;
        _autoFallbackNotice = notice;
        LogReceived?.Invoke(
            $"Auto-fallback -> Xray System Proxy on 127.0.0.1:{_xrayHttpPort} -> {node.Remark} [{node.Protocol}]",
            LogLevel.Warn
        );
        return (true, null);
    }

    private async Task<(bool Ok, string? Error)> StartXrayCoreAsync(
        string xrayExe,
        ServerNode node,
        bool bypassIran,
        string physicalDnsIp,
        string? resolvedServerIp)
    {
        var configPath = Path.Combine(_runtimeDir, "active_xray_config.json");
        var configJson = XrayConfigBuilder.BuildJson(
            node: node,
            coreDir: _coreDir,
            bypassIran: bypassIran,
            socksPort: _xraySocksPort,
            httpPort: _xrayHttpPort,
            apiPort: _xrayApiPort,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            useGeoAssets: true
        );
        await File.WriteAllTextAsync(configPath, configJson);

        var (checkOk, checkErr) = await RunXrayConfigTestAsync(xrayExe, configPath);
        if (!checkOk)
        {
            LogReceived?.Invoke($"Xray config test failed with geo assets ({checkErr}); retrying without geoip/geosite...", LogLevel.Warn);
            configJson = XrayConfigBuilder.BuildJson(
                node: node,
                coreDir: _coreDir,
                bypassIran: bypassIran,
                socksPort: _xraySocksPort,
                httpPort: _xrayHttpPort,
                apiPort: _xrayApiPort,
                physicalDnsIp: physicalDnsIp,
                resolvedServerIp: resolvedServerIp,
                useGeoAssets: false
            );
            await File.WriteAllTextAsync(configPath, configJson);
            (checkOk, checkErr) = await RunXrayConfigTestAsync(xrayExe, configPath);
        }

        if (!checkOk)
        {
            LogReceived?.Invoke($"Xray config validation failed: {checkErr}", LogLevel.Error);
            return (false, $"تنظیمات این سرور معتبر نیست: {checkErr}");
        }

        var psi = new ProcessStartInfo
        {
            FileName = xrayExe,
            Arguments = $"run -c \"{configPath}\"",
            WorkingDirectory = _coreDir,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        psi.Environment["XRAY_LOCATION_ASSET"] = _coreDir;

        var proc = new Process { StartInfo = psi, EnableRaisingEvents = true };
        AttachProcessLogging(proc, "Xray");
        proc.Exited += (_, _) => OnCoreProcessExited(proc, "Xray-core");

        if (!proc.Start())
        {
            proc.Dispose();
            return (false, "اجرای هسته Xray-core ناموفق بود.");
        }

        lock (_procLock)
        {
            _xrayProcess = proc;
            _usesXray = true;
        }

        proc.BeginOutputReadLine();
        proc.BeginErrorReadLine();

        // Wait up to 5s for Xray's local SOCKS5/HTTP listeners to come up
        for (var i = 0; i < 20; i++)
        {
            if (!IsProcessAlive(proc))
            {
                var errDetail = !string.IsNullOrWhiteSpace(_lastCoreError)
                    ? $"هسته Xray متوقف شد: {_lastCoreError}"
                    : "هسته Xray بلافاصله بسته شد. بخش لاگ را بررسی کنید.";
                return (false, errDetail);
            }
            if (await ProbeTcpPortAsync(_xraySocksPort) && await ProbeTcpPortAsync(_xrayHttpPort))
            {
                return (true, null);
            }
            await Task.Delay(250);
        }

        if (!IsProcessAlive(proc))
        {
            return (false, _lastCoreError ?? "هسته Xray هنگام راه‌اندازی متوقف شد.");
        }

        return (true, null);
    }

    private async Task<(bool Ok, string? Error)> StartSingBoxTunToXrayAsync(
        string singBoxExe,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses,
        bool discordVoiceBoost,
        string physicalDnsIp,
        string? resolvedServerIp)
    {
        var configPath = Path.Combine(_runtimeDir, "active_tun_config.json");
        var configJson = SingBoxConfigBuilder.BuildTunToXrayJson(
            xraySocksPort: _xraySocksPort,
            coreDir: _coreDir,
            bypassIran: bypassIran,
            splitMode: splitMode,
            selectedProcesses: splitProcesses,
            discordVoiceBoost: discordVoiceBoost,
            clashApiPort: _clashPort,
            clashApiSecret: _clashSecret,
            mixedProxyPort: _mixedPort,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            useRuleSets: true
        );
        await File.WriteAllTextAsync(configPath, configJson);

        var (checkOk, checkErr) = await RunSingBoxConfigCheckAsync(singBoxExe, configPath);
        if (!checkOk && bypassIran)
        {
            LogReceived?.Invoke($"TUN config check failed with .srs rule-sets ({checkErr}); retrying with built-in Iran rules...", LogLevel.Warn);
            configJson = SingBoxConfigBuilder.BuildTunToXrayJson(
                xraySocksPort: _xraySocksPort,
                coreDir: _coreDir,
                bypassIran: bypassIran,
                splitMode: splitMode,
                selectedProcesses: splitProcesses,
                discordVoiceBoost: discordVoiceBoost,
                clashApiPort: _clashPort,
                clashApiSecret: _clashSecret,
                mixedProxyPort: _mixedPort,
                physicalDnsIp: physicalDnsIp,
                resolvedServerIp: resolvedServerIp,
                useRuleSets: false
            );
            await File.WriteAllTextAsync(configPath, configJson);
            (checkOk, checkErr) = await RunSingBoxConfigCheckAsync(singBoxExe, configPath);
        }

        if (!checkOk)
        {
            return (false, $"TUN config check failed: {checkErr}");
        }

        return await LaunchAndVerifySingBoxAsync(singBoxExe, configPath, isTun: true);
    }

    private async Task<(bool Ok, string? Error)> StartDirectSingBoxAsync(
        string singBoxExe,
        ServerNode node,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses,
        bool discordVoiceBoost,
        WindowsProxyMode proxyMode,
        string physicalDnsIp,
        string? resolvedServerIp)
    {
        var configPath = Path.Combine(_runtimeDir, "active_config.json");
        var configJson = SingBoxConfigBuilder.BuildJson(
            node: node,
            coreDir: _coreDir,
            bypassIran: bypassIran,
            splitMode: splitMode,
            selectedProcesses: splitProcesses,
            discordVoiceBoost: discordVoiceBoost,
            clashApiPort: _clashPort,
            clashApiSecret: _clashSecret,
            mixedProxyPort: _mixedPort,
            proxyMode: proxyMode,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            useRuleSets: true
        );
        await File.WriteAllTextAsync(configPath, configJson);

        var (checkOk, checkErr) = await RunSingBoxConfigCheckAsync(singBoxExe, configPath);
        if (!checkOk && bypassIran)
        {
            LogReceived?.Invoke($"sing-box config check failed with .srs ({checkErr}); retrying with built-in Iran rules...", LogLevel.Warn);
            configJson = SingBoxConfigBuilder.BuildJson(
                node: node,
                coreDir: _coreDir,
                bypassIran: bypassIran,
                splitMode: splitMode,
                selectedProcesses: splitProcesses,
                discordVoiceBoost: discordVoiceBoost,
                clashApiPort: _clashPort,
                clashApiSecret: _clashSecret,
                mixedProxyPort: _mixedPort,
                proxyMode: proxyMode,
                physicalDnsIp: physicalDnsIp,
                resolvedServerIp: resolvedServerIp,
                useRuleSets: false
            );
            await File.WriteAllTextAsync(configPath, configJson);
            (checkOk, checkErr) = await RunSingBoxConfigCheckAsync(singBoxExe, configPath);
        }

        if (!checkOk)
        {
            LogReceived?.Invoke($"Config validation failed: {checkErr}", LogLevel.Error);
            return (false, $"تنظیمات این سرور معتبر نیست: {checkErr}");
        }

        var (ok, err) = await LaunchAndVerifySingBoxAsync(singBoxExe, configPath, isTun: proxyMode == WindowsProxyMode.Tun);
        if (!ok) return (false, err);

        _activeProxyMode = proxyMode;
        if (proxyMode == WindowsProxyMode.SystemProxy)
        {
            if (!_systemProxy.Enable(_mixedPort, out var spErr))
            {
                StopSingBoxOnly();
                return (false, $"فعال‌سازی System Proxy ناموفق بود: {spErr}");
            }
            _activeEngineLabel = "sing-box + Proxy";
            LogReceived?.Invoke($"sing-box System Proxy active on 127.0.0.1:{_mixedPort} -> {node.Remark} [{node.Protocol}]", LogLevel.Success);
        }
        else
        {
            _activeEngineLabel = "sing-box + TUN";
            LogReceived?.Invoke($"sing-box TUN active (mixed=127.0.0.1:{_mixedPort}) -> {node.Remark} [{node.Protocol}]", LogLevel.Success);
        }
        return (true, null);
    }

    private async Task<(bool Ok, string? Error)> LaunchAndVerifySingBoxAsync(string singBoxExe, string configPath, bool isTun)
    {
        var psi = new ProcessStartInfo
        {
            FileName = singBoxExe,
            Arguments = $"run -c \"{configPath}\"",
            WorkingDirectory = _coreDir,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };

        var proc = new Process { StartInfo = psi, EnableRaisingEvents = true };
        AttachProcessLogging(proc, "TUN");
        proc.Exited += (_, _) => OnCoreProcessExited(proc, "sing-box");

        if (!proc.Start())
        {
            proc.Dispose();
            return (false, "اجرای هسته sing-box ناموفق بود.");
        }

        lock (_procLock)
        {
            _singBoxProcess = proc;
            _usesSingBox = true;
        }

        proc.BeginOutputReadLine();
        proc.BeginErrorReadLine();

        // Wait up to 5s for Clash API or Mixed inbound listener
        var apiReady = false;
        for (var i = 0; i < 20; i++)
        {
            if (!IsProcessAlive(proc))
            {
                var errDetail = !string.IsNullOrWhiteSpace(_lastCoreError)
                    ? $"هسته TUN بسته شد: {_lastCoreError}"
                    : "هسته TUN بلافاصله بسته شد.";
                return (false, errDetail);
            }
            if (await ProbeClashApiAsync() || await ProbeTcpPortAsync(_mixedPort))
            {
                apiReady = true;
                break;
            }
            await Task.Delay(250);
        }

        if (!IsProcessAlive(proc))
        {
            return (false, _lastCoreError ?? "هسته TUN هنگام راه‌اندازی متوقف شد.");
        }

        // Verify Wintun interface GloryTUN is actually UP when TUN mode was requested
        if (isTun)
        {
            var tunUp = false;
            for (var i = 0; i < 8; i++)
            {
                if (!IsProcessAlive(proc)) return (false, _lastCoreError ?? "هسته TUN هنگام ایجاد کارت شبکه متوقف شد.");
                if (IsGloryTunInterfaceUp())
                {
                    tunUp = true;
                    break;
                }
                await Task.Delay(250);
            }

            if (!tunUp)
            {
                LogReceived?.Invoke($"GloryTUN network adapter did not come UP (apiReady={apiReady}).", LogLevel.Warn);
                return (false, "کارت شبکه مجازی GloryTUN ایجاد نشد.");
            }
        }

        return (true, null);
    }

    private void AttachProcessLogging(Process proc, string prefix)
    {
        proc.OutputDataReceived += (_, e) =>
        {
            if (string.IsNullOrWhiteSpace(e.Data)) return;
            var line = e.Data.Trim();
            var isErr = line.Contains("ERROR", StringComparison.OrdinalIgnoreCase) ||
                        line.Contains("FATAL", StringComparison.OrdinalIgnoreCase) ||
                        line.Contains("failed to", StringComparison.OrdinalIgnoreCase);
            if (isErr)
            {
                _lastCoreError = line.Length > 220 ? line[^220..] : line;
            }
            LogReceived?.Invoke($"[{prefix}] {line}", isErr ? LogLevel.Error : LogLevel.Info);
        };

        proc.ErrorDataReceived += (_, e) =>
        {
            if (string.IsNullOrWhiteSpace(e.Data)) return;
            var line = e.Data.Trim();
            var isErr = line.Contains("ERROR", StringComparison.OrdinalIgnoreCase) ||
                        line.Contains("FATAL", StringComparison.OrdinalIgnoreCase) ||
                        line.Contains("failed to", StringComparison.OrdinalIgnoreCase);
            var isWarn = line.Contains("WARN", StringComparison.OrdinalIgnoreCase);
            if (isErr || (isWarn && _lastCoreError == null))
            {
                _lastCoreError = line.Length > 220 ? line[^220..] : line;
            }
            var lvl = isErr ? LogLevel.Error : isWarn ? LogLevel.Warn : LogLevel.Info;
            LogReceived?.Invoke($"[{prefix}] {line}", lvl);
        };
    }

    private void OnCoreProcessExited(Process exitedProc, string coreName)
    {
        if (_intentionalStop) return;

        // Ignore exit if this process was already intentionally swapped out (e.g., TUN -> System Proxy fallback)
        bool isActiveTracked;
        lock (_procLock)
        {
            isActiveTracked = ReferenceEquals(exitedProc, _xrayProcess) || ReferenceEquals(exitedProc, _singBoxProcess);
        }
        if (!isActiveTracked) return;

        StopSyncInternal();
        int exitCode = -1;
        try { exitCode = exitedProc.ExitCode; } catch { }
        CoreExited?.Invoke(exitCode == 0 ? null : $"هسته {coreName} با کد {exitCode} متوقف شد.");
    }

    /// <summary>
    /// Non-blocking, deadlock-free core termination safe to invoke from UI thread.
    /// </summary>
    public Task StopAsync()
    {
        return Task.Run(StopSyncInternal);
    }

    public void StopImmediateForExit()
    {
        StopSyncInternal();
    }

    private void StopSingBoxOnly()
    {
        Process? sbToKill;
        lock (_procLock)
        {
            sbToKill = _singBoxProcess;
            _singBoxProcess = null;
            _usesSingBox = false;
        }
        KillProcessSafely(sbToKill);
    }

    private void StopSyncInternal()
    {
        _intentionalStop = true;
        _systemProxy.Disable();

        Process? xrayToKill;
        Process? sbToKill;
        lock (_procLock)
        {
            xrayToKill = _xrayProcess;
            sbToKill = _singBoxProcess;
            _xrayProcess = null;
            _singBoxProcess = null;
            _usesXray = false;
            _usesSingBox = false;
        }

        KillProcessSafely(sbToKill);
        KillProcessSafely(xrayToKill);

        _lastObservedProxyUpload = -1;
        _lastObservedProxyDownload = -1;
        _lastTrafficSampleUtc = DateTimeOffset.MinValue;
    }

    private static void KillProcessSafely(Process? proc)
    {
        if (proc == null) return;
        try
        {
            proc.EnableRaisingEvents = false;
            if (!proc.HasExited)
            {
                proc.Kill(entireProcessTree: true);
                proc.WaitForExit(2000);
            }
        }
        catch { }
        finally
        {
            try { proc.Dispose(); } catch { }
        }
    }

    private static bool IsProcessAlive(Process? proc)
    {
        if (proc == null) return false;
        try { return !proc.HasExited; }
        catch { return false; }
    }

    /// <summary>
    /// Measures real end-to-end HTTP delay through the active proxy pipeline.
    /// </summary>
    public async Task<(int DelayMs, string? Error)> TestRealTunnelDelayAsync(CancellationToken ct = default)
    {
        if (!IsRunning) return (-1, "Core is not running");
        return await ProbeProxyEndpointsAsync(ActiveHttpProxyPort, ActiveSocksProxyPort, ct).ConfigureAwait(false);
    }

    private async Task<(int DelayMs, string? Error)> ProbeProxyEndpointsAsync(int httpPort, int socksPort, CancellationToken ct)
    {
        var proxyUrls = httpPort == socksPort
            ? new[] { $"http://127.0.0.1:{httpPort}", $"socks5://127.0.0.1:{socksPort}" }
            : new[] { $"http://127.0.0.1:{httpPort}", $"socks5://127.0.0.1:{socksPort}" };

        var testUrls = new[]
        {
            "http://cp.cloudflare.com/generate_204",
            "https://www.gstatic.com/generate_204",
            "https://cp.cloudflare.com/generate_204"
        };

        string? lastError = null;
        try
        {
            for (var attempt = 0; attempt < 2; attempt++)
            {
                if (!IsRunning || ct.IsCancellationRequested) return (-1, "Cancelled");
                foreach (var proxyUrl in proxyUrls)
                {
                    using var handler = new SocketsHttpHandler
                    {
                        Proxy = new WebProxy(proxyUrl),
                        UseProxy = true,
                        AllowAutoRedirect = false,
                        ConnectTimeout = TimeSpan.FromSeconds(4),
                        PooledConnectionLifetime = TimeSpan.Zero
                    };
                    using var client = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(5) };

                    foreach (var url in testUrls)
                    {
                        try
                        {
                            var sw = Stopwatch.StartNew();
                            using var resp = await client.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
                            sw.Stop();
                            var code = (int)resp.StatusCode;
                            if (code is >= 200 and < 400)
                            {
                                return ((int)Math.Max(1, sw.ElapsedMilliseconds), null);
                            }
                            lastError = $"HTTP {code} from {url}";
                        }
                        catch (OperationCanceledException) when (ct.IsCancellationRequested)
                        {
                            return (-1, "Cancelled");
                        }
                        catch (Exception ex)
                        {
                            lastError = ex.InnerException?.Message ?? ex.Message;
                        }
                    }
                }
                if (attempt == 0)
                {
                    await Task.Delay(500, ct).ConfigureAwait(false);
                }
            }
        }
        catch (Exception ex)
        {
            lastError = ex.Message;
        }

        var combined = !string.IsNullOrWhiteSpace(_lastCoreError) ? _lastCoreError : lastError;
        if (!string.IsNullOrWhiteSpace(combined))
        {
            LogReceived?.Invoke($"Tunnel probe failed: {combined}", LogLevel.Warn);
        }
        return (-1, combined);
    }

    public async Task<LiveTrafficSample> SampleTrafficAsync()
    {
        if (!IsRunning) return new LiveTrafficSample(0, 0, 0, 0);

        // When sing-box is active (TUN mode or direct sing-box), read fast in-memory Clash API totals
        if (_usesSingBox)
        {
            return await SampleClashApiTrafficAsync();
        }

        // When running pure Xray-core System Proxy mode, poll Xray StatsService every ~2s
        if (_usesXray)
        {
            return await SampleXrayStatsTrafficAsync();
        }

        return new LiveTrafficSample(0, 0, 0, 0);
    }

    private async Task<LiveTrafficSample> SampleClashApiTrafficAsync()
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, $"http://127.0.0.1:{_clashPort}/connections");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _clashSecret);
            using var resp = await _clashHttp.SendAsync(req);
            if (!resp.IsSuccessStatusCode) return new LiveTrafficSample(0, 0, 0, 0);

            var body = await resp.Content.ReadAsStringAsync();
            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;

            var totalUp = root.TryGetProperty("uploadTotal", out var u) && u.TryGetInt64(out var uv) ? uv : 0L;
            var totalDown = root.TryGetProperty("downloadTotal", out var d) && d.TryGetInt64(out var dv) ? dv : 0L;

            return ComputeTrafficDelta(totalUp, totalDown);
        }
        catch
        {
            return new LiveTrafficSample(0, 0, 0, 0);
        }
    }

    private async Task<LiveTrafficSample> SampleXrayStatsTrafficAsync()
    {
        var now = DateTimeOffset.UtcNow;
        if (_lastTrafficSampleUtc != DateTimeOffset.MinValue && (now - _lastTrafficSampleUtc).TotalMilliseconds < 1800)
        {
            return new LiveTrafficSample(0, 0, 0, 0);
        }
        if (Interlocked.CompareExchange(ref _xrayStatsBusy, 1, 0) != 0)
        {
            return new LiveTrafficSample(0, 0, 0, 0);
        }

        try
        {
            var xrayExe = Path.Combine(_coreDir, "xray.exe");
            if (!File.Exists(xrayExe)) return new LiveTrafficSample(0, 0, 0, 0);

            var psi = new ProcessStartInfo
            {
                FileName = xrayExe,
                Arguments = $"api statsquery --server=127.0.0.1:{_xrayApiPort} -pattern \"outbound>>>proxy\"",
                WorkingDirectory = _coreDir,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };

            using var p = Process.Start(psi);
            if (p == null) return new LiveTrafficSample(0, 0, 0, 0);

            using var cts = new CancellationTokenSource(1500);
            var stdout = await p.StandardOutput.ReadToEndAsync(cts.Token).ConfigureAwait(false);
            await p.WaitForExitAsync(cts.Token).ConfigureAwait(false);
            if (p.ExitCode != 0 || string.IsNullOrWhiteSpace(stdout))
                return new LiveTrafficSample(0, 0, 0, 0);

            long totalUp = 0;
            long totalDown = 0;
            foreach (Match m in XrayStatBlockRegex.Matches(stdout))
            {
                if (!long.TryParse(m.Groups[2].Value, out var val)) continue;
                if (m.Groups[1].Value.Equals("uplink", StringComparison.OrdinalIgnoreCase))
                    totalUp = val;
                else if (m.Groups[1].Value.Equals("downlink", StringComparison.OrdinalIgnoreCase))
                    totalDown = val;
            }

            return ComputeTrafficDelta(totalUp, totalDown);
        }
        catch
        {
            return new LiveTrafficSample(0, 0, 0, 0);
        }
        finally
        {
            Interlocked.Exchange(ref _xrayStatsBusy, 0);
        }
    }

    private LiveTrafficSample ComputeTrafficDelta(long totalUp, long totalDown)
    {
        var now = DateTimeOffset.UtcNow;
        var elapsedSec = _lastTrafficSampleUtc == DateTimeOffset.MinValue
            ? 1.0
            : Math.Max(0.5, (now - _lastTrafficSampleUtc).TotalSeconds);

        long dTx = 0;
        long dRx = 0;
        if (_lastObservedProxyUpload >= 0 && totalUp >= _lastObservedProxyUpload)
            dTx = totalUp - _lastObservedProxyUpload;
        if (_lastObservedProxyDownload >= 0 && totalDown >= _lastObservedProxyDownload)
            dRx = totalDown - _lastObservedProxyDownload;

        _lastObservedProxyUpload = totalUp;
        _lastObservedProxyDownload = totalDown;
        _lastTrafficSampleUtc = now;

        var upPerSec = (long)(dTx / elapsedSec);
        var downPerSec = (long)(dRx / elapsedSec);
        return new LiveTrafficSample(upPerSec, downPerSec, dTx, dRx);
    }

    private static bool IsGloryTunInterfaceUp()
    {
        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                var name = (nic.Name + " " + nic.Description).ToLowerInvariant();
                if (name.Contains("glorytun") || name.Contains("wintun"))
                {
                    return true;
                }
            }
        }
        catch { }
        return false;
    }

    private void EnsureWindowsFirewallRulesOnce(string xrayExe, string singBoxExe)
    {
        if (_firewallRulesAttempted) return;
        _firewallRulesAttempted = true;

        try
        {
            if (File.Exists(xrayExe))
            {
                TryAddFirewallRule("GloryVPN-Xray-Core", xrayExe);
            }
            if (File.Exists(singBoxExe))
            {
                TryAddFirewallRule("GloryVPN-SingBox-TUN", singBoxExe);
            }
        }
        catch { }
    }

    private static void TryAddFirewallRule(string ruleName, string exePath)
    {
        try
        {
            // Check if rule already exists first to avoid duplicate firewall entries
            var showPsi = new ProcessStartInfo
            {
                FileName = "netsh",
                Arguments = $"advfirewall firewall show rule name=\"{ruleName}\"",
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using (var showProc = Process.Start(showPsi))
            {
                if (showProc != null)
                {
                    showProc.WaitForExit(1200);
                    if (showProc.ExitCode == 0) return;
                }
            }

            var addPsi = new ProcessStartInfo
            {
                FileName = "netsh",
                Arguments = $"advfirewall firewall add rule name=\"{ruleName}\" dir=in action=allow program=\"{exePath}\" enable=yes profile=any",
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var addProc = Process.Start(addPsi);
            addProc?.WaitForExit(1500);

            var outPsi = new ProcessStartInfo
            {
                FileName = "netsh",
                Arguments = $"advfirewall firewall add rule name=\"{ruleName}-Out\" dir=out action=allow program=\"{exePath}\" enable=yes profile=any",
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var outProc = Process.Start(outPsi);
            outProc?.WaitForExit(1500);
        }
        catch { }
    }

    private static string DetectPhysicalDnsServerIp()
    {
        try
        {
            var candidates = new List<(int Priority, string Ip)>();
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                var name = (nic.Name + " " + nic.Description).ToLowerInvariant();
                if (name.Contains("glorytun") || name.Contains("wintun") || name.Contains("tap-") ||
                    name.Contains("wireguard") || name.Contains("vethernet") || name.Contains("wsl") ||
                    name.Contains("hyper-v") || name.Contains("vmware") || name.Contains("virtualbox") ||
                    name.Contains("zerotier") || name.Contains("tailscale") || name.Contains("bluetooth"))
                {
                    continue;
                }

                var props = nic.GetIPProperties();
                var hasGateway = props.GatewayAddresses.Any(g =>
                    g.Address.AddressFamily == AddressFamily.InterNetwork &&
                    !g.Address.Equals(IPAddress.Any));

                foreach (var dns in props.DnsAddresses)
                {
                    if (dns.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (IPAddress.IsLoopback(dns) || dns.Equals(IPAddress.Any)) continue;
                    var ipStr = dns.ToString();
                    if (ipStr.StartsWith("198.18.", StringComparison.Ordinal) || ipStr.StartsWith("169.254.", StringComparison.Ordinal))
                        continue;

                    var priority = hasGateway ? 0 : 1;
                    candidates.Add((priority, ipStr));
                }
            }

            var best = candidates.OrderBy(c => c.Priority).FirstOrDefault();
            if (!string.IsNullOrWhiteSpace(best.Ip))
            {
                return best.Ip;
            }
        }
        catch { }

        return "223.5.5.5";
    }

    private static async Task<string?> PreResolveServerIpv4Async(string host)
    {
        var cleaned = (host ?? string.Empty).Trim().Trim('[', ']');
        if (string.IsNullOrWhiteSpace(cleaned)) return null;
        if (IPAddress.TryParse(cleaned, out _)) return null;

        try
        {
            using var cts = new CancellationTokenSource(2500);
            var addrs = await Dns.GetHostAddressesAsync(cleaned, AddressFamily.InterNetwork, cts.Token).ConfigureAwait(false);
            foreach (var addr in addrs)
            {
                if (addr.AddressFamily == AddressFamily.InterNetwork && IsPublicIpv4(addr))
                {
                    return addr.ToString();
                }
            }
        }
        catch { }

        return null;
    }

    private static bool IsPublicIpv4(IPAddress ip)
    {
        var b = ip.GetAddressBytes();
        if (b[0] is 0 or 10 or 127) return false;
        if (b[0] == 169 && b[1] == 254) return false;
        if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return false;
        if (b[0] == 192 && b[1] == 168) return false;
        if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return false;
        if (b[0] == 198 && b[1] is 18 or 19) return false;
        return true;
    }

    private static int FindFreeLoopbackPort(int preferred)
    {
        for (var offset = 0; offset < 25; offset++)
        {
            var candidate = preferred + offset;
            if (IsLoopbackPortFree(candidate)) return candidate;
        }
        try
        {
            using var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            var port = ((IPEndPoint)listener.LocalEndpoint).Port;
            listener.Stop();
            return port;
        }
        catch
        {
            return preferred;
        }
    }

    private static bool IsLoopbackPortFree(int port)
    {
        try
        {
            using var listener = new TcpListener(IPAddress.Loopback, port);
            listener.Start();
            listener.Stop();
            return true;
        }
        catch
        {
            return false;
        }
    }

    private async Task<(bool Ok, string Error)> RunXrayConfigTestAsync(string xrayExe, string configPath)
    {
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = xrayExe,
                Arguments = $"run -test -c \"{configPath}\"",
                WorkingDirectory = _coreDir,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            psi.Environment["XRAY_LOCATION_ASSET"] = _coreDir;

            using var p = Process.Start(psi);
            if (p == null) return (true, string.Empty);
            var stdout = await p.StandardOutput.ReadToEndAsync();
            var stderr = await p.StandardError.ReadToEndAsync();
            await p.WaitForExitAsync();
            if (p.ExitCode == 0) return (true, string.Empty);
            var errText = !string.IsNullOrWhiteSpace(stderr) ? stderr.Trim() : stdout.Trim();
            return (false, errText);
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    private static async Task<(bool Ok, string Error)> RunSingBoxConfigCheckAsync(string singBoxExe, string configPath)
    {
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = singBoxExe,
                Arguments = $"check -c \"{configPath}\"",
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var p = Process.Start(psi);
            if (p == null) return (true, string.Empty);
            var stderr = await p.StandardError.ReadToEndAsync();
            await p.WaitForExitAsync();
            return p.ExitCode == 0 ? (true, string.Empty) : (false, stderr.Trim());
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    private async Task<bool> ProbeClashApiAsync()
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, $"http://127.0.0.1:{_clashPort}/version");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _clashSecret);
            using var resp = await _clashHttp.SendAsync(req);
            return resp.IsSuccessStatusCode;
        }
        catch
        {
            return false;
        }
    }

    private static async Task<bool> ProbeTcpPortAsync(int port)
    {
        try
        {
            using var cts = new CancellationTokenSource(300);
            using var tcp = new TcpClient();
            await tcp.ConnectAsync(IPAddress.Loopback, port, cts.Token).ConfigureAwait(false);
            return true;
        }
        catch
        {
            return false;
        }
    }

    private void KillStaleCoreProcesses()
    {
        KillStaleByPath("sing-box", Path.Combine(_coreDir, "sing-box.exe"));
        KillStaleByPath("xray", Path.Combine(_coreDir, "xray.exe"));
    }

    private static void KillStaleByPath(string processName, string expectedPath)
    {
        try
        {
            foreach (var p in Process.GetProcessesByName(processName))
            {
                try
                {
                    var path = p.MainModule?.FileName;
                    if (string.Equals(path, expectedPath, StringComparison.OrdinalIgnoreCase))
                    {
                        p.Kill(entireProcessTree: true);
                        p.WaitForExit(1500);
                    }
                }
                catch { }
                finally { p.Dispose(); }
            }
        }
        catch { }
    }

    public void Dispose()
    {
        StopSyncInternal();
        _clashHttp.Dispose();
    }
}
