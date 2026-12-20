package com.example.data

import com.example.model.AppCheckResponse
import com.example.model.ServerNode
import com.example.model.SubscriptionInfo
import com.example.model.SubscriptionLinkParts
import com.example.model.UsageReportResponse
import com.example.util.AppMetaResult
import com.example.util.AppUpdateInfo
import com.example.util.GloryJalaliCalendar
import com.example.util.GloryServerExtras
import com.example.util.PresenceStatus
import com.example.util.ServerAnnouncementInfo
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed interface VerificationResult {
    data class Valid(
        val subscription: SubscriptionInfo,
        val nodes: List<ServerNode>,
        val rawNodesPayload: String,
        val embeddedUpdate: AppUpdateInfo? = null,
        val embeddedAnnouncement: ServerAnnouncementInfo? = null
    ) : VerificationResult

    data class Rejected(val reason: String) : VerificationResult
    data class NetworkError(val message: String) : VerificationResult
}

sealed interface UsageSyncResult {
    data class Accepted(
        val serverUsedBytes: Long,
        val totalGB: Double?,
        val quotaExceeded: Boolean,
        val reason: String?
    ) : UsageSyncResult

    data object EndpointNotEnabledYet : UsageSyncResult
    data class Rejected(val reason: String) : UsageSyncResult
    data class NetworkError(val message: String) : UsageSyncResult
}

class GloryRepository {

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val checkAdapter = moshi.adapter(AppCheckResponse::class.java)
    private val usageAdapter = moshi.adapter(UsageReportResponse::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyAndFetchSubscription(parts: SubscriptionLinkParts): VerificationResult =
        withContext(Dispatchers.IO) {
            val checkUrl = "${parts.origin}/api/app/check/${parts.token}"
            val checkRequest = try {
                Request.Builder()
                    .url(checkUrl)
                    .get()
                    .header("Accept", "application/json")
                    .header("User-Agent", "GloryVPN-Android/2.0")
                    .build()
            } catch (e: Exception) {
                return@withContext VerificationResult.NetworkError(e.localizedMessage ?: "Invalid URL")
            }

            val checkResponse: AppCheckResponse
            var rawCheckJson: JSONObject? = null
            try {
                okHttpClient.newCall(checkRequest).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    rawCheckJson = try {
                        if (bodyStr.isNotBlank()) JSONObject(bodyStr) else null
                    } catch (_: Exception) {
                        null
                    }
                    val parsed = try {
                        if (bodyStr.isNotBlank()) checkAdapter.fromJson(bodyStr) else null
                    } catch (_: Exception) {
                        null
                    }

                    if (!response.isSuccessful) {
                        val serverReason = parsed?.reason?.takeIf { it.isNotBlank() }
                        return@withContext if (serverReason != null) {
                            VerificationResult.Rejected(serverReason)
                        } else if (response.code == 403 || response.code == 404) {
                            VerificationResult.Rejected("اشتراک معتبر نیست یا در سیستم یافت نشد.")
                        } else {
                            VerificationResult.NetworkError("HTTP ${response.code}")
                        }
                    }

                    if (parsed == null || !parsed.status.equals("ok", ignoreCase = true)) {
                        val reason = parsed?.reason?.takeIf { it.isNotBlank() }
                            ?: "پاسخ نامعتبر از سرور اشتراک دریافت شد."
                        return@withContext VerificationResult.Rejected(reason)
                    }
                    checkResponse = parsed
                }
            } catch (e: Exception) {
                return@withContext VerificationResult.NetworkError(e.localizedMessage ?: "Connection failed")
            }

            val subUrl = checkResponse.subUrl?.takeIf { it.startsWith("https://") }
                ?: parts.canonicalSubUrl

            var rawSubBody = ""
            var brandName = "GLORY VPN"
            var headerExpireSec: Long? = null
            var headerUsedBytes: Long? = null
            var headerTotalBytes: Long? = null
            try {
                val subRequest = Request.Builder()
                    .url(subUrl)
                    .get()
                    .header("User-Agent", "v2rayNG/2.4.6 GloryVPN/2.0")
                    .build()

                okHttpClient.newCall(subRequest).execute().use { subResp ->
                    if (subResp.isSuccessful) {
                        rawSubBody = subResp.body?.string().orEmpty()
                        SubscriptionLinkParser.decodeProfileTitle(subResp.header("Profile-Title"))
                            ?.takeIf { it.isNotBlank() }
                            ?.let { brandName = it }
                        // Also parse standard Subscription-Userinfo header as fallback
                        val userInfo = subResp.header("Subscription-Userinfo").orEmpty()
                        if (userInfo.isNotBlank()) {
                            val pairs = userInfo.split(";").mapNotNull { part ->
                                val kv = part.trim().split("=", limit = 2)
                                if (kv.size == 2) kv[0].trim().lowercase() to kv[1].trim().toLongOrNull() else null
                            }.toMap()
                            headerExpireSec = pairs["expire"]
                            val up = pairs["upload"] ?: 0L
                            val down = pairs["download"] ?: 0L
                            if (up + down > 0L) headerUsedBytes = up + down
                            headerTotalBytes = pairs["total"]
                        }
                    }
                }
            } catch (_: Exception) {
            }

            val nodes = SubscriptionLinkParser.decodeSubscriptionBody(rawSubBody)

            val resolvedName = listOf(checkResponse.username, checkResponse.name, checkResponse.user)
                .firstOrNull { !it.isNullOrBlank() }
                ?.trim()
                ?: "Glory User"

            val resolvedExpireAt = GloryJalaliCalendar.normalizeEpochMillis(checkResponse.expireAt)
                ?: GloryJalaliCalendar.normalizeEpochMillis(headerExpireSec)

            val resolvedTotalGB = when {
                (checkResponse.totalGB ?: 0.0) > 0.0 -> checkResponse.totalGB!!
                (headerTotalBytes ?: 0L) > 0L -> headerTotalBytes!!.toDouble() / (1024.0 * 1024.0 * 1024.0)
                else -> 0.0
            }

            val resolvedUsedBytes = maxOf(checkResponse.usedBytes ?: 0L, headerUsedBytes ?: 0L)

            val maxDevices = rawCheckJson?.optInt("maxDevices", 0)?.coerceAtLeast(0) ?: 0
            val info = SubscriptionInfo(
                username = resolvedName,
                daysLeft = checkResponse.daysLeft ?: 0,
                totalGB = resolvedTotalGB,
                usedBytes = resolvedUsedBytes,
                expireAt = resolvedExpireAt,
                subUrl = subUrl,
                panelOrigin = parts.origin,
                token = parts.token,
                brandName = brandName,
                maxDevices = maxDevices,
                supportUrl = GloryServerExtras.parseSupportUrl(rawCheckJson),
                renewUrl = GloryServerExtras.parseRenewUrl(rawCheckJson),
                lastSyncedAt = System.currentTimeMillis()
            )

            VerificationResult.Valid(
                subscription = info,
                nodes = nodes,
                rawNodesPayload = rawSubBody,
                embeddedUpdate = GloryServerExtras.parseAppUpdate(rawCheckJson),
                embeddedAnnouncement = GloryServerExtras.parseAnnouncement(rawCheckJson)
            )
        }

    /**
     * Reports idempotent client-measured VPN traffic delta to POST {panelOrigin}/api/app/usage/{token}.
     * Gracefully detects 404/405/501 when the panel does not yet implement the usage endpoint.
     */
    suspend fun reportTrafficUsage(
        panelOrigin: String,
        token: String,
        txBytes: Long,
        rxBytes: Long,
        batchId: String,
        deviceId: String,
        appVersion: String
    ): UsageSyncResult = withContext(Dispatchers.IO) {
        val deltaBytes = (txBytes + rxBytes).coerceAtLeast(0L)
        if (deltaBytes <= 0L) return@withContext UsageSyncResult.EndpointNotEnabledYet

        val url = "$panelOrigin/api/app/usage/$token"
        val payload = JSONObject().apply {
            put("deltaBytes", deltaBytes)
            put("txBytes", txBytes.coerceAtLeast(0L))
            put("rxBytes", rxBytes.coerceAtLeast(0L))
            put("batchId", batchId)
            put("deviceId", deviceId)
            put("appVersion", appVersion)
            put("timestamp", System.currentTimeMillis())
        }.toString()

        val request = try {
            Request.Builder()
                .url(url)
                .post(payload.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", "GloryVPN-Android/$appVersion")
                .build()
        } catch (e: Exception) {
            return@withContext UsageSyncResult.NetworkError(e.localizedMessage ?: "Invalid URL")
        }

        try {
            okHttpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404 || resp.code == 405 || resp.code == 501) {
                    return@withContext UsageSyncResult.EndpointNotEnabledYet
                }
                val body = resp.body?.string().orEmpty()
                val parsed = try {
                    if (body.isNotBlank()) usageAdapter.fromJson(body) else null
                } catch (_: Exception) {
                    null
                }
                if (resp.code == 403) {
                    return@withContext UsageSyncResult.Rejected(
                        parsed?.reason?.takeIf { it.isNotBlank() } ?: "حجم یا اعتبار اشتراک شما به پایان رسیده است."
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext UsageSyncResult.NetworkError("HTTP ${resp.code}")
                }
                val statusOk = parsed?.status.isNullOrBlank() || parsed?.status.equals("ok", ignoreCase = true)
                if (!statusOk) {
                    return@withContext UsageSyncResult.Rejected(
                        parsed?.reason?.takeIf { it.isNotBlank() } ?: "حجم اشتراک شما به پایان رسیده است."
                    )
                }
                UsageSyncResult.Accepted(
                    serverUsedBytes = parsed?.usedBytes ?: -1L,
                    totalGB = parsed?.totalGB,
                    quotaExceeded = parsed?.quotaExceeded == true,
                    reason = parsed?.reason
                )
            }
        } catch (e: Exception) {
            UsageSyncResult.NetworkError(e.localizedMessage ?: "Connection failed")
        }
    }

    /**
     * Reports real-time device online/heartbeat/offline presence for concurrent user/device limit
     * and client IP visibility on the panel: POST {panelOrigin}/api/app/presence/{token}.
     */
    suspend fun reportPresence(
        panelOrigin: String,
        token: String,
        action: String,
        deviceId: String,
        deviceName: String,
        appVersion: String,
        vpnConnected: Boolean,
        targetDeviceId: String? = null
    ): PresenceStatus? = withContext(Dispatchers.IO) {
        val url = "$panelOrigin/api/app/presence/$token"
        val payload = JSONObject().apply {
            put("action", action)
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("platform", "android")
            put("appVersion", appVersion)
            put("vpnConnected", vpnConnected)
            if (!targetDeviceId.isNullOrBlank()) {
                put("targetDeviceId", targetDeviceId)
            }
            put("ts", System.currentTimeMillis())
        }.toString()

        val request = try {
            Request.Builder()
                .url(url)
                .post(payload.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", "GloryVPN-Android/$appVersion")
                .build()
        } catch (_: Exception) {
            return@withContext null
        }

        try {
            okHttpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404 || resp.code == 405 || resp.code == 501) {
                    return@withContext PresenceStatus(endpointNotEnabled = true)
                }
                val body = resp.body?.string().orEmpty()
                val json = try {
                    if (body.isNotBlank()) JSONObject(body) else null
                } catch (_: Exception) {
                    null
                }
                if (resp.code == 403 || resp.code == 429) {
                    if (json != null) {
                        return@withContext GloryServerExtras.parsePresenceResponse(json).copy(allowed = false)
                    }
                    return@withContext PresenceStatus(
                        allowed = false,
                        status = "limit_exceeded",
                        reason = "تعداد دستگاه‌های مجاز این اشتراک تکمیل شده است."
                    )
                }
                if (!resp.isSuccessful || json == null) return@withContext null
                GloryServerExtras.parsePresenceResponse(json)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fast, short-timeout synchronous offline ping meant to be called from a detached daemon thread
     * so it survives `viewModelScope` cancellation when the app is closed or swiped away.
     */
    fun reportOfflinePresenceBlocking(
        panelOrigin: String,
        token: String,
        deviceId: String,
        deviceName: String,
        appVersion: String
    ) {
        val url = "$panelOrigin/api/app/presence/$token"
        val payload = JSONObject().apply {
            put("action", "offline")
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("platform", "android")
            put("appVersion", appVersion)
            put("vpnConnected", false)
            put("ts", System.currentTimeMillis())
        }.toString()

        val request = try {
            Request.Builder()
                .url(url)
                .post(payload.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Connection", "close")
                .header("User-Agent", "GloryVPN-Android/$appVersion")
                .build()
        } catch (_: Exception) {
            return
        }

        val fastClient = okHttpClient.newBuilder()
            .connectTimeout(3500, TimeUnit.MILLISECONDS)
            .readTimeout(3500, TimeUnit.MILLISECONDS)
            .writeTimeout(3500, TimeUnit.MILLISECONDS)
            .callTimeout(4500, TimeUnit.MILLISECONDS)
            .build()
        try {
            fastClient.newCall(request).execute().use { _ -> }
        } catch (_: Throwable) {
        }
    }

    /**
     * Fetches app metadata (latest Android update + one-time broadcast announcement) from:
     * GET {panelOrigin}/api/app/meta?platform=android&version=...&versionCode=...&token=...
     */
    suspend fun fetchAppMeta(
        panelOrigin: String,
        token: String,
        appVersion: String,
        versionCode: Int
    ): AppMetaResult = withContext(Dispatchers.IO) {
        val qVer = URLEncoder.encode(appVersion, "UTF-8")
        val qTok = URLEncoder.encode(token, "UTF-8")
        val url = "$panelOrigin/api/app/meta?platform=android&version=$qVer&versionCode=$versionCode&token=$qTok"
        val request = try {
            Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", "GloryVPN-Android/$appVersion")
                .build()
        } catch (e: Exception) {
            return@withContext AppMetaResult(errorMessage = e.localizedMessage ?: "Invalid URL")
        }

        try {
            okHttpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404 || resp.code == 405 || resp.code == 501) {
                    return@withContext AppMetaResult(endpointNotEnabled = true)
                }
                if (!resp.isSuccessful) {
                    return@withContext AppMetaResult(errorMessage = "HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val json = try {
                    if (body.isNotBlank()) JSONObject(body) else null
                } catch (_: Exception) {
                    null
                } ?: return@withContext AppMetaResult()
                AppMetaResult(
                    update = GloryServerExtras.parseAppUpdate(json),
                    announcement = GloryServerExtras.parseAnnouncement(json),
                    supportUrl = GloryServerExtras.parseSupportUrl(json),
                    renewUrl = GloryServerExtras.parseRenewUrl(json)
                )
            }
        } catch (e: Exception) {
            AppMetaResult(errorMessage = e.localizedMessage ?: "Connection failed")
        }
    }

    /**
     * Downloads an HTTPS update package into [destFile] with live progress reporting.
     */
    suspend fun downloadUpdateFile(
        url: String,
        destFile: File,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!GloryServerExtras.isSafeHttpsPublicUrl(url)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid or insecure download URL"))
        }
        try {
            destFile.parentFile?.mkdirs()
            val downloadClient = okHttpClient.newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", "GloryVPN-Android-Updater/2.0")
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                }
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("Empty download body"))
                val totalBytes = body.contentLength()
                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)
                var lastReportedPct = -1
                body.byteStream().use { input ->
                    destFile.outputStream().use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = if (totalBytes > 0L) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            if (pct != lastReportedPct || totalBytes <= 0L) {
                                lastReportedPct = pct
                                onProgress(pct, downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(100, downloaded, if (totalBytes > 0L) totalBytes else downloaded)
                Result.success(destFile)
            }
        } catch (e: Exception) {
            try {
                if (destFile.exists()) destFile.delete()
            } catch (_: Throwable) {
            }
            Result.failure(e)
        }
    }

    suspend fun measureTcpLatency(host: String, port: Int, timeoutMs: Int = 2500): Int =
        withContext(Dispatchers.IO) {
            if (host.isBlank() || port !in 1..65535) return@withContext -1
            val start = System.nanoTime()
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                }
                val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).toInt()
                elapsedMs.coerceAtLeast(1)
            } catch (_: Throwable) {
                -1
            }
        }
}
