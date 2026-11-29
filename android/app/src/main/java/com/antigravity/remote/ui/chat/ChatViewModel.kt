package com.antigravity.remote.ui.chat

import com.antigravity.remote.data.model.ChatMessageDto
import com.antigravity.remote.data.model.EngineInfo
import com.antigravity.remote.data.model.ExecutionPolicies
import com.antigravity.remote.data.model.HealthResponse
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ModelInfo
import com.antigravity.remote.data.model.ModelsResponse
import com.antigravity.remote.data.model.PendingApprovalDto
import com.antigravity.remote.data.model.ProtocolJson
import com.antigravity.remote.data.model.SessionDetailDto
import com.antigravity.remote.data.model.SessionSummaryDto
import com.antigravity.remote.data.model.SessionsListResponse
import com.antigravity.remote.data.model.ToolCallDto
import com.antigravity.remote.data.model.WorkspaceInfo
import com.antigravity.remote.data.model.WorkspacesResponse
import com.antigravity.remote.data.model.WsApprovalRequiredPayload
import com.antigravity.remote.data.model.WsApprovalResolvedPayload
import com.antigravity.remote.data.model.WsEventEnvelope
import com.antigravity.remote.data.model.WsPolicyChangedPayload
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

data class TaskProgressSnapshot(
    val sessionId: String,
    val phase: String, // "starting" | "thinking" | "tool" | "approval" | "responding" | "cancelling"
    val headline: String,
    val detail: String = "",
    val completedSteps: Int = 0,
    val totalSteps: Int = 0,
    val startedAtMs: Long = System.currentTimeMillis()
)

data class ChatUiState(
    val sessions: List<SessionSummaryDto> = emptyList(),
    val activeSession: SessionDetailDto? = null,
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val workspaceParentRoots: List<String> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val defaultModel: String = "",
    val selectedModelId: String? = null,
    val selectedExecutionPolicy: String = ExecutionPolicies.DEFAULT,
    val engineLabel: String = "",
    val engineReady: Boolean = true,
    val engineSupportsExecutionPolicy: Boolean = false,
    val resolvingApprovalIds: Set<String> = emptySet(),
    val taskProgressBySession: Map<String, TaskProgressSnapshot> = emptyMap(),
    val inputText: String = "",
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val isSending: Boolean = false,
    val showSessionSheet: Boolean = false,
    val showNewSessionDialog: Boolean = false,
    val showNewFolderDialog: Boolean = false,
    val isCreatingFolder: Boolean = false,
    val newFolderError: String? = null,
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
            val workspacesBody = workspacesRes.getOrNull()
            val workspaces = workspacesBody?.workspaces ?: _uiState.value.workspaces
            val parentRoots = workspacesBody?.parentRoots?.takeIf { it.isNotEmpty() }
                ?: _uiState.value.workspaceParentRoots
            val modelsBody = modelsRes.getOrNull()
            val healthEngine = healthRes.getOrNull()?.engine
            val currentId = _uiState.value.activeSession?.id ?: sessions.firstOrNull()?.id

            _uiState.update { state ->
                state.copy(
                    sessions = sessions,
                    workspaces = workspaces,
                    workspaceParentRoots = parentRoots,
                    models = modelsBody?.models ?: state.models,
                    defaultModel = modelsBody?.defaultModel ?: state.defaultModel,
                    engineLabel = healthEngine?.let(::mapEngineLabel) ?: state.engineLabel,
                    engineReady = healthEngine?.ready ?: state.engineReady,
                    engineSupportsExecutionPolicy = healthEngine?.supportsExecutionPolicy ?: state.engineSupportsExecutionPolicy,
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
                    val resolvedPolicy = if (resp.session.readOnly) {
                        state.selectedExecutionPolicy
                    } else {
                        ExecutionPolicies.normalize(resp.session.executionPolicy)
                    }
                    val updatedList = state.sessions.map {
                        if (it.id == detailWithModel.id) detailWithModel.toSummary() else it
                    }
                    val isDetailRunning = detailWithModel.runState == "running" ||
                        detailWithModel.runState == "paused" ||
                        detailWithModel.runState == "cancelling"
                    val nextProgressMap = if (isDetailRunning) {
                        val existing = state.taskProgressBySession[detailWithModel.id]
                        if (existing != null && existing.phase != "paused" && detailWithModel.runState != "paused") {
                            state.taskProgressBySession
                        } else {
                            val inferredStartMs = existing?.startedAtMs ?: parseIsoTimestampMs(
                                detailWithModel.messages.lastOrNull()?.createdAt
                                    ?: detailWithModel.updatedAt
                            ) ?: System.currentTimeMillis()
                            val phase = when (detailWithModel.runState) {
                                "paused" -> "paused"
                                "cancelling" -> "cancelling"
                                else -> "thinking"
                            }
                            val headline = when (detailWithModel.runState) {
                                "paused" -> "任务已暂停"
                                "cancelling" -> "正在中止任务…"
                                else -> "任务正在运行中…"
                            }
                            state.taskProgressBySession + (
                                detailWithModel.id to TaskProgressSnapshot(
                                    sessionId = detailWithModel.id,
                                    phase = phase,
                                    headline = headline,
                                    detail = if (detailWithModel.runState == "paused") "点击「继续」后将从当前步骤恢复" else "",
                                    completedSteps = existing?.completedSteps ?: 0,
                                    totalSteps = existing?.totalSteps ?: 0,
                                    startedAtMs = inferredStartMs
                                )
                            )
                        }
                    } else {
                        state.taskProgressBySession - detailWithModel.id
                    }
                    state.copy(
                        activeSession = detailWithModel,
                        selectedModelId = resolvedModel,
                        selectedExecutionPolicy = resolvedPolicy,
                        sessions = updatedList,
                        taskProgressBySession = nextProgressMap,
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

    fun selectExecutionPolicy(policy: String) {
        val normalized = ExecutionPolicies.normalize(policy)
        val previousState = _uiState.value
        val active = previousState.activeSession

        _uiState.update { state ->
            val currentActive = state.activeSession
            val updatedActive = if (currentActive != null && !currentActive.readOnly) {
                currentActive.copy(
                    executionPolicy = normalized,
                    pendingApprovals = if (normalized == ExecutionPolicies.TURBO) emptyList() else currentActive.pendingApprovals,
                    pendingApprovalCount = if (normalized == ExecutionPolicies.TURBO) 0 else currentActive.pendingApprovalCount
                )
            } else {
                currentActive
            }
            val updatedSessions = if (currentActive != null && !currentActive.readOnly) {
                state.sessions.map {
                    if (it.id == currentActive.id) {
                        it.copy(
                            executionPolicy = normalized,
                            pendingApprovalCount = if (normalized == ExecutionPolicies.TURBO) 0 else it.pendingApprovalCount
                        )
                    } else {
                        it
                    }
                }
            } else {
                state.sessions
            }
            state.copy(
                selectedExecutionPolicy = normalized,
                activeSession = updatedActive,
                sessions = updatedSessions
            )
        }

        val creds = credentialsStore.credentials.value ?: return
        if (active != null && !active.readOnly) {
            scope.launch {
                apiClient.updateExecutionPolicy(creds.baseUrl, creds.token, active.id, normalized)
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(errorBanner = err.message ?: "切换命令审批模式失败")
                        }
                    }
            }
        }
    }

    fun resolvePendingApproval(
        approvalId: String,
        allow: Boolean,
        switchToTurbo: Boolean = false
    ) {
        val creds = credentialsStore.credentials.value ?: return
        val active = _uiState.value.activeSession ?: return
        if (approvalId.isBlank() || approvalId in _uiState.value.resolvingApprovalIds) return

        _uiState.update { it.copy(resolvingApprovalIds = it.resolvingApprovalIds + approvalId, errorBanner = null) }
        val decision = if (allow || switchToTurbo) "allow" else "deny"

        scope.launch {
            apiClient.resolveApproval(
                baseUrl = creds.baseUrl,
                token = creds.token,
                sessionId = active.id,
                approvalId = approvalId,
                decision = decision,
                switchToTurbo = switchToTurbo
            )
                .onSuccess { resp ->
                    val nextPolicy = ExecutionPolicies.normalize(resp.executionPolicy)
                    _uiState.update { state ->
                        val cur = state.activeSession
                        val updatedActive = if (cur != null && cur.id == active.id) {
                            val remaining = if (switchToTurbo || nextPolicy == ExecutionPolicies.TURBO) {
                                emptyList()
                            } else {
                                cur.pendingApprovals.filterNot { it.id == approvalId }
                            }
                            cur.copy(
                                executionPolicy = nextPolicy,
                                pendingApprovals = remaining,
                                pendingApprovalCount = remaining.size
                            )
                        } else {
                            cur
                        }
                        val updatedSessions = state.sessions.map {
                            if (it.id == active.id) {
                                it.copy(
                                    executionPolicy = nextPolicy,
                                    pendingApprovalCount = updatedActive?.pendingApprovals?.size ?: 0
                                )
                            } else {
                                it
                            }
                        }
                        state.copy(
                            activeSession = updatedActive,
                            selectedExecutionPolicy = if (cur?.id == active.id) nextPolicy else state.selectedExecutionPolicy,
                            sessions = updatedSessions,
                            resolvingApprovalIds = state.resolvingApprovalIds - approvalId
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            resolvingApprovalIds = it.resolvingApprovalIds - approvalId,
                            errorBanner = err.message ?: "提交审批结果失败"
                        )
                    }
                }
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

    fun setNewFolderDialogVisible(visible: Boolean) {
        _uiState.update {
            it.copy(
                showNewFolderDialog = visible,
                newFolderError = if (visible) null else it.newFolderError
            )
        }
    }

    fun clearNewFolderError() {
        _uiState.update { it.copy(newFolderError = null) }
    }

    fun createWorkspaceFolder(
        parentPath: String?,
        folderName: String,
        openNewSessionAfter: Boolean = true
    ) {
        val creds = credentialsStore.credentials.value ?: return
        val trimmedName = folderName.trim()
        if (trimmedName.isBlank()) {
            _uiState.update { it.copy(newFolderError = "请输入文件夹名称") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isCreatingFolder = true, newFolderError = null) }
            apiClient.createWorkspace(creds.baseUrl, creds.token, parentPath, trimmedName)
                .onSuccess { resp ->
                    val nextWorkspaces = resp.workspaces.ifEmpty {
                        (_uiState.value.workspaces + resp.workspace).distinctBy { it.path.lowercase() }
                    }
                    val nextParents = resp.parentRoots.ifEmpty { _uiState.value.workspaceParentRoots }
                    _uiState.update { state ->
                        state.copy(
                            workspaces = nextWorkspaces,
                            workspaceParentRoots = nextParents,
                            isCreatingFolder = false,
                            showNewFolderDialog = false,
                            newFolderError = null,
                            preselectedWorkspacePath = if (openNewSessionAfter) resp.workspace.path else state.preselectedWorkspacePath,
                            showNewSessionDialog = if (openNewSessionAfter) true else state.showNewSessionDialog
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isCreatingFolder = false,
                            newFolderError = err.message ?: "新建文件夹失败，请重试"
                        )
                    }
                }
        }
    }

    fun createSession(
        workspacePath: String?,
        model: String?,
        title: String?,
        executionPolicy: String = ExecutionPolicies.DEFAULT
    ) {
        val creds = credentialsStore.credentials.value ?: return
        val normalizedPolicy = ExecutionPolicies.normalize(executionPolicy)
        scope.launch {
            _uiState.update {
                it.copy(
                    showNewSessionDialog = false,
                    preselectedWorkspacePath = null,
                    isLoading = true,
                    errorBanner = null
                )
            }
            apiClient.createSession(creds.baseUrl, creds.token, workspacePath, model, title, normalizedPolicy)
                .onSuccess { resp ->
                    val summary = resp.session.toSummary()
                    _uiState.update { state ->
                        state.copy(
                            activeSession = resp.session,
                            selectedModelId = resp.session.model.takeIf { it.isNotBlank() },
                            selectedExecutionPolicy = ExecutionPolicies.normalize(resp.session.executionPolicy),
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
            (!session.readOnly && (session.runState == "running" || session.runState == "paused")) ||
            currentState.isSending
        ) {
            return
        }

        val effectiveModel = currentState.selectedModelId?.takeIf { it.isNotBlank() }
            ?: session.model.takeIf { it.isNotBlank() }
        val effectivePolicy = ExecutionPolicies.normalize(currentState.selectedExecutionPolicy)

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
                    attachments = readyAttachments,
                    executionPolicy = effectivePolicy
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
                            val progress = TaskProgressSnapshot(
                                sessionId = interactiveSession.id,
                                phase = "starting",
                                headline = "正在接管任务并启动执行…",
                                detail = content.take(48)
                            )
                            state.copy(
                                activeSession = interactiveSession,
                                selectedModelId = resolvedModel.takeIf { it.isNotBlank() },
                                sessions = listOf(summary) + state.sessions.filterNot { it.id == summary.id },
                                taskProgressBySession = state.taskProgressBySession + (interactiveSession.id to progress),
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
                attachments = readyAttachments,
                executionPolicy = effectivePolicy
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
                            val progress = TaskProgressSnapshot(
                                sessionId = session.id,
                                phase = "starting",
                                headline = "已发送指令，等待电脑端响应…",
                                detail = content.take(48)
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
                                taskProgressBySession = state.taskProgressBySession + (session.id to progress),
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

    // High-risk 2-step confirmation: Cancel running or paused task
    fun requestCancelActiveRun() {
        val active = _uiState.value.activeSession ?: return
        if (active.runState == "running" || active.runState == "paused") {
            _uiState.update { it.copy(pendingCancelSessionId = active.id) }
        }
    }

    fun pauseActiveRun() {
        val creds = credentialsStore.credentials.value ?: return
        val active = _uiState.value.activeSession ?: return
        if (active.readOnly || active.runState != "running") return
        scope.launch {
            apiClient.pauseSession(creds.baseUrl, creds.token, active.id)
                .onSuccess { resp ->
                    updateSessionRunState(active.id, resp.runState)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorBanner = err.message ?: "暂停任务失败") }
                }
        }
    }

    fun resumeActiveRun() {
        val creds = credentialsStore.credentials.value ?: return
        val active = _uiState.value.activeSession ?: return
        if (active.readOnly || active.runState != "paused") return
        scope.launch {
            apiClient.resumeSession(creds.baseUrl, creds.token, active.id)
                .onSuccess { resp ->
                    updateSessionRunState(active.id, resp.runState)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorBanner = err.message ?: "恢复任务失败") }
                }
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
                updateTaskProgress(sessionId) { prev ->
                    val steps = prev?.completedSteps ?: 0
                    TaskProgressSnapshot(
                        sessionId = sessionId,
                        phase = "responding",
                        headline = "正在生成回复…",
                        detail = if (steps > 0) "已完成 $steps 个执行步骤" else "",
                        completedSteps = steps,
                        totalSteps = prev?.totalSteps ?: steps,
                        startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                    )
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
                val snippet = (payload.thinking ?: payload.delta)
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .takeLast(56)
                updateTaskProgress(sessionId) { prev ->
                    TaskProgressSnapshot(
                        sessionId = sessionId,
                        phase = "thinking",
                        headline = "正在深度思考与规划…",
                        detail = snippet,
                        completedSteps = prev?.completedSteps ?: 0,
                        totalSteps = prev?.totalSteps ?: 0,
                        startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                    )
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
                val toolHeadline = humanizeToolProgressHeadline(payload.name)
                val toolDetail = extractToolProgressDetail(payload.args)
                updateTaskProgress(sessionId) { prev ->
                    val prevCompleted = prev?.completedSteps ?: 0
                    val nextTotal = maxOf((prev?.totalSteps ?: 0) + 1, prevCompleted + 1)
                    TaskProgressSnapshot(
                        sessionId = sessionId,
                        phase = "tool",
                        headline = toolHeadline,
                        detail = toolDetail,
                        completedSteps = prevCompleted,
                        totalSteps = nextTotal,
                        startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                    )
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
                updateTaskProgress(sessionId) { prev ->
                    val nextCompleted = (prev?.completedSteps ?: 0) + 1
                    val nextTotal = maxOf(prev?.totalSteps ?: nextCompleted, nextCompleted)
                    TaskProgressSnapshot(
                        sessionId = sessionId,
                        phase = "thinking",
                        headline = "已完成第 $nextCompleted 步，继续处理…",
                        detail = humanizeToolProgressHeadline(payload.name),
                        completedSteps = nextCompleted,
                        totalSteps = nextTotal,
                        startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                    )
                }
            }

            "session.state" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsSessionStatePayload>(event.payload)
                }.getOrNull() ?: return
                updateSessionRunState(sessionId, payload.runState, payload.messageId, payload.error)
            }

            "session.policy_changed" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsPolicyChangedPayload>(event.payload)
                }.getOrNull() ?: return
                val nextPolicy = ExecutionPolicies.normalize(payload.executionPolicy)
                _uiState.update { state ->
                    val updatedList = state.sessions.map {
                        if (it.id == sessionId) {
                            it.copy(
                                executionPolicy = nextPolicy,
                                pendingApprovalCount = if (nextPolicy == ExecutionPolicies.TURBO) 0 else it.pendingApprovalCount
                            )
                        } else {
                            it
                        }
                    }
                    val active = state.activeSession
                    val isActive = active != null && active.id == sessionId
                    val updatedActive = if (isActive) {
                        active!!.copy(
                            executionPolicy = nextPolicy,
                            pendingApprovals = if (nextPolicy == ExecutionPolicies.TURBO) emptyList() else active.pendingApprovals,
                            pendingApprovalCount = if (nextPolicy == ExecutionPolicies.TURBO) 0 else active.pendingApprovalCount
                        )
                    } else {
                        active
                    }
                    state.copy(
                        sessions = updatedList,
                        activeSession = updatedActive,
                        selectedExecutionPolicy = if (isActive) nextPolicy else state.selectedExecutionPolicy
                    )
                }
            }

            "session.approval_required" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsApprovalRequiredPayload>(event.payload)
                }.getOrNull() ?: return
                val incoming = payload.approval
                _uiState.update { state ->
                    val active = state.activeSession
                    val isActive = active != null && active.id == sessionId
                    val updatedActive = if (isActive) {
                        val existing = active!!.pendingApprovals
                        val merged = if (existing.any { it.id == incoming.id }) {
                            existing.map { if (it.id == incoming.id) incoming else it }
                        } else {
                            existing + incoming
                        }
                        active.copy(
                            pendingApprovals = merged,
                            pendingApprovalCount = merged.size
                        )
                    } else {
                        active
                    }
                    val updatedList = state.sessions.map {
                        if (it.id == sessionId) {
                            it.copy(
                                pendingApprovalCount = updatedActive?.pendingApprovals?.size
                                    ?: (it.pendingApprovalCount + 1)
                            )
                        } else {
                            it
                        }
                    }
                    state.copy(
                        sessions = updatedList,
                        activeSession = updatedActive,
                        taskProgressBySession = state.taskProgressBySession + (
                            sessionId to TaskProgressSnapshot(
                                sessionId = sessionId,
                                phase = "approval",
                                headline = "等待你审批终端命令",
                                detail = incoming.command.ifBlank { incoming.toolName },
                                completedSteps = state.taskProgressBySession[sessionId]?.completedSteps ?: 0,
                                totalSteps = state.taskProgressBySession[sessionId]?.totalSteps ?: 0,
                                startedAtMs = state.taskProgressBySession[sessionId]?.startedAtMs ?: System.currentTimeMillis()
                            )
                        )
                    )
                }
            }

            "session.approval_resolved" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsApprovalResolvedPayload>(event.payload)
                }.getOrNull() ?: return
                val nextPolicy = ExecutionPolicies.normalize(payload.executionPolicy)
                _uiState.update { state ->
                    val active = state.activeSession
                    val isActive = active != null && active.id == sessionId
                    val updatedActive = if (isActive) {
                        val remaining = active!!.pendingApprovals.filterNot { it.id == payload.approvalId }
                        active.copy(
                            executionPolicy = nextPolicy,
                            pendingApprovals = remaining,
                            pendingApprovalCount = remaining.size
                        )
                    } else {
                        active
                    }
                    val updatedList = state.sessions.map {
                        if (it.id == sessionId) {
                            it.copy(
                                executionPolicy = nextPolicy,
                                pendingApprovalCount = updatedActive?.pendingApprovals?.size
                                    ?: (it.pendingApprovalCount - 1).coerceAtLeast(0)
                            )
                        } else {
                            it
                        }
                    }
                    val nextProgressMap = if (payload.decision == "cancelled") {
                        state.taskProgressBySession - sessionId
                    } else {
                        val prev = state.taskProgressBySession[sessionId]
                        state.taskProgressBySession + (
                            sessionId to TaskProgressSnapshot(
                                sessionId = sessionId,
                                phase = "tool",
                                headline = if (payload.decision == "allow") "已允许执行，继续运行中…" else "已拒绝命令，等待 AI 调整…",
                                detail = prev?.detail.orEmpty(),
                                completedSteps = prev?.completedSteps ?: 0,
                                totalSteps = prev?.totalSteps ?: 0,
                                startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                            )
                        )
                    }
                    state.copy(
                        sessions = updatedList,
                        activeSession = updatedActive,
                        selectedExecutionPolicy = if (isActive) nextPolicy else state.selectedExecutionPolicy,
                        resolvingApprovalIds = state.resolvingApprovalIds - payload.approvalId,
                        taskProgressBySession = nextProgressMap
                    )
                }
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

    private fun updateTaskProgress(
        sessionId: String,
        build: (TaskProgressSnapshot?) -> TaskProgressSnapshot
    ) {
        _uiState.update { state ->
            val next = build(state.taskProgressBySession[sessionId])
            state.copy(taskProgressBySession = state.taskProgressBySession + (sessionId to next))
        }
    }

    private fun updateSessionRunState(
        sessionId: String,
        runState: String,
        messageId: String? = null,
        errorText: String? = null
    ) {
        _uiState.update { state ->
            val isTerminal = runState != "running" && runState != "paused" && runState != "cancelling"
            val updatedList = state.sessions.map {
                if (it.id == sessionId) it.copy(runState = runState) else it
            }
            val active = state.activeSession
            val updatedActive = if (active != null && active.id == sessionId) {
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
                active.copy(
                    runState = runState,
                    messages = updatedMessages,
                    pendingApprovals = if (isTerminal) emptyList() else active.pendingApprovals,
                    pendingApprovalCount = if (isTerminal) 0 else active.pendingApprovalCount
                )
            } else {
                active
            }
            val nextProgressMap = when {
                isTerminal -> state.taskProgressBySession - sessionId
                runState == "paused" -> {
                    val prev = state.taskProgressBySession[sessionId]
                    state.taskProgressBySession + (
                        sessionId to TaskProgressSnapshot(
                            sessionId = sessionId,
                            phase = "paused",
                            headline = "任务已暂停",
                            detail = "点击「继续」后将从当前步骤无缝恢复",
                            completedSteps = prev?.completedSteps ?: 0,
                            totalSteps = prev?.totalSteps ?: 0,
                            startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                        )
                    )
                }
                runState == "running" && state.taskProgressBySession[sessionId]?.phase == "paused" -> {
                    val prev = state.taskProgressBySession[sessionId]
                    state.taskProgressBySession + (
                        sessionId to TaskProgressSnapshot(
                            sessionId = sessionId,
                            phase = "thinking",
                            headline = "已恢复运行，继续执行中…",
                            detail = "",
                            completedSteps = prev?.completedSteps ?: 0,
                            totalSteps = prev?.totalSteps ?: 0,
                            startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                        )
                    )
                }
                runState == "cancelling" -> {
                    val prev = state.taskProgressBySession[sessionId]
                    state.taskProgressBySession + (
                        sessionId to TaskProgressSnapshot(
                            sessionId = sessionId,
                            phase = "cancelling",
                            headline = "正在中止任务…",
                            detail = prev?.detail.orEmpty(),
                            completedSteps = prev?.completedSteps ?: 0,
                            totalSteps = prev?.totalSteps ?: 0,
                            startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis()
                        )
                    )
                }
                else -> state.taskProgressBySession
            }
            state.copy(
                sessions = updatedList,
                activeSession = updatedActive,
                taskProgressBySession = nextProgressMap,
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

internal fun humanizeToolProgressHeadline(toolName: String): String = when (toolName.trim().lowercase()) {
    "run_command", "execute_command", "bash", "shell" -> "正在执行终端命令"
    "read_file", "view_file" -> "正在读取文件"
    "edit_file", "write_file", "replace_file_content", "multi_replace_file_content" -> "正在修改代码文件"
    "search_web", "web_search" -> "正在搜索网络资料"
    "grep_search", "find_by_name", "list_dir" -> "正在检索工作区文件"
    "invoke_subagent", "swarm" -> "正在协同子代理处理"
    else -> "正在执行：${toolName.ifBlank { "工具" }}"
}

internal fun extractToolProgressDetail(args: kotlinx.serialization.json.JsonObject?): String {
    if (args == null || args.isEmpty()) return ""
    val keys = listOf("CommandLine", "command", "cmd", "Path", "path", "TargetFile", "query", "Role")
    for (k in keys) {
        val raw = args[k]?.toString()?.trim()?.trim('"')
        if (!raw.isNullOrBlank() && raw != "null") {
            return raw.replace(Regex("""\s+"""), " ").take(64)
        }
    }
    return ""
}

internal fun parseIsoTimestampMs(iso: String?): Long? {
    val trimmed = iso?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return runCatching { java.time.Instant.parse(trimmed).toEpochMilli() }.getOrNull()
}

internal fun mapEngineLabel(engine: EngineInfo): String = when (engine.driver.lowercase()) {
    "desktop-api" -> "已直连电脑 Antigravity 桌面端"
    "python-sdk" -> "已连接电脑 Antigravity SDK 引擎"
    "agy-cli" -> "已连接电脑 Antigravity 命令行引擎"
    else -> engine.message?.trim().orEmpty().ifBlank { "已连接电脑端桥接服务" }
}
