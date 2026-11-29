package com.antigravity.remote.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val ProtocolJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
}

// --- Error Envelope ---

@Serializable
data class ErrorEnvelope(
    val error: ApiErrorBody
)

@Serializable
data class ApiErrorBody(
    val code: String = "UNKNOWN",
    val message: String = "请求失败",
    val requiresConfirmation: Boolean = false
)

// --- Health & Pairing ---

@Serializable
data class EngineInfo(
    val driver: String = "unknown",
    val ready: Boolean = false,
    val supportsExecutionPolicy: Boolean = false,
    val message: String? = null
)

object ExecutionPolicies {
    const val REQUEST_REVIEW = "request_review"
    const val TURBO = "turbo"
    const val DEFAULT = REQUEST_REVIEW

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "turbo", "always_proceed", "always-proceed", "auto" -> TURBO
        else -> REQUEST_REVIEW
    }
}

@Serializable
data class HealthResponse(
    val ok: Boolean = false,
    val service: String = "antigravity-bridge",
    val version: String = "",
    val protocolVersion: String = "1.0",
    val uptimeSec: Long = 0,
    val pairingRequired: Boolean = true,
    val engine: EngineInfo? = null
)

@Serializable
data class PairRequest(
    val code: String,
    val deviceName: String
)

@Serializable
data class ServerInfo(
    val name: String = "",
    val hostname: String = "",
    val version: String = "",
    val protocolVersion: String = "1.0",
    val port: Int = 38472,
    val lanUrl: String? = null,
    val remoteUrl: String? = null,
    val publicUrl: String? = null,
    val tunnelStatus: String? = null,
    val engine: EngineInfo? = null
) {
    val resolvedRemoteUrl: String?
        get() = remoteUrl?.takeIf { it.isNotBlank() } ?: publicUrl?.takeIf { it.isNotBlank() }
}

@Serializable
data class ServerInfoResponse(
    val serverInfo: ServerInfo? = null,
    val name: String = "",
    val hostname: String = "",
    val version: String = "",
    val protocolVersion: String = "1.0",
    val port: Int = 38472,
    val lanUrl: String? = null,
    val remoteUrl: String? = null,
    val publicUrl: String? = null,
    val tunnelStatus: String? = null,
    val engine: EngineInfo? = null
) {
    fun toServerInfo(): ServerInfo = serverInfo ?: ServerInfo(
        name = name,
        hostname = hostname,
        version = version,
        protocolVersion = protocolVersion,
        port = port,
        lanUrl = lanUrl,
        remoteUrl = remoteUrl,
        publicUrl = publicUrl,
        tunnelStatus = tunnelStatus,
        engine = engine
    )
}

@Serializable
data class PairResponse(
    val token: String,
    val deviceId: String = "",
    val serverInfo: ServerInfo? = null
)

@Serializable
data class RevokeRequest(
    val confirmed: Boolean,
    val deviceId: String? = null
)

@Serializable
data class RevokeResponse(
    val ok: Boolean = true,
    val revokedDeviceId: String? = null
)

// --- Workspaces & Models ---

@Serializable
data class WorkspaceInfo(
    val id: String,
    val name: String,
    val path: String,
    val isGitRepo: Boolean = false,
    val branch: String? = null,
    val dirtyCount: Int = 0,
    val lastModified: String? = null
)

@Serializable
data class WorkspacesResponse(
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val parentRoots: List<String> = emptyList()
)

@Serializable
data class CreateWorkspaceRequest(
    val parentPath: String? = null,
    val name: String
)

@Serializable
data class CreateWorkspaceResponse(
    val workspace: WorkspaceInfo,
    val alreadyExisted: Boolean = false,
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val parentRoots: List<String> = emptyList()
)

@Serializable
data class ModelInfo(
    val id: String,
    val name: String = "",
    val provider: String = "",
    val description: String = "",
    val capabilities: List<String> = emptyList(),
    val label: String = ""
) {
    val displayLabel: String
        get() = label.ifBlank { name }.ifBlank { id }
}

@Serializable
data class ModelsResponse(
    val driver: String = "",
    val defaultModel: String = "",
    val models: List<ModelInfo> = emptyList()
)

// --- Sessions & Messages ---

@Serializable
data class ToolCallDto(
    val id: String,
    val name: String,
    val args: JsonObject? = null,
    val status: String = "running",
    val output: String? = null,
    val error: String? = null,
    val startedAt: String? = null,
    val completedAt: String? = null
)

@Serializable
data class MessageAttachmentDto(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val mimeType: String = "image/jpeg",
    val size: Long = 0L,
    val kind: String = "image" // "image" | "video" | "file"
) {
    val resolvedKind: String
        get() = when {
            kind.equals("video", ignoreCase = true) -> "video"
            kind.equals("file", ignoreCase = true) -> "file"
            mimeType.startsWith("video/", ignoreCase = true) -> "video"
            mimeType.startsWith("image/", ignoreCase = true) -> "image"
            mimeType.isNotBlank() -> "file"
            kind.isNotBlank() -> kind.lowercase()
            else -> "file"
        }
}

@Serializable
data class UploadAttachmentRequest(
    val fileName: String,
    val mimeType: String,
    val dataBase64: String
)

@Serializable
data class UploadAttachmentResponse(
    val attachment: MessageAttachmentDto
)

@Serializable
data class ChatMessageDto(
    val id: String,
    val role: String, // "user" | "assistant" | "system"
    val content: String = "",
    val thinking: String? = null,
    val toolCalls: List<ToolCallDto> = emptyList(),
    val attachments: List<MessageAttachmentDto> = emptyList(),
    val status: String = "completed", // "streaming" | "completed" | "cancelled" | "error"
    val createdAt: String? = null,
    val updatedAt: String? = null
)

@Serializable
data class SessionUsageDto(
    val inputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val outputTokens: Long = 0,
    val totalTokens: Long = 0,
    val cacheHitRate: Double = 0.0
)

@Serializable
data class PendingApprovalDto(
    val id: String,
    val sessionId: String = "",
    val toolCallId: String = "",
    val toolName: String = "run_command",
    val command: String = "",
    val cwd: String = "",
    val args: JsonObject? = null,
    val createdAt: String? = null
)

@Serializable
data class SessionSummaryDto(
    val id: String,
    val title: String = "未命名对话",
    val source: String = "bridge", // "bridge" | "desktop"
    val readOnly: Boolean = false,
    val workspacePath: String = "",
    val projectId: String? = null,
    val projectName: String? = null,
    val model: String = "",
    val executionPolicy: String = ExecutionPolicies.DEFAULT,
    val pendingApprovalCount: Int = 0,
    val runState: String = "idle", // "idle" | "running" | "cancelling" | "completed" | "error"
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val messageCount: Int = 0,
    val lastMessagePreview: String = "",
    val usage: SessionUsageDto? = null
)

@Serializable
data class SessionDetailDto(
    val id: String,
    val title: String = "未命名对话",
    val source: String = "bridge",
    val readOnly: Boolean = false,
    val workspacePath: String = "",
    val projectId: String? = null,
    val projectName: String? = null,
    val model: String = "",
    val executionPolicy: String = ExecutionPolicies.DEFAULT,
    val pendingApprovalCount: Int = 0,
    val runState: String = "idle",
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val messageCount: Int = 0,
    val lastMessagePreview: String = "",
    val messages: List<ChatMessageDto> = emptyList(),
    val pendingApprovals: List<PendingApprovalDto> = emptyList(),
    val usage: SessionUsageDto? = null
) {
    fun toSummary(): SessionSummaryDto = SessionSummaryDto(
        id = id,
        title = title,
        source = source,
        readOnly = readOnly,
        workspacePath = workspacePath,
        projectId = projectId,
        projectName = projectName,
        model = model,
        executionPolicy = executionPolicy,
        pendingApprovalCount = pendingApprovals.size.coerceAtLeast(pendingApprovalCount),
        runState = runState,
        createdAt = createdAt,
        updatedAt = updatedAt,
        messageCount = messages.size.coerceAtLeast(messageCount),
        lastMessagePreview = lastMessagePreview,
        usage = usage
    )
}

@Serializable
data class SessionsListResponse(
    val sessions: List<SessionSummaryDto> = emptyList()
)

@Serializable
data class SessionDetailResponse(
    val session: SessionDetailDto
)

@Serializable
data class CreateSessionRequest(
    val workspacePath: String? = null,
    val model: String? = null,
    val title: String? = null,
    val executionPolicy: String? = null
)

@Serializable
data class SendMessageRequest(
    val content: String,
    val model: String? = null,
    val executionPolicy: String? = null,
    val attachments: List<MessageAttachmentDto>? = null
)

@Serializable
data class UpdateExecutionPolicyRequest(
    val executionPolicy: String
)

@Serializable
data class UpdateExecutionPolicyResponse(
    val ok: Boolean = true,
    val sessionId: String = "",
    val executionPolicy: String = ExecutionPolicies.DEFAULT,
    val session: SessionSummaryDto? = null
)

@Serializable
data class ResolveApprovalRequest(
    val decision: String, // "allow" | "deny"
    val switchToTurbo: Boolean = false,
    val reason: String? = null
)

@Serializable
data class ResolveApprovalResponse(
    val ok: Boolean = true,
    val sessionId: String = "",
    val approvalId: String = "",
    val decision: String = "allow",
    val executionPolicy: String = ExecutionPolicies.DEFAULT
)

@Serializable
data class SendMessageResponse(
    val runId: String = "",
    val userMessageId: String = "",
    val assistantMessageId: String = "",
    val session: SessionSummaryDto? = null
)

@Serializable
data class TakeoverSessionResponse(
    val session: SessionDetailDto,
    val userMessageId: String = "",
    val assistantMessageId: String = ""
)

@Serializable
data class ConfirmRequest(
    val confirmed: Boolean
)

@Serializable
data class CancelSessionResponse(
    val ok: Boolean = true,
    val sessionId: String = "",
    val runState: String = "idle",
    val cancelled: Boolean = false
)

@Serializable
data class PauseResumeSessionResponse(
    val ok: Boolean = true,
    val sessionId: String = "",
    val runState: String = "paused",
    val paused: Boolean = false
)

@Serializable
data class DeleteSessionResponse(
    val ok: Boolean = true,
    val deletedSessionId: String = ""
)

// --- Monitoring: Changes, Diff, Terminal, Tasks ---

@Serializable
data class ChangedFileDto(
    val path: String,
    val status: String = "M", // "M" | "A" | "D" | "U" | "R"
    val staged: Boolean = false,
    val additions: Int = 0,
    val deletions: Int = 0
)

@Serializable
data class WorkspaceChangesResponse(
    val workspacePath: String = "",
    val isGitRepo: Boolean = false,
    val branch: String? = null,
    val files: List<ChangedFileDto> = emptyList(),
    val updatedAt: String? = null
)

@Serializable
data class FileDiffResponse(
    val workspacePath: String = "",
    val file: String = "",
    val status: String = "M",
    val additions: Int = 0,
    val deletions: Int = 0,
    val isBinary: Boolean = false,
    val diff: String = ""
)

@Serializable
data class TerminalEntryDto(
    val id: String,
    val command: String = "",
    val cwd: String? = null,
    val stdout: String = "",
    val stderr: String = "",
    val exitCode: Int? = null,
    val status: String = "completed",
    val startedAt: String? = null,
    val completedAt: String? = null,
    val durationMs: Long? = null
)

@Serializable
data class TerminalLogsResponse(
    val sessionId: String = "",
    val entries: List<TerminalEntryDto> = emptyList()
)

@Serializable
data class TaskItemDto(
    val id: String,
    val sessionId: String,
    val sessionTitle: String = "",
    val source: String = "bridge",
    val workspacePath: String = "",
    val runState: String = "idle",
    val summary: String = "",
    val activeTool: String? = null,
    val updatedAt: String? = null
)

@Serializable
data class TasksResponse(
    val tasks: List<TaskItemDto> = emptyList()
)

// --- Usage Metrics & Weekly Quota Dashboard ---

@Serializable
data class UsageWindowDto(
    val inputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val outputTokens: Long = 0,
    val totalTokens: Long = 0,
    val cacheHitRate: Double = 0.0,
    val requests: Int = 0
)

@Serializable
data class WeekUsageDto(
    val weekStart: String = "",
    val weekResetAt: String = "",
    val inputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val outputTokens: Long = 0,
    val totalTokens: Long = 0,
    val cacheHitRate: Double = 0.0,
    val requests: Int = 0,
    val budgetTokens: Long = 50_000_000L,
    val budgetUsedRatio: Double = 0.0,
    val quotaSource: String = "local_estimated_budget"
)

@Serializable
data class DailyUsageDto(
    val date: String = "",
    val label: String = "",
    val inputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val outputTokens: Long = 0,
    val totalTokens: Long = 0,
    val cacheHitRate: Double = 0.0,
    val requests: Int = 0
)

@Serializable
data class ModelUsageDto(
    val model: String = "",
    val displayName: String = "",
    val inputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val outputTokens: Long = 0,
    val totalTokens: Long = 0,
    val cacheHitRate: Double = 0.0,
    val requests: Int = 0,
    val share: Double = 0.0
)

@Serializable
data class UsageSessionsOverviewDto(
    val activeCount: Int = 0,
    val totalHumanSessions: Int = 0,
    val totalWorkerSessions: Int = 0
)

@Serializable
data class GroupQuotaWindowDto(
    val inputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val outputTokens: Long = 0,
    val totalTokens: Long = 0,
    val cacheHitRate: Double = 0.0,
    val requests: Int = 0,
    val budgetTokens: Long = 0,
    val usedRatio: Double = 0.0
)

@Serializable
data class ModelGroupUsageDto(
    val id: String = "",
    val label: String = "",
    val week: GroupQuotaWindowDto = GroupQuotaWindowDto(),
    val window5h: GroupQuotaWindowDto = GroupQuotaWindowDto()
)

@Serializable
data class ExternalQuotaWindowDto(
    val remainingPercent: Double? = null,
    val resetAt: String? = null
)

@Serializable
data class ExternalQuotaGroupDto(
    val id: String = "",
    val label: String = "",
    val weekly: ExternalQuotaWindowDto? = null,
    val window5h: ExternalQuotaWindowDto? = null
)

@Serializable
data class ExternalQuotaDto(
    val configured: Boolean = false,
    val available: Boolean = false,
    val mode: String = "none",
    val sourceLabel: String? = null,
    val updatedAt: String? = null,
    val stale: Boolean = false,
    val error: String? = null,
    val aiCredits: Double? = null,
    val groups: List<ExternalQuotaGroupDto> = emptyList()
)

@Serializable
data class UsageMetricsResponseDto(
    val generatedAt: String = "",
    val today: UsageWindowDto = UsageWindowDto(),
    val week: WeekUsageDto = WeekUsageDto(),
    val dailyTrend: List<DailyUsageDto> = emptyList(),
    val models: List<ModelUsageDto> = emptyList(),
    val groups: List<ModelGroupUsageDto> = emptyList(),
    val sessions: UsageSessionsOverviewDto = UsageSessionsOverviewDto(),
    val externalQuota: ExternalQuotaDto? = null
)

@Serializable
data class UpdateBudgetRequestDto(
    val weeklyBudgetTokens: Long? = null,
    val geminiWeeklyBudget: Long? = null,
    val gemini5hBudget: Long? = null,
    val claudeGptWeeklyBudget: Long? = null,
    val claudeGpt5hBudget: Long? = null
)

@Serializable
data class UpdateBudgetResponseDto(
    val weeklyBudgetTokens: Long = 0,
    val geminiWeeklyBudget: Long? = null,
    val gemini5hBudget: Long? = null,
    val claudeGptWeeklyBudget: Long? = null,
    val claudeGpt5hBudget: Long? = null
)

// --- Swarm Board (Read-Only Multi-Agent Collaboration) ---

@Serializable
data class SwarmSummaryDto(
    val id: String,
    val title: String = "",
    val goalTitle: String = "",
    val goalLine: String = "",
    val workingCount: Int = 0,
    val waitingCount: Int = 0,
    val killedCount: Int = 0,
    val totalMembers: Int = 0,
    val messageCount: Int = 0,
    val updatedAt: String? = null,
    val status: String = "completed" // "active" | "completed"
)

@Serializable
data class SwarmListResponseDto(
    val swarms: List<SwarmSummaryDto> = emptyList()
)

@Serializable
data class SwarmGoalDto(
    val title: String = "",
    val line: String = ""
)

@Serializable
data class SwarmThreadDto(
    val id: String = "",
    val title: String = "",
    val goal: String = "",
    val tasks: List<String> = emptyList()
)

@Serializable
data class SwarmMemberDto(
    val name: String,
    val role: String = "worker",
    val model: String = "",
    val modelDisplayName: String = "",
    val state: String = "waiting", // "working" | "waiting" | "stopped" | "killed"
    val killed: Boolean = false,
    val taskDescription: String = "",
    val lastPostSeq: Int? = null,
    val lastPostTime: String? = null
)

@Serializable
data class SwarmBoardMessageDto(
    val seq: Int,
    val agent: String = "",
    val text: String = "",
    val time: String? = null,
    val kind: String = "",
    val isDone: Boolean = false,
    val mentions: List<String> = emptyList()
)

@Serializable
data class SwarmDetailDto(
    val id: String,
    val title: String = "",
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val status: String = "completed",
    val goal: SwarmGoalDto? = null,
    val threads: List<SwarmThreadDto> = emptyList(),
    val members: List<SwarmMemberDto> = emptyList(),
    val messages: List<SwarmBoardMessageDto> = emptyList()
)

@Serializable
data class SwarmDetailResponseDto(
    val swarm: SwarmDetailDto
)

// --- WebSocket Envelope & Payloads ---

@Serializable
data class WsEventEnvelope(
    val eventId: Long = 0,
    val type: String,
    val timestamp: String? = null,
    val sessionId: String? = null,
    val payload: JsonObject = JsonObject(emptyMap())
)

@Serializable
data class WsConnectionReadyPayload(
    val latestEventId: Long = 0,
    val replayCount: Int = 0,
    val replayTruncated: Boolean = false
)

@Serializable
data class WsSessionDeltaPayload(
    val messageId: String,
    val delta: String = "",
    val content: String? = null
)

@Serializable
data class WsSessionThinkingPayload(
    val messageId: String,
    val delta: String = "",
    val thinking: String? = null
)

@Serializable
data class WsToolCallPayload(
    val messageId: String,
    val toolCallId: String,
    val name: String,
    val args: JsonObject? = null,
    val status: String = "running"
)

@Serializable
data class WsToolResultPayload(
    val messageId: String,
    val toolCallId: String,
    val name: String = "",
    val status: String = "completed",
    val output: String? = null,
    val error: String? = null
)

@Serializable
data class WsSessionStatePayload(
    val runState: String,
    val messageId: String? = null,
    val summary: String? = null,
    val error: String? = null
)

@Serializable
data class WsPolicyChangedPayload(
    val executionPolicy: String = ExecutionPolicies.DEFAULT
)

@Serializable
data class WsApprovalRequiredPayload(
    val approval: PendingApprovalDto
)

@Serializable
data class WsApprovalResolvedPayload(
    val approvalId: String,
    val decision: String = "allow",
    val executionPolicy: String = ExecutionPolicies.DEFAULT
)

@Serializable
data class WsTerminalLogPayload(
    val entryId: String,
    val command: String = "",
    val stream: String = "stdout", // "stdout" | "stderr" | "meta"
    val chunk: String = "",
    val exitCode: Int? = null,
    val timestamp: String? = null
)

@Serializable
data class WsWorkspaceChangedPayload(
    val workspacePath: String = "",
    val changedFiles: List<String> = emptyList(),
    val timestamp: String? = null
)

@Serializable
data class WsPingMessage(
    val type: String = "ping",
    val ts: Long
)

@Serializable
data class WsSubscribeMessage(
    val type: String = "subscribe",
    val sessionId: String? = null
)
