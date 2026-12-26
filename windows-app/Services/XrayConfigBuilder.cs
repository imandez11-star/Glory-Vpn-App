using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text.Encodings.Web;
using System.Text.Json;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Clean official Xray-core v26 (v26.12+) JSON configuration builder for Windows System Proxy mode
/// with Dual-Layer Split Tunneling:
/// - Layer 1 (Per-App): Dual local inbound pairs (`proxy-socks`/`proxy-http` vs `direct-socks`/`direct-http`)
///   fed by SmartProxyDispatcher using Windows native PID resolution.
/// - Layer 2 (Per-Domain / IP / Iran): User Custom Direct Domains/IPs, User Custom Proxy Domains/IPs,
///   and Auto-Bypass Iran (`geosite:category-ir` + `geoip:ir` + built-in fallback).
/// - Strict Xray-core v26 flat outbound schemas (no legacy `vnext`/`servers`, no `allowInsecure`,
///   independent `wsSettings.host`, `rawSettings`, `xhttpSettings` + `extra`, `api.listen`).
/// </summary>
public static class XrayConfigBuilder
{
    private static readonly JsonSerializerOptions SerializerOptions = new()
    {
        WriteIndented = true,
        Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping
    };

    private static readonly string[] BuiltInIranDomains =
    [
        "domain:ir",
        "domain:shaparak.ir",
        "domain:digikala.com",
        "domain:snapp.ir",
        "domain:tapsi.ir",
        "domain:divar.ir",
        "domain:torob.com",
        "domain:aparat.com",
        "domain:filimo.com",
        "domain:namava.ir",
        "domain:varzesh3.com",
        "domain:sheypoor.com",
        "domain:bazaar.ir",
        "domain:cafebazaar.ir",
        "domain:myket.ir",
        "domain:rubika.ir",
        "domain:eitaa.com",
        "domain:ble.ir",
        "domain:bale.ai",
        "domain:soroush-app.ir",
        "domain:igap.net",
        "domain:shad.ir",
        "domain:telewebion.com",
        "domain:bmi.ir",
        "domain:bankmellat.ir",
        "domain:bsi.ir",
        "domain:tejaratbank.ir",
        "domain:banksepah.ir",
        "domain:bpi.ir",
        "domain:sb24.ir",
        "domain:blubank.com",
        "domain:wepod.ir",
        "domain:mci.ir",
        "domain:irancell.ir",
        "domain:rightel.ir",
        "domain:shatel.ir",
        "domain:asiatech.ir",
        "domain:tci.ir"
    ];

    private static readonly string[] PrivateIpCidrs =
    [
        "127.0.0.0/8",
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "::1/128",
        "fc00::/7",
        "fe80::/10"
    ];

    private static readonly string[] BuiltInAdBlockDomains =
    [
        "domain:doubleclick.net",
        "domain:googlesyndication.com",
        "domain:googleadservices.com",
        "domain:adservice.google.com",
        "domain:pagead2.googlesyndication.com",
        "domain:ads.google.com",
        "domain:admob.com",
        "domain:taboola.com",
        "domain:outbrain.com",
        "domain:adnxs.com",
        "domain:criteo.com",
        "domain:criteo.net",
        "domain:pubmatic.com",
        "domain:rubiconproject.com",
        "domain:openx.net",
        "domain:amazon-adsystem.com",
        "domain:unityads.unity3d.com",
        "domain:applovin.com",
        "domain:vungle.com",
        "domain:ironsrc.com",
        "domain:chartboost.com",
        "domain:mopub.com",
        "domain:scorecardresearch.com",
        "domain:quantserve.com",
        "domain:zedo.com",
        "domain:popads.net",
        "domain:popcash.net",
        "domain:propellerads.com",
        "domain:mgid.com",
        "domain:revcontent.com",
        "domain:yektanet.com",
        "domain:sanjagh.pro",
        "domain:tapsell.ir",
        "domain:adad.ir",
        "domain:mediaad.org"
    ];

    public static bool SupportsXray(ServerNode node)
    {
        var raw = (node.RawUri ?? string.Empty).Trim();
        return raw.StartsWith("vless://", StringComparison.OrdinalIgnoreCase) ||
               raw.StartsWith("vmess://", StringComparison.OrdinalIgnoreCase) ||
               raw.StartsWith("trojan://", StringComparison.OrdinalIgnoreCase) ||
               raw.StartsWith("ss://", StringComparison.OrdinalIgnoreCase);
    }

    public static string BuildJson(
        ServerNode node,
        string coreDir,
        bool bypassIran,
        int socksPort,
        int httpPort,
        int apiPort,
        string? physicalDnsIp = null,
        string? resolvedServerIp = null,
        bool useGeoAssets = true,
        int directSocksPort = 0,
        int directHttpPort = 0,
        IEnumerable<string>? directDomains = null,
        IEnumerable<string>? proxyDomains = null,
        bool adBlockEnabled = false)
    {
        var proxyOutbound = BuildProxyOutbound(node, resolvedServerIp);
        var hasGeoIp = useGeoAssets && File.Exists(Path.Combine(coreDir, "geoip.dat"));
        var hasGeoSite = useGeoAssets && File.Exists(Path.Combine(coreDir, "geosite.dat"));
        var localDnsIp = IsValidDnsIpv4(physicalDnsIp) ? physicalDnsIp!.Trim() : "223.5.5.5";

        var (userDirectDomains, userDirectIps) = PartitionDomainAndIpRules(directDomains);
        var (userProxyDomains, userProxyIps) = PartitionDomainAndIpRules(proxyDomains);
        var hasDualDirectInbounds = directSocksPort > 0 && directHttpPort > 0;

        var dns = BuildDnsSection(node, localDnsIp, bypassIran, hasGeoSite, userDirectDomains);
        var inbounds = BuildInboundsSection(socksPort, httpPort, directSocksPort, directHttpPort);
        var outbounds = BuildOutboundsSection(proxyOutbound);
        var routing = BuildRoutingSection(
            localDnsIp: localDnsIp,
            bypassIran: bypassIran,
            adBlockEnabled: adBlockEnabled,
            hasGeoIp: hasGeoIp,
            hasGeoSite: hasGeoSite,
            hasDualDirectInbounds: hasDualDirectInbounds,
            userDirectDomains: userDirectDomains,
            userDirectIps: userDirectIps,
            userProxyDomains: userProxyDomains,
            userProxyIps: userProxyIps
        );

        var config = new Dictionary<string, object>
        {
            ["log"] = new Dictionary<string, object>
            {
                ["loglevel"] = "warning"
            },
            ["stats"] = new Dictionary<string, object>(),
            ["api"] = new Dictionary<string, object>
            {
                ["tag"] = "api",
                ["listen"] = $"127.0.0.1:{apiPort}",
                ["services"] = new[] { "StatsService" }
            },
            ["policy"] = new Dictionary<string, object>
            {
                ["levels"] = new Dictionary<string, object>
                {
                    ["0"] = new Dictionary<string, object>
                    {
                        ["statsUserUplink"] = false,
                        ["statsUserDownlink"] = false
                    }
                },
                ["system"] = new Dictionary<string, object>
                {
                    ["statsInboundUplink"] = false,
                    ["statsInboundDownlink"] = false,
                    ["statsOutboundUplink"] = true,
                    ["statsOutboundDownlink"] = true
                }
            },
            ["dns"] = dns,
            ["inbounds"] = inbounds,
            ["outbounds"] = outbounds,
            ["routing"] = routing
        };

        return JsonSerializer.Serialize(config, SerializerOptions);
    }

    public static (string Normalized, bool IsIpOrCidr)? NormalizeUserRuleInput(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        var s = raw.Trim();

        // Strip scheme if user pasted a full URL
        if (s.StartsWith("http://", StringComparison.OrdinalIgnoreCase))
            s = s["http://".Length..];
        else if (s.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            s = s["https://".Length..];

        // Preserve explicit Xray prefixes (domain:, full:, keyword:)
        if (s.StartsWith("domain:", StringComparison.OrdinalIgnoreCase) ||
            s.StartsWith("full:", StringComparison.OrdinalIgnoreCase) ||
            s.StartsWith("keyword:", StringComparison.OrdinalIgnoreCase))
        {
            var colon = s.IndexOf(':');
            var prefix = s[..colon].ToLowerInvariant();
            var value = s[(colon + 1)..].Trim().TrimStart('*', '.').ToLowerInvariant();
            if (string.IsNullOrWhiteSpace(value) || value.Any(char.IsWhiteSpace)) return null;
            return ($"{prefix}:{value}", false);
        }

        // Check IP / CIDR
        var slashIdx = s.IndexOf('/');
        if (slashIdx > 0)
        {
            var ipPart = s[..slashIdx].Trim();
            var maskPart = s[(slashIdx + 1)..].Trim();
            if (IPAddress.TryParse(ipPart, out var parsedCidrIp) && int.TryParse(maskPart, out var prefixLen))
            {
                var maxLen = parsedCidrIp.AddressFamily == AddressFamily.InterNetwork ? 32 : 128;
                if (prefixLen >= 0 && prefixLen <= maxLen)
                {
                    return ($"{parsedCidrIp}/{prefixLen}", true);
                }
            }
            // Otherwise it was a URL path like example.com/some/page
            s = ipPart;
        }

        var portColon = s.IndexOf(':');
        if (portColon > 0 && !IPAddress.TryParse(s, out _))
        {
            s = s[..portColon];
        }

        s = s.Trim().TrimStart('*', '.').TrimEnd('/').ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(s) || s.Any(char.IsWhiteSpace)) return null;

        if (IPAddress.TryParse(s, out var singleIp))
        {
            return (singleIp.ToString(), true);
        }

        if (!s.Contains('.')) return null;
        return (s, false);
    }

    private static (List<string> Domains, List<string> Ips) PartitionDomainAndIpRules(IEnumerable<string>? entries)
    {
        var domains = new List<string>();
        var ips = new List<string>();
        var seenDom = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var seenIp = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        if (entries == null) return (domains, ips);

        foreach (var raw in entries)
        {
            var parsed = NormalizeUserRuleInput(raw);
            if (parsed == null) continue;

            if (parsed.Value.IsIpOrCidr)
            {
                if (seenIp.Add(parsed.Value.Normalized))
                    ips.Add(parsed.Value.Normalized);
            }
            else
            {
                var val = parsed.Value.Normalized;
                var xrayExpr = (val.StartsWith("domain:") || val.StartsWith("full:") || val.StartsWith("keyword:"))
                    ? val
                    : $"domain:{val}";
                if (seenDom.Add(xrayExpr))
                    domains.Add(xrayExpr);
            }
        }

        return (domains, ips);
    }

    private static Dictionary<string, object> BuildDnsSection(
        ServerNode node,
        string localDnsIp,
        bool bypassIran,
        bool hasGeoSite,
        List<string> userDirectDomains)
    {
        var dnsServers = new List<object>
        {
            "tcp://1.1.1.1",
            "tcp://8.8.8.8"
        };

        var directDnsDomains = new List<string>();
        var serverHostClean = (node.Host ?? string.Empty).Trim().Trim('[', ']');
        if (!string.IsNullOrWhiteSpace(serverHostClean) && !IPAddress.TryParse(serverHostClean, out _))
        {
            directDnsDomains.Add($"full:{serverHostClean}");
        }

        if (userDirectDomains.Count > 0)
        {
            directDnsDomains.AddRange(userDirectDomains);
        }

        if (bypassIran)
        {
            if (hasGeoSite) directDnsDomains.Add("geosite:category-ir");
            directDnsDomains.AddRange(BuiltInIranDomains);
        }

        if (directDnsDomains.Count > 0)
        {
            dnsServers.Add(new Dictionary<string, object>
            {
                ["address"] = localDnsIp,
                ["domains"] = directDnsDomains.Distinct(StringComparer.OrdinalIgnoreCase).ToList(),
                ["skipFallback"] = true
            });
        }

        dnsServers.Add("localhost");

        return new Dictionary<string, object>
        {
            ["servers"] = dnsServers,
            ["queryStrategy"] = "UseIPv4"
        };
    }

    private static List<object> BuildInboundsSection(
        int socksPort,
        int httpPort,
        int directSocksPort,
        int directHttpPort)
    {
        // routeOnly=true lets Xray sniff SNI/HTTP Host for domain/Iran routing
        // without rewriting destination packets — essential for raw Discord Voice/WebRTC UDP & DTLS/SRTP!
        var sniffing = new Dictionary<string, object>
        {
            ["enabled"] = true,
            ["destOverride"] = new[] { "http", "tls", "quic" },
            ["routeOnly"] = true
        };

        var inbounds = new List<object>
        {
            new Dictionary<string, object>
            {
                ["tag"] = "proxy-socks",
                ["listen"] = "127.0.0.1",
                ["port"] = socksPort,
                ["protocol"] = "socks",
                ["settings"] = new Dictionary<string, object>
                {
                    ["auth"] = "noauth",
                    ["udp"] = true,
                    ["ip"] = "127.0.0.1",
                    ["userLevel"] = 0
                },
                ["sniffing"] = sniffing
            },
            new Dictionary<string, object>
            {
                ["tag"] = "proxy-http",
                ["listen"] = "127.0.0.1",
                ["port"] = httpPort,
                ["protocol"] = "http",
                ["settings"] = new Dictionary<string, object>
                {
                    ["userLevel"] = 0
                },
                ["sniffing"] = sniffing
            }
        };

        if (directSocksPort > 0 && directHttpPort > 0)
        {
            inbounds.Add(new Dictionary<string, object>
            {
                ["tag"] = "direct-socks",
                ["listen"] = "127.0.0.1",
                ["port"] = directSocksPort,
                ["protocol"] = "socks",
                ["settings"] = new Dictionary<string, object>
                {
                    ["auth"] = "noauth",
                    ["udp"] = true,
                    ["userLevel"] = 0
                }
            });
            inbounds.Add(new Dictionary<string, object>
            {
                ["tag"] = "direct-http",
                ["listen"] = "127.0.0.1",
                ["port"] = directHttpPort,
                ["protocol"] = "http",
                ["settings"] = new Dictionary<string, object>
                {
                    ["userLevel"] = 0
                }
            });
        }

        return inbounds;
    }

    private static List<object> BuildOutboundsSection(Dictionary<string, object> proxyOutbound)
    {
        return
        [
            proxyOutbound,
            new Dictionary<string, object>
            {
                ["tag"] = "direct",
                ["protocol"] = "freedom",
                ["settings"] = new Dictionary<string, object>
                {
                    ["domainStrategy"] = "UseIPv4"
                }
            },
            new Dictionary<string, object>
            {
                ["tag"] = "block",
                ["protocol"] = "blackhole",
                ["settings"] = new Dictionary<string, object>()
            }
        ];
    }

    private static Dictionary<string, object> BuildRoutingSection(
        string localDnsIp,
        bool bypassIran,
        bool adBlockEnabled,
        bool hasGeoIp,
        bool hasGeoSite,
        bool hasDualDirectInbounds,
        List<string> userDirectDomains,
        List<string> userDirectIps,
        List<string> userProxyDomains,
        List<string> userProxyIps)
    {
        var rules = new List<object>();

        // 1. Per-App Split Tunneling bypass: traffic routed to direct-* inbounds always exits directly!
        if (hasDualDirectInbounds)
        {
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["inboundTag"] = new[] { "direct-socks", "direct-http" },
                ["outboundTag"] = "direct"
            });
        }

        // 2. Physical DNS + Private LAN ranges always go direct
        rules.Add(new Dictionary<string, object>
        {
            ["type"] = "field",
            ["ip"] = new[] { localDnsIp },
            ["outboundTag"] = "direct"
        });
        rules.Add(new Dictionary<string, object>
        {
            ["type"] = "field",
            ["ip"] = hasGeoIp ? new[] { "geoip:private" } : PrivateIpCidrs,
            ["outboundTag"] = "direct"
        });

        // 3. Explicit user-defined Direct domains & IPs (always bypass VPN)
        if (userDirectDomains.Count > 0)
        {
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["domain"] = userDirectDomains,
                ["outboundTag"] = "direct"
            });
        }
        if (userDirectIps.Count > 0)
        {
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["ip"] = userDirectIps,
                ["outboundTag"] = "direct"
            });
        }

        // 4. Explicit user-defined Proxy domains & IPs (override Iran auto-bypass when needed!)
        if (userProxyDomains.Count > 0)
        {
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["domain"] = userProxyDomains,
                ["outboundTag"] = "proxy"
            });
        }
        if (userProxyIps.Count > 0)
        {
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["ip"] = userProxyIps,
                ["outboundTag"] = "proxy"
            });
        }

        // 4.5. Ad Blocker & Trackers (blocks ads/trackers cleanly without breaking YouTube/Instagram content)
        if (adBlockEnabled)
        {
            var adDomains = new List<string>(BuiltInAdBlockDomains);
            if (hasGeoSite) adDomains.Insert(0, "geosite:category-ads-all");
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["domain"] = adDomains,
                ["outboundTag"] = "block"
            });
        }

        // 5. Auto-Bypass Iranian sites & IPs
        if (bypassIran)
        {
            var iranDomains = new List<string>(BuiltInIranDomains);
            if (hasGeoSite) iranDomains.Insert(0, "geosite:category-ir");
            rules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["domain"] = iranDomains,
                ["outboundTag"] = "direct"
            });

            if (hasGeoIp)
            {
                rules.Add(new Dictionary<string, object>
                {
                    ["type"] = "field",
                    ["ip"] = new[] { "geoip:ir" },
                    ["outboundTag"] = "direct"
                });
            }
        }

        var needsIpLookup = bypassIran || userDirectIps.Count > 0 || userProxyIps.Count > 0;
        return new Dictionary<string, object>
        {
            ["domainStrategy"] = needsIpLookup ? "IPIfNonMatch" : "AsIs",
            ["rules"] = rules
        };
    }

    private static Dictionary<string, object> BuildProxyOutbound(ServerNode node, string? resolvedServerIp)
    {
        var uriStr = (node.RawUri ?? string.Empty).Trim();
        if (uriStr.StartsWith("vless://", StringComparison.OrdinalIgnoreCase))
            return BuildVlessOutbound(uriStr, resolvedServerIp);
        if (uriStr.StartsWith("trojan://", StringComparison.OrdinalIgnoreCase))
            return BuildTrojanOutbound(uriStr, resolvedServerIp);
        if (uriStr.StartsWith("vmess://", StringComparison.OrdinalIgnoreCase))
            return BuildVmessOutbound(uriStr, resolvedServerIp);
        if (uriStr.StartsWith("ss://", StringComparison.OrdinalIgnoreCase))
            return BuildShadowsocksOutbound(uriStr, resolvedServerIp);

        throw new NotSupportedException($"پروتکل {node.Protocol} توسط هسته Xray-core پشتیبانی نمی‌شود.");
    }

    private static Dictionary<string, object> BuildVlessOutbound(string uriStr, string? resolvedServerIp)
    {
        var uri = new Uri(StripFragment(uriStr));
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var uuid = Uri.UnescapeDataString(uri.UserInfo).Trim();
        var originalHost = uri.Host.Trim('[', ']');
        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        var port = uri.Port > 0 ? uri.Port : 443;

        var encryption = qs.GetValueOrDefault("encryption", "none").Trim();
        if (string.IsNullOrWhiteSpace(encryption)) encryption = "none";

        var network = NormalizeNetwork(qs.GetValueOrDefault("type", "raw"));
        var security = NormalizeSecurity(qs.GetValueOrDefault("security", "none"), defaultSecurity: "none");
        var flow = qs.GetValueOrDefault("flow", string.Empty).Trim();

        var settings = new Dictionary<string, object>
        {
            ["address"] = connectHost,
            ["port"] = port,
            ["id"] = uuid,
            ["encryption"] = encryption
        };

        if (!string.IsNullOrWhiteSpace(flow) &&
            !string.Equals(flow, "none", StringComparison.OrdinalIgnoreCase) &&
            network == "raw" &&
            security is "tls" or "reality")
        {
            settings["flow"] = flow;
        }

        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "vless",
            ["settings"] = settings,
            ["streamSettings"] = BuildStreamSettings(qs, originalHost, defaultSecurity: "none")
        };
    }

    private static Dictionary<string, object> BuildTrojanOutbound(string uriStr, string? resolvedServerIp)
    {
        var uri = new Uri(StripFragment(uriStr));
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var password = Uri.UnescapeDataString(uri.UserInfo);
        var originalHost = uri.Host.Trim('[', ']');
        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        var port = uri.Port > 0 ? uri.Port : 443;

        var settings = new Dictionary<string, object>
        {
            ["address"] = connectHost,
            ["port"] = port,
            ["password"] = password
        };

        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "trojan",
            ["settings"] = settings,
            ["streamSettings"] = BuildStreamSettings(qs, originalHost, defaultSecurity: "tls")
        };
    }

    private static Dictionary<string, object> BuildVmessOutbound(string uriStr, string? resolvedServerIp)
    {
        var payload = uriStr["vmess://".Length..].Trim();
        var json = ProxyLinkParser.DecodeBase64Flexible(payload)
            ?? throw new InvalidOperationException("Invalid VMess base64 payload");

        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;

        string GetS(string k, string def = "") =>
            root.TryGetProperty(k, out var v)
                ? (v.ValueKind == JsonValueKind.String ? (v.GetString() ?? def) : v.ToString())
                : def;

        var originalHost = GetS("add").Trim();
        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        var port = int.TryParse(GetS("port", "443"), out var p) && p > 0 ? p : 443;
        var uuid = GetS("id").Trim();

        var scy = GetS("scy", "auto").Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(scy) || scy is "none" or "zero" or "plain")
        {
            scy = "auto";
        }

        var net = GetS("net", "raw").Trim().ToLowerInvariant();
        var headerType = GetS("type", "none").Trim().ToLowerInvariant();
        var tlsVal = GetS("tls").Trim().ToLowerInvariant();

        var qs = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
        {
            ["type"] = net,
            ["headerType"] = headerType,
            ["host"] = GetS("host"),
            ["path"] = GetS("path", "/"),
            ["serviceName"] = GetS("path", string.Empty),
            ["security"] = tlsVal == "tls" ? "tls" : "none",
            ["sni"] = GetS("sni"),
            ["fp"] = GetS("fp"),
            ["alpn"] = GetS("alpn")
        };

        var settings = new Dictionary<string, object>
        {
            ["address"] = connectHost,
            ["port"] = port,
            ["id"] = uuid,
            ["security"] = scy
        };

        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "vmess",
            ["settings"] = settings,
            ["streamSettings"] = BuildStreamSettings(qs, originalHost, defaultSecurity: "none")
        };
    }

    private static Dictionary<string, object> BuildShadowsocksOutbound(string uriStr, string? resolvedServerIp)
    {
        var withoutScheme = uriStr["ss://".Length..];
        var hashIdx = withoutScheme.IndexOf('#');
        var mainPart = hashIdx >= 0 ? withoutScheme[..hashIdx] : withoutScheme;

        string method;
        string password;
        string originalHost;
        int port;

        if (mainPart.Contains('@'))
        {
            var atIdx = mainPart.IndexOf('@');
            var userInfoRaw = mainPart[..atIdx];
            var afterAt = mainPart[(atIdx + 1)..].Split(['?', '/'], 2)[0];
            if (!ProxyLinkParser.TrySplitHostPort(afterAt, out originalHost, out port))
                throw new InvalidOperationException("Invalid Shadowsocks host:port");

            var decodedUser = userInfoRaw.Contains(':')
                ? Uri.UnescapeDataString(userInfoRaw)
                : (ProxyLinkParser.DecodeBase64Flexible(userInfoRaw) ?? Uri.UnescapeDataString(userInfoRaw));

            var colon = decodedUser.IndexOf(':');
            if (colon <= 0) throw new InvalidOperationException("Invalid Shadowsocks credentials");
            method = decodedUser[..colon].Trim();
            password = decodedUser[(colon + 1)..];
        }
        else
        {
            var decoded = ProxyLinkParser.DecodeBase64Flexible(mainPart)
                ?? throw new InvalidOperationException("Invalid Shadowsocks base64");
            var atIdx = decoded.LastIndexOf('@');
            if (atIdx <= 0) throw new InvalidOperationException("Invalid Shadowsocks URI");
            var userPart = decoded[..atIdx];
            var hostPort = decoded[(atIdx + 1)..];
            if (!ProxyLinkParser.TrySplitHostPort(hostPort, out originalHost, out port))
                throw new InvalidOperationException("Invalid Shadowsocks host:port");
            var colon = userPart.IndexOf(':');
            if (colon <= 0) throw new InvalidOperationException("Invalid Shadowsocks credentials");
            method = userPart[..colon].Trim();
            password = userPart[(colon + 1)..];
        }

        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "shadowsocks",
            ["settings"] = new Dictionary<string, object>
            {
                ["address"] = connectHost,
                ["port"] = port,
                ["method"] = method,
                ["password"] = password,
                ["uot"] = true
            }
        };
    }

    private static Dictionary<string, object> BuildStreamSettings(
        Dictionary<string, string> qs,
        string originalHost,
        string defaultSecurity)
    {
        var network = NormalizeNetwork(qs.GetValueOrDefault("type", "raw"));
        var security = NormalizeSecurity(qs.GetValueOrDefault("security", defaultSecurity), defaultSecurity);

        var stream = new Dictionary<string, object>
        {
            ["network"] = network,
            ["security"] = security
        };

        var headerHost = qs.GetValueOrDefault("host", string.Empty).Trim();
        var sni = qs.GetValueOrDefault("sni", string.Empty).Trim();
        if (string.IsNullOrWhiteSpace(sni))
        {
            sni = !string.IsNullOrWhiteSpace(headerHost) ? headerHost : originalHost;
        }
        if (string.IsNullOrWhiteSpace(headerHost))
        {
            if (!string.IsNullOrWhiteSpace(sni) && !IPAddress.TryParse(sni, out _)) headerHost = sni;
            else if (!IPAddress.TryParse(originalHost, out _)) headerHost = originalHost;
        }

        var path = qs.GetValueOrDefault("path", "/");
        if (string.IsNullOrWhiteSpace(path)) path = "/";

        if (security == "tls")
        {
            var tls = new Dictionary<string, object>
            {
                ["serverName"] = sni
            };

            var fp = NormalizeXrayFingerprint(qs.GetValueOrDefault("fp", string.Empty));
            if (!string.IsNullOrWhiteSpace(fp))
            {
                tls["fingerprint"] = fp;
            }

            var pcs = qs.GetValueOrDefault("pcs", string.Empty).Trim();
            if (!string.IsNullOrWhiteSpace(pcs))
            {
                tls["pinnedPeerCertSha256"] = pcs;
            }
            var vcn = qs.GetValueOrDefault("vcn", string.Empty).Trim();
            if (!string.IsNullOrWhiteSpace(vcn))
            {
                tls["verifyPeerCertByName"] = vcn;
            }

            var alpnRaw = qs.GetValueOrDefault("alpn", string.Empty).Trim();
            if (!string.IsNullOrWhiteSpace(alpnRaw))
            {
                var parsedAlpn = alpnRaw.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                if (parsedAlpn.Length > 0)
                {
                    tls["alpn"] = parsedAlpn;
                }
            }
            else if (network is "ws" or "httpupgrade")
            {
                tls["alpn"] = new[] { "http/1.1" };
            }
            else if (network == "grpc")
            {
                tls["alpn"] = new[] { "h2" };
            }

            stream["tlsSettings"] = tls;
        }
        else if (security == "reality")
        {
            var fp = NormalizeXrayFingerprint(qs.GetValueOrDefault("fp", "chrome"));
            if (string.IsNullOrWhiteSpace(fp)) fp = "chrome";

            var reality = new Dictionary<string, object>
            {
                ["serverName"] = sni,
                ["fingerprint"] = fp,
                ["publicKey"] = qs.GetValueOrDefault("pbk", string.Empty).Trim(),
                ["shortId"] = qs.GetValueOrDefault("sid", string.Empty).Trim(),
                ["spiderX"] = qs.GetValueOrDefault("spx", "/").Trim()
            };

            var pqv = qs.GetValueOrDefault("pqv", string.Empty).Trim();
            if (!string.IsNullOrWhiteSpace(pqv))
            {
                reality["mldsa65Verify"] = pqv;
            }

            stream["realitySettings"] = reality;
        }

        switch (network)
        {
            case "raw":
                var headerType = qs.GetValueOrDefault("headerType", "none").Trim().ToLowerInvariant();
                if (headerType == "http")
                {
                    var hostArr = !string.IsNullOrWhiteSpace(headerHost)
                        ? headerHost.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                        : new[] { originalHost };

                    stream["rawSettings"] = new Dictionary<string, object>
                    {
                        ["header"] = new Dictionary<string, object>
                        {
                            ["type"] = "http",
                            ["request"] = new Dictionary<string, object>
                            {
                                ["version"] = "1.1",
                                ["method"] = "GET",
                                ["path"] = new[] { path },
                                ["headers"] = new Dictionary<string, object>
                                {
                                    ["Host"] = hostArr,
                                    ["User-Agent"] = new[]
                                    {
                                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                    },
                                    ["Accept-Encoding"] = new[] { "gzip, deflate" },
                                    ["Connection"] = new[] { "keep-alive" },
                                    ["Pragma"] = "no-cache"
                                }
                            }
                        }
                    };
                }
                break;

            case "ws":
                var ws = new Dictionary<string, object>
                {
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(headerHost))
                {
                    ws["host"] = headerHost;
                }
                stream["wsSettings"] = ws;
                break;

            case "xhttp":
                var mode = qs.GetValueOrDefault("mode", "auto").Trim();
                if (string.IsNullOrWhiteSpace(mode)) mode = "auto";
                var xhttp = new Dictionary<string, object>
                {
                    ["path"] = path,
                    ["mode"] = mode
                };
                if (!string.IsNullOrWhiteSpace(headerHost))
                {
                    xhttp["host"] = headerHost;
                }
                var extraRaw = qs.GetValueOrDefault("extra", string.Empty).Trim();
                if (!string.IsNullOrWhiteSpace(extraRaw) && extraRaw.StartsWith('{'))
                {
                    try
                    {
                        using var extraDoc = JsonDocument.Parse(extraRaw);
                        if (extraDoc.RootElement.ValueKind == JsonValueKind.Object)
                        {
                            xhttp["extra"] = extraDoc.RootElement.Clone();
                        }
                    }
                    catch { }
                }
                stream["xhttpSettings"] = xhttp;
                break;

            case "grpc":
                var svc = qs.GetValueOrDefault("serviceName", path.TrimStart('/'));
                var grpc = new Dictionary<string, object>
                {
                    ["serviceName"] = svc,
                    ["multiMode"] = string.Equals(qs.GetValueOrDefault("mode", string.Empty), "multi", StringComparison.OrdinalIgnoreCase)
                };
                var authority = qs.GetValueOrDefault("authority", string.Empty).Trim();
                if (!string.IsNullOrWhiteSpace(authority))
                {
                    grpc["authority"] = authority;
                }
                stream["grpcSettings"] = grpc;
                break;

            case "httpupgrade":
                var hu = new Dictionary<string, object>
                {
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(headerHost))
                {
                    hu["host"] = headerHost;
                }
                stream["httpupgradeSettings"] = hu;
                break;

            case "kcp":
                var kcp = new Dictionary<string, object>
                {
                    ["header"] = new Dictionary<string, object>
                    {
                        ["type"] = qs.GetValueOrDefault("headerType", "none").Trim()
                    }
                };
                var seed = qs.GetValueOrDefault("seed", string.Empty).Trim();
                if (!string.IsNullOrWhiteSpace(seed))
                {
                    kcp["seed"] = seed;
                }
                stream["kcpSettings"] = kcp;
                break;
        }

        return stream;
    }

    private static string NormalizeNetwork(string rawType)
    {
        return (rawType ?? string.Empty).Trim().ToLowerInvariant() switch
        {
            "" or "raw" or "tcp" => "raw",
            "ws" or "websocket" => "ws",
            "xhttp" or "splithttp" => "xhttp",
            "grpc" => "grpc",
            "httpupgrade" => "httpupgrade",
            "kcp" or "mkcp" => "kcp",
            _ => "raw"
        };
    }

    private static string NormalizeSecurity(string rawSecurity, string defaultSecurity)
    {
        var sec = (rawSecurity ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(sec)) sec = defaultSecurity;
        return sec is "tls" or "reality" ? sec : "none";
    }

    private static string ResolveConnectAddress(string originalHost, string? resolvedServerIp)
    {
        if (IsValidPublicIpv4(resolvedServerIp) && !IPAddress.TryParse(originalHost, out _))
        {
            return resolvedServerIp!.Trim();
        }
        return originalHost;
    }

    private static string StripFragment(string uriStr)
    {
        var idx = uriStr.IndexOf('#');
        return idx >= 0 ? uriStr[..idx] : uriStr;
    }

    private static string NormalizeXrayFingerprint(string raw)
    {
        var fp = (raw ?? string.Empty).Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(fp) || fp == "none") return string.Empty;
        return fp switch
        {
            "chrome" or "firefox" or "safari" or "ios" or "android" or "edge" or "360" or "qq" or "random" or "randomized" => fp,
            _ => "chrome"
        };
    }

    private static bool IsValidDnsIpv4(string? candidate)
    {
        if (string.IsNullOrWhiteSpace(candidate)) return false;
        return IPAddress.TryParse(candidate.Trim(), out var ip) &&
               ip.AddressFamily == AddressFamily.InterNetwork &&
               !IPAddress.IsLoopback(ip) &&
               !ip.Equals(IPAddress.Any);
    }

    private static bool IsValidPublicIpv4(string? candidate)
    {
        if (string.IsNullOrWhiteSpace(candidate)) return false;
        if (!IPAddress.TryParse(candidate.Trim(), out var ip) || ip.AddressFamily != AddressFamily.InterNetwork)
            return false;
        var b = ip.GetAddressBytes();
        if (b[0] is 0 or 10 or 127) return false;
        if (b[0] == 169 && b[1] == 254) return false;
        if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return false;
        if (b[0] == 192 && b[1] == 168) return false;
        if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return false;
        if (b[0] == 198 && b[1] is 18 or 19) return false;
        return true;
    }
}
