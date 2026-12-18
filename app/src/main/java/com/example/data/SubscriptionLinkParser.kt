package com.example.data

import android.util.Base64
import com.example.model.LinkParseResult
import com.example.model.LinkValidationError
import com.example.model.ProxyProtocol
import com.example.model.ServerNode
import com.example.model.SubscriptionLinkParts
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

object SubscriptionLinkParser {

    /**
     * Strictly accepts dedicated panel links in the form:
     *   https://<worker-domain>/sub/<token>
     *   https://<worker-domain>/info/<token>
     *   https://<worker-domain>/api/app/check/<token>
     */
    fun parsePanelLink(rawInput: String): LinkParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return LinkParseResult.Failure(LinkValidationError.EMPTY)
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return LinkParseResult.Failure(LinkValidationError.INVALID_URL)
        }

        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "https" || host.isNullOrBlank() || isPrivateOrLoopbackHost(host)) {
            return LinkParseResult.Failure(LinkValidationError.INVALID_URL)
        }

        val portPart = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
        val origin = "$scheme://$host$portPart"

        val segments = (uri.rawPath ?: "")
            .split("/")
            .filter { it.isNotBlank() }

        val token = when {
            segments.size >= 2 && (segments[0].equals("sub", ignoreCase = true) || segments[0].equals("info", ignoreCase = true)) -> {
                decodeUrlPart(segments[1]).trim()
            }
            segments.size >= 4 &&
                segments[0].equals("api", ignoreCase = true) &&
                segments[1].equals("app", ignoreCase = true) &&
                segments[2].equals("check", ignoreCase = true) -> {
                decodeUrlPart(segments[3]).trim()
            }
            else -> ""
        }

        if (token.isBlank() || !SAFE_TOKEN_REGEX.matches(token)) {
            return LinkParseResult.Failure(LinkValidationError.NOT_PANEL_SUB_LINK)
        }

        return LinkParseResult.Success(
            SubscriptionLinkParts(
                origin = origin,
                token = token,
                canonicalSubUrl = "$origin/sub/$token"
            )
        )
    }

    fun decodeSubscriptionBody(rawBody: String): List<ServerNode> {
        val cleaned = rawBody.trim()
        if (cleaned.isEmpty()) return emptyList()

        val decodedText = if (containsProxySchemes(cleaned)) {
            cleaned
        } else {
            decodeBase64Flexible(cleaned) ?: cleaned
        }

        return decodedText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { parseSingleNode(it) }
            .filterNot { isPanelStatusPlaceholder(it) }
            .distinctBy { it.id }
            .toList()
    }

    fun decodeProfileTitle(headerValue: String?): String? {
        if (headerValue.isNullOrBlank()) return null
        val trimmed = headerValue.trim()
        return if (trimmed.startsWith("base64:", ignoreCase = true)) {
            decodeBase64Flexible(trimmed.removePrefix("base64:").removePrefix("BASE64:"))?.trim()
        } else {
            decodeBase64Flexible(trimmed)?.takeIf { it.all { ch -> !ch.isISOControl() } }?.trim()
                ?: trimmed
        }
    }

    private fun containsProxySchemes(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("vless://") ||
            lower.contains("vmess://") ||
            lower.contains("trojan://") ||
            lower.contains("ss://")
    }

    private fun isPanelStatusPlaceholder(node: ServerNode): Boolean {
        val lowerUri = node.rawUri.lowercase()
        return lowerUri.contains("00000000-0000-0000-0000-000000000000@127.0.0.1") ||
            (node.host == "127.0.0.1" && (node.remark.startsWith("👤") || node.remark.startsWith("⚠️")))
    }

    private fun parseSingleNode(uriStr: String): ServerNode? {
        val lower = uriStr.lowercase()
        return when {
            lower.startsWith("vless://") -> parseStandardUri(uriStr, ProxyProtocol.VLESS)
            lower.startsWith("trojan://") -> parseStandardUri(uriStr, ProxyProtocol.TROJAN)
            lower.startsWith("vmess://") -> parseVmessUri(uriStr)
            lower.startsWith("ss://") -> parseShadowsocksUri(uriStr)
            else -> null
        }
    }

    private fun parseStandardUri(uriStr: String, protocol: ProxyProtocol): ServerNode? {
        return try {
            val uri = URI(uriStr)
            val host = uri.host?.trim('[', ']') ?: return null
            val port = if (uri.port > 0) uri.port else 443
            val remark = uri.rawFragment?.let { decodeUrlPart(it).trim() }
                ?.takeIf { it.isNotEmpty() }
                ?: "$host:$port"

            val queryParams = parseQuery(uri.rawQuery)
            val security = (queryParams["security"] ?: if (protocol == ProxyProtocol.TROJAN) "tls" else "none")
                .uppercase()
            val network = (queryParams["type"] ?: "tcp").uppercase()

            ServerNode(
                id = stableId(uriStr),
                remark = remark,
                protocol = protocol,
                host = host,
                port = port,
                security = security,
                network = network,
                rawUri = uriStr
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseVmessUri(uriStr: String): ServerNode? {
        return try {
            val payload = uriStr.substringAfter("vmess://").trim()
            val jsonStr = decodeBase64Flexible(payload) ?: return null
            val obj = JSONObject(jsonStr)
            val host = obj.optString("add").trim()
            if (host.isEmpty()) return null
            val port = obj.optInt("port", 443).takeIf { it > 0 } ?: 443
            val remark = obj.optString("ps").trim().ifEmpty { "$host:$port" }
            val network = obj.optString("net", "tcp").ifEmpty { "tcp" }.uppercase()
            val security = obj.optString("tls", "").ifEmpty { "none" }.uppercase()

            ServerNode(
                id = stableId(uriStr),
                remark = remark,
                protocol = ProxyProtocol.VMESS,
                host = host,
                port = port,
                security = security,
                network = network,
                rawUri = uriStr
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseShadowsocksUri(uriStr: String): ServerNode? {
        return try {
            val withoutScheme = uriStr.substringAfter("ss://")
            val fragment = withoutScheme.substringAfter("#", "")
            val mainPart = withoutScheme.substringBefore("#")

            val (host, port) = if (mainPart.contains("@")) {
                val hostPort = mainPart.substringAfter("@").substringBefore("?").substringBefore("/")
                extractHostPort(hostPort)
            } else {
                val decoded = decodeBase64Flexible(mainPart) ?: return null
                val hostPort = decoded.substringAfter("@")
                extractHostPort(hostPort)
            } ?: return null

            val remark = decodeUrlPart(fragment).trim().ifEmpty { "$host:$port" }
            ServerNode(
                id = stableId(uriStr),
                remark = remark,
                protocol = ProxyProtocol.SHADOWSOCKS,
                host = host,
                port = port,
                security = "AEAD",
                network = "TCP",
                rawUri = uriStr
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun extractHostPort(hostPort: String): Pair<String, Int>? {
        val lastColon = hostPort.lastIndexOf(':')
        if (lastColon <= 0) return null
        val host = hostPort.substring(0, lastColon).trim('[', ']')
        val port = hostPort.substring(lastColon + 1).toIntOrNull() ?: return null
        return host to port
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else decodeUrlPart(pair.substring(0, idx)).lowercase() to decodeUrlPart(pair.substring(idx + 1))
            }
            .toMap()
    }

    private fun decodeBase64Flexible(input: String): String? {
        val compact = input.replace("\\s".toRegex(), "")
        if (compact.isEmpty()) return null
        val padded = when (compact.length % 4) {
            2 -> "$compact=="
            3 -> "$compact="
            else -> compact
        }
        return try {
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Exception) {
            try {
                String(Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun decodeUrlPart(value: String): String {
        return try {
            URLDecoder.decode(value, Charsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
    }

    private val SAFE_TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{3,128}$")

    private fun isPrivateOrLoopbackHost(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        return h == "localhost" ||
            h == "::1" ||
            h == "0.0.0.0" ||
            h.startsWith("127.") ||
            h.startsWith("10.") ||
            h.startsWith("192.168.") ||
            h.startsWith("169.254.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\.").containsMatchIn(h) ||
            h.endsWith(".local") ||
            h.endsWith(".internal")
    }

    private fun stableId(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it) }
    }
}
