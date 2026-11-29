package com.antigravity.remote.ui.monitor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.remote.data.model.ChangedFileDto
import com.antigravity.remote.data.model.TaskItemDto
import com.antigravity.remote.ui.components.CleanWorkspaceCloudIllustration
import com.antigravity.remote.ui.components.ConnectionStatusBanner
import com.antigravity.remote.ui.components.DiffViewerSheet
import com.antigravity.remote.ui.components.EditorialCard
import com.antigravity.remote.ui.components.MessageSanitizer
import com.antigravity.remote.ui.components.PlayfulIconBadgeButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.components.SleepingPlanetIllustration
import com.antigravity.remote.ui.theme.CodeTextStyle
import com.antigravity.remote.ui.theme.DiffAddBgLight
import com.antigravity.remote.ui.theme.DiffAddTextLight
import com.antigravity.remote.ui.theme.DiffDelBgLight
import com.antigravity.remote.ui.theme.DiffDelTextLight
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import com.antigravity.remote.ui.theme.TerminalBg
import com.antigravity.remote.ui.theme.TerminalHeaderBg
import com.antigravity.remote.ui.theme.TerminalMeta
import com.antigravity.remote.ui.theme.TerminalStderr
import com.antigravity.remote.ui.theme.TerminalStdout

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen(
    viewModel: MonitorViewModel,
    isDarkTheme: Boolean,
    onOpenSession: (String) -> Unit = {},
    onOpenSwarm: (String?) -> Unit = { viewModel.openSwarmBoard(it) },
    selectedTab: Int? = null,
    onSelectTab: ((Int) -> Unit)? = null,
    onReconnect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val palette = LocalPlayfulPalette.current
    var internalSelectedTab by rememberSaveable { mutableIntStateOf(0) }
    val activeTab = selectedTab ?: internalSelectedTab
    val setActiveTab: (Int) -> Unit = { next ->
        internalSelectedTab = next
        onSelectTab?.invoke(next)
    }
    val subTabStateHolder = rememberSaveableStateHolder()
    val tabs = listOf("总览", "任务", "改动", "终端")

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            ),
            title = {
                Text(
                    text = "工作区监控",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            },
            actions = {
                Box(modifier = Modifier.padding(end = 12.dp)) {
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
                }
            }
        )

        ConnectionStatusBanner(
            status = state.connectionState.status,
            reconnectAttempt = state.connectionState.reconnectAttempt,
            errorDetail = state.connectionState.errorDetail,
            onRetry = onReconnect ?: viewModel::reconnect
        )

        // Editorial 4-tab pill switcher ("总览" / "任务" / "改动" / "终端")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(BorderStroke(1.2.dp, palette.inkBorder.copy(alpha = 0.85f)), CircleShape)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { idx, label ->
                val selected = activeTab == idx
                val pillBg by animateColorAsState(
                    targetValue = if (selected) palette.butter else MaterialTheme.colorScheme.surfaceContainer,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "monitorTabBg_$idx"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(pillBg)
                        .then(
                            if (selected) {
                                Modifier.border(BorderStroke(1.2.dp, palette.inkBorder), CircleShape)
                            } else {
                                Modifier
                            }
                        )
                        .clickable { setActiveTab(idx) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selected) {
                            MaterialTheme.colorScheme.onSecondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            subTabStateHolder.SaveableStateProvider(key = activeTab) {
                when (activeTab) {
                    0 -> UsageDashboardSection(
                        state = state,
                        onJumpToTasks = { setActiveTab(1) },
                        onJumpToChanges = { setActiveTab(2) },
                        onOpenSwarm = onOpenSwarm,
                        onUpdateGroupBudgets = { gWeek, g5h, cWeek, c5h, onSuccess ->
                            viewModel.updateGroupBudgets(gWeek, g5h, cWeek, c5h, onSuccess)
                        },
                        onClearBudgetError = viewModel::clearBudgetError,
                        onRefreshQuota = viewModel::refreshQuota
                    )

                    1 -> TasksTab(
                        tasks = state.tasks,
                        onOpenSession = onOpenSession,
                        onSelectForTerminal = { sessionId ->
                            viewModel.selectTerminalSession(sessionId)
                            setActiveTab(3)
                        }
                    )

                    2 -> ChangesTab(
                        state = state,
                        onSelectWorkspace = viewModel::selectWorkspace,
                        onOpenDiff = viewModel::openFileDiff
                    )

                    3 -> TerminalTab(
                        lines = state.terminalLines
                    )
                }
            }
        }
    }

    val diff = state.openedDiff
    if (diff != null) {
        DiffViewerSheet(
            filePath = diff.file,
            diffContent = diff.diff,
            isDarkTheme = isDarkTheme,
            onDismiss = viewModel::dismissDiff
        )
    }
}

@Composable
private fun TasksTab(
    tasks: List<TaskItemDto>,
    onOpenSession: (String) -> Unit,
    onSelectForTerminal: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    if (tasks.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SleepingPlanetIllustration()
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "暂无运行中的任务",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(tasks, key = { it.id }) { task ->
            val isRunning = task.runState == "running" || task.runState == "cancelling"
            val cleanTitle = remember(task.sessionTitle, task.sessionId) {
                MessageSanitizer.cleanSessionTitle(task.sessionTitle, fallback = task.sessionId)
            }
            val friendlySummary = remember(task.summary, task.activeTool, isRunning) {
                val clean = MessageSanitizer.cleanPreviewText(task.summary)
                if (clean.isNotBlank()) {
                    clean
                } else if (isRunning) {
                    val tool = task.activeTool?.let { MessageSanitizer.humanizeToolName(it).activeVerb }
                    tool ?: "正在执行任务..."
                } else {
                    "点击查看对话"
                }
            }

            // Breathable mobile list card (1dp soft border; highlight running cards subtly)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(
                    width = if (isRunning) 1.4.dp else 1.dp,
                    color = if (isRunning) palette.mint else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { onOpenSession(task.sessionId) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayfulStatusDot(
                        isPulsing = isRunning,
                        color = if (isRunning) StatusRunning else StatusIdle,
                        dotSize = 9.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cleanTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = friendlySummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isRunning) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer)
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (isRunning) "运行中" else "打开对话",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (isRunning) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { onSelectForTerminal(task.sessionId) }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = "终端日志",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "终端",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangesTab(
    state: MonitorUiState,
    onSelectWorkspace: (String) -> Unit,
    onOpenDiff: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Column(modifier = Modifier.fillMaxSize()) {
        if (state.workspaces.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.workspaces.forEach { ws ->
                    val selected = ws.path == state.selectedWorkspacePath
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) palette.coralTint else MaterialTheme.colorScheme.surface)
                            .border(
                                width = if (selected) 1.4.dp else 1.dp,
                                color = if (selected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                            .clickable { onSelectWorkspace(ws.path) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = ws.name.ifBlank { MessageSanitizer.friendlyWorkspaceName(ws.path) },
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val changes = state.workspaceChanges
        val files = changes?.files.orEmpty()
        if (changes != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(CircleShape)
                    .background(palette.skyTint)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountTree,
                    contentDescription = null,
                    tint = palette.sky,
                    modifier = Modifier.size(15.dp)
                )
                val branchText = changes.branch?.takeIf { it.isNotBlank() && it != "本地" }?.let { "分支 $it" }
                val summaryText = when {
                    branchText != null && files.isNotEmpty() -> "$branchText · ${files.size} 个改动"
                    branchText != null -> "$branchText · 无改动"
                    files.isNotEmpty() -> "${files.size} 个改动"
                    else -> "工作区无改动"
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (files.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CleanWorkspaceCloudIllustration()
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "暂无文件改动",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(files, key = { it.path }) { file ->
                    ChangedFileRow(file = file, onClick = { onOpenDiff(file.path) })
                }
            }
        }
    }
}

@Composable
private fun ChangedFileRow(
    file: ChangedFileDto,
    onClick: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val statusCode = file.status.uppercase()
    val (badgeBg, badgeFg) = when (statusCode) {
        "A", "U" -> palette.mintTint to palette.mint
        "D" -> palette.roseTint to palette.rose
        else -> palette.butterTint to palette.coral
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = statusCode,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = badgeFg
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = file.path,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "+${file.additions}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (palette.isDark) palette.mint else DiffAddTextLight,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (palette.isDark) palette.mintTint else DiffAddBgLight)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "-${file.deletions}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (palette.isDark) palette.rose else DiffDelTextLight,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (palette.isDark) palette.roseTint else DiffDelBgLight)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.Code,
                contentDescription = "查看差异",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun TerminalTab(
    lines: List<TerminalStreamLine>
) {
    val palette = LocalPlayfulPalette.current
    val listState = rememberLazyListState()
    var hasInitialScrolled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            if (!hasInitialScrolled) {
                hasInitialScrolled = true
                listState.scrollToItem(lines.lastIndex)
            } else {
                listState.animateScrollToItem(lines.lastIndex)
            }
        }
    }

    if (lines.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SleepingPlanetIllustration()
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "暂无终端日志",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    EditorialCard(
        containerColor = TerminalBg,
        cornerRadius = 20.dp,
        shadowOffset = 3.dp,
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TerminalHeaderBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(palette.coral))
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(palette.butter))
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(palette.mint))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = TerminalMeta,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "实时终端 · ${lines.size} 行",
                        style = MaterialTheme.typography.labelSmall,
                        color = TerminalStdout.copy(alpha = 0.85f)
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = palette.inkBorder.copy(alpha = 0.6f))
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(lines, key = { it.id }) { line ->
                    val color = when (line.stream.lowercase()) {
                        "stderr" -> TerminalStderr
                        "meta" -> TerminalMeta
                        else -> TerminalStdout
                    }
                    Text(
                        text = line.text,
                        style = CodeTextStyle,
                        color = color
                    )
                }
            }
        }
    }
}
