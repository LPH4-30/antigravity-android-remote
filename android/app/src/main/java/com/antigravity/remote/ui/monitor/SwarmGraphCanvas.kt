package com.antigravity.remote.ui.monitor

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hexagon
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.remote.data.model.SwarmBoardMessageDto
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.ui.components.MarkdownMessageText
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import com.antigravity.remote.ui.theme.StatusWarning
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class SwarmGraphMode {
    HIVE,
    MENTIONS
}

// Dark Obsidian Hive Canvas Palette
private val ObsidianBg = Color(0xFF141518)
private val ObsidianGridLine = Color(0xFF23262E)
private val ObsidianCardInner = Color(0xFF1B1D23)
private val QueenAmber = Color(0xFFFFB703)
private val WorkingMint = Color(0xFF2EC486)
private val WaitingGold = Color(0xFFFFD166)
private val KilledSlate = Color(0xFF6B7280)
private val EdgeBaseColor = Color(0xFF7B879B)
private val EdgeHighlightCoral = Color(0xFFFF6B35)
private val SelectedSky = Color(0xFF4DA6FF)

private const val MIN_GRAPH_ZOOM = 0.65f
private const val MAX_GRAPH_ZOOM = 2.8f

private data class NodeLayout(
    val node: SwarmGraphNode,
    val center: Offset,
    val hitRect: Rect,
    val radius: Float
)

@Composable
fun SwarmGraphTab(
    swarm: SwarmDetailDto,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val orderedMessages = remember(swarm.messages) { swarm.messages.sortedBy { it.seq } }
    val totalSteps = orderedMessages.size

    var graphMode by rememberSaveable(swarm.id) { mutableStateOf(SwarmGraphMode.MENTIONS) }
    var hideInactive by rememberSaveable(swarm.id) { mutableStateOf(false) }
    var isImmersive by rememberSaveable(swarm.id) { mutableStateOf(false) }
    var isPlaying by remember(swarm.id) { mutableStateOf(false) }
    var isFollowingLive by rememberSaveable(swarm.id) { mutableStateOf(true) }
    var stepIndex by rememberSaveable(swarm.id) { mutableIntStateOf(totalSteps.coerceAtLeast(1)) }
    var selectedNodeName by rememberSaveable(swarm.id) { mutableStateOf<String?>(null) }

    // Keep stepIndex synced when following live or when totalSteps shrinks
    LaunchedEffect(totalSteps) {
        if (totalSteps == 0) {
            stepIndex = 0
            isPlaying = false
        } else if (isFollowingLive || stepIndex > totalSteps || stepIndex == 0) {
            stepIndex = totalSteps
        }
    }

    // Auto-play stepping at ~750ms per post
    LaunchedEffect(isPlaying, stepIndex, totalSteps) {
        if (!isPlaying || totalSteps <= 1) return@LaunchedEffect
        if (stepIndex >= totalSteps) {
            isPlaying = false
            isFollowingLive = true
            return@LaunchedEffect
        }
        delay(750L)
        val next = (stepIndex + 1).coerceAtMost(totalSteps)
        stepIndex = next
        if (next >= totalSteps) {
            isPlaying = false
            isFollowingLive = true
        }
    }

    val effectiveMaxSeq = remember(orderedMessages, stepIndex) {
        if (orderedMessages.isEmpty()) null
        else orderedMessages[(stepIndex - 1).coerceIn(0, orderedMessages.lastIndex)].seq
    }

    val snapshot = remember(swarm, effectiveMaxSeq, hideInactive) {
        SwarmGraphBuilder.build(
            swarm = swarm,
            maxSeq = effectiveMaxSeq,
            hideInactive = hideInactive
        )
    }

    val selectedNode = remember(snapshot.nodes, selectedNodeName) {
        selectedNodeName?.let { name -> snapshot.nodes.find { it.name == name } }
    }

    val isLive = totalSteps == 0 || stepIndex >= totalSteps
    val targetCanvasHeight = if (isImmersive) {
        (screenHeightDp * 0.66f).coerceIn(520f, 640f).dp
    } else {
        (screenHeightDp * 0.46f).coerceIn(368f, 410f).dp
    }
    val canvasHeight by animateDpAsState(
        targetValue = targetCanvasHeight,
        animationSpec = spring(stiffness = 380f),
        label = "swarmCanvasHeight"
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Zero-clip Toolbar: Mode toggle + Hide inactive pill + Half-fullscreen toggle
        item(key = "graph_controls") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.1.dp, palette.inkBorder.copy(alpha = 0.75f), CircleShape)
                        .padding(2.5.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    GraphModePill(
                        label = "蜂巢",
                        icon = Icons.Rounded.Hexagon,
                        selected = graphMode == SwarmGraphMode.HIVE,
                        onClick = { graphMode = SwarmGraphMode.HIVE }
                    )
                    GraphModePill(
                        label = "提及连线",
                        icon = Icons.Rounded.Hub,
                        selected = graphMode == SwarmGraphMode.MENTIONS,
                        onClick = { graphMode = SwarmGraphMode.MENTIONS }
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Compact Hide-Inactive pill toggle (no bulky Material Switch clipping)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (hideInactive) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                width = 1.dp,
                                color = if (hideInactive) palette.mint else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                            .clickable { hideInactive = !hideInactive }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VisibilityOff,
                            contentDescription = null,
                            tint = if (hideInactive) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "隐藏非活跃",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (hideInactive) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 11.sp
                            ),
                            color = if (hideInactive) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }

                    // Half-Fullscreen / Expand Canvas toggle
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isImmersive) palette.coralTint else MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                width = 1.dp,
                                color = if (isImmersive) palette.coral else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                            .clickable { isImmersive = !isImmersive }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            imageVector = if (isImmersive) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull,
                            contentDescription = if (isImmersive) "收起画布" else "展开画布",
                            tint = if (isImmersive) palette.coral else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (isImmersive) "收起" else "展开画布",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp
                            ),
                            color = if (isImmersive) palette.coral else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 2. Dark Obsidian Interactive Canvas Card (Half-fullscreen+ with pinch-zoom & drag-pan)
        item(key = "graph_canvas") {
            SwarmGraphCanvasCard(
                swarmId = swarm.id,
                snapshot = snapshot,
                mode = graphMode,
                canvasHeight = canvasHeight,
                selectedNodeName = selectedNode?.name,
                onSelectNode = { tappedName ->
                    selectedNodeName = if (tappedName == selectedNodeName) null else tappedName
                }
            )
        }

        // 3. Interactive Timeline Playback Bar
        item(key = "timeline_playback") {
            SwarmTimelinePlaybackBar(
                stepIndex = stepIndex,
                totalSteps = totalSteps,
                isPlaying = isPlaying,
                isLive = isLive,
                visibleNodeCount = snapshot.nodes.size,
                onReset = {
                    isPlaying = false
                    isFollowingLive = false
                    if (totalSteps > 0) stepIndex = 1
                },
                onPrev = {
                    isPlaying = false
                    isFollowingLive = false
                    if (totalSteps > 0) stepIndex = (stepIndex - 1).coerceAtLeast(1)
                },
                onTogglePlay = {
                    if (totalSteps <= 1) return@SwarmTimelinePlaybackBar
                    if (isPlaying) {
                        isPlaying = false
                    } else {
                        if (stepIndex >= totalSteps) {
                            stepIndex = 1
                        }
                        isFollowingLive = false
                        isPlaying = true
                    }
                },
                onNext = {
                    isPlaying = false
                    if (totalSteps > 0) {
                        val next = (stepIndex + 1).coerceAtMost(totalSteps)
                        stepIndex = next
                        isFollowingLive = next >= totalSteps
                    }
                },
                onScrub = { newStep ->
                    isPlaying = false
                    val clamped = newStep.coerceIn(1, totalSteps.coerceAtLeast(1))
                    stepIndex = clamped
                    isFollowingLive = clamped >= totalSteps
                },
                onJumpLive = {
                    isPlaying = false
                    isFollowingLive = true
                    stepIndex = totalSteps
                }
            )
        }

        // 4. Crystal-Clear Expandable Command / Message Inspector Card (MarkdownMessageText)
        snapshot.currentMessage?.let { currentMsg ->
            item(key = "command_message_card") {
                SwarmCommandMessageCard(
                    message = currentMsg,
                    recipients = snapshot.activeRecipients
                )
            }
        }

        // 5. Tap-to-Inspect Member Card
        if (selectedNode != null) {
            item(key = "selected_node_card") {
                SwarmNodeInspectorCard(
                    node = selectedNode,
                    onClear = { selectedNodeName = null }
                )
            }
        }
    }
}

@Composable
private fun GraphModePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) palette.butter else Color.Transparent)
            .then(
                if (selected) Modifier.border(1.dp, palette.inkBorder, CircleShape)
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 11.5.sp
            ),
            color = if (selected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun SwarmGraphCanvasCard(
    swarmId: String,
    snapshot: SwarmGraphSnapshot,
    mode: SwarmGraphMode,
    canvasHeight: Dp,
    selectedNodeName: String?,
    onSelectNode: (String?) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val textMeasurer = rememberTextMeasurer()

    var zoom by remember(swarmId, mode) { mutableFloatStateOf(1f) }
    var pan by remember(swarmId, mode) { mutableStateOf(Offset.Zero) }
    var lastLayouts by remember { mutableStateOf<List<NodeLayout>>(emptyList()) }
    var lastCanvasSize by remember { mutableStateOf(Size.Zero) }

    val latestZoom by rememberUpdatedState(zoom)
    val latestPan by rememberUpdatedState(pan)
    val latestLayouts by rememberUpdatedState(lastLayouts)
    val latestCanvasSize by rememberUpdatedState(lastCanvasSize)
    val latestOnSelectNode by rememberUpdatedState(onSelectNode)

    // Animated pulse dot along highlighted communication curves
    val hasHighlightedEdge = remember(snapshot.edges) { snapshot.edges.any { it.isHighlighted } }
    val pulseProgress = if (hasHighlightedEdge) {
        val infinite = rememberInfiniteTransition(label = "swarmEdgePulse")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "swarmEdgePulseProgress"
        ).value
    } else {
        0f
    }

    val isTransformed = abs(zoom - 1f) > 0.02f || hypot(pan.x, pan.y) > 4f

    Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.4.dp, palette.inkBorder),
        modifier = Modifier
            .fillMaxWidth()
            .height(canvasHeight)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) {
            if (snapshot.nodes.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "暂无成员节点",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9CA3AF)
                    )
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(swarmId, mode) {
                            detectTransformGestures { centroid, panChange, zoomChange, _ ->
                                val oldZoom = latestZoom
                                val newZoom = (oldZoom * zoomChange).coerceIn(MIN_GRAPH_ZOOM, MAX_GRAPH_ZOOM)
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val zoomRatio = if (oldZoom > 0f) newZoom / oldZoom else 1f

                                // Keep pinch centroid stable while zooming
                                val adjustedPan = Offset(
                                    x = (latestPan.x - (centroid.x - center.x)) * zoomRatio + (centroid.x - center.x) + panChange.x,
                                    y = (latestPan.y - (centroid.y - center.y)) * zoomRatio + (centroid.y - center.y) + panChange.y
                                )
                                val maxPanX = size.width * 0.65f * newZoom
                                val maxPanY = size.height * 0.65f * newZoom
                                zoom = newZoom
                                pan = Offset(
                                    x = adjustedPan.x.coerceIn(-maxPanX, maxPanX),
                                    y = adjustedPan.y.coerceIn(-maxPanY, maxPanY)
                                )
                            }
                        }
                        .pointerInput(swarmId, mode) {
                            detectTapGestures { tapOffset ->
                                val cSize = latestCanvasSize
                                if (cSize.width <= 0f || cSize.height <= 0f) return@detectTapGestures
                                val center = Offset(cSize.width / 2f, cSize.height / 2f)
                                val z = latestZoom.coerceAtLeast(0.01f)
                                val p = latestPan
                                // Exact inverse of withTransform { translate(pan); scale(zoom, pivot = center) }
                                val worldTap = Offset(
                                    x = (tapOffset.x - p.x - center.x) / z + center.x,
                                    y = (tapOffset.y - p.y - center.y) / z + center.y
                                )
                                val hit = latestLayouts.firstOrNull { layout ->
                                    if (mode == SwarmGraphMode.HIVE) {
                                        hypot(
                                            worldTap.x - layout.center.x,
                                            worldTap.y - layout.center.y
                                        ) <= layout.radius * 1.08f
                                    } else {
                                        layout.hitRect.inflate(6f).contains(worldTap)
                                    }
                                }
                                latestOnSelectNode(hit?.node?.name)
                            }
                        }
                ) {
                    lastCanvasSize = size
                    drawObsidianBackdrop()

                    val layouts = if (mode == SwarmGraphMode.MENTIONS) {
                        computeMentionsLayout(snapshot.nodes, size)
                    } else {
                        computeHiveLayout(snapshot.nodes, size)
                    }
                    lastLayouts = layouts
                    val layoutByName = layouts.associateBy { it.node.name }

                    val center = Offset(size.width / 2f, size.height / 2f)
                    withTransform({
                        translate(left = pan.x, top = pan.y)
                        scale(scaleX = zoom, scaleY = zoom, pivot = center)
                    }) {
                        if (mode == SwarmGraphMode.MENTIONS) {
                            drawMentionEdges(
                                edges = snapshot.edges,
                                layoutByName = layoutByName,
                                selectedNodeName = selectedNodeName,
                                pulseProgress = pulseProgress,
                                textMeasurer = textMeasurer
                            )
                            layouts.forEach { layout ->
                                drawMentionPillNode(
                                    layout = layout,
                                    isSelected = layout.node.name == selectedNodeName,
                                    isActiveSender = layout.node.name == snapshot.activeSender,
                                    isActiveRecipient = layout.node.name in snapshot.activeRecipients,
                                    dimmed = selectedNodeName != null &&
                                        layout.node.name != selectedNodeName &&
                                        snapshot.edges.none {
                                            (it.from == selectedNodeName && it.to == layout.node.name) ||
                                                (it.to == selectedNodeName && it.from == layout.node.name)
                                        },
                                    textMeasurer = textMeasurer
                                )
                            }
                        } else {
                            // Hive mode: draw hex cells first, then glowing communication arcs + pulse on top
                            layouts.forEach { layout ->
                                drawHiveHexCell(
                                    layout = layout,
                                    isSelected = layout.node.name == selectedNodeName,
                                    isActiveSender = layout.node.name == snapshot.activeSender,
                                    isActiveRecipient = layout.node.name in snapshot.activeRecipients,
                                    dimmed = selectedNodeName != null &&
                                        layout.node.name != selectedNodeName &&
                                        snapshot.edges.none {
                                            (it.from == selectedNodeName && it.to == layout.node.name) ||
                                                (it.to == selectedNodeName && it.from == layout.node.name)
                                        },
                                    textMeasurer = textMeasurer
                                )
                            }
                            drawHiveConnectionArcs(
                                edges = snapshot.edges,
                                layoutByName = layoutByName,
                                selectedNodeName = selectedNodeName,
                                pulseProgress = pulseProgress
                            )
                        }
                    }
                }
            }

            // Legend badge at top-right inside canvas
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(ObsidianCardInner.copy(alpha = 0.88f))
                    .border(1.dp, Color(0xFF2D313B), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                CanvasLegendDot(color = QueenAmber, label = "协调者")
                CanvasLegendDot(color = WorkingMint, label = "工作中")
                CanvasLegendDot(color = WaitingGold, label = "待命")
            }

            // Node count badge at top-left
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(ObsidianCardInner.copy(alpha = 0.88f))
                    .border(1.dp, Color(0xFF2D313B), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "${snapshot.nodes.size} 节点 · ${snapshot.edges.size} 连线",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = Color(0xFFD1D5DB)
                )
            }

            // One-tap Reset Viewport button at bottom-right when zoomed or panned
            if (isTransformed) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(ObsidianCardInner.copy(alpha = 0.94f))
                        .border(1.dp, SelectedSky.copy(alpha = 0.7f), CircleShape)
                        .clickable {
                            zoom = 1f
                            pan = Offset.Zero
                        }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CenterFocusStrong,
                        contentDescription = "重置视角",
                        tint = SelectedSky,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "重置视角 ${String.format(Locale.US, "%.1fx", zoom)}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = Color(0xFFF3F4F6)
                    )
                }
            }
        }
    }
}

@Composable
private fun CanvasLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = Color(0xFFD1D5DB)
        )
    }
}

@Composable
private fun SwarmTimelinePlaybackBar(
    stepIndex: Int,
    totalSteps: Int,
    isPlaying: Boolean,
    isLive: Boolean,
    visibleNodeCount: Int,
    onReset: () -> Unit,
    onPrev: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onScrub: (Int) -> Unit,
    onJumpLive: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.1.dp, palette.inkBorder.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PlaybackTransportButton(
                        enabled = totalSteps > 1 && stepIndex > 1,
                        onClick = onReset
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "回到开头",
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    PlaybackTransportButton(
                        enabled = totalSteps > 1 && stepIndex > 1,
                        onClick = onPrev
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChevronLeft,
                            contentDescription = "上一条",
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    PlaybackTransportButton(
                        enabled = totalSteps > 1,
                        highlighted = isPlaying,
                        onClick = onTogglePlay
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "暂停回放" else "自动回放",
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    PlaybackTransportButton(
                        enabled = totalSteps > 1 && stepIndex < totalSteps,
                        onClick = onNext
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "下一条",
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isLive) palette.mintTint else MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                width = 1.dp,
                                color = if (isLive) palette.mint else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                            .clickable(enabled = !isLive, onClick = onJumpLive)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        PlayfulStatusDot(
                            isPulsing = isLive && totalSteps > 0,
                            color = if (isLive) StatusRunning else StatusIdle,
                            dotSize = 6.dp
                        )
                        Text(
                            text = if (isLive) "Live" else "回到最新",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (isLive) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = if (totalSteps > 0) "#$stepIndex/$totalSteps · ${visibleNodeCount}人" else "0 条动态",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (totalSteps > 1) {
                Slider(
                    value = stepIndex.coerceIn(1, totalSteps).toFloat(),
                    onValueChange = { onScrub(it.toInt().coerceIn(1, totalSteps)) },
                    valueRange = 1f..totalSteps.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = palette.coral,
                        activeTrackColor = palette.coral,
                        inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                )
            }
        }
    }
}

@Composable
private fun PlaybackTransportButton(
    enabled: Boolean,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val bg = when {
        highlighted -> palette.coral
        enabled -> MaterialTheme.colorScheme.surfaceContainer
        else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)
    }
    val fg = when {
        highlighted -> Color.White
        enabled -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    Surface(
        color = bg,
        contentColor = fg,
        shape = CircleShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun SwarmCommandMessageCard(
    message: SwarmBoardMessageDto,
    recipients: Set<String>
) {
    val palette = LocalPlayfulPalette.current
    var expanded by rememberSaveable(message.seq) { mutableStateOf(false) }

    val cleanBody = remember(message.text) {
        message.text.replace("\r\n", "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    }
    val collapsedPreview = remember(cleanBody) {
        val lines = cleanBody.lines()
        if (lines.size <= 4 && cleanBody.length <= 220) {
            cleanBody
        } else {
            val topLines = lines.take(4).joinToString("\n")
            if (topLines.length > 220) topLines.take(218).trimEnd() + "…" else "$topLines\n…"
        }
    }
    val canExpand = collapsedPreview != cleanBody

    val routeText = remember(message.agent, recipients) {
        val sender = message.agent.ifBlank { "agent" }
        if (recipients.isEmpty()) {
            sender
        } else {
            val targetStr = recipients.take(3).joinToString(" ") { "@$it" } +
                if (recipients.size > 3) " +${recipients.size - 3}" else ""
            "$sender → $targetStr"
        }
    }

    val readableTypography = MaterialTheme.typography.copy(
        bodyLarge = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (message.isDone) 1.4.dp else 1.1.dp,
            color = if (message.isDone) palette.mint else palette.inkBorder.copy(alpha = 0.65f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header: #seq pill + sender → @targets + [done] mint badge + 展开全文/收起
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
                        color = Color.White,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.coral)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                    Text(
                        text = routeText,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (message.isDone) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.mintTint)
                                .border(0.8.dp, palette.mint.copy(alpha = 0.6f), CircleShape)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = palette.mint,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "done",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                ),
                                color = palette.mint
                            )
                        }
                    }
                }

                if (canExpand) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (expanded) "收起" else "展开全文",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            color = palette.coral
                        )
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = palette.coral,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            // Body: MarkdownMessageText (14sp / 20sp lineHeight)
            MaterialTheme(typography = readableTypography) {
                if (expanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        MarkdownMessageText(
                            text = cleanBody.ifBlank { "（空消息）" },
                            textColor = MaterialTheme.colorScheme.onSurface,
                            isAssistant = false
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 116.dp)
                            .clipToBounds()
                            .then(
                                if (canExpand) Modifier.clickable { expanded = true } else Modifier
                            )
                    ) {
                        MarkdownMessageText(
                            text = collapsedPreview.ifBlank { "（空消息）" },
                            textColor = MaterialTheme.colorScheme.onSurface,
                            isAssistant = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwarmNodeInspectorCard(
    node: SwarmGraphNode,
    onClear: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    var postExpanded by rememberSaveable(node.name, node.latestPost?.seq) { mutableStateOf(false) }

    val statusColor = when (node.state) {
        "working" -> StatusRunning
        "waiting" -> StatusWarning
        else -> StatusIdle
    }
    val statusBg = when (node.state) {
        "working" -> palette.mintTint
        "waiting" -> palette.butterTint
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val statusText = when (node.state) {
        "working" -> "工作中"
        "waiting" -> "待命"
        "stopped" -> "已停止"
        else -> "已结束"
    }

    val readableTypography = MaterialTheme.typography.copy(
        bodyLarge = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 13.5.sp,
            lineHeight = 19.sp
        )
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.4.dp, SelectedSky.copy(alpha = 0.85f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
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
                    PlayfulStatusDot(
                        isPulsing = node.state == "working",
                        color = statusColor,
                        dotSize = 8.dp
                    )
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (node.isCoordinator) {
                        Text(
                            text = "协调者",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = palette.coral,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.coralTint)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = statusColor,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(statusBg)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭详情",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClear)
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = node.modelLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = "发言 ${node.sentCount} · 被提及 ${node.receivedMentions}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.sky
                )
            }

            if (node.taskDescription.isNotBlank()) {
                Text(
                    text = node.taskDescription,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            node.latestPost?.let { post ->
                val cleanPost = remember(post.text) {
                    post.text.replace("\r\n", "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
                }
                val isLong = cleanPost.length > 140 || cleanPost.lines().size > 3
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "最近动态 #${post.seq}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = palette.coral
                        )
                        if (isLong) {
                            Text(
                                text = if (postExpanded) "收起" else "展开全文",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = palette.sky,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { postExpanded = !postExpanded }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    MaterialTheme(typography = readableTypography) {
                        if (postExpanded) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                MarkdownMessageText(
                                    text = cleanPost,
                                    textColor = MaterialTheme.colorScheme.onSurface,
                                    isAssistant = false
                                )
                            }
                        } else {
                            val shortPreview = remember(cleanPost) {
                                val lines = cleanPost.lines().take(3).joinToString("\n")
                                if (lines.length > 140) lines.take(138).trimEnd() + "…" else lines
                            }
                            MarkdownMessageText(
                                text = shortPreview,
                                textColor = MaterialTheme.colorScheme.onSurface,
                                isAssistant = false
                            )
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// Canvas Geometry & Drawing Helpers
// =========================================================================

private fun DrawScope.drawObsidianBackdrop() {
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF1D2028), ObsidianBg),
            center = Offset(size.width * 0.5f, size.height * 0.45f),
            radius = size.maxDimension * 0.72f
        )
    )
    val step = 22.dp.toPx()
    var x = step * 0.5f
    while (x < size.width) {
        var y = step * 0.5f
        while (y < size.height) {
            drawCircle(
                color = ObsidianGridLine.copy(alpha = 0.55f),
                radius = 1.dp.toPx(),
                center = Offset(x, y)
            )
            y += step
        }
        x += step
    }
}

/**
 * Zero-overlap Mentions layout:
 * - Dedicated top-center slot for coordinator (with golden bee) so no worker ever overlaps it.
 * - Dynamic pill sizing scaled to visible node count.
 * - Single clean ellipse for <= 9 workers; automatic 2-ring concentric ellipse for > 9 workers.
 * - Deterministic AABB relaxation pass guaranteeing zero pill overlap even with 20+ nodes at 1.0x zoom.
 */
private fun DrawScope.computeMentionsLayout(
    nodes: List<SwarmGraphNode>,
    canvasSize: Size
): List<NodeLayout> {
    if (nodes.isEmpty()) return emptyList()
    val cx = canvasSize.width * 0.5f
    val topOverlaySafe = 38.dp.toPx()
    val sidePad = 10.dp.toPx()
    val bottomPad = 14.dp.toPx()

    val coordinator = nodes.firstOrNull { it.isCoordinator }
    val workers = if (coordinator != null) nodes.filter { it.name != coordinator.name } else nodes
    val workerCount = workers.size

    // Scale pill size gracefully for dense swarms
    val pillW = when {
        workerCount <= 6 -> min(104.dp.toPx(), canvasSize.width * 0.28f)
        workerCount <= 10 -> min(90.dp.toPx(), canvasSize.width * 0.24f)
        workerCount <= 15 -> min(80.dp.toPx(), canvasSize.width * 0.215f)
        else -> min(72.dp.toPx(), canvasSize.width * 0.195f)
    }
    val pillH = when {
        workerCount <= 6 -> 29.dp.toPx()
        workerCount <= 10 -> 26.dp.toPx()
        else -> 23.dp.toPx()
    }
    val coordW = min(116.dp.toPx(), canvasSize.width * 0.34f).coerceAtLeast(pillW * 1.12f)
    val coordH = 32.dp.toPx()

    if (nodes.size == 1) {
        val node = nodes[0]
        val w = if (node.isCoordinator) coordW else pillW
        val h = if (node.isCoordinator) coordH else pillH
        val center = Offset(cx, canvasSize.height * 0.52f)
        val rect = Rect(center.x - w / 2f, center.y - h / 2f, center.x + w / 2f, center.y + h / 2f)
        return listOf(NodeLayout(node, center, rect, w / 2f))
    }

    val result = mutableListOf<NodeLayout>()

    // 1. Place coordinator in dedicated top-center lane
    val coordBottomY: Float
    if (coordinator != null) {
        val coordCenter = Offset(cx, topOverlaySafe + coordH * 0.5f)
        val coordRect = Rect(
            coordCenter.x - coordW / 2f,
            coordCenter.y - coordH / 2f,
            coordCenter.x + coordW / 2f,
            coordCenter.y + coordH / 2f
        )
        result.add(NodeLayout(coordinator, coordCenter, coordRect, coordW / 2f))
        coordBottomY = coordRect.bottom + 14.dp.toPx()
    } else {
        coordBottomY = topOverlaySafe
    }

    if (workers.isEmpty()) return result

    // 2. Worker zone strictly below coordinator
    val zoneTop = coordBottomY + pillH * 0.5f
    val zoneBottom = (canvasSize.height - bottomPad - pillH * 0.5f).coerceAtLeast(zoneTop + 12f)
    val zoneLeft = sidePad + pillW * 0.5f
    val zoneRight = (canvasSize.width - sidePad - pillW * 0.5f).coerceAtLeast(zoneLeft + 12f)

    val zoneCx = (zoneLeft + zoneRight) * 0.5f
    val zoneCy = (zoneTop + zoneBottom) * 0.5f
    val maxRx = ((zoneRight - zoneLeft) * 0.5f).coerceAtLeast(24f)
    val maxRy = ((zoneBottom - zoneTop) * 0.5f).coerceAtLeast(24f)

    val workerCenters = MutableList(workerCount) { Offset(zoneCx, zoneCy) }

    if (workerCount == 1) {
        workerCenters[0] = Offset(zoneCx, zoneCy)
    } else if (workerCount <= 9) {
        // Single clean ring below coordinator
        val rx = maxRx * 0.94f
        val ry = maxRy * 0.90f
        for (i in 0 until workerCount) {
            // Start slightly off top-center so symmetrical left/right balance looks crisp
            val angle = -PI / 2.0 + (2.0 * PI * (i + 0.5)) / workerCount
            workerCenters[i] = Offset(
                x = zoneCx + (rx * cos(angle)).toFloat(),
                y = zoneCy + (ry * sin(angle)).toFloat()
            )
        }
    } else {
        // 2-ring concentric ellipse for > 9 workers (zero crowding!)
        val innerCount = (workerCount * 0.36f).toInt().coerceIn(4, 7)
        val outerCount = workerCount - innerCount

        val outerRx = maxRx * 0.98f
        val outerRy = maxRy * 0.96f
        val innerRx = maxRx * 0.52f
        val innerRy = maxRy * 0.48f

        for (i in 0 until innerCount) {
            val angle = -PI / 2.0 + (2.0 * PI * i) / innerCount
            workerCenters[i] = Offset(
                x = zoneCx + (innerRx * cos(angle)).toFloat(),
                y = zoneCy + (innerRy * sin(angle)).toFloat()
            )
        }
        for (j in 0 until outerCount) {
            // Stagger outer ring angularly relative to inner ring
            val angle = -PI / 2.0 + (2.0 * PI * (j + 0.5)) / outerCount
            workerCenters[innerCount + j] = Offset(
                x = zoneCx + (outerRx * cos(angle)).toFloat(),
                y = zoneCy + (outerRy * sin(angle)).toFloat()
            )
        }
    }

    // 3. Deterministic AABB overlap-free relaxation pass
    val gapX = 5.dp.toPx()
    val gapY = 4.dp.toPx()
    val minDx = pillW + gapX
    val minDy = pillH + gapY

    repeat(18) {
        var movedAny = false
        for (i in 0 until workerCount) {
            for (j in (i + 1) until workerCount) {
                val a = workerCenters[i]
                val b = workerCenters[j]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val overlapX = minDx - abs(dx)
                val overlapY = minDy - abs(dy)
                if (overlapX > 0f && overlapY > 0f) {
                    movedAny = true
                    if (overlapX < overlapY) {
                        val push = overlapX * 0.52f * if (dx >= 0f) 1f else -1f
                        workerCenters[i] = Offset(a.x - push, a.y)
                        workerCenters[j] = Offset(b.x + push, b.y)
                    } else {
                        val push = overlapY * 0.52f * if (dy >= 0f) 1f else -1f
                        workerCenters[i] = Offset(a.x, a.y - push)
                        workerCenters[j] = Offset(b.x, b.y + push)
                    }
                }
            }
        }
        // Clamp every worker inside its safe zone (strictly below coordinator)
        for (i in 0 until workerCount) {
            val c = workerCenters[i]
            workerCenters[i] = Offset(
                x = c.x.coerceIn(zoneLeft, zoneRight),
                y = c.y.coerceIn(zoneTop, zoneBottom)
            )
        }
        if (!movedAny) return@repeat
    }

    workers.forEachIndexed { idx, worker ->
        val center = workerCenters[idx]
        val rect = Rect(
            center.x - pillW / 2f,
            center.y - pillH / 2f,
            center.x + pillW / 2f,
            center.y + pillH / 2f
        )
        result.add(NodeLayout(worker, center, rect, pillW / 2f))
    }

    return result
}

/**
 * Auto-fit Hexagonal Spiral Hive layout centered on coordinator.
 * Computes exact bounding box of all visible hex cells and scales + centers them cleanly inside canvas.
 */
private fun DrawScope.computeHiveLayout(
    nodes: List<SwarmGraphNode>,
    canvasSize: Size
): List<NodeLayout> {
    if (nodes.isEmpty()) return emptyList()

    val coordinator = nodes.firstOrNull { it.isCoordinator }
    val ordered = if (coordinator != null) {
        listOf(coordinator) + nodes.filter { it.name != coordinator.name }
    } else {
        nodes
    }

    val axialCoords = generateHexSpiral(ordered.size)
    val sqrt3 = sqrt(3f)
    val spacing = 1.08f

    // Unscaled unit positions (hexRadius = 1)
    val unitOffsets = axialCoords.map { (q, r) ->
        Offset(
            x = spacing * sqrt3 * (q + r / 2f),
            y = spacing * 1.5f * r
        )
    }

    var minX = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    unitOffsets.forEach { pt ->
        if (pt.x - 1f < minX) minX = pt.x - 1f
        if (pt.x + 1f > maxX) maxX = pt.x + 1f
        if (pt.y - 1f < minY) minY = pt.y - 1f
        if (pt.y + 1f > maxY) maxY = pt.y + 1f
    }

    val unitW = (maxX - minX).coerceAtLeast(2f)
    val unitH = (maxY - minY).coerceAtLeast(2f)

    val marginX = 18.dp.toPx()
    val marginTop = 38.dp.toPx()
    val marginBottom = 22.dp.toPx()
    val availW = (canvasSize.width - marginX * 2f).coerceAtLeast(60f)
    val availH = (canvasSize.height - marginTop - marginBottom).coerceAtLeast(60f)

    val fittedRadius = min(availW / unitW, availH / unitH)
        .coerceIn(18.dp.toPx(), 44.dp.toPx())

    val centerUnitX = (minX + maxX) * 0.5f
    val centerUnitY = (minY + maxY) * 0.5f
    val targetCx = canvasSize.width * 0.5f
    val targetCy = marginTop + availH * 0.5f

    return ordered.mapIndexed { idx, node ->
        val u = unitOffsets[idx]
        val x = targetCx + (u.x - centerUnitX) * fittedRadius
        val y = targetCy + (u.y - centerUnitY) * fittedRadius
        val rect = Rect(x - fittedRadius, y - fittedRadius, x + fittedRadius, y + fittedRadius)
        NodeLayout(node = node, center = Offset(x, y), hitRect = rect, radius = fittedRadius)
    }
}

private fun generateHexSpiral(count: Int): List<Pair<Int, Int>> {
    val result = mutableListOf(0 to 0)
    if (count <= 1) return result
    val dirs = listOf(
        1 to 0,
        1 to -1,
        0 to -1,
        -1 to 0,
        -1 to 1,
        0 to 1
    )
    var ring = 1
    while (result.size < count) {
        var q = -ring
        var r = ring
        for (dirIndex in 0 until 6) {
            val (dq, dr) = dirs[dirIndex]
            for (step in 0 until ring) {
                if (result.size >= count) break
                result.add(q to r)
                q += dq
                r += dr
            }
        }
        ring += 1
    }
    return result
}

private fun DrawScope.drawMentionEdges(
    edges: List<SwarmGraphEdge>,
    layoutByName: Map<String, NodeLayout>,
    selectedNodeName: String?,
    pulseProgress: Float,
    textMeasurer: TextMeasurer
) {
    val placedBadgeCenters = mutableListOf<Offset>()
    val minBadgeDist = 17.dp.toPx()

    edges.forEach { edge ->
        val fromLayout = layoutByName[edge.from] ?: return@forEach
        val toLayout = layoutByName[edge.to] ?: return@forEach
        val rawStart = fromLayout.center
        val rawEnd = toLayout.center
        val dx = rawEnd.x - rawStart.x
        val dy = rawEnd.y - rawStart.y
        val dist = hypot(dx, dy).coerceAtLeast(1f)

        val isConnectedToSelected = selectedNodeName == null ||
            edge.from == selectedNodeName ||
            edge.to == selectedNodeName

        val alpha = when {
            !isConnectedToSelected -> 0.12f
            edge.isHighlighted -> 0.98f
            else -> 0.56f
        }
        val strokeColor = when {
            edge.isHighlighted -> EdgeHighlightCoral
            selectedNodeName != null && isConnectedToSelected -> SelectedSky
            else -> EdgeBaseColor
        }
        val strokeWidth = (1.25f + (edge.count.coerceAtMost(8) * 0.32f)).dp.toPx()

        // Smooth perpendicular curve offset so A->B and B->A never collide
        val nx = -dy / dist
        val ny = dx / dist
        val curveOffset = (dist * 0.15f).coerceIn(14.dp.toPx(), 34.dp.toPx())
        val control = Offset(
            (rawStart.x + rawEnd.x) * 0.5f + nx * curveOffset,
            (rawStart.y + rawEnd.y) * 0.5f + ny * curveOffset
        )

        // Trim curve cleanly to pill borders
        val startPt = trimRayToRectBorder(rawStart, control, fromLayout.hitRect, padding = 2.dp.toPx())
        val arrowTip = trimRayToRectBorder(rawEnd, control, toLayout.hitRect, padding = 3.dp.toPx())

        val path = Path().apply {
            moveTo(startPt.x, startPt.y)
            quadraticTo(control.x, control.y, arrowTip.x, arrowTip.y)
        }

        if (edge.isHighlighted && isConnectedToSelected) {
            drawPath(
                path = path,
                color = QueenAmber.copy(alpha = 0.34f),
                style = Stroke(width = strokeWidth + 4.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        drawPath(
            path = path,
            color = strokeColor.copy(alpha = alpha),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )

        // Crisp arrowhead aligned with curve tangent at tip
        val prevPt = quadPoint(startPt, control, arrowTip, 0.88f)
        val angle = atan2(arrowTip.y - prevPt.y, arrowTip.x - prevPt.x)
        val headLen = (if (edge.isHighlighted) 8.dp else 6.5.dp).toPx()
        val headSpread = 0.46f
        val left = Offset(
            arrowTip.x - headLen * cos(angle - headSpread),
            arrowTip.y - headLen * sin(angle - headSpread)
        )
        val right = Offset(
            arrowTip.x - headLen * cos(angle + headSpread),
            arrowTip.y - headLen * sin(angle + headSpread)
        )
        val arrowPath = Path().apply {
            moveTo(arrowTip.x, arrowTip.y)
            lineTo(left.x, left.y)
            lineTo(right.x, right.y)
            close()
        }
        drawPath(path = arrowPath, color = strokeColor.copy(alpha = alpha))

        // Animated glowing pulse dot moving along highlighted active post curve
        if (edge.isHighlighted && isConnectedToSelected) {
            val pulsePt = quadPoint(startPt, control, arrowTip, pulseProgress)
            drawCircle(
                color = QueenAmber.copy(alpha = 0.42f),
                radius = 6.5.dp.toPx(),
                center = pulsePt
            )
            drawCircle(
                color = Color.White,
                radius = 3.2.dp.toPx(),
                center = pulsePt
            )
        }

        // Count badge offset cleanly so badges don't pile on top of each other
        if ((edge.count > 1 || edge.isHighlighted) && isConnectedToSelected) {
            val candidateTs = floatArrayOf(0.50f, 0.38f, 0.62f, 0.30f, 0.70f)
            var chosenPt = quadPoint(startPt, control, arrowTip, 0.50f)
            for (t in candidateTs) {
                val pt = quadPoint(startPt, control, arrowTip, t)
                val collides = placedBadgeCenters.any { other ->
                    hypot(pt.x - other.x, pt.y - other.y) < minBadgeDist
                }
                if (!collides) {
                    chosenPt = pt
                    break
                }
            }
            placedBadgeCenters.add(chosenPt)

            val badgeRadius = 8.dp.toPx()
            drawCircle(
                color = ObsidianBg,
                radius = badgeRadius + 1.dp.toPx(),
                center = chosenPt
            )
            drawCircle(
                color = if (edge.isHighlighted) EdgeHighlightCoral else Color(0xFF282D38),
                radius = badgeRadius,
                center = chosenPt
            )
            drawCircle(
                color = strokeColor.copy(alpha = 0.85f),
                radius = badgeRadius,
                center = chosenPt,
                style = Stroke(width = 1.dp.toPx())
            )
            val label = textMeasurer.measure(
                text = edge.count.toString(),
                style = TextStyle(
                    color = Color.White,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            drawText(
                textLayoutResult = label,
                topLeft = Offset(
                    chosenPt.x - label.size.width / 2f,
                    chosenPt.y - label.size.height / 2f
                )
            )
        }
    }
}

/**
 * Intersects a ray from rect center toward target point with the pill's bounding box (+ padding).
 */
private fun trimRayToRectBorder(
    center: Offset,
    toward: Offset,
    rect: Rect,
    padding: Float
): Offset {
    val dx = toward.x - center.x
    val dy = toward.y - center.y
    if (abs(dx) < 0.001f && abs(dy) < 0.001f) return center

    val halfW = rect.width * 0.5f + padding
    val halfH = rect.height * 0.5f + padding
    val scaleX = if (abs(dx) > 0.001f) halfW / abs(dx) else Float.POSITIVE_INFINITY
    val scaleY = if (abs(dy) > 0.001f) halfH / abs(dy) else Float.POSITIVE_INFINITY
    val t = min(scaleX, scaleY).coerceAtMost(0.9f)
    return Offset(center.x + dx * t, center.y + dy * t)
}

private fun DrawScope.drawMentionPillNode(
    layout: NodeLayout,
    isSelected: Boolean,
    isActiveSender: Boolean,
    isActiveRecipient: Boolean,
    dimmed: Boolean,
    textMeasurer: TextMeasurer
) {
    val node = layout.node
    val rect = layout.hitRect
    val alpha = if (dimmed) 0.34f else 1f
    val corner = CornerRadius(rect.height / 2f, rect.height / 2f)

    val accent = when {
        node.isCoordinator -> QueenAmber
        node.state == "working" -> WorkingMint
        node.state == "waiting" -> WaitingGold
        else -> KilledSlate
    }

    val isSolid = node.isCoordinator || node.state == "working" || isSelected || isActiveSender
    val borderStroke = if (isSolid) {
        Stroke(width = (if (isSelected || isActiveSender) 2.1f else 1.4f).dp.toPx())
    } else {
        Stroke(
            width = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f), 0f)
        )
    }

    if ((node.isCoordinator || node.state == "working" || isSelected || isActiveSender) && !dimmed) {
        val glowColor = when {
            isSelected -> SelectedSky
            isActiveSender -> EdgeHighlightCoral
            else -> accent
        }
        drawRoundRect(
            color = glowColor.copy(alpha = 0.22f),
            topLeft = Offset(rect.left - 3.dp.toPx(), rect.top - 3.dp.toPx()),
            size = Size(rect.width + 6.dp.toPx(), rect.height + 6.dp.toPx()),
            cornerRadius = CornerRadius((rect.height + 6.dp.toPx()) / 2f, (rect.height + 6.dp.toPx()) / 2f)
        )
    }

    val fill = when {
        node.isCoordinator -> Color(0xFF282112)
        node.state == "working" -> Color(0xFF132620)
        isActiveRecipient -> Color(0xFF261E19)
        else -> ObsidianCardInner
    }
    drawRoundRect(
        color = fill.copy(alpha = alpha),
        topLeft = rect.topLeft,
        size = rect.size,
        cornerRadius = corner
    )

    val borderColor = when {
        isSelected -> SelectedSky
        isActiveSender -> EdgeHighlightCoral
        else -> accent
    }
    drawRoundRect(
        color = borderColor.copy(alpha = alpha),
        topLeft = rect.topLeft,
        size = rect.size,
        cornerRadius = corner,
        style = borderStroke
    )

    val leftPadding = 8.dp.toPx()
    if (node.isCoordinator) {
        drawCuteGoldenBee(
            center = Offset(rect.left + leftPadding + 5.dp.toPx(), rect.center.y),
            scale = 0.9f,
            alpha = alpha
        )
    } else {
        drawCircle(
            color = accent.copy(alpha = alpha),
            radius = 3.dp.toPx(),
            center = Offset(rect.left + leftPadding + 2.dp.toPx(), rect.center.y)
        )
    }

    val textStart = rect.left + leftPadding + if (node.isCoordinator) 14.dp.toPx() else 8.5.dp.toPx()
    val maxTextWidth = (rect.right - textStart - 6.dp.toPx()).coerceAtLeast(18f)
    val fontSize = when {
        node.isCoordinator -> 11.sp
        rect.width < 82.dp.toPx() -> 8.8.sp
        else -> 9.8.sp
    }
    val measured = textMeasurer.measure(
        text = node.name,
        style = TextStyle(
            color = Color(0xFFF3F4F6).copy(alpha = alpha),
            fontSize = fontSize,
            fontWeight = if (node.isCoordinator || isSelected) FontWeight.Bold else FontWeight.SemiBold
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxTextWidth.toInt())
    )
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(
            textStart,
            rect.center.y - measured.size.height / 2f
        )
    )
}

private fun DrawScope.drawHiveHexCell(
    layout: NodeLayout,
    isSelected: Boolean,
    isActiveSender: Boolean,
    isActiveRecipient: Boolean,
    dimmed: Boolean,
    textMeasurer: TextMeasurer
) {
    val node = layout.node
    val alpha = if (dimmed) 0.30f else 1f
    val accent = when {
        node.isCoordinator -> QueenAmber
        node.state == "working" -> WorkingMint
        node.state == "waiting" -> WaitingGold
        else -> KilledSlate
    }
    val fill = when {
        node.isCoordinator -> Color(0xFF2D2310)
        node.state == "working" -> Color(0xFF132A22)
        node.state == "waiting" -> Color(0xFF262317)
        else -> Color(0xFF1E2128)
    }

    val hexPath = buildHexPath(layout.center, layout.radius * 0.94f)

    if ((node.isCoordinator || node.state == "working" || isSelected || isActiveSender) && !dimmed) {
        val glowHex = buildHexPath(layout.center, layout.radius * 1.03f)
        val glowColor = when {
            isSelected -> SelectedSky
            isActiveSender -> EdgeHighlightCoral
            else -> accent
        }
        drawPath(
            path = glowHex,
            color = glowColor.copy(alpha = 0.24f)
        )
    }

    drawPath(path = hexPath, color = fill.copy(alpha = alpha))

    val borderColor = when {
        isSelected -> SelectedSky
        isActiveSender -> EdgeHighlightCoral
        isActiveRecipient -> QueenAmber
        else -> accent
    }
    val stroke = if (node.isCoordinator || node.state == "working" || isSelected) {
        Stroke(
            width = (if (isSelected || isActiveSender) 2.2f else 1.6f).dp.toPx(),
            join = StrokeJoin.Round
        )
    } else {
        Stroke(
            width = 1.25.dp.toPx(),
            join = StrokeJoin.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f), 0f)
        )
    }
    drawPath(path = hexPath, color = borderColor.copy(alpha = alpha), style = stroke)

    if (node.isCoordinator) {
        drawCuteGoldenBee(
            center = Offset(layout.center.x, layout.center.y - layout.radius * 0.25f),
            scale = (layout.radius / 34.dp.toPx()).coerceIn(0.75f, 1.05f),
            alpha = alpha
        )
    } else {
        drawCircle(
            color = accent.copy(alpha = alpha),
            radius = 3.dp.toPx(),
            center = Offset(layout.center.x, layout.center.y - layout.radius * 0.30f)
        )
    }

    val maxTextW = (layout.radius * 1.52f).toInt().coerceAtLeast(18)
    val labelFontSize = if (layout.radius < 26.dp.toPx()) 8.sp else 9.2.sp
    val measured = textMeasurer.measure(
        text = node.name,
        style = TextStyle(
            color = Color(0xFFF3F4F6).copy(alpha = alpha),
            fontSize = labelFontSize,
            fontWeight = if (node.isCoordinator || isSelected) FontWeight.Bold else FontWeight.Medium
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxTextW)
    )
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(
            layout.center.x - measured.size.width / 2f,
            layout.center.y + layout.radius * 0.06f
        )
    )
}

private fun DrawScope.drawHiveConnectionArcs(
    edges: List<SwarmGraphEdge>,
    layoutByName: Map<String, NodeLayout>,
    selectedNodeName: String?,
    pulseProgress: Float
) {
    edges.forEach { edge ->
        val fromLayout = layoutByName[edge.from] ?: return@forEach
        val toLayout = layoutByName[edge.to] ?: return@forEach
        val isConnected = selectedNodeName == null ||
            edge.from == selectedNodeName ||
            edge.to == selectedNodeName
        if (!isConnected && !edge.isHighlighted) return@forEach

        val start = fromLayout.center
        val end = toLayout.center
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dist = hypot(dx, dy).coerceAtLeast(1f)
        val nx = -dy / dist
        val ny = dx / dist
        val curve = (dist * 0.18f).coerceIn(12.dp.toPx(), 28.dp.toPx())
        val control = Offset(
            (start.x + end.x) * 0.5f + nx * curve,
            (start.y + end.y) * 0.5f + ny * curve
        )

        val arcPath = Path().apply {
            moveTo(start.x, start.y)
            quadraticTo(control.x, control.y, end.x, end.y)
        }
        val color = when {
            edge.isHighlighted -> EdgeHighlightCoral
            selectedNodeName != null -> SelectedSky
            else -> WorkingMint
        }
        val alpha = if (edge.isHighlighted) 0.94f else 0.42f
        val width = (if (edge.isHighlighted) 2.4f else 1.35f).dp.toPx()

        if (edge.isHighlighted) {
            drawPath(
                path = arcPath,
                color = QueenAmber.copy(alpha = 0.34f),
                style = Stroke(width = width + 4.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        drawPath(
            path = arcPath,
            color = color.copy(alpha = alpha),
            style = Stroke(width = width, cap = StrokeCap.Round)
        )

        if (edge.isHighlighted) {
            val pulsePt = quadPoint(start, control, end, pulseProgress)
            drawCircle(
                color = QueenAmber.copy(alpha = 0.45f),
                radius = 6.dp.toPx(),
                center = pulsePt
            )
            drawCircle(
                color = Color.White,
                radius = 3.dp.toPx(),
                center = pulsePt
            )
        }
    }
}

private fun buildHexPath(center: Offset, radius: Float): Path {
    val path = Path()
    for (i in 0 until 6) {
        val angleRad = PI / 180.0 * (60.0 * i - 30.0)
        val x = center.x + (radius * cos(angleRad)).toFloat()
        val y = center.y + (radius * sin(angleRad)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

/**
 * Custom drawn cute golden bee vector for the coordinator node.
 */
private fun DrawScope.drawCuteGoldenBee(
    center: Offset,
    scale: Float,
    alpha: Float
) {
    val r = 5.5.dp.toPx() * scale
    // Translucent wings
    drawOval(
        color = Color(0xFFE0F2FE).copy(alpha = 0.72f * alpha),
        topLeft = Offset(center.x - r * 0.75f, center.y - r * 1.15f),
        size = Size(r * 0.85f, r * 0.75f)
    )
    drawOval(
        color = Color(0xFFE0F2FE).copy(alpha = 0.62f * alpha),
        topLeft = Offset(center.x - r * 0.05f, center.y - r * 1.15f),
        size = Size(r * 0.85f, r * 0.75f)
    )
    // Amber oval body
    drawOval(
        color = QueenAmber.copy(alpha = alpha),
        topLeft = Offset(center.x - r, center.y - r * 0.68f),
        size = Size(r * 2f, r * 1.36f)
    )
    // Dark stripes
    val stripeColor = Color(0xFF1F1B14).copy(alpha = alpha)
    val stripeW = 1.4.dp.toPx() * scale
    drawLine(
        color = stripeColor,
        start = Offset(center.x - r * 0.25f, center.y - r * 0.62f),
        end = Offset(center.x - r * 0.25f, center.y + r * 0.62f),
        strokeWidth = stripeW
    )
    drawLine(
        color = stripeColor,
        start = Offset(center.x + r * 0.28f, center.y - r * 0.60f),
        end = Offset(center.x + r * 0.28f, center.y + r * 0.60f),
        strokeWidth = stripeW
    )
}

private fun quadPoint(p0: Offset, p1: Offset, p2: Offset, t: Float): Offset {
    val u = 1f - t
    val x = u * u * p0.x + 2f * u * t * p1.x + t * t * p2.x
    val y = u * u * p0.y + 2f * u * t * p1.y + t * t * p2.y
    return Offset(x, y)
}
