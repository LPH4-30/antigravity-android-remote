package com.antigravity.remote.data.network

import java.net.URI

/**
 * Enforces strict endpoint transport security:
 * - Cleartext HTTP/WS is permitted STRICTLY for RFC1918 private LAN & loopback hosts.
 * - Public / remote hosts (e.g. https://xxx.trycloudflare.com or custom domains)
 *   are permitted ONLY over encrypted HTTPS / WSS.
 */
object LanHostPolicy {

    const val PUBLIC_CLEARTEXT_ERROR = "公网地址必须使用 HTTPS 加密连接"

    fun isLanOrLocalHost(host: String): Boolean {
        val clean = host.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (clean.isEmpty()) return false
        if (clean == "localhost" || clean == "::1" || clean.endsWith(".local")) return true

        val parts = clean.split(".")
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false

        val a = octets[0]
        val b = octets[1]
        return when {
            a == 127 -> true // 127.0.0.0/8 loopback
            a == 10 -> true // 10.0.0.0/8 RFC1918 (includes 10.0.2.2 emulator)
            a == 192 && b == 168 -> true // 192.168.0.0/16 RFC1918
            a == 172 && b in 16..31 -> true // 172.16.0.0/12 RFC1918
            a == 169 && b == 254 -> true // link-local
            else -> false
        }
    }

    fun isLanUrl(rawUrl: String): Boolean {
        val normalized = normalizeBaseUrl(rawUrl) ?: return false
        val host = runCatching { URI(normalized).host }.getOrNull().orEmpty()
        return isLanOrLocalHost(host)
    }

    fun validateBaseUrl(rawUrl: String): Result<String> {
        val normalized = normalizeBaseUrl(rawUrl)
            ?: return Result.failure(
                IllegalArgumentException("地址格式无效，请输入如 192.168.0.102:38472 或 https://xxx.trycloudflare.com")
            )
        val uri = runCatching { URI(normalized) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("无法解析主机地址"))
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host.orEmpty()
        if (host.isBlank()) {
            return Result.failure(IllegalArgumentException("主机名不能为空"))
        }
        if (scheme == "http" && !isLanOrLocalHost(host)) {
            return Result.failure(SecurityException(PUBLIC_CLEARTEXT_ERROR))
        }
        if (scheme != "http" && scheme != "https") {
            return Result.failure(IllegalArgumentException("仅支持 HTTP 或 HTTPS 协议"))
        }
        return Result.success(normalized.trimEnd('/'))
    }

    /**
     * Validates a remote/tunnel URL which MUST use HTTPS encryption.
     */
    fun validateRemoteHttpsUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("远程地址不能为空"))
        }
        val validated = validateBaseUrl(trimmed).getOrElse { return Result.failure(it) }
        if (!validated.startsWith("https://", ignoreCase = true)) {
            return Result.failure(SecurityException(PUBLIC_CLEARTEXT_ERROR))
        }
        return Result.success(validated)
    }

    fun normalizeBaseUrl(input: String): String? {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.contains("://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host ?: return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val cleanPath = uri.rawPath?.trimEnd('/').orEmpty()
        return "$scheme://$host$portPart$cleanPath"
    }

    fun toWebSocketUrl(baseUrl: String, path: String = "/ws"): String {
        val normalized = baseUrl.trim().trimEnd('/')
        val wsBase = when {
            normalized.startsWith("https://", ignoreCase = true) ->
                "wss://" + normalized.substring("https://".length)
            normalized.startsWith("http://", ignoreCase = true) ->
                "ws://" + normalized.substring("http://".length)
            normalized.startsWith("wss://", ignoreCase = true) ||
                normalized.startsWith("ws://", ignoreCase = true) -> normalized
            else -> "ws://$normalized"
        }
        if (path.isEmpty()) return wsBase
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return "$wsBase$cleanPath"
    }
}
