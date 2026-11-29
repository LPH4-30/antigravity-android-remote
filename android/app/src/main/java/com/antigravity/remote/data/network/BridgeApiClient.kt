package com.antigravity.remote.data.network

import com.antigravity.remote.data.model.CancelSessionResponse
import com.antigravity.remote.data.model.ConfirmRequest
import com.antigravity.remote.data.model.CreateSessionRequest
import com.antigravity.remote.data.model.CreateWorkspaceRequest
import com.antigravity.remote.data.model.CreateWorkspaceResponse
import com.antigravity.remote.data.model.DeleteSessionResponse
import com.antigravity.remote.data.model.ErrorEnvelope
import com.antigravity.remote.data.model.FileDiffResponse
import com.antigravity.remote.data.model.HealthResponse
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ModelsResponse
import com.antigravity.remote.data.model.PairRequest
import com.antigravity.remote.data.model.PairResponse
import com.antigravity.remote.data.model.PauseResumeSessionResponse
import com.antigravity.remote.data.model.ProtocolJson
import com.antigravity.remote.data.model.ResolveApprovalRequest
import com.antigravity.remote.data.model.ResolveApprovalResponse
import com.antigravity.remote.data.model.RevokeRequest
import com.antigravity.remote.data.model.RevokeResponse
import com.antigravity.remote.data.model.SendMessageRequest
import com.antigravity.remote.data.model.SendMessageResponse
import com.antigravity.remote.data.model.ServerInfoResponse
import com.antigravity.remote.data.model.SessionDetailResponse
import com.antigravity.remote.data.model.SessionsListResponse
import com.antigravity.remote.data.model.SwarmDetailResponseDto
import com.antigravity.remote.data.model.SwarmListResponseDto
import com.antigravity.remote.data.model.TakeoverSessionResponse
import com.antigravity.remote.data.model.TasksResponse
import com.antigravity.remote.data.model.TerminalLogsResponse
import com.antigravity.remote.data.model.UpdateBudgetRequestDto
import com.antigravity.remote.data.model.UpdateBudgetResponseDto
import com.antigravity.remote.data.model.UpdateExecutionPolicyRequest
import com.antigravity.remote.data.model.UpdateExecutionPolicyResponse
import com.antigravity.remote.data.model.UploadAttachmentRequest
import com.antigravity.remote.data.model.UploadAttachmentResponse
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.data.model.WorkspaceChangesResponse
import com.antigravity.remote.data.model.WorkspacesResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class BridgeApiException(
    val statusCode: Int,
    val errorCode: String,
    override val message: String,
    val requiresConfirmation: Boolean = false
) : IOException(message)

interface BridgeApiClient {
    suspend fun health(baseUrl: String): Result<HealthResponse>
    suspend fun healthWithTimeout(baseUrl: String, timeoutMs: Long): Result<HealthResponse> = health(baseUrl)
    suspend fun getServerInfo(baseUrl: String, token: String): Result<ServerInfoResponse> =
        Result.failure(UnsupportedOperationException("getServerInfo not implemented"))
    suspend fun pair(baseUrl: String, code: String, deviceName: String): Result<PairResponse>
    suspend fun revoke(baseUrl: String, token: String, confirmed: Boolean = true): Result<RevokeResponse>
    suspend fun listWorkspaces(baseUrl: String, token: String): Result<WorkspacesResponse>
    suspend fun createWorkspace(
        baseUrl: String,
        token: String,
        parentPath: String?,
        name: String
    ): Result<CreateWorkspaceResponse> = Result.failure(UnsupportedOperationException("Not implemented"))
    suspend fun listModels(baseUrl: String, token: String): Result<ModelsResponse>
    suspend fun listSessions(baseUrl: String, token: String, source: String = "all"): Result<SessionsListResponse>
    suspend fun createSession(
        baseUrl: String,
        token: String,
        workspacePath: String?,
        model: String?,
        title: String?,
        executionPolicy: String? = null
    ): Result<SessionDetailResponse>
    suspend fun getSession(baseUrl: String, token: String, sessionId: String): Result<SessionDetailResponse>
    suspend fun uploadAttachment(
        baseUrl: String,
        token: String,
        fileName: String,
        mimeType: String,
        dataBase64: String
    ): Result<UploadAttachmentResponse> =
        Result.failure(UnsupportedOperationException("uploadAttachment not implemented"))
    suspend fun sendMessage(
        baseUrl: String,
        token: String,
        sessionId: String,
        content: String,
        model: String? = null,
        attachments: List<MessageAttachmentDto> = emptyList(),
        executionPolicy: String? = null
    ): Result<SendMessageResponse>
    suspend fun takeoverSession(
        baseUrl: String,
        token: String,
        desktopSessionId: String,
        content: String,
        model: String? = null,
        attachments: List<MessageAttachmentDto> = emptyList(),
        executionPolicy: String? = null
    ): Result<TakeoverSessionResponse> =
        Result.failure(UnsupportedOperationException("takeoverSession not implemented"))
    suspend fun updateExecutionPolicy(
        baseUrl: String,
        token: String,
        sessionId: String,
        executionPolicy: String
    ): Result<UpdateExecutionPolicyResponse> =
        Result.failure(UnsupportedOperationException("updateExecutionPolicy not implemented"))
    suspend fun resolveApproval(
        baseUrl: String,
        token: String,
        sessionId: String,
        approvalId: String,
        decision: String,
        switchToTurbo: Boolean = false,
        reason: String? = null
    ): Result<ResolveApprovalResponse> =
        Result.failure(UnsupportedOperationException("resolveApproval not implemented"))
    suspend fun cancelSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        confirmed: Boolean
    ): Result<CancelSessionResponse>
    suspend fun pauseSession(
        baseUrl: String,
        token: String,
        sessionId: String
    ): Result<PauseResumeSessionResponse> =
        Result.failure(UnsupportedOperationException("pauseSession not implemented"))
    suspend fun resumeSession(
        baseUrl: String,
        token: String,
        sessionId: String
    ): Result<PauseResumeSessionResponse> =
        Result.failure(UnsupportedOperationException("resumeSession not implemented"))
    suspend fun deleteSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        confirmed: Boolean
    ): Result<DeleteSessionResponse>
    suspend fun deleteDesktopSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        confirmed: Boolean
    ): Result<DeleteSessionResponse> = deleteSession(baseUrl, token, sessionId, confirmed)
    suspend fun readDocument(
        baseUrl: String,
        token: String,
        pathOrUri: String
    ): Result<ReadDocumentResponseDto> =
        Result.failure(UnsupportedOperationException("readDocument not implemented"))
    suspend fun getWorkspaceChanges(
        baseUrl: String,
        token: String,
        workspacePath: String
    ): Result<WorkspaceChangesResponse>
    suspend fun getFileDiff(
        baseUrl: String,
        token: String,
        workspacePath: String,
        file: String
    ): Result<FileDiffResponse>
    suspend fun getTerminalLogs(
        baseUrl: String,
        token: String,
        sessionId: String,
        limit: Int = 100
    ): Result<TerminalLogsResponse>
    suspend fun getTasks(baseUrl: String, token: String): Result<TasksResponse>
    suspend fun getUsageMetrics(baseUrl: String, token: String): Result<UsageMetricsResponseDto>
    suspend fun getUsageMetrics(
        baseUrl: String,
        token: String,
        forceRefresh: Boolean
    ): Result<UsageMetricsResponseDto> = getUsageMetrics(baseUrl, token)
    suspend fun updateWeeklyBudget(
        baseUrl: String,
        token: String,
        weeklyBudgetTokens: Long
    ): Result<UpdateBudgetResponseDto>
    suspend fun updateBudgets(
        baseUrl: String,
        token: String,
        request: UpdateBudgetRequestDto
    ): Result<UpdateBudgetResponseDto> {
        val weekly = request.weeklyBudgetTokens
        return if (weekly != null) {
            updateWeeklyBudget(baseUrl, token, weekly)
        } else {
            Result.failure(UnsupportedOperationException("updateBudgets not implemented"))
        }
    }
    suspend fun listSwarms(baseUrl: String, token: String): Result<SwarmListResponseDto>
    suspend fun getSwarm(
        baseUrl: String,
        token: String,
        swarmId: String,
        limit: Int = 80
    ): Result<SwarmDetailResponseDto>
}

class OkHttpBridgeApiClient(
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) : BridgeApiClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun health(baseUrl: String): Result<HealthResponse> =
        executeJson(baseUrl, "/api/health", token = null, method = "GET")

    override suspend fun healthWithTimeout(baseUrl: String, timeoutMs: Long): Result<HealthResponse> {
        val probeClient = httpClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/health",
            token = null,
            method = "GET",
            clientOverride = probeClient
        )
    }

    override suspend fun getServerInfo(baseUrl: String, token: String): Result<ServerInfoResponse> =
        executeJson(baseUrl, "/api/server/info", token = token, method = "GET")

    override suspend fun pair(
        baseUrl: String,
        code: String,
        deviceName: String
    ): Result<PairResponse> {
        val body = ProtocolJson.encodeToString(PairRequest(code = code, deviceName = deviceName))
        return executeJson(baseUrl, "/api/pair", token = null, method = "POST", bodyJson = body)
    }

    override suspend fun revoke(
        baseUrl: String,
        token: String,
        confirmed: Boolean
    ): Result<RevokeResponse> {
        val body = ProtocolJson.encodeToString(RevokeRequest(confirmed = confirmed))
        return executeJson(baseUrl, "/api/auth/revoke", token = token, method = "POST", bodyJson = body)
    }

    override suspend fun listWorkspaces(baseUrl: String, token: String): Result<WorkspacesResponse> =
        executeJson(baseUrl, "/api/workspaces", token = token, method = "GET")

    override suspend fun createWorkspace(
        baseUrl: String,
        token: String,
        parentPath: String?,
        name: String
    ): Result<CreateWorkspaceResponse> {
        val body = ProtocolJson.encodeToString(
            CreateWorkspaceRequest(
                parentPath = parentPath?.takeIf { it.isNotBlank() },
                name = name.trim()
            )
        )
        return executeJson(baseUrl, "/api/workspaces", token = token, method = "POST", bodyJson = body)
    }

    override suspend fun listModels(baseUrl: String, token: String): Result<ModelsResponse> =
        executeJson(baseUrl, "/api/models", token = token, method = "GET")

    override suspend fun listSessions(
        baseUrl: String,
        token: String,
        source: String
    ): Result<SessionsListResponse> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions",
            token = token,
            method = "GET",
            queryParams = mapOf("source" to source)
        )

    override suspend fun createSession(
        baseUrl: String,
        token: String,
        workspacePath: String?,
        model: String?,
        title: String?,
        executionPolicy: String?
    ): Result<SessionDetailResponse> {
        val body = ProtocolJson.encodeToString(
            CreateSessionRequest(
                workspacePath = workspacePath,
                model = model,
                title = title?.takeIf { it.isNotBlank() },
                executionPolicy = executionPolicy?.takeIf { it.isNotBlank() }
            )
        )
        return executeJson(baseUrl, "/api/sessions", token = token, method = "POST", bodyJson = body)
    }

    override suspend fun getSession(
        baseUrl: String,
        token: String,
        sessionId: String
    ): Result<SessionDetailResponse> =
        executeJson(baseUrl, "/api/sessions/$sessionId", token = token, method = "GET")

    override suspend fun uploadAttachment(
        baseUrl: String,
        token: String,
        fileName: String,
        mimeType: String,
        dataBase64: String
    ): Result<UploadAttachmentResponse> {
        val uploadClient = httpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        val body = ProtocolJson.encodeToString(
            UploadAttachmentRequest(
                fileName = fileName,
                mimeType = mimeType,
                dataBase64 = dataBase64
            )
        )
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/uploads",
            token = token,
            method = "POST",
            bodyJson = body,
            clientOverride = uploadClient
        )
    }

    override suspend fun sendMessage(
        baseUrl: String,
        token: String,
        sessionId: String,
        content: String,
        model: String?,
        attachments: List<MessageAttachmentDto>,
        executionPolicy: String?
    ): Result<SendMessageResponse> {
        val body = ProtocolJson.encodeToString(
            SendMessageRequest(
                content = content,
                model = model,
                executionPolicy = executionPolicy?.takeIf { it.isNotBlank() },
                attachments = attachments.takeIf { it.isNotEmpty() }
            )
        )
        return executeJson(
            baseUrl,
            "/api/sessions/$sessionId/messages",
            token = token,
            method = "POST",
            bodyJson = body
        )
    }

    override suspend fun takeoverSession(
        baseUrl: String,
        token: String,
        desktopSessionId: String,
        content: String,
        model: String?,
        attachments: List<MessageAttachmentDto>,
        executionPolicy: String?
    ): Result<TakeoverSessionResponse> {
        val body = ProtocolJson.encodeToString(
            SendMessageRequest(
                content = content,
                model = model,
                executionPolicy = executionPolicy?.takeIf { it.isNotBlank() },
                attachments = attachments.takeIf { it.isNotEmpty() }
            )
        )
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$desktopSessionId/takeover",
            token = token,
            method = "POST",
            bodyJson = body
        )
    }

    override suspend fun updateExecutionPolicy(
        baseUrl: String,
        token: String,
        sessionId: String,
        executionPolicy: String
    ): Result<UpdateExecutionPolicyResponse> {
        val body = ProtocolJson.encodeToString(
            UpdateExecutionPolicyRequest(executionPolicy = executionPolicy)
        )
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$sessionId/policy",
            token = token,
            method = "PUT",
            bodyJson = body
        )
    }

    override suspend fun resolveApproval(
        baseUrl: String,
        token: String,
        sessionId: String,
        approvalId: String,
        decision: String,
        switchToTurbo: Boolean,
        reason: String?
    ): Result<ResolveApprovalResponse> {
        val body = ProtocolJson.encodeToString(
            ResolveApprovalRequest(
                decision = decision,
                switchToTurbo = switchToTurbo,
                reason = reason?.takeIf { it.isNotBlank() }
            )
        )
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$sessionId/approvals/$approvalId",
            token = token,
            method = "POST",
            bodyJson = body
        )
    }

    override suspend fun cancelSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        confirmed: Boolean
    ): Result<CancelSessionResponse> {
        val body = ProtocolJson.encodeToString(ConfirmRequest(confirmed = confirmed))
        return executeJson(
            baseUrl,
            "/api/sessions/$sessionId/cancel",
            token = token,
            method = "POST",
            bodyJson = body
        )
    }

    override suspend fun pauseSession(
        baseUrl: String,
        token: String,
        sessionId: String
    ): Result<PauseResumeSessionResponse> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$sessionId/pause",
            token = token,
            method = "POST",
            bodyJson = "{}"
        )

    override suspend fun resumeSession(
        baseUrl: String,
        token: String,
        sessionId: String
    ): Result<PauseResumeSessionResponse> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$sessionId/resume",
            token = token,
            method = "POST",
            bodyJson = "{}"
        )

    override suspend fun deleteSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        confirmed: Boolean
    ): Result<DeleteSessionResponse> {
        val body = ProtocolJson.encodeToString(ConfirmRequest(confirmed = confirmed))
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$sessionId",
            token = token,
            method = "DELETE",
            bodyJson = body,
            queryParams = if (confirmed) mapOf("confirmed" to "true") else emptyMap(),
            extraHeaders = if (confirmed) mapOf("X-Confirmed" to "true") else emptyMap()
        )
    }

    override suspend fun deleteDesktopSession(
        baseUrl: String,
        token: String,
        sessionId: String,
        confirmed: Boolean
    ): Result<DeleteSessionResponse> {
        val body = ProtocolJson.encodeToString(ConfirmRequest(confirmed = confirmed))
        return executeJson(
            baseUrl = baseUrl,
            path = "/api/desktop/sessions/$sessionId",
            token = token,
            method = "DELETE",
            bodyJson = body,
            queryParams = if (confirmed) mapOf("confirmed" to "true") else emptyMap(),
            extraHeaders = if (confirmed) mapOf("X-Confirmed" to "true") else emptyMap()
        )
    }

    override suspend fun readDocument(
        baseUrl: String,
        token: String,
        pathOrUri: String
    ): Result<ReadDocumentResponseDto> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/files/read",
            token = token,
            method = "GET",
            queryParams = mapOf("path" to pathOrUri)
        )

    override suspend fun getWorkspaceChanges(
        baseUrl: String,
        token: String,
        workspacePath: String
    ): Result<WorkspaceChangesResponse> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/workspaces/changes",
            token = token,
            method = "GET",
            queryParams = mapOf("path" to workspacePath)
        )

    override suspend fun getFileDiff(
        baseUrl: String,
        token: String,
        workspacePath: String,
        file: String
    ): Result<FileDiffResponse> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/workspaces/diff",
            token = token,
            method = "GET",
            queryParams = mapOf("path" to workspacePath, "file" to file)
        )

    override suspend fun getTerminalLogs(
        baseUrl: String,
        token: String,
        sessionId: String,
        limit: Int
    ): Result<TerminalLogsResponse> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/sessions/$sessionId/terminal",
            token = token,
            method = "GET",
            queryParams = mapOf("limit" to limit.toString())
        )

    override suspend fun getTasks(baseUrl: String, token: String): Result<TasksResponse> =
        executeJson(baseUrl, "/api/tasks", token = token, method = "GET")

    override suspend fun getUsageMetrics(baseUrl: String, token: String): Result<UsageMetricsResponseDto> =
        getUsageMetrics(baseUrl, token, forceRefresh = false)

    override suspend fun getUsageMetrics(
        baseUrl: String,
        token: String,
        forceRefresh: Boolean
    ): Result<UsageMetricsResponseDto> =
        executeJson(
            baseUrl,
            if (forceRefresh) "/api/metrics/usage?refresh=1" else "/api/metrics/usage",
            token = token,
            method = "GET"
        )

    override suspend fun updateWeeklyBudget(
        baseUrl: String,
        token: String,
        weeklyBudgetTokens: Long
    ): Result<UpdateBudgetResponseDto> =
        updateBudgets(baseUrl, token, UpdateBudgetRequestDto(weeklyBudgetTokens = weeklyBudgetTokens))

    override suspend fun updateBudgets(
        baseUrl: String,
        token: String,
        request: UpdateBudgetRequestDto
    ): Result<UpdateBudgetResponseDto> {
        val body = ProtocolJson.encodeToString(request)
        return executeJson(baseUrl, "/api/metrics/budget", token = token, method = "PUT", bodyJson = body)
    }

    override suspend fun listSwarms(baseUrl: String, token: String): Result<SwarmListResponseDto> =
        executeJson(baseUrl, "/api/swarms", token = token, method = "GET")

    override suspend fun getSwarm(
        baseUrl: String,
        token: String,
        swarmId: String,
        limit: Int
    ): Result<SwarmDetailResponseDto> =
        executeJson(
            baseUrl = baseUrl,
            path = "/api/swarms/$swarmId",
            token = token,
            method = "GET",
            queryParams = mapOf("limit" to limit.toString())
        )

    private suspend inline fun <reified T> executeJson(
        baseUrl: String,
        path: String,
        token: String?,
        method: String,
        bodyJson: String? = null,
        queryParams: Map<String, String> = emptyMap(),
        extraHeaders: Map<String, String> = emptyMap(),
        clientOverride: OkHttpClient? = null
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val validatedBase = LanHostPolicy.validateBaseUrl(baseUrl).getOrThrow()
            val urlBuilder = "$validatedBase$path".toHttpUrlOrNull()?.newBuilder()
                ?: throw IllegalArgumentException("无效的请求地址：$validatedBase$path")
            queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

            val requestBuilder = Request.Builder()
                .url(urlBuilder.build())
                .header("Accept", "application/json")

            if (!token.isNullOrBlank()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }
            extraHeaders.forEach { (k, v) -> requestBuilder.header(k, v) }

            val requestBody = bodyJson?.toRequestBody(jsonMediaType)
            when (method) {
                "GET" -> requestBuilder.get()
                "POST" -> requestBuilder.post(requestBody ?: "{}".toRequestBody(jsonMediaType))
                "PUT" -> requestBuilder.put(requestBody ?: "{}".toRequestBody(jsonMediaType))
                "DELETE" -> requestBuilder.delete(requestBody)
                else -> requestBuilder.method(method, requestBody)
            }

            (clientOverride ?: httpClient).newCall(requestBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedError = runCatching {
                        ProtocolJson.decodeFromString<ErrorEnvelope>(rawBody).error
                    }.getOrNull()
                    throw BridgeApiException(
                        statusCode = response.code,
                        errorCode = parsedError?.code ?: "HTTP_${response.code}",
                        message = parsedError?.message ?: "请求失败（HTTP ${response.code}）",
                        requiresConfirmation = parsedError?.requiresConfirmation == true
                    )
                }
                ProtocolJson.decodeFromString<T>(rawBody)
            }
        }
    }

    companion object {
        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
