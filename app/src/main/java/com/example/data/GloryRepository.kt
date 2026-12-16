package com.example.data

import com.example.model.AppCheckResponse
import com.example.model.ServerNode
import com.example.model.SubscriptionInfo
import com.example.model.SubscriptionLinkParts
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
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

    suspend fun verifyAndFetchSubscription(parts: SubscriptionLinkParts): VerificationResult =
        withContext(Dispatchers.IO) {
            val checkUrl = "${parts.origin}/api/app/check/${parts.token}"
            val checkRequest = try {
                Request.Builder()
                    .url(checkUrl)
                    .get()
                    .header("Accept", "application/json")
                    .header("User-Agent", "GloryVPN-Android/1.0")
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

            // Now fetch the subscription configs from /sub/{token}
            val subUrl = checkResponse.subUrl?.takeIf { it.startsWith("https://") }
                ?: parts.canonicalSubUrl

            var rawSubBody = ""
            var brandName = "GLORY VPN"
            try {
                val subRequest = Request.Builder()
                    .url(subUrl)
                    .get()
                    .header("User-Agent", "v2rayNG/1.9.30 GloryVPN/1.0")
                    .build()

                okHttpClient.newCall(subRequest).execute().use { subResp ->
                    if (subResp.isSuccessful) {
                        rawSubBody = subResp.body?.string().orEmpty()
                        SubscriptionLinkParser.decodeProfileTitle(subResp.header("Profile-Title"))
                            ?.takeIf { it.isNotBlank() }
                            ?.let { brandName = it }
                    }
                }
            } catch (_: Exception) {
                // Keep empty node list if sub fetch temporarily fails after check passed
            }

            val nodes = SubscriptionLinkParser.decodeSubscriptionBody(rawSubBody)

            val info = SubscriptionInfo(
                username = checkResponse.username?.takeIf { it.isNotBlank() } ?: "Glory User",
                daysLeft = checkResponse.daysLeft ?: 0,
                totalGB = checkResponse.totalGB ?: 0.0,
                usedBytes = checkResponse.usedBytes ?: 0L,
                expireAt = checkResponse.expireAt,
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
