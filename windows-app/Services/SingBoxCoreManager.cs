using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Principal;
using System.Text;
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
/// Dual-mode Glory VPN Windows Engine:
///
/// 1. Isolated TUN Mode (Default when running as Administrator & sing-box.exe is bundled):
///    Windows Apps (TCP + UDP / Discord Voice & Go Live)
///      -> sing-box Wintun (`glory-tun`, strict_route=false, per-app process_name isolation)
///         -> Bypassed / Unselected Apps -> Physical NIC (direct, zero interference!)
///         -> Proxied Apps (TCP + UDP)   -> Xray-core v26 `proxy-socks` (127.0.0.1, udp=true) -> VPN Server
///
/// 2. System Proxy Mode (Automatic zero-UAC fallback or explicit user choice):
///    Windows System Proxy (127.0.0.1:DispatchHttpPort)
///      -> SmartProxyDispatcher (Windows iphlpapi.dll PID detection)
///         -> Bypassed App -> Xray `direct-http`/`direct-socks` -> Direct
///         -> Proxied App  -> Xray `proxy-http`/`proxy-socks`   -> VPN Server
/// </summary>
public sealed class SingBoxCoreManager : IDisposable
{
    private static readonly Encoding Utf8NoBom = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false);

    private static readonly Regex XrayStatBlockRegex = new(
        @"""name""\s*:\s*""outbound>>>proxy>>>traffic>>>(uplink|downlink)""[\s\S]*?""value""\s*:\s*""?(\d+)""?",
        RegexOptions.Compiled | RegexOptions.IgnoreCase
    );

    private readonly string _coreDir;
    private readonly string _runtimeDir;
    private readonly WindowsSystemProxyManager _systemProxy;
    private readonly SmartProxyDispatcher _dispatcher;
    private readonly object _procLock = new();

    private Process? _xrayProcess;
    private Process? _singBoxTunProcess;
    private volatile bool _intentionalStop;
    private volatile WindowsProxyMode _activeMode = WindowsProxyMode.SystemProxy;

    private int _dispatchSocksPort = 10808;
    private int _dispatchHttpPort = 10809;
    private int _xrayProxySocksPort = 10818;
    private int _xrayProxyHttpPort = 10819;
    private int _xrayDirectSocksPort = 10828;
    private int _xrayDirectHttpPort = 10829;
    private int _xrayApiPort = 10830;

    private long _lastObservedProxyUpload = -1;
    private long _lastObservedProxyDownload = -1;
    private DateTimeOffset _lastTrafficSampleUtc = DateTimeOffset.MinValue;
    private int _xrayStatsBusy;
    private volatile string? _lastCoreError;

    // Remembered active TUN parameters for clean live-restarting of sing-box when split rules change
    private ServerNode? _activeNode;
    private string _activePhysicalDnsIp = "223.5.5.5";
    private string? _activeResolvedServerIp;
    private bool _activeBypassIran = true;

    public event Action<string, LogLevel>? LogReceived;
    public event Action<string?>? CoreExited;
    public event Action? SplitActivityChanged;

    public int ActiveHttpProxyPort => _activeMode == WindowsProxyMode.Tun ? _xrayProxyHttpPort : _dispatchHttpPort;
    public int ActiveSocksProxyPort => _activeMode == WindowsProxyMode.Tun ? _xrayProxySocksPort : _dispatchSocksPort;
    public WindowsProxyMode ActiveMode => _activeMode;
    public bool IsTunActive => _activeMode == WindowsProxyMode.Tun && IsProcessAlive(_singBoxTunProcess);
    public string ActiveEngineLabel => IsTunActive
        ? "TUN • TCP+UDP"
        : "System Proxy";
    public string CoreDirectory => _coreDir;

    public bool IsRunning
    {
        get
        {
            lock (_procLock)
            {
                if (!IsProcessAlive(_xrayProcess)) return false;
                return _activeMode == WindowsProxyMode.Tun
                    ? IsProcessAlive(_singBoxTunProcess)
                    : _dispatcher.IsRunning;
            }
        }
    }

    public SingBoxCoreManager(string dataDir)
    {
        _coreDir = Path.Combine(AppContext.BaseDirectory, "core");
        _runtimeDir = Path.Combine(dataDir, "runtime");
        Directory.CreateDirectory(_runtimeDir);
        _systemProxy = new WindowsSystemProxyManager(_runtimeDir);
        _dispatcher = new SmartProxyDispatcher();
        _dispatcher.LogReceived += (msg, lvl) => LogReceived?.Invoke(msg, lvl);
        _dispatcher.ActivityChanged += () => SplitActivityChanged?.Invoke();
    }

    public static bool IsRunningAsAdministrator()
    {
        try
        {
            using var identity = WindowsIdentity.GetCurrent();
            var principal = new WindowsPrincipal(identity);
            return principal.IsInRole(WindowsBuiltInRole.Administrator);
        }
        catch
        {
            return false;
        }
    }

    public static bool TryRestartAsAdministrator(out string? error)
    {
        error = null;
        try
        {
            var exePath = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(exePath) || !File.Exists(exePath))
            {
                error = "مسیر فایل اجرایی برنامه یافت نشد.";
                return false;
            }

            var psi = new ProcessStartInfo
            {
                FileName = exePath,
                Arguments = "--wait-previous",
                UseShellExecute = true,
                Verb = "runas",
                WorkingDirectory = AppContext.BaseDirectory
            };
            Process.Start(psi);
            return true;
        }
        catch (System.ComponentModel.Win32Exception ex) when (ex.NativeErrorCode == 1223)
        {
            error = "درخواست دسترسی مدیر (UAC) توسط کاربر لغو شد.";
            return false;
        }
        catch (Exception ex)
        {
            error = ex.Message;
            return false;
        }
    }

    public bool IsTunBinaryAvailable()
    {
        return File.Exists(Path.Combine(_coreDir, "sing-box.exe")) &&
               File.Exists(Path.Combine(_coreDir, "wintun.dll"));
    }

    public void CleanupStaleSystemProxyOnStartup()
    {
        _systemProxy.CleanupStaleProxyOnStartup();
    }

    public bool IsCoreBinaryAvailable(out string missingMessage)
    {
        var xrayExe = Path.Combine(_coreDir, "xray.exe");
        if (!File.Exists(xrayExe))
        {
            missingMessage = $"فایل هسته Xray-core (xray.exe) در مسیر {_coreDir} یافت نشد.";
            return false;
        }
        missingMessage = string.Empty;
        return true;
    }

    /// <summary>
    /// Hot-reloads per-application Split Tunneling rules on SmartProxyDispatcher (System Proxy mode).
    /// </summary>
    public void UpdateSplitAppsLive(SplitTunnelMode splitMode, IEnumerable<string> splitProcesses)
    {
        _dispatcher.UpdateSplitRules(splitMode, splitProcesses);
    }

    /// <summary>
    /// Live-reloads sing-box Wintun split rules while keeping Xray-core running seamlessly.
    /// </summary>
    public async Task<(bool Ok, string? Error)> ReloadTunRulesLiveAsync(
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses,
        IEnumerable<string>? directDomains,
        IEnumerable<string>? proxyDomains,
        bool adBlockEnabled = false)
    {
        if (!IsTunActive || _activeNode == null) return (true, null);

        var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
        if (!File.Exists(singBoxExe)) return (false, "sing-box.exe missing");

        _activeBypassIran = bypassIran;
        _intentionalStop = true;
        Process? oldTun;
        lock (_procLock)
        {
            oldTun = _singBoxTunProcess;
            _singBoxTunProcess = null;
        }
        KillProcessSafely(oldTun);
        await Task.Delay(250);
        _intentionalStop = false;

        return await StartSingBoxTunAsync(
            singBoxExe: singBoxExe,
            node: _activeNode,
            physicalDnsIp: _activePhysicalDnsIp,
            resolvedServerIp: _activeResolvedServerIp,
            bypassIran: bypassIran,
            splitMode: splitMode,
            splitProcesses: splitProcesses?.ToList() ?? new List<string>(),
            directDomains: directDomains?.ToList() ?? new List<string>(),
            proxyDomains: proxyDomains?.ToList() ?? new List<string>(),
            adBlockEnabled: adBlockEnabled
        );
    }

    public void UpdateSystemProxyBypassDomainsLive(IEnumerable<string>? directDomains)
    {
        if (_activeMode == WindowsProxyMode.SystemProxy)
        {
            _systemProxy.UpdateBypassDomains(directDomains);
        }
    }

    public List<SplitActivityEntry> GetRecentSplitActivity(int maxItems = 12) =>
        _dispatcher.GetRecentActivitySnapshot(maxItems);

    public async Task<(bool Ok, string? NoticeOrError)> StartAsync(
        ServerNode node,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses,
        IEnumerable<string>? directDomains = null,
        IEnumerable<string>? proxyDomains = null,
        WindowsProxyMode preferredMode = WindowsProxyMode.Tun,
        bool adBlockEnabled = false)
    {
        await StopAsync();

        if (!IsCoreBinaryAvailable(out var missing))
        {
            LogReceived?.Invoke(missing, LogLevel.Error);
            return (false, missing);
        }

        if (!XrayConfigBuilder.SupportsXray(node))
        {
            var err = $"پروتکل {node.Protocol} در هسته Xray-core ویندوز پشتیبانی نمی‌شود.";
            LogReceived?.Invoke(err, LogLevel.Error);
            return (false, err);
        }

        var xrayExe = Path.Combine(_coreDir, "xray.exe");
        var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
        var directList = directDomains?.ToList() ?? new List<string>();
        var proxyList = proxyDomains?.ToList() ?? new List<string>();
        var procList = splitProcesses?.ToList() ?? new List<string>();

        var wantsTun = preferredMode == WindowsProxyMode.Tun;
        var isAdmin = IsRunningAsAdministrator();
        var hasTunFiles = IsTunBinaryAvailable();
        var canUseTun = wantsTun && isAdmin && hasTunFiles;
        string? fallbackNotice = null;

        if (wantsTun && !canUseTun)
        {
            fallbackNotice = !hasTunFiles
                ? "فایل‌های تانل (sing-box/wintun) موجود نیست؛ اتصال با حالت System Proxy برقرار شد."
                : "برای حالت تانل و ویس دیسکورد (UDP)، برنامه را با دسترسی Administrator اجرا کنید. فعلاً با System Proxy متصل شد.";
            LogReceived?.Invoke(fallbackNotice, LogLevel.Warn);
        }

        try
        {
            await Task.Run(KillStaleCoreProcesses);

            var physicalDnsIp = await Task.Run(DetectPhysicalDnsServerIp);
            var resolvedServerIp = await PreResolveServerIpv4Async(node.Host);
            _activeNode = node;
            _activePhysicalDnsIp = physicalDnsIp;
            _activeResolvedServerIp = resolvedServerIp;
            _activeBypassIran = bypassIran;

            LogReceived?.Invoke(
                $"Glory Core starting ({(canUseTun ? "Isolated TUN TCP+UDP" : "System Proxy")}) -> Server={(resolvedServerIp ?? node.Host)}:{node.Port}, DNS={physicalDnsIp}, Split={splitMode} ({procList.Count} apps)",
                LogLevel.Info
            );

            // Allocate 7 distinct free loopback ports
            var usedPorts = new HashSet<int>();
            _dispatchSocksPort = FindDistinctFreePort(10808, usedPorts);
            _dispatchHttpPort = FindDistinctFreePort(10809, usedPorts);
            _xrayProxySocksPort = FindDistinctFreePort(10818, usedPorts);
            _xrayProxyHttpPort = FindDistinctFreePort(10819, usedPorts);
            _xrayDirectSocksPort = FindDistinctFreePort(10828, usedPorts);
            _xrayDirectHttpPort = FindDistinctFreePort(10829, usedPorts);
            _xrayApiPort = FindDistinctFreePort(10830, usedPorts);

            _lastObservedProxyUpload = -1;
            _lastObservedProxyDownload = -1;
            _lastTrafficSampleUtc = DateTimeOffset.MinValue;
            _lastCoreError = null;
            _intentionalStop = false;

            var (xrayOk, xrayErr) = await StartXrayCoreAsync(
                xrayExe: xrayExe,
                node: node,
                bypassIran: bypassIran,
                physicalDnsIp: physicalDnsIp,
                resolvedServerIp: resolvedServerIp,
                directDomains: directList,
                proxyDomains: proxyList,
                adBlockEnabled: adBlockEnabled
            );
            if (!xrayOk)
            {
                await StopAsync();
                return (false, xrayErr ?? "اجرای هسته Xray-core ناموفق بود.");
            }

            if (canUseTun)
            {
                var (tunOk, tunErr) = await StartSingBoxTunAsync(
                    singBoxExe: singBoxExe,
                    node: node,
                    physicalDnsIp: physicalDnsIp,
                    resolvedServerIp: resolvedServerIp,
                    bypassIran: bypassIran,
                    splitMode: splitMode,
                    splitProcesses: procList,
                    directDomains: directList,
                    proxyDomains: proxyList,
                    adBlockEnabled: adBlockEnabled
                );

                if (tunOk)
                {
                    _activeMode = WindowsProxyMode.Tun;
                    // Ensure Windows System Proxy is OFF in TUN mode so bypassed/unselected apps stay clean!
                    _systemProxy.Disable();

                    LogReceived?.Invoke(
                        $"Connected via Isolated Wintun TUN (TCP+UDP) -> Xray SOCKS5 127.0.0.1:{_xrayProxySocksPort} -> {node.Remark} [{node.Protocol}]",
                        LogLevel.Success
                    );
                    return (true, null);
                }

                // Graceful fallback to System Proxy if Wintun interface failed
                LogReceived?.Invoke($"TUN startup failed ({tunErr}); falling back to System Proxy...", LogLevel.Warn);
                fallbackNotice = $"حالت تانل راه‌اندازی نشد ({tunErr})؛ به‌صورت خودکار با System Proxy متصل شد.";
            }

            // System Proxy pipeline (zero-admin PID-aware SmartProxyDispatcher)
            _activeMode = WindowsProxyMode.SystemProxy;
            _dispatcher.Start(
                dispatchHttpPort: _dispatchHttpPort,
                dispatchSocksPort: _dispatchSocksPort,
                xrayProxyHttpPort: _xrayProxyHttpPort,
                xrayDirectHttpPort: _xrayDirectHttpPort,
                xrayProxySocksPort: _xrayProxySocksPort,
                xrayDirectSocksPort: _xrayDirectSocksPort,
                splitMode: splitMode,
                splitProcesses: procList
            );

            if (!_systemProxy.Enable(_dispatchHttpPort, out var spErr, directList))
            {
                await StopAsync();
                return (false, $"فعال‌سازی پروکسی سیستم ویندوز ناموفق بود: {spErr}");
            }

            LogReceived?.Invoke(
                $"Connected via Xray v26 System Proxy (HTTP=127.0.0.1:{_dispatchHttpPort}, SOCKS5=127.0.0.1:{_dispatchSocksPort}) -> {node.Remark} [{node.Protocol}]",
                LogLevel.Success
            );
            return (true, fallbackNotice);
        }
        catch (Exception ex)
        {
            await StopAsync();
            LogReceived?.Invoke($"Start error: {ex.Message}", LogLevel.Error);
            return (false, ex.Message);
        }
    }

    private async Task<(bool Ok, string? Error)> StartSingBoxTunAsync(
        string singBoxExe,
        ServerNode node,
        string physicalDnsIp,
        string? resolvedServerIp,
        bool bypassIran,
        SplitTunnelMode splitMode,
        List<string> splitProcesses,
        List<string> directDomains,
        List<string> proxyDomains,
        bool adBlockEnabled)
    {
        var tunConfigPath = Path.Combine(_runtimeDir, "active_singbox_tun.json");
        var tunJson = SingBoxTunConfigBuilder.BuildJson(
            node: node,
            xrayProxySocksPort: _xrayProxySocksPort,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            bypassIran: bypassIran,
            splitMode: splitMode,
            splitProcesses: splitProcesses,
            directDomains: directDomains,
            proxyDomains: proxyDomains,
            adBlockEnabled: adBlockEnabled
        );
        await File.WriteAllTextAsync(tunConfigPath, tunJson, Utf8NoBom);

        var (checkOk, checkErr) = await RunSingBoxConfigCheckAsync(singBoxExe, tunConfigPath);
        if (!checkOk)
        {
            LogReceived?.Invoke($"sing-box TUN config check failed: {checkErr}", LogLevel.Error);
            return (false, checkErr ?? "تنظیمات تانل نامعتبر است.");
        }

        var psi = new ProcessStartInfo
        {
            FileName = singBoxExe,
            Arguments = $"run -c \"{tunConfigPath}\"",
            WorkingDirectory = _coreDir,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };

        var proc = new Process { StartInfo = psi, EnableRaisingEvents = true };
        AttachProcessLogging(proc, "TUN");
        proc.Exited += (_, _) => OnCoreProcessExited(proc);

        if (!proc.Start())
        {
            proc.Dispose();
            return (false, "اجرای هسته تانل sing-box ناموفق بود.");
        }

        lock (_procLock)
        {
            _singBoxTunProcess = proc;
        }

        proc.BeginOutputReadLine();
        proc.BeginErrorReadLine();

        // Wait up to 3.5 seconds for Wintun adapter ("glory-tun") to initialize without crashing
        for (var i = 0; i < 14; i++)
        {
            if (!IsProcessAlive(proc))
            {
                return (false, _lastCoreError ?? "هسته تانل بلافاصله بسته شد.");
            }
            if (IsGloryTunInterfaceUp())
            {
                return (true, null);
            }
            await Task.Delay(250);
        }

        if (!IsProcessAlive(proc))
        {
            return (false, _lastCoreError ?? "هسته تانل متوقف شد.");
        }

        return (true, null);
    }

    private static bool IsGloryTunInterfaceUp()
    {
        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                if (nic.Name.Contains("glory-tun", StringComparison.OrdinalIgnoreCase) ||
                    nic.Description.Contains("Wintun", StringComparison.OrdinalIgnoreCase))
                {
                    return true;
                }
            }
        }
        catch { }
        return false;
    }

    private async Task<(bool Ok, string? Error)> RunSingBoxConfigCheckAsync(string singBoxExe, string configPath)
    {
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = singBoxExe,
                Arguments = $"check -c \"{configPath}\"",
                WorkingDirectory = _coreDir,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var p = Process.Start(psi);
            if (p == null) return (false, "Cannot launch sing-box.exe");

            using var cts = new CancellationTokenSource(8000);
            var stderrTask = p.StandardError.ReadToEndAsync(cts.Token);
            var stdoutTask = p.StandardOutput.ReadToEndAsync(cts.Token);
            await p.WaitForExitAsync(cts.Token).ConfigureAwait(false);
            var stderr = await stderrTask.ConfigureAwait(false);
            var stdout = await stdoutTask.ConfigureAwait(false);

            if (p.ExitCode == 0) return (true, null);
            var combined = (stderr + "\n" + stdout).Trim();
            return (false, string.IsNullOrWhiteSpace(combined) ? $"ExitCode {p.ExitCode}" : combined);
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    private async Task<(bool Ok, string? Error)> StartXrayCoreAsync(
        string xrayExe,
        ServerNode node,
        bool bypassIran,
        string physicalDnsIp,
        string? resolvedServerIp,
        List<string> directDomains,
        List<string> proxyDomains,
        bool adBlockEnabled)
    {
        var configPath = Path.Combine(_runtimeDir, "active_xray_config.json");
        var configJson = XrayConfigBuilder.BuildJson(
            node: node,
            coreDir: _coreDir,
            bypassIran: bypassIran,
            socksPort: _xrayProxySocksPort,
            httpPort: _xrayProxyHttpPort,
            apiPort: _xrayApiPort,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            useGeoAssets: true,
            directSocksPort: _xrayDirectSocksPort,
            directHttpPort: _xrayDirectHttpPort,
            directDomains: directDomains,
            proxyDomains: proxyDomains,
            adBlockEnabled: adBlockEnabled
        );
        await File.WriteAllTextAsync(configPath, configJson, Utf8NoBom);

        var (checkOk, checkErr) = await RunXrayConfigTestAsync(xrayExe, configPath);
        if (!checkOk)
        {
            LogReceived?.Invoke($"Xray config test failed with geo assets ({checkErr}); retrying without geoip/geosite...", LogLevel.Warn);
            configJson = XrayConfigBuilder.BuildJson(
                node: node,
                coreDir: _coreDir,
                bypassIran: bypassIran,
                socksPort: _xrayProxySocksPort,
                httpPort: _xrayProxyHttpPort,
                apiPort: _xrayApiPort,
                physicalDnsIp: physicalDnsIp,
                resolvedServerIp: resolvedServerIp,
                useGeoAssets: false,
                directSocksPort: _xrayDirectSocksPort,
                directHttpPort: _xrayDirectHttpPort,
                directDomains: directDomains,
                proxyDomains: proxyDomains,
                adBlockEnabled: adBlockEnabled
            );
            await File.WriteAllTextAsync(configPath, configJson, Utf8NoBom);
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
        proc.Exited += (_, _) => OnCoreProcessExited(proc);

        if (!proc.Start())
        {
            proc.Dispose();
            return (false, "اجرای هسته Xray-core ناموفق بود.");
        }

        lock (_procLock)
        {
            _xrayProcess = proc;
        }

        proc.BeginOutputReadLine();
        proc.BeginErrorReadLine();

        for (var i = 0; i < 20; i++)
        {
            if (!IsProcessAlive(proc))
            {
                var errDetail = !string.IsNullOrWhiteSpace(_lastCoreError)
                    ? $"هسته Xray متوقف شد: {_lastCoreError}"
                    : "هسته Xray بلافاصله بسته شد. بخش لاگ را بررسی کنید.";
                return (false, errDetail);
            }
            if (await ProbeTcpPortAsync(_xrayProxySocksPort) &&
                await ProbeTcpPortAsync(_xrayProxyHttpPort) &&
                await ProbeTcpPortAsync(_xrayDirectSocksPort) &&
                await ProbeTcpPortAsync(_xrayDirectHttpPort))
            {
                return (true, null);
            }
            await Task.Delay(200);
        }

        if (!IsProcessAlive(proc))
        {
            return (false, _lastCoreError ?? "هسته Xray هنگام راه‌اندازی متوقف شد.");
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

    private void OnCoreProcessExited(Process exitedProc)
    {
        if (_intentionalStop) return;
        bool isActiveXray;
        bool isActiveTun;
        lock (_procLock)
        {
            isActiveXray = ReferenceEquals(exitedProc, _xrayProcess);
            isActiveTun = ReferenceEquals(exitedProc, _singBoxTunProcess);
        }
        if (!isActiveXray && !isActiveTun) return;

        StopSyncInternal();
        int exitCode = -1;
        try { exitCode = exitedProc.ExitCode; } catch { }
        var label = isActiveTun ? "هسته تانل (TUN)" : "هسته Xray-core";
        CoreExited?.Invoke(exitCode == 0 ? null : $"{label} با کد {exitCode} متوقف شد.");
    }

    public Task StopAsync() => Task.Run(StopSyncInternal);

    public void StopImmediateForExit() => StopSyncInternal();

    private void StopSyncInternal()
    {
        _intentionalStop = true;
        _systemProxy.Disable();
        _dispatcher.Stop();

        Process? tunToKill;
        Process? xrayToKill;
        lock (_procLock)
        {
            tunToKill = _singBoxTunProcess;
            _singBoxTunProcess = null;
            xrayToKill = _xrayProcess;
            _xrayProcess = null;
        }

        // Always terminate sing-box TUN first so Windows restores routing table cleanly before Xray stops
        KillProcessSafely(tunToKill);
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

    public async Task<(int DelayMs, string? Error)> TestRealTunnelDelayAsync(CancellationToken ct = default)
    {
        if (!IsRunning) return (-1, "Core is not running");
        return await ProbeProxyEndpointsAsync(ActiveHttpProxyPort, ActiveSocksProxyPort, ct).ConfigureAwait(false);
    }

    private async Task<(int DelayMs, string? Error)> ProbeProxyEndpointsAsync(int httpPort, int socksPort, CancellationToken ct)
    {
        var proxyUrls = new[] { $"http://127.0.0.1:{httpPort}", $"socks5://127.0.0.1:{socksPort}" };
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

        var now = DateTimeOffset.UtcNow;
        if (_lastTrafficSampleUtc != DateTimeOffset.MinValue && (now - _lastTrafficSampleUtc).TotalMilliseconds < 1500)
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

        return new LiveTrafficSample((long)(dTx / elapsedSec), (long)(dRx / elapsedSec), dTx, dRx);
    }

    private async Task<(bool Ok, string? Error)> RunXrayConfigTestAsync(string xrayExe, string configPath)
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
            if (p == null) return (false, "Cannot launch xray.exe");

            using var cts = new CancellationTokenSource(8000);
            var stderrTask = p.StandardError.ReadToEndAsync(cts.Token);
            var stdoutTask = p.StandardOutput.ReadToEndAsync(cts.Token);
            await p.WaitForExitAsync(cts.Token).ConfigureAwait(false);
            var stderr = await stderrTask.ConfigureAwait(false);
            var stdout = await stdoutTask.ConfigureAwait(false);

            if (p.ExitCode == 0) return (true, null);
            var combined = (stderr + "\n" + stdout).Trim();
            return (false, string.IsNullOrWhiteSpace(combined) ? $"ExitCode {p.ExitCode}" : combined);
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    private static async Task<bool> ProbeTcpPortAsync(int port)
    {
        try
        {
            using var tcp = new TcpClient();
            using var cts = new CancellationTokenSource(350);
            await tcp.ConnectAsync(IPAddress.Loopback, port, cts.Token).ConfigureAwait(false);
            return tcp.Connected;
        }
        catch
        {
            return false;
        }
    }

    private static async Task<string?> PreResolveServerIpv4Async(string? host)
    {
        var clean = (host ?? string.Empty).Trim().Trim('[', ']');
        if (string.IsNullOrWhiteSpace(clean)) return null;
        if (IPAddress.TryParse(clean, out _)) return null;

        try
        {
            using var cts = new CancellationTokenSource(2200);
            var addresses = await Dns.GetHostAddressesAsync(clean, cts.Token).ConfigureAwait(false);
            foreach (var addr in addresses)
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

    private static string DetectPhysicalDnsServerIp()
    {
        try
        {
            var candidates = new List<(int Score, string Ip)>();
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
                var desc = (nic.Name + " " + nic.Description).ToLowerInvariant();
                if (desc.Contains("wintun") || desc.Contains("glory") || desc.Contains("tap-") ||
                    desc.Contains("virtualbox") || desc.Contains("vmware") || desc.Contains("hyper-v"))
                    continue;

                var props = nic.GetIPProperties();
                var hasGateway = props.GatewayAddresses.Any(g =>
                    g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any));

                foreach (var dns in props.DnsAddresses)
                {
                    if (dns.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (IPAddress.IsLoopback(dns) || dns.Equals(IPAddress.Any)) continue;
                    var score = (hasGateway ? 10 : 0) + (nic.NetworkInterfaceType == NetworkInterfaceType.Ethernet ? 2 : 1);
                    candidates.Add((score, dns.ToString()));
                }
            }

            if (candidates.Count > 0)
            {
                return candidates.OrderByDescending(c => c.Score).First().Ip;
            }
        }
        catch { }
        return "223.5.5.5";
    }

    private void KillStaleCoreProcesses()
    {
        try
        {
            var myCoreDir = Path.GetFullPath(_coreDir);
            foreach (var procName in new[] { "sing-box", "xray" })
            {
                foreach (var p in Process.GetProcessesByName(procName))
                {
                    try
                    {
                        var path = p.MainModule?.FileName;
                        if (!string.IsNullOrWhiteSpace(path) &&
                            Path.GetFullPath(path).StartsWith(myCoreDir, StringComparison.OrdinalIgnoreCase))
                        {
                            p.Kill(entireProcessTree: true);
                            p.WaitForExit(1500);
                        }
                    }
                    catch { }
                    finally { p.Dispose(); }
                }
            }
        }
        catch { }
    }

    private static int FindDistinctFreePort(int preferredStart, HashSet<int> reserved)
    {
        for (var port = preferredStart; port < preferredStart + 300; port++)
        {
            if (reserved.Contains(port)) continue;
            try
            {
                using var l = new TcpListener(IPAddress.Loopback, port);
                l.Start();
                l.Stop();
                reserved.Add(port);
                return port;
            }
            catch { }
        }
        using var fallback = new TcpListener(IPAddress.Loopback, 0);
        fallback.Start();
        var dynamicPort = ((IPEndPoint)fallback.LocalEndpoint).Port;
        fallback.Stop();
        reserved.Add(dynamicPort);
        return dynamicPort;
    }

    public void Dispose()
    {
        StopSyncInternal();
        _dispatcher.Dispose();
    }
}
