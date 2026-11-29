package com.antigravity.remote.ui.monitor

import com.antigravity.remote.data.model.CancelSessionResponse
import com.antigravity.remote.data.model.ChangedFileDto
import com.antigravity.remote.data.model.DailyUsageDto
import com.antigravity.remote.data.model.DeleteSessionResponse
import com.antigravity.remote.data.model.FileDiffResponse
import com.antigravity.remote.data.model.HealthResponse
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ModelUsageDto
import com.antigravity.remote.data.model.ModelsResponse
import com.antigravity.remote.data.model.PairResponse
import com.antigravity.remote.data.model.RevokeResponse
import com.antigravity.remote.data.model.SendMessageResponse
import com.antigravity.remote.data.model.SessionDetailDto
import com.antigravity.remote.data.model.SessionDetailResponse
import com.antigravity.remote.data.model.SessionsListResponse
import com.antigravity.remote.data.model.SwarmBoardMessageDto
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.data.model.SwarmDetailResponseDto
import com.antigravity.remote.data.model.SwarmGoalDto
import com.antigravity.remote.data.model.SwarmListResponseDto
import com.antigravity.remote.data.model.SwarmMemberDto
import com.antigravity.remote.data.model.SwarmSummaryDto
import com.antigravity.remote.data.model.SwarmThreadDto
import com.antigravity.remote.data.model.TaskItemDto
import com.antigravity.remote.data.model.TasksResponse
import com.antigravity.remote.data.model.TerminalEntryDto
import com.antigravity.remote.data.model.TerminalLogsResponse
import com.antigravity.remote.data.model.UpdateBudgetResponseDto
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.data.model.UsageSessionsOverviewDto
import com.antigravity.remote.data.model.UsageWindowDto
import com.antigravity.remote.data.model.WeekUsageDto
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
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MonitorViewModelTest {

    private class FakeCredentialsStore : CredentialsStore {
        override val credentials = MutableStateFlow<StoredCredentials?>(
            StoredCredentials("http://192.168.0.54:38472", "agb_test")
        )
        override val themePreference = MutableStateFlow(ThemePreference.DARK)
        override fun save(credentials: StoredCredentials) {}
        override fun clear() {}
        override fun setThemePreference(preference: ThemePreference) {}
    }

    private class FakeWsClient : BridgeWebSocketClient {
        override val connectionState: StateFlow<WsConnectionState> =
            MutableStateFlow(WsConnectionState(status = ConnectionStatus.CONNECTED))
        val eventFlow = MutableSharedFlow<WsEventEnvelope>(extraBufferCapacity = 32)
        override val events: SharedFlow<WsEventEnvelope> = eventFlow
        override val reconnectedSignal: SharedFlow<Boolean> = MutableSharedFlow(extraBufferCapacity = 8)
        override fun connect(baseUrl: String, token: String) {}
        override fun disconnect() {}
        override fun reconnectNow() {}
    }

    private class FakeApiClient : BridgeApiClient {
        var changesFetchCount = 0
        var budgetTokens = 50_000_000L
        var lastUpdatedBudget: Long? = null
        var failNextRefresh = false

        val sampleSwarmSummary = SwarmSummaryDto(
            id = "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
            title = "Antigravity Android Remote",
            goalTitle = "Zero flicker & Mobile Swarm UI",
            goalLine = "Live team progress on phone",
            workingCount = 1,
            waitingCount = 2,
            killedCount = 0,
            totalMembers = 3,
            messageCount = 55,
            updatedAt = "2026-11-28T12:55:58.000Z",
            status = "active"
        )
        val sampleSwarmDetail = SwarmDetailDto(
            id = "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
            title = "Antigravity Android Remote",
            status = "active",
            goal = SwarmGoalDto("Zero flicker & Mobile Swarm UI", "Live team progress on phone"),
            threads = listOf(SwarmThreadDto("t1", "Mobile UI", "Build Swarm sheet", listOf("android-fix"))),
            members = listOf(
                SwarmMemberDto("android-fix", "worker", "claude-opus-5-5-high", "Claude Opus 5.5 (High)", "working", false)
            ),
            messages = listOf(
                SwarmBoardMessageDto(55, "bridge-fix", "@android-fix [done] ready", "2026-11-28 20:55:58", "post", true, listOf("@android-fix"))
            )
        )

        override suspend fun health(baseUrl: String) = Result.success(HealthResponse(ok = true))
        override suspend fun pair(baseUrl: String, code: String, deviceName: String) =
            Result.success(PairResponse("agb_test"))
        override suspend fun revoke(baseUrl: String, token: String, confirmed: Boolean) =
            Result.success(RevokeResponse(true))
        override suspend fun listWorkspaces(baseUrl: String, token: String) =
            if (failNextRefresh) Result.failure(RuntimeException("offline"))
            else Result.success(WorkspacesResponse(listOf(WorkspaceInfo("ws_1", "mobile", "d:\\反重力手机端", true, "main", 1))))
        override suspend fun listModels(baseUrl: String, token: String) = Result.success(ModelsResponse())
        override suspend fun listSessions(baseUrl: String, token: String, source: String) =
            Result.success(SessionsListResponse())
        override suspend fun createSession(
            baseUrl: String,
            token: String,
            workspacePath: String?,
            model: String?,
            title: String?,
            executionPolicy: String?
        ) = Result.success(SessionDetailResponse(SessionDetailDto("s1")))
        override suspend fun getSession(baseUrl: String, token: String, sessionId: String) =
            Result.success(SessionDetailResponse(SessionDetailDto(sessionId)))
        override suspend fun sendMessage(
            baseUrl: String,
            token: String,
            sessionId: String,
            content: String,
            model: String?,
            attachments: List<MessageAttachmentDto>,
            executionPolicy: String?
        ) = Result.success(SendMessageResponse())
        override suspend fun cancelSession(baseUrl: String, token: String, sessionId: String, confirmed: Boolean) =
            Result.success(CancelSessionResponse())
        override suspend fun deleteSession(baseUrl: String, token: String, sessionId: String, confirmed: Boolean) =
            Result.success(DeleteSessionResponse())
        override suspend fun getWorkspaceChanges(baseUrl: String, token: String, workspacePath: String): Result<WorkspaceChangesResponse> {
            changesFetchCount++
            if (failNextRefresh) return Result.failure(RuntimeException("offline"))
            return Result.success(
                WorkspaceChangesResponse(
                    workspacePath = workspacePath,
                    isGitRepo = true,
                    branch = "main",
                    files = listOf(ChangedFileDto("README.md", "M", false, 10, 2))
                )
            )
        }
        override suspend fun getFileDiff(baseUrl: String, token: String, workspacePath: String, file: String) =
            Result.success(FileDiffResponse(workspacePath, file, "M", 10, 2, false, "+added line\n-removed line"))
        override suspend fun getTerminalLogs(baseUrl: String, token: String, sessionId: String, limit: Int) =
            Result.success(
                TerminalLogsResponse(
                    sessionId = sessionId,
                    entries = listOf(TerminalEntryDto("t1", "npm test", stdout = "ok", stderr = "", exitCode = 0))
                )
            )
        override suspend fun getTasks(baseUrl: String, token: String) =
            if (failNextRefresh) Result.failure(RuntimeException("offline"))
            else Result.success(
                TasksResponse(
                    listOf(TaskItemDto("task_1", "sess_1", "Build app", "bridge", "d:\\反重力手机端", "running", "Testing"))
                )
            )
        override suspend fun getUsageMetrics(baseUrl: String, token: String) =
            if (failNextRefresh) Result.failure(RuntimeException("offline"))
            else Result.success(
                UsageMetricsResponseDto(
                    generatedAt = "2026-11-28T12:30:00.000Z",
                    today = UsageWindowDto(100_000, 900_000, 50_000, 1_050_000, 0.9, 12),
                    week = WeekUsageDto(
                        weekStart = "2026-11-22T16:00:00.000Z",
                        weekResetAt = "2026-11-29T16:00:00.000Z",
                        inputTokens = 1_000_000,
                        cacheReadTokens = 9_000_000,
                        outputTokens = 500_000,
                        totalTokens = 10_500_000,
                        cacheHitRate = 0.9,
                        requests = 80,
                        budgetTokens = budgetTokens,
                        budgetUsedRatio = 10_500_000.0 / budgetTokens.toDouble()
                    ),
                    dailyTrend = listOf(
                        DailyUsageDto("2026-11-28", "今", 100_000, 900_000, 50_000, 1_050_000, 0.9, 12)
                    ),
                    models = listOf(
                        ModelUsageDto("gemini-4-neon-medium", "Gemini 4 Neon (Medium)", 1_000_000, 9_000_000, 500_000, 10_500_000, 0.9, 80, 1.0)
                    ),
                    sessions = UsageSessionsOverviewDto(1, 16, 40)
                )
            )
        override suspend fun updateWeeklyBudget(baseUrl: String, token: String, weeklyBudgetTokens: Long): Result<UpdateBudgetResponseDto> {
            budgetTokens = weeklyBudgetTokens
            lastUpdatedBudget = weeklyBudgetTokens
            return Result.success(UpdateBudgetResponseDto(weeklyBudgetTokens))
        }
        override suspend fun listSwarms(baseUrl: String, token: String) =
            if (failNextRefresh) Result.failure(RuntimeException("offline"))
            else Result.success(SwarmListResponseDto(listOf(sampleSwarmSummary)))
        override suspend fun getSwarm(baseUrl: String, token: String, swarmId: String, limit: Int): Result<SwarmDetailResponseDto> {
            if (swarmId == sampleSwarmDetail.id) {
                return Result.success(SwarmDetailResponseDto(sampleSwarmDetail))
            }
            return Result.failure(RuntimeException("not found"))
        }
    }

    @Test
    fun loadsMonitorDataOpensDiffAndStreamsTerminalLogs() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = MonitorViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.tasks.size)
        assertEquals(1, vm.uiState.value.workspaceChanges?.files?.size)
        assertTrue(vm.uiState.value.terminalLines.any { it.text.contains("npm test") })

        vm.openFileDiff("README.md")
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.openedDiff)
        assertTrue(vm.uiState.value.openedDiff!!.diff.contains("+added line"))

        // Stream live stderr line over WS
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 20,
                type = "terminal.log",
                sessionId = "sess_1",
                payload = buildJsonObject {
                    put("entryId", "t2")
                    put("stream", "stderr")
                    put("chunk", "Warning: deprecated flag")
                }
            )
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.terminalLines.any { it.stream == "stderr" && it.text.contains("deprecated") })

        // workspace.changed triggers re-fetch of changed files
        val beforeCount = api.changesFetchCount
        ws.eventFlow.tryEmit(
            WsEventEnvelope(
                eventId = 21,
                type = "workspace.changed",
                sessionId = null,
                payload = buildJsonObject { put("workspacePath", "d:\\反重力手机端") }
            )
        )
        advanceUntilIdle()
        assertTrue(api.changesFetchCount > beforeCount)
    }

    @Test
    fun loadsUsageDashboardAndUpdatesWeeklyBudgetWithValidation() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val api = FakeApiClient()
        val ws = FakeWsClient()
        val vm = MonitorViewModel(api, ws, FakeCredentialsStore(), scope)

        vm.refreshAll()
        advanceUntilIdle()

        val initialMetrics = vm.uiState.value.usageMetrics
        assertNotNull(initialMetrics)
        assertEquals(10_500_000L, initialMetrics!!.week.totalTokens)
        assertEquals(50_000_000L, initialMetrics.week.budgetTokens)
        assertEquals(16, initialMetrics.sessions.totalHumanSessions)

        // Rejects below-minimum budget locally without hitting API
        vm.updateWeeklyBudget(50_000L)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.budgetError)
        assertEquals(null, api.lastUpdatedBudget)

        // Valid budget persists and recalculates ratio
        var callbackInvoked = false
        vm.updateWeeklyBudget(100_000_000L) { callbackInvoked = true }
        advanceUntilIdle()

        assertTrue(callbackInvoked)
        assertEquals(100_000_000L, api.lastUpdatedBudget)
        assertEquals(100_000_000L, vm.uiState.value.usageMetrics?.week?.budgetTokens)
        assertEquals(0.105, vm.uiState.value.usageMetrics?.week?.budgetUsedRatio ?: 0.0, 0.001)
    }

    @Test
    fun keepsLoadedDataStaleWhileRevalidateAndOpensSwarmBoard() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val api = FakeApiClient()
        val vm = MonitorViewModel(api, FakeWsClient(), FakeCredentialsStore(), scope)

        assertFalse(vm.uiState.value.hasLoadedOnce)
        vm.refreshAll()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.hasLoadedOnce)
        assertNotNull(vm.uiState.value.usageMetrics)
        assertEquals(1, vm.uiState.value.tasks.size)
        assertEquals(1, vm.uiState.value.workspaceChanges?.files?.size)
        assertEquals(1, vm.uiState.value.swarms.size)

        // Failed subsequent refresh MUST NOT clear loaded usageMetrics, tasks, changes, or swarms
        api.failNextRefresh = true
        vm.refreshAll()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.usageMetrics)
        assertEquals(1, vm.uiState.value.tasks.size)
        assertEquals(1, vm.uiState.value.workspaceChanges?.files?.size)
        assertEquals(1, vm.uiState.value.swarms.size)

        // Opening Swarm board strips "desktop_" prefix and loads detail cleanly
        api.failNextRefresh = false
        vm.openSwarmBoard("desktop_d5609d5f-99e9-4945-ac84-b18e4ac0b4e4")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showSwarmSheet)
        assertEquals("d5609d5f-99e9-4945-ac84-b18e4ac0b4e4", vm.uiState.value.activeSwarm?.id)
        assertEquals(1, vm.uiState.value.activeSwarm?.messages?.size)

        vm.closeSwarmBoard()
        assertFalse(vm.uiState.value.showSwarmSheet)
    }
}
