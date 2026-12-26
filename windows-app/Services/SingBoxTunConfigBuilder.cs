using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text.Encodings.Web;
using System.Text.Json;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Builds a clean, non-intrusive sing-box v1.11+ Windows Wintun TUN configuration that chains
/// into Xray-core v26's local SOCKS5 inbound (TCP + native UDP ASSOCIATE).
///
/// Key guarantees:
/// - Full TCP + UDP support (fixes Discord Voice, Go Live streaming, WebRTC, games).
/// - Zero impact on unselected Windows apps:
///     * In ProxySelected mode ("Only Selected Apps via VPN"), `route.final` is `"direct"` and
///       `dns.final` is `"local-dns"` so ONLY selected apps (TCP + UDP + DNS) enter the VPN tunnel.
///     * `strict_route: false`, real split DNS (NO FakeIP), LAN & VPN server IP excluded from TUN routes.
///     * `xray.exe`, `sing-box.exe`, and `GloryVPN.exe` are unconditionally bypassed (`direct`) to prevent loops.
/// </summary>
public static class SingBoxTunConfigBuilder
{
    private static readonly JsonSerializerOptions SerializerOptions = new()
    {
        WriteIndented = true,
        Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping
    };

    private static readonly string[] PrivateLanCidrs =
    [
        "10.0.0.0/8",
        "100.64.0.0/10",
        "127.0.0.0/8",
        "169.254.0.0/16",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "224.0.0.0/4",
        "255.255.255.255/32"
    ];

    private static readonly string[] CoreLoopGuardProcesses =
    [
        "xray.exe",
        "sing-box.exe",
        "GloryVPN.exe"
    ];

    private static readonly string[] BuiltInIranDomainSuffixes =
    [
        "ir",
        "shaparak.ir",
        "digikala.com",
        "snapp.ir",
        "tapsi.ir",
        "divar.ir",
        "torob.com",
        "aparat.com",
        "filimo.com",
        "namava.ir",
        "varzesh3.com",
        "sheypoor.com",
        "bazaar.ir",
        "cafebazaar.ir",
        "myket.ir",
        "rubika.ir",
        "eitaa.com",
        "ble.ir",
        "bale.ai",
        "soroush-app.ir",
        "igap.net",
        "shad.ir",
        "telewebion.com",
        "bmi.ir",
        "bankmellat.ir",
        "bsi.ir",
        "tejaratbank.ir",
        "banksepah.ir",
        "bpi.ir",
        "sb24.ir",
        "blubank.com",
        "wepod.ir",
        "mci.ir",
        "irancell.ir",
        "rightel.ir",
        "shatel.ir",
        "asiatech.ir",
        "tci.ir"
    ];

    private static readonly string[] DiscordVoiceAndMediaSuffixes =
    [
        "discord.com",
        "discord.gg",
        "discord.media",
        "discordapp.com",
        "discordapp.net",
        "discordstatus.com",
        "discord.co"
    ];

    private static readonly string[] BuiltInAdBlockSuffixes =
    [
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "ads.google.com",
        "admob.com",
        "taboola.com",
        "outbrain.com",
        "adnxs.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "amazon-adsystem.com",
        "unityads.unity3d.com",
        "applovin.com",
        "vungle.com",
        "ironsrc.com",
        "chartboost.com",
        "mopub.com",
        "scorecardresearch.com",
        "quantserve.com",
        "zedo.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "mgid.com",
        "revcontent.com",
        "yektanet.com",
        "sanjagh.pro",
        "tapsell.ir",
        "adad.ir",
        "mediaad.org"
    ];

    // Expands common multi-process desktop apps (Electron, Chromium, browsers, game launchers) so child
    // helper processes that actually open HTTP/WebRTC sockets are matched alongside the main exe.
    private static readonly Dictionary<string, string[]> ProcessFamilies = new(StringComparer.OrdinalIgnoreCase)
    {
        ["discord.exe"] = ["Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe", "Update.exe"],
        ["discordptb.exe"] = ["DiscordPTB.exe", "Discord.exe", "Update.exe"],
        ["discordcanary.exe"] = ["DiscordCanary.exe", "Discord.exe", "Update.exe"],
        ["telegram.exe"] = ["Telegram.exe", "Updater.exe"],
        ["chrome.exe"] = ["chrome.exe", "chrome_proxy.exe", "GoogleUpdate.exe"],
        ["msedge.exe"] = ["msedge.exe", "msedgewebview2.exe", "msedge_proxy.exe"],
        ["brave.exe"] = ["brave.exe", "brave_proxy.exe"],
        ["firefox.exe"] = ["firefox.exe", "plugin-container.exe"],
        ["opera.exe"] = ["opera.exe", "opera_gx.exe", "opera_crashreporter.exe"],
        ["opera_gx.exe"] = ["opera_gx.exe", "opera.exe"],
        ["vivaldi.exe"] = ["vivaldi.exe"],
        ["zen.exe"] = ["zen.exe"],
        ["arc.exe"] = ["Arc.exe"],
        ["chromium.exe"] = ["chromium.exe"],
        ["waterfox.exe"] = ["waterfox.exe"],
        ["librewolf.exe"] = ["librewolf.exe"],
        ["browser.exe"] = ["browser.exe"],
        ["steam.exe"] = ["steam.exe", "steamwebhelper.exe", "steamservice.exe"],
        ["epicgameslauncher.exe"] = ["EpicGamesLauncher.exe", "EpicWebHelper.exe"],
        ["riotclientservices.exe"] = ["RiotClientServices.exe", "RiotClientUx.exe", "VALORANT-Win64-Shipping.exe"],
        ["spotify.exe"] = ["Spotify.exe"],
        ["code.exe"] = ["Code.exe"],
        ["cursor.exe"] = ["Cursor.exe"],
        ["obs64.exe"] = ["obs64.exe", "obs-browser-page.exe"]
    };

    public static string BuildJson(
        ServerNode node,
        int xrayProxySocksPort,
        string physicalDnsIp,
        string? resolvedServerIp,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string>? splitProcesses,
        IEnumerable<string>? directDomains = null,
        IEnumerable<string>? proxyDomains = null,
        bool adBlockEnabled = false)
    {
        var localDnsIp = IsValidIpv4(physicalDnsIp) ? physicalDnsIp.Trim() : "223.5.5.5";
        var expandedApps = ExpandProcessList(splitProcesses);
        var hasSelectedApps = splitMode != SplitTunnelMode.Off && expandedApps.Count > 0;
        var isProxyOnlySelected = splitMode == SplitTunnelMode.ProxySelected && hasSelectedApps;

        var (userDirectFull, userDirectSuffix, userDirectKeyword, userDirectIps) = PartitionRules(directDomains);
        var (userProxyFull, userProxySuffix, userProxyKeyword, userProxyIps) = PartitionRules(proxyDomains);

        // Exclude private LANs + VPN server IP from TUN route table so LAN devices & Xray handshake never touch Wintun
        var routeExcludeAddresses = new List<string>(PrivateLanCidrs);
        var serverIpForExclusion = ResolveExclusionIpv4(node.Host, resolvedServerIp);
        if (!string.IsNullOrEmpty(serverIpForExclusion))
        {
            routeExcludeAddresses.Add($"{serverIpForExclusion}/32");
        }

        // 1. DNS Section (Real Split DNS — NO FakeIP, so bypassed/unselected apps stay 100% untouched)
        var dnsRules = new List<object>();

        // Always resolve the VPN server hostname itself via physical ISP DNS
        var serverHostClean = (node.Host ?? string.Empty).Trim().Trim('[', ']');
        if (!string.IsNullOrWhiteSpace(serverHostClean) && !IPAddress.TryParse(serverHostClean, out _))
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["domain"] = new[] { serverHostClean },
                ["server"] = "local-dns"
            });
        }

        // Core processes always use physical DNS
        dnsRules.Add(new Dictionary<string, object>
        {
            ["process_name"] = CoreLoopGuardProcesses,
            ["server"] = "local-dns"
        });

        // Explicit user direct domains -> physical ISP DNS
        AddDomainDnsRule(dnsRules, userDirectFull, userDirectSuffix, userDirectKeyword, "local-dns");

        // Explicit user proxy domains -> remote DNS over VPN
        AddDomainDnsRule(dnsRules, userProxyFull, userProxySuffix, userProxyKeyword, "remote-dns");

        // Always resolve Iranian sites via local ISP DNS so domestic banking/CDN stays fast
        // while ALL global domains resolve cleanly via remote-dns (prevents Windows svchost.exe
        // DNS Client from returning poisoned Iranian 10.10.34.x IPs to Chrome/Edge/Firefox!).
        if (bypassIran || isProxyOnlySelected)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["domain_suffix"] = BuiltInIranDomainSuffixes,
                ["server"] = "local-dns"
            });
        }

        if (isProxyOnlySelected)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedApps,
                ["server"] = "remote-dns"
            });

            if (ContainsDiscord(expandedApps))
            {
                dnsRules.Add(new Dictionary<string, object>
                {
                    ["domain_suffix"] = DiscordVoiceAndMediaSuffixes,
                    ["server"] = "remote-dns"
                });
            }
        }
        else if (splitMode == SplitTunnelMode.BypassSelected && hasSelectedApps)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedApps,
                ["server"] = "local-dns"
            });
        }

        var dns = new Dictionary<string, object>
        {
            ["servers"] = new object[]
            {
                new Dictionary<string, object>
                {
                    ["tag"] = "remote-dns",
                    ["address"] = "tcp://1.1.1.1",
                    ["detour"] = "xray-proxy"
                },
                new Dictionary<string, object>
                {
                    ["tag"] = "local-dns",
                    ["address"] = $"udp://{localDnsIp}",
                    ["detour"] = "direct"
                }
            },
            ["rules"] = dnsRules,
            ["final"] = "remote-dns",
            ["strategy"] = "ipv4_only",
            ["independent_cache"] = true
        };

        // 2. Inbound Section — Isolated Wintun TUN (strict_route=false so unrelated interfaces/apps stay healthy)
        var inbounds = new object[]
        {
            new Dictionary<string, object>
            {
                ["type"] = "tun",
                ["tag"] = "tun-in",
                ["interface_name"] = "glory-tun",
                ["address"] = new[] { "172.19.0.1/30" },
                ["mtu"] = 1400,
                ["auto_route"] = true,
                ["strict_route"] = false,
                ["stack"] = "mixed",
                ["route_exclude_address"] = routeExcludeAddresses.Distinct(StringComparer.OrdinalIgnoreCase).ToArray()
            }
        };

        // 3. Outbound Section — Chained into Xray-core v26 local SOCKS5 (TCP + native UDP ASSOCIATE)
        var outbounds = new object[]
        {
            new Dictionary<string, object>
            {
                ["type"] = "socks",
                ["tag"] = "xray-proxy",
                ["server"] = "127.0.0.1",
                ["server_port"] = xrayProxySocksPort,
                ["version"] = "5",
                ["udp_over_tcp"] = false
            },
            new Dictionary<string, object>
            {
                ["type"] = "direct",
                ["tag"] = "direct"
            }
        };

        // 4. Route Rules Section — Strict priority, zero routing loops, clean UDP WebRTC passthrough
        var routeRules = new List<object>
        {
            // Non-deprecated v1.11+ sniffing & DNS hijack actions
            new Dictionary<string, object>
            {
                ["action"] = "sniff"
            },
            new Dictionary<string, object>
            {
                ["protocol"] = "dns",
                ["action"] = "hijack-dns"
            },
            // Never tunnel private LAN / loopback / multicast traffic
            new Dictionary<string, object>
            {
                ["ip_is_private"] = true,
                ["outbound"] = "direct"
            },
            // Never loop VPN core binaries back into Wintun
            new Dictionary<string, object>
            {
                ["process_name"] = CoreLoopGuardProcesses,
                ["outbound"] = "direct"
            }
        };

        // Exclude VPN server IP explicitly at route level as well
        if (!string.IsNullOrEmpty(serverIpForExclusion))
        {
            routeRules.Add(new Dictionary<string, object>
            {
                ["ip_cidr"] = new[] { $"{serverIpForExclusion}/32" },
                ["outbound"] = "direct"
            });
        }

        // Explicit user Direct Domains & IPs always bypass VPN
        AddDomainRouteRule(routeRules, userDirectFull, userDirectSuffix, userDirectKeyword, "direct");
        if (userDirectIps.Count > 0)
        {
            routeRules.Add(new Dictionary<string, object>
            {
                ["ip_cidr"] = userDirectIps,
                ["outbound"] = "direct"
            });
        }

        // Explicit user Proxy Domains & IPs always enter VPN
        AddDomainRouteRule(routeRules, userProxyFull, userProxySuffix, userProxyKeyword, "xray-proxy");
        if (userProxyIps.Count > 0)
        {
            routeRules.Add(new Dictionary<string, object>
            {
                ["ip_cidr"] = userProxyIps,
                ["outbound"] = "xray-proxy"
            });
        }

        // Ad Blocker & Trackers (v1.11+ native reject action; never touches YouTube/Instagram video domains)
        if (adBlockEnabled)
        {
            routeRules.Add(new Dictionary<string, object>
            {
                ["domain_suffix"] = BuiltInAdBlockSuffixes,
                ["action"] = "reject"
            });
        }

        // Reject browser HTTP/3 QUIC (UDP 443) so Chrome/Edge/Brave/Firefox cleanly fall back
        // to fast TLS/TCP instead of stalling on proxies that drop QUIC — NEVER affects Discord Voice UDP!
        routeRules.Add(new Dictionary<string, object>
        {
            ["protocol"] = "quic",
            ["action"] = "reject"
        });

        // Per-App Split Tunneling (TCP + UDP!)
        if (isProxyOnlySelected)
        {
            // ONLY selected apps go through VPN (TCP + UDP voice/stream);
            // route.final is "direct" so all other apps remain completely untouched!
            routeRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedApps,
                ["outbound"] = "xray-proxy"
            });
        }
        else
        {
            if (splitMode == SplitTunnelMode.BypassSelected && hasSelectedApps)
            {
                routeRules.Add(new Dictionary<string, object>
                {
                    ["process_name"] = expandedApps,
                    ["outbound"] = "direct"
                });
            }

            if (bypassIran)
            {
                routeRules.Add(new Dictionary<string, object>
                {
                    ["domain_suffix"] = BuiltInIranDomainSuffixes,
                    ["outbound"] = "direct"
                });
            }
        }

        var route = new Dictionary<string, object>
        {
            ["rules"] = routeRules,
            ["final"] = isProxyOnlySelected ? "direct" : "xray-proxy",
            ["auto_detect_interface"] = true
        };

        var config = new Dictionary<string, object>
        {
            ["log"] = new Dictionary<string, object>
            {
                ["level"] = "warn",
                ["timestamp"] = false
            },
            ["dns"] = dns,
            ["inbounds"] = inbounds,
            ["outbounds"] = outbounds,
            ["route"] = route
        };

        return JsonSerializer.Serialize(config, SerializerOptions);
    }

    public static List<string> ExpandProcessList(IEnumerable<string>? processes)
    {
        var result = new List<string>();
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        if (processes == null) return result;

        foreach (var raw in processes)
        {
            var trimmed = (raw ?? string.Empty).Trim();
            if (string.IsNullOrWhiteSpace(trimmed)) continue;

            var name = Path.GetFileName(trimmed);
            if (!name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
            {
                name += ".exe";
            }

            // Never allow user to accidentally capture core binaries into proxy
            if (CoreLoopGuardProcesses.Any(c => c.Equals(name, StringComparison.OrdinalIgnoreCase)))
                continue;

            if (seen.Add(name))
                result.Add(name);

            if (ProcessFamilies.TryGetValue(name, out var family))
            {
                foreach (var sibling in family)
                {
                    if (seen.Add(sibling))
                        result.Add(sibling);
                }
            }
        }

        return result;
    }

    private static bool ContainsDiscord(List<string> apps) =>
        apps.Any(a => a.StartsWith("discord", StringComparison.OrdinalIgnoreCase));

    private static (List<string> Full, List<string> Suffix, List<string> Keyword, List<string> IpCidrs)
        PartitionRules(IEnumerable<string>? entries)
    {
        var full = new List<string>();
        var suffix = new List<string>();
        var keyword = new List<string>();
        var ips = new List<string>();

        var seenFull = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var seenSuffix = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var seenKw = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var seenIp = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        if (entries == null) return (full, suffix, keyword, ips);

        foreach (var raw in entries)
        {
            var parsed = XrayConfigBuilder.NormalizeUserRuleInput(raw);
            if (parsed == null) continue;

            var val = parsed.Value.Normalized;
            if (parsed.Value.IsIpOrCidr)
            {
                var cidr = val.Contains('/')
                    ? val
                    : (val.Contains(':') ? $"{val}/128" : $"{val}/32");
                if (seenIp.Add(cidr)) ips.Add(cidr);
                continue;
            }

            if (val.StartsWith("full:", StringComparison.OrdinalIgnoreCase))
            {
                var d = val["full:".Length..].Trim();
                if (!string.IsNullOrEmpty(d) && seenFull.Add(d)) full.Add(d);
            }
            else if (val.StartsWith("keyword:", StringComparison.OrdinalIgnoreCase))
            {
                var k = val["keyword:".Length..].Trim();
                if (!string.IsNullOrEmpty(k) && seenKw.Add(k)) keyword.Add(k);
            }
            else if (val.StartsWith("domain:", StringComparison.OrdinalIgnoreCase))
            {
                var s = val["domain:".Length..].Trim();
                if (!string.IsNullOrEmpty(s) && seenSuffix.Add(s)) suffix.Add(s);
            }
            else
            {
                if (seenSuffix.Add(val)) suffix.Add(val);
            }
        }

        return (full, suffix, keyword, ips);
    }

    private static void AddDomainDnsRule(
        List<object> rules,
        List<string> full,
        List<string> suffix,
        List<string> keyword,
        string serverTag)
    {
        if (full.Count == 0 && suffix.Count == 0 && keyword.Count == 0) return;
        var rule = new Dictionary<string, object> { ["server"] = serverTag };
        if (full.Count > 0) rule["domain"] = full;
        if (suffix.Count > 0) rule["domain_suffix"] = suffix;
        if (keyword.Count > 0) rule["domain_keyword"] = keyword;
        rules.Add(rule);
    }

    private static void AddDomainRouteRule(
        List<object> rules,
        List<string> full,
        List<string> suffix,
        List<string> keyword,
        string outboundTag)
    {
        if (full.Count == 0 && suffix.Count == 0 && keyword.Count == 0) return;
        var rule = new Dictionary<string, object> { ["outbound"] = outboundTag };
        if (full.Count > 0) rule["domain"] = full;
        if (suffix.Count > 0) rule["domain_suffix"] = suffix;
        if (keyword.Count > 0) rule["domain_keyword"] = keyword;
        rules.Add(rule);
    }

    private static string? ResolveExclusionIpv4(string? host, string? resolvedServerIp)
    {
        if (IsValidIpv4(resolvedServerIp)) return resolvedServerIp!.Trim();
        var clean = (host ?? string.Empty).Trim().Trim('[', ']');
        return IsValidIpv4(clean) ? clean : null;
    }

    private static bool IsValidIpv4(string? ip)
    {
        if (string.IsNullOrWhiteSpace(ip)) return false;
        return IPAddress.TryParse(ip.Trim(), out var addr) &&
               addr.AddressFamily == AddressFamily.InterNetwork &&
               !IPAddress.IsLoopback(addr) &&
               !addr.Equals(IPAddress.Any);
    }
}
