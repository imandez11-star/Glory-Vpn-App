using System.Diagnostics;
using System.IO;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Discovers popular installed Windows desktop applications and currently running user processes
/// for Pro Split Tunneling (including Discord, Telegram, browsers, Steam, Spotify, games).
/// </summary>
public static class WindowsAppScanner
{
    private static readonly (string Name, string Process, string Category)[] CuratedApps =
    [
        ("Discord (Voice + Go Live)", "Discord.exe", "Voice & Chat"),
        ("Discord PTB", "DiscordPTB.exe", "Voice & Chat"),
        ("Discord Canary", "DiscordCanary.exe", "Voice & Chat"),
        ("Telegram Desktop", "Telegram.exe", "Voice & Chat"),
        ("WhatsApp Desktop", "WhatsApp.exe", "Voice & Chat"),
        ("Google Chrome", "chrome.exe", "Browser"),
        ("Microsoft Edge", "msedge.exe", "Browser"),
        ("Mozilla Firefox", "firefox.exe", "Browser"),
        ("Brave Browser", "brave.exe", "Browser"),
        ("Opera", "opera.exe", "Browser"),
        ("Steam", "steam.exe", "Gaming"),
        ("Epic Games Launcher", "EpicGamesLauncher.exe", "Gaming"),
        ("Battle.net", "Battle.net.exe", "Gaming"),
        ("Riot Client", "RiotClientServices.exe", "Gaming"),
        ("Spotify", "Spotify.exe", "Media"),
        ("OBS Studio", "obs64.exe", "Streaming"),
        ("VS Code", "Code.exe", "Developer")
    ];

    private static readonly HashSet<string> SystemNoiseProcesses = new(StringComparer.OrdinalIgnoreCase)
    {
        "svchost.exe", "csrss.exe", "wininit.exe", "winlogon.exe", "services.exe",
        "lsass.exe", "smss.exe", "dwm.exe", "explorer.exe", "conhost.exe",
        "SearchHost.exe", "StartMenuExperienceHost.exe", "ShellExperienceHost.exe",
        "TextInputHost.exe", "RuntimeBroker.exe", "sihost.exe", "taskhostw.exe",
        "ctfmon.exe", "fontdrvhost.exe", "System.exe", "Idle.exe", "Registry.exe",
        "GloryVPN.exe", "sing-box.exe", "SecurityHealthSystray.exe", "MsMpEng.exe"
    };

    public static List<AppSplitItem> ScanApps(IEnumerable<string> selectedProcesses)
    {
        var selectedSet = new HashSet<string>(selectedProcesses, StringComparer.OrdinalIgnoreCase);
        var byProc = new Dictionary<string, AppSplitItem>(StringComparer.OrdinalIgnoreCase);

        // 1. Add curated popular apps first so Discord/Telegram/Chrome/Steam are always 1 click away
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

        // 2. Discover currently running user processes
        try
        {
            foreach (var p in Process.GetProcesses())
            {
                try
                {
                    if (p.SessionId == 0) continue; // Skip Windows kernel/service session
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
                        // Skip internal Windows system32 background helpers unless user-facing
                        if (path.StartsWith(@"C:\Windows\System32", StringComparison.OrdinalIgnoreCase) &&
                            string.IsNullOrWhiteSpace(p.MainWindowTitle))
                            continue;

                        byProc[exeName] = new AppSplitItem
                        {
                            DisplayName = string.IsNullOrWhiteSpace(p.MainWindowTitle) ? p.ProcessName : p.ProcessName,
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

        // 3. Ensure any custom previously-selected .exe stays visible at the top
        foreach (var custom in selectedSet)
        {
            var normalized = custom.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ? custom : custom + ".exe";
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
            .ThenByDescending(a => a.ProcessName.Equals("Discord.exe", StringComparison.OrdinalIgnoreCase))
            .ThenByDescending(a => a.IsRunning)
            .ThenBy(a => a.DisplayName, StringComparer.OrdinalIgnoreCase)
            .ToList();
    }
}
