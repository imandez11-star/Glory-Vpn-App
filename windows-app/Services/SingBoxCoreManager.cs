using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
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
    private readonly HttpClient _clashHttp;
    private Process? _process;
    private int _clashPort = 19090;
    private string _clashSecret = string.Empty;
    private long _lastObservedProxyUpload = -1;
    private long _lastObservedProxyDownload = -1;

    public event Action<string, LogLevel>? LogReceived;
    public event Action<string?>? CoreExited;

    public bool IsRunning => _process != null && !_process.HasExited;

    public SingBoxCoreManager(string dataDir)
    {
        _coreDir = Path.Combine(AppContext.BaseDirectory, "core");
        _runtimeDir = Path.Combine(dataDir, "runtime");
        Directory.CreateDirectory(_runtimeDir);

        _clashHttp = new HttpClient(new HttpClientHandler { UseProxy = false })
        {
            Timeout = TimeSpan.FromSeconds(2)
        };
    }

    public string CoreDirectory => _coreDir;

    public bool IsCoreBinaryAvailable(out string missingMessage)
    {
        var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
        var wintunDll = Path.Combine(_coreDir, "wintun.dll");
        if (!File.Exists(singBoxExe))
        {
            missingMessage = $"فایل هسته sing-box.exe در مسیر {_coreDir} یافت نشد.";
            return false;
        }
        if (!File.Exists(wintunDll))
        {
            missingMessage = $"درایور wintun.dll در مسیر {_coreDir} یافت نشد.";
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
        bool discordVoiceBoost)
    {
        Stop();

        if (!IsCoreBinaryAvailable(out var missing))
        {
            LogReceived?.Invoke(missing, LogLevel.Error);
            return (false, missing);
        }

        try
        {
            // Kill any stale sing-box left from a previous crash so Wintun adapter frees cleanly
            KillStaleSingBoxProcesses();

            _clashPort = 19090 + Random.Shared.Next(0, 400);
            _clashSecret = Guid.NewGuid().ToString("N");
            _lastObservedProxyUpload = -1;
            _lastObservedProxyDownload = -1;

            var configJson = SingBoxConfigBuilder.BuildJson(
                node: node,
                coreDir: _coreDir,
                bypassIran: bypassIran,
                splitMode: splitMode,
                selectedProcesses: splitProcesses,
                discordVoiceBoost: discordVoiceBoost,
                clashApiPort: _clashPort,
                clashApiSecret: _clashSecret
            );

            var configPath = Path.Combine(_runtimeDir, "active_config.json");
            await File.WriteAllTextAsync(configPath, configJson);

            var singBoxExe = Path.Combine(_coreDir, "sing-box.exe");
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
                    var lvl = line.Contains("ERROR", StringComparison.OrdinalIgnoreCase) || line.Contains("FATAL", StringComparison.OrdinalIgnoreCase)
                        ? LogLevel.Error
                        : line.Contains("WARN", StringComparison.OrdinalIgnoreCase)
                            ? LogLevel.Warn
                            : LogLevel.Info;
                    LogReceived?.Invoke(line, lvl);
                }
            };
            proc.Exited += (_, _) =>
            {
                var exitCode = -1;
                try { exitCode = proc.ExitCode; } catch { }
                CoreExited?.Invoke(exitCode == 0 ? null : $"هسته VPN با کد {exitCode} متوقف شد.");
            };

            if (!proc.Start())
            {
                return (false, "اجرای هسته sing-box ناموفق بود.");
            }

            proc.BeginOutputReadLine();
            proc.BeginErrorReadLine();
            _process = proc;

            // Wait up to 4 seconds for Clash API to confirm sing-box TUN booted cleanly
            for (var i = 0; i < 16; i++)
            {
                if (proc.HasExited)
                {
                    return (false, "هسته VPN بلافاصله بسته شد. بخش لاگ را بررسی کنید.");
                }
                if (await ProbeClashApiAsync())
                {
                    LogReceived?.Invoke($"TUN active -> {node.Remark} [{node.Protocol}] (Split={splitMode}, BypassIran={bypassIran})", LogLevel.Success);
                    return (true, null);
                }
                await Task.Delay(250);
            }

            if (proc.HasExited)
            {
                return (false, "هسته VPN هنگام راه‌اندازی متوقف شد.");
            }

            LogReceived?.Invoke($"TUN active -> {node.Remark} [{node.Protocol}]", LogLevel.Success);
            return (true, null);
        }
        catch (Exception ex)
        {
            Stop();
            LogReceived?.Invoke($"Start error: {ex.Message}", LogLevel.Error);
            return (false, ex.Message);
        }
    }

    public void Stop()
    {
        try
        {
            if (_process != null)
            {
                if (!_process.HasExited)
                {
                    _process.Kill(entireProcessTree: true);
                    _process.WaitForExit(2000);
                }
                _process.Dispose();
                _process = null;
            }
        }
        catch
        {
            _process = null;
        }
        _lastObservedProxyUpload = -1;
        _lastObservedProxyDownload = -1;
    }

    /// <summary>
    /// Reads exact cumulative upload/download bytes from sing-box Clash API (`/connections`).
    /// Measures total tunnel traffic accurately with zero dependency on Windows interface indices.
    /// </summary>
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
        Stop();
        _clashHttp.Dispose();
    }
}
