package com.antigravity.remote.data.network

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedPairingInput(
    val host: String,
    val code: String,
    val remoteUrl: String? = null
)

/**
 * Parses pairing URIs such as:
 * - antigravity-remote://pair?host=192.168.0.54&port=38472&code=482913
 * - antigravity-remote://pair?host=192.168.0.54&port=38472&remote=https%3A%2F%2Fxxx.trycloudflare.com&code=482913
 * - antigravity-remote://pair?host=192.168.0.54:38472&code=482913
 * - antigravity-remote://pair?url=https%3A%2F%2Fxxx.trycloudflare.com&code=482913
 */
object PairingUriParser {

    fun parse(rawInput: String): Result<ParsedPairingInput> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("配对链接不能为空"))
        }

        val uri = runCatching { URI(trimmed) }.getOrElse {
            return Result.failure(IllegalArgumentException("配对链接格式无效"))
        }

        if (!uri.scheme.equals("antigravity-remote", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("不支持的配对协议：${uri.scheme ?: "未知"}"))
        }

        val authority = uri.authority.orEmpty().lowercase()
        val path = uri.path.orEmpty().trim('/').lowercase()
        if (authority != "pair" && path != "pair") {
            return Result.failure(IllegalArgumentException("配对链接缺少 pair 路径"))
        }

        val params = parseQueryParams(uri.rawQuery.orEmpty())
        val rawRemote = (params["remote"] ?: params["remoteUrl"] ?: params["publicUrl"])
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        val normalizedRemote = if (rawRemote != null) {
            LanHostPolicy.validateRemoteHttpsUrl(rawRemote).getOrElse {
                return Result.failure(it)
            }
        } else {
            null
        }

        val rawHost = (params["host"] ?: params["url"] ?: params["bridge"])
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        val normalizedHost = if (rawHost != null) {
            val portParam = params["port"]?.trim()
            val combinedHost = if (!portParam.isNullOrEmpty() && !hasExplicitPort(rawHost) && !rawHost.startsWith("https://", ignoreCase = true)) {
                val portNum = portParam.toIntOrNull()
                if (portNum == null || portNum !in 1..65535) {
                    return Result.failure(IllegalArgumentException("端口号无效：$portParam"))
                }
                "${rawHost.trimEnd('/')}:$portNum"
            } else {
                rawHost
            }

            LanHostPolicy.validateBaseUrl(combinedHost).getOrElse {
                return Result.failure(it)
            }
        } else if (normalizedRemote != null) {
            normalizedRemote
        } else {
            return Result.failure(IllegalArgumentException("配对链接缺少主机地址"))
        }

        val code = params["code"]?.trim().orEmpty()
        if (!code.matches(Regex("^\\d{6}$"))) {
            return Result.failure(IllegalArgumentException("配对码必须为 6 位数字"))
        }

        val effectiveRemote = normalizedRemote ?: if (normalizedHost.startsWith("https://", ignoreCase = true) && !LanHostPolicy.isLanUrl(normalizedHost)) {
            normalizedHost
        } else {
            null
        }

        return Result.success(
            ParsedPairingInput(
                host = normalizedHost,
                code = code,
                remoteUrl = effectiveRemote
            )
        )
    }

    private fun hasExplicitPort(rawHost: String): Boolean {
        val withScheme = if (rawHost.contains("://")) rawHost else "http://$rawHost"
        val parsed = runCatching { URI(withScheme) }.getOrNull() ?: return false
        return parsed.port != -1
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = URLDecoder.decode(key, StandardCharsets.UTF_8.name())
            val decodedValue = URLDecoder.decode(value, StandardCharsets.UTF_8.name())
            result[decodedKey] = decodedValue
        }
        return result
    }
}
