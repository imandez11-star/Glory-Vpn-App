using System.IO;
using System.Net.Http;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using GloryVpn.Windows.Models;

namespace GloryVpn.Windows.Services;

public sealed record CheckSubscriptionResult(
    bool IsOk,
    bool IsRejected,
    SubscriptionInfo? Subscription,
    List<ServerNode> Servers,
    AppUpdateInfo? Update,
    ServerAnnouncementInfo? Announcement,
    string? ErrorMessage,
    SubscriptionCheckFailureKind FailureKind = SubscriptionCheckFailureKind.None,
    string? RenewUrl = null,
    string? SupportUrl = null
);

public sealed record UsageSyncResult(
    bool IsSynced,
    bool EndpointNotEnabled,
    bool IsRejected,
    long ServerUsedBytes,
    double TotalGB,
    bool QuotaExceeded,
    string? Message
);

public sealed record AppMetaResult(
    AppUpdateInfo? Update,
    ServerAnnouncementInfo? Announcement,
    string? SupportUrl = null,
    string? RenewUrl = null
);

public sealed class GloryCloudflareClient
{
    private static readonly Regex SafeTokenRegex = new(@"^[A-Za-z0-9_-]{3,128}$", RegexOptions.Compiled);
    private static readonly Regex Private172Regex = new(@"^172\.(1[6-9]|2[0-9]|3[0-1])\.", RegexOptions.Compiled);

    private readonly HttpClient _http;
    private readonly HttpClient _downloadHttp;

    public GloryCloudflareClient()
    {
        var handler = new HttpClientHandler
        {
            UseProxy = false,
            AllowAutoRedirect = true,
            MaxAutomaticRedirections = 3
        };
        _http = new HttpClient(handler)
        {
            Timeout = TimeSpan.FromSeconds(15)
        };
        _http.DefaultRequestHeaders.UserAgent.ParseAdd("GloryVPN-Windows/2.0");

        _downloadHttp = new HttpClient(new HttpClientHandler
        {
            UseProxy = false,
            AllowAutoRedirect = true,
            MaxAutomaticRedirections = 5
        })
        {
            Timeout = TimeSpan.FromMinutes(15)
        };
        _downloadHttp.DefaultRequestHeaders.UserAgent.ParseAdd("GloryVPN-Windows-Updater/2.0");
    }

    public static PanelLinkParts? ParsePanelLink(string rawInput)
    {
        var trimmed = (rawInput ?? string.Empty).Trim();
        if (string.IsNullOrEmpty(trimmed)) return null;

        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri)) return null;
        if (!string.Equals(uri.Scheme, "https", StringComparison.OrdinalIgnoreCase)) return null;

        var host = uri.Host.Trim('[', ']').ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(host) || IsPrivateOrLoopbackHost(host)) return null;

        var portPart = uri.Port is > 0 and not 443 ? $":{uri.Port}" : string.Empty;
        var origin = $"https://{host}{portPart}";

        var segments = uri.AbsolutePath
            .Split('/', StringSplitOptions.RemoveEmptyEntries);

        string token = string.Empty;
        if (segments.Length >= 2 &&
            (segments[0].Equals("sub", StringComparison.OrdinalIgnoreCase) ||
             segments[0].Equals("info", StringComparison.OrdinalIgnoreCase)))
        {
            token = Uri.UnescapeDataString(segments[1]).Trim();
        }
        else if (segments.Length >= 4 &&
                 segments[0].Equals("api", StringComparison.OrdinalIgnoreCase) &&
                 segments[1].Equals("app", StringComparison.OrdinalIgnoreCase) &&
                 segments[2].Equals("check", StringComparison.OrdinalIgnoreCase))
        {
            token = Uri.UnescapeDataString(segments[3]).Trim();
        }

        if (string.IsNullOrWhiteSpace(token) || !SafeTokenRegex.IsMatch(token)) return null;

        return new PanelLinkParts
        {
            Origin = origin,
            Token = token,
            CanonicalSubUrl = $"{origin}/sub/{token}"
        };
    }

    public static bool IsSafeHttpsPublicUrl(string? rawUrl)
    {
        if (string.IsNullOrWhiteSpace(rawUrl)) return false;
        if (!Uri.TryCreate(rawUrl.Trim(), UriKind.Absolute, out var uri)) return false;
        if (!string.Equals(uri.Scheme, "https", StringComparison.OrdinalIgnoreCase)) return false;
        var host = uri.Host.Trim('[', ']').ToLowerInvariant();
        return !string.IsNullOrWhiteSpace(host) && !IsPrivateOrLoopbackHost(host);
    }

    private static bool IsPrivateOrLoopbackHost(string host)
    {
        return host == "localhost" ||
               host == "::1" ||
               host == "0.0.0.0" ||
               host.StartsWith("127.", StringComparison.Ordinal) ||
               host.StartsWith("10.", StringComparison.Ordinal) ||
               host.StartsWith("192.168.", StringComparison.Ordinal) ||
               host.StartsWith("169.254.", StringComparison.Ordinal) ||
               Private172Regex.IsMatch(host) ||
               host.EndsWith(".local", StringComparison.Ordinal) ||
               host.EndsWith(".internal", StringComparison.Ordinal);
    }

    public async Task<CheckSubscriptionResult> VerifyAndFetchAsync(PanelLinkParts parts, CancellationToken ct = default)
    {
        try
        {
            var checkUrl = $"{parts.Origin}/api/app/check/{parts.Token}";
            using var resp = await _http.GetAsync(checkUrl, ct);
            var body = await resp.Content.ReadAsStringAsync(ct);

            JsonDocument? doc = null;
            try
            {
                if (!string.IsNullOrWhiteSpace(body))
                    doc = JsonDocument.Parse(body);
            }
            catch { }

            using (doc)
            {
                var root = doc?.RootElement;
                var rejectedSupportUrl = root != null
                    ? ParseSafeUrlField(root.Value, "supportUrl", "support_url", "telegramUrl", "telegram_url", "supportLink", "support")
                    : null;
                var rejectedRenewUrl = root != null
                    ? ParseSafeUrlField(root.Value, "renewUrl", "renew_url", "buyUrl", "buy_url", "shopUrl", "subscribeUrl", "renewLink", "renew")
                    : null;

                if (!resp.IsSuccessStatusCode)
                {
                    var statusStr = TryGetString(root, "status") ?? string.Empty;
                    var reason = TryGetString(root, "reason");
                    var quotaFlag = TryGetBool(root, "quotaExceeded");
                    if (!string.IsNullOrWhiteSpace(reason))
                    {
                        var kind = ClassifyFailureKind(statusStr, reason, quotaFlag);
                        return new CheckSubscriptionResult(false, true, null, new(), null, null, reason, kind, rejectedRenewUrl, rejectedSupportUrl);
                    }
                    if ((int)resp.StatusCode is 403 or 404)
                    {
                        return new CheckSubscriptionResult(
                            false, true, null, new(), null, null,
                            "اشتراک معتبر نیست، غیرفعال شده یا منقضی شده است.",
                            SubscriptionCheckFailureKind.InvalidLink, rejectedRenewUrl, rejectedSupportUrl);
                    }
                    return new CheckSubscriptionResult(
                        false, false, null, new(), null, null,
                        $"HTTP {(int)resp.StatusCode}",
                        SubscriptionCheckFailureKind.Offline, rejectedRenewUrl, rejectedSupportUrl);
                }

                var okStatus = TryGetString(root, "status") ?? string.Empty;
                if (root == null || !string.Equals(okStatus, "ok", StringComparison.OrdinalIgnoreCase))
                {
                    var quotaFlag = TryGetBool(root, "quotaExceeded");
                    var reason = TryGetString(root, "reason");
                    var kind = ClassifyFailureKind(okStatus, reason, quotaFlag);
                    var fallbackMsg = kind switch
                    {
                        SubscriptionCheckFailureKind.QuotaExceeded => "📊 حجم اشتراک شما به پایان رسیده است.",
                        SubscriptionCheckFailureKind.Expired => "⏳ اعتبار اشتراک شما به پایان رسیده است.",
                        SubscriptionCheckFailureKind.Banned => "⛔ اشتراک شما مسدود یا غیرفعال شده است.",
                        _ => "پاسخ نامعتبر از پنل دریافت شد."
                    };
                    return new CheckSubscriptionResult(
                        false, true, null, new(), null, null,
                        !string.IsNullOrWhiteSpace(reason) ? reason : fallbackMsg,
                        kind, rejectedRenewUrl, rejectedSupportUrl);
                }

                var subUrlRaw = TryGetString(root, "subUrl");
                var canonicalSub = IsSafeHttpsPublicUrl(subUrlRaw) ? subUrlRaw! : parts.CanonicalSubUrl;

                var username = TryGetString(root, "username")
                    ?? TryGetString(root, "name")
                    ?? TryGetString(root, "user")
                    ?? "Glory User";

                var brandName = TryGetString(root, "brandName") ?? "GLORY VPN";
                var daysLeft = TryGetInt(root, "daysLeft");
                var expireAtMs = GloryJalaliCalendar.NormalizeEpochMillis(
                    TryGetLong(root, "expireAt") > 0 ? TryGetLong(root, "expireAt") : TryGetLong(root, "expire")
                );
                var totalGB = TryGetDouble(root, "totalGB");
                var usedBytes = Math.Max(0L, TryGetLong(root, "usedBytes"));
                var maxDevices = TryGetInt(root, "maxDevices");

                var servers = new List<ServerNode>();
                if (root.Value.TryGetProperty("servers", out var serversEl) && serversEl.ValueKind == JsonValueKind.Array)
                {
                    var lines = new StringBuilder();
                    foreach (var item in serversEl.EnumerateArray())
                    {
                        if (item.ValueKind == JsonValueKind.String)
                            lines.AppendLine(item.GetString());
                        else if (item.ValueKind == JsonValueKind.Object && item.TryGetProperty("uri", out var u))
                            lines.AppendLine(u.GetString());
                    }
                    servers = ProxyLinkParser.DecodeSubscriptionBody(lines.ToString());
                }

                if (servers.Count == 0)
                {
                    using var subResp = await _http.GetAsync(canonicalSub, ct);
                    var subBody = await subResp.Content.ReadAsStringAsync(ct);
                    if (subResp.IsSuccessStatusCode)
                    {
                        servers = ProxyLinkParser.DecodeSubscriptionBody(subBody);
                        if (subResp.Headers.TryGetValues("subscription-userinfo", out var headerVals))
                        {
                            ParseUserInfoHeader(headerVals.FirstOrDefault(), ref usedBytes, ref totalGB, ref expireAtMs);
                        }
                    }
                }

                var supportUrl = rejectedSupportUrl;
                var renewUrl = rejectedRenewUrl;

                var info = new SubscriptionInfo
                {
                    Username = username,
                    BrandName = brandName,
                    PanelOrigin = parts.Origin,
                    Token = parts.Token,
                    SubUrl = canonicalSub,
                    ExpireAtMs = expireAtMs,
                    DaysLeft = daysLeft,
                    TotalGB = totalGB,
                    UsedBytes = usedBytes,
                    MaxDevices = maxDevices,
                    SupportUrl = supportUrl ?? string.Empty,
                    RenewUrl = renewUrl ?? string.Empty
                };

                // Client-side strict enforcement even if an older panel returned status="ok"
                var nowMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                if (info.ExpireAtMs > 0 && nowMs > info.ExpireAtMs)
                {
                    return new CheckSubscriptionResult(
                        false, true, null, new(), null, null,
                        "⏳ اعتبار اشتراک شما به پایان رسیده است.",
                        SubscriptionCheckFailureKind.Expired, renewUrl, supportUrl);
                }
                if (!info.IsUnlimitedQuota && info.TotalBytes > 0 && info.UsedBytes >= info.TotalBytes)
                {
                    return new CheckSubscriptionResult(
                        false, true, null, new(), null, null,
                        "📊 حجم اشتراک شما به پایان رسیده است.",
                        SubscriptionCheckFailureKind.QuotaExceeded, renewUrl, supportUrl);
                }

                var embeddedUpdate = ParseUpdateObject(root.Value, "windowsUpdate", "update", "appUpdate", "latestUpdate", "release");
                var embeddedAnnouncement = ParseAnnouncementObject(root.Value, "announcement", "message");

                return new CheckSubscriptionResult(true, false, info, servers, embeddedUpdate, embeddedAnnouncement, null, SubscriptionCheckFailureKind.None, renewUrl, supportUrl);
            }
        }
        catch (Exception ex)
        {
            return new CheckSubscriptionResult(false, false, null, new(), null, null, ex.Message, SubscriptionCheckFailureKind.Offline);
        }
    }

    private static SubscriptionCheckFailureKind ClassifyFailureKind(string? status, string? reason, bool quotaFlag)
    {
        if (quotaFlag || string.Equals(status, "quota_exceeded", StringComparison.OrdinalIgnoreCase))
            return SubscriptionCheckFailureKind.QuotaExceeded;

        var combined = $"{status} {reason}".ToLowerInvariant();
        if (combined.Contains("حجم") || combined.Contains("ترافیک") || combined.Contains("quota") || combined.Contains("traffic"))
            return SubscriptionCheckFailureKind.QuotaExceeded;
        if (combined.Contains("منقضی") || combined.Contains("اعتبار") || combined.Contains("expire") || combined.Contains("پایان"))
            return SubscriptionCheckFailureKind.Expired;
        if (combined.Contains("مسدود") || combined.Contains("غیرفعال") || combined.Contains("ban") || combined.Contains("suspend") || combined.Contains("disabled"))
            return SubscriptionCheckFailureKind.Banned;
        return SubscriptionCheckFailureKind.InvalidLink;
    }

    public async Task<PresenceResult> ReportPresenceAsync(
        string panelOrigin,
        string token,
        string action,
        string deviceId,
        string deviceName,
        string appVersion,
        bool vpnConnected,
        string? targetDeviceId = null,
        CancellationToken ct = default)
    {
        try
        {
            var url = $"{panelOrigin}/api/app/presence/{token}";
            var payloadMap = new Dictionary<string, object>
            {
                ["action"] = action,
                ["deviceId"] = deviceId,
                ["deviceName"] = deviceName,
                ["platform"] = "windows",
                ["appVersion"] = appVersion,
                ["vpnConnected"] = vpnConnected,
                ["ts"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            };
            if (!string.IsNullOrWhiteSpace(targetDeviceId))
            {
                payloadMap["targetDeviceId"] = targetDeviceId.Trim();
            }
            var payload = JsonSerializer.Serialize(payloadMap);

            using var content = new StringContent(payload, Encoding.UTF8, "application/json");
            using var req = new HttpRequestMessage(HttpMethod.Post, url) { Content = content };
            var isOffline = string.Equals(action, "offline", StringComparison.OrdinalIgnoreCase);
            if (isOffline)
            {
                req.Headers.ConnectionClose = true;
            }
            using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeoutCts.CancelAfter(isOffline ? 3500 : 10000);

            using var resp = await _http.SendAsync(req, timeoutCts.Token).ConfigureAwait(false);
            var code = (int)resp.StatusCode;
            if (code is 404 or 405 or 501)
            {
                return new PresenceResult { IsOk = false, EndpointNotEnabled = true, Allowed = true };
            }

            var body = await resp.Content.ReadAsStringAsync(timeoutCts.Token).ConfigureAwait(false);
            JsonDocument? doc = null;
            try { if (!string.IsNullOrWhiteSpace(body)) doc = JsonDocument.Parse(body); } catch { }

            using (doc)
            {
                var root = doc?.RootElement;
                var status = TryGetString(root, "status") ?? string.Empty;
                var allowed = !string.Equals(status, "limit_exceeded", StringComparison.OrdinalIgnoreCase) &&
                              !string.Equals(status, "blocked", StringComparison.OrdinalIgnoreCase) &&
                              code != 429 && code != 403;

                if (root != null && root.Value.ValueKind == JsonValueKind.Object &&
                    root.Value.TryGetProperty("allowed", out var allowedProp) &&
                    (allowedProp.ValueKind == JsonValueKind.False || allowedProp.ValueKind == JsonValueKind.True))
                {
                    allowed = allowedProp.GetBoolean();
                }

                var devices = new List<ActiveDeviceInfo>();
                if (root != null && root.Value.TryGetProperty("activeDevices", out var devArr) && devArr.ValueKind == JsonValueKind.Array)
                {
                    foreach (var d in devArr.EnumerateArray())
                    {
                        if (d.ValueKind != JsonValueKind.Object) continue;
                        devices.Add(new ActiveDeviceInfo
                        {
                            DeviceId = TryGetString(d, "deviceId") ?? string.Empty,
                            DeviceName = TryGetString(d, "deviceName") ?? "Device",
                            Platform = TryGetString(d, "platform") ?? string.Empty,
                            Ip = TryGetString(d, "ip") ?? string.Empty,
                            LastSeenMs = TryGetLong(d, "lastSeen")
                        });
                    }
                }

                return new PresenceResult
                {
                    IsOk = true,
                    Allowed = allowed,
                    MaxDevices = TryGetInt(root, "maxDevices"),
                    OnlineCount = TryGetInt(root, "onlineCount", devices.Count),
                    ClientIp = TryGetString(root, "clientIp") ?? string.Empty,
                    Reason = TryGetString(root, "reason"),
                    ActiveDevices = devices
                };
            }
        }
        catch
        {
            return new PresenceResult { IsOk = false, Allowed = true };
        }
    }

    public async Task<AppMetaResult> FetchAppMetaAsync(
        string panelOrigin,
        string token,
        string appVersion,
        CancellationToken ct = default)
    {
        try
        {
            var url = $"{panelOrigin}/api/app/meta?platform=windows&version={Uri.EscapeDataString(appVersion)}&token={Uri.EscapeDataString(token)}";
            using var resp = await _http.GetAsync(url, ct);
            if (!resp.IsSuccessStatusCode) return new AppMetaResult(null, null);

            var body = await resp.Content.ReadAsStringAsync(ct);
            if (string.IsNullOrWhiteSpace(body)) return new AppMetaResult(null, null);

            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            var update = ParseUpdateObject(root, "windowsUpdate", "update", "appUpdate", "latestUpdate", "release");
            var announcement = ParseAnnouncementObject(root, "announcement", "message");
            var supportUrl = ParseSafeUrlField(root, "supportUrl", "support_url", "telegramUrl", "telegram_url", "supportLink", "support");
            var renewUrl = ParseSafeUrlField(root, "renewUrl", "renew_url", "buyUrl", "buy_url", "shopUrl", "subscribeUrl", "renewLink", "renew");
            return new AppMetaResult(update, announcement, supportUrl, renewUrl);
        }
        catch
        {
            return new AppMetaResult(null, null, null, null);
        }
    }

    public async Task DownloadFileWithProgressAsync(
        string url,
        string destinationPath,
        IProgress<(double Percent, long DownloadedBytes, long TotalBytes)>? progress,
        CancellationToken ct = default)
    {
        if (!IsSafeHttpsPublicUrl(url))
            throw new InvalidOperationException("فقط لینک دانلود امن https:// پذیرفته می‌شود.");

        Directory.CreateDirectory(Path.GetDirectoryName(destinationPath)!);
        var tmpPath = destinationPath + ".part";

        using var resp = await _downloadHttp.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct);
        resp.EnsureSuccessStatusCode();

        var totalBytes = resp.Content.Headers.ContentLength ?? -1L;
        await using (var src = await resp.Content.ReadAsStreamAsync(ct))
        await using (var dst = new FileStream(tmpPath, FileMode.Create, FileAccess.Write, FileShare.None, 81920, useAsync: true))
        {
            var buffer = new byte[81920];
            long downloaded = 0;
            int read;
            while ((read = await src.ReadAsync(buffer, ct)) > 0)
            {
                await dst.WriteAsync(buffer.AsMemory(0, read), ct);
                downloaded += read;
                var pct = totalBytes > 0 ? Math.Clamp(downloaded * 100.0 / totalBytes, 0, 100) : 0;
                progress?.Report((pct, downloaded, totalBytes));
            }
        }

        File.Move(tmpPath, destinationPath, overwrite: true);
        progress?.Report((100.0, totalBytes > 0 ? totalBytes : 0, totalBytes));
    }

    public async Task<UsageSyncResult> ReportUsageAsync(
        string panelOrigin,
        string token,
        long txBytes,
        long rxBytes,
        string batchId,
        string deviceId,
        string appVersion,
        CancellationToken ct = default)
    {
        try
        {
            var url = $"{panelOrigin}/api/app/usage/{token}";
            var payload = JsonSerializer.Serialize(new
            {
                batchId,
                txBytes = Math.Max(0L, txBytes),
                rxBytes = Math.Max(0L, rxBytes),
                deltaBytes = Math.Max(0L, txBytes + rxBytes),
                deviceId,
                platform = "windows",
                appVersion,
                clientTs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            });

            using var content = new StringContent(payload, Encoding.UTF8, "application/json");
            using var resp = await _http.PostAsync(url, content, ct);
            var body = await resp.Content.ReadAsStringAsync(ct);
            var code = (int)resp.StatusCode;

            if (code is 404 or 405 or 501)
                return new UsageSyncResult(false, true, false, -1, -1, false, "Endpoint not enabled");

            JsonDocument? doc = null;
            try { if (!string.IsNullOrWhiteSpace(body)) doc = JsonDocument.Parse(body); } catch { }

            using (doc)
            {
                var root = doc?.RootElement;
                if (code is 401 or 403)
                {
                    var reason = TryGetString(root, "reason") ?? "اشتراک نامعتبر یا غیرفعال است.";
                    return new UsageSyncResult(false, false, true, -1, -1, true, reason);
                }
                if (!resp.IsSuccessStatusCode)
                    return new UsageSyncResult(false, false, false, -1, -1, false, $"HTTP {code}");

                var usedBytes = TryGetLong(root, "usedBytes", -1);
                var totalGB = TryGetDouble(root, "totalGB", -1);
                var quotaExceeded = TryGetBool(root, "quotaExceeded");
                var msg = TryGetString(root, "reason");
                return new UsageSyncResult(true, false, false, usedBytes, totalGB, quotaExceeded, msg);
            }
        }
        catch (Exception ex)
        {
            return new UsageSyncResult(false, false, false, -1, -1, false, ex.Message);
        }
    }

    private static AppUpdateInfo? ParseUpdateObject(JsonElement root, params string[] keys)
    {
        if (root.ValueKind != JsonValueKind.Object) return null;
        JsonElement container = root;
        if (root.TryGetProperty("data", out var dataObj) && dataObj.ValueKind == JsonValueKind.Object)
        {
            container = dataObj;
        }

        foreach (var src in container.Equals(root) ? new[] { root } : new[] { root, container })
        {
            foreach (var key in keys)
            {
                if (!src.TryGetProperty(key, out var u) || u.ValueKind != JsonValueKind.Object) continue;
                var parsed = ParseUpdateFields(u);
                if (parsed != null) return parsed;
            }
        }
        return ParseUpdateFields(container);
    }

    private static AppUpdateInfo? ParseUpdateFields(JsonElement u)
    {
        if (u.ValueKind != JsonValueKind.Object) return null;
        var ver = TryGetString(u, "version") ?? TryGetString(u, "latestVersion") ?? string.Empty;
        var url = TryGetString(u, "downloadUrl")
            ?? TryGetString(u, "download_url")
            ?? TryGetString(u, "exeUrl")
            ?? TryGetString(u, "url")
            ?? string.Empty;
        if (string.IsNullOrWhiteSpace(ver) || !IsSafeHttpsPublicUrl(url)) return null;
        return new AppUpdateInfo
        {
            Version = ver.Trim(),
            VersionCode = TryGetInt(u, "versionCode", TryGetInt(u, "version_code")),
            DownloadUrl = url.Trim(),
            Changelog = TryGetString(u, "changelog") ?? TryGetString(u, "notes") ?? string.Empty,
            Force = TryGetBool(u, "force") || TryGetBool(u, "mandatory") || TryGetBool(u, "required")
        };
    }

    private static ServerAnnouncementInfo? ParseAnnouncementObject(JsonElement root, params string[] keys)
    {
        if (root.ValueKind != JsonValueKind.Object) return null;
        JsonElement container = root;
        if (root.TryGetProperty("data", out var dataObj) && dataObj.ValueKind == JsonValueKind.Object)
        {
            container = dataObj;
        }

        foreach (var src in container.Equals(root) ? new[] { root } : new[] { root, container })
        {
            foreach (var key in keys)
            {
                if (!src.TryGetProperty(key, out var a) || a.ValueKind != JsonValueKind.Object) continue;
                var title = TryGetString(a, "title") ?? string.Empty;
                var body = TryGetString(a, "body") ?? TryGetString(a, "message") ?? TryGetString(a, "text") ?? string.Empty;
                if (string.IsNullOrWhiteSpace(title) && string.IsNullOrWhiteSpace(body)) continue;
                var id = TryGetString(a, "id");
                if (string.IsNullOrWhiteSpace(id)) id = $"msg_{title.GetHashCode():X}_{body.GetHashCode():X}";
                var actionUrl = TryGetString(a, "actionUrl") ?? TryGetString(a, "action_url") ?? string.Empty;
                if (!IsSafeHttpsPublicUrl(actionUrl)) actionUrl = string.Empty;
                return new ServerAnnouncementInfo
                {
                    Id = id.Trim(),
                    Title = title.Trim(),
                    Body = body.Trim(),
                    ActionLabel = TryGetString(a, "actionLabel") ?? TryGetString(a, "action_label") ?? string.Empty,
                    ActionUrl = actionUrl,
                    Notify = !a.TryGetProperty("notify", out var np) || np.ValueKind != JsonValueKind.False
                };
            }
        }
        return null;
    }

    private static void ParseUserInfoHeader(string? header, ref long usedBytes, ref double totalGB, ref long expireAtMs)
    {
        if (string.IsNullOrWhiteSpace(header)) return;
        long upload = 0, download = 0, total = 0, expire = 0;
        foreach (var part in header.Split(';', StringSplitOptions.RemoveEmptyEntries))
        {
            var kv = part.Split('=', 2);
            if (kv.Length != 2) continue;
            var k = kv[0].Trim().ToLowerInvariant();
            if (!long.TryParse(kv[1].Trim(), out var v)) continue;
            if (k == "upload") upload = v;
            else if (k == "download") download = v;
            else if (k == "total") total = v;
            else if (k == "expire") expire = v;
        }
        if (usedBytes <= 0 && (upload + download) > 0) usedBytes = upload + download;
        if (totalGB <= 0 && total > 0) totalGB = Math.Round(total / 1_073_741_824.0, 2);
        if (expireAtMs <= 0 && expire > 0) expireAtMs = GloryJalaliCalendar.NormalizeEpochMillis(expire);
    }

    private static string? TryGetString(JsonElement? el, string key)
    {
        if (el == null || el.Value.ValueKind != JsonValueKind.Object) return null;
        if (!el.Value.TryGetProperty(key, out var p)) return null;
        return p.ValueKind == JsonValueKind.String ? p.GetString() : p.ToString();
    }

    private static long TryGetLong(JsonElement? el, string key, long fallback = 0)
    {
        if (el == null || el.Value.ValueKind != JsonValueKind.Object) return fallback;
        if (!el.Value.TryGetProperty(key, out var p)) return fallback;
        if (p.ValueKind == JsonValueKind.Number && p.TryGetInt64(out var n)) return n;
        if (p.ValueKind == JsonValueKind.String && long.TryParse(p.GetString(), out var s)) return s;
        return fallback;
    }

    private static int TryGetInt(JsonElement? el, string key, int fallback = 0) =>
        (int)TryGetLong(el, key, fallback);

    private static double TryGetDouble(JsonElement? el, string key, double fallback = 0)
    {
        if (el == null || el.Value.ValueKind != JsonValueKind.Object) return fallback;
        if (!el.Value.TryGetProperty(key, out var p)) return fallback;
        if (p.ValueKind == JsonValueKind.Number && p.TryGetDouble(out var n)) return n;
        if (p.ValueKind == JsonValueKind.String && double.TryParse(p.GetString(), System.Globalization.CultureInfo.InvariantCulture, out var s)) return s;
        return fallback;
    }

    private static string? ParseSafeUrlField(JsonElement root, params string[] keys)
    {
        if (root.ValueKind != JsonValueKind.Object) return null;
        var sources = new List<JsonElement> { root };
        if (root.TryGetProperty("data", out var dataObj) && dataObj.ValueKind == JsonValueKind.Object)
            sources.Add(dataObj);
        if (root.TryGetProperty("links", out var linksObj) && linksObj.ValueKind == JsonValueKind.Object)
            sources.Add(linksObj);

        foreach (var src in sources)
        {
            foreach (var key in keys)
            {
                var raw = TryGetString(src, key)?.Trim();
                if (IsSafeHttpsPublicUrl(raw)) return raw;
            }
        }
        return null;
    }

    private static bool TryGetBool(JsonElement? el, string key)
    {
        if (el == null || el.Value.ValueKind != JsonValueKind.Object) return false;
        if (!el.Value.TryGetProperty(key, out var p)) return false;
        return p.ValueKind == JsonValueKind.True;
    }
}
