package com.antigravity.remote.ui.components

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class ToolCategory {
    READ,
    EDIT,
    TERMINAL,
    SEARCH,
    WEB,
    PROGRESS,
    AGENT,
    OTHER
}

data class ToolDisplayInfo(
    val label: String,
    val activeVerb: String,
    val category: ToolCategory
)

/**
 * Defensive client-side cleaner for desktop/bridge transcripts, titles, model names, and tool names.
 * Role-aware: strips XML prompt wrappers on user turns while preserving inline tags/code mentioned in assistant prose.
 */
object MessageSanitizer {

    // Full user-turn wrapper patterns (ignore tags explicitly quoted inside inline backticks)
    private val systemPreludeAndBlockRegex = Regex(
        """(?is)(?:The following is a\s*<SYSTEM_MESSAGE>[^\n]*\n+)?(?<!`)<SYSTEM_MESSAGE>.*?</SYSTEM_MESSAGE>(?!`)"""
    )
    private val additionalMetadataBlockRegex = Regex(
        """(?is)(?<!`)<ADDITIONAL_METADATA>.*?</ADDITIONAL_METADATA>(?!`)"""
    )
    private val userSettingsChangeBlockRegex = Regex(
        """(?is)(?<!`)<USER_SETTINGS_CHANGE>.*?</USER_SETTINGS_CHANGE>(?!`)"""
    )
    private val ephemeralMessageBlockRegex = Regex(
        """(?is)(?<!`)<EPHEMERAL_MESSAGE>.*?</EPHEMERAL_MESSAGE>(?!`)"""
    )
    private val unclosedAdditionalMetadataRegex = Regex(
        """(?is)(?<!`)<ADDITIONAL_METADATA>(?!`).*$"""
    )
    private val unclosedSystemMessageRegex = Regex(
        """(?is)(?:The following is a\s*<SYSTEM_MESSAGE>[^\n]*\n+)?(?<!`)<SYSTEM_MESSAGE>(?!`).*$"""
    )
    private val unclosedUserSettingsRegex = Regex(
        """(?is)(?<!`)<USER_SETTINGS_CHANGE>(?!`).*$"""
    )
    private val userRequestOpenTagRegex = Regex("""(?i)(?<!`)<\s*USER_REQUEST\s*>(?!`)""")
    private val userRequestCloseTagRegex = Regex("""(?i)(?<!`)</\s*USER_REQUEST\s*>(?!`)""")

    // Strictly standalone multi-line wrapper blocks for assistant turns (never matches inline prose or backtick code)
    private val standaloneAssistantSystemBlockRegex = Regex(
        """(?is)(?:^|\n)[ \t]*(?:The following is a\s*<SYSTEM_MESSAGE>[^\n]*\n+)?<SYSTEM_MESSAGE>[ \t]*\n.*?\n[ \t]*</SYSTEM_MESSAGE>[ \t]*(?=\n|$)"""
    )
    private val standaloneAssistantMetadataBlockRegex = Regex(
        """(?is)(?:^|\n)[ \t]*<ADDITIONAL_METADATA>[ \t]*\n.*?\n[ \t]*</ADDITIONAL_METADATA>[ \t]*(?=\n|$)"""
    )
    private val standaloneAssistantSettingsBlockRegex = Regex(
        """(?is)(?:^|\n)[ \t]*<USER_SETTINGS_CHANGE>[ \t]*\n.*?\n[ \t]*</USER_SETTINGS_CHANGE>[ \t]*(?=\n|$)"""
    )
    private val standaloneAssistantEphemeralBlockRegex = Regex(
        """(?is)(?:^|\n)[ \t]*<EPHEMERAL_MESSAGE>[ \t]*\n.*?\n[ \t]*</EPHEMERAL_MESSAGE>[ \t]*(?=\n|$)"""
    )

    private val multiBlankLinesRegex = Regex("""\n{3,}""")

    /**
     * Strips internal prompt wrapper tags (<USER_REQUEST>, <ADDITIONAL_METADATA>, <SYSTEM_MESSAGE>,
     * <USER_SETTINGS_CHANGE>, <EPHEMERAL_MESSAGE>).
     *
     * When [isAssistant] is true, only standalone multi-line wrapper blocks are stripped so that
     * inline prose or backtick code mentioning tag names (e.g. `` `<ADDITIONAL_METADATA>` ``) is
     * never truncated or stripped.
     */
    fun cleanMessageText(raw: String, isAssistant: Boolean = false): String {
        if (raw.isEmpty()) return ""
        var text = raw.replace("\r\n", "\n")

        if (isAssistant) {
            text = standaloneAssistantSystemBlockRegex.replace(text, "\n")
            text = standaloneAssistantMetadataBlockRegex.replace(text, "\n")
            text = standaloneAssistantSettingsBlockRegex.replace(text, "\n")
            text = standaloneAssistantEphemeralBlockRegex.replace(text, "\n")
        } else {
            text = systemPreludeAndBlockRegex.replace(text, "")
            text = additionalMetadataBlockRegex.replace(text, "")
            text = userSettingsChangeBlockRegex.replace(text, "")
            text = ephemeralMessageBlockRegex.replace(text, "")
            text = unclosedAdditionalMetadataRegex.replace(text, "")
            text = unclosedSystemMessageRegex.replace(text, "")
            text = unclosedUserSettingsRegex.replace(text, "")
            text = userRequestOpenTagRegex.replace(text, "")
            text = userRequestCloseTagRegex.replace(text, "")
        }

        text = multiBlankLinesRegex.replace(text, "\n\n")
        return text.trim()
    }

    /**
     * Produces a clean, single-line plain-text preview for session lists and task cards.
     * Strips XML wrappers, markdown links `[label](url)` -> `label`, bold/italic/code markers,
     * headings, and collapses whitespace cleanly.
     */
    fun cleanPreviewText(raw: String, fallback: String = "", maxChars: Int = 96): String {
        if (raw.isBlank()) return fallback
        var text = cleanMessageText(raw, isAssistant = false)
        // Strip fenced code delimiter lines
        text = text.replace(Regex("""(?m)^\s*```[^\n]*$"""), " ")
        // Replace markdown images ![alt](url) -> alt, links [label](url) -> label
        text = text.replace(Regex("""!\[([^\]\n]*)\]\([^)\n]+\)"""), "$1")
        text = text.replace(Regex("""\[([^\]\n]+)\]\([^)\n]+\)"""), "$1")
        // Strip line-level markdown markers (headings, quotes, bullets)
        text = text.replace(Regex("""(?m)^\s*(?:#{1,6}\s+|>\s+|[-*•]\s+)"""), "")
        // Strip inline bold, italic, strikethrough, and backticks
        text = text.replace(Regex("""\*\*([^*\n]+?)\*\*"""), "$1")
        text = text.replace(Regex("""__([^_\n]+?)__"""), "$1")
        text = text.replace(Regex("""~~([^~\n]+?)~~"""), "$1")
        text = text.replace(Regex("""(?<!\*)\*(?!\s)([^*\n]+?)(?<!\s)\*(?!\*)"""), "$1")
        text = text.replace("`", "")
        // Collapse whitespace to a crisp single line
        text = text.replace(Regex("""[\r\n\t]+"""), " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        if (text.isEmpty()) return fallback
        return if (text.length > maxChars) text.take(maxChars - 1).trimEnd() + "…" else text
    }

    /**
     * Produces a clean, single-line human-readable session title stripped of XML tags & markdown clutter.
     */
    fun cleanSessionTitle(raw: String, fallback: String = "未命名对话", maxChars: Int = 56): String {
        val cleaned = cleanPreviewText(raw, fallback = "", maxChars = maxChars)
        return cleaned.ifEmpty { fallback }
    }

    /**
     * Translates internal snake_case / tool API names into friendly Chinese labels and active verbs.
     */
    fun humanizeToolName(rawName: String): ToolDisplayInfo {
        val stripped = rawName
            .substringAfterLast(':')
            .substringAfterLast('/')
            .trim()
        val key = stripped.lowercase()

        return when (key) {
            "read_file", "view_file", "view_file_outline", "view_code_item", "read_resource" ->
                ToolDisplayInfo("读取文件", "正在读取文件...", ToolCategory.READ)

            "edit_file", "replace_file_content", "multi_replace_file_content" ->
                ToolDisplayInfo("修改代码", "正在修改代码...", ToolCategory.EDIT)

            "write_file", "write_to_file", "create_file" ->
                ToolDisplayInfo("写入文件", "正在写入文件...", ToolCategory.EDIT)

            "run_command", "command_status", "send_command_input", "execute_command", "bash", "shell" ->
                ToolDisplayInfo("执行命令", "正在执行命令...", ToolCategory.TERMINAL)

            "search_web", "web_search", "read_url_content", "fetch_url" ->
                ToolDisplayInfo("网页搜索", "正在搜索资料...", ToolCategory.WEB)

            "browser_subagent", "open_browser_url", "browser_navigate" ->
                ToolDisplayInfo("浏览网页", "正在查看网页...", ToolCategory.WEB)

            "list_dir", "find_by_name", "grep_search", "search_files", "glob", "list_resources" ->
                ToolDisplayInfo("浏览目录", "正在查找文件...", ToolCategory.SEARCH)

            "update_focus", "update_steps", "task_boundary" ->
                ToolDisplayInfo("更新进度", "正在整理进度...", ToolCategory.PROGRESS)

            "invoke_subagent", "define_subagent", "send_message", "run_workflow", "swarm", "post_message", "read_board" ->
                ToolDisplayInfo("协作任务", "正在协调子任务...", ToolCategory.AGENT)

            "manage_task", "schedule" ->
                ToolDisplayInfo("管理任务", "正在处理后台任务...", ToolCategory.PROGRESS)

            "ask_question" ->
                ToolDisplayInfo("确认需求", "等待确认...", ToolCategory.PROGRESS)

            else -> {
                val pretty = stripped
                    .replace('_', ' ')
                    .replace('-', ' ')
                    .split(' ')
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { part ->
                        part.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
                    }
                    .ifBlank { "执行操作" }
                ToolDisplayInfo(pretty, "正在执行 $pretty...", ToolCategory.OTHER)
            }
        }
    }

    /**
     * Converts raw model IDs such as "gemini-4-neon-xhigh", "claude-opus-5-5-high",
     * "gpt-oss-120b-medium", or "gemini-2.5-pro" into clean human-friendly display names.
     */
    fun humanizeModelName(rawModel: String): String {
        val trimmed = rawModel.trim()
        if (trimmed.isEmpty()) return "默认模型"

        // Already a human-readable display label (e.g. "Gemini 4 Neon (XHigh)", "GPT-OSS 120B (Medium)")
        if (trimmed.contains(' ')) {
            return trimmed
        }

        val tierLabels = mapOf(
            "xhigh" to "XHigh",
            "high" to "High",
            "medium" to "Medium",
            "low" to "Low"
        )
        val dropQualifiers = setOf("tiered", "latest", "preview", "experimental", "exp", "default")

        val rawParts = trimmed.split('-', '_')
            .filter { it.isNotBlank() }
            .toMutableList()

        var tierSuffix: String? = null
        if (rawParts.size > 2) {
            val lastLower = rawParts.last().lowercase()
            val mappedTier = tierLabels[lastLower]
            if (mappedTier != null) {
                tierSuffix = mappedTier
                rawParts.removeAt(rawParts.lastIndex)
            }
        }

        val filtered = rawParts.filterNot { it.lowercase() in dropQualifiers }
        if (filtered.isEmpty()) return trimmed

        val digitRegex = Regex("""^\d+$""")
        val versionRegex = Regex("""^\d+(?:\.\d+)?$""")
        val paramSizeRegex = Regex("""^\d+[bB]$""")

        val formatted = mutableListOf<String>()
        var index = 0
        while (index < filtered.size) {
            val current = filtered[index]
            val currentLower = current.lowercase()
            val next = filtered.getOrNull(index + 1)
            val nextLower = next?.lowercase()

            if (currentLower == "gpt" && nextLower == "oss") {
                formatted.add("GPT-OSS")
                index += 2
                continue
            }

            if (digitRegex.matches(current) && next != null && digitRegex.matches(next)) {
                formatted.add("$current.$next")
                index += 2
                continue
            }

            val prettyToken = when {
                paramSizeRegex.matches(current) -> current.uppercase()
                versionRegex.matches(current) -> current
                currentLower == "gpt" -> "GPT"
                currentLower == "oss" -> "OSS"
                currentLower == "o1" || currentLower == "o3" || currentLower == "o4" -> currentLower.uppercase()
                currentLower == "ai" -> "AI"
                currentLower == "pro" -> "Pro"
                currentLower == "flash" -> "Flash"
                currentLower == "mini" -> "Mini"
                currentLower == "ultra" -> "Ultra"
                currentLower == "lite" -> "Lite"
                currentLower == "sonnet" -> "Sonnet"
                currentLower == "opus" -> "Opus"
                currentLower == "haiku" -> "Haiku"
                else -> current.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
            }
            formatted.add(prettyToken)
            index += 1
        }

        val baseName = formatted.joinToString(" ").ifBlank { trimmed }
        return if (tierSuffix != null) "$baseName ($tierSuffix)" else baseName
    }

    /**
     * Extracts the clean folder basename from a Windows or POSIX workspace path.
     */
    fun friendlyWorkspaceName(path: String, fallback: String = "默认工作区"): String {
        val cleaned = path.trim().trimEnd('/', '\\')
        if (cleaned.isEmpty()) return fallback
        val last = cleaned.substringAfterLast('\\').substringAfterLast('/')
        return last.ifBlank { fallback }
    }

    /**
     * Extracts a short human-friendly target hint from tool arguments (file name, command, search query, focus).
     */
    fun extractToolTargetHint(args: JsonObject?): String? {
        if (args == null || args.isEmpty()) return null
        val candidateKeys = listOf(
            "focus",
            "toolSummary",
            "Path",
            "path",
            "AbsolutePath",
            "TargetFile",
            "file",
            "CommandLine",
            "command",
            "query",
            "Query",
            "DirectoryPath",
            "SearchPath",
            "Description",
            "name"
        )
        for (key in candidateKeys) {
            val raw = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!raw.isNullOrBlank()) {
                val display = if (key.contains("Path", ignoreCase = true) || key.contains("File", ignoreCase = true)) {
                    raw.substringAfterLast('\\').substringAfterLast('/').ifBlank { raw }
                } else {
                    raw
                }
                return if (display.length > 42) display.take(41) + "…" else display
            }
        }
        return null
    }
}
