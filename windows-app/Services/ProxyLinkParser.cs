using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

public static class ProxyLinkParser
{
    public static List<ServerNode> DecodeSubscriptionBody(string rawBody)
    {
        var cleaned = (rawBody ?? string.Empty).Trim();
        if (string.IsNullOrEmpty(cleaned)) return new();

        var decoded = ContainsProxySchemes(cleaned) ? cleaned : (DecodeBase64Flexible(cleaned) ?? cleaned);
        var seen = new HashSet<string>(StringComparer.Ordinal);
        var result = new List<ServerNode>();

        foreach (var rawLine in decoded.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
        {
            var line = rawLine.Trim();
            if (string.IsNullOrEmpty(line)) continue;
            var node = ParseSingleNode(line);
            if (node == null || IsPanelPlaceholder(node)) continue;
            if (seen.Add(node.Id))
            {
                result.Add(node);
            }
        }
        return result;
    }

    private static bool ContainsProxySchemes(string text)
    {
        return text.Contains("vless://", StringComparison.OrdinalIgnoreCase) ||
               text.Contains("vmess://", StringComparison.OrdinalIgnoreCase) ||
               text.Contains("trojan://", StringComparison.OrdinalIgnoreCase) ||
               text.Contains("ss://", StringComparison.OrdinalIgnoreCase) ||
               text.Contains("hy2://", StringComparison.OrdinalIgnoreCase) ||
               text.Contains("hysteria2://", StringComparison.OrdinalIgnoreCase) ||
               text.Contains("tuic://", StringComparison.OrdinalIgnoreCase);
    }

    private static bool IsPanelPlaceholder(ServerNode node)
    {
        return node.RawUri.Contains("00000000-0000-0000-0000-000000000000@127.0.0.1", StringComparison.OrdinalIgnoreCase) ||
               (node.Host == "127.0.0.1" && (node.Remark.StartsWith("👤") || node.Remark.StartsWith("⚠️")));
    }

    public static ServerNode? ParseSingleNode(string uriStr)
    {
        var lower = uriStr.ToLowerInvariant();
        if (lower.StartsWith("vless://")) return ParseUriLike(uriStr, "VLESS", "none");
        if (lower.StartsWith("trojan://")) return ParseUriLike(uriStr, "TROJAN", "tls");
        if (lower.StartsWith("hy2://") || lower.StartsWith("hysteria2://")) return ParseUriLike(uriStr, "HYSTERIA2", "tls");
        if (lower.StartsWith("tuic://")) return ParseUriLike(uriStr, "TUIC", "tls");
        if (lower.StartsWith("vmess://")) return ParseVmess(uriStr);
        if (lower.StartsWith("ss://")) return ParseShadowsocks(uriStr);
        return null;
    }

    private static ServerNode? ParseUriLike(string uriStr, string protocol, string defaultSec)
    {
        try
        {
            var hashIdx = uriStr.IndexOf('#');
            var coreUri = hashIdx >= 0 ? uriStr[..hashIdx] : uriStr;
            var rawFragment = hashIdx >= 0 ? uriStr[(hashIdx + 1)..] : string.Empty;

            if (!Uri.TryCreate(coreUri, UriKind.Absolute, out var uri)) return null;
            var host = uri.Host.Trim('[', ']');
            if (string.IsNullOrWhiteSpace(host)) return null;
            var port = uri.Port > 0 ? uri.Port : 443;
            string fragment;
            try
            {
                fragment = string.IsNullOrWhiteSpace(rawFragment)
                    ? string.Empty
                    : Uri.UnescapeDataString(rawFragment).Trim();
            }
            catch
            {
                fragment = rawFragment.Trim();
            }
            var remark = string.IsNullOrWhiteSpace(fragment) ? $"{host}:{port}" : fragment;

            var qs = ParseQuery(uri.Query);
            var security = qs.TryGetValue("security", out var s) && !string.IsNullOrWhiteSpace(s) ? s.ToUpperInvariant() : defaultSec.ToUpperInvariant();
            var network = qs.TryGetValue("type", out var t) && !string.IsNullOrWhiteSpace(t) ? t.ToUpperInvariant() : (protocol is "HYSTERIA2" or "TUIC" ? "QUIC" : "TCP");

            return new ServerNode
            {
                Id = StableHash(uriStr),
                PinKey = BuildStablePinKey(protocol, host, port, remark),
                Remark = remark,
                Protocol = protocol,
                Host = host,
                Port = port,
                Security = security,
                Network = network,
                RawUri = uriStr
            };
        }
        catch
        {
            return null;
        }
    }

    private static ServerNode? ParseVmess(string uriStr)
    {
        try
        {
            var payload = uriStr["vmess://".Length..].Trim();
            var json = DecodeBase64Flexible(payload);
            if (string.IsNullOrWhiteSpace(json)) return null;
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            var host = GetStr(root, "add");
            if (string.IsNullOrWhiteSpace(host)) return null;
            var port = GetInt(root, "port", 443);
            var remark = GetStr(root, "ps");
            if (string.IsNullOrWhiteSpace(remark)) remark = $"{host}:{port}";
            var net = GetStr(root, "net");
            if (string.IsNullOrWhiteSpace(net)) net = "tcp";
            var tls = GetStr(root, "tls");
            if (string.IsNullOrWhiteSpace(tls)) tls = "none";

            return new ServerNode
            {
                Id = StableHash(uriStr),
                PinKey = BuildStablePinKey("VMESS", host, port, remark),
                Remark = remark,
                Protocol = "VMESS",
                Host = host,
                Port = port,
                Security = tls.ToUpperInvariant(),
                Network = net.ToUpperInvariant(),
                RawUri = uriStr
            };
        }
        catch
        {
            return null;
        }
    }

    private static ServerNode? ParseShadowsocks(string uriStr)
    {
        try
        {
            var withoutScheme = uriStr["ss://".Length..];
            var hashIdx = withoutScheme.IndexOf('#');
            var fragment = hashIdx >= 0 ? Uri.UnescapeDataString(withoutScheme[(hashIdx + 1)..]).Trim() : string.Empty;
            var mainPart = hashIdx >= 0 ? withoutScheme[..hashIdx] : withoutScheme;

            string host;
            int port;
            if (mainPart.Contains('@'))
            {
                var afterAt = mainPart[(mainPart.IndexOf('@') + 1)..];
                var hostPort = afterAt.Split(['?', '/'], 2)[0];
                if (!TrySplitHostPort(hostPort, out host, out port)) return null;
            }
            else
            {
                var decoded = DecodeBase64Flexible(mainPart);
                if (string.IsNullOrWhiteSpace(decoded) || !decoded.Contains('@')) return null;
                var hostPort = decoded[(decoded.LastIndexOf('@') + 1)..];
                if (!TrySplitHostPort(hostPort, out host, out port)) return null;
            }

            var remark = string.IsNullOrWhiteSpace(fragment) ? $"{host}:{port}" : fragment;
            return new ServerNode
            {
                Id = StableHash(uriStr),
                PinKey = BuildStablePinKey("SHADOWSOCKS", host, port, remark),
                Remark = remark,
                Protocol = "SHADOWSOCKS",
                Host = host,
                Port = port,
                Security = "AEAD",
                Network = "TCP",
                RawUri = uriStr
            };
        }
        catch
        {
            return null;
        }
    }

    public static Dictionary<string, string> ParseQuery(string? query)
    {
        var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (string.IsNullOrWhiteSpace(query)) return map;
        var q = query.TrimStart('?');
        foreach (var pair in q.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var idx = pair.IndexOf('=');
            if (idx <= 0) continue;
            var k = Uri.UnescapeDataString(pair[..idx]).Trim();
            var v = Uri.UnescapeDataString(pair[(idx + 1)..]).Trim();
            map[k] = v;
        }
        return map;
    }

    public static string? DecodeBase64Flexible(string input)
    {
        var compact = new string(input.Where(c => !char.IsWhiteSpace(c)).ToArray());
        if (string.IsNullOrEmpty(compact)) return null;
        compact = compact.Replace('-', '+').Replace('_', '/');
        var mod = compact.Length % 4;
        if (mod == 2) compact += "==";
        else if (mod == 3) compact += "=";
        try
        {
            return Encoding.UTF8.GetString(Convert.FromBase64String(compact));
        }
        catch
        {
            return null;
        }
    }

    public static bool TrySplitHostPort(string hostPort, out string host, out int port)
    {
        host = string.Empty;
        port = 0;
        var lastColon = hostPort.LastIndexOf(':');
        if (lastColon <= 0) return false;
        host = hostPort[..lastColon].Trim('[', ']');
        return int.TryParse(hostPort[(lastColon + 1)..], out port) && port > 0 && !string.IsNullOrWhiteSpace(host);
    }

    public static string BuildStablePinKey(string protocol, string host, int port, string remark)
    {
        return $"{protocol.ToUpperInvariant()}|{host.ToLowerInvariant()}|{port}|{remark.Trim().ToLowerInvariant()}";
    }

    private static string StableHash(string raw)
    {
        var bytes = SHA256.HashData(Encoding.UTF8.GetBytes(raw));
        return Convert.ToHexString(bytes[..8]).ToLowerInvariant();
    }

    private static string GetStr(JsonElement el, string prop)
    {
        if (!el.TryGetProperty(prop, out var v)) return string.Empty;
        return v.ValueKind == JsonValueKind.String ? (v.GetString() ?? string.Empty) : v.ToString();
    }

    private static int GetInt(JsonElement el, string prop, int fallback)
    {
        if (!el.TryGetProperty(prop, out var v)) return fallback;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var n) && n > 0) return n;
        if (v.ValueKind == JsonValueKind.String && int.TryParse(v.GetString(), out var s) && s > 0) return s;
        return fallback;
    }
}
