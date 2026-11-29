package com.antigravity.remote.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.antigravity.remote.data.model.ChatMessageDto
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.SessionUsageDto
import com.antigravity.remote.data.model.ToolCallDto
import com.antigravity.remote.data.network.AuthenticatedImageLoader
import com.antigravity.remote.ui.theme.CodeTextStyle
import com.antigravity.remote.ui.theme.LocalPlayfulPalette

/**
 * Friendly pill badge distinguishing synced desktop history vs interactive remote session.
 */
@Composable
fun SessionSourceBadge(
    isReadOnly: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val bg = if (isReadOnly) palette.skyTint else palette.mintTint
    val fg = if (isReadOnly) palette.sky else palette.mint
    val icon = if (isReadOnly) Icons.Rounded.Computer else Icons.Rounded.Smartphone
    val label = if (isReadOnly) "桌面同步" else "实时遥控"

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(12.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private val redundantImagePlaceholderRegex = Regex("""^\[上传了\s*\d+\s*张图片\]$""")

/**
 * Editorial chat bubble for user and assistant turns with solid immediate rendering,
 * defensive XML tag stripping, real inline Markdown rendering, uploaded image thumbnails,
 * and a unified thinking/tool timeline.
 */
@Composable
fun MessageBubbleItem(
    message: ChatMessageDto,
    onOpenSwarmUi: ((String?) -> Unit)? = null,
    onLinkClick: ((String) -> Unit)? = null,
    imageBaseUrl: String = "",
    imageToken: String = "",
    onImageClick: ((MessageAttachmentDto) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val isUser = message.role == "user"
    val cleanedContent = remember(message.content, isUser) {
        MessageSanitizer.cleanMessageText(message.content, isAssistant = !isUser)
    }
    val cleanedThinking = remember(message.thinking) {
        message.thinking?.let { MessageSanitizer.cleanMessageText(it, isAssistant = true) }.orEmpty()
    }
    val hasAttachments = message.attachments.isNotEmpty()
    val displayText = remember(cleanedContent, hasAttachments) {
        if (hasAttachments && redundantImagePlaceholderRegex.matches(cleanedContent.trim())) {
            ""
        } else {
            cleanedContent
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isUser) {
            val bubbleShape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 6.dp
            )
            Surface(
                color = palette.userBubbleBg,
                shape = bubbleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(0.86f)
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (hasAttachments && displayText.isBlank()) 10.dp else 14.dp,
                        vertical = if (hasAttachments && displayText.isBlank()) 10.dp else 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (hasAttachments) {
                        MessageAttachmentGrid(
                            attachments = message.attachments,
                            baseUrl = imageBaseUrl,
                            token = imageToken,
                            onImageClick = onImageClick
                        )
                    }
                    if (displayText.isNotBlank() || !hasAttachments) {
                        Text(
                            text = displayText.ifBlank { "（空消息）" },
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.userBubbleText
                        )
                    }
                }
            }
        } else {
            val cardShape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp
            )
            Surface(
                color = palette.assistantBubbleBg,
                shape = cardShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = if (palette.isDark) 0.dp else 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    // Compact friendly AI header
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(palette.coralTint)
                                .border(1.dp, palette.coral.copy(alpha = 0.35f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = palette.coral,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = "Antigravity",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (message.status == "streaming") {
                            BouncingStreamingDots()
                        }
                    }

                    // Unified single collapsible card for thinking + all tool calls (fixes double-icon & clutter)
                    if (cleanedThinking.isNotBlank() || message.toolCalls.isNotEmpty()) {
                        TurnActivityAccordion(
                            messageId = message.id,
                            thinking = cleanedThinking,
                            toolCalls = message.toolCalls,
                            isMessageStreaming = message.status == "streaming"
                        )
                    }

                    if (hasAttachments) {
                        MessageAttachmentGrid(
                            attachments = message.attachments,
                            baseUrl = imageBaseUrl,
                            token = imageToken,
                            onImageClick = onImageClick
                        )
                    }

                    // Real Markdown reply or cute bouncing streaming placeholder
                    if (displayText.isNotBlank()) {
                        MarkdownMessageText(
                            text = displayText,
                            onOpenSwarmUi = onOpenSwarmUi,
                            onLinkClick = onLinkClick
                        )
                    } else if (message.status == "streaming") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            BouncingStreamingDots()
                            Text(
                                text = "思考中...",
                                style = MaterialTheme.typography.bodyMedium,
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
private fun MessageAttachmentGrid(
    attachments: List<MessageAttachmentDto>,
    baseUrl: String,
    token: String,
    onImageClick: ((MessageAttachmentDto) -> Unit)?
) {
    val images = remember(attachments) { attachments.filter { it.resolvedKind == "image" } }
    val nonImages = remember(attachments) { attachments.filter { it.resolvedKind != "image" } }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (images.size == 1) {
            val item = images.first()
            AuthenticatedImageThumbnail(
                attachment = item,
                baseUrl = baseUrl,
                token = token,
                onClick = { onImageClick?.invoke(item) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 240.dp)
            )
        } else if (images.size > 1) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                images.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowItems.forEach { item ->
                            AuthenticatedImageThumbnail(
                                attachment = item,
                                baseUrl = baseUrl,
                                token = token,
                                onClick = { onImageClick?.invoke(item) },
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (nonImages.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                nonImages.forEach { item ->
                    AttachmentFileCard(attachment = item)
                }
            }
        }
    }
}

@Composable
private fun AttachmentFileCard(
    attachment: MessageAttachmentDto,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val isVideo = attachment.resolvedKind == "video"
    val icon = if (isVideo) Icons.Rounded.Videocam else Icons.Rounded.InsertDriveFile
    val iconBg = if (isVideo) palette.lavenderTint else palette.skyTint
    val iconTint = if (isVideo) palette.lavender else palette.sky
    val typeBadge = remember(attachment.name, attachment.mimeType, attachment.kind) {
        resolveAttachmentTypeBadge(attachment)
    }
    val sizeText = remember(attachment.size) {
        formatAttachmentFileSize(attachment.size)
    }
    val displayName = attachment.name.ifBlank { if (isVideo) "视频附件" else "文件附件" }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBg)
                    .border(0.8.dp, iconTint.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = typeBadge,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = iconTint,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(iconBg)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                    if (sizeText.isNotBlank()) {
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

internal fun formatAttachmentFileSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    if (kb < 1.0) return "$bytes B"
    val mb = kb / 1024.0
    if (mb < 1.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}

internal fun resolveAttachmentTypeBadge(attachment: MessageAttachmentDto): String {
    if (attachment.resolvedKind == "video") return "视频"
    val ext = attachment.name.substringAfterLast('.', "").trim().uppercase()
    if (ext.isNotEmpty() && ext.length <= 5 && ext.all { it.isLetterOrDigit() }) {
        return ext
    }
    val sub = attachment.mimeType.substringAfter('/', "").substringBefore(';').trim().uppercase()
    if (sub.isNotEmpty() && sub.length <= 6 && sub != "OCTET-STREAM") {
        return sub
    }
    return "文件"
}

@Composable
private fun AuthenticatedImageThumbnail(
    attachment: MessageAttachmentDto,
    baseUrl: String,
    token: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageLoader: AuthenticatedImageLoader = AuthenticatedImageLoader.Default
) {
    val resolvedUrl = remember(baseUrl, attachment.url) {
        imageLoader.resolveUrl(baseUrl, attachment.url)
    }
    var reloadKey by remember(resolvedUrl) { mutableIntStateOf(0) }
    var bitmap by remember(resolvedUrl) { mutableStateOf<Bitmap?>(imageLoader.getCached(resolvedUrl)) }
    var isLoading by remember(resolvedUrl) { mutableStateOf(bitmap == null) }
    var loadError by remember(resolvedUrl) { mutableStateOf<String?>(null) }

    LaunchedEffect(resolvedUrl, token, reloadKey) {
        if (resolvedUrl.isBlank()) {
            isLoading = false
            loadError = "无效图片地址"
            return@LaunchedEffect
        }
        val cached = imageLoader.getCached(resolvedUrl)
        if (cached != null) {
            bitmap = cached
            isLoading = false
            loadError = null
            return@LaunchedEffect
        }
        isLoading = true
        loadError = null
        imageLoader.loadBitmap(baseUrl, token, attachment.url)
            .onSuccess { loaded ->
                bitmap = loaded
                isLoading = false
            }
            .onFailure { err ->
                loadError = err.message ?: "图片加载失败"
                isLoading = false
            }
    }

    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable {
                if (bitmap != null) {
                    onClick()
                } else if (!isLoading) {
                    reloadKey++
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val loadedBitmap = bitmap
        when {
            loadedBitmap != null -> {
                Image(
                    bitmap = loadedBitmap.asImageBitmap(),
                    contentDescription = attachment.name.ifBlank { "上传的图片" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = LocalPlayfulPalette.current.coral
                    )
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "图片加载失败 · 点击重试",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Full-screen dark lightbox dialog with pinch-to-zoom (1f..4f), drag-to-pan, double-tap zoom,
 * and a crisp top-right close button.
 */
@Composable
fun ImageLightboxDialog(
    attachment: MessageAttachmentDto,
    baseUrl: String,
    token: String,
    onDismiss: () -> Unit,
    imageLoader: AuthenticatedImageLoader = AuthenticatedImageLoader.Default
) {
    val resolvedUrl = remember(baseUrl, attachment.url) {
        imageLoader.resolveUrl(baseUrl, attachment.url)
    }
    var bitmap by remember(resolvedUrl) { mutableStateOf<Bitmap?>(imageLoader.getCached(resolvedUrl)) }
    var isLoading by remember(resolvedUrl) { mutableStateOf(bitmap == null) }
    var hasError by remember(resolvedUrl) { mutableStateOf(false) }

    var scale by remember(resolvedUrl) { mutableFloatStateOf(1f) }
    var offset by remember(resolvedUrl) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(resolvedUrl, token) {
        if (bitmap != null) return@LaunchedEffect
        isLoading = true
        hasError = false
        imageLoader.loadBitmap(baseUrl, token, attachment.url)
            .onSuccess {
                bitmap = it
                isLoading = false
            }
            .onFailure {
                hasError = true
                isLoading = false
            }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
            dismissOnBackPress = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .onSizeChanged { containerSize = it }
                .pointerInput(resolvedUrl) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                }
                .pointerInput(resolvedUrl) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        if (nextScale <= 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val maxX = ((containerSize.width * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                            val maxY = ((containerSize.height * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                            val nextOffset = Offset(
                                x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                y = (offset.y + pan.y).coerceIn(-maxY, maxY)
                            )
                            scale = nextScale
                            offset = nextOffset
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val loaded = bitmap
            when {
                loaded != null -> {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = attachment.name.ifBlank { "全屏图片预览" },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            }
                    )
                }
                isLoading -> {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp
                    )
                }
                hasError -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BrokenImage,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "无法加载原图",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
            }

            // Top-right close button
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭图片预览",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            // Subtle bottom hint bar
            if (attachment.name.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = attachment.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Subtle 1-line strip shown above the interactive composer when viewing a Desktop-synced session.
 */
@Composable
fun DesktopTakeoverHintStrip(
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.skyTint.copy(alpha = 0.65f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Computer,
            contentDescription = null,
            tint = palette.sky,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = "桌面同步 · 发送消息将自动带上下文接管续聊",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Collapses a turn's thinking + tool calls into ONE clean, scannable interactive pill/card
 * with a SINGLE crisp icon, rotating chevron, and spring-animated timeline.
 */
@Composable
fun TurnActivityAccordion(
    messageId: String,
    thinking: String,
    toolCalls: List<ToolCallDto>,
    isMessageStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    var expanded by remember(messageId) { mutableStateOf(false) }

    val activeRunningTool = toolCalls.lastOrNull {
        it.status.equals("running", ignoreCase = true) ||
            it.status.equals("in_progress", ignoreCase = true)
    }
    val hasError = toolCalls.any {
        it.status.equals("error", ignoreCase = true) ||
            it.status.equals("failed", ignoreCase = true)
    }
    val isRunning = activeRunningTool != null || (isMessageStreaming && toolCalls.isEmpty())

    val summaryTitle = when {
        activeRunningTool != null -> MessageSanitizer.humanizeToolName(activeRunningTool.name).activeVerb
        isRunning -> "正在思考中..."
        thinking.isNotBlank() && toolCalls.isNotEmpty() -> "思考与执行 · 已完成 ${toolCalls.size} 步"
        toolCalls.isNotEmpty() -> "执行步骤 · 已完成 ${toolCalls.size} 步"
        else -> "思考过程 · 点击查看"
    }

    val containerBg = when {
        hasError -> palette.roseTint
        isRunning -> palette.coralTint
        else -> MaterialTheme.colorScheme.surfaceContainer
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "activityChevron"
    )

    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerBg)
            .border(BorderStroke(0.9.dp, MaterialTheme.colorScheme.outlineVariant), shape)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
    ) {
        // Header pill row — strictly ONE leading status icon + title + rotating chevron
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                when {
                    isRunning -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = palette.coral
                        )
                    }
                    hasError -> {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = palette.rose,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    toolCalls.isEmpty() -> {
                        Icon(
                            imageVector = Icons.Rounded.Psychology,
                            contentDescription = null,
                            tint = palette.lavender,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = palette.mint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = summaryTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(chevronRotation)
            )
        }

        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (thinking.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "思路笔记",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = palette.lavender
                        )
                        Text(
                            text = thinking,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                toolCalls.forEachIndexed { idx, tool ->
                    TimelineToolStepRow(
                        stepNumber = idx + 1,
                        tool = tool
                    )
                }
            }
        }
    }
}

@Composable
private fun TimelineToolStepRow(
    stepNumber: Int,
    tool: ToolCallDto
) {
    val palette = LocalPlayfulPalette.current
    val info = remember(tool.name) { MessageSanitizer.humanizeToolName(tool.name) }
    val targetHint = remember(tool.args) { MessageSanitizer.extractToolTargetHint(tool.args) }
    val detailText = remember(tool.output, tool.error) {
        buildString {
            if (!tool.output.isNullOrBlank()) append(tool.output.trim())
            if (!tool.error.isNullOrBlank()) {
                if (isNotEmpty()) append('\n')
                append("错误：").append(tool.error.trim())
            }
        }
    }
    var showDetail by remember(tool.id) { mutableStateOf(false) }

    val badgeBg = when (info.category) {
        ToolCategory.READ -> palette.skyTint
        ToolCategory.EDIT -> palette.coralTint
        ToolCategory.TERMINAL -> palette.butterTint
        ToolCategory.WEB -> palette.lavenderTint
        ToolCategory.SEARCH -> palette.mintTint
        ToolCategory.PROGRESS -> palette.butterTint
        ToolCategory.AGENT -> palette.lavenderTint
        ToolCategory.OTHER -> MaterialTheme.colorScheme.surfaceVariant
    }
    val statusRunning = tool.status.equals("running", ignoreCase = true) ||
        tool.status.equals("in_progress", ignoreCase = true)
    val statusError = tool.status.equals("error", ignoreCase = true) ||
        tool.status.equals("failed", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(enabled = detailText.isNotBlank()) { showDetail = !showDetail }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Step badge
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepNumber.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // Humanized Chinese tool label pill
            Text(
                text = info.label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(badgeBg)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )

            // Target hint (file name or command)
            if (!targetHint.isNullOrBlank()) {
                Text(
                    text = targetHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            // Concise status label
            val statusColor = when {
                statusError -> palette.rose
                statusRunning -> palette.coral
                else -> palette.mint
            }
            val statusText = when {
                statusError -> "失败"
                statusRunning -> "进行中"
                else -> "完成"
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = statusColor
            )
        }

        AnimatedVisibility(visible = showDetail && detailText.isNotBlank()) {
            Text(
                text = detailText.take(600),
                style = CodeTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

/**
 * Friendly warm pill bar shown at the bottom of a read-only synced desktop session,
 * with an instant one-tap button to create an interactive remote session.
 */
@Composable
fun ReadOnlyDesktopBanner(
    onCreateNewSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    Surface(
        color = palette.butterTint,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.5.dp, palette.inkBorder),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "桌面同步记录 · 仅浏览",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            PlayfulPillButton(
                onClick = onCreateNewSession,
                shadowOffset = 2.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "新建对话",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

/**
 * Compact, subtle at-a-glance session token & cache hit rate strip tucked beneath the Chat top bar.
 */
@Composable
fun SessionUsageStrip(
    usage: SessionUsageDto,
    modifier: Modifier = Modifier
) {
    if (usage.totalTokens <= 0L) return
    val palette = LocalPlayfulPalette.current
    val hitColor = when {
        usage.cacheHitRate >= 0.70 -> palette.mint
        usage.cacheHitRate >= 0.40 -> palette.butter
        else -> palette.coral
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(hitColor)
            )
            Text(
                text = "缓存 ${TokenFormatter.formatPercent(usage.cacheHitRate, 0)} · ${TokenFormatter.formatTokens(usage.totalTokens)} tokens",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = "输入 ${TokenFormatter.formatTokens(usage.inputTokens)} / 输出 ${TokenFormatter.formatTokens(usage.outputTokens)}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
