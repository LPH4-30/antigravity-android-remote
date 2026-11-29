package com.antigravity.remote.ui.chat

import com.antigravity.remote.data.model.CancelSessionResponse
import com.antigravity.remote.data.model.ChatMessageDto
import com.antigravity.remote.data.model.DeleteSessionResponse
import com.antigravity.remote.data.model.EngineInfo
import com.antigravity.remote.data.model.ExecutionPolicies
import com.antigravity.remote.data.model.FileDiffResponse
import com.antigravity.remote.data.model.HealthResponse
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ModelInfo
import com.antigravity.remote.data.model.ModelsResponse
import com.antigravity.remote.data.model.PairResponse
import com.antigravity.remote.data.model.PauseResumeSessionResponse
import com.antigravity.remote.data.model.ResolveApprovalResponse
import com.antigravity.remote.data.model.RevokeResponse
import com.antigravity.remote.data.model.SendMessageResponse
import com.antigravity.remote.data.model.SessionDetailDto
import com.antigravity.remote.data.model.SessionDetailResponse
import com.antigravity.remote.data.model.SessionSummaryDto
import com.antigravity.remote.data.model.SessionsListResponse
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.data.model.SwarmDetailResponseDto
import com.antigravity.remote.data.model.SwarmListResponseDto
import com.antigravity.remote.data.model.TakeoverSessionResponse
import com.antigravity.remote.data.model.TasksResponse
import com.antigravity.remote.data.model.TerminalLogsResponse
import com.antigravity.remote.data.model.UpdateBudgetResponseDto
import com.antigravity.remote.data.model.UpdateExecutionPolicyResponse
import com.antigravity.remote.data.model.UploadAttachmentResponse
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.data.model.WorkspaceChangesResponse
import com.antigravity.remote.data.model.WorkspaceInfo
import com.antigravity.remote.data.model.WorkspacesResponse
import com.antigravity.remote.data.model.WsEventEnvelope
import com.antigravity.remote.data.network.BridgeApiClient
import com.antigravity.remote.data.network.BridgeWebSocketClient
import com.antigravity.remote.data.network.WsConnectionState
import com.antigravity.remote.data.storage.CredentialsStore
import com.antigravity.remote.data.storage.StoredCredentials
import com.antigravity.remote.ui.components.ConnectionStatus
import com.antigravity.remote.ui.theme.ThemePreference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private class FakeCredentialsStore : CredentialsStore {
        override val credentials = MutableStateFlow<StoredCredentials?>(
            StoredCredentials(baseUrl = "http://192.168.0.54:38472", token = "agb_test")
        )
        override val themePreference = MutableStateFlow(ThemePreference.DARK)
        override fun save(credentials: StoredCredentials) { this.credentials.value = credentials }
        override fun clear() { this.credentials.value = null }
        override fun setThemePreference(preference: ThemePreference) { themePreference.value = preference }
    }

    private class FakeWsClient : BridgeWebSocketClient {
        val stateFlow = MutableStateFlow(WsConnectionState(status = ConnectionStatus.CONNECTED))
        val eventFlow = MutableSharedFlow<WsEventEnvelope>(extraBufferCapacity = 32)
        val reconnectFlow = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)

        override val connectionState: StateFlow<WsConnectionState> = stateFlow
        override val events: SharedFlow<WsEventEnvelope> = eventFlow
        override val reconnectedSignal: SharedFlow<Boolean> = reconnectFlow
        override fun connect(baseUrl: String, token: String) {}
        override fun disconnect() {}
        override fun reconnectNow() {}
    }

    private class FakeApiClient : BridgeApiClient {
        var deletedConfirmed = false
        var cancelledConfirmed = false
        var listCalls = 0
        var emptySessions = false
        var sessionDetailGate: CompletableDeferred<Unit>? = null
        var customSessionsList: List<SessionSummaryDto>? = null
        var customSessionDetails: Map<String, SessionDetailDto> = emptyMap()
        var lastTakeoverDesktopId: String? = null
        var lastTakeoverContent: String? = null
        var lastTakeoverModel: String? = null
        var lastTakeoverAttachments: List<MessageAttachmentDto> = emptyList()
        var lastSendModel: String? = null
        var lastSendExecutionPolicy: String? = null
        var lastCreateExecutionPolicy: String? = null
        var lastUpdatedPolicy: String? = null
        var lastResolvedApprovalId: String? = null
        var lastResolvedDecision: String? = null
        var lastResolvedSwitchToTurbo: Boolean = false
        var pauseCalls = 0
        var resumeCalls = 0
        var lastSendAttachments: List<MessageAttachmentDto> = emptyList()
        var uploadCallCount = 0
        var takeoverResult: Result<TakeoverSessionResponse>? = null
        var healthResult: Result<HealthResponse> = Result.success(
            HealthResponse(
                ok = true,
                engine = EngineInfo(driver = "desktop-api", ready = true, message = "ok")
            )
        )

        val sessionSummary = SessionSummaryDto(
            id = "sess_1",
            title = "Refactor parser",
            source = "bridge",
            readOnly = false,
            workspacePath = "d:\\反重力手机端",
            model = "gemini-4-neon-medium",
            runState = "idle"
        )
        val sessionDetail = SessionDetailDto(
            id = "sess_1",
            title = "Refactor parser",
            source = "bridge",
            readOnly = false,
            workspacePath = "d:\\反重力手机端",
            model = "gemini-4-neon-medium",
            runState = "idle",
            messages = listOf(
                ChatMessageDto(id = "msg_u1", role = "user", content = "Run tests")
            )
        )

        override suspend fun health(baseUrl: String) = healthResult
        override suspend fun pair(baseUrl: String, code: String, deviceName: String) =
            Result.success(PairResponse(token = "agb_test"))
        override suspend fun revoke(baseUrl: String, token: String, confirmed: Boolean) =
            Result.success(RevokeResponse(ok = true))
        override suspend fun listWorkspaces(baseUrl: String, token: String) =
            Result.success(WorkspacesResponse(listOf(WorkspaceInfo("ws_1", "app", "d:\\反重力手机端", true, "main"))))
        override suspend fun listModels(baseUrl: String, token: String) =
            Result.success(
                ModelsResponse(
                    "python-sdk",
                    "gemini-4-neon-medium",
                    listOf(
                        ModelInfo(
                            id = "gemini-4-neon-medium",
                            name = "Gemini 4 Neon (Medium)",
                            provider = "google",
                            description = "日常主力 · 速度与质量均衡",
                            label = "Gemini 4 Neon (Medium)"
                        )
                    )
                )
            )
        override suspend fun listSessions(baseUrl: String, token: String, source: String): Result<SessionsListResponse> {
            listCalls++
            val list = when {
                customSessionsList != null -> customSessionsList!!
                emptySessions -> emptyList()
                else -> listOf(sessionSummary)
            }
            return Result.success(SessionsListResponse(list))
        }
        override suspend fun createSession(
            baseUrl: String,
            token: String,
            workspacePath: String?,
            model: String?,
            title: String?,
            executionPolicy: String?
        ): Result<SessionDetailResponse> {
            lastCreateExecutionPolicy = executionPolicy
            return Result.success(
                SessionDetailResponse(
                    sessionDetail.copy(
                        executionPolicy = ExecutionPolicies.normalize(executionPolicy)
                    )
                )
            )
        }
        override suspend fun getSession(baseUrl: String, token: String, sessionId: String): Result<SessionDetailResponse> {
            sessionDetailGate?.await()
            val detail = customSessionDetails[sessionId] ?: sessionDetail
            return Result.success(SessionDetailResponse(detail))
        }
        override suspend fun uploadAttachment(
            baseUrl: String,
            token: String,
            fileName: String,
            mimeType: String,
            dataBase64: String
        ): Result<UploadAttachmentResponse> {
            uploadCallCount++
            val kind = when {
                mimeType.startsWith("image/") -> "image"
                mimeType.startsWith("video/") -> "video"
                else -> "file"
            }
            return Result.success(
                UploadAttachmentResponse(
                    attachment = MessageAttachmentDto(
                        id = "up_$uploadCallCount",
                        name = fileName,
                        url = "/api/uploads/up_$uploadCallCount/$fileName",
                        mimeType = mimeType,
                        size = dataBase64.length.toLong(),
                        kind = kind
                    )
                )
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
            lastSendModel = model
            lastSendExecutionPolicy = executionPolicy
            lastSendAttachments = attachments
            return Result.success(SendMessageResponse("run_1", "msg_u2", "msg_a2"))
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
            lastTakeoverDesktopId = desktopSessionId
            lastTakeoverContent = content
            lastTakeoverModel = model
            lastSendExecutionPolicy = executionPolicy
            lastTakeoverAttachments = attachments
            return takeoverResult ?: Result.failure(RuntimeException("takeover not configured"))
        }
        override suspend fun updateExecutionPolicy(
            baseUrl: String,
            token: String,
            sessionId: String,
            executionPolicy: String
        ): Result<UpdateExecutionPolicyResponse> {
            lastUpdatedPolicy = executionPolicy
            return Result.success(
                UpdateExecutionPolicyResponse(
                    ok = true,
                    sessionId = sessionId,
                    executionPolicy = executionPolicy
                )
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
            lastResolvedApprovalId = approvalId
            lastResolvedDecision = decision
            lastResolvedSwitchToTurbo = switchToTurbo
            return Result.success(
                ResolveApprovalResponse(
                    ok = true,
                    sessionId = sessionId,
                    approvalId = approvalId,
                    decision = decision,
                    executionPolicy = if (switchToTurbo) ExecutionPolicies.TURBO else ExecutionPolicies.REQUEST_REVIEW
                )
            )
        }
        override suspend fun cancelSession(baseUrl: String, token: String, sessionId: String, confirmed: Boolean): Result<CancelSessionResponse> {
            cancelledConfirmed = confirmed
            return Result.success(CancelSessionResponse(ok = true, sessionId = sessionId, runState = "cancelling", cancelled = true))
        }
        override suspend fun pauseSession(baseUrl: String, token: String, sessionId: String): Result<PauseResumeSessionResponse> {
            pauseCalls++
            return Result.success(PauseResumeSessionResponse(ok = true, sessionId = sessionId, runState = "paused", paused = true))
        }
        override suspend fun resumeSession(baseUrl: String, token: String, sessionId: String): Result<PauseResumeSessionResponse> {
            resumeCalls++
            return Result.success(PauseResumeSessionResponse(ok = true, sessionId = sessionId, runState = "running", paused = false))
        }
        override suspend fun deleteSession(baseUrl: String, token: String, sessionId: String, confirmed: Boolean): Result<DeleteSessionResponse> {
            deletedConfirmed = confirmed
            return Result.success(DeleteSessionResponse(ok = true, deletedSessionId = sessionId))
        }
        override suspend fun getWorkspaceChanges(baseUrl: String, token: String, workspacePath: String) =
            Result.success(WorkspaceChangesResponse())
        override suspend fun getFileDiff(baseUrl: String, token: String, workspacePath: String, file: String) =
            Result.success(FileDiffResponse())
        override suspend fun getTerminalLogs(baseUrl: String, token: String, sessionId: String, limit: Int) =
            Result.success(TerminalLogsResponse())
        override suspend fun getTasks(baseUrl: String, token: String) =
            Result.success(TasksResponse())
        override suspend fun getUsageMetrics(baseUrl: String, token: String) =
            Result.success(UsageMetricsResponseDto())
        override suspend fun updateWeeklyBudget(baseUrl: String, token: String, weeklyBudgetTokens: Long) =
            Result.success(UpdateBudgetResponseDto(weeklyBudgetTokens))
        override suspend fun listSwarms(baseUrl: String, token: String) =
            Result.success(SwarmListResponseDto())
        override suspend fun getSwarm(baseUrl: String, token: String, swarmId: String, limit: Int) =
            Result.success(SwarmDetailResponseDto(SwarmDetailDto(id = swarmId)))
    }

    @Test
    fun handlesStreamingDeltasThinkingToolCallsAndStateCompletion() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        // Emit thinking, tool_call, tool_result, delta, and completed state
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 1,
                type = "session.thinking",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_a1")
                    put("delta", "Inspecting tests...")
                }
            )
        )
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 2,
                type = "session.tool_call",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_a1")
                    put("toolCallId", "tc_1")
                    put("name", "run_command")
                    put("status", "running")
                }
            )
        )
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 3,
                type = "session.tool_result",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_a1")
                    put("toolCallId", "tc_1")
                    put("name", "run_command")
                    put("status", "completed")
                    put("output", "All 12 tests passed")
                }
            )
        )
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 4,
                type = "session.delta",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_a1")
                    put("delta", "Done! ")
                }
            )
        )
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 5,
                type = "session.delta",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_a1")
                    put("delta", "All green.")
                }
            )
        )
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 6,
                type = "session.state",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("runState", "idle")
                    put("messageId", "msg_a1")
                }
            )
        )
        advanceUntilIdle()

        val active = vm.uiState.value.activeSession
        assertNotNull(active)
        val assistantMsg = active!!.messages.first { it.id == "msg_a1" }
        assertEquals("Done! All green.", assistantMsg.content)
        assertEquals("Inspecting tests...", assistantMsg.thinking)
        assertEquals("completed", assistantMsg.status)
        assertEquals(1, assistantMsg.toolCalls.size)
        assertEquals("All 12 tests passed", assistantMsg.toolCalls[0].output)
        assertEquals("idle", active.runState)
    }

    @Test
    fun enforcesTwoStepConfirmationForCancelAndDeleteAndReflectsOfflineBanner() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        // Mark session running via WS
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 10,
                type = "session.state",
                sessionId = "sess_1",
                payload = buildJsonObject { put("runState", "running") }
            )
        )
        advanceUntilIdle()

        // Request cancel -> opens dialog, does not call API yet
        vm.requestCancelActiveRun()
        assertEquals("sess_1", vm.uiState.value.pendingCancelSessionId)
        assertEquals(false, api.cancelledConfirmed)

        // Confirm cancel -> calls API with confirmed=true
        vm.confirmCancelActiveRun()
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingCancelSessionId)
        assertTrue(api.cancelledConfirmed)

        // Request delete -> opens dialog, then confirm
        vm.requestDeleteSession(api.sessionSummary)
        assertNotNull(vm.uiState.value.pendingDeleteSession)
        vm.confirmDeleteSession()
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingDeleteSession)
        assertTrue(api.deletedConfirmed)

        // Offline/reconnecting banner & auto-refresh on reconnect
        ws.stateFlow.value = WsConnectionState(
            status = ConnectionStatus.RECONNECTING,
            reconnectAttempt = 2,
            errorDetail = "Socket closed"
        )
        advanceUntilIdle()
        assertEquals(ConnectionStatus.RECONNECTING, vm.uiState.value.connectionState.status)
        assertEquals(2, vm.uiState.value.connectionState.reconnectAttempt)

        val beforeCalls = api.listCalls
        ws.reconnectFlow.tryEmit(true)
        advanceUntilIdle()
        assertTrue(api.listCalls > beforeCalls)
    }

    @Test
    fun tracksHasLoadedOnceAcrossInitialLoadAndEmptySessions() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val gate = CompletableDeferred<Unit>()
        api.sessionDetailGate = gate
        val vm = ChatViewModel(api, FakeWsClient(), FakeCredentialsStore(), scope)

        // Cold start before refresh finishes: hasLoadedOnce MUST be false so EmptyChatWelcome does not flash
        assertFalse(vm.uiState.value.hasLoadedOnce)
        assertNull(vm.uiState.value.activeSession)

        vm.refreshAll()
        // Sessions list arrived, but initial getSession() is still in flight -> still hasLoadedOnce = false
        assertEquals(1, vm.uiState.value.sessions.size)
        assertNull(vm.uiState.value.activeSession)
        assertFalse(vm.uiState.value.hasLoadedOnce)

        // Once initial getSession() finishes -> activeSession loaded AND hasLoadedOnce = true
        gate.complete(Unit)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.activeSession)
        assertTrue(vm.uiState.value.hasLoadedOnce)
        assertFalse(vm.uiState.value.isLoading)

        // Empty sessions list case: hasLoadedOnce becomes true immediately so welcome screen can render
        val emptyApi = FakeApiClient().apply { emptySessions = true }
        val emptyVm = ChatViewModel(emptyApi, FakeWsClient(), FakeCredentialsStore(), scope)
        assertFalse(emptyVm.uiState.value.hasLoadedOnce)
        emptyVm.refreshAll()
        advanceUntilIdle()
        assertNull(emptyVm.uiState.value.activeSession)
        assertTrue(emptyVm.uiState.value.hasLoadedOnce)
    }

    @Test
    fun mapsEngineHealthLabelAndHandlesHealthFailureGracefully() = runTest {
        assertEquals("已直连电脑 Antigravity 桌面端", mapEngineLabel(EngineInfo(driver = "desktop-api", ready = true)))
        assertEquals("已连接电脑 Antigravity SDK 引擎", mapEngineLabel(EngineInfo(driver = "python-sdk", ready = true)))
        assertEquals("已连接电脑 Antigravity 命令行引擎", mapEngineLabel(EngineInfo(driver = "agy-cli", ready = true)))
        assertEquals("自定义桥接引擎", mapEngineLabel(EngineInfo(driver = "custom", ready = true, message = "自定义桥接引擎")))
        assertEquals("已连接电脑端桥接服务", mapEngineLabel(EngineInfo(driver = "unknown", ready = false, message = "   ")))

        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val vm = ChatViewModel(api, FakeWsClient(), FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()
        assertEquals("已直连电脑 Antigravity 桌面端", vm.uiState.value.engineLabel)
        assertTrue(vm.uiState.value.engineReady)

        // Health failure should be non-blocking and preserve previous state
        api.healthResult = Result.failure(RuntimeException("timeout"))
        vm.refreshAll()
        advanceUntilIdle()
        assertEquals("已直连电脑 Antigravity 桌面端", vm.uiState.value.engineLabel)
        assertTrue(vm.uiState.value.engineReady)
        assertNull(vm.uiState.value.errorBanner)
    }

    @Test
    fun takesOverReadOnlyDesktopSessionAndStreamsIntoNewInteractiveSession() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()

        val desktopSummary = SessionSummaryDto(
            id = "desktop_conv_42",
            title = "排查图片上传",
            source = "desktop",
            readOnly = true,
            workspacePath = "d:\\反重力手机端",
            model = "gemini-4-neon-medium",
            runState = "idle"
        )
        val desktopDetail = SessionDetailDto(
            id = "desktop_conv_42",
            title = "排查图片上传",
            source = "desktop",
            readOnly = true,
            workspacePath = "d:\\反重力手机端",
            model = "gemini-4-neon-medium",
            runState = "idle",
            messages = listOf(
                ChatMessageDto(id = "d_u1", role = "user", content = "先看一下接口"),
                ChatMessageDto(id = "d_a1", role = "assistant", content = "已检查完毕")
            )
        )
        val takenOverDetail = SessionDetailDto(
            id = "sess_takeover_99",
            title = "续聊 · 排查图片上传",
            source = "bridge",
            readOnly = false,
            workspacePath = "d:\\反重力手机端",
            model = "gemini-4-neon-medium",
            runState = "running",
            messages = listOf(
                ChatMessageDto(id = "d_u1", role = "user", content = "先看一下接口"),
                ChatMessageDto(id = "d_a1", role = "assistant", content = "已检查完毕"),
                ChatMessageDto(id = "u_new", role = "user", content = "顺便跑一下单测"),
                ChatMessageDto(id = "a_new", role = "assistant", content = "", status = "streaming")
            )
        )

        api.customSessionsList = listOf(desktopSummary)
        api.customSessionDetails = mapOf("desktop_conv_42" to desktopDetail)
        api.takeoverResult = Result.success(
            TakeoverSessionResponse(
                session = takenOverDetail,
                userMessageId = "u_new",
                assistantMessageId = "a_new"
            )
        )

        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)
        vm.refreshAll()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.activeSession?.readOnly == true)

        // Typing and sending on read-only Desktop session triggers takeoverSession
        vm.updateInputText("顺便跑一下单测")
        assertEquals("顺便跑一下单测", vm.uiState.value.inputText)
        vm.sendMessage()
        advanceUntilIdle()

        assertEquals("desktop_conv_42", api.lastTakeoverDesktopId)
        assertEquals("顺便跑一下单测", api.lastTakeoverContent)
        assertEquals("", vm.uiState.value.inputText)
        assertFalse(vm.uiState.value.isSending)

        // Active session seamlessly switched to interactive session and prepended to sessions list
        val active = vm.uiState.value.activeSession
        assertNotNull(active)
        assertEquals("sess_takeover_99", active!!.id)
        assertFalse(active.readOnly)
        assertEquals("running", active.runState)
        assertEquals("sess_takeover_99", vm.uiState.value.sessions.first().id)
        assertEquals(2, vm.uiState.value.sessions.size)

        // Live streaming reply arrives directly into the taken-over session
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 100,
                type = "session.delta",
                sessionId = "sess_takeover_99",
                payload = buildJsonObject {
                    put("messageId", "a_new")
                    put("delta", "正在执行单测...")
                }
            )
        )
        advanceUntilIdle()
        assertEquals(
            "正在执行单测...",
            vm.uiState.value.activeSession?.messages?.first { it.id == "a_new" }?.content
        )
    }

    @Test
    fun uploadsAndSendsAttachmentsOnInteractiveSessionAndDesktopTakeoverWithSizeGuard() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope, ioDispatcher = dispatcher)

        vm.refreshAll()
        advanceUntilIdle()

        // Oversized file (> 25 MB) is rejected client-side without calling upload API
        vm.addPendingAttachments(
            listOf(
                PendingUploadInput(
                    uri = "content://huge.mp4",
                    fileName = "huge.mp4",
                    mimeType = "video/mp4",
                    size = MAX_UPLOAD_BYTES + 1L,
                    kind = "video",
                    readBase64 = { "AAAA" }
                )
            )
        )
        advanceUntilIdle()
        assertEquals(0, api.uploadCallCount)
        assertTrue(vm.uiState.value.pendingAttachments.isEmpty())
        assertTrue(vm.uiState.value.errorBanner.orEmpty().contains("25 MB"))

        // Valid image & file upload and send with empty text on interactive session
        vm.addPendingAttachments(
            listOf(
                PendingUploadInput(
                    uri = "content://shot.png",
                    fileName = "shot.png",
                    mimeType = "image/png",
                    size = 1024L,
                    kind = "image",
                    readBase64 = { "iVBORw0KGgo=" }
                ),
                PendingUploadInput(
                    uri = "content://spec.pdf",
                    fileName = "spec.pdf",
                    mimeType = "application/pdf",
                    size = 2048L,
                    kind = "file",
                    readBase64 = { "JVBERi0xLjQ=" }
                )
            )
        )
        advanceUntilIdle()
        assertEquals(2, api.uploadCallCount)
        assertEquals(2, vm.uiState.value.pendingAttachments.size)
        assertTrue(vm.uiState.value.pendingAttachments.all { !it.isUploading && it.uploaded != null })

        vm.sendMessage()
        advanceUntilIdle()
        assertEquals(2, api.lastSendAttachments.size)
        assertEquals(listOf("shot.png", "spec.pdf"), api.lastSendAttachments.map { it.name })
        assertTrue(vm.uiState.value.pendingAttachments.isEmpty())
        val sentUserMsg = vm.uiState.value.activeSession?.messages?.first { it.id == "msg_u2" }
        assertEquals(2, sentUserMsg?.attachments?.size)

        // Takeover Desktop session with attachment only
        val desktopDetail = SessionDetailDto(
            id = "desktop_att_1",
            title = "Desktop Attach",
            source = "desktop",
            readOnly = true,
            workspacePath = "D:\\比赛提交文件",
            projectName = "比赛提交文件",
            runState = "idle"
        )
        api.customSessionDetails = mapOf("desktop_att_1" to desktopDetail)
        api.takeoverResult = Result.success(
            TakeoverSessionResponse(
                session = desktopDetail.copy(id = "sess_takeover_att", readOnly = false, runState = "running"),
                userMessageId = "u_att_1",
                assistantMessageId = "a_att_1"
            )
        )
        vm.selectSession("desktop_att_1")
        advanceUntilIdle()

        vm.addPendingAttachments(
            listOf(
                PendingUploadInput(
                    uri = "content://clip.mp4",
                    fileName = "clip.mp4",
                    mimeType = "video/mp4",
                    size = 4096L,
                    kind = "video",
                    readBase64 = { "AAAAIGZ0eXA=" }
                )
            )
        )
        advanceUntilIdle()
        vm.sendMessage()
        advanceUntilIdle()

        assertEquals("desktop_att_1", api.lastTakeoverDesktopId)
        assertEquals(1, api.lastTakeoverAttachments.size)
        assertEquals("clip.mp4", api.lastTakeoverAttachments.first().name)
        assertTrue(vm.uiState.value.pendingAttachments.isEmpty())
        val takeoverUserMsg = vm.uiState.value.activeSession?.messages?.first { it.id == "u_att_1" }
        assertEquals(1, takeoverUserMsg?.attachments?.size)

        // Preselected workspace dialog helper
        vm.openNewSessionDialog("D:\\比赛提交文件")
        assertTrue(vm.uiState.value.showNewSessionDialog)
        assertEquals("D:\\比赛提交文件", vm.uiState.value.preselectedWorkspacePath)
        vm.setNewSessionDialogVisible(false)
        assertNull(vm.uiState.value.preselectedWorkspacePath)
    }

    @Test
    fun selectsModelMidConversationAndPassesItToSendAndTakeover() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        // Initially synced to activeSession.model
        assertEquals("gemini-4-neon-medium", vm.uiState.value.selectedModelId)

        // Switching model mid-conversation updates UI optimistically and passes model to sendMessage
        vm.selectModel("claude-sonnet-4-6")
        assertEquals("claude-sonnet-4-6", vm.uiState.value.selectedModelId)
        assertEquals("claude-sonnet-4-6", vm.uiState.value.activeSession?.model)
        assertEquals("claude-sonnet-4-6", vm.uiState.value.sessions.first { it.id == "sess_1" }.model)

        vm.updateInputText("用新模型继续分析")
        vm.sendMessage()
        advanceUntilIdle()
        assertEquals("claude-sonnet-4-6", api.lastSendModel)
        assertEquals("claude-sonnet-4-6", vm.uiState.value.activeSession?.model)

        // Switching to a read-only desktop session syncs selectedModelId, and selectModel overrides takeover model
        val desktopDetail = SessionDetailDto(
            id = "desktop_model_1",
            title = "桌面续聊",
            source = "desktop",
            readOnly = true,
            workspacePath = "d:\\反重力手机端",
            model = "gemini-4-neon-medium",
            runState = "idle"
        )
        api.customSessionDetails = mapOf("desktop_model_1" to desktopDetail)
        api.takeoverResult = Result.success(
            TakeoverSessionResponse(
                session = desktopDetail.copy(
                    id = "sess_takeover_model",
                    readOnly = false,
                    model = "claude-opus-4-6",
                    runState = "running"
                ),
                userMessageId = "u_m1",
                assistantMessageId = "a_m1"
            )
        )

        vm.selectSession("desktop_model_1")
        advanceUntilIdle()
        assertEquals("gemini-4-neon-medium", vm.uiState.value.selectedModelId)

        vm.selectModel("claude-opus-4-6")
        assertEquals("claude-opus-4-6", vm.uiState.value.selectedModelId)
        assertEquals("claude-opus-4-6", vm.uiState.value.activeSession?.model)

        vm.updateInputText("换最强模型接管")
        vm.sendMessage()
        advanceUntilIdle()
        assertEquals("claude-opus-4-6", api.lastTakeoverModel)
        assertEquals("claude-opus-4-6", vm.uiState.value.activeSession?.model)
        assertEquals("claude-opus-4-6", vm.uiState.value.selectedModelId)
    }

    @Test
    fun defaultsExecutionPolicyToRequestReviewAndHandlesLiveSwitchingAndApprovals() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        api.healthResult = Result.success(
            HealthResponse(
                ok = true,
                engine = EngineInfo(
                    driver = "python-sdk",
                    ready = true,
                    supportsExecutionPolicy = true,
                    message = "ok"
                )
            )
        )
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.engineSupportsExecutionPolicy)
        assertEquals(ExecutionPolicies.REQUEST_REVIEW, vm.uiState.value.selectedExecutionPolicy)

        // Incoming command approval event populates pendingApprovals on active session
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 20,
                type = "session.approval_required",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put(
                        "approval",
                        buildJsonObject {
                            put("id", "apr_1")
                            put("sessionId", "sess_1")
                            put("toolCallId", "tc_9")
                            put("toolName", "run_command")
                            put("command", "npm test")
                            put("cwd", "d:\\反重力手机端\\bridge")
                        }
                    )
                }
            )
        )
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.activeSession?.pendingApprovals?.size)
        assertEquals("npm test", vm.uiState.value.activeSession?.pendingApprovals?.first()?.command)

        // Resolve approval with allow -> clears pendingApprovals
        vm.resolvePendingApproval("apr_1", allow = true)
        advanceUntilIdle()
        assertEquals("apr_1", api.lastResolvedApprovalId)
        assertEquals("allow", api.lastResolvedDecision)
        assertEquals(0, vm.uiState.value.activeSession?.pendingApprovals?.size)

        // Switch policy mid-conversation to Turbo -> updates state and calls API
        vm.selectExecutionPolicy(ExecutionPolicies.TURBO)
        advanceUntilIdle()
        assertEquals(ExecutionPolicies.TURBO, vm.uiState.value.selectedExecutionPolicy)
        assertEquals(ExecutionPolicies.TURBO, vm.uiState.value.activeSession?.executionPolicy)
        assertEquals(ExecutionPolicies.TURBO, api.lastUpdatedPolicy)
    }

    @Test
    fun tracksLiveTaskProgressAcrossThinkingToolApprovalAndClearsOnCompletion() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 31,
                type = "session.thinking",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_p1")
                    put("delta", "Checking repository layout")
                }
            )
        )
        advanceUntilIdle()
        assertEquals("thinking", vm.uiState.value.taskProgressBySession["sess_1"]?.phase)

        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 32,
                type = "session.tool_call",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_p1")
                    put("toolCallId", "tc_p1")
                    put("name", "run_command")
                    put("args", buildJsonObject { put("command", "npm test") })
                    put("status", "running")
                }
            )
        )
        advanceUntilIdle()
        val toolProgress = vm.uiState.value.taskProgressBySession["sess_1"]
        assertEquals("tool", toolProgress?.phase)
        assertEquals("正在执行终端命令", toolProgress?.headline)
        assertEquals("npm test", toolProgress?.detail)

        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 33,
                type = "session.tool_result",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("messageId", "msg_p1")
                    put("toolCallId", "tc_p1")
                    put("name", "run_command")
                    put("status", "completed")
                }
            )
        )
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.taskProgressBySession["sess_1"]?.completedSteps)

        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 34,
                type = "session.state",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("runState", "completed")
                    put("messageId", "msg_p1")
                }
            )
        )
        advanceUntilIdle()
        assertNull(vm.uiState.value.taskProgressBySession["sess_1"])
    }

    @Test
    fun pausesAndResumesActiveRunUpdatingRunStateAndProgressPhase() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = ChatViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        // Mark session running
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 41,
                type = "session.state",
                sessionId = "sess_1",
                payload = buildJsonObject { put("runState", "running") }
            )
        )
        advanceUntilIdle()

        vm.pauseActiveRun()
        advanceUntilIdle()
        assertEquals(1, api.pauseCalls)
        assertEquals("paused", vm.uiState.value.activeSession?.runState)
        assertEquals("paused", vm.uiState.value.taskProgressBySession["sess_1"]?.phase)

        vm.resumeActiveRun()
        advanceUntilIdle()
        assertEquals(1, api.resumeCalls)
        assertEquals("running", vm.uiState.value.activeSession?.runState)
        assertEquals("thinking", vm.uiState.value.taskProgressBySession["sess_1"]?.phase)
    }
}
