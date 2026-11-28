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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.antigravity.remote.data.model.SwarmBoardMessageDto
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.data.model.SwarmMemberDto
import com.antigravity.remote.data.model.SwarmSummaryDto
import com.antigravity.remote.data.model.SwarmThreadDto
import com.antigravity.remote.ui.components.EditorialCard
import com.antigravity.remote.ui.components.MarkdownMessageText
import com.antigravity.remote.ui.components.MessageSanitizer
import com.antigravity.remote.ui.components.PlayfulIconBadgeButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.components.SleepingPlanetIllustration
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import com.antigravity.remote.ui.theme.StatusWarning

@Composable
fun SwarmBoardSheet(
    swarms: List<SwarmSummaryDto>,
    activeSwarm: SwarmDetailDto?,
    selectedSwarmId: String?,
    isLoading: Boolean,
    errorText: String?,
    onSelectSwarm: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    var selectedTab by rememberSaveable(activeSwarm?.id) { mutableIntStateOf(0) }
    var showSwarmPicker by rememberSaveable(activeSwarm?.id) { mutableStateOf(false) }
    val tabStateHolder = rememberSaveableStateHolder()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Ultra-compact full-screen header: 1 slim title row + 1 slim 4-tab pill bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Close button
                        PlayfulIconBadgeButton(
                            onClick = onDismiss,
                            size = 34.dp
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭蜂群看板",
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Swarm title (tappable when multiple swarms exist)
                        val heading = activeSwarm?.title?.ifBlank { activeSwarm.goal?.title.orEmpty() }
                            ?.ifBlank { "蜂群协作看板" }
                            ?: "蜂群协作看板"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (swarms.size > 1) {
                                        Modifier.clickable { showSwarmPicker = !showSwarmPicker }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = heading,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (swarms.size > 1) {
                                Icon(
                                    imageVector = if (showSwarmPicker) {
                                        Icons.Rounded.KeyboardArrowUp
                                    } else {
                                        Icons.Rounded.KeyboardArrowDown
                                    },
                                    contentDescription = "切换蜂群",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        // Compact live status pill
                        if (activeSwarm != null) {
                            val isActive = activeSwarm.status.equals("active", ignoreCase = true)
                            val workingCount = activeSwarm.members.count {
                                !it.killed && it.state.equals("working", ignoreCase = true)
                            }
                            val msgCount = activeSwarm.messages.size
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (isActive) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isActive) palette.mint.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                PlayfulStatusDot(
                                    isPulsing = isActive && workingCount > 0,
                                    color = if (isActive) StatusRunning else StatusIdle,
                                    dotSize = 6.dp
                                )
                                Text(
                                    text = if (isActive) "$workingCount 工作中 · #$msgCount" else "已完成 · #$msgCount",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (isActive) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }

                        // Refresh button
                        PlayfulIconBadgeButton(
                            onClick = onRefresh,
                            size = 34.dp
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新协作看板",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Inline multi-swarm switcher (only shown on title tap; zero DropdownMenu)
                    if (showSwarmPicker && swarms.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            swarms.forEach { item ->
                                val isSelected = item.id == (selectedSwarmId ?: activeSwarm?.id)
                                val isItemActive = item.status.equals("active", ignoreCase = true)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (isSelected) palette.coralTint else MaterialTheme.colorScheme.surface)
                                        .border(
                                            width = if (isSelected) 1.3.dp else 1.dp,
                                            color = if (isSelected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            onSelectSwarm(item.id)
                                            showSwarmPicker = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (isItemActive) StatusRunning else StatusIdle)
                                    )
                                    Text(
                                        text = item.title.ifBlank { item.goalTitle.ifBlank { item.id.take(8) } },
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (!errorText.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.roseTint)
                                .border(1.dp, palette.rose.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRefresh) {
                                Text("重试", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    // Slim 4-tab pill bar (蜂群图谱 default first tab)
                    val tabLabels = listOf("蜂群图谱", "总览", "留言板", "成员")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(BorderStroke(1.1.dp, palette.inkBorder.copy(alpha = 0.8f)), CircleShape)
                            .padding(2.5.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        tabLabels.forEachIndexed { idx, label ->
                            val selected = selectedTab == idx
                            val pillBg by animateColorAsState(
                                targetValue = if (selected) palette.butter else MaterialTheme.colorScheme.surfaceContainer,
                                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                                label = "swarmTabBg_$idx"
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(pillBg)
                                    .then(
                                        if (selected) {
                                            Modifier.border(BorderStroke(1.dp, palette.inkBorder), CircleShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable { selectedTab = idx }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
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
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                // Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        activeSwarm == null && isLoading -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(
                                    color = palette.coral,
                                    strokeWidth = 3.dp
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "正在加载协作看板...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        activeSwarm == null -> {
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
                                    text = "暂无协作记录",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        else -> {
                            tabStateHolder.SaveableStateProvider(key = "${activeSwarm.id}_$selectedTab") {
                                when (selectedTab) {
                                    0 -> SwarmGraphTab(swarm = activeSwarm)
                                    1 -> SwarmOverviewTab(
                                        swarm = activeSwarm,
                                        swarms = swarms,
                                        selectedSwarmId = selectedSwarmId,
                                        onSelectSwarm = onSelectSwarm
                                    )
                                    2 -> SwarmMessagesTab(messages = activeSwarm.messages)
                                    else -> SwarmMembersTab(swarm = activeSwarm)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwarmOverviewTab(
    swarm: SwarmDetailDto,
    swarms: List<SwarmSummaryDto>,
    selectedSwarmId: String?,
    onSelectSwarm: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val memberByName = remember(swarm.members) {
        swarm.members.associateBy { it.name.lowercase() }
    }
    val workingCount = remember(swarm.members) {
        swarm.members.count { !it.killed && it.state.equals("working", ignoreCase = true) }
    }
    val waitingCount = remember(swarm.members) {
        swarm.members.count { !it.killed && it.state.equals("waiting", ignoreCase = true) }
    }
    val donePosts = remember(swarm.messages) {
        swarm.messages.count { it.isDone }
    }
    val goalDisplay = remember(swarm.goal, swarm.title) {
        val goalLine = swarm.goal?.line.orEmpty().trim()
        val goalTitle = swarm.goal?.title.orEmpty().trim()
        when {
            goalLine.isNotBlank() -> goalLine
            goalTitle.isNotBlank() && goalTitle != swarm.title -> goalTitle
            else -> ""
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Goal banner (moved here from header so Graph tab gets maximum vertical space)
        if (goalDisplay.isNotBlank()) {
            item(key = "overview_goal") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.butterTint)
                        .border(1.dp, palette.inkBorder.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "当前蜂群目标",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = palette.coral
                    )
                    Text(
                        text = goalDisplay,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Multi-swarm switcher cards (moved here from header)
        if (swarms.size > 1) {
            item(key = "overview_swarm_switcher") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "切换蜂群 (${swarms.size})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        swarms.forEach { item ->
                            val isSelected = item.id == (selectedSwarmId ?: swarm.id)
                            val isItemActive = item.status.equals("active", ignoreCase = true)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSelected) palette.coralTint else MaterialTheme.colorScheme.surface)
                                    .border(
                                        width = if (isSelected) 1.4.dp else 1.dp,
                                        color = if (isSelected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectSwarm(item.id) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (isItemActive) StatusRunning else StatusIdle)
                                )
                                Text(
                                    text = item.title.ifBlank { item.goalTitle.ifBlank { item.id.take(8) } },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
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
        item(key = "overview_stats") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OverviewMetricChip(
                    label = "工作中",
                    value = workingCount.toString(),
                    accent = palette.mint,
                    bg = palette.mintTint,
                    modifier = Modifier.weight(1f)
                )
                OverviewMetricChip(
                    label = "待命",
                    value = waitingCount.toString(),
                    accent = StatusWarning,
                    bg = palette.butterTint,
                    modifier = Modifier.weight(1f)
                )
                OverviewMetricChip(
                    label = "交付动态",
                    value = donePosts.toString(),
                    accent = palette.sky,
                    bg = palette.skyTint,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (swarm.threads.isNotEmpty()) {
            item(key = "threads_header") {
                Text(
                    text = "工作分组 (${swarm.threads.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            items(swarm.threads, key = { it.id.ifBlank { it.title } }) { thread ->
                SwarmThreadCard(
                    thread = thread,
                    memberByName = memberByName
                )
            }
        } else {
            item(key = "no_threads") {
                EditorialCard(
                    cornerRadius = 16.dp,
                    shadowOffset = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${swarm.members.size} 名成员 · ${swarm.messages.size} 条动态",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewMetricChip(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    bg: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontFeatureSettings = "tnum"
                ),
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SwarmMembersTab(swarm: SwarmDetailDto) {
    val palette = LocalPlayfulPalette.current
    val hasActiveMembers = remember(swarm.members) {
        swarm.members.any { !it.killed && !it.state.equals("killed", ignoreCase = true) }
    }
    var memberFilter by rememberSaveable(swarm.id, hasActiveMembers) {
        mutableStateOf(if (hasActiveMembers) "active" else "all")
    }
    val filteredMembers = remember(swarm.members, memberFilter) {
        val list = if (memberFilter == "active") {
            swarm.members.filter { !it.killed && !it.state.equals("killed", ignoreCase = true) }
        } else {
            swarm.members
        }
        list.sortedWith(
            compareBy<SwarmMemberDto>(
                { memberStatePriority(it) },
                { if (it.role.equals("coordinator", ignoreCase = true)) 0 else 1 },
                { it.name.lowercase() }
            )
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "roster_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "团队成员 (${filteredMembers.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val options = listOf("active" to "仅看活跃", "all" to "全部")
                    options.forEach { (key, label) ->
                        val selected = memberFilter == key
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) palette.butter else MaterialTheme.colorScheme.surface)
                                .border(
                                    width = if (selected) 1.3.dp else 1.dp,
                                    color = if (selected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape
                                )
                                .clickable { memberFilter = key }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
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
            }
        }

        if (filteredMembers.isEmpty()) {
            item(key = "empty_members") {
                Text(
                    text = "暂无符合条件的成员",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        } else {
            items(filteredMembers, key = { it.name }) { member ->
                SwarmMemberCard(member = member)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwarmThreadCard(
    thread: SwarmThreadDto,
    memberByName: Map<String, SwarmMemberDto>
) {
    val palette = LocalPlayfulPalette.current
    val taskNames = remember(thread.tasks) {
        thread.tasks.map { it.trim() }.filter { it.isNotEmpty() }
    }

    EditorialCard(
        cornerRadius = 18.dp,
        shadowOffset = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = thread.title.ifBlank { thread.id.ifBlank { "协作分组" } },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            if (thread.goal.isNotBlank()) {
                Text(
                    text = thread.goal,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (taskNames.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    taskNames.forEach { taskName ->
                        val matchedMember = memberByName[taskName.lowercase()]
                        val dotColor = when {
                            matchedMember == null -> palette.sky
                            matchedMember.killed || matchedMember.state.equals("killed", ignoreCase = true) -> StatusIdle
                            matchedMember.state.equals("working", ignoreCase = true) -> StatusRunning
                            matchedMember.state.equals("waiting", ignoreCase = true) -> StatusWarning
                            else -> StatusIdle
                        }
                        val isWorking = matchedMember != null &&
                            !matchedMember.killed &&
                            matchedMember.state.equals("working", ignoreCase = true)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            PlayfulStatusDot(
                                isPulsing = isWorking,
                                color = dotColor,
                                dotSize = 7.dp
                            )
                            Text(
                                text = taskName,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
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

@Composable
private fun SwarmMemberCard(member: SwarmMemberDto) {
    val palette = LocalPlayfulPalette.current
    val normalizedState = if (member.killed) "killed" else member.state.lowercase()
    val (statusLabel, statusBg, statusFg, dotColor, isPulsing) = when (normalizedState) {
        "working" -> Quintuple("工作中", palette.mintTint, palette.mint, StatusRunning, true)
        "waiting" -> Quintuple("待命", palette.butterTint, StatusWarning, StatusWarning, false)
        "stopped" -> Quintuple("已停止", MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurfaceVariant, StatusIdle, false)
        else -> Quintuple("已结束", MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurfaceVariant, StatusIdle, false)
    }
    val modelLabel = remember(member.modelDisplayName, member.model) {
        MessageSanitizer.humanizeModelName(member.modelDisplayName.ifBlank { member.model })
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (normalizedState == "working") 1.4.dp else 1.dp,
            color = if (normalizedState == "working") palette.mint else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(modifier = Modifier.padding(top = 3.dp)) {
                PlayfulStatusDot(
                    isPulsing = isPulsing,
                    color = dotColor,
                    dotSize = 8.dp
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = member.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (member.role.equals("coordinator", ignoreCase = true)) {
                            Text(
                                text = "协调者",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.coral,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.coralTint)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = statusFg,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(statusBg)
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = modelLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (member.lastPostSeq != null) {
                        Text(
                            text = "最近 #${member.lastPostSeq}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.sky
                        )
                    }
                }

                if (member.taskDescription.isNotBlank()) {
                    Text(
                        text = member.taskDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwarmMessagesTab(messages: List<SwarmBoardMessageDto>) {
    val palette = LocalPlayfulPalette.current
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    val ordered = remember(messages, newestFirst) {
        if (newestFirst) messages.sortedByDescending { it.seq } else messages.sortedBy { it.seq }
    }

    if (messages.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Forum,
                contentDescription = null,
                tint = palette.lavender,
                modifier = Modifier.size(44.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "暂无留言",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "board_sort_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "共 ${messages.size} 条团队动态",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .clickable { newestFirst = !newestFirst }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (newestFirst) "最新优先" else "最早优先",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        items(ordered, key = { it.seq }) { msg ->
            SwarmBoardMessageCard(message = msg)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwarmBoardMessageCard(message: SwarmBoardMessageDto) {
    val palette = LocalPlayfulPalette.current
    var expanded by rememberSaveable(message.seq) { mutableStateOf(false) }
    val isCoordinator = message.agent.equals("coordinator", ignoreCase = true)
    val cleanBody = remember(message.text) {
        message.text.replace("\r\n", "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    }
    val isLongBody = cleanBody.length > 110 || cleanBody.count { it == '\n' } >= 3
    val shortTime = remember(message.time) { formatSwarmTime(message.time) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (message.isDone) 1.3.dp else 1.dp,
            color = if (message.isDone) palette.mint else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = isLongBody) { expanded = !expanded }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "#${message.seq}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                    Text(
                        text = message.agent.ifBlank { "agent" },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isCoordinator) palette.coral else palette.sky,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isCoordinator) palette.coralTint else palette.skyTint)
                            .padding(horizontal = 9.dp, vertical = 2.dp)
                    )
                    if (message.isDone) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.mintTint)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = palette.mint,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "done",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = palette.mint
                            )
                        }
                    }
                }
                if (shortTime.isNotBlank()) {
                    Text(
                        text = shortTime,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (message.mentions.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    message.mentions.distinct().forEach { mention ->
                        val label = if (mention.startsWith("@")) mention else "@$mention"
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.lavender,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.lavenderTint)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (expanded) {
                val compactTypography = MaterialTheme.typography.copy(
                    bodyLarge = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp)
                )
                MaterialTheme(typography = compactTypography) {
                    MarkdownMessageText(
                        text = cleanBody.ifBlank { "（空消息）" },
                        textColor = MaterialTheme.colorScheme.onSurface,
                        isAssistant = false
                    )
                }
            } else {
                Text(
                    text = cleanBody.ifBlank { "（空消息）" },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isLongBody) {
                Text(
                    text = if (expanded) "收起内容" else "点击展开全文",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.coral
                )
            }
        }
    }
}

private fun memberStatePriority(member: SwarmMemberDto): Int {
    if (member.killed) return 3
    return when (member.state.lowercase()) {
        "working" -> 0
        "waiting" -> 1
        "stopped" -> 2
        else -> 3
    }
}

private fun formatSwarmTime(raw: String?): String {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return ""
    val timeMatch = Regex("""(\d{2}:\d{2}(?::\d{2})?)""").find(trimmed)
    return timeMatch?.groupValues?.getOrNull(1) ?: trimmed.takeLast(8)
}

private data class Quintuple<A, B, C, D, E>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E
)
