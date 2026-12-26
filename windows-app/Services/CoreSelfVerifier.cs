using System.Diagnostics;
using System.IO;
using System.Text;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Headless self-verifier invoked during CI (`GloryVPN.exe --verify-core-configs [reportPath]`)
/// to prove that:
///  1. Every generated Xray-core v26 protocol config passes `xray.exe run -test`.
///  2. Every generated sing-box v1.11+ Isolated TUN config (Off, ProxySelected-Discord, BypassSelected)
///     passes `sing-box.exe check -c` before packaging!
/// </summary>
public static class CoreSelfVerifier
{
    private static readonly Encoding Utf8NoBom = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false);

    public static int Run(string? reportPath = null)
    {
        var sb = new StringBuilder();
        var coreDir = Path.Combine(AppContext.BaseDirectory, "core");
        var xrayExe = Path.Combine(coreDir, "xray.exe");
        var singBoxExe = Path.Combine(coreDir, "sing-box.exe");

        sb.AppendLine($"[GloryCoreVerify] CoreDir={coreDir}");
        if (!File.Exists(xrayExe))
        {
            sb.AppendLine("[FAIL] xray.exe missing");
            WriteReport(reportPath, sb.ToString());
            return 1;
        }
        if (!File.Exists(singBoxExe))
        {
            sb.AppendLine("[FAIL] sing-box.exe missing");
            WriteReport(reportPath, sb.ToString());
            return 1;
        }

        var tempDir = Path.Combine(Path.GetTempPath(), "glory_core_verify_" + Guid.NewGuid().ToString("N")[..8]);
        Directory.CreateDirectory(tempDir);

        var failures = 0;
        try
        {
            var vmessJson = "{\"v\":\"2\",\"ps\":\"VMessTest\",\"add\":\"vmess.example.com\",\"port\":\"443\",\"id\":\"11111111-2222-3333-4444-555555555555\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"ws\",\"type\":\"none\",\"host\":\"vmess.example.com\",\"path\":\"/ws\",\"tls\":\"tls\",\"sni\":\"vmess.example.com\"}";
            var vmessB64 = Convert.ToBase64String(Encoding.UTF8.GetBytes(vmessJson));

            var testCases = new (string Name, string Uri)[]
            {
                ("VLESS-WS-TLS", "vless://11111111-2222-3333-4444-555555555555@fi.example.com:443?encryption=none&security=tls&sni=fi.example.com&fp=chrome&type=ws&host=fi.example.com&path=%2Fws%3Fed%3D2048#Finland"),
                ("VLESS-XHTTP-TLS", "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?encryption=none&security=tls&sni=de.example.com&fp=chrome&type=xhttp&host=de.example.com&path=%2Fxhttp&mode=auto#Germany"),
                ("VLESS-XHTTP-EXTRA", "vless://11111111-2222-3333-4444-555555555555@de2.example.com:443?encryption=none&security=tls&sni=de.example.com&fp=chrome&type=xhttp&host=de.example.com&path=%2Fxhttp&mode=packet-up&extra=%7B%22xPaddingBytes%22%3A%22100-1000%22%7D#GermanyExtra"),
                ("VLESS-REALITY-VISION", "vless://11111111-2222-3333-4444-555555555555@198.51.100.10:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.cloudflare.com&fp=chrome&pbk=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY&sid=0123456789abcdef&spx=%2F&type=tcp#Reality"),
                ("VLESS-GRPC-TLS", "vless://11111111-2222-3333-4444-555555555555@grpc.example.com:443?encryption=none&security=tls&sni=grpc.example.com&fp=chrome&type=grpc&serviceName=tun&mode=gun#gRPC"),
                ("VLESS-HTTPUPGRADE-TLS", "vless://11111111-2222-3333-4444-555555555555@hu.example.com:443?encryption=none&security=tls&sni=hu.example.com&type=httpupgrade&host=hu.example.com&path=%2Fhu#HttpUpgrade"),
                ("VMESS-WS-TLS", $"vmess://{vmessB64}"),
                ("TROJAN-TLS", "trojan://SuperSecretPass123@tr.example.com:443?security=tls&sni=tr.example.com&type=tcp#Trojan"),
                ("SHADOWSOCKS", "ss://YWVzLTI1Ni1nY206U3VwZXJTZWNyZXRQYXNz@198.51.100.20:8388#Shadowsocks")
            };

            var sampleDirectDomains = new[] { "digikala.com", "bankmellat.ir", "198.51.100.0/24" };
            var sampleProxyDomains = new[] { "openai.com", "chatgpt.com", "youtube.com" };
            ServerNode? sampleNode = null;

            foreach (var (name, uri) in testCases)
            {
                var node = ProxyLinkParser.ParseSingleNode(uri);
                if (node == null)
                {
                    sb.AppendLine($"[FAIL] {name}: ProxyLinkParser returned null");
                    failures++;
                    continue;
                }
                sampleNode ??= node;

                var cfgJson = XrayConfigBuilder.BuildJson(
                    node: node,
                    coreDir: coreDir,
                    bypassIran: true,
                    socksPort: 10818,
                    httpPort: 10819,
                    apiPort: 10830,
                    physicalDnsIp: "223.5.5.5",
                    resolvedServerIp: "198.51.100.10",
                    useGeoAssets: true,
                    directSocksPort: 10828,
                    directHttpPort: 10829,
                    directDomains: sampleDirectDomains,
                    proxyDomains: sampleProxyDomains,
                    adBlockEnabled: true
                );
                var cfgPath = Path.Combine(tempDir, $"{name}.json");
                File.WriteAllText(cfgPath, cfgJson, Utf8NoBom);

                var (ok, outText) = RunProcess(xrayExe, $"run -test -c \"{cfgPath}\"", coreDir);
                if (ok)
                {
                    sb.AppendLine($"[PASS] Xray {name} (TCP+UDP + Split Rules)");
                }
                else
                {
                    sb.AppendLine($"[FAIL] Xray {name}: {outText}");
                    failures++;
                }
            }

            // Validate sing-box Isolated TUN configs for all 3 Split Tunnel modes
            if (sampleNode != null)
            {
                var tunCases = new (string Name, SplitTunnelMode Mode, string[] Apps)[]
                {
                    ("TUN-Full-Off", SplitTunnelMode.Off, Array.Empty<string>()),
                    ("TUN-ProxySelected-Discord-Chrome", SplitTunnelMode.ProxySelected, new[] { "Discord.exe", "chrome.exe", "Telegram.exe" }),
                    ("TUN-BypassSelected", SplitTunnelMode.BypassSelected, new[] { "msedge.exe", "steam.exe" })
                };

                foreach (var (name, mode, apps) in tunCases)
                {
                    var tunJson = SingBoxTunConfigBuilder.BuildJson(
                        node: sampleNode,
                        xrayProxySocksPort: 10818,
                        physicalDnsIp: "223.5.5.5",
                        resolvedServerIp: "198.51.100.10",
                        bypassIran: true,
                        splitMode: mode,
                        splitProcesses: apps,
                        directDomains: sampleDirectDomains,
                        proxyDomains: sampleProxyDomains,
                        adBlockEnabled: true
                    );
                    var tunPath = Path.Combine(tempDir, $"{name}.json");
                    File.WriteAllText(tunPath, tunJson, Utf8NoBom);

                    var (ok, outText) = RunProcess(singBoxExe, $"check -c \"{tunPath}\"", coreDir);
                    if (ok)
                    {
                        sb.AppendLine($"[PASS] sing-box {name}");
                    }
                    else
                    {
                        sb.AppendLine($"[FAIL] sing-box {name}: {outText}");
                        failures++;
                    }
                }
            }
        }
        catch (Exception ex)
        {
            sb.AppendLine($"[FAIL] Unexpected exception: {ex}");
            failures++;
        }
        finally
        {
            try { Directory.Delete(tempDir, recursive: true); } catch { }
        }

        sb.AppendLine(failures == 0
            ? "[GloryCoreVerify] ALL XRAY v26 & SING-BOX TUN CONFIGS PASSED!"
            : $"[GloryCoreVerify] FAILED ({failures} error(s))");

        WriteReport(reportPath, sb.ToString());
        return failures == 0 ? 0 : 1;
    }

    private static (bool Ok, string Output) RunProcess(string exePath, string args, string coreDir)
    {
        var psi = new ProcessStartInfo
        {
            FileName = exePath,
            Arguments = args,
            WorkingDirectory = coreDir,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        psi.Environment["XRAY_LOCATION_ASSET"] = coreDir;

        using var p = Process.Start(psi);
        if (p == null) return (false, "Failed to start process");
        var stdout = p.StandardOutput.ReadToEnd();
        var stderr = p.StandardError.ReadToEnd();
        p.WaitForExit(15000);
        var combined = (stderr + "\n" + stdout).Trim();
        return (p.ExitCode == 0, combined);
    }

    private static void WriteReport(string? reportPath, string content)
    {
        try { Console.WriteLine(content); } catch { }
        if (!string.IsNullOrWhiteSpace(reportPath))
        {
            try
            {
                var dir = Path.GetDirectoryName(Path.GetFullPath(reportPath));
                if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                File.WriteAllText(reportPath, content, Utf8NoBom);
            }
            catch { }
        }
    }
}
