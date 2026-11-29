package com.antigravity.remote.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.antigravity.remote.data.network.OkHttpBridgeApiClient
import com.antigravity.remote.data.network.ReadableDocumentDto
import com.antigravity.remote.ui.theme.CodeTextStyle
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class DocumentTocItem(
    val blockIndex: Int,
    val level: Int,
    val title: String
)

/**
 * Full-screen portable mobile document reader for Antigravity Artifacts, Markdown reports,
 * source code files, and downloadable PDF / Word / Office documents.
 */
@Composable
fun DocumentReaderSheet(
    initialTarget: String,
    baseUrl: String,
    token: String,
    onDismiss: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val apiClient = remember { OkHttpBridgeApiClient() }

    val historyStack = remember { mutableStateListOf(initialTarget) }
    val currentTarget = historyStack.lastOrNull() ?: initialTarget

    var isLoading by remember { mutableStateOf(true) }
    var document by remember { mutableStateOf<ReadableDocumentDto?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showToc by remember { mutableStateOf(false) }
    var fontScale by remember { mutableFloatStateOf(1.0f) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    LaunchedEffect(currentTarget, baseUrl, token) {
        isLoading = true
        errorMessage = null
        document = null
        showToc = false
        apiClient.readDocument(baseUrl, token, currentTarget)
            .onSuccess { resp ->
                document = resp.document
                isLoading = false
            }
            .onFailure { err ->
                errorMessage = err.message ?: "无法读取该文档"
                isLoading = false
            }
    }

    val openNestedLink: (String) -> Unit = { url ->
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        } else if (url.startsWith("file://", ignoreCase = true)) {
            historyStack.add(url)
        }
    }

    val blocks = remember(document?.content, document?.kind) {
        if (document?.kind == "markdown" && !document?.content.isNullOrBlank()) {
            parseMarkdownBlocks(document?.content.orEmpty(), isAssistant = false)
        } else {
            emptyList()
        }
    }
    val tocItems = remember(blocks) {
        blocks.mapIndexedNotNull { idx, block ->
            if (block is MarkdownBlock.Heading) {
                DocumentTocItem(blockIndex = idx, level = block.level, title = block.text)
            } else null
        }
    }
    val listState = rememberLazyListState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Clean Reader Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (historyStack.size > 1) {
                                historyStack.removeAt(historyStack.lastIndex)
                            } else {
                                onDismiss()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (historyStack.size > 1) Icons.Rounded.ArrowBack else Icons.Rounded.Close,
                            contentDescription = "关闭阅读器"
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = document?.name?.ifBlank { currentTarget.substringAfterLast('/') } ?: "文档阅读",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = buildString {
                            document?.let { doc ->
                                append(
                                    when (doc.kind) {
                                        "markdown" -> "Markdown 文档"
                                        "code" -> doc.language?.uppercase() ?: "代码文件"
                                        "binary" -> "外部文档"
                                        else -> "纯文本"
                                    }
                                )
                                append(" · ")
                                append(formatFileSize(doc.size))
                                if (!doc.lineAnchor.isNullOrBlank()) {
                                    append(" · ${doc.lineAnchor}")
                                }
                            }
                        }
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (tocItems.isNotEmpty()) {
                        IconButton(onClick = { showToc = !showToc }) {
                            Icon(
                                imageVector = Icons.Rounded.FormatListBulleted,
                                contentDescription = "目录大纲",
                                tint = if (showToc) palette.coral else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    if (document?.content != null) {
                        IconButton(
                            onClick = { fontScale = (fontScale - 0.1f).coerceAtLeast(0.85f) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.TextDecrease, contentDescription = "缩小字号", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { fontScale = (fontScale + 0.1f).coerceAtMost(1.4f) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.TextIncrease, contentDescription = "放大字号", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                document?.content?.let {
                                    clipboard.setText(AnnotatedString(it))
                                    copied = true
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = "复制全文",
                                tint = if (copied) palette.mint else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                // Collapsible Table of Contents (目录大纲)
                AnimatedVisibility(visible = showToc && tocItems.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "目录大纲 (${tocItems.size})",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = palette.coral
                            )
                            tocItems.take(24).forEach { item ->
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = if (item.level == 1) FontWeight.Bold else FontWeight.Normal
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showToc = false
                                            scope.launch { listState.animateScrollToItem(item.blockIndex) }
                                        }
                                        .padding(
                                            start = ((item.level - 1) * 12 + 6).dp,
                                            end = 6.dp,
                                            top = 5.dp,
                                            bottom = 5.dp
                                        )
                                )
                            }
                        }
                    }
                }

                // Body Content
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        isLoading -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = palette.coral)
                                Text("正在从电脑加载文档…", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        errorMessage != null -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = errorMessage!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        document != null -> {
                            val doc = document!!
                            when (doc.kind) {
                                "markdown" -> {
                                    SelectionContainer {
                                        LazyColumn(
                                            state = listState,
                                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            itemsIndexed(blocks, key = { idx, _ -> "doc_blk_$idx" }) { _, block ->
                                                ReaderMarkdownBlockItem(
                                                    block = block,
                                                    fontScale = fontScale,
                                                    onLinkClick = openNestedLink
                                                )
                                            }
                                            if (doc.truncated) {
                                                item(key = "truncated_notice") {
                                                    Text(
                                                        text = "（文档超过 1 MB，已截断展示前段内容）",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                "code", "text" -> {
                                    SelectionContainer {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState())
                                                .horizontalScroll(rememberScrollState())
                                                .padding(16.dp)
                                        ) {
                                            Text(
                                                text = doc.content.orEmpty(),
                                                style = CodeTextStyle.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = (13.5f * fontScale).sp,
                                                    lineHeight = (20f * fontScale).sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    // Binary document (PDF / Word / Excel / PPT / Image)
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(palette.skyTint)
                                                .border(1.5.dp, palette.inkBorder, RoundedCornerShape(18.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Description,
                                                contentDescription = null,
                                                tint = palette.sky,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                        Text(
                                            text = doc.name,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                        Text(
                                            text = "${doc.mimeType} · ${formatFileSize(doc.size)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        PlayfulPillButton(
                                            onClick = {
                                                val cleanBase = baseUrl.trimEnd('/')
                                                val sep = if (doc.downloadUrl.contains('?')) "&" else "?"
                                                val fullUrl = "$cleanBase${doc.downloadUrl}${sep}token=${Uri.encode(token)}"
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)))
                                                }
                                            },
                                            containerColor = palette.coral,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("下载并用系统文档应用打开", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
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
private fun ReaderMarkdownBlockItem(
    block: MarkdownBlock,
    fontScale: Float,
    onLinkClick: (String) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val bodySp = (16f * fontScale).sp
    val lineSp = (25f * fontScale).sp
    when (block) {
        is MarkdownBlock.Heading -> {
            val sizeSp = when (block.level) {
                1 -> (22f * fontScale).sp
                2 -> (19f * fontScale).sp
                else -> (17f * fontScale).sp
            }
            Text(
                text = block.text,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = sizeSp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = (sizeSp.value + 8f).sp
                ),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        is MarkdownBlock.Divider -> {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }
        is MarkdownBlock.CodeBlock -> {
            Surface(
                color = palette.codeBlockBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    if (block.language.isNotBlank()) {
                        Text(
                            text = block.language.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                    Text(
                        text = block.code,
                        style = CodeTextStyle.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = (13f * fontScale).sp
                        ),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    )
                }
            }
        }
        else -> {
            val raw = when (block) {
                is MarkdownBlock.BulletItem -> "• ${block.text}"
                is MarkdownBlock.NumberedItem -> "${block.number} ${block.text}"
                is MarkdownBlock.BlockQuote -> "> ${block.text}"
                is MarkdownBlock.Paragraph -> block.text
                else -> ""
            }
            if (raw.isNotBlank()) {
                MarkdownMessageText(
                    text = raw,
                    isAssistant = false,
                    onLinkClick = onLinkClick,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    return String.format("%.2f MB", kb / 1024.0)
}
