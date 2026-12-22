using System.Threading;
using System.Windows;
using System.Windows.Media;

namespace GloryVpn.Windows;

public partial class App : System.Windows.Application
{
    private Mutex? _singleInstanceMutex;

    protected override void OnStartup(StartupEventArgs e)
    {
        var verifyIdx = Array.FindIndex(e.Args, a => string.Equals(a, "--verify-core-configs", StringComparison.OrdinalIgnoreCase));
        if (verifyIdx >= 0)
        {
            var reportPath = verifyIdx + 1 < e.Args.Length ? e.Args[verifyIdx + 1] : null;
            var code = Services.CoreSelfVerifier.Run(reportPath);
            Environment.Exit(code);
            return;
        }

        base.OnStartup(e);

        _singleInstanceMutex = new Mutex(true, "Global\\GloryVPN_Desktop_SingleInstance_v2", out var isNew);
        if (!isNew)
        {
            System.Windows.MessageBox.Show(
                "Glory VPN is already running in the system tray.",
                "Glory VPN",
                MessageBoxButton.OK,
                MessageBoxImage.Information
            );
            Shutdown();
            return;
        }

        DispatcherUnhandledException += (_, args) =>
        {
            LogCrash("Dispatcher", args.Exception);
            args.Handled = true;
        };

        AppDomain.CurrentDomain.UnhandledException += (_, args) =>
        {
            LogCrash("AppDomain", args.ExceptionObject as Exception);
        };

        TaskScheduler.UnobservedTaskException += (_, args) =>
        {
            LogCrash("TaskScheduler", args.Exception);
            args.SetObserved();
        };

        var startMinimized = e.Args.Any(a => string.Equals(a, "--minimized", StringComparison.OrdinalIgnoreCase));
        var mainWindow = new MainWindow(startMinimized);
        MainWindow = mainWindow;
        if (!startMinimized)
        {
            mainWindow.Show();
        }
    }

    private static void LogCrash(string source, Exception? ex)
    {
        if (ex == null) return;
        try
        {
            var isPortable = System.IO.File.Exists(System.IO.Path.Combine(AppContext.BaseDirectory, "portable.flag"));
            var dir = isPortable
                ? System.IO.Path.Combine(AppContext.BaseDirectory, "data")
                : System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "GloryVPN");
            System.IO.Directory.CreateDirectory(dir);
            var logPath = System.IO.Path.Combine(dir, "crash.log");
            var line = $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] [{source}] {ex}{Environment.NewLine}{Environment.NewLine}";
            System.IO.File.AppendAllText(logPath, line);
        }
        catch { }
    }

    protected override void OnExit(ExitEventArgs e)
    {
        try
        {
            _singleInstanceMutex?.ReleaseMutex();
            _singleInstanceMutex?.Dispose();
        }
        catch { }
        base.OnExit(e);
    }

    public static void ApplyTheme(bool isDark)
    {
        var res = Current.Resources;
        if (isDark)
        {
            SetBrush(res, "BgBrush", "#090D1A");
            SetBrush(res, "SurfaceBrush", "#0F172A");
            SetBrush(res, "CardBrush", "#141E36");
            SetBrush(res, "ElevatedBrush", "#1E2944");
            SetBrush(res, "BorderBrushTheme", "#263554");
            SetBrush(res, "TextPrimaryBrush", "#F8FAFC");
            SetBrush(res, "TextSecondaryBrush", "#CBD5E1");
            SetBrush(res, "TextMutedBrush", "#94A3B8");
            SetBrush(res, "AccentBrush", "#6366F1");
            SetBrush(res, "AccentHoverBrush", "#818CF8");
            SetBrush(res, "AccentSoftBrush", "#266366F1");
            SetBrush(res, "EmeraldBrush", "#10B981");
            SetBrush(res, "EmeraldSoftBrush", "#2410B981");
            SetBrush(res, "DangerBrush", "#EF4444");
            SetBrush(res, "DangerSoftBrush", "#24EF4444");
        }
        else
        {
            SetBrush(res, "BgBrush", "#F1F5F9");
            SetBrush(res, "SurfaceBrush", "#FFFFFF");
            SetBrush(res, "CardBrush", "#FFFFFF");
            SetBrush(res, "ElevatedBrush", "#E2E8F0");
            SetBrush(res, "BorderBrushTheme", "#CBD5E1");
            SetBrush(res, "TextPrimaryBrush", "#0F172A");
            SetBrush(res, "TextSecondaryBrush", "#334155");
            SetBrush(res, "TextMutedBrush", "#64748B");
            SetBrush(res, "AccentBrush", "#4F46E5");
            SetBrush(res, "AccentHoverBrush", "#6366F1");
            SetBrush(res, "AccentSoftBrush", "#1A4F46E5");
            SetBrush(res, "EmeraldBrush", "#059669");
            SetBrush(res, "EmeraldSoftBrush", "#1A059669");
            SetBrush(res, "DangerBrush", "#DC2626");
            SetBrush(res, "DangerSoftBrush", "#1ADC2626");
        }
    }

    private static void SetBrush(ResourceDictionary res, string key, string hex)
    {
        var color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(hex);
        res[key] = new SolidColorBrush(color);
    }
}
