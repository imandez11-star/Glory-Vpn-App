using System.IO;
using System.Text.Json;
using GloryVpn.Windows.Models;
using Microsoft.Win32;

namespace GloryVpn.Windows.Services;

public sealed class GloryStateStore
{
    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = true,
        PropertyNameCaseInsensitive = true
    };

    private readonly string _dataDir;
    private readonly string _statePath;
    private readonly object _lock = new();

    public GloryStateStore()
    {
        // Support portable mode if a `portable.flag` file sits next to GloryVPN.exe
        var exeDir = AppContext.BaseDirectory;
        if (File.Exists(Path.Combine(exeDir, "portable.flag")))
        {
            _dataDir = Path.Combine(exeDir, "data");
        }
        else
        {
            _dataDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                "GloryVPN"
            );
        }
        Directory.CreateDirectory(_dataDir);
        _statePath = Path.Combine(_dataDir, "state.json");
    }

    public string DataDirectory => _dataDir;

    public PersistedState Load()
    {
        lock (_lock)
        {
            try
            {
                if (File.Exists(_statePath))
                {
                    var json = File.ReadAllText(_statePath);
                    var loaded = JsonSerializer.Deserialize<PersistedState>(json, JsonOpts);
                    if (loaded != null)
                    {
                        if (string.IsNullOrWhiteSpace(loaded.DeviceId))
                        {
                            loaded.DeviceId = "win-" + Guid.NewGuid().ToString("N")[..12];
                        }
                        return loaded;
                    }
                }
            }
            catch
            {
                // Fall back to clean state on corrupted file
            }

            return new PersistedState
            {
                DeviceId = "win-" + Guid.NewGuid().ToString("N")[..12]
            };
        }
    }

    public void Save(PersistedState state)
    {
        lock (_lock)
        {
            try
            {
                Directory.CreateDirectory(_dataDir);
                var tmp = _statePath + ".tmp";
                var json = JsonSerializer.Serialize(state, JsonOpts);
                File.WriteAllText(tmp, json);
                File.Move(tmp, _statePath, overwrite: true);
            }
            catch
            {
                // Ignore transient disk contention
            }
        }
    }

    public static void SetLaunchOnStartup(bool enabled)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(
                @"SOFTWARE\Microsoft\Windows\CurrentVersion\Run",
                writable: true
            );
            if (key == null) return;

            if (enabled)
            {
                var exePath = Environment.ProcessPath;
                if (!string.IsNullOrWhiteSpace(exePath))
                {
                    key.SetValue("GloryVPN", $"\"{exePath}\" --minimized");
                }
            }
            else
            {
                key.DeleteValue("GloryVPN", throwOnMissingValue: false);
            }
        }
        catch
        {
            // Non-fatal if registry policy restricts startup entries
        }
    }
}
