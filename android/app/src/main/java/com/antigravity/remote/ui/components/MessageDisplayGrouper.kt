package com.antigravity.remote.ui.components

import com.antigravity.remote.data.model.ChatMessageDto
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ToolCallDto

/**
 * Prepares raw transcript/session messages for clean human-readable display:
 * - Drops empty pure-system noise messages (unless currently streaming).
 * - Merges consecutive `assistant` messages between user turns into a SINGLE unified assistant
 *   turn card so multi-step tool loops collapse into one TurnActivityAccordion above the reply.
 */
object MessageDisplayGrouper {

    fun groupForDisplay(messages: List<ChatMessageDto>): List<ChatMessageDto> {
        if (messages.isEmpty()) return emptyList()

        val visible = messages.filter { msg -> isVisibleMessage(msg) }
        if (visible.isEmpty()) return emptyList()

        val grouped = mutableListOf<ChatMessageDto>()
        val assistantRun = mutableListOf<ChatMessageDto>()

        fun flushAssistantRun() {
            if (assistantRun.isEmpty()) return
            grouped.add(
                if (assistantRun.size == 1) {
                    assistantRun[0]
                } else {
                    mergeAssistantRun(assistantRun)
                }
            )
            assistantRun.clear()
        }

        for (msg in visible) {
            if (msg.role.equals("assistant", ignoreCase = true)) {
                assistantRun.add(msg)
            } else {
                flushAssistantRun()
                grouped.add(msg)
            }
        }
        flushAssistantRun()

        return grouped
    }

    private fun isVisibleMessage(msg: ChatMessageDto): Boolean {
        if (msg.status.equals("streaming", ignoreCase = true)) return true
        if (msg.attachments.isNotEmpty()) return true
        val isAssistant = !msg.role.equals("user", ignoreCase = true)
        val cleanContent = MessageSanitizer.cleanMessageText(msg.content, isAssistant = isAssistant)
        val cleanThinking = MessageSanitizer.cleanMessageText(msg.thinking.orEmpty(), isAssistant = true)
        return cleanContent.isNotBlank() || cleanThinking.isNotBlank() || msg.toolCalls.isNotEmpty()
    }

    private fun mergeAssistantRun(run: List<ChatMessageDto>): ChatMessageDto {
        val first = run.first()
        val last = run.last()

        val mergedThinking = run.mapNotNull { msg ->
            msg.thinking?.let { MessageSanitizer.cleanMessageText(it, isAssistant = true) }
                ?.takeIf { it.isNotBlank() }
        }.joinToString("\n\n").ifBlank { null }

        val mergedContent = run.mapNotNull { msg ->
            MessageSanitizer.cleanMessageText(msg.content, isAssistant = true)
                .takeIf { it.isNotBlank() }
        }.joinToString("\n\n")

        // Preserve tool call order while deduplicating any repeated toolCallId with its latest state
        val toolsById = LinkedHashMap<String, ToolCallDto>()
        for (msg in run) {
            for (tool in msg.toolCalls) {
                toolsById[tool.id] = tool
            }
        }

        // Preserve attachments across merged messages while deduplicating by id/url
        val attachmentsByKey = LinkedHashMap<String, MessageAttachmentDto>()
        for (msg in run) {
            for (attachment in msg.attachments) {
                val key = attachment.id.ifBlank { attachment.url }
                if (key.isNotBlank()) {
                    attachmentsByKey[key] = attachment
                }
            }
        }

        val mergedStatus = when {
            run.any { it.status.equals("streaming", ignoreCase = true) } -> "streaming"
            last.status.equals("error", ignoreCase = true) -> "error"
            last.status.equals("cancelled", ignoreCase = true) -> "cancelled"
            else -> "completed"
        }

        return ChatMessageDto(
            id = first.id,
            role = "assistant",
            content = mergedContent,
            thinking = mergedThinking,
            toolCalls = toolsById.values.toList(),
            attachments = attachmentsByKey.values.toList(),
            status = mergedStatus,
            createdAt = run.firstNotNullOfOrNull { it.createdAt },
            updatedAt = run.lastOrNull { it.updatedAt != null }?.updatedAt
        )
    }
}
