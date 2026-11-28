package com.antigravity.remote.ui.components

import com.antigravity.remote.data.model.ChatMessageDto
import com.antigravity.remote.data.model.MessageAttachmentDto
import com.antigravity.remote.data.model.ToolCallDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageDisplayGrouperTest {

    @Test
    fun mergesConsecutiveAssistantToolStepsAndReplyIntoSingleTurnCard() {
        val rawMessages = listOf(
            ChatMessageDto(id = "u1", role = "user", content = "<USER_REQUEST>帮我修一下样式</USER_REQUEST>"),
            ChatMessageDto(
                id = "a1",
                role = "assistant",
                thinking = "先读取主题文件",
                toolCalls = listOf(
                    ToolCallDto(id = "tc1", name = "read_file", status = "completed"),
                    ToolCallDto(id = "tc2", name = "read_file", status = "completed")
                ),
                content = ""
            ),
            ChatMessageDto(
                id = "a2",
                role = "assistant",
                thinking = "接着修改颜色与卡片",
                toolCalls = listOf(
                    ToolCallDto(id = "tc3", name = "edit_file", status = "completed"),
                    ToolCallDto(id = "tc4", name = "run_command", status = "completed")
                ),
                content = ""
            ),
            ChatMessageDto(
                id = "a3",
                role = "assistant",
                content = "已经全部优化完成！"
            ),
            ChatMessageDto(id = "u2", role = "user", content = "太棒了，再看看监控页"),
            ChatMessageDto(id = "a4", role = "assistant", content = "正在检查监控页", status = "streaming")
        )

        val grouped = MessageDisplayGrouper.groupForDisplay(rawMessages)
        assertEquals(4, grouped.size)

        // Turn 1: user
        assertEquals("u1", grouped[0].id)
        assertEquals("user", grouped[0].role)

        // Turn 2: merged assistant (a1 + a2 + a3 -> single card with id "a1", 4 tools, combined thinking & reply)
        val merged = grouped[1]
        assertEquals("a1", merged.id)
        assertEquals("assistant", merged.role)
        assertEquals(4, merged.toolCalls.size)
        assertEquals(listOf("tc1", "tc2", "tc3", "tc4"), merged.toolCalls.map { it.id })
        assertEquals("先读取主题文件\n\n接着修改颜色与卡片", merged.thinking)
        assertEquals("已经全部优化完成！", merged.content)
        assertEquals("completed", merged.status)

        // Turn 3 & 4: second user turn breaks the merge cleanly
        assertEquals("u2", grouped[2].id)
        assertEquals("a4", grouped[3].id)
        assertEquals("streaming", grouped[3].status)
    }

    @Test
    fun dropsPureSystemNoiseMessagesWhileKeepingStreamingAndDeduplicatingToolIds() {
        val rawMessages = listOf(
            ChatMessageDto(id = "noise", role = "user", content = "<SYSTEM_MESSAGE>wake</SYSTEM_MESSAGE>"),
            ChatMessageDto(
                id = "a1",
                role = "assistant",
                toolCalls = listOf(ToolCallDto(id = "tc1", name = "run_command", status = "running")),
                status = "completed"
            ),
            ChatMessageDto(
                id = "a2",
                role = "assistant",
                toolCalls = listOf(ToolCallDto(id = "tc1", name = "run_command", status = "completed", output = "ok")),
                content = "测试通过",
                status = "streaming"
            )
        )

        val grouped = MessageDisplayGrouper.groupForDisplay(rawMessages)
        assertEquals(1, grouped.size)
        assertEquals("a1", grouped[0].id)
        assertEquals(1, grouped[0].toolCalls.size)
        assertEquals("completed", grouped[0].toolCalls[0].status)
        assertEquals("ok", grouped[0].toolCalls[0].output)
        assertNull(grouped[0].thinking)
        assertEquals("测试通过", grouped[0].content)
        assertEquals("streaming", grouped[0].status)
    }

    @Test
    fun preservesImageOnlyUserMessagesAndAttachmentsDuringAssistantMerge() {
        val userAttachment = MessageAttachmentDto(
            id = "att_u1",
            name = "photo.jpg",
            url = "/api/desktop/media/conv1/photo.jpg",
            mimeType = "image/jpeg"
        )
        val assistantAttachment = MessageAttachmentDto(
            id = "att_a1",
            name = "diagram.png",
            url = "/api/desktop/media/conv1/diagram.png",
            mimeType = "image/png"
        )

        val rawMessages = listOf(
            ChatMessageDto(
                id = "u_img_only",
                role = "user",
                content = "",
                attachments = listOf(userAttachment)
            ),
            ChatMessageDto(
                id = "a1",
                role = "assistant",
                thinking = "Analyzing screenshot",
                attachments = listOf(assistantAttachment),
                content = ""
            ),
            ChatMessageDto(
                id = "a2",
                role = "assistant",
                content = "我看清楚图片里的报错了",
                attachments = listOf(assistantAttachment) // duplicate id should deduplicate
            )
        )

        val grouped = MessageDisplayGrouper.groupForDisplay(rawMessages)
        assertEquals(2, grouped.size)

        // Image-only user turn must NEVER be dropped
        assertEquals("u_img_only", grouped[0].id)
        assertEquals(1, grouped[0].attachments.size)
        assertEquals("/api/desktop/media/conv1/photo.jpg", grouped[0].attachments[0].url)

        // Assistant merge preserves and deduplicates attachments
        assertEquals("a1", grouped[1].id)
        assertEquals(1, grouped[1].attachments.size)
        assertEquals("att_a1", grouped[1].attachments[0].id)
        assertEquals("我看清楚图片里的报错了", grouped[1].content)
    }
}
