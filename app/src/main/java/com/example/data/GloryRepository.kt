package com.example.data

import com.example.model.AppCheckResponse
import com.example.model.ServerNode
import com.example.model.SubscriptionInfo
import com.example.model.SubscriptionLinkParts
import com.example.model.UsageReportResponse
import com.example.util.GloryJalaliCalendar
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

sealed interface VerificationResult {
    data class Valid(
        val subscription: SubscriptionInfo,
        val nodes: List<ServerNode>,
        val rawNodesPayload: String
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
            try {
                okHttpClient.newCall(checkRequest).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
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
                lastSyncedAt = System.currentTimeMillis()
            )

            VerificationResult.Valid(
                subscription = info,
                nodes = nodes,
                rawNodesPayload = rawSubBody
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
