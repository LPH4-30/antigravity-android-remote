package com.antigravity.remote.ui.chat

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.remote.data.model.SessionSummaryDto
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.ui.components.MessageSanitizer
import com.antigravity.remote.ui.components.PlayfulPillButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.components.TokenFormatter
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusRunning

/**
 * Gemini-mobile-style left slide-out navigation drawer for conversation history.
 * Features instant search, prominent new chat CTA, compact source filters,
 * Desktop Project tree grouping (default) or time-bucket grouping (今天 / 昨天 / 近 7 天 / 更早),
 * weekly quota summary card, and quick footer shortcuts.
 */
@Composable
fun SessionNavigationDrawerContent(
    sessions: List<SessionSummaryDto>,
    activeSessionId: String?,
    onSelectSession: (String) -> Unit,
    onCreateNewSession: () -> Unit,
    onDeleteSession: (SessionSummaryDto) -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenSwarmBoard: () -> Unit,
    onCreateNewFolder: () -> Unit = {},
    onCreateNewSessionInWorkspace: (String?) -> Unit = { onCreateNewSession() },
    usageMetrics: UsageMetricsResponseDto? = null,
    onOpenQuotaOverview: () -> Unit = onOpenMonitor,
    onCloseDrawer: () -> Unit = {}
) {
    val palette = LocalPlayfulPalette.current
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sourceFilter by rememberSaveable { mutableStateOf("all") }
    var runningOnly by rememberSaveable { mutableStateOf(false) }
    var groupMode by rememberSaveable { mutableStateOf("project") } // "project" | "time"
    var collapsedProjectKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    val runningSessions = remember(sessions) {
        sessions.filter { it.runState == "running" || it.runState == "cancelling" }
    }
    val effectiveSessions = remember(sessions, runningOnly) {
        if (runningOnly) sessions.filter { it.runState == "running" || it.runState == "cancelling" } else sessions
    }

    val projectGrouped = remember(effectiveSessions, searchQuery, sourceFilter) {
        SessionProjectGrouper.filterAndGroup(
            sessions = effectiveSessions,
            query = searchQuery,
            sourceFilter = sourceFilter
        )
    }
    val timeGrouped = remember(effectiveSessions, searchQuery, sourceFilter) {
        SessionTimeGrouper.filterAndGroup(
            sessions = effectiveSessions,
            query = searchQuery,
            sourceFilter = sourceFilter
        )
    }
    val isEmptyList = if (groupMode == "project") projectGrouped.isEmpty() else timeGrouped.isEmpty()

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.background,
        drawerContentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier
            .fillMaxWidth(0.84f)
            .widthIn(max = 336.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Gemini-style Clean Top Header: Brand + Search Toggle + Close
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Antigravity",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                searchVisible = !searchVisible
                                if (!searchVisible) searchQuery = ""
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "搜索对话",
                                tint = if (searchVisible) palette.coral else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = onCloseDrawer,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭侧边栏",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Expandable Instant Search Pill
                if (searchVisible || searchQuery.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = CircleShape,
                        border = BorderStroke(1.2.dp, palette.inkBorder.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "搜索历史对话...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(palette.coral),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清空搜索",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .clickable { searchQuery = "" }
                                )
                            }
                        }
                    }
                }

                // Clean Gemini-style Quick Actions (发起新对话 + 运行中任务指示)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    DrawerFooterShortcut(
                        icon = Icons.Rounded.EditNote,
                        label = "发起新对话",
                        tint = palette.coral,
                        onClick = onCreateNewSession
                    )
                    DrawerFooterShortcut(
                        icon = Icons.Rounded.CreateNewFolder,
                        label = "新建项目文件夹",
                        tint = palette.sky,
                        onClick = onCreateNewFolder
                    )
                    // Live Running Tasks Indicator Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (runningOnly) palette.mintTint
                                else if (runningSessions.isNotEmpty()) palette.mintTint.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.background
                            )
                            .clickable {
                                if (runningSessions.size == 1 && !runningOnly) {
                                    onSelectSession(runningSessions.first().id)
                                } else {
                                    runningOnly = !runningOnly
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (runningSessions.isNotEmpty()) {
                            PlayfulStatusDot(
                                isPulsing = true,
                                color = StatusRunning,
                                dotSize = 9.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = if (runningSessions.isNotEmpty()) {
                                "运行中任务 (${runningSessions.size})"
                            } else {
                                "暂无运行中任务"
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (runningSessions.isNotEmpty() || runningOnly) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (runningSessions.isNotEmpty()) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (runningOnly) {
                            Text(
                                text = "筛选中",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = palette.mint
                            )
                        } else if (runningSessions.isNotEmpty()) {
                            Text(
                                text = "查看",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                color = palette.mint
                            )
                        }
                    }
                }

                // 3. Compact Source Filter Pills + "按项目 / 按时间" Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val filterItems = listOf(
                            "all" to "全部",
                            "bridge" to "遥控",
                            "desktop" to "桌面"
                        )
                        filterItems.forEach { (key, label) ->
                            val selected = sourceFilter == key
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) palette.butter else MaterialTheme.colorScheme.surface)
                                    .border(
                                        width = if (selected) 1.2.dp else 1.dp,
                                        color = if (selected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                                    .clickable { sourceFilter = key }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall.copy(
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

                    // Compact segmented toggle: 按项目 / 按时间
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val modeItems = listOf(
                            "project" to "按项目",
                            "time" to "按时间"
                        )
                        modeItems.forEach { (modeKey, modeLabel) ->
                            val selected = groupMode == modeKey
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) palette.coralTint else MaterialTheme.colorScheme.surfaceContainer)
                                    .then(
                                        if (selected) {
                                            Modifier.border(0.9.dp, palette.coral.copy(alpha = 0.65f), CircleShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable { groupMode = modeKey }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = modeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) palette.coral else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            // Project-Grouped or Time-Grouped Conversation List
            if (isEmptyList) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank() || sourceFilter != "all") {
                            "没有找到匹配的对话"
                        } else {
                            "暂无历史对话"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (searchQuery.isNotBlank() || sourceFilter != "all") {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(
                            onClick = {
                                searchQuery = ""
                                sourceFilter = "all"
                            }
                        ) {
                            Text("清空筛选", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (groupMode == "project") {
                        projectGrouped.forEach { projectGroup ->
                            val isSearching = searchQuery.isNotBlank()
                            val isExpanded = isSearching || projectGroup.key !in collapsedProjectKeys
                            item(key = "proj_hdr_${projectGroup.key}") {
                                ProjectFolderHeaderRow(
                                    group = projectGroup,
                                    expanded = isExpanded,
                                    onToggleExpand = {
                                        collapsedProjectKeys = if (projectGroup.key in collapsedProjectKeys) {
                                            collapsedProjectKeys - projectGroup.key
                                        } else {
                                            collapsedProjectKeys + projectGroup.key
                                        }
                                    },
                                    onCreateInProject = {
                                        onCreateNewSessionInWorkspace(
                                            projectGroup.workspacePath.takeIf { it.isNotBlank() }
                                        )
                                    }
                                )
                            }
                            if (isExpanded) {
                                items(projectGroup.sessions, key = { "proj_${projectGroup.key}_${it.id}" }) { session ->
                                    GeminiStyleSessionRow(
                                        session = session,
                                        selected = session.id == activeSessionId,
                                        onClick = { onSelectSession(session.id) },
                                        onDelete = { onDeleteSession(session) },
                                        modifier = Modifier.padding(start = 10.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        timeGrouped.forEach { group ->
                            item(key = "bucket_${group.bucket.name}") {
                                Text(
                                    text = group.bucket.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 4.dp)
                                )
                            }
                            items(group.sessions, key = { "time_${it.id}" }) { session ->
                                GeminiStyleSessionRow(
                                    session = session,
                                    selected = session.id == activeSessionId,
                                    onClick = { onSelectSession(session.id) },
                                    onDelete = { onDeleteSession(session) }
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            // Compact Weekly Quota & Today Usage Summary Card (tap -> 监控 → 总览)
            if (usageMetrics != null) {
                DrawerQuotaSummaryCard(
                    usageMetrics = usageMetrics,
                    onClick = onOpenQuotaOverview,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 2.dp)
                )
            }

            // Clean Drawer Footer: Quick Shortcuts
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DrawerFooterShortcut(
                    icon = Icons.Rounded.MonitorHeart,
                    label = "监控仪表盘",
                    tint = palette.sky,
                    onClick = onOpenMonitor
                )
                DrawerFooterShortcut(
                    icon = Icons.Rounded.Groups,
                    label = "多代理蜂群看板",
                    tint = palette.lavender,
                    onClick = onOpenSwarmBoard
                )
            }
        }
    }
}

@Composable
private fun ProjectFolderHeaderRow(
    group: SessionProjectGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCreateInProject: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggleExpand)
            .padding(start = 4.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
            contentDescription = if (expanded) "收起项目" else "展开项目",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Icon(
            imageVector = if (expanded) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
            contentDescription = null,
            tint = palette.coral,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = group.projectName,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Text(
            text = "(${group.sessions.size})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.weight(1f))
        IconButton(
            onClick = onCreateInProject,
            modifier = Modifier.size(26.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "在 ${group.projectName} 新建对话",
                tint = palette.coral,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun GeminiStyleSessionRow(
    session: SessionSummaryDto,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val isRunning = session.runState == "running" || session.runState == "cancelling"
    val cleanTitle = remember(session.title) {
        MessageSanitizer.cleanSessionTitle(session.title)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.coralTint else MaterialTheme.colorScheme.background)
            .then(
                if (selected) {
                    Modifier.border(1.dp, palette.coral.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (isRunning) {
            PlayfulStatusDot(
                isPulsing = true,
                color = StatusRunning,
                dotSize = 7.dp
            )
        }

        Text(
            text = cleanTitle,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected || isRunning) FontWeight.Bold else FontWeight.Normal
            ),
            color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (isRunning) {
            Text(
                text = "运行中",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = StatusRunning,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.mintTint)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        } else {
            // Tiny source tag (桌面 / 遥控)
            Text(
                text = if (session.readOnly) "桌面" else "遥控",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (session.readOnly) palette.sky else palette.mint,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (session.readOnly) palette.skyTint else palette.mintTint)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "删除会话",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun DrawerQuotaSummaryCard(
    usageMetrics: UsageMetricsResponseDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val ext = usageMetrics.externalQuota?.takeIf { it.available && it.groups.isNotEmpty() }
    val groups = remember(usageMetrics) { TokenFormatter.resolveModelGroups(usageMetrics) }
    val countdown = TokenFormatter.formatShortResetCountdown(usageMetrics.week.weekResetAt)

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.inkBorder.copy(alpha = 0.45f)),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (ext != null) "实时剩余额度" else "模型分组估算",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val headerHint = if (ext != null) {
                        val rawReset = ext.groups.firstOrNull()?.window5h?.resetAt
                            ?: ext.groups.firstOrNull()?.weekly?.resetAt
                        val shortTs = rawReset?.trim()?.let { ts ->
                            if (ts.length >= 16 && ts[4] == '-' && ts[7] == '-') {
                                "${ts.substring(5, 10)} ${ts.substring(11, 16)}"
                            } else {
                                ts
                            }
                        }
                        if (!shortTs.isNullOrBlank()) "刷新 $shortTs" else "查看详情"
                    } else {
                        "距重置 $countdown"
                    }
                    Text(
                        text = headerHint,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "查看用量总览",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (ext != null) {
                ext.groups.forEach { group ->
                    val isClaudeGpt = group.id == "claude_gpt"
                    val pct5h = (group.window5h?.remainingPercent ?: group.weekly?.remainingPercent ?: 0.0).coerceIn(0.0, 100.0)
                    val pctWeek = (group.weekly?.remainingPercent ?: group.window5h?.remainingPercent ?: 0.0).coerceIn(0.0, 100.0)
                    val clampedFill = (pct5h / 100.0).toFloat().coerceIn(0f, 1f)
                    val minPct = pct5h.coerceAtMost(pctWeek)
                    val accentColor = when {
                        minPct <= 15.0 -> palette.rose
                        minPct <= 35.0 -> palette.butter
                        isClaudeGpt -> palette.lavender
                        else -> palette.sky
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                        .background(accentColor)
                                )
                                Text(
                                    text = group.label.ifBlank { group.id },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "5h ${pct5h.toInt()}% · 周 ${pctWeek.toInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (minPct <= 15.0) palette.rose else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                        ) {
                            if (clampedFill > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(clampedFill.coerceAtLeast(0.03f))
                                        .clip(CircleShape)
                                        .background(accentColor)
                                )
                            }
                        }
                    }
                }
            } else {
                groups.forEach { group ->
                    val isClaudeGpt = group.id == "claude_gpt"
                    val weekRatio = group.week.usedRatio.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
                    val clampedFill = weekRatio.toFloat().coerceIn(0f, 1f)
                    val accentColor = when {
                        weekRatio >= 0.90 -> palette.rose
                        weekRatio >= 0.65 -> palette.coral
                        isClaudeGpt -> palette.lavender
                        else -> palette.sky
                    }
                    val weekText = TokenFormatter.formatTokens(group.week.totalTokens)
                    val h5Text = TokenFormatter.formatTokens(group.window5h.totalTokens)

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                        .background(if (isClaudeGpt) palette.lavender else palette.sky)
                                )
                                Text(
                                    text = group.label.ifBlank { group.id },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "本周 $weekText · 5h $h5Text",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                        ) {
                            if (clampedFill > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(clampedFill.coerceAtLeast(0.03f))
                                        .clip(CircleShape)
                                        .background(accentColor)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerFooterShortcut(
    icon: ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
