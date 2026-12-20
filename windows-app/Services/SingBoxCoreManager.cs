using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.Json;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

public sealed record LiveTrafficSample(
    long UploadBytesPerSec,
    long DownloadBytesPerSec,
    long ProxyDeltaTxBytes,
    long ProxyDeltaRxBytes
);

public sealed class SingBoxCoreManager : IDisposable
{
    private readonly string _coreDir;
    private readonly string _runtimeDir;
    private readonly WindowsSystemProxyManager _systemProxy;
    private readonly HttpClient _clashHttp;
    private readonly object _procLock = new();

    private Process? _process;
    private volatile bool _intentionalStop;
    private int _clashPort = 19090;
    private int _mixedPort = 10828;
    private string _clashSecret = string.Empty;
    private WindowsProxyMode _activeProxyMode = WindowsProxyMode.Tun;
    private long _lastObservedProxyUpload = -1;
    private long _lastObservedProxyDownload = -1;
    private volatile string? _lastCoreError;

    public event Action<string, LogLevel>? LogReceived;
    public event Action<string?>? CoreExited;

    public int MixedPort => _mixedPort;
    public WindowsProxyMode ActiveProxyMode => _activeProxyMode;

    public bool IsRunning
    {
        get
        {
            lock (_procLock)
            {
                try { return _process != null && !_process.HasExited; }
                catch { return false; }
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
        var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
        var wintunDll = Path.Combine(_coreDir, "wintun.dll");
        if (!File.Exists(singBoxExe))
        {
            missingMessage = $"فایل هسته sing-box.exe در مسیر {_coreDir} یافت نشد.";
            return false;
        }
        if (proxyMode == WindowsProxyMode.Tun && !File.Exists(wintunDll))
        {
            missingMessage = $"درایور wintun.dll یافت نشد. می‌توانید از حالت System Proxy استفاده کنید.";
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

        try
        {
            await Task.Run(KillStaleSingBoxProcesses);
            // Allow Windows Wintun adapter handle to release completely before recreating GloryTUN
            if (proxyMode == WindowsProxyMode.Tun)
            {
                await Task.Delay(250);
            }

            // Detect physical NIC IPv4 DNS & pre-resolve server hostname WHILE TUN/SystemProxy are DOWN
            var physicalDnsIp = await Task.Run(DetectPhysicalDnsServerIp);
            var resolvedServerIp = await PreResolveServerIpv4Async(node.Host);
            LogReceived?.Invoke(
                $"Bootstrap DNS={physicalDnsIp}, Server={(resolvedServerIp ?? node.Host)}:{node.Port}, Mode={proxyMode}",
                LogLevel.Info
            );

            _clashPort = FindFreeLoopbackPort(19090);
            _mixedPort = FindFreeLoopbackPort(10828);
            _clashSecret = Guid.NewGuid().ToString("N");
            _activeProxyMode = proxyMode;
            _lastObservedProxyUpload = -1;
            _lastObservedProxyDownload = -1;
            _lastCoreError = null;
            _intentionalStop = false;

            var configPath = Path.Combine(_runtimeDir, "active_config.json");
            var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");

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

            // Pre-flight config check — auto-fallback to built-in Iran suffixes if .srs rule-sets fail
            var (checkOk, checkErr) = await RunConfigCheckAsync(singBoxExe, configPath);
            if (!checkOk && bypassIran)
            {
                LogReceived?.Invoke($"Config check failed with rule-sets ({checkErr}); retrying with built-in Iran rules...", LogLevel.Warn);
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
                (checkOk, checkErr) = await RunConfigCheckAsync(singBoxExe, configPath);
            }

            if (!checkOk)
            {
                LogReceived?.Invoke($"Config validation failed: {checkErr}", LogLevel.Error);
                return (false, $"تنظیمات این سرور معتبر نیست: {checkErr}");
            }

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
            proc.OutputDataReceived += (_, e) =>
            {
                if (!string.IsNullOrWhiteSpace(e.Data))
                    LogReceived?.Invoke(e.Data.Trim(), LogLevel.Info);
            };
            proc.ErrorDataReceived += (_, e) =>
            {
                if (!string.IsNullOrWhiteSpace(e.Data))
                {
                    var line = e.Data.Trim();
                    var isErr = line.Contains("ERROR", StringComparison.OrdinalIgnoreCase) || line.Contains("FATAL", StringComparison.OrdinalIgnoreCase);
                    var isWarn = line.Contains("WARN", StringComparison.OrdinalIgnoreCase);
                    if (isErr || (isWarn && _lastCoreError == null))
                    {
                        _lastCoreError = line.Length > 220 ? line[^220..] : line;
                    }
                    var lvl = isErr
                        ? LogLevel.Error
                        : isWarn
                            ? LogLevel.Warn
                            : LogLevel.Info;
                    LogReceived?.Invoke(line, lvl);
                }
            };
            proc.Exited += (_, _) =>
            {
                if (_intentionalStop) return;
                _systemProxy.Disable();
                int exitCode = -1;
                try { exitCode = proc.ExitCode; } catch { }
                CoreExited?.Invoke(exitCode == 0 ? null : $"هسته VPN با کد {exitCode} متوقف شد.");
            };

            if (!proc.Start())
            {
                proc.Dispose();
                return (false, "اجرای هسته sing-box ناموفق بود.");
            }

            lock (_procLock)
            {
                _process = proc;
            }

            proc.BeginOutputReadLine();
            proc.BeginErrorReadLine();

            // Wait up to 5s for Clash API or Mixed inbound listener to confirm clean boot
            var ready = false;
            for (var i = 0; i < 20; i++)
            {
                if (!IsRunning)
                {
                    var errDetail = !string.IsNullOrWhiteSpace(_lastCoreError)
                        ? $"هسته VPN بسته شد: {_lastCoreError}"
                        : "هسته VPN بلافاصله بسته شد. بخش لاگ را بررسی کنید.";
                    return (false, errDetail);
                }
                if (await ProbeClashApiAsync() || await ProbeMixedPortAsync())
                {
                    ready = true;
                    break;
                }
                await Task.Delay(250);
            }

            if (!IsRunning)
            {
                return (false, _lastCoreError ?? "هسته VPN هنگام راه‌اندازی متوقف شد.");
            }

            if (proxyMode == WindowsProxyMode.SystemProxy)
            {
                if (!_systemProxy.Enable(_mixedPort, out var spErr))
                {
                    await StopAsync();
                    return (false, $"فعال‌سازی System Proxy ناموفق بود: {spErr}");
                }
                LogReceived?.Invoke($"System Proxy enabled on 127.0.0.1:{_mixedPort} -> {node.Remark} [{node.Protocol}] (BypassIran={bypassIran})", LogLevel.Success);
            }
            else
            {
                LogReceived?.Invoke($"TUN active (mixed=127.0.0.1:{_mixedPort}, ready={ready}) -> {node.Remark} [{node.Protocol}] (Split={splitMode}, BypassIran={bypassIran})", LogLevel.Success);
            }

            return (true, null);
        }
        catch (Exception ex)
        {
            await StopAsync();
            LogReceived?.Invoke($"Start error: {ex.Message}", LogLevel.Error);
            return (false, ex.Message);
        }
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

    private void StopSyncInternal()
    {
        _intentionalStop = true;
        _systemProxy.Disable();

        Process? toKill;
        lock (_procLock)
        {
            toKill = _process;
            _process = null;
        }

        if (toKill != null)
        {
            try
            {
                toKill.EnableRaisingEvents = false;
                if (!toKill.HasExited)
                {
                    toKill.Kill(entireProcessTree: true);
                    toKill.WaitForExit(2000);
                }
            }
            catch { }
            finally
            {
                try { toKill.Dispose(); } catch { }
            }
        }

        _lastObservedProxyUpload = -1;
        _lastObservedProxyDownload = -1;
    }

    /// <summary>
    /// Measures real end-to-end HTTP delay through the active proxy outbound (`127.0.0.1:{_mixedPort}`).
    /// Tests lightweight HTTP 204 first, then HTTPS 204, with automatic SOCKS5 fallback.
    /// </summary>
    public async Task<(int DelayMs, string? Error)> TestRealTunnelDelayAsync(CancellationToken ct = default)
    {
        if (!IsRunning) return (-1, "Core is not running");

        var proxyUrls = new[]
        {
            $"http://127.0.0.1:{_mixedPort}",
            $"socks5://127.0.0.1:{_mixedPort}"
        };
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
                            var detail = ex.InnerException?.Message ?? ex.Message;
                            lastError = detail;
                        }
                    }
                }
                if (attempt == 0)
                {
                    await Task.Delay(600, ct).ConfigureAwait(false);
                }
            }
        }
        catch (Exception ex)
        {
            lastError = ex.Message;
        }

        var coreErr = _lastCoreError;
        var combined = !string.IsNullOrWhiteSpace(coreErr)
            ? coreErr
            : lastError;
        if (!string.IsNullOrWhiteSpace(combined))
        {
            LogReceived?.Invoke($"Tunnel probe failed: {combined}", LogLevel.Warn);
        }
        return (-1, combined);
    }

    public async Task<LiveTrafficSample> SampleTrafficAsync()
    {
        if (!IsRunning) return new LiveTrafficSample(0, 0, 0, 0);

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

            long dTx = 0;
            long dRx = 0;
            if (_lastObservedProxyUpload >= 0 && totalUp >= _lastObservedProxyUpload)
                dTx = totalUp - _lastObservedProxyUpload;
            if (_lastObservedProxyDownload >= 0 && totalDown >= _lastObservedProxyDownload)
                dRx = totalDown - _lastObservedProxyDownload;

            _lastObservedProxyUpload = totalUp;
            _lastObservedProxyDownload = totalDown;

            return new LiveTrafficSample(dTx, dRx, dTx, dRx);
        }
        catch
        {
            return new LiveTrafficSample(0, 0, 0, 0);
        }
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
        if (IPAddress.TryParse(cleaned, out _)) return null; // Already an IP literal

        try
        {
            using var cts = new CancellationTokenSource(2500);
            var addrs = await Dns.GetHostAddressesAsync(cleaned, AddressFamily.InterNetwork, cts.Token).ConfigureAwait(false);
            foreach (var addr in addrs)
            {
                if (addr.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(addr))
                {
                    var str = addr.ToString();
                    // Reject known Iranian ISP DNS-poisoned censor sinkhole range (10.10.34.x)
                    if (str.StartsWith("10.10.34.", StringComparison.Ordinal)) continue;
                    return str;
                }
            }
        }
        catch { }

        return null;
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

    private static async Task<(bool Ok, string Error)> RunConfigCheckAsync(string singBoxExe, string configPath)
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

    private async Task<bool> ProbeMixedPortAsync()
    {
        try
        {
            using var cts = new CancellationTokenSource(300);
            using var tcp = new TcpClient();
            await tcp.ConnectAsync(IPAddress.Loopback, _mixedPort, cts.Token).ConfigureAwait(false);
            return true;
        }
        catch
        {
            return false;
        }
    }

    private void KillStaleSingBoxProcesses()
    {
        try
        {
            var expectedPath = Path.Combine(_coreDir, "sing-box.exe");
            foreach (var p in Process.GetProcessesByName("sing-box"))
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
