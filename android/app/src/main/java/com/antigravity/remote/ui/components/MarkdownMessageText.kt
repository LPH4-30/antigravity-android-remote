package com.antigravity.remote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.remote.ui.theme.CodeTextStyle
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import kotlinx.coroutines.delay

internal data class SwarmLinkTarget(
    val label: String,
    val url: String,
    val swarmId: String?
)

internal sealed class MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock()
    data class BulletItem(val text: String) : MarkdownBlock()
    data class NumberedItem(val number: String, val text: String) : MarkdownBlock()
    data class BlockQuote(val text: String) : MarkdownBlock()
    data object Divider : MarkdownBlock()
    data class Paragraph(val text: String) : MarkdownBlock()
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock()
    data class SwarmActionCard(
        val label: String,
        val url: String,
        val swarmId: String?
    ) : MarkdownBlock()
}

internal sealed class InlineToken {
    data class Plain(val text: String) : InlineToken()
    data class Bold(val text: String) : InlineToken()
    data class Italic(val text: String) : InlineToken()
    data class Code(val text: String) : InlineToken()
    data class Link(val label: String, val url: String) : InlineToken()
    data class Strike(val text: String) : InlineToken()
}

private val headingRegex = Regex("""^(#{1,3})\s+(.+)$""")
private val bulletRegex = Regex("""^\s*[-*•]\s+(.+)$""")
private val numberedRegex = Regex("""^\s*(\d+\.)\s+(.+)$""")
private val dividerRegex = Regex("""^\s*([-*_])\1{2,}\s*$""")
private val swarmLinkRegex = Regex("""\[([^\]\n]+?)\]\((sidecar://swarm(?:/[^)\s]*)?)\)""", RegexOption.IGNORE_CASE)
private val swarmIdSegmentRegex = Regex("""^[A-Za-z0-9_-]{8,}$""")
private val genericSwarmSegments = setOf(
    "panel",
    "ui",
    "open",
    "default",
    "board",
    "view",
    "index",
    "swarm_board",
    "swarm-board",
    "swarm_ui",
    "swarm-ui",
    "swarm"
)

internal fun extractSwarmLinks(text: String): List<SwarmLinkTarget> {
    if (text.isBlank()) return emptyList()
    return swarmLinkRegex.findAll(text).map { match ->
        val label = match.groupValues[1].trim()
        val url = match.groupValues[2].trim()
        SwarmLinkTarget(
            label = label,
            url = url,
            swarmId = parseSwarmIdFromSidecarUrl(url)
        )
    }.toList()
}

internal fun parseSwarmIdFromSidecarUrl(url: String): String? {
    val normalized = url.trim().substringBefore('?').substringBefore('#')
    val afterScheme = normalized.replaceFirst(Regex("""^sidecar://swarm/?""", RegexOption.IGNORE_CASE), "")
    if (afterScheme.isBlank()) return null
    val firstSegment = afterScheme.substringBefore('/').trim()
    if (firstSegment.isBlank() || firstSegment.lowercase() in genericSwarmSegments) return null
    return firstSegment.takeIf { swarmIdSegmentRegex.matches(it) }
}

private fun stripStandaloneSwarmDecoration(text: String): String =
    text.replace(swarmLinkRegex, "")
        .replace(Regex("""[\s\-—:：·•*()（）\[\]【】.,。!！]+"""), "")
        .trim()

internal fun parseMarkdownBlocks(raw: String, isAssistant: Boolean = false): List<MarkdownBlock> {
    val cleaned = MessageSanitizer.cleanMessageText(raw, isAssistant = isAssistant)
    if (cleaned.isEmpty()) return emptyList()
    val blocks = mutableListOf<MarkdownBlock>()
    val lines = cleaned.lines()
    val paragraphBuffer = StringBuilder()
    var inCode = false
    var codeLang = ""
    val codeBuffer = StringBuilder()

    fun emitTextWithSwarmCards(
        text: String,
        createTextBlock: (String) -> MarkdownBlock
    ) {
        val swarmLinks = extractSwarmLinks(text)
        if (swarmLinks.isEmpty()) {
            blocks.add(createTextBlock(text))
            return
        }
        val remainingText = stripStandaloneSwarmDecoration(text)
        if (remainingText.isNotEmpty()) {
            val cleanedText = swarmLinkRegex.replace(text) { "多代理协作看板" }.trim()
            if (cleanedText.isNotEmpty()) {
                blocks.add(createTextBlock(cleanedText))
            }
        }
        swarmLinks.forEach { link ->
            blocks.add(MarkdownBlock.SwarmActionCard(link.label, link.url, link.swarmId))
        }
    }

    fun flushParagraph() {
        if (paragraphBuffer.isNotEmpty()) {
            val content = paragraphBuffer.toString().trim()
            if (content.isNotEmpty()) {
                emitTextWithSwarmCards(content) { MarkdownBlock.Paragraph(it) }
            }
            paragraphBuffer.clear()
        }
    }

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushParagraph()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuffer.clear()
            } else {
                blocks.add(MarkdownBlock.CodeBlock(codeLang, codeBuffer.toString().trimEnd()))
                inCode = false
                codeLang = ""
                codeBuffer.clear()
            }
            continue
        }

        if (inCode) {
            if (codeBuffer.isNotEmpty()) codeBuffer.append('\n')
            codeBuffer.append(line)
            continue
        }

        if (trimmed.isEmpty()) {
            flushParagraph()
            continue
        }

        val headingMatch = headingRegex.matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            blocks.add(MarkdownBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
            continue
        }

        if (dividerRegex.matches(trimmed)) {
            flushParagraph()
            blocks.add(MarkdownBlock.Divider)
            continue
        }

        if (trimmed.startsWith(">")) {
            flushParagraph()
            val quoteText = trimmed.removePrefix(">").trim()
            if (quoteText.isNotEmpty()) {
                emitTextWithSwarmCards(quoteText) { MarkdownBlock.BlockQuote(it) }
            }
            continue
        }

        val bulletMatch = bulletRegex.matchEntire(line)
        if (bulletMatch != null) {
            flushParagraph()
            emitTextWithSwarmCards(bulletMatch.groupValues[1].trim()) { MarkdownBlock.BulletItem(it) }
            continue
        }

        val numMatch = numberedRegex.matchEntire(line)
        if (numMatch != null) {
            flushParagraph()
            val num = numMatch.groupValues[1]
            emitTextWithSwarmCards(numMatch.groupValues[2].trim()) { MarkdownBlock.NumberedItem(num, it) }
            continue
        }

        if (paragraphBuffer.isNotEmpty()) paragraphBuffer.append('\n')
        paragraphBuffer.append(line)
    }

    if (inCode && codeBuffer.isNotEmpty()) {
        blocks.add(MarkdownBlock.CodeBlock(codeLang, codeBuffer.toString()))
    } else {
        flushParagraph()
    }
    return blocks
}

private val inlineMarkdownRegex = Regex(
    """(`[^`\n]+`|\*\*[^*\n]+?\*\*|__[^_\n]+?__|~~[^~\n]+?~~|\[[^\]\n]+?\]\([^)\n]+?\)|https?://[^\s<>()\[\]"'，。！？；：、]+|(?<!\*)\*(?!\s)([^*\n]+?)(?<!\s)\*(?!\*))"""
)

internal fun parseInlineTokens(text: String): List<InlineToken> {
    if (text.isEmpty()) return emptyList()
    val tokens = mutableListOf<InlineToken>()
    var cursor = 0

    for (match in inlineMarkdownRegex.findAll(text)) {
        if (match.range.first > cursor) {
            tokens.add(InlineToken.Plain(text.substring(cursor, match.range.first)))
        }
        val tokenStr = match.value
        when {
            tokenStr.startsWith("`") && tokenStr.endsWith("`") && tokenStr.length >= 2 -> {
                tokens.add(InlineToken.Code(tokenStr.substring(1, tokenStr.length - 1)))
            }
            (tokenStr.startsWith("**") && tokenStr.endsWith("**") ||
                tokenStr.startsWith("__") && tokenStr.endsWith("__")) && tokenStr.length >= 4 -> {
                tokens.add(InlineToken.Bold(tokenStr.substring(2, tokenStr.length - 2)))
            }
            tokenStr.startsWith("~~") && tokenStr.endsWith("~~") && tokenStr.length >= 4 -> {
                tokens.add(InlineToken.Strike(tokenStr.substring(2, tokenStr.length - 2)))
            }
            tokenStr.startsWith("[") && tokenStr.contains("](") && tokenStr.endsWith(")") -> {
                val sep = tokenStr.indexOf("](")
                val label = tokenStr.substring(1, sep)
                val url = tokenStr.substring(sep + 2, tokenStr.length - 1)
                tokens.add(InlineToken.Link(label, url))
            }
            tokenStr.startsWith("http://", ignoreCase = true) ||
                tokenStr.startsWith("https://", ignoreCase = true) -> {
                val trimmedUrl = tokenStr.trimEnd('.', ',', ';', ':', '!', '?', ')')
                tokens.add(InlineToken.Link(trimmedUrl, trimmedUrl))
                if (trimmedUrl.length < tokenStr.length) {
                    tokens.add(InlineToken.Plain(tokenStr.substring(trimmedUrl.length)))
                }
            }
            tokenStr.startsWith("*") && tokenStr.endsWith("*") && tokenStr.length >= 2 -> {
                tokens.add(InlineToken.Italic(tokenStr.substring(1, tokenStr.length - 1)))
            }
            else -> tokens.add(InlineToken.Plain(tokenStr))
        }
        cursor = match.range.last + 1
    }

    if (cursor < text.length) {
        tokens.add(InlineToken.Plain(text.substring(cursor)))
    }
    return tokens
}

@Composable
private fun buildStyledInlineText(
    raw: String,
    inlineCodeBg: Color,
    inlineCodeFg: Color,
    linkColor: Color,
    fileLinkColor: Color = linkColor,
    onLinkClick: ((String) -> Unit)? = null
): AnnotatedString {
    val tokens = remember(raw) { parseInlineTokens(raw) }
    return remember(tokens, inlineCodeBg, inlineCodeFg, linkColor, fileLinkColor, onLinkClick) {
        buildAnnotatedString {
            for (token in tokens) {
                when (token) {
                    is InlineToken.Plain -> append(token.text)
                    is InlineToken.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(token.text)
                    }
                    is InlineToken.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(token.text)
                    }
                    is InlineToken.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(token.text)
                    }
                    is InlineToken.Code -> withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            background = inlineCodeBg,
                            color = inlineCodeFg,
                            fontWeight = FontWeight.Medium
                        )
                    ) {
                        append(" ${token.text} ")
                    }
                    is InlineToken.Link -> {
                        val isWebLink = token.url.startsWith("http://", ignoreCase = true) ||
                            token.url.startsWith("https://", ignoreCase = true)
                        val isFileLink = !isWebLink && token.url.isNotBlank()
                        val spanStyle = SpanStyle(
                            color = if (isFileLink) fileLinkColor else linkColor,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline
                        )
                        if (onLinkClick != null) {
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = token.url,
                                    styles = TextLinkStyles(style = spanStyle),
                                    linkInteractionListener = { onLinkClick(token.url) }
                                )
                            ) {
                                append(token.label)
                            }
                        } else {
                            withStyle(spanStyle) {
                                append(token.label)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MarkdownMessageText(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    isAssistant: Boolean = true,
    onOpenSwarmUi: ((String?) -> Unit)? = null,
    onLinkClick: ((String) -> Unit)? = null
) {
    val palette = LocalPlayfulPalette.current
    val blocks = remember(text, isAssistant) { parseMarkdownBlocks(text, isAssistant = isAssistant) }
    val clipboard = LocalClipboardManager.current

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (block in blocks) {
                when (block) {
                    is MarkdownBlock.SwarmActionCard -> {
                        PlayfulSwarmActionCard(
                            onClick = { onOpenSwarmUi?.invoke(block.swarmId) }
                        )
                    }

                    is MarkdownBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }
                        val annotated = buildStyledInlineText(
                            raw = block.text,
                            inlineCodeBg = palette.inlineCodeBg,
                            inlineCodeFg = palette.coral,
                            linkColor = palette.sky,
                            fileLinkColor = palette.coral,
                            onLinkClick = onLinkClick
                        )
                        Text(
                            text = annotated,
                            style = style.copy(fontWeight = FontWeight.Bold),
                            color = textColor,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    is MarkdownBlock.BulletItem -> {
                        val annotated = buildStyledInlineText(
                            raw = block.text,
                            inlineCodeBg = palette.inlineCodeBg,
                            inlineCodeFg = palette.coral,
                            linkColor = palette.sky,
                            fileLinkColor = palette.coral,
                            onLinkClick = onLinkClick
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                color = palette.coral,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge,
                                color = textColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MarkdownBlock.NumberedItem -> {
                        val annotated = buildStyledInlineText(
                            raw = block.text,
                            inlineCodeBg = palette.inlineCodeBg,
                            inlineCodeFg = palette.coral,
                            linkColor = palette.sky,
                            fileLinkColor = palette.coral,
                            onLinkClick = onLinkClick
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = block.number,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                color = palette.coral,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge,
                                color = textColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MarkdownBlock.BlockQuote -> {
                        val annotated = buildStyledInlineText(
                            raw = block.text,
                            inlineCodeBg = palette.inlineCodeBg,
                            inlineCodeFg = palette.coral,
                            linkColor = palette.sky,
                            fileLinkColor = palette.coral,
                            onLinkClick = onLinkClick
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.butterTint)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(22.dp)
                                    .clip(CircleShape)
                                    .background(palette.coral)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyMedium,
                                color = textColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MarkdownBlock.Divider -> {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }

                    is MarkdownBlock.Paragraph -> {
                        val annotated = buildStyledInlineText(
                            raw = block.text,
                            inlineCodeBg = palette.inlineCodeBg,
                            inlineCodeFg = palette.coral,
                            linkColor = palette.sky,
                            fileLinkColor = palette.coral,
                            onLinkClick = onLinkClick
                        )
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyLarge,
                            color = textColor
                        )
                    }

                    is MarkdownBlock.CodeBlock -> {
                        var copied by remember(block.code) { mutableStateOf(false) }
                        LaunchedEffect(copied) {
                            if (copied) {
                                delay(1600)
                                copied = false
                            }
                        }
                        val shape = RoundedCornerShape(14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(palette.codeBlockBg)
                                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.codeHeaderBg)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" }.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(
                                            if (copied) palette.mintTint else MaterialTheme.colorScheme.surface
                                        )
                                        .border(1.dp, palette.inkBorder.copy(alpha = 0.45f), CircleShape)
                                        .clickable {
                                            clipboard.setText(AnnotatedString(block.code))
                                            copied = true
                                        }
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                        contentDescription = "复制代码",
                                        tint = if (copied) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (copied) "已复制" else "复制",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (copied) palette.mint else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = block.code,
                                    style = CodeTextStyle,
                                    color = textColor
                                )
                            }
                        }
                    }
                }
            }
            if (blocks.isEmpty()) {
                Spacer(modifier = Modifier.height(1.dp))
            }
        }
    }
}

@Composable
private fun PlayfulSwarmActionCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.lavenderTint)
            .border(BorderStroke(1.3.dp, palette.inkBorder), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.2.dp, palette.inkBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Groups,
                contentDescription = null,
                tint = palette.lavender,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "多代理协作看板",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "查看团队实时进度、分工与协作留言板",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "打开协作看板",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp)
        )
    }
}
