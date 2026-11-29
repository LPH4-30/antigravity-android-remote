package com.antigravity.remote.ui.monitor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.remote.data.model.DailyUsageDto
import com.antigravity.remote.data.model.ExternalQuotaDto
import com.antigravity.remote.data.model.ExternalQuotaGroupDto
import com.antigravity.remote.data.model.ExternalQuotaWindowDto
import com.antigravity.remote.data.model.GroupQuotaWindowDto
import com.antigravity.remote.data.model.ModelGroupUsageDto
import com.antigravity.remote.data.model.ModelUsageDto
import com.antigravity.remote.data.model.SwarmSummaryDto
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.ui.components.EditorialCard
import com.antigravity.remote.ui.components.MessageSanitizer
import com.antigravity.remote.ui.components.PlayfulPillButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.components.SleepingPlanetIllustration
import com.antigravity.remote.ui.components.TokenFormatter
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import kotlin.math.roundToLong

@Composable
fun UsageDashboardSection(
    state: MonitorUiState,
    onJumpToTasks: () -> Unit,
    onJumpToChanges: () -> Unit,
    onUpdateGroupBudgets: (Long, Long, Long, Long, () -> Unit) -> Unit,
    onClearBudgetError: () -> Unit,
    onOpenSwarm: (String?) -> Unit = {},
    onRefreshQuota: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val metrics = state.usageMetrics
    var showBudgetDialog by remember { mutableStateOf(false) }

    if (metrics == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (state.isLoadingUsage || !state.hasLoadedOnce) {
                CircularProgressIndicator(
                    color = LocalPlayfulPalette.current.coral,
                    strokeWidth = 3.dp
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "正在加载用量...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                SleepingPlanetIllustration()
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "暂无用量数据",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "请点击右上角刷新",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val dirtyCount = state.workspaceChanges?.files?.size ?: 0
    val activeBranch = state.workspaceChanges?.branch
    val resolvedGroups = remember(metrics) { TokenFormatter.resolveModelGroups(metrics) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Hero Card — Animated Cache Hit Rate Ring Gauge
        item(key = "hero_cache_gauge") {
            CacheHitGaugeHeroCard(metrics = metrics)
        }

        // 1.5 Direct Entry Card for Multi-Agent Swarm Board (when any swarm exists)
        if (state.swarms.isNotEmpty()) {
            item(key = "swarm_overview_card") {
                SwarmOverviewEntryCard(
                    swarms = state.swarms,
                    onOpenSwarm = onOpenSwarm
                )
            }
        }

        // 2. 2x2 Glanceable Mobile KPI Grid
        item(key = "kpi_grid") {
            KpiGridSection(
                metrics = metrics,
                dirtyFilesCount = dirtyCount,
                branchName = activeBranch,
                onJumpToTasks = onJumpToTasks,
                onJumpToChanges = onJumpToChanges
            )
        }

        // 2.5 Pluggable External Real-Time Quota Card (when configured on Bridge)
        val extQuota = metrics.externalQuota
        if (extQuota != null && extQuota.configured) {
            item(key = "external_live_quota") {
                ExternalQuotaLiveCard(
                    quota = extQuota,
                    isRefreshing = state.isLoadingUsage,
                    onRefresh = onRefreshQuota
                )
            }
        }

        // 3. 2-Group x 2-Window Model Quota Card (mirrors Desktop View Usage)
        item(key = "model_groups_quota") {
            ModelGroupsQuotaCard(
                groups = resolvedGroups,
                weekResetAt = metrics.week.weekResetAt,
                externalQuotaConfigured = extQuota?.configured == true,
                onOpenAdjust = {
                    onClearBudgetError()
                    showBudgetDialog = true
                }
            )
        }

        // 4. Interactive 7-Day Token Bar Chart
        item(key = "seven_day_chart") {
            SevenDayUsageChartCard(dailyTrend = metrics.dailyTrend)
        }

        // 5. Model Breakdown Bars
        item(key = "model_breakdown") {
            ModelBreakdownCard(models = metrics.models)
        }
    }

    if (showBudgetDialog) {
        val geminiGroup = resolvedGroups.firstOrNull { it.id == "gemini" }
        val claudeGroup = resolvedGroups.firstOrNull { it.id == "claude_gpt" }
        GroupBudgetsAdjustDialog(
            geminiWeeklyBudget = geminiGroup?.week?.budgetTokens?.takeIf { it > 0L }
                ?: TokenFormatter.DEFAULT_GEMINI_WEEK_BUDGET,
            gemini5hBudget = geminiGroup?.window5h?.budgetTokens?.takeIf { it > 0L }
                ?: TokenFormatter.DEFAULT_GEMINI_5H_BUDGET,
            claudeGptWeeklyBudget = claudeGroup?.week?.budgetTokens?.takeIf { it > 0L }
                ?: TokenFormatter.DEFAULT_CLAUDE_GPT_WEEK_BUDGET,
            claudeGpt5hBudget = claudeGroup?.window5h?.budgetTokens?.takeIf { it > 0L }
                ?: TokenFormatter.DEFAULT_CLAUDE_GPT_5H_BUDGET,
            isSaving = state.isUpdatingBudget,
            errorText = state.budgetError,
            onDismiss = {
                onClearBudgetError()
                showBudgetDialog = false
            },
            onSave = { gWeek, g5h, cWeek, c5h ->
                onUpdateGroupBudgets(gWeek, g5h, cWeek, c5h) {
                    showBudgetDialog = false
                }
            }
        )
    }
}

@Composable
private fun SwarmOverviewEntryCard(
    swarms: List<SwarmSummaryDto>,
    onOpenSwarm: (String?) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val latest = swarms.firstOrNull { it.status.equals("active", ignoreCase = true) }
        ?: swarms.firstOrNull()
        ?: return
    val isActive = latest.status.equals("active", ignoreCase = true)
    val swarmTitle = latest.title.ifBlank { latest.goalTitle.ifBlank { "多代理协作团队" } }
    val statusPillText = if (isActive) {
        "${latest.workingCount} 工作中 · ${latest.waitingCount} 待命"
    } else {
        "已完成"
    }

    EditorialCard(
        cornerRadius = 22.dp,
        shadowOffset = 3.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(palette.lavenderTint)
                            .border(1.2.dp, palette.inkBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = palette.lavender,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = "多代理协作看板",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (isActive) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, palette.inkBorder.copy(alpha = 0.4f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    PlayfulStatusDot(
                        isPulsing = isActive && latest.workingCount > 0,
                        color = if (isActive) StatusRunning else StatusIdle,
                        dotSize = 6.dp
                    )
                    Text(
                        text = statusPillText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (isActive) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = swarmTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (latest.goalLine.isNotBlank()) {
                    Text(
                        text = latest.goalLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${latest.totalMembers} 名成员 · #${latest.messageCount} 条留言",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                PlayfulPillButton(
                    onClick = { onOpenSwarm(latest.id) },
                    containerColor = palette.butter,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                    shadowOffset = 2.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "查看看板",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (swarms.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    swarms.take(4).forEach { item ->
                        val itemActive = item.status.equals("active", ignoreCase = true)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                .clickable { onOpenSwarm(item.id) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (itemActive) StatusRunning else StatusIdle)
                            )
                            Text(
                                text = item.title.ifBlank { item.goalTitle.ifBlank { item.id.take(8) } },
                                style = MaterialTheme.typography.labelSmall,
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
private fun CacheHitGaugeHeroCard(metrics: UsageMetricsResponseDto) {
    val palette = LocalPlayfulPalette.current
    val useWeek = metrics.week.totalTokens > 0L
    val hitRate = if (useWeek) metrics.week.cacheHitRate else metrics.today.cacheHitRate
    val savedCacheTokens = if (useWeek) metrics.week.cacheReadTokens else metrics.today.cacheReadTokens
    val inputTokens = if (useWeek) metrics.week.inputTokens else metrics.today.inputTokens
    val outputTokens = if (useWeek) metrics.week.outputTokens else metrics.today.outputTokens

    var animateReady by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hitRate) { animateReady = true }

    val animatedProgress by animateFloatAsState(
        targetValue = if (animateReady) hitRate.toFloat().coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing),
        label = "cacheGaugeSweep"
    )
    val gaugeColor = when {
        hitRate >= 0.70 -> palette.mint
        hitRate >= 0.40 -> palette.butter
        else -> palette.coral
    }
    val healthTint = when {
        hitRate >= 0.70 -> palette.mintTint
        hitRate >= 0.40 -> palette.butterTint
        else -> palette.coralTint
    }
    val trackColor = MaterialTheme.colorScheme.surfaceContainer

    EditorialCard(
        cornerRadius = 24.dp,
        shadowOffset = 3.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Animated Circular Ring Gauge
                Box(
                    modifier = Modifier.size(110.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 12.dp.toPx()
                        val inset = strokePx / 2f + 2.dp.toPx()
                        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                        val topLeft = Offset(inset, inset)

                        // Soft track ring
                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                        // Subtle ink outline on track
                        drawCircle(
                            color = palette.inkBorder.copy(alpha = 0.22f),
                            radius = (size.minDimension - 4.dp.toPx()) / 2f,
                            style = Stroke(width = 1.dp.toPx())
                        )
                        // Active sweep arc
                        if (animatedProgress > 0.005f) {
                            drawArc(
                                color = gaugeColor,
                                startAngle = -90f,
                                sweepAngle = animatedProgress * 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = TokenFormatter.formatPercent(hitRate, 1),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 20.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "缓存命中",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Human-friendly summary right next to the gauge
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(healthTint)
                            .border(1.dp, palette.inkBorder.copy(alpha = 0.45f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = TokenFormatter.cacheHealthLabel(hitRate),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (savedCacheTokens > 0L) {
                            "已省下 ${TokenFormatter.formatTokens(savedCacheTokens)} 重复输入"
                        } else {
                            "暂无缓存节省记录"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Compact Input / Cache / Output breakdown pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TokenBreakdownPill(
                    label = "新输入",
                    value = TokenFormatter.formatTokens(inputTokens),
                    dotColor = palette.sky,
                    modifier = Modifier.weight(1f)
                )
                TokenBreakdownPill(
                    label = "缓存命中",
                    value = TokenFormatter.formatTokens(savedCacheTokens),
                    dotColor = palette.mint,
                    modifier = Modifier.weight(1f)
                )
                TokenBreakdownPill(
                    label = "模型输出",
                    value = TokenFormatter.formatTokens(outputTokens),
                    dotColor = palette.coral,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TokenBreakdownPill(
    label: String,
    value: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun KpiGridSection(
    metrics: UsageMetricsResponseDto,
    dirtyFilesCount: Int,
    branchName: String?,
    onJumpToTasks: () -> Unit,
    onJumpToChanges: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            KpiTileCard(
                title = "今日消耗",
                primaryValue = TokenFormatter.formatTokens(metrics.today.totalTokens),
                subtitle = "${metrics.today.requests} 次请求 · 命中 ${TokenFormatter.formatPercent(metrics.today.cacheHitRate, 0)}",
                accentTint = palette.coralTint,
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = palette.coral,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.weight(1f)
            )
            KpiTileCard(
                title = "本周累计",
                primaryValue = TokenFormatter.formatTokens(metrics.week.totalTokens),
                subtitle = "${metrics.week.requests} 次请求 · 命中 ${TokenFormatter.formatPercent(metrics.week.cacheHitRate, 0)}",
                accentTint = palette.butterTint,
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.DataUsage,
                        contentDescription = null,
                        tint = palette.coral,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val activeCount = metrics.sessions.activeCount
            KpiTileCard(
                title = "活跃状态",
                primaryValue = if (activeCount > 0) "$activeCount 运行中" else "当前空闲",
                subtitle = "${metrics.sessions.totalHumanSessions} 个桌面与遥控会话",
                accentTint = palette.mintTint,
                leading = {
                    PlayfulStatusDot(
                        isPulsing = activeCount > 0,
                        color = if (activeCount > 0) StatusRunning else StatusIdle,
                        dotSize = 7.dp
                    )
                },
                onClick = onJumpToTasks,
                modifier = Modifier.weight(1f)
            )
            val cleanBranch = branchName?.takeIf { it.isNotBlank() && it != "本地" }
            KpiTileCard(
                title = "工作区改动",
                primaryValue = "$dirtyFilesCount 个文件",
                subtitle = when {
                    cleanBranch != null -> "分支 $cleanBranch"
                    dirtyFilesCount > 0 -> "点击查看改动"
                    else -> "工作区无改动"
                },
                accentTint = palette.skyTint,
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = palette.sky,
                        modifier = Modifier.size(16.dp)
                    )
                },
                onClick = onJumpToChanges,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun KpiTileCard(
    title: String,
    primaryValue: String,
    subtitle: String,
    accentTint: Color,
    leading: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(accentTint),
                        contentAlignment = Alignment.Center
                    ) {
                        leading()
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onClick != null) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Text(
                text = primaryValue,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 21.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ExternalQuotaLiveCard(
    quota: ExternalQuotaDto,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    val palette = LocalPlayfulPalette.current

    EditorialCard(
        cornerRadius = 22.dp,
        shadowOffset = 3.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "实时剩余额度",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    val tagText = when {
                        !quota.available -> "暂不可用"
                        quota.stale -> "数据较旧"
                        !quota.sourceLabel.isNullOrBlank() -> quota.sourceLabel
                        else -> "外部源"
                    }
                    val tagBg = if (quota.available && !quota.stale) palette.mintTint else palette.butterTint
                    Text(
                        text = tagText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tagBg)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.2.dp, palette.inkBorder, CircleShape)
                        .clickable(enabled = !isRefreshing, onClick = onRefresh)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新额度",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (isRefreshing) "刷新中" else "刷新",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (!quota.available) {
                Surface(
                    color = palette.butterTint.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.inkBorder.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${quota.error ?: "外部额度数据源暂不可用"}，下方已自动回退为本机估算。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            } else {
                quota.groups.forEach { group ->
                    val isClaudeGpt = group.id == "claude_gpt"
                    val accentColor = if (isClaudeGpt) palette.lavender else palette.sky
                    ExternalQuotaGroupBlock(group = group, accentColor = accentColor)
                }

                if (quota.aiCredits != null || !quota.updatedAt.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (quota.aiCredits != null) {
                            val formattedCredits = if (quota.aiCredits % 1.0 == 0.0) {
                                quota.aiCredits.toInt().toString()
                            } else {
                                String.format("%.2f", quota.aiCredits)
                            }
                            Text(
                                text = "AI 积分：$formattedCredits",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }
                        if (!quota.updatedAt.isNullOrBlank()) {
                            Text(
                                text = "更新：${formatQuotaTimestampShort(quota.updatedAt)}",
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
private fun ExternalQuotaGroupBlock(
    group: ExternalQuotaGroupDto,
    accentColor: Color
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = group.label.ifBlank { group.id },
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            group.weekly?.let { win ->
                ExternalQuotaWindowRow(
                    label = "周限额剩余",
                    window = win,
                    accentColor = accentColor
                )
            }
            group.window5h?.let { win ->
                ExternalQuotaWindowRow(
                    label = "5 小时限额剩余",
                    window = win,
                    accentColor = accentColor
                )
            }
        }
    }
}

@Composable
private fun ExternalQuotaWindowRow(
    label: String,
    window: ExternalQuotaWindowDto,
    accentColor: Color
) {
    val palette = LocalPlayfulPalette.current
    val pct = window.remainingPercent?.coerceIn(0.0, 100.0)
    val barFraction by animateFloatAsState(
        targetValue = ((pct ?: 0.0) / 100.0).toFloat(),
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "extQuotaBar"
    )
    val barColor = when {
        pct == null -> accentColor
        pct <= 15.0 -> palette.rose
        pct <= 35.0 -> palette.butter
        else -> accentColor
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val pctText = pct?.let {
                if (it % 1.0 == 0.0) "${it.toInt()}%" else String.format("%.1f%%", it)
            } ?: "--"
            val resetText = window.resetAt?.takeIf { it.isNotBlank() }?.let {
                " · 刷新 ${formatQuotaTimestampShort(it)}"
            }.orEmpty()
            Text(
                text = pctText + resetText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (pct != null && pct <= 15.0) palette.rose else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(barFraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(barColor)
            )
        }
    }
}

private fun formatQuotaTimestampShort(isoOrText: String): String {
    val trimmed = isoOrText.trim()
    if (trimmed.length >= 16 && trimmed[4] == '-' && trimmed[7] == '-') {
        val md = trimmed.substring(5, 10)
        val hm = trimmed.substring(11, 16)
        return "$md $hm"
    }
    return trimmed
}

@Composable
private fun ModelGroupsQuotaCard(
    groups: List<ModelGroupUsageDto>,
    weekResetAt: String,
    externalQuotaConfigured: Boolean = false,
    onOpenAdjust: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val shortCountdown = remember(weekResetAt) {
        TokenFormatter.formatShortResetCountdown(weekResetAt)
    }

    EditorialCard(
        cornerRadius = 22.dp,
        shadowOffset = 3.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header: "模型分组用量" + "按本机记录" subtle tag + "设上限" button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "模型分组用量",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = "按本机记录",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.butterTint)
                        .border(1.2.dp, palette.inkBorder, CircleShape)
                        .clickable(onClick = onOpenAdjust)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "设上限",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            groups.forEach { group ->
                val isClaudeGpt = group.id == "claude_gpt"
                val accentColor = if (isClaudeGpt) palette.lavender else palette.sky
                ModelGroupQuotaBlock(
                    group = group,
                    accentColor = accentColor,
                    resetCountdown = shortCountdown
                )
            }

            if (!externalQuotaConfigured) {
                Text(
                    text = "当前为本机对话记录估算；如需查看真实剩余百分比与刷新时间，可在电脑端桥接服务配置外部实时额度源。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ModelGroupQuotaBlock(
    group: ModelGroupUsageDto,
    accentColor: Color,
    resetCountdown: String
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = group.label.ifBlank { group.id },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "距重置 $resetCountdown",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            QuotaWindowBarRow(
                label = "本周",
                window = group.week,
                normalColor = accentColor,
                animKey = "${group.id}_week"
            )

            QuotaWindowBarRow(
                label = "近 5 小时",
                window = group.window5h,
                normalColor = accentColor,
                animKey = "${group.id}_5h"
            )
        }
    }
}

@Composable
private fun QuotaWindowBarRow(
    label: String,
    window: GroupQuotaWindowDto,
    normalColor: Color,
    animKey: String
) {
    val palette = LocalPlayfulPalette.current
    val rawRatio = window.usedRatio.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val clampedFill = rawRatio.toFloat().coerceIn(0f, 1f)

    var animateReady by rememberSaveable(animKey) { mutableStateOf(false) }
    LaunchedEffect(clampedFill) { animateReady = true }

    val animatedFill by animateFloatAsState(
        targetValue = if (animateReady) clampedFill else 0f,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "quotaFill_$animKey"
    )
    val barColor by animateColorAsState(
        targetValue = when {
            rawRatio >= 0.90 -> palette.rose
            rawRatio >= 0.65 -> palette.coral
            else -> normalColor
        },
        label = "quotaColor_$animKey"
    )
    val badgeTint = when {
        rawRatio >= 0.90 -> palette.roseTint
        rawRatio >= 0.65 -> palette.coralTint
        else -> MaterialTheme.colorScheme.surface
    }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${TokenFormatter.formatTokens(window.totalTokens)} / ${TokenFormatter.formatTokens(window.budgetTokens)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = TokenFormatter.formatPercent(rawRatio, 0),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (rawRatio >= 0.65) barColor else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeTint)
                        .border(0.8.dp, palette.inkBorder.copy(alpha = 0.25f), CircleShape)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(0.8.dp, palette.inkBorder.copy(alpha = 0.28f), CircleShape)
        ) {
            if (animatedFill > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedFill.coerceAtLeast(0.03f))
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }
    }
}

@Composable
private fun SevenDayUsageChartCard(dailyTrend: List<DailyUsageDto>) {
    val palette = LocalPlayfulPalette.current
    var selectedIdx by rememberSaveable(dailyTrend.size) {
        mutableIntStateOf((dailyTrend.lastIndex).coerceAtLeast(0))
    }
    val safeIdx = selectedIdx.coerceIn(0, (dailyTrend.lastIndex).coerceAtLeast(0))
    val selectedDay = dailyTrend.getOrNull(safeIdx)
    val maxTokens = remember(dailyTrend) {
        dailyTrend.maxOfOrNull { it.totalTokens }?.coerceAtLeast(1L) ?: 1L
    }

    var animateReady by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(dailyTrend) { animateReady = true }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "近 7 天消耗趋势",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDotLabel("缓存", palette.mint)
                    LegendDotLabel("新增", palette.coral)
                }
            }

            // Interactive tooltip banner for the tapped day
            if (selectedDay != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.butterTint)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "${selectedDay.date.takeLast(5).ifBlank { selectedDay.label }} · ${if (selectedDay.label == "今") "今天" else "周${selectedDay.label}"}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${selectedDay.requests} 次请求 · 缓存命中 ${TokenFormatter.formatPercent(selectedDay.cacheHitRate, 1)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = TokenFormatter.formatTokens(selectedDay.totalTokens),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = palette.coral
                    )
                }
            }

            if (dailyTrend.isEmpty()) {
                Text(
                    text = "暂无最近 7 天的消耗记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                // Interactive 7-bar Canvas columns
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    dailyTrend.forEachIndexed { idx, day ->
                        val isSelected = idx == safeIdx
                        val targetRatio = (day.totalTokens.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
                        val animatedRatio by animateFloatAsState(
                            targetValue = if (animateReady) targetRatio else 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessLow
                            ),
                            label = "dayBar_$idx"
                        )
                        val cachedRatio = if (day.totalTokens > 0L) {
                            (day.cacheReadTokens.toFloat() / day.totalTokens.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) palette.coralTint.copy(alpha = 0.45f) else Color.Transparent
                                )
                                .clickable { selectedIdx = idx }
                                .padding(horizontal = 3.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                val barW = (size.width * 0.68f).coerceAtLeast(10.dp.toPx())
                                val left = (size.width - barW) / 2f
                                val maxBarH = size.height - 6.dp.toPx()
                                val barH = if (day.totalTokens > 0L) {
                                    (maxBarH * animatedRatio).coerceAtLeast(8.dp.toPx())
                                } else {
                                    4.dp.toPx()
                                }
                                val top = size.height - barH
                                val radius = CornerRadius(7.dp.toPx(), 7.dp.toPx())

                                if (day.totalTokens <= 0L) {
                                    drawRoundRect(
                                        color = palette.inkBorder.copy(alpha = 0.14f),
                                        topLeft = Offset(left, top),
                                        size = Size(barW, barH),
                                        cornerRadius = radius
                                    )
                                } else {
                                    // Total bar in playful coral (fresh input + output)
                                    drawRoundRect(
                                        color = palette.coral,
                                        topLeft = Offset(left, top),
                                        size = Size(barW, barH),
                                        cornerRadius = radius
                                    )
                                    // Cached segment anchored at bottom in mint
                                    val cachedH = barH * cachedRatio
                                    if (cachedH > 2f) {
                                        drawRoundRect(
                                            color = palette.mint,
                                            topLeft = Offset(left, size.height - cachedH),
                                            size = Size(barW, cachedH),
                                            cornerRadius = radius
                                        )
                                    }
                                    if (isSelected) {
                                        drawRoundRect(
                                            color = palette.inkBorder,
                                            topLeft = Offset(left, top),
                                            size = Size(barW, barH),
                                            cornerRadius = radius,
                                            style = Stroke(width = 1.6.dp.toPx())
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = day.label.ifBlank { day.date.takeLast(2) },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium
                                ),
                                color = if (isSelected) {
                                    palette.coral
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDotLabel(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ModelBreakdownCard(models: List<ModelUsageDto>) {
    val palette = LocalPlayfulPalette.current
    val accentColors = listOf(
        palette.coral,
        palette.sky,
        palette.mint,
        palette.lavender,
        palette.butter
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "各模型消耗分布",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )

            if (models.isEmpty()) {
                Text(
                    text = "还没有模型调用统计记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                models.take(6).forEachIndexed { idx, item ->
                    val barColor = accentColors[idx % accentColors.size]
                    val friendlyName = remember(item.displayName, item.model) {
                        MessageSanitizer.humanizeModelName(item.displayName.ifBlank { item.model })
                    }
                    val shareFill = item.share.toFloat().coerceIn(0.03f, 1f)
                    val animatedWidth by animateFloatAsState(
                        targetValue = shareFill,
                        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                        label = "modelBar_$idx"
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(barColor)
                                )
                                Text(
                                    text = friendlyName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${TokenFormatter.formatTokens(item.totalTokens)} · ${TokenFormatter.formatPercent(item.share, 0)}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "缓存 ${TokenFormatter.formatPercent(item.cacheHitRate, 0)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(palette.mintTint)
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(animatedWidth)
                                    .clip(CircleShape)
                                    .background(barColor)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatMillionsInput(tokens: Long): String {
    val m = tokens / 1_000_000.0
    return if (m % 1.0 == 0.0) m.toLong().toString()
    else String.format(java.util.Locale.US, "%.1f", m)
}

@Composable
private fun GroupBudgetsAdjustDialog(
    geminiWeeklyBudget: Long,
    gemini5hBudget: Long,
    claudeGptWeeklyBudget: Long,
    claudeGpt5hBudget: Long,
    isSaving: Boolean,
    errorText: String?,
    onDismiss: () -> Unit,
    onSave: (Long, Long, Long, Long) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    var gWeekInput by remember(geminiWeeklyBudget) { mutableStateOf(formatMillionsInput(geminiWeeklyBudget)) }
    var g5hInput by remember(gemini5hBudget) { mutableStateOf(formatMillionsInput(gemini5hBudget)) }
    var cWeekInput by remember(claudeGptWeeklyBudget) { mutableStateOf(formatMillionsInput(claudeGptWeeklyBudget)) }
    var c5hInput by remember(claudeGpt5hBudget) { mutableStateOf(formatMillionsInput(claudeGpt5hBudget)) }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "设置分组提醒上限",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "单位：百万 (M) tokens",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Gemini group
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(palette.sky)
                        )
                        Text(
                            text = "Gemini 系列",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = gWeekInput,
                            onValueChange = {
                                gWeekInput = it.filter { ch -> ch.isDigit() || ch == '.' }
                                localError = null
                            },
                            label = { Text("本周") },
                            suffix = { Text("M") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = g5hInput,
                            onValueChange = {
                                g5hInput = it.filter { ch -> ch.isDigit() || ch == '.' }
                                localError = null
                            },
                            label = { Text("近 5h") },
                            suffix = { Text("M") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Claude / GPT group
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(palette.lavender)
                        )
                        Text(
                            text = "Claude / GPT 系列",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = cWeekInput,
                            onValueChange = {
                                cWeekInput = it.filter { ch -> ch.isDigit() || ch == '.' }
                                localError = null
                            },
                            label = { Text("本周") },
                            suffix = { Text("M") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = c5hInput,
                            onValueChange = {
                                c5hInput = it.filter { ch -> ch.isDigit() || ch == '.' }
                                localError = null
                            },
                            label = { Text("近 5h") },
                            suffix = { Text("M") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                val displayError = localError ?: errorText
                if (!displayError.isNullOrBlank()) {
                    Text(
                        text = displayError,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.rose
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("取消") }
        },
        confirmButton = {
            PlayfulPillButton(
                onClick = {
                    val gw = gWeekInput.trim().toDoubleOrNull()
                    val g5 = g5hInput.trim().toDoubleOrNull()
                    val cw = cWeekInput.trim().toDoubleOrNull()
                    val c5 = c5hInput.trim().toDoubleOrNull()
                    if (listOf(gw, g5, cw, c5).any { it == null || !it.isFinite() || it < 0.1 }) {
                        localError = "各项上限不能低于 0.1M（100K）"
                        return@PlayfulPillButton
                    }
                    onSave(
                        (gw!! * 1_000_000.0).roundToLong(),
                        (g5!! * 1_000_000.0).roundToLong(),
                        (cw!! * 1_000_000.0).roundToLong(),
                        (c5!! * 1_000_000.0).roundToLong()
                    )
                },
                enabled = !isSaving,
                shadowOffset = 2.dp,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text("保存上限", style = MaterialTheme.typography.labelLarge)
            }
        }
    )
}
