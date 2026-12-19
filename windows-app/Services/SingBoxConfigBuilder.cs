using System.IO;
using System.Text.Encodings.Web;
using System.Text.Json;
using System.Text.RegularExpressions;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Builds a battle-tested sing-box 1.11.x JSON configuration for Windows with:
/// - Native OS DNS (`local`) for proxy server resolution (fixes Iran ISP UDP-53 blocks!)
/// - WebSocket `?ed=2048` early-data extraction & forced `http/1.1` ALPN (fixes Cloudflare/CDN WS stalls!)
/// - Wintun TUN (`mtu: 9000`, `stack: mixed`, `endpoint_independent_nat: true`, LAN exclusion)
/// - Pro per-process Split Tunneling with Discord Voice + Go Live & Telegram DC IP support
/// - Loopback-only Clash API with per-session Bearer secret for exact proxy traffic accounting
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

    public static string BuildJson(
        ServerNode node,
        string coreDir,
        bool bypassIran,
        SplitTunnelMode splitMode,
        IEnumerable<string> selectedProcesses,
        bool discordVoiceBoost,
        int clashApiPort,
        string clashApiSecret,
        int mixedProxyPort = 10808)
    {
        var outbound = BuildProxyOutbound(node);
        var expandedProcs = ExpandProcessList(selectedProcesses, discordVoiceBoost, out var hasDiscord, out var hasTelegram);

        var geositeIrPath = Path.Combine(coreDir, "geosite-ir.srs");
        var geoipIrPath = Path.Combine(coreDir, "geoip-ir.srs");
        var hasGeositeIr = File.Exists(geositeIrPath);
        var hasGeoipIr = File.Exists(geoipIrPath);

        // CRITICAL FIX: Use `local` (Windows native DNS) for resolving the VPN server hostname & direct/.ir traffic!
        // Plain UDP 1.1.1.1:53 is frequently dropped on Iranian ISPs, which previously prevented sing-box from connecting.
        var dnsServers = new List<object>
        {
            new Dictionary<string, object>
            {
                ["tag"] = "dns-remote",
                ["address"] = "https://1.1.1.1/dns-query",
                ["address_resolver"] = "dns-local",
                ["strategy"] = "prefer_ipv4",
                ["detour"] = "proxy"
            },
            new Dictionary<string, object>
            {
                ["tag"] = "dns-local",
                ["address"] = "local",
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

        if (hasDiscord || splitMode != SplitTunnelMode.ProxySelected)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["domain_suffix"] = DiscordDomainSuffixes,
                ["server"] = "dns-remote"
            });
        }

        if (splitMode == SplitTunnelMode.ProxySelected && expandedProcs.Count > 0)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedProcs,
                ["server"] = "dns-remote"
            });
        }
        else if (splitMode == SplitTunnelMode.BypassSelected && expandedProcs.Count > 0)
        {
            dnsRules.Add(new Dictionary<string, object>
            {
                ["process_name"] = expandedProcs,
                ["server"] = "dns-local"
            });
        }

        if (bypassIran && splitMode != SplitTunnelMode.ProxySelected)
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

        var dnsFinal = splitMode == SplitTunnelMode.ProxySelected ? "dns-local" : "dns-remote";

        var ruleSets = new List<object>();
        if (bypassIran)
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
            },
            // CRITICAL FIX: Must appear BEFORE GloryVPN.exe direct bypass!
            // Otherwise GloryVPN's own real-tunnel health check to 127.0.0.1:10808 gets routed DIRECT.
            new Dictionary<string, object>
            {
                ["inbound"] = new[] { "mixed-in" },
                ["outbound"] = "proxy"
            },
            new Dictionary<string, object>
            {
                ["ip_is_private"] = true,
                ["outbound"] = "direct"
            },
            // Never loop GloryVPN's panel API requests or sing-box back into TUN
            new Dictionary<string, object>
            {
                ["process_name"] = new[] { "GloryVPN.exe", "sing-box.exe" },
                ["outbound"] = "direct"
            }
        };

        string finalOutbound;
        if (splitMode == SplitTunnelMode.ProxySelected && expandedProcs.Count > 0)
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
            if (splitMode == SplitTunnelMode.BypassSelected && expandedProcs.Count > 0)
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

        // Official sing-box Windows Wintun TUN configuration:
        // mtu 1400 + strict_route false avoids PMTU TLS stalls & WSL/Hyper-V/LAN DNS lockouts on Windows
        var inbounds = new List<object>
        {
            new Dictionary<string, object>
            {
                ["type"] = "tun",
                ["tag"] = "tun-in",
                ["interface_name"] = "GloryTUN",
                ["address"] = new[] { "198.18.0.1/30" },
                ["mtu"] = 1400,
                ["auto_route"] = true,
                ["strict_route"] = false,
                ["route_exclude_address"] = new[]
                {
                    "192.168.0.0/16",
                    "10.0.0.0/8",
                    "172.16.0.0/12",
                    "169.254.0.0/16"
                },
                ["stack"] = "mixed",
                ["endpoint_independent_nat"] = true,
                ["udp_timeout"] = "5m"
            },
            new Dictionary<string, object>
            {
                ["type"] = "mixed",
                ["tag"] = "mixed-in",
                ["listen"] = "127.0.0.1",
                ["listen_port"] = mixedProxyPort
            }
        };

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

    private static Dictionary<string, object> BuildProxyOutbound(ServerNode node)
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

        var flow = qs.GetValueOrDefault("flow", string.Empty).Trim();
        if (!string.IsNullOrWhiteSpace(flow) && transportType is "tcp" or "" or "raw")
        {
            ob["flow"] = flow;
            ob["packet_encoding"] = qs.GetValueOrDefault("packetEncoding", "xudp");
        }
        else if (qs.TryGetValue("packetEncoding", out var pe) && !string.IsNullOrWhiteSpace(pe))
        {
            ob["packet_encoding"] = pe;
        }

        ApplyTlsOrReality(ob, host, qs, defaultSecurity: "none", transportType: transportType);
        ApplyTransport(ob, qs, host);
        return ob;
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
            var fp = GetS("fp");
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
        var normalized = uriStr.StartsWith("hy2://", StringComparison.OrdinalIgnoreCase)
            ? "hysteria2://" + uriStr["hy2://".Length..]
            : uriStr;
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
        var uri = new Uri(uriStr);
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

    private static void ApplyTlsOrReality(
        Dictionary<string, object> ob,
        string host,
        Dictionary<string, string> qs,
        string defaultSecurity,
        string transportType)
    {
        var security = qs.GetValueOrDefault("security", defaultSecurity).ToLowerInvariant();
        if (security is not ("tls" or "reality")) return;

        var sni = qs.GetValueOrDefault("sni", string.Empty);
        if (string.IsNullOrWhiteSpace(sni)) sni = qs.GetValueOrDefault("host", host);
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

        // CRITICAL FIX: Never allow h2 ALPN on WebSocket or HTTPUpgrade — TLS would negotiate HTTP/2 and break WS 101 Upgrade!
        if (transportType is "ws" or "httpupgrade")
        {
            tls["alpn"] = new[] { "http/1.1" };
        }
        else
        {
            var alpn = qs.GetValueOrDefault("alpn", string.Empty);
            if (!string.IsNullOrWhiteSpace(alpn))
            {
                tls["alpn"] = alpn.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            }
        }

        var fp = qs.GetValueOrDefault("fp", string.Empty).Trim();
        if (!string.Equals(fp, "none", StringComparison.OrdinalIgnoreCase))
        {
            var effectiveFp = string.IsNullOrWhiteSpace(fp) ? "chrome" : fp;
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
        var host = qs.GetValueOrDefault("host", string.Empty).Trim();
        if (string.IsNullOrWhiteSpace(host))
        {
            var sniCandidate = qs.GetValueOrDefault("sni", string.Empty).Trim();
            if (!string.IsNullOrWhiteSpace(sniCandidate) && !System.Net.IPAddress.TryParse(sniCandidate, out _))
            {
                host = sniCandidate;
            }
            else if (!string.IsNullOrWhiteSpace(serverHost) && !System.Net.IPAddress.TryParse(serverHost, out _))
            {
                host = serverHost;
            }
        }
        var path = qs.GetValueOrDefault("path", "/");
        if (string.IsNullOrWhiteSpace(path)) path = "/";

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
