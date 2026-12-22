using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text.Encodings.Web;
using System.Text.Json;
using System.Text.RegularExpressions;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Builds a battle-tested sing-box 1.11.x JSON configuration for Windows supporting both:
/// 1) Wintun TUN Mode (full-device VPN, per-process Split Tunneling, Discord Voice + Go Live)
/// 2) System Proxy Mode (HTTP/SOCKS5 mixed inbound, zero Wintun driver dependency)
///
/// Key Windows reliability fixes:
/// - NEVER uses `"address": "local"` on Windows TUN (avoids Windows Dnscache/svchost circular DNS deadlock!)
/// - Uses detected physical NIC IPv4 DNS + pre-resolved server IPv4 while preserving original TLS SNI & WS Host
/// - Removes `route_exclude_address` on TUN so poisoned ISP router DNS (192.168.1.1 -> 10.10.34.x) is cleanly hijacked
/// - Normalizes Xray-only VLESS flows (e.g. `xtls-rprx-vision-udp443` -> `xtls-rprx-vision`) & uTLS fingerprints
/// - Supports WebSocket `?ed=2048` early-data, forced `http/1.1` ALPN, gRPC, HTTPUpgrade, and TCP+HTTP obfuscation
/// </summary>
public static class SingBoxConfigBuilder
{
    private static readonly Regex EarlyDataRegex = new(@"[?&]ed=(\d+)", RegexOptions.IgnoreCase | RegexOptions.Compiled);

    private static readonly string[] DiscordProcessFamily =
    [
        "Discord.exe",
        "DiscordPTB.exe",
        "DiscordCanary.exe",
        "Update.exe"
    ];

    private static readonly string[] DiscordDomainSuffixes =
    [
        "discord.gg",
        "discord.com",
        "discordapp.com",
        "discordapp.net",
        "discord.media",
        "discordcdn.com",
        "discordstatus.com",
        "dis.gd",
        "discord-attachments-uploads-prd.storage.googleapis.com"
    ];

    private static readonly string[] TelegramIpCidrs =
    [
        "91.108.4.0/22",
        "91.108.8.0/22",
        "91.108.12.0/22",
        "91.108.16.0/22",
        "91.108.20.0/22",
        "91.108.56.0/22",
        "149.154.160.0/20"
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

    /// <summary>
    /// Builds a v2rayN-style Wintun TUN configuration where sing-box handles ONLY TUN, per-process Split Tunneling,
    /// Discord Voice, Telegram CIDRs, and Iran bypass — forwarding proxied traffic to Xray-core's local SOCKS5 inbound.
    /// </summary>
    public static string BuildTunToXrayJson(
        int xraySocksPort,
        string coreDir,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> selectedProcesses,
        bool discordVoiceBoost,
        int clashApiPort,
        string clashApiSecret,
        int mixedProxyPort = 10828,
        string? physicalDnsIp = null,
        string? resolvedServerIp = null,
        bool useRuleSets = true)
    {
        var socksOutbound = new Dictionary<string, object>
        {
            ["type"] = "socks",
            ["tag"] = "proxy",
            ["server"] = "127.0.0.1",
            ["server_port"] = xraySocksPort,
            ["version"] = "5"
        };

        return BuildConfigInternal(
            proxyOutbound: socksOutbound,
            coreDir: coreDir,
            bypassIran: bypassIran,
            splitMode: splitMode,
            selectedProcesses: selectedProcesses,
            discordVoiceBoost: discordVoiceBoost,
            clashApiPort: clashApiPort,
            clashApiSecret: clashApiSecret,
            mixedProxyPort: mixedProxyPort,
            proxyMode: WindowsProxyMode.Tun,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            useRuleSets: useRuleSets
        );
    }

    public static string BuildJson(
        ServerNode node,
        string coreDir,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> selectedProcesses,
        bool discordVoiceBoost,
        int clashApiPort,
        string clashApiSecret,
        int mixedProxyPort = 10828,
        WindowsProxyMode proxyMode = WindowsProxyMode.Tun,
        string? physicalDnsIp = null,
        string? resolvedServerIp = null,
        bool useRuleSets = true)
    {
        var outbound = BuildProxyOutbound(node, resolvedServerIp);
        return BuildConfigInternal(
            proxyOutbound: outbound,
            coreDir: coreDir,
            bypassIran: bypassIran,
            splitMode: splitMode,
            selectedProcesses: selectedProcesses,
            discordVoiceBoost: discordVoiceBoost,
            clashApiPort: clashApiPort,
            clashApiSecret: clashApiSecret,
            mixedProxyPort: mixedProxyPort,
            proxyMode: proxyMode,
            physicalDnsIp: physicalDnsIp,
            resolvedServerIp: resolvedServerIp,
            useRuleSets: useRuleSets
        );
    }

    private static string BuildConfigInternal(
        Dictionary<string, object> proxyOutbound,
        string coreDir,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> selectedProcesses,
        bool discordVoiceBoost,
        int clashApiPort,
        string clashApiSecret,
        int mixedProxyPort,
        WindowsProxyMode proxyMode,
        string? physicalDnsIp,
        string? resolvedServerIp,
        bool useRuleSets)
    {
        var outbound = proxyOutbound;
        var isTunMode = proxyMode == WindowsProxyMode.Tun;
        var hasDiscord = false;
        var hasTelegram = false;
        var expandedProcs = isTunMode
            ? ExpandProcessList(selectedProcesses, discordVoiceBoost, out hasDiscord, out hasTelegram)
            : new List<string>();

        var geositeIrPath = Path.Combine(coreDir, "geosite-ir.srs");
        var geoipIrPath = Path.Combine(coreDir, "geoip-ir.srs");
        var hasGeositeIr = useRuleSets && File.Exists(geositeIrPath);
        var hasGeoipIr = useRuleSets && File.Exists(geoipIrPath);

        // CRITICAL WINDOWS FIX:
        // 1. Use `tcp://1.1.1.1` over proxy for dns-remote — works over 100% of TCP/WS/CDN/XHTTP/Reality servers
        //    even when the upstream proxy does not forward UDP-53 or when DoH TLS handshake stalls!
        // 2. Never use `"address": "local"` on Windows TUN (avoids Windows Dnscache/svchost circular DNS deadlock).
        //    Use the real physical NIC IPv4 DNS (or 223.5.5.5) over `detour: direct`.
        var localDnsAddress = IsValidIpv4(physicalDnsIp) ? physicalDnsIp!.Trim() : "223.5.5.5";

        var dnsServers = new List<object>
        {
            new Dictionary<string, object>
            {
                ["tag"] = "dns-remote",
                ["address"] = "tcp://1.1.1.1",
                ["strategy"] = "prefer_ipv4",
                ["detour"] = "proxy"
            },
            new Dictionary<string, object>
            {
                ["tag"] = "dns-local",
                ["address"] = localDnsAddress,
                ["strategy"] = "prefer_ipv4",
                ["detour"] = "direct"
            }
        };

        var dnsRules = new List<object>
        {
            new Dictionary<string, object>
            {
                ["outbound"] = new[] { "any" },
                ["server"] = "dns-local"
            }
        };

        if (isTunMode)
        {
            // Never loop Xray/GloryVPN/sing-box DNS queries back into the proxy
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = new[] { "xray.exe", "GloryVPN.exe", "sing-box.exe" },
                ["server"] = "dns-local"
            });
        }

        if (isTunMode && (hasDiscord || splitMode != SplitTunnelMode.ProxySelected))
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["domain_suffix"] = DiscordDomainSuffixes,
                ["server"] = "dns-remote"
            });
        }

        if (isTunMode && splitMode == SplitTunnelMode.ProxySelected && expandedProcs.Count > 0)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedProcs,
                ["server"] = "dns-remote"
            });
        }
        else if (isTunMode && splitMode == SplitTunnelMode.BypassSelected && expandedProcs.Count > 0)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedProcs,
                ["server"] = "dns-local"
            });
        }

        if (bypassIran && (!isTunMode || splitMode != SplitTunnelMode.ProxySelected))
        {
            if (hasGeositeIr)
            {
                dnsRules.Add(new Dictionary<string, object>
                {
                    ["rule_set"] = new[] { "geosite-ir" },
                    ["server"] = "dns-local"
                });
            }
            dnsRules.Add(new Dictionary<string, object>
            {
                ["domain_suffix"] = BuiltInIranDomainSuffixes,
                ["server"] = "dns-local"
            });
        }

        var dnsFinal = isTunMode && splitMode == SplitTunnelMode.ProxySelected ? "dns-local" : "dns-remote";

        var ruleSets = new List<object>();
        if (bypassIran && (!isTunMode || splitMode != SplitTunnelMode.ProxySelected))
        {
            if (hasGeositeIr)
            {
                ruleSets.Add(new Dictionary<string, object>
                {
                    ["tag"] = "geosite-ir",
                    ["type"] = "local",
                    ["format"] = "binary",
                    ["path"] = geositeIrPath
                });
            }
            if (hasGeoipIr)
            {
                ruleSets.Add(new Dictionary<string, object>
                {
                    ["tag"] = "geoip-ir",
                    ["type"] = "local",
                    ["format"] = "binary",
                    ["path"] = geoipIrPath
                });
            }
        }

        var routeRules = new List<object>
        {
            new Dictionary<string, object>
            {
                ["action"] = "sniff"
            },
            new Dictionary<string, object>
            {
                ["protocol"] = "dns",
                ["action"] = "hijack-dns"
            }
        };

        if (isTunMode)
        {
            // In TUN mode, route explicit mixed-in connections (including GloryVPN's own tunnel health probe)
            // directly to proxy BEFORE the GloryVPN.exe direct bypass rule.
            routeRules.Add(new Dictionary<string, object>
            {
                ["inbound"] = new[] { "mixed-in" },
                ["outbound"] = "proxy"
            });
        }

        routeRules.Add(new Dictionary<string, object>
        {
            ["ip_is_private"] = true,
            ["outbound"] = "direct"
        });

        if (isTunMode)
        {
            // CRITICAL: Never loop xray.exe, GloryVPN.exe, or sing-box.exe back into GloryTUN!
            if (IsValidIpv4(resolvedServerIp))
            {
                routeRules.Add(new Dictionary<string, object>
                {
                    ["ip_cidr"] = new[] { $"{resolvedServerIp!.Trim()}/32" },
                    ["outbound"] = "direct"
                });
            }
            routeRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = new[] { "xray.exe", "GloryVPN.exe", "sing-box.exe" },
                ["outbound"] = "direct"
            });
        }

        string finalOutbound;
        if (isTunMode && splitMode == SplitTunnelMode.ProxySelected && expandedProcs.Count > 0)
        {
            routeRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedProcs,
                ["outbound"] = "proxy"
            });

            if (hasDiscord && discordVoiceBoost)
            {
                routeRules.Add(new Dictionary<string, object>
                {
                    ["domain_suffix"] = DiscordDomainSuffixes,
                    ["outbound"] = "proxy"
                });
            }

            if (hasTelegram)
            {
                routeRules.Add(new Dictionary<string, object>
                {
                    ["ip_cidr"] = TelegramIpCidrs,
                    ["outbound"] = "proxy"
                });
            }

            finalOutbound = "direct";
        }
        else
        {
            if (isTunMode && splitMode == SplitTunnelMode.BypassSelected && expandedProcs.Count > 0)
            {
                routeRules.Add(new Dictionary<string, object>
                {
                    ["process_name"] = expandedProcs,
                    ["outbound"] = "direct"
                });
            }

            if (bypassIran)
            {
                var iranRuleSets = new List<string>();
                if (hasGeositeIr) iranRuleSets.Add("geosite-ir");
                if (hasGeoipIr) iranRuleSets.Add("geoip-ir");

                if (iranRuleSets.Count > 0)
                {
                    routeRules.Add(new Dictionary<string, object>
                    {
                        ["rule_set"] = iranRuleSets,
                        ["outbound"] = "direct"
                    });
                }

                routeRules.Add(new Dictionary<string, object>
                {
                    ["domain_suffix"] = BuiltInIranDomainSuffixes,
                    ["outbound"] = "direct"
                });
            }

            finalOutbound = "proxy";
        }

        var routeObj = new Dictionary<string, object>
        {
            ["auto_detect_interface"] = true,
            ["rules"] = routeRules,
            ["final"] = finalOutbound
        };
        if (ruleSets.Count > 0)
        {
            routeObj["rule_set"] = ruleSets;
        }

        var inbounds = new List<object>();
        if (isTunMode)
        {
            // Clean v2rayN-grade Wintun TUN config:
            // - 198.18.0.1/30 (RFC 2544 benchmark range — zero collision with LAN/Docker/WSL)
            // - strict_route: true ensures Windows sends DNS queries directly into GloryTUN instead of
            //   leaking to poisoned ISP router DNS (10.10.34.x), while LAN stays direct via ip_is_private.
            inbounds.Add(new Dictionary<string, object>
            {
                ["type"] = "tun",
                ["tag"] = "tun-in",
                ["interface_name"] = "GloryTUN",
                ["address"] = new[] { "198.18.0.1/30" },
                ["mtu"] = 1400,
                ["auto_route"] = true,
                ["strict_route"] = true,
                ["stack"] = "mixed",
                ["endpoint_independent_nat"] = true,
                ["udp_timeout"] = "5m"
            });
        }

        inbounds.Add(new Dictionary<string, object>
        {
            ["type"] = "mixed",
            ["tag"] = "mixed-in",
            ["listen"] = "127.0.0.1",
            ["listen_port"] = mixedProxyPort
        });

        var config = new Dictionary<string, object>
        {
            ["log"] = new Dictionary<string, object>
            {
                ["level"] = "info",
                ["timestamp"] = true
            },
            ["dns"] = new Dictionary<string, object>
            {
                ["servers"] = dnsServers,
                ["rules"] = dnsRules,
                ["final"] = dnsFinal,
                ["strategy"] = "prefer_ipv4",
                ["independent_cache"] = true
            },
            ["inbounds"] = inbounds,
            ["outbounds"] = new List<object>
            {
                outbound,
                new Dictionary<string, object>
                {
                    ["type"] = "direct",
                    ["tag"] = "direct"
                }
            },
            ["route"] = routeObj,
            ["experimental"] = new Dictionary<string, object>
            {
                ["clash_api"] = new Dictionary<string, object>
                {
                    ["external_controller"] = $"127.0.0.1:{clashApiPort}",
                    ["secret"] = clashApiSecret
                }
            }
        };

        return JsonSerializer.Serialize(config, new JsonSerializerOptions
        {
            WriteIndented = true,
            Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping
        });
    }

    private static bool IsValidIpv4(string? candidate)
    {
        if (string.IsNullOrWhiteSpace(candidate)) return false;
        return IPAddress.TryParse(candidate.Trim(), out var ip) &&
               ip.AddressFamily == AddressFamily.InterNetwork &&
               !IPAddress.IsLoopback(ip);
    }

    private static List<string> ExpandProcessList(
        IEnumerable<string> selectedProcesses,
        bool discordVoiceBoost,
        out bool hasDiscord,
        out bool hasTelegram)
    {
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        hasDiscord = false;
        hasTelegram = false;

        foreach (var raw in selectedProcesses)
        {
            var p = (raw ?? string.Empty).Trim();
            if (string.IsNullOrEmpty(p)) continue;
            if (!p.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) p += ".exe";
            set.Add(p);

            if (p.Contains("discord", StringComparison.OrdinalIgnoreCase)) hasDiscord = true;
            if (p.Contains("telegram", StringComparison.OrdinalIgnoreCase)) hasTelegram = true;
        }

        if (hasDiscord && discordVoiceBoost)
        {
            foreach (var dp in DiscordProcessFamily) set.Add(dp);
        }

        return set.ToList();
    }

    private static Dictionary<string, object> BuildProxyOutbound(ServerNode node, string? resolvedServerIp)
    {
        var uriStr = node.RawUri.Trim();
        var lower = uriStr.ToLowerInvariant();
        Dictionary<string, object> ob;
        if (lower.StartsWith("vless://")) ob = BuildVlessOutbound(uriStr);
        else if (lower.StartsWith("trojan://")) ob = BuildTrojanOutbound(uriStr);
        else if (lower.StartsWith("vmess://")) ob = BuildVmessOutbound(uriStr);
        else if (lower.StartsWith("ss://")) ob = BuildShadowsocksOutbound(uriStr);
        else if (lower.StartsWith("hy2://") || lower.StartsWith("hysteria2://")) ob = BuildHysteria2Outbound(uriStr);
        else if (lower.StartsWith("tuic://")) ob = BuildTuicOutbound(uriStr);
        else throw new NotSupportedException($"Unsupported protocol: {node.Protocol}");

        // If we successfully pre-resolved the server hostname to an IPv4 BEFORE bringing up TUN,
        // connect directly to the IPv4 while keeping original TLS SNI and WS/HTTP Host header intact!
        if (IsValidIpv4(resolvedServerIp) &&
            ob.TryGetValue("server", out var srvObj) &&
            srvObj is string srvStr &&
            !IPAddress.TryParse(srvStr, out _))
        {
            ob["server"] = resolvedServerIp!.Trim();
        }

        if (!ob.ContainsKey("domain_strategy"))
        {
            ob["domain_strategy"] = "prefer_ipv4";
        }
        return ob;
    }

    private static string StripFragment(string uriStr)
    {
        var idx = uriStr.IndexOf('#');
        return idx >= 0 ? uriStr[..idx] : uriStr;
    }

    private static Dictionary<string, object> BuildVlessOutbound(string uriStr)
    {
        var uri = new Uri(StripFragment(uriStr));
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var uuid = Uri.UnescapeDataString(uri.UserInfo);
        var host = uri.Host.Trim('[', ']');
        var port = uri.Port > 0 ? uri.Port : 443;
        var transportType = qs.GetValueOrDefault("type", "tcp").ToLowerInvariant();

        var ob = new Dictionary<string, object>
        {
            ["type"] = "vless",
            ["tag"] = "proxy",
            ["server"] = host,
            ["server_port"] = port,
            ["uuid"] = uuid
        };

        var flow = NormalizeVlessFlow(qs.GetValueOrDefault("flow", string.Empty));
        if (!string.IsNullOrWhiteSpace(flow) && transportType is "tcp" or "" or "raw")
        {
            ob["flow"] = flow;
            ob["packet_encoding"] = NormalizePacketEncoding(qs.GetValueOrDefault("packetEncoding", "xudp"));
        }
        else if (qs.TryGetValue("packetEncoding", out var pe) && !string.IsNullOrWhiteSpace(pe))
        {
            var normalizedPe = NormalizePacketEncoding(pe);
            if (!string.IsNullOrWhiteSpace(normalizedPe))
            {
                ob["packet_encoding"] = normalizedPe;
            }
        }

        ApplyTlsOrReality(ob, host, qs, defaultSecurity: "none", transportType: transportType);
        ApplyTransport(ob, qs, host);
        return ob;
    }

    private static string NormalizeVlessFlow(string rawFlow)
    {
        var f = (rawFlow ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(f) || f == "none") return string.Empty;
        // Xray panels often emit `xtls-rprx-vision-udp443`, which sing-box rejects; sing-box expects `xtls-rprx-vision`
        if (f.StartsWith("xtls-rprx-vision", StringComparison.Ordinal))
        {
            return "xtls-rprx-vision";
        }
        return string.Empty;
    }

    private static string NormalizePacketEncoding(string raw)
    {
        var v = (raw ?? string.Empty).Trim().ToLowerInvariant();
        return v is "xudp" or "packetaddr" ? v : "xudp";
    }

    private static Dictionary<string, object> BuildTrojanOutbound(string uriStr)
    {
        var uri = new Uri(StripFragment(uriStr));
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var password = Uri.UnescapeDataString(uri.UserInfo);
        var host = uri.Host.Trim('[', ']');
        var port = uri.Port > 0 ? uri.Port : 443;
        var transportType = qs.GetValueOrDefault("type", "tcp").ToLowerInvariant();

        var ob = new Dictionary<string, object>
        {
            ["type"] = "trojan",
            ["tag"] = "proxy",
            ["server"] = host,
            ["server_port"] = port,
            ["password"] = password
        };

        ApplyTlsOrReality(ob, host, qs, defaultSecurity: "tls", transportType: transportType);
        ApplyTransport(ob, qs, host);
        return ob;
    }

    private static Dictionary<string, object> BuildVmessOutbound(string uriStr)
    {
        var payload = uriStr["vmess://".Length..].Trim();
        var json = ProxyLinkParser.DecodeBase64Flexible(payload)
            ?? throw new InvalidOperationException("Invalid VMess payload");
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;

        string GetS(string k, string def = "") =>
            root.TryGetProperty(k, out var v) ? (v.ValueKind == JsonValueKind.String ? (v.GetString() ?? def) : v.ToString()) : def;

        var host = GetS("add");
        var port = int.TryParse(GetS("port", "443"), out var p) && p > 0 ? p : 443;
        var uuid = GetS("id");
        var aid = int.TryParse(GetS("aid", "0"), out var a) ? a : 0;
        var scy = GetS("scy", "auto");
        if (string.IsNullOrWhiteSpace(scy)) scy = "auto";
        var net = GetS("net", "tcp").ToLowerInvariant();
        var headerType = GetS("type", "none").ToLowerInvariant();

        var ob = new Dictionary<string, object>
        {
            ["type"] = "vmess",
            ["tag"] = "proxy",
            ["server"] = host,
            ["server_port"] = port,
            ["uuid"] = uuid,
            ["security"] = scy,
            ["alter_id"] = aid
        };

        var tlsVal = GetS("tls");
        var sni = GetS("sni");
        var wsHost = GetS("host");
        if (string.IsNullOrWhiteSpace(sni)) sni = !string.IsNullOrWhiteSpace(wsHost) ? wsHost : host;

        if (string.Equals(tlsVal, "tls", StringComparison.OrdinalIgnoreCase))
        {
            var tls = new Dictionary<string, object>
            {
                ["enabled"] = true,
                ["server_name"] = sni,
                ["insecure"] = true
            };
            var fp = NormalizeFingerprint(GetS("fp"));
            if (!string.IsNullOrWhiteSpace(fp))
            {
                tls["utls"] = new Dictionary<string, object> { ["enabled"] = true, ["fingerprint"] = fp };
            }
            if (net is "ws" or "httpupgrade")
            {
                tls["alpn"] = new[] { "http/1.1" };
            }
            else
            {
                var alpn = GetS("alpn");
                if (!string.IsNullOrWhiteSpace(alpn))
                {
                    tls["alpn"] = alpn.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                }
            }
            ob["tls"] = tls;
        }

        var qs = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
        {
            ["type"] = net,
            ["headerType"] = headerType,
            ["host"] = wsHost,
            ["path"] = GetS("path", "/"),
            ["serviceName"] = GetS("path", string.Empty)
        };
        ApplyTransport(ob, qs, host);
        return ob;
    }

    private static Dictionary<string, object> BuildShadowsocksOutbound(string uriStr)
    {
        var withoutScheme = uriStr["ss://".Length..];
        var hashIdx = withoutScheme.IndexOf('#');
        var mainPart = hashIdx >= 0 ? withoutScheme[..hashIdx] : withoutScheme;

        string method;
        string password;
        string host;
        int port;

        if (mainPart.Contains('@'))
        {
            var atIdx = mainPart.IndexOf('@');
            var userInfoRaw = mainPart[..atIdx];
            var afterAt = mainPart[(atIdx + 1)..].Split(['?', '/'], 2)[0];
            if (!ProxyLinkParser.TrySplitHostPort(afterAt, out host, out port))
                throw new InvalidOperationException("Invalid Shadowsocks host:port");

            var decodedUser = userInfoRaw.Contains(':')
                ? Uri.UnescapeDataString(userInfoRaw)
                : (ProxyLinkParser.DecodeBase64Flexible(userInfoRaw) ?? Uri.UnescapeDataString(userInfoRaw));

            var colon = decodedUser.IndexOf(':');
            if (colon <= 0) throw new InvalidOperationException("Invalid Shadowsocks credentials");
            method = decodedUser[..colon];
            password = decodedUser[(colon + 1)..];
        }
        else
        {
            var decoded = ProxyLinkParser.DecodeBase64Flexible(mainPart)
                ?? throw new InvalidOperationException("Invalid Shadowsocks base64");
            var atIdx = decoded.LastIndexOf('@');
            var userPart = decoded[..atIdx];
            var hostPort = decoded[(atIdx + 1)..];
            if (!ProxyLinkParser.TrySplitHostPort(hostPort, out host, out port))
                throw new InvalidOperationException("Invalid Shadowsocks host:port");
            var colon = userPart.IndexOf(':');
            method = userPart[..colon];
            password = userPart[(colon + 1)..];
        }

        return new Dictionary<string, object>
        {
            ["type"] = "shadowsocks",
            ["tag"] = "proxy",
            ["server"] = host,
            ["server_port"] = port,
            ["method"] = method,
            ["password"] = password
        };
    }

    private static Dictionary<string, object> BuildHysteria2Outbound(string uriStr)
    {
        var stripped = StripFragment(uriStr);
        var normalized = stripped.StartsWith("hy2://", StringComparison.OrdinalIgnoreCase)
            ? "hysteria2://" + stripped["hy2://".Length..]
            : stripped;
        var uri = new Uri(normalized);
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var host = uri.Host.Trim('[', ']');
        var port = uri.Port > 0 ? uri.Port : 443;

        var ob = new Dictionary<string, object>
        {
            ["type"] = "hysteria2",
            ["tag"] = "proxy",
            ["server"] = host,
            ["server_port"] = port,
            ["password"] = Uri.UnescapeDataString(uri.UserInfo),
            ["tls"] = new Dictionary<string, object>
            {
                ["enabled"] = true,
                ["server_name"] = qs.GetValueOrDefault("sni", host),
                ["insecure"] = qs.GetValueOrDefault("insecure", "0") is "1" or "true"
            }
        };

        var obfs = qs.GetValueOrDefault("obfs", string.Empty);
        if (!string.IsNullOrWhiteSpace(obfs))
        {
            ob["obfs"] = new Dictionary<string, object>
            {
                ["type"] = obfs,
                ["password"] = qs.GetValueOrDefault("obfs-password", string.Empty)
            };
        }

        return ob;
    }

    private static Dictionary<string, object> BuildTuicOutbound(string uriStr)
    {
        var uri = new Uri(StripFragment(uriStr));
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var userInfo = Uri.UnescapeDataString(uri.UserInfo);
        var parts = userInfo.Split(':', 2);
        var host = uri.Host.Trim('[', ']');
        var port = uri.Port > 0 ? uri.Port : 443;

        return new Dictionary<string, object>
        {
            ["type"] = "tuic",
            ["tag"] = "proxy",
            ["server"] = host,
            ["server_port"] = port,
            ["uuid"] = parts[0],
            ["password"] = parts.Length > 1 ? parts[1] : string.Empty,
            ["congestion_control"] = qs.GetValueOrDefault("congestion_control", "bbr"),
            ["udp_relay_mode"] = qs.GetValueOrDefault("udp_relay_mode", "native"),
            ["tls"] = new Dictionary<string, object>
            {
                ["enabled"] = true,
                ["server_name"] = qs.GetValueOrDefault("sni", host),
                ["insecure"] = qs.GetValueOrDefault("allow_insecure", "0") is "1" or "true"
            }
        };
    }

    private static string NormalizeFingerprint(string raw)
    {
        var fp = (raw ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(fp) || fp == "none") return string.Empty;
        return fp switch
        {
            "random" => "randomized",
            "chrome" or "firefox" or "safari" or "ios" or "android" or "edge" or "360" or "qq" or "randomized" => fp,
            _ => "chrome"
        };
    }

    private static void ApplyTlsOrReality(
        Dictionary<string, object> ob,
        string host,
        Dictionary<string, string> qs,
        string defaultSecurity,
        string transportType)
    {
        var security = qs.GetValueOrDefault("security", defaultSecurity).ToLowerInvariant();
        if (security is not ("tls" or "reality")) return;

        var sni = qs.GetValueOrDefault("sni", string.Empty).Trim();
        if (string.IsNullOrWhiteSpace(sni)) sni = qs.GetValueOrDefault("host", host).Trim();
        if (string.IsNullOrWhiteSpace(sni)) sni = host;

        var tls = new Dictionary<string, object>
        {
            ["enabled"] = true,
            ["server_name"] = sni
        };

        var insecureRaw = qs.GetValueOrDefault("allowInsecure", qs.GetValueOrDefault("insecure", "0")).Trim();
        if (insecureRaw == "1" || string.Equals(insecureRaw, "true", StringComparison.OrdinalIgnoreCase))
        {
            tls["insecure"] = true;
        }

        // Never allow h2 ALPN on WebSocket or HTTPUpgrade — TLS would negotiate HTTP/2 and break WS 101 Upgrade
        if (transportType is "ws" or "httpupgrade")
        {
            tls["alpn"] = new[] { "http/1.1" };
        }
        else if (security != "reality")
        {
            var alpn = qs.GetValueOrDefault("alpn", string.Empty);
            if (!string.IsNullOrWhiteSpace(alpn))
            {
                tls["alpn"] = alpn.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            }
        }

        var rawFp = qs.GetValueOrDefault("fp", string.Empty).Trim();
        var isExplicitNone = string.Equals(rawFp, "none", StringComparison.OrdinalIgnoreCase);
        if (security == "reality" || !isExplicitNone)
        {
            var effectiveFp = NormalizeFingerprint(rawFp);
            if (string.IsNullOrWhiteSpace(effectiveFp)) effectiveFp = "chrome";
            tls["utls"] = new Dictionary<string, object>
            {
                ["enabled"] = true,
                ["fingerprint"] = effectiveFp
            };
        }

        if (security == "reality")
        {
            var reality = new Dictionary<string, object>
            {
                ["enabled"] = true,
                ["public_key"] = qs.GetValueOrDefault("pbk", string.Empty)
            };
            var sid = qs.GetValueOrDefault("sid", string.Empty);
            if (!string.IsNullOrWhiteSpace(sid))
            {
                reality["short_id"] = sid;
            }
            tls["reality"] = reality;
        }

        ob["tls"] = tls;
    }

    private static void ApplyTransport(Dictionary<string, object> ob, Dictionary<string, string> qs, string serverHost = "")
    {
        var type = qs.GetValueOrDefault("type", "tcp").ToLowerInvariant();
        var headerType = qs.GetValueOrDefault("headerType", "none").ToLowerInvariant();
        var host = qs.GetValueOrDefault("host", string.Empty).Trim();
        if (string.IsNullOrWhiteSpace(host))
        {
            var sniCandidate = qs.GetValueOrDefault("sni", string.Empty).Trim();
            if (!string.IsNullOrWhiteSpace(sniCandidate) && !IPAddress.TryParse(sniCandidate, out _))
            {
                host = sniCandidate;
            }
            else if (!string.IsNullOrWhiteSpace(serverHost) && !IPAddress.TryParse(serverHost, out _))
            {
                host = serverHost;
            }
        }
        var path = qs.GetValueOrDefault("path", "/");
        if (string.IsNullOrWhiteSpace(path)) path = "/";

        // Handle TCP + HTTP header obfuscation (common in non-TLS VLESS/VMess configs)
        if ((type is "tcp" or "raw" or "") && headerType == "http")
        {
            var httpObfs = new Dictionary<string, object>
            {
                ["type"] = "http",
                ["path"] = path
            };
            if (!string.IsNullOrWhiteSpace(host))
            {
                httpObfs["host"] = host.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            }
            ob["transport"] = httpObfs;
            return;
        }

        switch (type)
        {
            case "ws":
                var maxEarlyData = 0;
                var edMatch = EarlyDataRegex.Match(path);
                if (edMatch.Success && int.TryParse(edMatch.Groups[1].Value, out var edVal) && edVal > 0)
                {
                    maxEarlyData = edVal;
                    var cleaned = EarlyDataRegex.Replace(path, match =>
                        match.Value.StartsWith('?') ? "?" : string.Empty);
                    cleaned = cleaned.Replace("?&", "?").TrimEnd('?', '&');
                    path = string.IsNullOrWhiteSpace(cleaned) ? "/" : cleaned;
                }

                var ws = new Dictionary<string, object>
                {
                    ["type"] = "ws",
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(host))
                {
                    ws["headers"] = new Dictionary<string, string> { ["Host"] = host };
                }
                if (maxEarlyData > 0)
                {
                    ws["max_early_data"] = maxEarlyData;
                    ws["early_data_header_name"] = "Sec-WebSocket-Protocol";
                }
                ob["transport"] = ws;
                break;

            case "grpc":
                var svc = qs.GetValueOrDefault("serviceName", path.TrimStart('/'));
                ob["transport"] = new Dictionary<string, object>
                {
                    ["type"] = "grpc",
                    ["service_name"] = svc
                };
                break;

            case "httpupgrade" or "xhttp" or "splithttp":
                var hu = new Dictionary<string, object>
                {
                    ["type"] = "httpupgrade",
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(host)) hu["host"] = host;
                ob["transport"] = hu;
                break;

            case "http" or "h2":
                var http = new Dictionary<string, object>
                {
                    ["type"] = "http",
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(host))
                {
                    http["host"] = host.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                }
                ob["transport"] = http;
                break;
        }
    }
}
