using System.Diagnostics;
using System.IO;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Discovers popular installed Windows desktop applications and currently running user processes
/// for System Proxy Split Tunneling (browsers, Telegram, Discord, Steam, Spotify, IDEs, etc.).
/// </summary>
public static class WindowsAppScanner
{
    private static readonly (string Name, string Process, string Category)[] CuratedApps =
    [
        ("Google Chrome", "chrome.exe", "Browser"),
        ("Microsoft Edge", "msedge.exe", "Browser"),
        ("Mozilla Firefox", "firefox.exe", "Browser"),
        ("Brave Browser", "brave.exe", "Browser"),
        ("Opera", "opera.exe", "Browser"),
        ("Telegram Desktop", "Telegram.exe", "Messaging"),
        ("Discord", "Discord.exe", "Messaging"),
        ("Discord PTB", "DiscordPTB.exe", "Messaging"),
        ("Discord Canary", "DiscordCanary.exe", "Messaging"),
        ("WhatsApp Desktop", "WhatsApp.exe", "Messaging"),
        ("Steam", "steam.exe", "Gaming"),
        ("Epic Games Launcher", "EpicGamesLauncher.exe", "Gaming"),
        ("Battle.net", "Battle.net.exe", "Gaming"),
        ("Riot Client", "RiotClientServices.exe", "Gaming"),
        ("Spotify", "Spotify.exe", "Media"),
        ("OBS Studio", "obs64.exe", "Streaming"),
        ("VS Code", "Code.exe", "Developer"),
        ("Download Manager (IDM)", "IDMan.exe", "Utility")
    ];

    private static readonly HashSet<string> SystemNoiseProcesses = new(StringComparer.OrdinalIgnoreCase)
    {
        "svchost.exe", "csrss.exe", "wininit.exe", "winlogon.exe", "services.exe",
        "lsass.exe", "smss.exe", "dwm.exe", "explorer.exe", "conhost.exe",
        "SearchHost.exe", "StartMenuExperienceHost.exe", "ShellExperienceHost.exe",
        "TextInputHost.exe", "RuntimeBroker.exe", "sihost.exe", "taskhostw.exe",
        "ctfmon.exe", "fontdrvhost.exe", "System.exe", "Idle.exe", "Registry.exe",
        "GloryVPN.exe", "xray.exe", "sing-box.exe", "SecurityHealthSystray.exe", "MsMpEng.exe"
    };

    public static List<AppSplitItem> ScanApps(IEnumerable<string> selectedProcesses)
    {
        var selectedSet = new HashSet<string>(selectedProcesses, StringComparer.OrdinalIgnoreCase);
        var byProc = new Dictionary<string, AppSplitItem>(StringComparer.OrdinalIgnoreCase);

        foreach (var (name, proc, cat) in CuratedApps)
        {
            byProc[proc] = new AppSplitItem
            {
                DisplayName = name,
                ProcessName = proc,
                Category = cat,
                IsRunning = false,
                IsSelected = selectedSet.Contains(proc)
            };
        }

        try
        {
            foreach (var p in Process.GetProcesses())
            {
                try
                {
                    if (p.SessionId == 0) continue;
                    var exeName = p.ProcessName + ".exe";
                    if (SystemNoiseProcesses.Contains(exeName)) continue;

                    string path = string.Empty;
                    try { path = p.MainModule?.FileName ?? string.Empty; } catch { }

                    if (byProc.TryGetValue(exeName, out var existing))
                    {
                        existing.IsRunning = true;
                        if (string.IsNullOrEmpty(existing.ExecutablePath)) existing.ExecutablePath = path;
                    }
                    else if (!string.IsNullOrWhiteSpace(p.MainWindowTitle) || !string.IsNullOrEmpty(path))
                    {
                        if (path.StartsWith(@"C:\Windows\System32", StringComparison.OrdinalIgnoreCase) &&
                            string.IsNullOrWhiteSpace(p.MainWindowTitle))
                            continue;

                        byProc[exeName] = new AppSplitItem
                        {
                            DisplayName = p.ProcessName,
                            ProcessName = exeName,
                            ExecutablePath = path,
                            Category = "Running",
                            IsRunning = true,
                            IsSelected = selectedSet.Contains(exeName)
                        };
                    }
                }
                catch { }
                finally { p.Dispose(); }
            }
        }
        catch { }

        foreach (var custom in selectedSet)
        {
            var normalized = SmartProxyDispatcher.NormalizeExeName(custom);
            if (string.IsNullOrEmpty(normalized)) continue;
            if (!byProc.ContainsKey(normalized))
            {
                byProc[normalized] = new AppSplitItem
                {
                    DisplayName = Path.GetFileNameWithoutExtension(normalized),
                    ProcessName = normalized,
                    Category = "Custom",
                    IsRunning = false,
                    IsSelected = true
                };
            }
        }

        return byProc.Values
            .OrderByDescending(a => a.IsSelected)
            .ThenByDescending(a => a.IsRunning)
            .ThenBy(a => a.DisplayName, StringComparer.OrdinalIgnoreCase)
            .ToList();
    }
}
