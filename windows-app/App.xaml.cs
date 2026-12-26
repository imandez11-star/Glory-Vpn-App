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

        var waitPrevious = e.Args.Any(a => string.Equals(a, "--wait-previous", StringComparison.OrdinalIgnoreCase));
        var maxWaitMs = waitPrevious ? 6500 : 900;
        var acquired = false;
        var sw = System.Diagnostics.Stopwatch.StartNew();

        while (true)
        {
            var candidate = new Mutex(true, "Global\\GloryVPN_Desktop_SingleInstance_v2", out var isNew);
            if (isNew)
            {
                _singleInstanceMutex = candidate;
                acquired = true;
                break;
            }

            try
            {
                if (candidate.WaitOne(0))
                {
                    _singleInstanceMutex = candidate;
                    acquired = true;
                    break;
                }
            }
            catch (AbandonedMutexException)
            {
                _singleInstanceMutex = candidate;
                acquired = true;
                break;
            }

            candidate.Dispose();
            if (sw.ElapsedMilliseconds >= maxWaitMs)
            {
                break;
            }

            Thread.Sleep(150);
        }

        if (!acquired)
        {
            ApplyTheme(isDark: true);
            Services.GloryDialogWindow.ShowInfo(
                message: "برنامه Glory VPN هم‌اکنون در حال اجرا است.\nلطفاً از آیکون نوار وظیفه (System Tray) پایین صفحه آن را باز کنید.",
                title: "Glory VPN در حال اجراست",
                isPersian: true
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

    public void ReleaseSingleInstanceMutex()
    {
        try
        {
            _singleInstanceMutex?.ReleaseMutex();
        }
        catch { }
        try
        {
            _singleInstanceMutex?.Dispose();
        }
        catch { }
        _singleInstanceMutex = null;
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
        ReleaseSingleInstanceMutex();
        base.OnExit(e);
    }

    public static void ApplyTheme(bool isDark)
    {
        var res = Current.Resources;
        if (isDark)
        {
            SetBrush(res, "BgBrush", "#060A14");
            SetBrush(res, "SidebarBrush", "#0A1020");
            SetBrush(res, "SurfaceBrush", "#0D1528");
            SetBrush(res, "CardBrush", "#111B33");
            SetBrush(res, "ElevatedBrush", "#172542");
            SetBrush(res, "BorderBrushTheme", "#22345A");
            SetBrush(res, "TextPrimaryBrush", "#F8FAFC");
            SetBrush(res, "TextSecondaryBrush", "#CBD5E1");
            SetBrush(res, "TextMutedBrush", "#8BA0C0");
            SetBrush(res, "CyanBrush", "#22D3EE");
            SetBrush(res, "CyanSoftBrush", "#2422D3EE");
            SetBrush(res, "AccentBrush", "#6366F1");
            SetBrush(res, "AccentHoverBrush", "#818CF8");
            SetBrush(res, "AccentSoftBrush", "#266366F1");
            SetBrush(res, "EmeraldBrush", "#10B981");
            SetBrush(res, "EmeraldSoftBrush", "#2210B981");
            SetBrush(res, "WarningBrush", "#F59E0B");
            SetBrush(res, "WarningSoftBrush", "#22F59E0B");
            SetBrush(res, "DangerBrush", "#F43F5E");
            SetBrush(res, "DangerSoftBrush", "#22F43F5E");
            SetBrush(res, "ScrollThumbBrush", "#334E7B");
            SetBrush(res, "ScrollThumbHoverBrush", "#22D3EE");
        }
        else
        {
            SetBrush(res, "BgBrush", "#F1F5F9");
            SetBrush(res, "SidebarBrush", "#FFFFFF");
            SetBrush(res, "SurfaceBrush", "#F8FAFC");
            SetBrush(res, "CardBrush", "#FFFFFF");
            SetBrush(res, "ElevatedBrush", "#E2E8F0");
            SetBrush(res, "BorderBrushTheme", "#CBD5E1");
            SetBrush(res, "TextPrimaryBrush", "#0F172A");
            SetBrush(res, "TextSecondaryBrush", "#334155");
            SetBrush(res, "TextMutedBrush", "#64748B");
            SetBrush(res, "CyanBrush", "#0891B2");
            SetBrush(res, "CyanSoftBrush", "#1A0891B2");
            SetBrush(res, "AccentBrush", "#4F46E5");
            SetBrush(res, "AccentHoverBrush", "#6366F1");
            SetBrush(res, "AccentSoftBrush", "#1A4F46E5");
            SetBrush(res, "EmeraldBrush", "#059669");
            SetBrush(res, "EmeraldSoftBrush", "#1A059669");
            SetBrush(res, "WarningBrush", "#D97706");
            SetBrush(res, "WarningSoftBrush", "#1AD97706");
            SetBrush(res, "DangerBrush", "#E11D48");
            SetBrush(res, "DangerSoftBrush", "#1AE11D48");
            SetBrush(res, "ScrollThumbBrush", "#94A3B8");
            SetBrush(res, "ScrollThumbHoverBrush", "#0891B2");
        }
    }

    private static void SetBrush(ResourceDictionary res, string key, string hex)
    {
        var color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(hex);
        res[key] = new SolidColorBrush(color);
    }
}
