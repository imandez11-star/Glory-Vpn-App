using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Zero-TUN, Zero-Admin, PID-aware local TCP proxy splitter for Windows System Proxy mode.
///
/// How it works:
/// - Windows System Proxy points to 127.0.0.1:{DispatchHttpPort} (and SOCKS5 apps can use 127.0.0.1:{DispatchSocksPort}).
/// - For every incoming loopback socket (127.0.0.1:clientPort -> 127.0.0.1:dispatchPort), we query the
///   native Windows iphlpapi.dll GetExtendedTcpTable(AF_INET, TCP_TABLE_OWNER_PID_ALL) to identify the
///   exact owning process (.exe) without requiring Administrator privileges or Wintun drivers.
/// - Matching Split Tunnel rules dynamically route each socket either to Xray's `proxy` inbound
///   (VPN + Domain Split Rules) or Xray's `direct` inbound (100% direct internet bypass).
/// - Rules can be hot-reloaded live with zero disconnect!
/// </summary>
public sealed class SmartProxyDispatcher : IDisposable
{
    private const int AF_INET = 2;
    private const int TCP_TABLE_OWNER_PID_ALL = 5;
    private const uint ERROR_INSUFFICIENT_BUFFER = 122;

    private static readonly uint LoopbackAddrNetworkOrder =
        BitConverter.ToUInt32(IPAddress.Loopback.GetAddressBytes(), 0);

    private static readonly Dictionary<string, string[]> ProcessFamilies = new(StringComparer.OrdinalIgnoreCase)
    {
        ["Discord.exe"] = ["Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe", "Update.exe"],
        ["steam.exe"] = ["steam.exe", "steamwebhelper.exe", "steamservice.exe"],
        ["chrome.exe"] = ["chrome.exe", "chrome_proxy.exe"],
        ["msedge.exe"] = ["msedge.exe", "msedgewebview2.exe", "msedge_proxy.exe"],
        ["firefox.exe"] = ["firefox.exe", "plugin-container.exe"],
        ["brave.exe"] = ["brave.exe", "brave_proxy.exe"],
        ["opera.exe"] = ["opera.exe", "opera_gx.exe"],
        ["opera_gx.exe"] = ["opera_gx.exe", "opera.exe"],
        ["vivaldi.exe"] = ["vivaldi.exe"],
        ["zen.exe"] = ["zen.exe"],
        ["arc.exe"] = ["Arc.exe"],
        ["chromium.exe"] = ["chromium.exe"],
        ["waterfox.exe"] = ["waterfox.exe"],
        ["librewolf.exe"] = ["librewolf.exe"],
        ["browser.exe"] = ["browser.exe"],
        ["Telegram.exe"] = ["Telegram.exe", "Updater.exe"],
        ["Code.exe"] = ["Code.exe"],
        ["Spotify.exe"] = ["Spotify.exe"]
    };

    private const uint PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;

    [StructLayout(LayoutKind.Sequential)]
    private struct MIB_TCPROW_OWNER_PID
    {
        public uint state;
        public uint localAddr;
        public uint localPort;
        public uint remoteAddr;
        public uint remotePort;
        public uint owningPid;
    }

    [DllImport("iphlpapi.dll", SetLastError = true)]
    private static extern uint GetExtendedTcpTable(
        IntPtr pTcpTable,
        ref int dwOutBufLen,
        bool sort,
        int ipVersion,
        int tblClass,
        uint reserved);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr OpenProcess(uint dwDesiredAccess, bool bInheritHandle, int dwProcessId);

    [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool QueryFullProcessImageName(
        IntPtr hProcess,
        uint dwFlags,
        System.Text.StringBuilder lpExeName,
        ref int lpdwSize);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool CloseHandle(IntPtr hObject);

    private readonly object _ruleLock = new();
    private readonly int _selfPid = Environment.ProcessId;
    private readonly ConcurrentDictionary<int, (string ExeName, long ExpiresTick)> _pidCache = new();
    private readonly ConcurrentDictionary<string, ActivityCounter> _activityMap = new(StringComparer.OrdinalIgnoreCase);

    private TcpListener? _httpListener;
    private TcpListener? _socksListener;
    private CancellationTokenSource? _cts;

    private int _xrayProxyHttpPort;
    private int _xrayDirectHttpPort;
    private int _xrayProxySocksPort;
    private int _xrayDirectSocksPort;

    private SplitTunnelMode _splitMode = SplitTunnelMode.Off;
    private HashSet<string> _selectedProcesses = new(StringComparer.OrdinalIgnoreCase);
    private long _lastUiNotifyTick;

    public int DispatchHttpPort { get; private set; }
    public int DispatchSocksPort { get; private set; }
    public bool IsRunning => _cts != null && !_cts.IsCancellationRequested;

    public event Action<string, LogLevel>? LogReceived;
    public event Action? ActivityChanged;

    private sealed class ActivityCounter
    {
        public string ProcessName { get; set; } = string.Empty;
        public bool IsDirect { get; set; }
        public int HitCount;
        public string LastSeen { get; set; } = string.Empty;
        public long LastUpdatedTicks;
    }

    public void Start(
        int dispatchHttpPort,
        int dispatchSocksPort,
        int xrayProxyHttpPort,
        int xrayDirectHttpPort,
        int xrayProxySocksPort,
        int xrayDirectSocksPort,
        SplitTunnelMode splitMode,
        IEnumerable<string> splitProcesses)
    {
        Stop();

        DispatchHttpPort = dispatchHttpPort;
        DispatchSocksPort = dispatchSocksPort;
        _xrayProxyHttpPort = xrayProxyHttpPort;
        _xrayDirectHttpPort = xrayDirectHttpPort;
        _xrayProxySocksPort = xrayProxySocksPort;
        _xrayDirectSocksPort = xrayDirectSocksPort;

        UpdateSplitRules(splitMode, splitProcesses);
        _activityMap.Clear();

        _cts = new CancellationTokenSource();
        var ct = _cts.Token;

        _httpListener = new TcpListener(IPAddress.Loopback, dispatchHttpPort);
        _httpListener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        _httpListener.Start(256);

        _socksListener = new TcpListener(IPAddress.Loopback, dispatchSocksPort);
        _socksListener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        _socksListener.Start(256);

        _ = Task.Run(() => AcceptLoopAsync(_httpListener, dispatchHttpPort, isSocks: false, ct), ct);
        _ = Task.Run(() => AcceptLoopAsync(_socksListener, dispatchSocksPort, isSocks: true, ct), ct);

        LogReceived?.Invoke(
            $"SmartProxyDispatcher started (HTTP 127.0.0.1:{dispatchHttpPort}, SOCKS5 127.0.0.1:{dispatchSocksPort}, SplitMode={splitMode}, Apps={_selectedProcesses.Count})",
            LogLevel.Info
        );
    }

    public void UpdateSplitRules(SplitTunnelMode mode, IEnumerable<string> processes)
    {
        var expanded = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var raw in processes ?? Array.Empty<string>())
        {
            var norm = NormalizeExeName(raw);
            if (string.IsNullOrEmpty(norm)) continue;
            expanded.Add(norm);
            if (ProcessFamilies.TryGetValue(norm, out var family))
            {
                foreach (var member in family) expanded.Add(member);
            }
        }

        lock (_ruleLock)
        {
            _splitMode = mode;
            _selectedProcesses = expanded;
        }
    }

    public List<SplitActivityEntry> GetRecentActivitySnapshot(int maxItems = 12)
    {
        return _activityMap.Values
            .OrderByDescending(v => v.LastUpdatedTicks)
            .Take(maxItems)
            .Select(v => new SplitActivityEntry
            {
                ProcessName = v.ProcessName,
                IsDirect = v.IsDirect,
                HitCount = Volatile.Read(ref v.HitCount),
                LastSeen = v.LastSeen
            })
            .ToList();
    }

    public void Stop()
    {
        try { _cts?.Cancel(); } catch { }
        try { _httpListener?.Stop(); } catch { }
        try { _socksListener?.Stop(); } catch { }
        try { _cts?.Dispose(); } catch { }

        _httpListener = null;
        _socksListener = null;
        _cts = null;
        _pidCache.Clear();
    }

    public void Dispose() => Stop();

    private async Task AcceptLoopAsync(TcpListener listener, int localListenPort, bool isSocks, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            TcpClient? client = null;
            try
            {
                client = await listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                client.NoDelay = true;
                var accepted = client;
                client = null;
                _ = Task.Run(() => HandleClientAsync(accepted, localListenPort, isSocks, ct), ct);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (ObjectDisposedException)
            {
                break;
            }
            catch
            {
                try { client?.Dispose(); } catch { }
                if (ct.IsCancellationRequested) break;
                await Task.Delay(30, ct).ConfigureAwait(false);
            }
        }
    }

    private async Task HandleClientAsync(TcpClient client, int localListenPort, bool isSocks, CancellationToken ct)
    {
        using var _ = client;
        try
        {
            var routeDirect = false;
            string? resolvedExe = null;

            SplitTunnelMode mode;
            HashSet<string> selected;
            lock (_ruleLock)
            {
                mode = _splitMode;
                selected = _selectedProcesses;
            }

            if (client.Client.RemoteEndPoint is IPEndPoint remoteEp)
            {
                var clientPort = remoteEp.Port;
                var pid = LookupLoopbackClientPid(clientPort, localListenPort);
                if (pid <= 0)
                {
                    await Task.Delay(5, ct).ConfigureAwait(false);
                    pid = LookupLoopbackClientPid(clientPort, localListenPort);
                }
                if (pid > 0)
                {
                    // GloryVPN.exe's own health probes MUST always test the VPN proxy outbound
                    if (pid == _selfPid)
                    {
                        routeDirect = false;
                    }
                    else
                    {
                        resolvedExe = ResolveProcessName(pid);
                        if (mode != SplitTunnelMode.Off && !string.IsNullOrEmpty(resolvedExe))
                        {
                            var isInList = selected.Contains(resolvedExe);
                            routeDirect = mode switch
                            {
                                SplitTunnelMode.BypassSelected => isInList,
                                SplitTunnelMode.ProxySelected => !isInList,
                                _ => false
                            };
                        }
                        if (!string.IsNullOrEmpty(resolvedExe))
                        {
                            RecordActivity(resolvedExe, routeDirect);
                        }
                    }
                }
                else if (mode == SplitTunnelMode.ProxySelected)
                {
                    // When user explicitly chose "Only Selected Apps via VPN", unknown PIDs bypass safely
                    routeDirect = true;
                }
            }

            var targetPort = isSocks
                ? (routeDirect ? _xrayDirectSocksPort : _xrayProxySocksPort)
                : (routeDirect ? _xrayDirectHttpPort : _xrayProxyHttpPort);

            using var upstream = new TcpClient { NoDelay = true };
            using var connectCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            connectCts.CancelAfter(TimeSpan.FromSeconds(5));
            await upstream.ConnectAsync(IPAddress.Loopback, targetPort, connectCts.Token).ConfigureAwait(false);

            using var clientStream = client.GetStream();
            using var upstreamStream = upstream.GetStream();

            var c2u = PumpAsync(clientStream, upstreamStream, ct);
            var u2c = PumpAsync(upstreamStream, clientStream, ct);
            await Task.WhenAny(c2u, u2c).ConfigureAwait(false);

            // Cleanly close both sockets when one direction finishes so no half-open handles linger
            try { client.Client.Shutdown(SocketShutdown.Both); } catch { }
            try { upstream.Client.Shutdown(SocketShutdown.Both); } catch { }
            await Task.WhenAll(c2u, u2c).ConfigureAwait(false);
        }
        catch
        {
            // Normal client reset / timeout / cancellation
        }
    }

    private static async Task PumpAsync(NetworkStream src, NetworkStream dst, CancellationToken ct)
    {
        try
        {
            await src.CopyToAsync(dst, 32768, ct).ConfigureAwait(false);
        }
        catch
        {
            // Connection closed by peer
        }
    }

    private void RecordActivity(string exeName, bool isDirect)
    {
        var key = $"{exeName}|{(isDirect ? "D" : "P")}";
        var nowStr = DateTime.Now.ToString("HH:mm:ss");
        var ticks = DateTime.UtcNow.Ticks;

        var counter = _activityMap.GetOrAdd(key, _ => new ActivityCounter
        {
            ProcessName = exeName,
            IsDirect = isDirect,
            LastSeen = nowStr,
            LastUpdatedTicks = ticks
        });
        Interlocked.Increment(ref counter.HitCount);
        counter.LastSeen = nowStr;
        counter.LastUpdatedTicks = ticks;

        // Trim unbounded growth if many distinct processes run over days
        if (_activityMap.Count > 64)
        {
            var oldest = _activityMap.OrderBy(kv => kv.Value.LastUpdatedTicks).Take(16).Select(kv => kv.Key).ToList();
            foreach (var k in oldest) _activityMap.TryRemove(k, out _);
        }

        var nowTick = Environment.TickCount64;
        var prevTick = Interlocked.Read(ref _lastUiNotifyTick);
        if (nowTick - prevTick >= 800 && Interlocked.CompareExchange(ref _lastUiNotifyTick, nowTick, prevTick) == prevTick)
        {
            ActivityChanged?.Invoke();
        }
    }

    private string? ResolveProcessName(int pid)
    {
        var now = Environment.TickCount64;
        if (_pidCache.TryGetValue(pid, out var cached) && now < cached.ExpiresTick)
        {
            return cached.ExeName;
        }

        string? exe = null;

        // Primary: QueryFullProcessImageName with PROCESS_QUERY_LIMITED_INFORMATION works reliably
        // even for Chrome/Edge/Brave AppContainer-sandboxed NetworkService child processes!
        IntPtr hProc = IntPtr.Zero;
        try
        {
            hProc = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid);
            if (hProc != IntPtr.Zero)
            {
                var sb = new System.Text.StringBuilder(520);
                var size = sb.Capacity;
                if (QueryFullProcessImageName(hProc, 0, sb, ref size) && size > 0)
                {
                    exe = NormalizeExeName(sb.ToString());
                }
            }
        }
        catch { }
        finally
        {
            if (hProc != IntPtr.Zero) CloseHandle(hProc);
        }

        if (string.IsNullOrEmpty(exe))
        {
            try
            {
                using var proc = Process.GetProcessById(pid);
                exe = NormalizeExeName(proc.ProcessName);
            }
            catch
            {
                // Process exited rapidly or access restricted
            }
        }

        if (!string.IsNullOrEmpty(exe))
        {
            _pidCache[pid] = (exe, now + 10_000);
            if (_pidCache.Count > 256)
            {
                foreach (var kv in _pidCache)
                {
                    if (now >= kv.Value.ExpiresTick) _pidCache.TryRemove(kv.Key, out _);
                }
            }
            return exe;
        }

        return null;
    }

    private static int LookupLoopbackClientPid(int clientPort, int serverListenPort)
    {
        var clientPortNet = ToNetworkOrderPort(clientPort);
        var serverPortNet = ToNetworkOrderPort(serverListenPort);

        int buffSize = 0;
        var ret = GetExtendedTcpTable(IntPtr.Zero, ref buffSize, false, AF_INET, TCP_TABLE_OWNER_PID_ALL, 0);
        if (ret != ERROR_INSUFFICIENT_BUFFER || buffSize <= 0)
            return -1;

        // Allocate with small headroom in case new sockets opened between sizing and fetch
        buffSize += 4096;
        IntPtr tcpTablePtr = Marshal.AllocHGlobal(buffSize);
        try
        {
            ret = GetExtendedTcpTable(tcpTablePtr, ref buffSize, false, AF_INET, TCP_TABLE_OWNER_PID_ALL, 0);
            if (ret == ERROR_INSUFFICIENT_BUFFER && buffSize > 0)
            {
                Marshal.FreeHGlobal(tcpTablePtr);
                buffSize += 4096;
                tcpTablePtr = Marshal.AllocHGlobal(buffSize);
                ret = GetExtendedTcpTable(tcpTablePtr, ref buffSize, false, AF_INET, TCP_TABLE_OWNER_PID_ALL, 0);
            }

            if (ret != 0) return -1;

            int rowCount = Marshal.ReadInt32(tcpTablePtr);
            IntPtr rowPtr = IntPtr.Add(tcpTablePtr, 4);
            int rowSize = Marshal.SizeOf<MIB_TCPROW_OWNER_PID>();

            for (int i = 0; i < rowCount; i++)
            {
                var row = Marshal.PtrToStructure<MIB_TCPROW_OWNER_PID>(rowPtr);
                if (row.localAddr == LoopbackAddrNetworkOrder &&
                    row.remoteAddr == LoopbackAddrNetworkOrder &&
                    (row.localPort & 0xFFFF) == clientPortNet &&
                    (row.remotePort & 0xFFFF) == serverPortNet)
                {
                    return (int)row.owningPid;
                }
                rowPtr = IntPtr.Add(rowPtr, rowSize);
            }
        }
        finally
        {
            Marshal.FreeHGlobal(tcpTablePtr);
        }

        return -1;
    }

    private static uint ToNetworkOrderPort(int hostPort)
    {
        return (uint)(((hostPort & 0xFF) << 8) | ((hostPort >> 8) & 0xFF));
    }

    public static string NormalizeExeName(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return string.Empty;
        var trimmed = Path.GetFileName(raw.Trim().Trim('"'));
        if (string.IsNullOrWhiteSpace(trimmed)) return string.Empty;
        return trimmed.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ? trimmed : trimmed + ".exe";
    }
}
