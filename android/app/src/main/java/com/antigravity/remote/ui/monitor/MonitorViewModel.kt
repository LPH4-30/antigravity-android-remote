package com.antigravity.remote.ui.monitor

import com.antigravity.remote.data.model.FileDiffResponse
import com.antigravity.remote.data.model.ProtocolJson
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.data.model.SwarmSummaryDto
import com.antigravity.remote.data.model.TaskItemDto
import com.antigravity.remote.data.model.TerminalEntryDto
import com.antigravity.remote.data.model.UpdateBudgetRequestDto
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.data.model.WorkspaceChangesResponse
import com.antigravity.remote.data.model.WorkspaceInfo
import com.antigravity.remote.data.model.WsEventEnvelope
import com.antigravity.remote.data.model.WsTerminalLogPayload
import com.antigravity.remote.data.model.WsWorkspaceChangedPayload
import com.antigravity.remote.data.network.BridgeApiClient
import com.antigravity.remote.data.network.BridgeWebSocketClient
import com.antigravity.remote.data.network.WsConnectionState
import com.antigravity.remote.data.storage.CredentialsStore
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
import kotlinx.serialization.json.decodeFromJsonElement

data class TerminalStreamLine(
    val id: String,
    val stream: String, // "stdout" | "stderr" | "meta"
    val text: String,
    val timestamp: String? = null
)

data class MonitorUiState(
    val usageMetrics: UsageMetricsResponseDto? = null,
    val isLoadingUsage: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val isUpdatingBudget: Boolean = false,
    val budgetError: String? = null,
    val swarms: List<SwarmSummaryDto> = emptyList(),
    val activeSwarm: SwarmDetailDto? = null,
    val selectedSwarmId: String? = null,
    val showSwarmSheet: Boolean = false,
    val isLoadingSwarm: Boolean = false,
    val swarmError: String? = null,
    val tasks: List<TaskItemDto> = emptyList(),
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val selectedWorkspacePath: String = "",
    val workspaceChanges: WorkspaceChangesResponse? = null,
    val openedDiff: FileDiffResponse? = null,
    val isLoadingDiff: Boolean = false,
    val selectedSessionIdForTerminal: String? = null,
    val terminalLines: List<TerminalStreamLine> = emptyList(),
    val connectionState: WsConnectionState = WsConnectionState(),
    val isRefreshing: Boolean = false,
    val errorBanner: String? = null
)

class MonitorViewModel(
    private val apiClient: BridgeApiClient,
    private val wsClient: BridgeWebSocketClient,
    private val credentialsStore: CredentialsStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    private val _uiState = MutableStateFlow(MonitorUiState(connectionState = wsClient.connectionState.value))
    val uiState: StateFlow<MonitorUiState> = _uiState.asStateFlow()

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
            // Keep stale-while-revalidate: never clear already-loaded usageMetrics/tasks/changes while refreshing
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    isLoadingUsage = it.usageMetrics == null,
                    errorBanner = null
                )
            }
            val (usageRes, tasksRes, workspacesRes, swarmsRes) = coroutineScope {
                val u = async { apiClient.getUsageMetrics(creds.baseUrl, creds.token, forceRefresh = true) }
                val t = async { apiClient.getTasks(creds.baseUrl, creds.token) }
                val w = async { apiClient.listWorkspaces(creds.baseUrl, creds.token) }
                val s = async { apiClient.listSwarms(creds.baseUrl, creds.token) }
                Quadruple(u.await(), t.await(), w.await(), s.await())
            }

            val usage = usageRes.getOrNull() ?: _uiState.value.usageMetrics
            val tasks = tasksRes.getOrNull()?.tasks ?: _uiState.value.tasks
            val workspaces = workspacesRes.getOrNull()?.workspaces ?: _uiState.value.workspaces
            val swarms = swarmsRes.getOrNull()?.swarms ?: _uiState.value.swarms
            val activeWsPath = _uiState.value.selectedWorkspacePath.ifBlank {
                workspaces.firstOrNull()?.path.orEmpty()
            }
            val terminalSessionId = _uiState.value.selectedSessionIdForTerminal
                ?: tasks.firstOrNull { it.runState == "running" }?.sessionId
                ?: tasks.firstOrNull()?.sessionId

            _uiState.update {
                it.copy(
                    usageMetrics = usage,
                    isLoadingUsage = false,
                    hasLoadedOnce = true,
                    swarms = swarms,
                    tasks = tasks,
                    workspaces = workspaces,
                    selectedWorkspacePath = activeWsPath,
                    selectedSessionIdForTerminal = terminalSessionId,
                    isRefreshing = false,
                    errorBanner = tasksRes.exceptionOrNull()?.message
                )
            }

            if (activeWsPath.isNotBlank()) {
                loadChanges(activeWsPath)
            }
            if (!terminalSessionId.isNullOrBlank()) {
                loadTerminalLogs(terminalSessionId)
            }
            val openSwarmId = _uiState.value.selectedSwarmId
            if (_uiState.value.showSwarmSheet && !openSwarmId.isNullOrBlank()) {
                loadSwarmDetail(creds.baseUrl, creds.token, openSwarmId)
            }
        }
    }

    fun refreshQuota() {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            _uiState.update { it.copy(isLoadingUsage = true) }
            apiClient.getUsageMetrics(creds.baseUrl, creds.token, forceRefresh = true)
                .onSuccess { usage ->
                    _uiState.update { it.copy(usageMetrics = usage, isLoadingUsage = false) }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingUsage = false) }
                }
        }
    }

    fun openSwarmBoard(preferredId: String? = null) {
        val creds = credentialsStore.credentials.value ?: return
        val normalizedPreferred = normalizeSwarmCandidateId(preferredId)
        scope.launch {
            _uiState.update { state ->
                state.copy(
                    showSwarmSheet = true,
                    swarmError = null,
                    isLoadingSwarm = state.activeSwarm == null ||
                        (normalizedPreferred != null && state.activeSwarm.id != normalizedPreferred)
                )
            }

            val listRes = apiClient.listSwarms(creds.baseUrl, creds.token)
            val swarms = listRes.getOrNull()?.swarms ?: _uiState.value.swarms
            _uiState.update { it.copy(swarms = swarms) }

            val matchedFromList = normalizedPreferred?.let { candidate ->
                swarms.firstOrNull { it.id == candidate }?.id
            }
            val fallbackId = swarms.firstOrNull { it.status.equals("active", ignoreCase = true) }?.id
                ?: swarms.firstOrNull()?.id

            val targetId = matchedFromList ?: normalizedPreferred ?: fallbackId
            if (targetId.isNullOrBlank()) {
                _uiState.update {
                    it.copy(
                        isLoadingSwarm = false,
                        swarmError = listRes.exceptionOrNull()?.message
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(selectedSwarmId = targetId) }
            val primaryRes = apiClient.getSwarm(creds.baseUrl, creds.token, targetId)
            if (primaryRes.isSuccess) {
                val detail = primaryRes.getOrThrow().swarm
                _uiState.update {
                    it.copy(
                        activeSwarm = detail,
                        selectedSwarmId = detail.id,
                        isLoadingSwarm = false,
                        swarmError = null
                    )
                }
            } else if (normalizedPreferred != null && fallbackId != null && fallbackId != targetId) {
                _uiState.update { it.copy(selectedSwarmId = fallbackId) }
                loadSwarmDetail(creds.baseUrl, creds.token, fallbackId)
            } else {
                _uiState.update {
                    it.copy(
                        isLoadingSwarm = false,
                        swarmError = primaryRes.exceptionOrNull()?.message ?: "加载协作看板失败"
                    )
                }
            }
        }
    }

    fun selectSwarm(swarmId: String) {
        val creds = credentialsStore.credentials.value ?: return
        if (swarmId.isBlank()) return
        scope.launch {
            _uiState.update { state ->
                state.copy(
                    selectedSwarmId = swarmId,
                    swarmError = null,
                    isLoadingSwarm = state.activeSwarm?.id != swarmId
                )
            }
            loadSwarmDetail(creds.baseUrl, creds.token, swarmId)
        }
    }

    fun refreshActiveSwarm() {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            val listRes = apiClient.listSwarms(creds.baseUrl, creds.token)
            val swarms = listRes.getOrNull()?.swarms ?: _uiState.value.swarms
            _uiState.update { it.copy(swarms = swarms, swarmError = null) }

            val targetId = _uiState.value.selectedSwarmId
                ?: _uiState.value.activeSwarm?.id
                ?: swarms.firstOrNull { it.status.equals("active", ignoreCase = true) }?.id
                ?: swarms.firstOrNull()?.id

            if (!targetId.isNullOrBlank()) {
                loadSwarmDetail(creds.baseUrl, creds.token, targetId)
            } else {
                _uiState.update { it.copy(isLoadingSwarm = false) }
            }
        }
    }

    fun closeSwarmBoard() {
        _uiState.update { it.copy(showSwarmSheet = false, swarmError = null) }
    }

    private suspend fun loadSwarmDetail(baseUrl: String, token: String, swarmId: String) {
        apiClient.getSwarm(baseUrl, token, swarmId)
            .onSuccess { resp ->
                _uiState.update {
                    it.copy(
                        activeSwarm = resp.swarm,
                        selectedSwarmId = resp.swarm.id,
                        isLoadingSwarm = false,
                        swarmError = null
                    )
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingSwarm = false,
                        swarmError = err.message ?: "加载协作看板失败"
                    )
                }
            }
    }

    private fun normalizeSwarmCandidateId(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val cleaned = trimmed.removePrefix("desktop_").removePrefix("bridge_").trim()
        return cleaned.takeIf { it.isNotBlank() && SWARM_ID_REGEX.matches(it) }
    }

    fun refreshUsageMetrics() {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            _uiState.update { it.copy(isLoadingUsage = it.usageMetrics == null) }
            apiClient.getUsageMetrics(creds.baseUrl, creds.token)
                .onSuccess { metrics ->
                    _uiState.update {
                        it.copy(usageMetrics = metrics, isLoadingUsage = false, hasLoadedOnce = true)
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingUsage = false, hasLoadedOnce = true) }
                }
        }
    }

    fun clearBudgetError() {
        _uiState.update { it.copy(budgetError = null) }
    }

    fun updateWeeklyBudget(weeklyBudgetTokens: Long, onSuccess: () -> Unit = {}) {
        val creds = credentialsStore.credentials.value ?: return
        if (weeklyBudgetTokens < MIN_WEEKLY_BUDGET_TOKENS) {
            _uiState.update { it.copy(budgetError = "周额度不能低于 100K（100,000）tokens") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isUpdatingBudget = true, budgetError = null) }
            apiClient.updateWeeklyBudget(creds.baseUrl, creds.token, weeklyBudgetTokens)
                .onSuccess { resp ->
                    val confirmedBudget = resp.weeklyBudgetTokens.takeIf { it >= MIN_WEEKLY_BUDGET_TOKENS }
                        ?: weeklyBudgetTokens
                    _uiState.update { state ->
                        val updatedUsage = state.usageMetrics?.let { metrics ->
                            val newRatio = if (confirmedBudget > 0L) {
                                metrics.week.totalTokens.toDouble() / confirmedBudget.toDouble()
                            } else {
                                0.0
                            }
                            metrics.copy(
                                week = metrics.week.copy(
                                    budgetTokens = confirmedBudget,
                                    budgetUsedRatio = newRatio
                                )
                            )
                        }
                        state.copy(
                            usageMetrics = updatedUsage,
                            isUpdatingBudget = false,
                            budgetError = null
                        )
                    }
                    onSuccess()
                    refreshUsageMetrics()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isUpdatingBudget = false,
                            budgetError = err.message ?: "保存周额度失败"
                        )
                    }
                }
        }
    }

    fun updateGroupBudgets(
        geminiWeeklyBudget: Long,
        gemini5hBudget: Long,
        claudeGptWeeklyBudget: Long,
        claudeGpt5hBudget: Long,
        onSuccess: () -> Unit = {}
    ) {
        val creds = credentialsStore.credentials.value ?: return
        val values = listOf(geminiWeeklyBudget, gemini5hBudget, claudeGptWeeklyBudget, claudeGpt5hBudget)
        if (values.any { it < MIN_WEEKLY_BUDGET_TOKENS }) {
            _uiState.update { it.copy(budgetError = "各项上限不能低于 0.1M（100K）tokens") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isUpdatingBudget = true, budgetError = null) }
            val request = UpdateBudgetRequestDto(
                geminiWeeklyBudget = geminiWeeklyBudget,
                gemini5hBudget = gemini5hBudget,
                claudeGptWeeklyBudget = claudeGptWeeklyBudget,
                claudeGpt5hBudget = claudeGpt5hBudget
            )
            apiClient.updateBudgets(creds.baseUrl, creds.token, request)
                .onSuccess { resp ->
                    val confirmedGeminiWeek = resp.geminiWeeklyBudget?.takeIf { it >= MIN_WEEKLY_BUDGET_TOKENS }
                        ?: geminiWeeklyBudget
                    val confirmedGemini5h = resp.gemini5hBudget?.takeIf { it >= MIN_WEEKLY_BUDGET_TOKENS }
                        ?: gemini5hBudget
                    val confirmedClaudeWeek = resp.claudeGptWeeklyBudget?.takeIf { it >= MIN_WEEKLY_BUDGET_TOKENS }
                        ?: claudeGptWeeklyBudget
                    val confirmedClaude5h = resp.claudeGpt5hBudget?.takeIf { it >= MIN_WEEKLY_BUDGET_TOKENS }
                        ?: claudeGpt5hBudget

                    _uiState.update { state ->
                        val updatedUsage = state.usageMetrics?.let { metrics ->
                            val updatedGroups = metrics.groups.map { group ->
                                when (group.id) {
                                    "gemini" -> group.copy(
                                        week = group.week.copy(
                                            budgetTokens = confirmedGeminiWeek,
                                            usedRatio = if (confirmedGeminiWeek > 0L) {
                                                group.week.totalTokens.toDouble() / confirmedGeminiWeek.toDouble()
                                            } else 0.0
                                        ),
                                        window5h = group.window5h.copy(
                                            budgetTokens = confirmedGemini5h,
                                            usedRatio = if (confirmedGemini5h > 0L) {
                                                group.window5h.totalTokens.toDouble() / confirmedGemini5h.toDouble()
                                            } else 0.0
                                        )
                                    )
                                    "claude_gpt" -> group.copy(
                                        week = group.week.copy(
                                            budgetTokens = confirmedClaudeWeek,
                                            usedRatio = if (confirmedClaudeWeek > 0L) {
                                                group.week.totalTokens.toDouble() / confirmedClaudeWeek.toDouble()
                                            } else 0.0
                                        ),
                                        window5h = group.window5h.copy(
                                            budgetTokens = confirmedClaude5h,
                                            usedRatio = if (confirmedClaude5h > 0L) {
                                                group.window5h.totalTokens.toDouble() / confirmedClaude5h.toDouble()
                                            } else 0.0
                                        )
                                    )
                                    else -> group
                                }
                            }
                            metrics.copy(groups = updatedGroups)
                        }
                        state.copy(
                            usageMetrics = updatedUsage,
                            isUpdatingBudget = false,
                            budgetError = null
                        )
                    }
                    onSuccess()
                    refreshUsageMetrics()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isUpdatingBudget = false,
                            budgetError = err.message ?: "保存额度上限失败"
                        )
                    }
                }
        }
    }

    fun selectWorkspace(path: String) {
        _uiState.update { it.copy(selectedWorkspacePath = path) }
        loadChanges(path)
    }

    fun loadChanges(workspacePath: String = _uiState.value.selectedWorkspacePath) {
        val creds = credentialsStore.credentials.value ?: return
        if (workspacePath.isBlank()) return
        scope.launch {
            apiClient.getWorkspaceChanges(creds.baseUrl, creds.token, workspacePath)
                .onSuccess { changes ->
                    _uiState.update { it.copy(workspaceChanges = changes, errorBanner = null) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorBanner = err.message ?: "读取改动文件失败") }
                }
        }
    }

    fun openFileDiff(relativeFilePath: String) {
        val creds = credentialsStore.credentials.value ?: return
        val workspacePath = _uiState.value.selectedWorkspacePath
        if (workspacePath.isBlank()) return
        scope.launch {
            _uiState.update { it.copy(isLoadingDiff = true, errorBanner = null) }
            apiClient.getFileDiff(creds.baseUrl, creds.token, workspacePath, relativeFilePath)
                .onSuccess { diff ->
                    _uiState.update { it.copy(openedDiff = diff, isLoadingDiff = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoadingDiff = false, errorBanner = err.message ?: "加载文件差异失败")
                    }
                }
        }
    }

    fun dismissDiff() {
        _uiState.update { it.copy(openedDiff = null) }
    }

    fun selectTerminalSession(sessionId: String) {
        _uiState.update { it.copy(selectedSessionIdForTerminal = sessionId) }
        loadTerminalLogs(sessionId)
    }

    fun loadTerminalLogs(sessionId: String) {
        val creds = credentialsStore.credentials.value ?: return
        scope.launch {
            apiClient.getTerminalLogs(creds.baseUrl, creds.token, sessionId)
                .onSuccess { resp ->
                    val lines = flattenTerminalEntries(resp.entries)
                    _uiState.update { it.copy(terminalLines = lines) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorBanner = err.message ?: "读取终端日志失败") }
                }
        }
    }

    fun reconnect() {
        wsClient.reconnectNow()
    }

    internal fun handleWsEvent(event: WsEventEnvelope) {
        when (event.type) {
            "workspace.changed" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsWorkspaceChangedPayload>(event.payload)
                }.getOrNull() ?: return
                val currentPath = _uiState.value.selectedWorkspacePath
                if (currentPath.isNotBlank() &&
                    (payload.workspacePath.isBlank() || payload.workspacePath.equals(currentPath, ignoreCase = true))
                ) {
                    loadChanges(currentPath)
                }
            }

            "terminal.log" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsTerminalLogPayload>(event.payload)
                }.getOrNull() ?: return
                val targetSession = _uiState.value.selectedSessionIdForTerminal
                if (targetSession == null || event.sessionId == null || event.sessionId == targetSession) {
                    val line = TerminalStreamLine(
                        id = "${payload.entryId}_${System.nanoTime()}",
                        stream = payload.stream,
                        text = payload.chunk,
                        timestamp = payload.timestamp
                    )
                    _uiState.update { state ->
                        val next = (state.terminalLines + line).takeLast(500)
                        state.copy(terminalLines = next)
                    }
                }
            }

            "session.state", "session.tool_call" -> {
                val creds = credentialsStore.credentials.value ?: return
                scope.launch {
                    apiClient.getTasks(creds.baseUrl, creds.token).onSuccess { resp ->
                        _uiState.update { it.copy(tasks = resp.tasks) }
                    }
                    if (event.type == "session.state") {
                        apiClient.getUsageMetrics(creds.baseUrl, creds.token).onSuccess { metrics ->
                            _uiState.update { it.copy(usageMetrics = metrics) }
                        }
                    }
                }
            }
        }
    }

    private fun flattenTerminalEntries(entries: List<TerminalEntryDto>): List<TerminalStreamLine> {
        val lines = mutableListOf<TerminalStreamLine>()
        for (entry in entries) {
            if (entry.command.isNotBlank()) {
                lines.add(
                    TerminalStreamLine(
                        id = "${entry.id}_cmd",
                        stream = "meta",
                        text = "$ ${entry.command}",
                        timestamp = entry.startedAt
                    )
                )
            }
            if (entry.stdout.isNotBlank()) {
                entry.stdout.lines().forEachIndexed { idx, line ->
                    if (line.isNotEmpty()) {
                        lines.add(TerminalStreamLine("${entry.id}_out_$idx", "stdout", line, entry.startedAt))
                    }
                }
            }
            if (entry.stderr.isNotBlank()) {
                entry.stderr.lines().forEachIndexed { idx, line ->
                    if (line.isNotEmpty()) {
                        lines.add(TerminalStreamLine("${entry.id}_err_$idx", "stderr", line, entry.startedAt))
                    }
                }
            }
            if (entry.exitCode != null) {
                lines.add(
                    TerminalStreamLine(
                        id = "${entry.id}_exit",
                        stream = "meta",
                        text = "[exit ${entry.exitCode}]",
                        timestamp = entry.completedAt
                    )
                )
            }
        }
        return lines.takeLast(500)
    }

    companion object {
        const val MIN_WEEKLY_BUDGET_TOKENS: Long = 100_000L
        private val SWARM_ID_REGEX = Regex("""^[A-Za-z0-9_-]+$""")
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )
}
