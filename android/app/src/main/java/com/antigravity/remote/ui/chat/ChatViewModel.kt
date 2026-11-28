package com.antigravity.remote.ui.chat

import com.antigravity.remote.data.model.ChatMessageDto
import com.antigravity.remote.data.model.EngineInfo
import com.antigravity.remote.data.model.HealthResponse
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ModelInfo
import com.antigravity.remote.data.model.ModelsResponse
import com.antigravity.remote.data.model.ProtocolJson
import com.antigravity.remote.data.model.SessionDetailDto
import com.antigravity.remote.data.model.SessionSummaryDto
import com.antigravity.remote.data.model.SessionsListResponse
import com.antigravity.remote.data.model.ToolCallDto
import com.antigravity.remote.data.model.WorkspaceInfo
import com.antigravity.remote.data.model.WorkspacesResponse
import com.antigravity.remote.data.model.WsEventEnvelope
import com.antigravity.remote.data.model.WsSessionDeltaPayload
import com.antigravity.remote.data.model.WsSessionStatePayload
import com.antigravity.remote.data.model.WsSessionThinkingPayload
import com.antigravity.remote.data.model.WsToolCallPayload
import com.antigravity.remote.data.model.WsToolResultPayload
import com.antigravity.remote.data.network.BridgeApiClient
import com.antigravity.remote.data.network.BridgeApiException
import com.antigravity.remote.data.network.BridgeWebSocketClient
import com.antigravity.remote.data.network.WsConnectionState
import com.antigravity.remote.data.storage.CredentialsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.decodeFromJsonElement
import java.util.UUID

const val MAX_UPLOAD_BYTES: Long = 25L * 1024L * 1024L

data class PendingAttachment(
    val localId: String,
    val uri: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val kind: String, // "image" | "video" | "file"
    val isUploading: Boolean = true,
    val uploaded: MessageAttachmentDto? = null,
    val error: String? = null
)

data class PendingUploadInput(
    val uri: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val kind: String,
    val readBase64: suspend () -> String
)

data class ChatUiState(
    val sessions: List<SessionSummaryDto> = emptyList(),
    val activeSession: SessionDetailDto? = null,
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val defaultModel: String = "",
    val selectedModelId: String? = null,
    val engineLabel: String = "",
    val engineReady: Boolean = true,
    val inputText: String = "",
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val isSending: Boolean = false,
    val showSessionSheet: Boolean = false,
    val showNewSessionDialog: Boolean = false,
    val preselectedWorkspacePath: String? = null,
    val pendingDeleteSession: SessionSummaryDto? = null,
    val pendingCancelSessionId: String? = null,
    val connectionState: WsConnectionState = WsConnectionState(),
    val errorBanner: String? = null
)

class ChatViewModel(
    private val apiClient: BridgeApiClient,
    private val wsClient: BridgeWebSocketClient,
    private val credentialsStore: CredentialsStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _uiState = MutableStateFlow(ChatUiState(connectionState = wsClient.connectionState.value))
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            wsClient.connectionState.collect { conn ->
                _uiState.update { it.copy(connectionState = conn) }
            }
        }
        scope.launch {
            wsClient.events.collect { event ->
                handleWsEvent(event)
            }
        }
        scope.launch {
            wsClient.reconnectedSignal.collect {
                refreshAll()
            }
        }
    }

    fun refreshAll() {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorBanner = null) }
            val (sessionsRes, workspacesRes, modelsRes, healthRes) = coroutineScope {
                val s = async { apiClient.listSessions(creds.baseUrl, creds.token) }
                val w = async { apiClient.listWorkspaces(creds.baseUrl, creds.token) }
                val m = async { apiClient.listModels(creds.baseUrl, creds.token) }
                val h = async {
                    runCatching { apiClient.health(creds.baseUrl) }
                        .getOrElse { Result.failure(it) }
                }
                RefreshBundle(s.await(), w.await(), m.await(), h.await())
            }

            val sessions = sessionsRes.getOrNull()?.sessions ?: _uiState.value.sessions
            val workspaces = workspacesRes.getOrNull()?.workspaces ?: _uiState.value.workspaces
            val modelsBody = modelsRes.getOrNull()
            val healthEngine = healthRes.getOrNull()?.engine
            val currentId = _uiState.value.activeSession?.id ?: sessions.firstOrNull()?.id

            _uiState.update { state ->
                state.copy(
                    sessions = sessions,
                    workspaces = workspaces,
                    models = modelsBody?.models ?: state.models,
                    defaultModel = modelsBody?.defaultModel ?: state.defaultModel,
                    engineLabel = healthEngine?.let(::mapEngineLabel) ?: state.engineLabel,
                    engineReady = healthEngine?.ready ?: state.engineReady,
                    isLoading = currentId != null,
                    hasLoadedOnce = state.hasLoadedOnce || currentId == null,
                    errorBanner = sessionsRes.exceptionOrNull()?.message
                )
            }

            if (currentId != null) {
                loadSessionDetail(creds.baseUrl, creds.token, currentId)
            }
        }
    }

    fun selectSession(sessionId: String) {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            _uiState.update {
                it.copy(
                    showSessionSheet = false,
                    pendingAttachments = emptyList(),
                    errorBanner = null
                )
            }
            loadSessionDetail(creds.baseUrl, creds.token, sessionId)
        }
    }

    private suspend fun loadSessionDetail(baseUrl: String, token: String, sessionId: String) {
        apiClient.getSession(baseUrl, token, sessionId)
            .onSuccess { resp ->
                _uiState.update { state ->
                    val isSameSession = state.activeSession?.id == resp.session.id
                    val resolvedModel = if (isSameSession && !state.selectedModelId.isNullOrBlank()) {
                        state.selectedModelId
                    } else {
                        resp.session.model.takeIf { it.isNotBlank() }
                    }
                    val detailWithModel = if (!resolvedModel.isNullOrBlank() && resp.session.model != resolvedModel) {
                        resp.session.copy(model = resolvedModel)
                    } else {
                        resp.session
                    }
                    val updatedList = state.sessions.map {
                        if (it.id == detailWithModel.id) detailWithModel.toSummary() else it
                    }
                    state.copy(
                        activeSession = detailWithModel,
                        selectedModelId = resolvedModel,
                        sessions = updatedList,
                        isLoading = false,
                        hasLoadedOnce = true
                    )
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorBanner = err.message ?: "加载会话失败"
                    )
                }
            }
    }

    fun updateInputText(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun selectModel(modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { state ->
            val active = state.activeSession
            val updatedActive = active?.copy(model = trimmed)
            val updatedSessions = if (active != null) {
                state.sessions.map { if (it.id == active.id) it.copy(model = trimmed) else it }
            } else {
                state.sessions
            }
            state.copy(
                selectedModelId = trimmed,
                activeSession = updatedActive,
                sessions = updatedSessions
            )
        }
    }

    fun setSessionSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showSessionSheet = visible) }
    }

    fun setNewSessionDialogVisible(visible: Boolean) {
        _uiState.update {
            it.copy(
                showNewSessionDialog = visible,
                preselectedWorkspacePath = if (visible) it.preselectedWorkspacePath else null
            )
        }
    }

    fun openNewSessionDialog(workspacePath: String? = null) {
        _uiState.update {
            it.copy(
                showNewSessionDialog = true,
                preselectedWorkspacePath = workspacePath?.takeIf { path -> path.isNotBlank() }
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorBanner = null) }
    }

    fun addPendingAttachments(items: List<PendingUploadInput>) {
        if (items.isEmpty()) return
        val creds = credentialsStore.credentials.value ?: return

        items.forEach { item ->
            val safeName = item.fileName.ifBlank { "attachment" }
            if (item.size > MAX_UPLOAD_BYTES) {
                _uiState.update {
                    it.copy(errorBanner = "「$safeName」超过 25 MB 限制，无法上传")
                }
                return@forEach
            }

            val localId = "att_local_${UUID.randomUUID()}"
            val pending = PendingAttachment(
                localId = localId,
                uri = item.uri,
                fileName = safeName,
                mimeType = item.mimeType.ifBlank { "application/octet-stream" },
                size = item.size.coerceAtLeast(0L),
                kind = item.kind.ifBlank { "file" },
                isUploading = true
            )
            _uiState.update { state ->
                state.copy(
                    pendingAttachments = state.pendingAttachments + pending,
                    errorBanner = null
                )
            }

            scope.launch {
                val uploadResult = withContext(ioDispatcher) {
                    runCatching {
                        val base64 = item.readBase64()
                        if (base64.isBlank()) {
                            throw IllegalArgumentException("文件内容为空")
                        }
                        val approxDecodedBytes = (base64.length.toLong() * 3L) / 4L
                        if (approxDecodedBytes > MAX_UPLOAD_BYTES + 1024L) {
                            throw IllegalArgumentException("超过 25 MB 上传限制")
                        }
                        apiClient.uploadAttachment(
                            baseUrl = creds.baseUrl,
                            token = creds.token,
                            fileName = safeName,
                            mimeType = pending.mimeType,
                            dataBase64 = base64
                        ).getOrThrow()
                    }
                }

                uploadResult
                    .onSuccess { resp ->
                        _uiState.update { state ->
                            state.copy(
                                pendingAttachments = state.pendingAttachments.map { cur ->
                                    if (cur.localId == localId) {
                                        cur.copy(
                                            isUploading = false,
                                            uploaded = resp.attachment,
                                            size = resp.attachment.size.takeIf { it > 0L } ?: cur.size,
                                            error = null
                                        )
                                    } else {
                                        cur
                                    }
                                }
                            )
                        }
                    }
                    .onFailure { err ->
                        val msg = err.message ?: "上传失败"
                        _uiState.update { state ->
                            state.copy(
                                pendingAttachments = state.pendingAttachments.map { cur ->
                                    if (cur.localId == localId) {
                                        cur.copy(isUploading = false, error = msg)
                                    } else {
                                        cur
                                    }
                                },
                                errorBanner = "上传「$safeName」失败：$msg"
                            )
                        }
                    }
            }
        }
    }

    fun removePendingAttachment(localId: String) {
        _uiState.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.localId == localId })
        }
    }

    fun createSession(workspacePath: String?, model: String?, title: String?) {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            _uiState.update {
                it.copy(
                    showNewSessionDialog = false,
                    preselectedWorkspacePath = null,
                    isLoading = true,
                    errorBanner = null
                )
            }
            apiClient.createSession(creds.baseUrl, creds.token, workspacePath, model, title)
                .onSuccess { resp ->
                    val summary = resp.session.toSummary()
                    _uiState.update { state ->
                        state.copy(
                            activeSession = resp.session,
                            selectedModelId = resp.session.model.takeIf { it.isNotBlank() },
                            sessions = listOf(summary) + state.sessions.filterNot { it.id == summary.id },
                            pendingAttachments = emptyList(),
                            isLoading = false,
                            hasLoadedOnce = true
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorBanner = err.message ?: "创建会话失败")
                    }
                }
        }
    }

    fun sendMessage() {
        val creds = credentialsStore.credentials.value ?: return
        val currentState = _uiState.value
        val session = currentState.activeSession ?: return
        val content = currentState.inputText.trim()
        val previousPending = currentState.pendingAttachments
        val hasUploading = previousPending.any { it.isUploading }
        val readyAttachments = previousPending.mapNotNull { it.uploaded }
        if ((content.isEmpty() && readyAttachments.isEmpty()) ||
            hasUploading ||
            (!session.readOnly && session.runState == "running") ||
            currentState.isSending
        ) {
            return
        }

        val effectiveModel = currentState.selectedModelId?.takeIf { it.isNotBlank() }
            ?: session.model.takeIf { it.isNotBlank() }

        if (session.readOnly) {
            scope.launch {
                val takeoverModel = effectiveModel
                    ?: _uiState.value.defaultModel.takeIf { it.isNotBlank() }
                _uiState.update { state ->
                    val updatedActive = if (!takeoverModel.isNullOrBlank()) {
                        state.activeSession?.copy(model = takeoverModel)
                    } else {
                        state.activeSession
                    }
                    state.copy(
                        activeSession = updatedActive,
                        isSending = true,
                        inputText = "",
                        pendingAttachments = emptyList(),
                        errorBanner = null
                    )
                }
                apiClient.takeoverSession(
                    baseUrl = creds.baseUrl,
                    token = creds.token,
                    desktopSessionId = session.id,
                    content = content,
                    model = takeoverModel,
                    attachments = readyAttachments
                )
                    .onSuccess { resp ->
                        val baseSession = resp.session
                        val existingIds = baseSession.messages.map { it.id }.toSet()
                        val mergedMessages = buildList {
                            addAll(baseSession.messages)
                            if (resp.userMessageId.isNotBlank() && resp.userMessageId !in existingIds) {
                                add(
                                    ChatMessageDto(
                                        id = resp.userMessageId,
                                        role = "user",
                                        content = content,
                                        attachments = readyAttachments,
                                        status = "completed"
                                    )
                                )
                            }
                            if (resp.assistantMessageId.isNotBlank() && resp.assistantMessageId !in existingIds) {
                                add(
                                    ChatMessageDto(
                                        id = resp.assistantMessageId,
                                        role = "assistant",
                                        content = "",
                                        status = "streaming"
                                    )
                                )
                            }
                        }
                        val nextRunState = if (baseSession.runState == "idle" && resp.assistantMessageId.isNotBlank()) {
                            "running"
                        } else {
                            baseSession.runState
                        }
                        val resolvedModel = takeoverModel ?: baseSession.model
                        val interactiveSession = baseSession.copy(
                            readOnly = false,
                            model = resolvedModel,
                            runState = nextRunState,
                            messages = mergedMessages,
                            messageCount = mergedMessages.size.coerceAtLeast(baseSession.messageCount)
                        )
                        val summary = interactiveSession.toSummary()
                        _uiState.update { state ->
                            state.copy(
                                activeSession = interactiveSession,
                                selectedModelId = resolvedModel.takeIf { it.isNotBlank() },
                                sessions = listOf(summary) + state.sessions.filterNot { it.id == summary.id },
                                isSending = false
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isSending = false,
                                inputText = content,
                                pendingAttachments = previousPending,
                                errorBanner = err.message ?: "接管桌面会话失败"
                            )
                        }
                    }
            }
            return
        }

        scope.launch {
            _uiState.update { state ->
                val updatedActive = if (!effectiveModel.isNullOrBlank()) {
                    state.activeSession?.copy(model = effectiveModel)
                } else {
                    state.activeSession
                }
                state.copy(
                    activeSession = updatedActive,
                    isSending = true,
                    inputText = "",
                    pendingAttachments = emptyList(),
                    errorBanner = null
                )
            }
            apiClient.sendMessage(
                baseUrl = creds.baseUrl,
                token = creds.token,
                sessionId = session.id,
                content = content,
                model = effectiveModel,
                attachments = readyAttachments
            )
                .onSuccess { resp ->
                    val optimisticUser = ChatMessageDto(
                        id = resp.userMessageId.ifBlank { "local_u_${System.currentTimeMillis()}" },
                        role = "user",
                        content = content,
                        attachments = readyAttachments,
                        status = "completed"
                    )
                    val optimisticAssistant = ChatMessageDto(
                        id = resp.assistantMessageId.ifBlank { "local_a_${System.currentTimeMillis()}" },
                        role = "assistant",
                        content = "",
                        status = "streaming"
                    )
                    _uiState.update { state ->
                        val active = state.activeSession
                        if (active != null && active.id == session.id) {
                            val existingIds = active.messages.map { it.id }.toSet()
                            val appended = buildList {
                                addAll(active.messages)
                                if (optimisticUser.id !in existingIds) add(optimisticUser)
                                if (optimisticAssistant.id !in existingIds) add(optimisticAssistant)
                            }
                            val updatedActive = active.copy(
                                model = effectiveModel ?: active.model,
                                runState = "running",
                                messages = appended,
                                messageCount = appended.size
                            )
                            state.copy(
                                activeSession = updatedActive,
                                sessions = state.sessions.map {
                                    if (it.id == session.id) {
                                        (resp.session ?: updatedActive.toSummary()).let { s ->
                                            if (!effectiveModel.isNullOrBlank()) s.copy(model = effectiveModel) else s
                                        }
                                    } else {
                                        it
                                    }
                                },
                                isSending = false
                            )
                        } else {
                            state.copy(isSending = false)
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            inputText = content,
                            pendingAttachments = previousPending,
                            errorBanner = err.message ?: "发送消息失败"
                        )
                    }
                }
        }
    }

    // High-risk 2-step confirmation: Cancel running task
    fun requestCancelActiveRun() {
        val active = _uiState.value.activeSession ?: return
        if (active.runState == "running") {
            _uiState.update { it.copy(pendingCancelSessionId = active.id) }
        }
    }

    fun dismissCancelDialog() {
        _uiState.update { it.copy(pendingCancelSessionId = null) }
    }

    fun confirmCancelActiveRun() {
        val creds = credentialsStore.credentials.value ?: return
        val sessionId = _uiState.value.pendingCancelSessionId ?: return
        _uiState.update { it.copy(pendingCancelSessionId = null) }
        scope.launch {
            apiClient.cancelSession(creds.baseUrl, creds.token, sessionId, confirmed = true)
                .onSuccess { resp ->
                    updateSessionRunState(sessionId, resp.runState)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorBanner = err.message ?: "中止任务失败") }
                }
        }
    }

    // High-risk 2-step confirmation: Delete session (supports both remote and desktop sessions)
    fun requestDeleteSession(session: SessionSummaryDto) {
        _uiState.update { it.copy(pendingDeleteSession = session) }
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(pendingDeleteSession = null) }
    }

    fun confirmDeleteSession() {
        val creds = credentialsStore.credentials.value ?: return
        val target = _uiState.value.pendingDeleteSession ?: return
        _uiState.update { it.copy(pendingDeleteSession = null) }
        scope.launch {
            val result = if (target.readOnly) {
                apiClient.deleteDesktopSession(creds.baseUrl, creds.token, target.id, confirmed = true)
            } else {
                apiClient.deleteSession(creds.baseUrl, creds.token, target.id, confirmed = true)
            }
            result
                .onSuccess {
                    _uiState.update { state ->
                        val remaining = state.sessions.filterNot { it.id == target.id }
                        val nextActive = if (state.activeSession?.id == target.id) null else state.activeSession
                        state.copy(
                            sessions = remaining,
                            activeSession = nextActive,
                            selectedModelId = if (nextActive == null) null else state.selectedModelId
                        )
                    }
                    if (_uiState.value.activeSession == null) {
                        _uiState.value.sessions.firstOrNull()?.let { selectSession(it.id) }
                    }
                }
                .onFailure { err ->
                    val msg = if (err is BridgeApiException && err.requiresConfirmation) {
                        "该操作需要二次确认"
                    } else {
                        err.message ?: "删除会话失败"
                    }
                    _uiState.update { it.copy(errorBanner = msg) }
                }
        }
    }

    fun reconnect() {
        wsClient.reconnectNow()
    }

    internal fun handleWsEvent(event: WsEventEnvelope) {
        val sessionId = event.sessionId ?: return
        when (event.type) {
            "session.delta" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsSessionDeltaPayload>(event.payload)
                }.getOrNull() ?: return
                mutateActiveMessage(sessionId, payload.messageId) { msg ->
                    val nextContent = payload.content ?: (msg.content + payload.delta)
                    msg.copy(content = nextContent, status = "streaming")
                }
            }

            "session.thinking" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsSessionThinkingPayload>(event.payload)
                }.getOrNull() ?: return
                mutateActiveMessage(sessionId, payload.messageId) { msg ->
                    val nextThinking = payload.thinking ?: ((msg.thinking ?: "") + payload.delta)
                    msg.copy(thinking = nextThinking, status = "streaming")
                }
            }

            "session.tool_call" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsToolCallPayload>(event.payload)
                }.getOrNull() ?: return
                mutateActiveMessage(sessionId, payload.messageId) { msg ->
                    val updatedTool = ToolCallDto(
                        id = payload.toolCallId,
                        name = payload.name,
                        args = payload.args,
                        status = payload.status
                    )
                    val exists = msg.toolCalls.any { it.id == payload.toolCallId }
                    val newTools = if (exists) {
                        msg.toolCalls.map { if (it.id == payload.toolCallId) updatedTool else it }
                    } else {
                        msg.toolCalls + updatedTool
                    }
                    msg.copy(toolCalls = newTools, status = "streaming")
                }
            }

            "session.tool_result" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsToolResultPayload>(event.payload)
                }.getOrNull() ?: return
                mutateActiveMessage(sessionId, payload.messageId) { msg ->
                    val exists = msg.toolCalls.any { it.id == payload.toolCallId }
                    val newTools = if (exists) {
                        msg.toolCalls.map {
                            if (it.id == payload.toolCallId) {
                                it.copy(
                                    status = payload.status,
                                    output = payload.output ?: it.output,
                                    error = payload.error ?: it.error
                                )
                            } else {
                                it
                            }
                        }
                    } else {
                        msg.toolCalls + ToolCallDto(
                            id = payload.toolCallId,
                            name = payload.name.ifBlank { "tool" },
                            status = payload.status,
                            output = payload.output,
                            error = payload.error
                        )
                    }
                    msg.copy(toolCalls = newTools)
                }
            }

            "session.state" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsSessionStatePayload>(event.payload)
                }.getOrNull() ?: return
                updateSessionRunState(sessionId, payload.runState, payload.messageId, payload.error)
            }
        }
    }

    private fun mutateActiveMessage(
        sessionId: String,
        messageId: String,
        transform: (ChatMessageDto) -> ChatMessageDto
    ) {
        _uiState.update { state ->
            val active = state.activeSession ?: return@update state
            if (active.id != sessionId) return@update state
            val exists = active.messages.any { it.id == messageId }
            val updatedMessages = if (exists) {
                active.messages.map { if (it.id == messageId) transform(it) else it }
            } else {
                active.messages + transform(
                    ChatMessageDto(id = messageId, role = "assistant", content = "", status = "streaming")
                )
            }
            state.copy(
                activeSession = active.copy(
                    runState = "running",
                    messages = updatedMessages,
                    messageCount = updatedMessages.size
                )
            )
        }
    }

    private fun updateSessionRunState(
        sessionId: String,
        runState: String,
        messageId: String? = null,
        errorText: String? = null
    ) {
        _uiState.update { state ->
            val updatedList = state.sessions.map {
                if (it.id == sessionId) it.copy(runState = runState) else it
            }
            val active = state.activeSession
            val updatedActive = if (active != null && active.id == sessionId) {
                val isTerminal = runState != "running" && runState != "cancelling"
                val updatedMessages = if (isTerminal) {
                    active.messages.map { msg ->
                        if (msg.id == messageId || msg.status == "streaming") {
                            msg.copy(status = if (runState == "error") "error" else "completed")
                        } else {
                            msg
                        }
                    }
                } else {
                    active.messages
                }
                active.copy(runState = runState, messages = updatedMessages)
            } else {
                active
            }
            state.copy(
                sessions = updatedList,
                activeSession = updatedActive,
                errorBanner = errorText ?: state.errorBanner
            )
        }
    }

    private data class RefreshBundle(
        val sessions: Result<SessionsListResponse>,
        val workspaces: Result<WorkspacesResponse>,
        val models: Result<ModelsResponse>,
        val health: Result<HealthResponse>
    )
}

internal fun mapEngineLabel(engine: EngineInfo): String = when (engine.driver.lowercase()) {
    "desktop-api" -> "已直连电脑 Antigravity 桌面端"
    "python-sdk" -> "已连接电脑 Antigravity SDK 引擎"
    "agy-cli" -> "已连接电脑 Antigravity 命令行引擎"
    else -> engine.message?.trim().orEmpty().ifBlank { "已连接电脑端桥接服务" }
}
