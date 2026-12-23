using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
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
/// Pure Xray-core v26 + SmartProxyDispatcher Windows System Proxy engine (Zero TUN / Zero Wintun / Zero UAC).
///
/// Pipeline:
///   Windows Apps / System Proxy (127.0.0.1:DispatchHttpPort / DispatchSocksPort)
///     -> SmartProxyDispatcher (identifies client .exe via Windows iphlpapi.dll GetExtendedTcpTable)
///        -> Bypassed App  -> Xray `direct-http` / `direct-socks` -> `freedom` (Direct Internet)
///        -> Proxied App   -> Xray `proxy-http`  / `proxy-socks`  -> Domain/IP/Iran Split Rules -> VPN or Direct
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
    private volatile bool _intentionalStop;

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

    public event Action<string, LogLevel>? LogReceived;
    public event Action<string?>? CoreExited;
    public event Action? SplitActivityChanged;

    public int ActiveHttpProxyPort => _dispatchHttpPort;
    public int ActiveSocksProxyPort => _dispatchSocksPort;
    public string ActiveEngineLabel => "Xray v26 • System Proxy";
    public string CoreDirectory => _coreDir;

    public bool IsRunning
    {
        get
        {
            lock (_procLock)
            {
                return IsProcessAlive(_xrayProcess) && _dispatcher.IsRunning;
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
    /// Hot-reloads per-application Split Tunneling rules on the live SmartProxyDispatcher
    /// without restarting Xray or dropping existing VPN sessions.
    /// </summary>
    public void UpdateSplitAppsLive(SplitTunnelMode splitMode, IEnumerable<string> splitProcesses)
    {
        _dispatcher.UpdateSplitRules(splitMode, splitProcesses);
    }

    public void UpdateSystemProxyBypassDomainsLive(IEnumerable<string>? directDomains)
    {
        _systemProxy.UpdateBypassDomains(directDomains);
    }

    public List<SplitActivityEntry> GetRecentSplitActivity(int maxItems = 12) =>
        _dispatcher.GetRecentActivitySnapshot(maxItems);

    public async Task<(bool Ok, string? Error)> StartAsync(
        ServerNode node,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses,
        IEnumerable<string>? directDomains = null,
        IEnumerable<string>? proxyDomains = null)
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
        var directList = directDomains?.ToList() ?? new List<string>();
        var proxyList = proxyDomains?.ToList() ?? new List<string>();
        var procList = splitProcesses?.ToList() ?? new List<string>();

        try
        {
            await Task.Run(KillStaleCoreProcesses);

            var physicalDnsIp = await Task.Run(DetectPhysicalDnsServerIp);
            var resolvedServerIp = await PreResolveServerIpv4Async(node.Host);
            LogReceived?.Invoke(
                $"Xray v26 System Proxy starting -> Server={(resolvedServerIp ?? node.Host)}:{node.Port}, DNS={physicalDnsIp}, Split={splitMode} ({procList.Count} apps, {directList.Count} direct / {proxyList.Count} proxy domains)",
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
                proxyDomains: proxyList
            );
            if (!xrayOk)
            {
                await StopAsync();
                return (false, xrayErr ?? "اجرای هسته Xray-core ناموفق بود.");
            }

            // Start zero-admin PID-aware SmartProxyDispatcher in front of Xray's proxy/direct inbounds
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

            // Point Windows System Proxy at SmartProxyDispatcher HTTP port + mirror custom direct domains
            if (!_systemProxy.Enable(_dispatchHttpPort, out var spErr, directList))
            {
                await StopAsync();
                return (false, $"فعال‌سازی پروکسی سیستم ویندوز ناموفق بود: {spErr}");
            }

            LogReceived?.Invoke(
                $"Connected via Xray v26 System Proxy (HTTP=127.0.0.1:{_dispatchHttpPort}, SOCKS5=127.0.0.1:{_dispatchSocksPort}) -> {node.Remark} [{node.Protocol}]",
                LogLevel.Success
            );
            return (true, null);
        }
        catch (Exception ex)
        {
            await StopAsync();
            LogReceived?.Invoke($"Start error: {ex.Message}", LogLevel.Error);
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
        List<string> proxyDomains)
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
            proxyDomains: proxyDomains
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
                proxyDomains: proxyDomains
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
        bool isActive;
        lock (_procLock)
        {
            isActive = ReferenceEquals(exitedProc, _xrayProcess);
        }
        if (!isActive) return;

        StopSyncInternal();
        int exitCode = -1;
        try { exitCode = exitedProc.ExitCode; } catch { }
        CoreExited?.Invoke(exitCode == 0 ? null : $"هسته Xray-core با کد {exitCode} متوقف شد.");
    }

    public Task StopAsync() => Task.Run(StopSyncInternal);

    public void StopImmediateForExit() => StopSyncInternal();

    private void StopSyncInternal()
    {
        _intentionalStop = true;
        _systemProxy.Disable();
        _dispatcher.Stop();

        Process? xrayToKill;
        lock (_procLock)
        {
            xrayToKill = _xrayProcess;
            _xrayProcess = null;
        }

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
        return await ProbeProxyEndpointsAsync(_dispatchHttpPort, _dispatchSocksPort, ct).ConfigureAwait(false);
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
            foreach (var p in Process.GetProcessesByName("xray"))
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
