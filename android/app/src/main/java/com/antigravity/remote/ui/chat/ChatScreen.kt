package com.antigravity.remote.ui.chat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.antigravity.remote.data.model.ExecutionPolicies
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ModelInfo
import com.antigravity.remote.data.model.PendingApprovalDto
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.data.model.WorkspaceInfo
import androidx.compose.ui.text.font.FontFamily
import com.antigravity.remote.ui.theme.TerminalBg
import com.antigravity.remote.ui.theme.TerminalStdout
import com.antigravity.remote.ui.components.AntigravityMoonIllustration
import com.antigravity.remote.ui.components.ConnectionStatusBanner
import com.antigravity.remote.ui.components.DesktopTakeoverHintStrip
import com.antigravity.remote.ui.components.EditorialCard
import com.antigravity.remote.ui.components.HighRiskConfirmDialog
import com.antigravity.remote.ui.components.ImageLightboxDialog
import com.antigravity.remote.ui.components.MessageBubbleItem
import com.antigravity.remote.ui.components.MessageDisplayGrouper
import com.antigravity.remote.ui.components.MessageSanitizer
import com.antigravity.remote.ui.components.PlayfulIconBadgeButton
import com.antigravity.remote.ui.components.PlayfulPillButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.components.SessionSourceBadge
import com.antigravity.remote.ui.components.DocumentReaderSheet
import com.antigravity.remote.ui.components.SessionUsageStrip
import com.antigravity.remote.ui.components.TokenFormatter
import com.antigravity.remote.ui.components.formatAttachmentFileSize
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.PlayfulMintDark
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import com.antigravity.remote.ui.theme.StatusWarning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    imageBaseUrl: String = "",
    imageToken: String = "",
    usageMetrics: UsageMetricsResponseDto? = null,
    onOpenDrawer: () -> Unit = {},
    onOpenSwarmUi: (String?) -> Unit = {},
    onOpenQuotaOverview: () -> Unit = {},
    onReconnect: (() -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsState()
    val palette = LocalPlayfulPalette.current
    val context = LocalContext.current
    val active = state.activeSession
    var lightboxAttachment by remember { mutableStateOf<MessageAttachmentDto?>(null) }
    var activeDocumentUrl by remember { mutableStateOf<String?>(null) }
    var showAttachmentPicker by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showPolicyPicker by remember { mutableStateOf(false) }
    var pauseHintMessage by remember { mutableStateOf<String?>(null) }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 9)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addPendingAttachments(resolvePickedUris(context, uris))
        }
    }
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addPendingAttachments(resolvePickedUris(context, uris))
        }
    }
    val displayMessages = remember(active?.messages) {
        MessageDisplayGrouper.groupForDisplay(active?.messages.orEmpty())
    }
    val lastDisplayMessage = displayMessages.lastOrNull()
    var lastScrolledSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var lastScrollSignature by rememberSaveable { mutableStateOf("") }

    val currentSessionId = active?.id
    val scrollSignature = if (currentSessionId == null) {
        ""
    } else {
        "$currentSessionId:${displayMessages.size}:${lastDisplayMessage?.id.orEmpty()}:${lastDisplayMessage?.content?.length ?: 0}:${lastDisplayMessage?.toolCalls?.size ?: 0}:${lastDisplayMessage?.attachments?.size ?: 0}"
    }

    LaunchedEffect(scrollSignature) {
        if (currentSessionId == null || scrollSignature.isEmpty() || scrollSignature == lastScrollSignature) {
            return@LaunchedEffect
        }
        val isSessionChange = lastScrolledSessionId != currentSessionId
        lastScrolledSessionId = currentSessionId
        lastScrollSignature = scrollSignature
        if (displayMessages.isNotEmpty()) {
            // Instant jump on initial open or session switch (zero scroll-through flash);
            // smooth animated scroll only for incremental new messages / streaming updates on the same session.
            if (isSessionChange) {
                listState.scrollToItem(index = displayMessages.size)
            } else {
                listState.animateScrollToItem(index = displayMessages.size)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Editorial Top Bar (Scaffold already applies status bar padding)
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            ),
            navigationIcon = {
                Box(modifier = Modifier.padding(start = 12.dp, end = 6.dp)) {
                    PlayfulIconBadgeButton(
                        onClick = onOpenDrawer,
                        size = 40.dp
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = "历史对话抽屉",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val displayTitle = remember(active?.title) {
                            if (active == null) "Antigravity"
                            else MessageSanitizer.cleanSessionTitle(active.title)
                        }
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (active != null) {
                            SessionSourceBadge(isReadOnly = active.readOnly)
                        }
                    }
                    if (active != null) {
                        val isRunning = active.runState == "running" ||
                            active.runState == "paused" ||
                            active.runState == "cancelling"
                        val activeModelId = state.selectedModelId?.takeIf { it.isNotBlank() }
                            ?: active.model.takeIf { it.isNotBlank() }
                            ?: state.defaultModel
                        val modelLabel = remember(activeModelId, state.models) {
                            val matched = state.models.find { it.id == activeModelId }
                            MessageSanitizer.humanizeModelName(matched?.displayLabel ?: activeModelId)
                        }
                        val folderLabel = remember(active.workspacePath) {
                            MessageSanitizer.friendlyWorkspaceName(active.workspacePath, fallback = "")
                        }
                        val canSwitchModel = !isRunning && state.models.isNotEmpty()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            PlayfulStatusDot(
                                isPulsing = isRunning,
                                color = if (isRunning) StatusRunning else StatusIdle,
                                dotSize = 7.dp
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(CircleShape)
                                    .background(
                                        if (canSwitchModel) MaterialTheme.colorScheme.surfaceContainer
                                        else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (canSwitchModel) palette.inkBorder.copy(alpha = 0.45f)
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                                    .clickable(enabled = canSwitchModel) { showModelPicker = true }
                                    .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                            ) {
                                Text(
                                    text = modelLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (canSwitchModel) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = "切换模型",
                                    tint = if (canSwitchModel) MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            if (folderLabel.isNotBlank()) {
                                Text(
                                    text = "· $folderLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            actions = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(end = 12.dp)
                ) {
                    PlayfulIconBadgeButton(
                        onClick = viewModel::refreshAll,
                        size = 38.dp
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    PlayfulIconBadgeButton(
                        onClick = { viewModel.setNewSessionDialogVisible(true) },
                        containerColor = palette.coralTint,
                        contentColor = palette.coral,
                        size = 38.dp
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "新建对话",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

        active?.usage?.let { usage ->
            if (usage.totalTokens > 0L) {
                SessionUsageStrip(usage = usage)
                HorizontalDivider(thickness = 0.8.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        ConnectionStatusBanner(
            status = state.connectionState.status,
            reconnectAttempt = state.connectionState.reconnectAttempt,
            errorDetail = state.connectionState.errorDetail,
            onRetry = onReconnect ?: viewModel::reconnect
        )

        if (usageMetrics != null) {
            val activeModelId = state.selectedModelId
                ?: active?.model?.takeIf { it.isNotBlank() }
                ?: state.defaultModel
            CompactChatQuotaStrip(
                metrics = usageMetrics,
                activeModelId = activeModelId,
                onClick = onOpenQuotaOverview
            )
        }

        // Live Task Progress Strip (pinned at top of chat while task is running, paused, or awaiting approval)
        if (active != null && (active.runState == "running" || active.runState == "paused" || active.runState == "cancelling")) {
            val fallbackStartMs = remember(active.id) {
                parseIsoTimestampMs(active.messages.lastOrNull()?.createdAt ?: active.updatedAt)
                    ?: System.currentTimeMillis()
            }
            val activeProgress = state.taskProgressBySession[active.id]
                ?: TaskProgressSnapshot(
                    sessionId = active.id,
                    phase = when (active.runState) {
                        "paused" -> "paused"
                        "cancelling" -> "cancelling"
                        else -> "thinking"
                    },
                    headline = when (active.runState) {
                        "paused" -> "任务已暂停"
                        "cancelling" -> "正在中止任务…"
                        else -> "任务正在运行中…"
                    },
                    detail = if (active.runState == "paused") "点击「继续」后将从当前步骤无缝恢复" else "",
                    startedAtMs = fallbackStartMs
                )
            val canPauseResume = state.engineSupportsExecutionPolicy &&
                !active.readOnly &&
                (active.runState == "running" || active.runState == "paused")
            val pauseUnavailableHint = when {
                active.readOnly -> "当前为电脑端「桌面同步」只读会话，暂不支持远端暂停；在下方发消息接管为手机会话并在电脑端启用官方 Python SDK 模式后即可随时暂停与继续。"
                !state.engineSupportsExecutionPolicy -> "当前电脑伴侣服务运行在「桌面直连模式」，官方桌面接口暂不支持远端暂停；配置密钥并启用官方 Python SDK 模式后即可随时暂停与继续。"
                else -> null
            }
            LiveTaskProgressStrip(
                progress = activeProgress,
                isPaused = active.runState == "paused",
                canPauseResume = canPauseResume,
                showDisabledPause = !canPauseResume && active.runState == "running",
                onPause = viewModel::pauseActiveRun,
                onResume = viewModel::resumeActiveRun,
                onPauseUnavailableClick = {
                    pauseHintMessage = pauseUnavailableHint ?: "当前任务状态暂不支持暂停。"
                }
            )
        }

        if (!state.errorBanner.isNullOrBlank()) {
            val friendlyError = remember(state.errorBanner) {
                formatFriendlyErrorBanner(state.errorBanner.orEmpty())
            }
            Surface(
                color = palette.roseTint,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.2.dp, palette.rose.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = friendlyError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = viewModel::clearError) {
                        Text("知道了", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Message Timeline, Calm Initial Loading Skeleton, or Playful Moon Empty State
        Box(modifier = Modifier.weight(1f)) {
            if (active == null && !state.hasLoadedOnce) {
                InitialChatLoadingPlaceholder()
            } else if (active == null) {
                EmptyChatWelcome(
                    headline = "开始新对话",
                    subtitle = "新建对话或从左侧列表选择历史记录",
                    workspaceBadge = null,
                    showSessionListButton = true,
                    onCreateNew = { viewModel.setNewSessionDialogVisible(true) },
                    onOpenList = onOpenDrawer
                )
            } else if (displayMessages.isEmpty()) {
                val folderName = remember(active.workspacePath) {
                    MessageSanitizer.friendlyWorkspaceName(active.workspacePath)
                }
                EmptyChatWelcome(
                    headline = "开始新对话",
                    subtitle = "输入指令即可远程操控电脑",
                    workspaceBadge = folderName,
                    showSessionListButton = false,
                    onCreateNew = { viewModel.setNewSessionDialogVisible(true) },
                    onOpenList = onOpenDrawer
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(displayMessages, key = { it.id }) { message ->
                        MessageBubbleItem(
                            message = message,
                            imageBaseUrl = imageBaseUrl,
                            imageToken = imageToken,
                            onImageClick = { attachment -> lightboxAttachment = attachment },
                            onOpenSwarmUi = { swarmId ->
                                onOpenSwarmUi(swarmId ?: active.id)
                            },
                            onLinkClick = { rawUrl ->
                                if (rawUrl.startsWith("http://", ignoreCase = true) ||
                                    rawUrl.startsWith("https://", ignoreCase = true)
                                ) {
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent(
                                                android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse(rawUrl)
                                            )
                                        )
                                    }
                                } else if (rawUrl.isNotBlank() && !rawUrl.startsWith("sidecar://", ignoreCase = true)) {
                                    activeDocumentUrl = rawUrl
                                }
                            }
                        )
                    }
                    item(key = "bottom_anchor") {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }

        // Bottom Composer or Calm Initial Placeholder (Desktop sessions show takeover hint strip above real input bar)
        if (active == null && !state.hasLoadedOnce) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .background(MaterialTheme.colorScheme.background)
            )
        } else {
            val isRunning = active?.runState == "running" ||
                active?.runState == "paused" ||
                active?.runState == "cancelling"
            val isDesktopReadOnly = active?.readOnly == true
            val hasReadyAttachments = state.pendingAttachments.any { it.uploaded != null }
            val hasUploadingAttachments = state.pendingAttachments.any { it.isUploading }
            val composerInteractive = active != null && (!isRunning || isDesktopReadOnly) && !state.isSending
            val canSend = composerInteractive &&
                (state.inputText.isNotBlank() || hasReadyAttachments) &&
                !hasUploadingAttachments

            if (isDesktopReadOnly) {
                HorizontalDivider(thickness = 0.8.dp, color = MaterialTheme.colorScheme.outlineVariant)
                DesktopTakeoverHintStrip()
            }

            // Real-time Command Approval Card(s) when waiting for user approval in Request Review mode
            val pendingApprovals = active?.pendingApprovals.orEmpty()
            if (pendingApprovals.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pendingApprovals.forEach { approval ->
                        PendingApprovalCard(
                            approval = approval,
                            isSubmitting = approval.id in state.resolvingApprovalIds,
                            onAllow = { viewModel.resolvePendingApproval(approval.id, allow = true) },
                            onDeny = { viewModel.resolvePendingApproval(approval.id, allow = false) },
                            onAllowAndTurbo = {
                                viewModel.resolvePendingApproval(
                                    approvalId = approval.id,
                                    allow = true,
                                    switchToTurbo = true
                                )
                            }
                        )
                    }
                }
            }

            // Always-accessible Execution Policy Bar right above composer (before every prompt & mid-conversation)
            if (active != null) {
                val activePolicy = ExecutionPolicies.normalize(
                    if (isDesktopReadOnly) state.selectedExecutionPolicy else active.executionPolicy
                )
                ExecutionPolicyComposerStrip(
                    policy = activePolicy,
                    engineSupportsPolicy = state.engineSupportsExecutionPolicy,
                    isRunning = isRunning && !isDesktopReadOnly,
                    onClick = { showPolicyPicker = true }
                )
            }

            if (state.pendingAttachments.isNotEmpty()) {
                PendingAttachmentStrip(
                    attachments = state.pendingAttachments,
                    onRemove = viewModel::removePendingAttachment
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlayfulIconBadgeButton(
                    onClick = { showAttachmentPicker = true },
                    enabled = composerInteractive,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = palette.coral,
                    size = 46.dp
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AttachFile,
                        contentDescription = "添加图片、视频或文件",
                        modifier = Modifier.size(21.dp)
                    )
                }

                OutlinedTextField(
                    value = state.inputText,
                    onValueChange = viewModel::updateInputText,
                    placeholder = {
                        Text(
                            text = when {
                                active == null -> "新建或选择对话"
                                isDesktopReadOnly -> "输入指令或附带图片/文件，接管续聊..."
                                else -> "输入指令..."
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    enabled = composerInteractive,
                    maxLines = 5,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.inkBorder,
                        unfocusedBorderColor = palette.inkBorder.copy(alpha = 0.65f),
                        disabledBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        cursorColor = palette.coral
                    ),
                    modifier = Modifier.weight(1f)
                )

                if (isRunning && !isDesktopReadOnly) {
                    PlayfulIconBadgeButton(
                        onClick = viewModel::requestCancelActiveRun,
                        containerColor = palette.rose,
                        contentColor = MaterialTheme.colorScheme.onError,
                        size = 48.dp
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "停止任务",
                            modifier = Modifier.size(23.dp)
                        )
                    }
                } else {
                    PlayfulIconBadgeButton(
                        onClick = viewModel::sendMessage,
                        enabled = canSend,
                        containerColor = palette.coral,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        size = 48.dp
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "发送",
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }
    }

    // Attachment Picker Dialog (Gallery Image/Video vs Any File)
    if (showAttachmentPicker) {
        AttachmentPickerDialog(
            onDismiss = { showAttachmentPicker = false },
            onPickMedia = {
                showAttachmentPicker = false
                mediaPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
            },
            onPickFile = {
                showAttachmentPicker = false
                filePickerLauncher.launch(arrayOf("*/*"))
            }
        )
    }

    // Full-Screen Image Lightbox (pinch-to-zoom + drag-to-pan)
    val previewAttachment = lightboxAttachment
    if (previewAttachment != null) {
        ImageLightboxDialog(
            attachment = previewAttachment,
            baseUrl = imageBaseUrl,
            token = imageToken,
            onDismiss = { lightboxAttachment = null }
        )
    }

    // Mid-Conversation Model Switcher Dialog
    if (showModelPicker && active != null) {
        val currentModelId = state.selectedModelId?.takeIf { it.isNotBlank() }
            ?: active.model.takeIf { it.isNotBlank() }
            ?: state.defaultModel
        SwitchModelDialog(
            models = state.models,
            selectedModelId = currentModelId,
            usageMetrics = usageMetrics,
            onDismiss = { showModelPicker = false },
            onSelect = { modelId ->
                showModelPicker = false
                viewModel.selectModel(modelId)
            }
        )
    }

    // Pause unavailable explanation dialog (desktop-sync / desktop-direct mode)
    val hintMsg = pauseHintMessage
    if (hintMsg != null) {
        AlertDialog(
            onDismissRequest = { pauseHintMessage = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "当前模式暂不支持远端暂停",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = hintMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = { pauseHintMessage = null }) {
                    Text("知道了")
                }
            }
        )
    }

    // Mid-Conversation Execution Policy Switcher Dialog (Request Review / Turbo)
    if (showPolicyPicker && active != null) {
        val currentPolicy = ExecutionPolicies.normalize(
            if (active.readOnly) state.selectedExecutionPolicy else active.executionPolicy
        )
        SwitchExecutionPolicyDialog(
            selectedPolicy = currentPolicy,
            engineSupportsPolicy = state.engineSupportsExecutionPolicy,
            onDismiss = { showPolicyPicker = false },
            onSelect = { policy ->
                showPolicyPicker = false
                viewModel.selectExecutionPolicy(policy)
            }
        )
    }

    // Full-screen portable mobile document reader for clicked file:// links & Artifacts
    activeDocumentUrl?.let { docTarget ->
        DocumentReaderSheet(
            initialTarget = docTarget,
            baseUrl = imageBaseUrl,
            token = imageToken,
            onDismiss = { activeDocumentUrl = null }
        )
    }

    // New Session Dialog
    if (state.showNewSessionDialog) {
        NewSessionDialog(
            workspaces = state.workspaces,
            models = state.models,
            defaultModel = state.defaultModel,
            engineLabel = state.engineLabel,
            engineReady = state.engineReady,
            engineSupportsPolicy = state.engineSupportsExecutionPolicy,
            initialWorkspacePath = state.preselectedWorkspacePath,
            onRequestNewFolder = {
                viewModel.setNewSessionDialogVisible(false)
                viewModel.setNewFolderDialogVisible(true)
            },
            onDismiss = { viewModel.setNewSessionDialogVisible(false) },
            onCreate = { ws, model, title, policy -> viewModel.createSession(ws, model, title, policy) }
        )
    }

    // New Project Folder Dialog
    if (state.showNewFolderDialog) {
        NewWorkspaceFolderDialog(
            parentRoots = state.workspaceParentRoots,
            isCreating = state.isCreatingFolder,
            errorText = state.newFolderError,
            onDismiss = { viewModel.setNewFolderDialogVisible(false) },
            onCreate = { parentPath, folderName ->
                viewModel.createWorkspaceFolder(parentPath, folderName, openNewSessionAfter = true)
            }
        )
    }

    // High-Risk Confirmation: Cancel Running Task (2-step guard intact)
    if (state.pendingCancelSessionId != null) {
        HighRiskConfirmDialog(
            title = "中止正在运行的任务？",
            description = "当前 AI 代理正在执行任务，强行中止可能导致文件改动或终端命令未完成。",
            checkLabel = "我确认立即中止当前运行中的任务",
            confirmText = "确认中止",
            onDismiss = viewModel::dismissCancelDialog,
            onConfirm = viewModel::confirmCancelActiveRun
        )
    }

    // High-Risk Confirmation: Delete Session (2-step guard intact)
    val deleteTarget = state.pendingDeleteSession
    if (deleteTarget != null) {
        val cleanTargetTitle = MessageSanitizer.cleanSessionTitle(deleteTarget.title)
        HighRiskConfirmDialog(
            title = "永久删除会话？",
            description = "即将删除会话「$cleanTargetTitle」及其全部对话历史，删除后不可恢复。",
            checkLabel = "我了解删除后无法恢复",
            confirmText = "确认删除",
            onDismiss = viewModel::dismissDeleteDialog,
            onConfirm = viewModel::confirmDeleteSession
        )
    }
}

@Composable
private fun InitialChatLoadingPlaceholder() {
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
    val lineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Right-aligned calm user bubble skeleton
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.62f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .background(surfaceColor)
            )
        }
        // Left-aligned calm assistant card skeleton
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                .background(surfaceColor)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(lineColor)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(lineColor)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(lineColor)
            )
        }
        Spacer(modifier = Modifier.weight(1f))
    }
}

@Composable
private fun EmptyChatWelcome(
    headline: String,
    subtitle: String,
    workspaceBadge: String?,
    showSessionListButton: Boolean,
    onCreateNew: () -> Unit,
    onOpenList: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AntigravityMoonIllustration(
            modifier = Modifier.size(width = 246.dp, height = 184.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = headline,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (!workspaceBadge.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.butterTint)
                    .border(1.2.dp, palette.inkBorder, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = palette.coral,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "工作区：$workspaceBadge",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (showSessionListButton) {
            Spacer(modifier = Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlayfulPillButton(
                    onClick = onOpenList,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowOffset = 2.dp
                ) {
                    Text("会话列表", style = MaterialTheme.typography.labelLarge)
                }
                PlayfulPillButton(
                    onClick = onCreateNew,
                    shadowOffset = 3.dp
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("新建对话", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun formatFriendlyErrorBanner(raw: String): String {
    val normalized = raw
        .replace("\r\n", "\n")
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("at ") && !it.startsWith("File \"") }
        .take(3)
        .joinToString(" · ")
        .replace(Regex("""\s{2,}"""), " ")
        .trim()
    val fallback = raw.replace(Regex("""[\r\n\t]+"""), " ").trim()
    val candidate = normalized.ifBlank { fallback }
    return if (candidate.length > 180) candidate.take(179).trimEnd() + "…" else candidate
}

@Composable
private fun CompactChatQuotaStrip(
    metrics: UsageMetricsResponseDto,
    activeModelId: String,
    onClick: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val activeGroupId = remember(activeModelId) {
        if (activeModelId.contains("claude", ignoreCase = true) ||
            activeModelId.contains("gpt", ignoreCase = true)
        ) {
            "claude_gpt"
        } else {
            "gemini"
        }
    }

    data class PoolChipData(
        val id: String,
        val label: String,
        val pct5h: Double,
        val pctWeek: Double,
        val resetHint: String
    )

    val ext = metrics.externalQuota?.takeIf { it.available && it.groups.isNotEmpty() }
    val pools: List<PoolChipData> = if (ext != null) {
        ext.groups.take(2).map { g ->
            val label = when (g.id) {
                "gemini" -> "Gemini"
                "claude_gpt" -> "Claude/GPT"
                else -> g.label.ifBlank { g.id }
            }
            val p5 = (g.window5h?.remainingPercent ?: g.weekly?.remainingPercent ?: 0.0).coerceIn(0.0, 100.0)
            val pw = (g.weekly?.remainingPercent ?: g.window5h?.remainingPercent ?: 0.0).coerceIn(0.0, 100.0)
            val rawReset = g.window5h?.resetAt?.takeIf { it.isNotBlank() }
                ?: g.weekly?.resetAt?.takeIf { it.isNotBlank() }
            val resetHint = rawReset?.let { ts ->
                if (ts.length >= 16 && ts[4] == '-' && ts[7] == '-') {
                    "${ts.substring(5, 10)} ${ts.substring(11, 16)}"
                } else {
                    ts
                }
            }.orEmpty()
            PoolChipData(id = g.id, label = label, pct5h = p5, pctWeek = pw, resetHint = resetHint)
        }
    } else {
        val localGroups = remember(metrics) { TokenFormatter.resolveModelGroups(metrics) }
        localGroups.take(2).map { g ->
            val label = if (g.id == "claude_gpt") "Claude/GPT" else "Gemini"
            val p5 = ((1.0 - g.window5h.usedRatio).coerceIn(0.0, 1.0) * 100.0)
            val pw = ((1.0 - g.week.usedRatio).coerceIn(0.0, 1.0) * 100.0)
            PoolChipData(id = g.id, label = label, pct5h = p5, pctWeek = pw, resetHint = "估算")
        }
    }

    if (pools.isEmpty()) return

    var expanded by rememberSaveable { mutableStateOf(true) }

    if (!expanded) {
        val compactSummary = pools.joinToString("  ·  ") { p ->
            "${p.label} 5h ${p.pct5h.toInt()}% 周${p.pctWeek.toInt()}%"
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 3.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClick)
                        .padding(vertical = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(palette.sky)
                    )
                    Text(
                        text = compactSummary,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { expanded = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "展开",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = "展开额度进度条",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        pools.forEach { pool ->
            val isActive = pool.id == activeGroupId
            val minPct = pool.pct5h.coerceAtMost(pool.pctWeek)
            val barColor = when {
                minPct <= 15.0 -> palette.rose
                minPct <= 35.0 -> palette.butter
                pool.id == "claude_gpt" -> palette.lavender
                else -> palette.sky
            }
            val borderColor = if (isActive) {
                barColor.copy(alpha = 0.85f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (isActive) 0.9f else 0.6f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(if (isActive) 1.3.dp else 1.dp, borderColor),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onClick)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(barColor)
                            )
                            Text(
                                text = pool.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (pool.resetHint.isNotBlank()) {
                            Text(
                                text = pool.resetHint,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = "5小时 ${pool.pct5h.toInt()}% · 周 ${pool.pctWeek.toInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (minPct <= 15.0) palette.rose else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((pool.pct5h / 100.0).toFloat().coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(barColor)
                        )
                    }
                }
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.7f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .clickable { expanded = false }
        ) {
            Icon(
                imageVector = Icons.Rounded.ExpandLess,
                contentDescription = "收起额度进度条",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun NewSessionDialog(
    workspaces: List<WorkspaceInfo>,
    models: List<ModelInfo>,
    defaultModel: String,
    engineLabel: String,
    engineReady: Boolean,
    engineSupportsPolicy: Boolean = false,
    initialWorkspacePath: String? = null,
    onRequestNewFolder: () -> Unit = {},
    onDismiss: () -> Unit,
    onCreate: (workspacePath: String?, model: String?, title: String?, executionPolicy: String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    var selectedWorkspace by remember(workspaces, initialWorkspacePath) {
        val matched = initialWorkspacePath?.takeIf { it.isNotBlank() }?.let { target ->
            workspaces.firstOrNull { it.path.equals(target, ignoreCase = true) }?.path ?: target
        }
        mutableStateOf(matched ?: workspaces.firstOrNull()?.path.orEmpty())
    }
    var selectedModel by remember(models, defaultModel) {
        val preferred = defaultModel.takeIf { id ->
            id.isNotBlank() && (models.isEmpty() || models.any { it.id == id })
        } ?: models.firstOrNull()?.id ?: defaultModel
        mutableStateOf(preferred)
    }
    var selectedPolicy by remember { mutableStateOf(ExecutionPolicies.DEFAULT) }
    var title by remember { mutableStateOf("") }
    var wsPanelExpanded by remember { mutableStateOf(false) }
    var modelPanelExpanded by remember { mutableStateOf(false) }

    val selectedModelInfo = remember(models, selectedModel) {
        models.find { it.id == selectedModel }
    }
    val modelListState = rememberLazyListState()
    LaunchedEffect(modelPanelExpanded) {
        if (modelPanelExpanded) {
            val idx = models.indexOfFirst { it.id == selectedModel }
            if (idx > 0) {
                modelListState.scrollToItem(idx)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "新建遥控对话",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val badgeText = engineLabel.ifBlank { "已直连电脑端执行环境" }
                val pillBg = if (engineReady) palette.mintTint else palette.butterTint
                val pillBorder = if (engineReady) palette.mint.copy(alpha = 0.65f) else palette.butter.copy(alpha = 0.85f)
                val dotColor = if (engineReady) palette.mint else StatusWarning
                val textColor = if (engineReady) {
                    if (palette.isDark) palette.mint else PlayfulMintDark
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(pillBg)
                        .border(1.dp, pillBorder, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Full-width inline expandable Workspace Picker
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val wsItem = workspaces.find { it.path == selectedWorkspace }
                    val wsLabel = wsItem?.name ?: MessageSanitizer.friendlyWorkspaceName(selectedWorkspace)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                width = if (wsPanelExpanded) 1.5.dp else 1.2.dp,
                                color = if (wsPanelExpanded) palette.inkBorder else palette.inkBorder.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                val next = !wsPanelExpanded
                                wsPanelExpanded = next
                                if (next) modelPanelExpanded = false
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "工作区",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = wsLabel,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (wsPanelExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (wsPanelExpanded) "收起工作区列表" else "展开工作区列表",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.End)
                            .clip(CircleShape)
                            .background(palette.skyTint)
                            .border(1.dp, palette.inkBorder.copy(alpha = 0.45f), CircleShape)
                            .clickable(onClick = onRequestNewFolder)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "新建项目文件夹",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    if (wsPanelExpanded && workspaces.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.2.dp, palette.inkBorder.copy(alpha = 0.75f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                        ) {
                            LazyColumn(
                                contentPadding = PaddingValues(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(workspaces, key = { it.path }) { ws ->
                                    val isSelected = ws.path == selectedWorkspace
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) palette.mintTint else MaterialTheme.colorScheme.surface)
                                            .border(
                                                width = if (isSelected) 1.2.dp else 0.8.dp,
                                                color = if (isSelected) palette.mint else MaterialTheme.colorScheme.outlineVariant,
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable {
                                                selectedWorkspace = ws.path
                                                wsPanelExpanded = false
                                            }
                                            .padding(horizontal = 12.dp, vertical = 9.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = ws.name.ifBlank { MessageSanitizer.friendlyWorkspaceName(ws.path) },
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val wsSubtitle = if (ws.isGitRepo) {
                                                "电脑 Git 项目 · ${ws.path}"
                                            } else {
                                                "电脑项目目录 · ${ws.path}"
                                            }
                                            Text(
                                                text = wsSubtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "已选中",
                                                tint = palette.mint,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Full-width inline expandable Model Picker (never overlaps action buttons)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val modelLabel = MessageSanitizer.humanizeModelName(
                        selectedModelInfo?.displayLabel ?: selectedModel
                    )
                    val modelDesc = selectedModelInfo?.description.orEmpty()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                width = if (modelPanelExpanded) 1.5.dp else 1.2.dp,
                                color = if (modelPanelExpanded) palette.inkBorder else palette.inkBorder.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                val next = !modelPanelExpanded
                                modelPanelExpanded = next
                                if (next) wsPanelExpanded = false
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "模型（共 ${models.size.coerceAtLeast(1)} 款可选）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = modelLabel,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (modelDesc.isNotBlank()) {
                                Text(
                                    text = modelDesc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = if (modelPanelExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (modelPanelExpanded) "收起模型列表" else "展开模型列表",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (modelPanelExpanded && models.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.2.dp, palette.inkBorder.copy(alpha = 0.75f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                        ) {
                            LazyColumn(
                                state = modelListState,
                                contentPadding = PaddingValues(6.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                items(models, key = { it.id }) { model ->
                                    val isSelected = model.id == selectedModel
                                    val itemLabel = MessageSanitizer.humanizeModelName(model.displayLabel)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(if (isSelected) palette.mintTint else MaterialTheme.colorScheme.surface)
                                            .border(
                                                width = if (isSelected) 1.2.dp else 0.8.dp,
                                                color = if (isSelected) palette.mint else MaterialTheme.colorScheme.outlineVariant,
                                                shape = RoundedCornerShape(11.dp)
                                            )
                                            .clickable {
                                                selectedModel = model.id
                                                modelPanelExpanded = false
                                            }
                                            .padding(horizontal = 12.dp, vertical = 9.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = itemLabel,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (model.description.isNotBlank()) {
                                                Text(
                                                    text = model.description,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "已选中",
                                                tint = palette.mint,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Command Execution Policy Selector (defaults to Request Review)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "命令执行审批模式",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isReview = selectedPolicy == ExecutionPolicies.REQUEST_REVIEW
                        ExecutionPolicyOptionChip(
                            title = "每次审批",
                            subtitle = "默认 · 逐条确认",
                            icon = Icons.Rounded.Visibility,
                            selected = isReview,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedPolicy = ExecutionPolicies.REQUEST_REVIEW }
                        )
                        ExecutionPolicyOptionChip(
                            title = "Turbo",
                            subtitle = "自动无限制执行",
                            icon = Icons.Rounded.Bolt,
                            selected = !isReview,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedPolicy = ExecutionPolicies.TURBO }
                        )
                    }
                    if (!engineSupportsPolicy) {
                        Text(
                            text = "当前为桌面直连模式，命令审批由电脑端控制；切换官方 SDK 模式后手机端策略将实时生效。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("会话标题（可选）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        confirmButton = {
            PlayfulPillButton(
                onClick = {
                    onCreate(
                        selectedWorkspace.takeIf { it.isNotBlank() },
                        selectedModel.takeIf { it.isNotBlank() },
                        title.trim().takeIf { it.isNotBlank() },
                        selectedPolicy
                    )
                },
                shadowOffset = 2.dp,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text("创建对话", style = MaterialTheme.typography.labelLarge)
            }
        }
    )
}

@Composable
private fun NewWorkspaceFolderDialog(
    parentRoots: List<String>,
    isCreating: Boolean,
    errorText: String?,
    onDismiss: () -> Unit,
    onCreate: (parentPath: String?, folderName: String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    var selectedParent by remember(parentRoots) {
        mutableStateOf(parentRoots.firstOrNull().orEmpty())
    }
    var folderName by remember { mutableStateOf("") }
    var parentExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isCreating) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CreateNewFolder,
                    contentDescription = null,
                    tint = palette.coral,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "新建项目文件夹",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "将在电脑指定位置创建新文件夹并加入工作区，建好后可直接在该目录发起新对话。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (parentRoots.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(1.2.dp, palette.inkBorder.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .clickable(enabled = parentRoots.size > 1 && !isCreating) {
                                    parentExpanded = !parentExpanded
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "存放位置",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = selectedParent.ifBlank { parentRoots.first() },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (parentRoots.size > 1) {
                                Icon(
                                    imageVector = if (parentExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (parentExpanded) {
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, palette.inkBorder.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 150.dp)
                            ) {
                                LazyColumn(
                                    contentPadding = PaddingValues(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    items(parentRoots, key = { it }) { root ->
                                        val isSelected = root == selectedParent
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isSelected) palette.mintTint else MaterialTheme.colorScheme.surface)
                                                .clickable {
                                                    selectedParent = root
                                                    parentExpanded = false
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = root,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("文件夹名称") },
                    placeholder = { Text("例如：my-new-app") },
                    singleLine = true,
                    enabled = !isCreating,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isCreating) {
                Text("取消")
            }
        },
        confirmButton = {
            PlayfulPillButton(
                onClick = {
                    onCreate(
                        selectedParent.takeIf { it.isNotBlank() },
                        folderName
                    )
                },
                enabled = !isCreating && folderName.trim().isNotEmpty(),
                shadowOffset = 2.dp,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    text = if (isCreating) "创建中..." else "创建并新建对话",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    )
}

@Composable
private fun SwitchModelDialog(
    models: List<ModelInfo>,
    selectedModelId: String,
    usageMetrics: UsageMetricsResponseDto? = null,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val listState = rememberLazyListState()
    val groups = remember(usageMetrics) {
        usageMetrics?.let { TokenFormatter.resolveModelGroups(it) }.orEmpty()
    }
    LaunchedEffect(models, selectedModelId) {
        val idx = models.indexOfFirst { it.id == selectedModelId }
        if (idx > 0) {
            listState.scrollToItem(idx)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "切换当前对话模型",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "共 ${models.size} 款可选，下一条消息立即生效",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (groups.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        groups.take(2).forEach { group ->
                            val isClaudeGpt = group.id == "claude_gpt"
                            val weekRatio = group.week.usedRatio.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
                            val clampedFill = weekRatio.toFloat().coerceIn(0f, 1f)
                            val dotColor = if (isClaudeGpt) palette.lavender else palette.sky
                            val barColor = when {
                                weekRatio >= 0.90 -> palette.rose
                                weekRatio >= 0.65 -> palette.coral
                                else -> dotColor
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(0.9.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                        )
                                        Text(
                                            text = group.label.ifBlank { group.id },
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface)
                                    ) {
                                        if (clampedFill > 0f) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .fillMaxWidth(clampedFill.coerceAtLeast(0.04f))
                                                    .clip(CircleShape)
                                                    .background(barColor)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "周 ${TokenFormatter.formatTokens(group.week.totalTokens)} (${TokenFormatter.formatPercent(weekRatio, 0)})",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "5h ${TokenFormatter.formatTokens(group.window5h.totalTokens)} (${TokenFormatter.formatPercent(group.window5h.usedRatio, 0)})",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.background,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.2.dp, palette.inkBorder.copy(alpha = 0.75f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (groups.isNotEmpty()) 300.dp else 360.dp)
                ) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        items(models, key = { it.id }) { model ->
                            val isSelected = model.id == selectedModelId
                            val itemLabel = MessageSanitizer.humanizeModelName(model.displayLabel)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (isSelected) palette.mintTint else MaterialTheme.colorScheme.surface)
                                    .border(
                                        width = if (isSelected) 1.2.dp else 0.8.dp,
                                        color = if (isSelected) palette.mint else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(11.dp)
                                    )
                                    .clickable { onSelect(model.id) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = itemLabel,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (model.description.isNotBlank()) {
                                        Text(
                                            text = model.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "已选中",
                                        tint = palette.mint,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun PendingAttachmentStrip(
    attachments: List<PendingAttachment>,
    onRemove: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = 6.dp, bottom = 2.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(attachments, key = { it.localId }) { item ->
            val isError = !item.error.isNullOrBlank()
            val icon = when (item.kind) {
                "image" -> Icons.Rounded.Image
                "video" -> Icons.Rounded.Videocam
                else -> Icons.Rounded.InsertDriveFile
            }
            val iconBg = when {
                isError -> palette.roseTint
                item.kind == "image" -> palette.coralTint
                item.kind == "video" -> palette.lavenderTint
                else -> palette.skyTint
            }
            val iconTint = when {
                isError -> palette.rose
                item.kind == "image" -> palette.coral
                item.kind == "video" -> palette.lavender
                else -> palette.sky
            }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isError) palette.rose.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(min = 128.dp, max = 210.dp)
                        .padding(start = 8.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(iconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.isUploading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = iconTint
                            )
                        } else {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.fileName,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = when {
                            item.isUploading -> "上传中..."
                            isError -> "上传失败"
                            else -> formatAttachmentFileSize(item.size).ifBlank { "已就绪" }
                        }
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isError) palette.rose else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable { onRemove(item.localId) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "移除附件",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentPickerDialog(
    onDismiss: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "添加附件",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = palette.coralTint.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.2.dp, palette.coral.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onPickMedia)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.coralTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                tint = palette.coral,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "相册（图片 / 视频）",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "发送截图、照片或短视频（最大 25 MB）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Surface(
                    color = palette.skyTint.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.2.dp, palette.sky.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onPickFile)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.skyTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.UploadFile,
                                contentDescription = null,
                                tint = palette.sky,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "选择文件（PDF / 文档 / 代码等）",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "支持 PDF、文档、日志、代码等（最大 25 MB）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun resolvePickedUris(context: Context, uris: List<Uri>): List<PendingUploadInput> {
    val resolver = context.contentResolver
    return uris.map { uri ->
        var displayName = ""
        var fileSize = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) displayName = cursor.getString(nameIdx).orEmpty()
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
                    }
                }
        }
        val mimeType = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val kind = when {
            mimeType.startsWith("image/", ignoreCase = true) -> "image"
            mimeType.startsWith("video/", ignoreCase = true) -> "video"
            else -> "file"
        }
        val safeName = displayName.ifBlank {
            uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: when (kind) {
                    "image" -> "image_${System.currentTimeMillis()}.jpg"
                    "video" -> "video_${System.currentTimeMillis()}.mp4"
                    else -> "file_${System.currentTimeMillis()}"
                }
        }
        PendingUploadInput(
            uri = uri.toString(),
            fileName = safeName,
            mimeType = mimeType,
            size = fileSize,
            kind = kind,
            readBase64 = {
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("无法读取所选文件")
                if (bytes.size.toLong() > MAX_UPLOAD_BYTES) {
                    throw IllegalArgumentException("超过 25 MB 上传限制")
                }
                Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
        )
    }
}

private fun runStateLabel(runState: String): String = when (runState.lowercase()) {
    "running" -> "运行中"
    "paused" -> "已暂停"
    "cancelling" -> "中止中"
    "error" -> "异常"
    "completed" -> "已完成"
    else -> "空闲"
}

@Composable
private fun LiveTaskProgressStrip(
    progress: TaskProgressSnapshot,
    isPaused: Boolean = false,
    canPauseResume: Boolean = false,
    showDisabledPause: Boolean = false,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onPauseUnavailableClick: () -> Unit = {}
) {
    val palette = LocalPlayfulPalette.current
    var elapsedSec by remember(progress.sessionId, progress.startedAtMs) {
        mutableStateOf(((System.currentTimeMillis() - progress.startedAtMs) / 1000L).coerceAtLeast(0L))
    }
    LaunchedEffect(progress.sessionId, progress.startedAtMs, isPaused) {
        if (isPaused) return@LaunchedEffect
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - progress.startedAtMs) / 1000L).coerceAtLeast(0L)
            kotlinx.coroutines.delay(1000L)
        }
    }

    val isApproval = progress.phase == "approval"
    val isCancelling = progress.phase == "cancelling"
    val bgColor = when {
        isPaused || isApproval -> palette.butterTint
        isCancelling -> palette.roseTint
        else -> palette.mintTint.copy(alpha = 0.72f)
    }
    val accentColor = when {
        isPaused -> StatusWarning
        isApproval -> palette.coral
        isCancelling -> palette.rose
        else -> if (palette.isDark) palette.mint else PlayfulMintDark
    }
    val hours = elapsedSec / 3600L
    val mins = (elapsedSec % 3600L) / 60L
    val secs = elapsedSec % 60L
    val elapsedText = if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format("%02d:%02d", mins, secs)
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlayfulStatusDot(
                    isPulsing = !isPaused,
                    color = accentColor,
                    dotSize = 8.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = progress.headline,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (progress.detail.isNotBlank()) {
                        Text(
                            text = progress.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (canPauseResume) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, accentColor.copy(alpha = 0.7f), CircleShape)
                            .clickable(onClick = if (isPaused) onResume else onPause)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = if (isPaused) "继续任务" else "暂停任务",
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isPaused) "继续" else "暂停",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = accentColor
                        )
                    }
                } else if (showDisabledPause) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f))
                            .border(0.9.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable(onClick = onPauseUnavailableClick)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Pause,
                            contentDescription = "暂不支持暂停（点击查看原因）",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "暂停",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                        )
                    }
                }
                if (progress.totalSteps > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = CircleShape,
                        border = BorderStroke(0.8.dp, accentColor.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "第 ${progress.completedSteps + 1} 步",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = elapsedText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!isPaused) {
                LinearProgressIndicator(
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                )
            }
        }
    }
}

@Composable
private fun ExecutionPolicyOptionChip(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Surface(
        color = if (selected) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.4.dp else 1.dp,
            color = if (selected) palette.mint else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) {
                    if (palette.isDark) palette.mint else PlayfulMintDark
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ExecutionPolicyComposerStrip(
    policy: String,
    engineSupportsPolicy: Boolean,
    isRunning: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val isTurbo = policy == ExecutionPolicies.TURBO
    val chipBg = if (isTurbo) palette.butterTint else palette.mintTint
    val chipBorder = if (isTurbo) palette.butter.copy(alpha = 0.9f) else palette.mint.copy(alpha = 0.75f)
    val chipTextColor = if (isTurbo) {
        MaterialTheme.colorScheme.onSurface
    } else if (palette.isDark) {
        palette.mint
    } else {
        PlayfulMintDark
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(chipBg)
                .border(1.dp, chipBorder, CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = if (isTurbo) Icons.Rounded.Bolt else Icons.Rounded.Visibility,
                contentDescription = null,
                tint = chipTextColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (isTurbo) "Turbo · 自动执行" else "每次审批 · 默认",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = chipTextColor,
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = "切换命令审批模式",
                tint = chipTextColor,
                modifier = Modifier.size(15.dp)
            )
        }

        Text(
            text = when {
                !engineSupportsPolicy -> "桌面直连：由电脑端控制"
                isRunning -> "运行中可随时切换"
                else -> "点击可随时切换"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SwitchExecutionPolicyDialog(
    selectedPolicy: String,
    engineSupportsPolicy: Boolean,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val isReview = selectedPolicy == ExecutionPolicies.REQUEST_REVIEW

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "本对话命令执行模式",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "提问前与对话进行中均可随时修改，立即生效",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = if (isReview) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        width = if (isReview) 1.5.dp else 1.dp,
                        color = if (isReview) palette.mint else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelect(ExecutionPolicies.REQUEST_REVIEW) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = if (isReview) {
                                if (palette.isDark) palette.mint else PlayfulMintDark
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "每次审批（Request Review）",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = CircleShape,
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Text(
                                        text = "默认",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(
                                text = "AI 每次执行终端命令前都会暂停，推送到手机等你确认。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isReview) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "已选中",
                                tint = palette.mint,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Surface(
                    color = if (!isReview) palette.butterTint else MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        width = if (!isReview) 1.5.dp else 1.dp,
                        color = if (!isReview) palette.coral else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelect(ExecutionPolicies.TURBO) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = if (!isReview) palette.coral else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Turbo",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "无限制自动执行所有命令；若当前有待审批命令，切换后将立即放行。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!isReview) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "已选中",
                                tint = palette.coral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (!engineSupportsPolicy) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = "提示：当前电脑端运行在「桌面直连模式」，官方桌面会话接口暂不支持远程切换命令审批；在电脑端启用官方 Python SDK 模式后，此选项与手机端实时审批卡片将完整生效。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}

@Composable
private fun PendingApprovalCard(
    approval: PendingApprovalDto,
    isSubmitting: Boolean,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onAllowAndTurbo: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Surface(
        color = palette.butterTint,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.5.dp, palette.inkBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = palette.coral,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "等待你审批终端命令",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.coral
                    )
                }
            }

            Surface(
                color = TerminalBg,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "$ ${approval.command.ifBlank { approval.toolName }}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = TerminalStdout,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (approval.cwd.isNotBlank()) {
                        Text(
                            text = "目录：${approval.cwd}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = TerminalStdout.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayfulPillButton(
                    onClick = onDeny,
                    enabled = !isSubmitting,
                    containerColor = palette.roseTint,
                    contentColor = palette.rose,
                    shadowOffset = 1.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text("拒绝", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                }
                PlayfulPillButton(
                    onClick = onAllow,
                    enabled = !isSubmitting,
                    containerColor = palette.mint,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowOffset = 2.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text("允许执行", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = onAllowAndTurbo,
                    enabled = !isSubmitting,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "切到 Turbo",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.coral
                    )
                }
            }
        }
    }
}
