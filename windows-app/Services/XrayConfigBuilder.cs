using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text.Encodings.Web;
using System.Text.Json;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

/// <summary>
/// Builds an official Xray-core (v2rayN / v2rayNG parity) JSON configuration for Windows.
/// Supports VLESS (TCP / xtls-rprx-vision / Reality / WS / gRPC / HTTPUpgrade / native XHTTP &amp; SplitHTTP),
/// VMess, Trojan, and Shadowsocks identically to v2rayN and Android v2rayNG.
/// </summary>
public static class XrayConfigBuilder
{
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

    public static bool SupportsXray(ServerNode node)
    {
        var raw = (node.RawUri ?? string.Empty).Trim().ToLowerInvariant();
        return raw.StartsWith("vless://", StringComparison.Ordinal) ||
               raw.StartsWith("vmess://", StringComparison.Ordinal) ||
               raw.StartsWith("trojan://", StringComparison.Ordinal) ||
               raw.StartsWith("ss://", StringComparison.Ordinal);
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
        bool useGeoAssets = true)
    {
        var proxyOutbound = BuildProxyOutbound(node, resolvedServerIp);
        var hasGeoIp = useGeoAssets && File.Exists(Path.Combine(coreDir, "geoip.dat"));
        var hasGeoSite = useGeoAssets && File.Exists(Path.Combine(coreDir, "geosite.dat"));
        var localDnsIp = IsValidIpv4(physicalDnsIp) ? physicalDnsIp!.Trim() : "223.5.5.5";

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
                ["domains"] = directDnsDomains,
                ["skipFallback"] = true
            });
        }
        dnsServers.Add("localhost");

        var routingRules = new List<object>
        {
            new Dictionary<string, object>
            {
                ["type"] = "field",
                ["inboundTag"] = new[] { "api-in" },
                ["outboundTag"] = "api"
            },
            new Dictionary<string, object>
            {
                ["type"] = "field",
                ["ip"] = new[] { localDnsIp },
                ["outboundTag"] = "direct"
            },
            new Dictionary<string, object>
            {
                ["type"] = "field",
                ["ip"] = hasGeoIp ? new[] { "geoip:private" } : PrivateIpCidrs,
                ["outboundTag"] = "direct"
            }
        };

        if (bypassIran)
        {
            var iranDomains = new List<string>(BuiltInIranDomains);
            if (hasGeoSite) iranDomains.Insert(0, "geosite:category-ir");
            routingRules.Add(new Dictionary<string, object>
            {
                ["type"] = "field",
                ["domain"] = iranDomains,
                ["outboundTag"] = "direct"
            });

            if (hasGeoIp)
            {
                routingRules.Add(new Dictionary<string, object>
                {
                    ["type"] = "field",
                    ["ip"] = new[] { "geoip:ir" },
                    ["outboundTag"] = "direct"
                });
            }
        }

        var sniffing = new Dictionary<string, object>
        {
            ["enabled"] = true,
            ["destOverride"] = new[] { "http", "tls", "quic" },
            ["routeOnly"] = false
        };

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
            ["dns"] = new Dictionary<string, object>
            {
                ["servers"] = dnsServers,
                ["queryStrategy"] = "UseIPv4"
            },
            ["inbounds"] = new List<object>
            {
                new Dictionary<string, object>
                {
                    ["tag"] = "socks-in",
                    ["listen"] = "127.0.0.1",
                    ["port"] = socksPort,
                    ["protocol"] = "socks",
                    ["settings"] = new Dictionary<string, object>
                    {
                        ["auth"] = "noauth",
                        ["udp"] = true,
                        ["userLevel"] = 0
                    },
                    ["sniffing"] = sniffing
                },
                new Dictionary<string, object>
                {
                    ["tag"] = "http-in",
                    ["listen"] = "127.0.0.1",
                    ["port"] = httpPort,
                    ["protocol"] = "http",
                    ["settings"] = new Dictionary<string, object>
                    {
                        ["userLevel"] = 0
                    },
                    ["sniffing"] = sniffing
                },
                new Dictionary<string, object>
                {
                    ["tag"] = "api-in",
                    ["listen"] = "127.0.0.1",
                    ["port"] = apiPort,
                    ["protocol"] = "dokodemo-door",
                    ["settings"] = new Dictionary<string, object>
                    {
                        ["address"] = "127.0.0.1"
                    }
                }
            },
            ["outbounds"] = new List<object>
            {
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
            },
            ["routing"] = new Dictionary<string, object>
            {
                ["domainStrategy"] = bypassIran ? "IPIfNonMatch" : "AsIs",
                ["rules"] = routingRules
            }
        };

        return JsonSerializer.Serialize(config, new JsonSerializerOptions
        {
            WriteIndented = true,
            Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping
        });
    }

    private static Dictionary<string, object> BuildProxyOutbound(ServerNode node, string? resolvedServerIp)
    {
        var uriStr = node.RawUri.Trim();
        var lower = uriStr.ToLowerInvariant();
        if (lower.StartsWith("vless://", StringComparison.Ordinal)) return BuildVlessOutbound(uriStr, resolvedServerIp);
        if (lower.StartsWith("trojan://", StringComparison.Ordinal)) return BuildTrojanOutbound(uriStr, resolvedServerIp);
        if (lower.StartsWith("vmess://", StringComparison.Ordinal)) return BuildVmessOutbound(uriStr, resolvedServerIp);
        if (lower.StartsWith("ss://", StringComparison.Ordinal)) return BuildShadowsocksOutbound(uriStr, resolvedServerIp);
        throw new NotSupportedException($"Protocol not supported by Xray: {node.Protocol}");
    }

    private static string ResolveConnectAddress(string originalHost, string? resolvedServerIp)
    {
        if (IsValidIpv4(resolvedServerIp) && !IPAddress.TryParse(originalHost, out _))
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

    private static Dictionary<string, object> BuildVlessOutbound(string uriStr, string? resolvedServerIp)
    {
        var uri = new Uri(StripFragment(uriStr));
        var qs = ProxyLinkParser.ParseQuery(uri.Query);
        var uuid = Uri.UnescapeDataString(uri.UserInfo);
        var originalHost = uri.Host.Trim('[', ']');
        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        var port = uri.Port > 0 ? uri.Port : 443;

        var encryption = qs.GetValueOrDefault("encryption", "none").Trim();
        if (string.IsNullOrWhiteSpace(encryption)) encryption = "none";
        var flow = qs.GetValueOrDefault("flow", string.Empty).Trim();

        var userObj = new Dictionary<string, object>
        {
            ["id"] = uuid,
            ["encryption"] = encryption,
            ["level"] = 0
        };
        if (!string.IsNullOrWhiteSpace(flow) && !string.Equals(flow, "none", StringComparison.OrdinalIgnoreCase))
        {
            userObj["flow"] = flow;
        }

        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "vless",
            ["settings"] = new Dictionary<string, object>
            {
                ["vnext"] = new[]
                {
                    new Dictionary<string, object>
                    {
                        ["address"] = connectHost,
                        ["port"] = port,
                        ["users"] = new[] { userObj }
                    }
                }
            },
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

        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "trojan",
            ["settings"] = new Dictionary<string, object>
            {
                ["servers"] = new[]
                {
                    new Dictionary<string, object>
                    {
                        ["address"] = connectHost,
                        ["port"] = port,
                        ["password"] = password,
                        ["level"] = 0
                    }
                }
            },
            ["streamSettings"] = BuildStreamSettings(qs, originalHost, defaultSecurity: "tls")
        };
    }

    private static Dictionary<string, object> BuildVmessOutbound(string uriStr, string? resolvedServerIp)
    {
        var payload = uriStr["vmess://".Length..].Trim();
        var json = ProxyLinkParser.DecodeBase64Flexible(payload)
            ?? throw new InvalidOperationException("Invalid VMess payload");
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;

        string GetS(string k, string def = "") =>
            root.TryGetProperty(k, out var v) ? (v.ValueKind == JsonValueKind.String ? (v.GetString() ?? def) : v.ToString()) : def;

        var originalHost = GetS("add").Trim();
        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        var port = int.TryParse(GetS("port", "443"), out var p) && p > 0 ? p : 443;
        var uuid = GetS("id").Trim();
        var aid = int.TryParse(GetS("aid", "0"), out var a) ? a : 0;
        var scy = GetS("scy", "auto").Trim();
        if (string.IsNullOrWhiteSpace(scy)) scy = "auto";
        var net = GetS("net", "tcp").Trim().ToLowerInvariant();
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
            ["alpn"] = GetS("alpn"),
            ["allowInsecure"] = tlsVal == "tls" ? "1" : "0"
        };

        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "vmess",
            ["settings"] = new Dictionary<string, object>
            {
                ["vnext"] = new[]
                {
                    new Dictionary<string, object>
                    {
                        ["address"] = connectHost,
                        ["port"] = port,
                        ["users"] = new[]
                        {
                            new Dictionary<string, object>
                            {
                                ["id"] = uuid,
                                ["alterId"] = aid,
                                ["security"] = scy,
                                ["level"] = 0
                            }
                        }
                    }
                }
            },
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
            if (!ProxyLinkParser.TrySplitHostPort(hostPort, out originalHost, out port))
                throw new InvalidOperationException("Invalid Shadowsocks host:port");
            var colon = userPart.IndexOf(':');
            method = userPart[..colon];
            password = userPart[(colon + 1)..];
        }

        var connectHost = ResolveConnectAddress(originalHost, resolvedServerIp);
        return new Dictionary<string, object>
        {
            ["tag"] = "proxy",
            ["protocol"] = "shadowsocks",
            ["settings"] = new Dictionary<string, object>
            {
                ["servers"] = new[]
                {
                    new Dictionary<string, object>
                    {
                        ["address"] = connectHost,
                        ["port"] = port,
                        ["method"] = method,
                        ["password"] = password,
                        ["uot"] = true,
                        ["level"] = 0
                    }
                }
            }
        };
    }

    private static Dictionary<string, object> BuildStreamSettings(
        Dictionary<string, string> qs,
        string originalHost,
        string defaultSecurity)
    {
        var rawType = qs.GetValueOrDefault("type", "tcp").Trim().ToLowerInvariant();
        var network = rawType switch
        {
            "" or "raw" or "tcp" => "tcp",
            "ws" => "ws",
            "grpc" => "grpc",
            "httpupgrade" => "httpupgrade",
            "xhttp" or "splithttp" => "xhttp",
            "h2" or "http" => "h2",
            "kcp" => "kcp",
            _ => "tcp"
        };

        var security = qs.GetValueOrDefault("security", defaultSecurity).Trim().ToLowerInvariant();
        if (security is not ("tls" or "reality")) security = "none";

        var stream = new Dictionary<string, object>
        {
            ["network"] = network,
            ["security"] = security
        };

        var headerHost = qs.GetValueOrDefault("host", string.Empty).Trim();
        var sni = qs.GetValueOrDefault("sni", string.Empty).Trim();
        if (string.IsNullOrWhiteSpace(sni)) sni = !string.IsNullOrWhiteSpace(headerHost) ? headerHost : originalHost;
        if (string.IsNullOrWhiteSpace(headerHost))
        {
            if (!string.IsNullOrWhiteSpace(sni) && !IPAddress.TryParse(sni, out _)) headerHost = sni;
            else if (!IPAddress.TryParse(originalHost, out _)) headerHost = originalHost;
        }

        var path = qs.GetValueOrDefault("path", "/");
        if (string.IsNullOrWhiteSpace(path)) path = "/";

        if (security == "tls")
        {
            var insecureRaw = qs.GetValueOrDefault("allowInsecure", qs.GetValueOrDefault("insecure", "0")).Trim();
            var allowInsecure = insecureRaw == "1" || string.Equals(insecureRaw, "true", StringComparison.OrdinalIgnoreCase);

            var tls = new Dictionary<string, object>
            {
                ["serverName"] = sni,
                ["allowInsecure"] = allowInsecure
            };

            var fp = NormalizeXrayFingerprint(qs.GetValueOrDefault("fp", string.Empty));
            if (!string.IsNullOrWhiteSpace(fp))
            {
                tls["fingerprint"] = fp;
            }

            if (network is "ws" or "httpupgrade")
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
            stream["realitySettings"] = reality;
        }

        switch (network)
        {
            case "tcp":
                var headerType = qs.GetValueOrDefault("headerType", "none").Trim().ToLowerInvariant();
                if (headerType == "http")
                {
                    var hostArr = !string.IsNullOrWhiteSpace(headerHost)
                        ? headerHost.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                        : new[] { originalHost };
                    stream["tcpSettings"] = new Dictionary<string, object>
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
                                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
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
                    ws["headers"] = new Dictionary<string, string> { ["Host"] = headerHost };
                }
                stream["wsSettings"] = ws;
                break;

            case "grpc":
                var svc = qs.GetValueOrDefault("serviceName", path.TrimStart('/'));
                var grpc = new Dictionary<string, object>
                {
                    ["serviceName"] = svc,
                    ["multiMode"] = string.Equals(qs.GetValueOrDefault("mode", string.Empty), "multi", StringComparison.OrdinalIgnoreCase)
                };
                var authority = qs.GetValueOrDefault("authority", string.Empty).Trim();
                if (!string.IsNullOrWhiteSpace(authority)) grpc["authority"] = authority;
                stream["grpcSettings"] = grpc;
                break;

            case "httpupgrade":
                var hu = new Dictionary<string, object>
                {
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(headerHost)) hu["host"] = headerHost;
                stream["httpupgradeSettings"] = hu;
                break;

            case "xhttp":
                var xhttp = new Dictionary<string, object>
                {
                    ["path"] = path,
                    ["mode"] = qs.GetValueOrDefault("mode", "auto").Trim()
                };
                if (!string.IsNullOrWhiteSpace(headerHost)) xhttp["host"] = headerHost;
                stream["xhttpSettings"] = xhttp;
                break;

            case "h2":
                var h2 = new Dictionary<string, object>
                {
                    ["path"] = path
                };
                if (!string.IsNullOrWhiteSpace(headerHost))
                {
                    h2["host"] = headerHost.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                }
                stream["httpSettings"] = h2;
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
                if (!string.IsNullOrWhiteSpace(seed)) kcp["seed"] = seed;
                stream["kcpSettings"] = kcp;
                break;
        }

        return stream;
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

    private static bool IsValidIpv4(string? candidate)
    {
        if (string.IsNullOrWhiteSpace(candidate)) return false;
        return IPAddress.TryParse(candidate.Trim(), out var ip) &&
               ip.AddressFamily == AddressFamily.InterNetwork &&
               !IPAddress.IsLoopback(ip);
    }
}
