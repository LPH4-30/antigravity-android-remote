package com.antigravity.remote.data.network

import com.antigravity.remote.data.model.ProtocolJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

const val DEFAULT_RELAY_URL = "https://remoteagy.myzixi.xyz"

@Serializable
data class RelayInfoDto(
    val ok: Boolean = false,
    val publicUrl: String = DEFAULT_RELAY_URL,
    val googleEnabled: Boolean = false,
    val allowSignup: Boolean = false,
    val onlineHosts: Int = 0
)

@Serializable
data class RelayUserDto(
    val id: String = "",
    val email: String = "",
    val displayName: String = "",
    val avatarUrl: String? = null,
    val hasGoogle: Boolean = false
)

@Serializable
data class RelayAuthResponseDto(
    val token: String = "",
    val user: RelayUserDto = RelayUserDto()
)

@Serializable
data class RelayHostDto(
    val id: String = "",
    val name: String = "我的电脑",
    val online: Boolean = false,
    val lanUrl: String? = null,
    val relayBaseUrl: String = "",
    val platform: String? = null,
    val engine: String? = null,
    val lastSeenAt: String? = null
)

@Serializable
data class RelayHostsResponseDto(
    val hosts: List<RelayHostDto> = emptyList()
)

@Serializable
data class RelayConnectHostResponseDto(
    val host: RelayHostDto = RelayHostDto(),
    val token: String = "",
    val lanUrl: String? = null,
    val remoteBaseUrl: String = ""
)

@Serializable
data class RelayCreateHostResponseDto(
    val host: RelayHostDto = RelayHostDto(),
    val hostToken: String = "",
    val connectCommand: String = ""
)

@Serializable
private data class RelayCreateHostRequest(
    val name: String = "我的电脑"
)

@Serializable
private data class RelayEmailAuthRequest(
    val email: String,
    val password: String,
    val displayName: String? = null,
    val deviceName: String = "Android 手机"
)

@Serializable
private data class RelayConnectRequest(
    val deviceName: String = "Android 手机"
)

@Serializable
private data class RelayErrorResponse(
    val error: String = ""
)

class RelayApiClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return DEFAULT_RELAY_URL
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    suspend fun getInfo(relayUrl: String): Result<RelayInfoDto> =
        executeJson(normalizeBaseUrl(relayUrl), "/health", method = "GET")

    suspend fun login(
        relayUrl: String,
        email: String,
        password: String,
        deviceName: String = "Android 手机"
    ): Result<RelayAuthResponseDto> {
        val body = ProtocolJson.encodeToString(
            RelayEmailAuthRequest(email = email.trim(), password = password, deviceName = deviceName)
        )
        return executeJson(normalizeBaseUrl(relayUrl), "/api/auth/login", method = "POST", bodyJson = body)
    }

    suspend fun register(
        relayUrl: String,
        email: String,
        password: String,
        displayName: String? = null,
        deviceName: String = "Android 手机"
    ): Result<RelayAuthResponseDto> {
        val body = ProtocolJson.encodeToString(
            RelayEmailAuthRequest(
                email = email.trim(),
                password = password,
                displayName = displayName?.trim()?.takeIf { it.isNotEmpty() },
                deviceName = deviceName
            )
        )
        return executeJson(normalizeBaseUrl(relayUrl), "/api/auth/register", method = "POST", bodyJson = body)
    }

    suspend fun listHosts(relayUrl: String, relayToken: String): Result<RelayHostsResponseDto> =
        executeJson(normalizeBaseUrl(relayUrl), "/api/hosts", method = "GET", token = relayToken)

    suspend fun createHost(
        relayUrl: String,
        relayToken: String,
        name: String = "我的电脑"
    ): Result<RelayCreateHostResponseDto> {
        val body = ProtocolJson.encodeToString(
            RelayCreateHostRequest(name = name.trim().ifBlank { "我的电脑" })
        )
        return executeJson(
            baseUrl = normalizeBaseUrl(relayUrl),
            path = "/api/hosts",
            method = "POST",
            token = relayToken,
            bodyJson = body
        )
    }

    suspend fun connectHost(
        relayUrl: String,
        relayToken: String,
        hostId: String,
        deviceName: String = "Android 手机"
    ): Result<RelayConnectHostResponseDto> {
        val body = ProtocolJson.encodeToString(RelayConnectRequest(deviceName = deviceName))
        return executeJson(
            baseUrl = normalizeBaseUrl(relayUrl),
            path = "/api/hosts/$hostId/connect",
            method = "POST",
            token = relayToken,
            bodyJson = body
        )
    }

    suspend fun deleteHost(
        relayUrl: String,
        relayToken: String,
        hostId: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("${normalizeBaseUrl(relayUrl)}/api/hosts/$hostId")
                .delete()
                .header("Authorization", "Bearer $relayToken")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val raw = response.body?.string().orEmpty()
                    val msg = runCatching { ProtocolJson.decodeFromString<RelayErrorResponse>(raw).error }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "删除主机失败 (${response.code})"
                    error(msg)
                }
            }
        }
    }

    suspend fun logout(relayUrl: String, relayToken: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("${normalizeBaseUrl(relayUrl)}/api/auth/logout")
                .post("{}".toRequestBody(jsonMediaType))
                .header("Authorization", "Bearer $relayToken")
                .build()
            client.newCall(request).execute().close()
        }
    }

    private suspend inline fun <reified T> executeJson(
        baseUrl: String,
        path: String,
        method: String,
        token: String? = null,
        bodyJson: String? = null
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url("$baseUrl$path")
            if (!token.isNullOrBlank()) {
                builder.header("Authorization", "Bearer $token")
            }
            when (method) {
                "GET" -> builder.get()
                "POST" -> builder.post((bodyJson ?: "{}").toRequestBody(jsonMediaType))
                else -> builder.method(method, bodyJson?.toRequestBody(jsonMediaType))
            }
            client.newCall(builder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverMsg = runCatching {
                        ProtocolJson.decodeFromString<RelayErrorResponse>(raw).error
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                    throw IllegalStateException(serverMsg ?: "中转服务器请求失败 (${response.code})")
                }
                ProtocolJson.decodeFromString<T>(raw)
            }
        }
    }
}
