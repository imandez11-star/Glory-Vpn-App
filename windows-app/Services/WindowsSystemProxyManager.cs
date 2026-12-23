using System.IO;
using System.Net;
using System.Runtime.InteropServices;
using Microsoft.Win32;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Manages Windows System Proxy (WinINet / Internet Settings Registry) safely with
/// immediate WinINet refresh, dynamic custom bypass domain mirroring, and crash-recovery
/// cleanup so users are NEVER left with a broken loopback proxy after disconnect or crash.
/// </summary>
public sealed class WindowsSystemProxyManager
{
    private const string InternetSettingsKey = @"Software\Microsoft\Windows\CurrentVersion\Internet Settings";
    private const string DefaultProxyOverride =
        "localhost;127.*;10.*;172.16.*;172.17.*;172.18.*;172.19.*;172.20.*;172.21.*;172.22.*;172.23.*;172.24.*;172.25.*;172.26.*;172.27.*;172.28.*;172.29.*;172.30.*;172.31.*;192.168.*;*.local;<local>";

    private const int INTERNET_OPTION_SETTINGS_CHANGED = 39;
    private const int INTERNET_OPTION_REFRESH = 37;

    private readonly string _flagFilePath;
    private readonly object _sync = new();
    private bool _enabledByUs;
    private string? _appliedServer;

    [DllImport("wininet.dll", SetLastError = true)]
    private static extern bool InternetSetOption(
        IntPtr hInternet,
        int dwOption,
        IntPtr lpBuffer,
        int dwBufferLength);

    public WindowsSystemProxyManager(string runtimeDir)
    {
        Directory.CreateDirectory(runtimeDir);
        _flagFilePath = Path.Combine(runtimeDir, "glory_sysproxy_active.flag");
    }

    public bool IsEnabledByUs
    {
        get
        {
            lock (_sync)
            {
                return _enabledByUs;
            }
        }
    }

    public void CleanupStaleProxyOnStartup()
    {
        lock (_sync)
        {
            try
            {
                if (!File.Exists(_flagFilePath)) return;
                var recordedServer = File.ReadAllText(_flagFilePath).Trim();
                using var key = Registry.CurrentUser.OpenSubKey(InternetSettingsKey, writable: true);
                if (key != null)
                {
                    var currentServer = key.GetValue("ProxyServer") as string ?? string.Empty;
                    if (string.IsNullOrWhiteSpace(recordedServer) ||
                        string.Equals(currentServer.Trim(), recordedServer, StringComparison.OrdinalIgnoreCase) ||
                        currentServer.StartsWith("127.0.0.1:", StringComparison.OrdinalIgnoreCase))
                    {
                        key.SetValue("ProxyEnable", 0, RegistryValueKind.DWord);
                        RefreshWinInet();
                    }
                }
                File.Delete(_flagFilePath);
            }
            catch { }
        }
    }

    public bool Enable(int proxyPort, out string? error, IEnumerable<string>? extraBypassDomains = null)
    {
        lock (_sync)
        {
            try
            {
                var proxyServer = $"127.0.0.1:{proxyPort}";
                var overrideStr = BuildProxyOverrideString(extraBypassDomains);
                using var key = Registry.CurrentUser.OpenSubKey(InternetSettingsKey, writable: true);
                if (key == null)
                {
                    error = "دسترسی به تنظیمات پروکسی ویندوز ممکن نشد.";
                    return false;
                }

                key.SetValue("ProxyEnable", 1, RegistryValueKind.DWord);
                key.SetValue("ProxyServer", proxyServer, RegistryValueKind.String);
                key.SetValue("ProxyOverride", overrideStr, RegistryValueKind.String);
                RefreshWinInet();

                _enabledByUs = true;
                _appliedServer = proxyServer;
                try { File.WriteAllText(_flagFilePath, proxyServer); } catch { }

                error = null;
                return true;
            }
            catch (Exception ex)
            {
                error = ex.Message;
                return false;
            }
        }
    }

    public void UpdateBypassDomains(IEnumerable<string>? extraBypassDomains)
    {
        lock (_sync)
        {
            if (!_enabledByUs) return;
            try
            {
                using var key = Registry.CurrentUser.OpenSubKey(InternetSettingsKey, writable: true);
                if (key == null) return;
                key.SetValue("ProxyOverride", BuildProxyOverrideString(extraBypassDomains), RegistryValueKind.String);
                RefreshWinInet();
            }
            catch { }
        }
    }

    public void Disable()
    {
        lock (_sync)
        {
            try
            {
                var shouldClear = _enabledByUs || File.Exists(_flagFilePath);
                if (!shouldClear) return;

                var expected = _appliedServer;
                if (string.IsNullOrWhiteSpace(expected) && File.Exists(_flagFilePath))
                {
                    try { expected = File.ReadAllText(_flagFilePath).Trim(); } catch { }
                }

                using var key = Registry.CurrentUser.OpenSubKey(InternetSettingsKey, writable: true);
                if (key != null)
                {
                    var current = key.GetValue("ProxyServer") as string ?? string.Empty;
                    if (string.IsNullOrWhiteSpace(expected) ||
                        string.Equals(current.Trim(), expected, StringComparison.OrdinalIgnoreCase) ||
                        current.StartsWith("127.0.0.1:", StringComparison.OrdinalIgnoreCase))
                    {
                        key.SetValue("ProxyEnable", 0, RegistryValueKind.DWord);
                        RefreshWinInet();
                    }
                }
            }
            catch { }
            finally
            {
                _enabledByUs = false;
                _appliedServer = null;
                try
                {
                    if (File.Exists(_flagFilePath)) File.Delete(_flagFilePath);
                }
                catch { }
            }
        }
    }

    private static string BuildProxyOverrideString(IEnumerable<string>? extraBypassDomains)
    {
        var entries = new List<string>();
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        if (extraBypassDomains != null)
        {
            foreach (var raw in extraBypassDomains)
            {
                var clean = CleanBypassHost(raw);
                if (string.IsNullOrEmpty(clean)) continue;
                // Skip CIDR ranges for WinINet ProxyOverride (Xray handles CIDRs natively!)
                if (clean.Contains('/')) continue;
                if (IPAddress.TryParse(clean, out _))
                {
                    if (seen.Add(clean)) entries.Add(clean);
                }
                else
                {
                    var bare = clean.TrimStart('*', '.');
                    if (string.IsNullOrEmpty(bare)) continue;
                    if (seen.Add(bare)) entries.Add(bare);
                    var wild = "*." + bare;
                    if (seen.Add(wild)) entries.Add(wild);
                }
            }
        }

        if (entries.Count == 0) return DefaultProxyOverride;
        return string.Join(";", entries) + ";" + DefaultProxyOverride;
    }

    private static string CleanBypassHost(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return string.Empty;
        var s = raw.Trim().ToLowerInvariant();
        if (s.StartsWith("http://")) s = s["http://".Length..];
        else if (s.StartsWith("https://")) s = s["https://".Length..];
        if (s.StartsWith("domain:")) s = s["domain:".Length..];
        else if (s.StartsWith("full:")) s = s["full:".Length..];
        var slash = s.IndexOf('/');
        if (slash > 0 && !IPAddress.TryParse(s[..slash], out _)) s = s[..slash];
        var colon = s.IndexOf(':');
        if (colon > 0) s = s[..colon];
        return s.Trim();
    }

    private static void RefreshWinInet()
    {
        try
        {
            InternetSetOption(IntPtr.Zero, INTERNET_OPTION_SETTINGS_CHANGED, IntPtr.Zero, 0);
            InternetSetOption(IntPtr.Zero, INTERNET_OPTION_REFRESH, IntPtr.Zero, 0);
        }
        catch { }
    }
}
