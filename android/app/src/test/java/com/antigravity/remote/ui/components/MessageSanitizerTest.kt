package com.antigravity.remote.ui.components

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class MessageSanitizerTest {

    @Test
    fun stripsUserRequestAndAdditionalMetadataAndSystemMessageTags() {
        val raw = """
            The following is a <SYSTEM_MESSAGE> not actually sent by the user.
            <SYSTEM_MESSAGE>
            [Message] sender=system content=internal wake up
            </SYSTEM_MESSAGE>
            <USER_REQUEST>
            帮我把手机端改成趣味扁平插画风格
            </USER_REQUEST>
            <ADDITIONAL_METADATA>
            The current time is 2026-11-28T19:50:00+08:00.
            Workspace: d:\反重力手机端
            </ADDITIONAL_METADATA>
        """.trimIndent()

        val cleaned = MessageSanitizer.cleanMessageText(raw)
        assertEquals("帮我把手机端改成趣味扁平插画风格", cleaned)
        assertFalse(cleaned.contains("<USER_REQUEST>"))
        assertFalse(cleaned.contains("<ADDITIONAL_METADATA>"))
        assertFalse(cleaned.contains("<SYSTEM_MESSAGE>"))
    }

    @Test
    fun stripsUserSettingsChangeAndUnclosedAdditionalMetadataTail() {
        val raw = """
            <USER_SETTINGS_CHANGE>
            theme=dark
            </USER_SETTINGS_CHANGE>
            <USER_REQUEST>看看打包进度</USER_REQUEST>
            <ADDITIONAL_METADATA>
            truncated meta...
        """.trimIndent()
        assertEquals("看看打包进度", MessageSanitizer.cleanMessageText(raw, isAssistant = false))
    }

    @Test
    fun preservesAssistantProseAndInlineCodeMentioningXmlTags() {
        val assistantReply = "本次已修复 `<USER_REQUEST>`、`<ADDITIONAL_METADATA>` 和 `<SYSTEM_MESSAGE>` 标签泄漏问题，详见后续总结。"
        val cleaned = MessageSanitizer.cleanMessageText(assistantReply, isAssistant = true)
        assertEquals(assistantReply, cleaned)

        val blocks = parseMarkdownBlocks(assistantReply, isAssistant = true)
        assertEquals(1, blocks.size)
        assertEquals(MarkdownBlock.Paragraph(assistantReply), blocks[0])
    }

    @Test
    fun cleansPreviewTextStrippingMarkdownLinksBoldCodeAndXmlWrappers() {
        val rawPreview = """
            ## **已完成** [自习研习台-云端版](file:///d:/project/README.md) 的 `build.gradle.kts` 修复
            - 查看 **测试报告**
        """.trimIndent()
        val cleaned = MessageSanitizer.cleanPreviewText(rawPreview)
        assertEquals("已完成 自习研习台-云端版 的 build.gradle.kts 修复 查看 测试报告", cleaned)
        assertFalse(cleaned.contains("file:///"))
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains("`"))

        assertEquals("点击查看", MessageSanitizer.cleanPreviewText("<SYSTEM_MESSAGE>only sys</SYSTEM_MESSAGE>", fallback = "点击查看"))
    }

    @Test
    fun cleansSessionTitleAndRemovesXmlAndMarkdownNoise() {
        val rawTitle = "<USER_REQUEST>\n## **修复聊天页标题显示** \n</USER_REQUEST><ADDITIONAL_METADATA>meta</ADDITIONAL_METADATA>"
        assertEquals("修复聊天页标题显示", MessageSanitizer.cleanSessionTitle(rawTitle))
        assertEquals("未命名对话", MessageSanitizer.cleanSessionTitle("<SYSTEM_MESSAGE>internal</SYSTEM_MESSAGE>"))
    }

    @Test
    fun humanizesKnownAndUnknownToolNames() {
        assertEquals("读取文件", MessageSanitizer.humanizeToolName("read_file").label)
        assertEquals("正在读取文件...", MessageSanitizer.humanizeToolName("default_api:read_file").activeVerb)
        assertEquals("修改代码", MessageSanitizer.humanizeToolName("edit_file").label)
        assertEquals("写入文件", MessageSanitizer.humanizeToolName("write_file").label)
        assertEquals("执行命令", MessageSanitizer.humanizeToolName("run_command").label)
        assertEquals("网页搜索", MessageSanitizer.humanizeToolName("search_web").label)
        assertEquals("更新进度", MessageSanitizer.humanizeToolName("update_focus").label)
        assertEquals("浏览目录", MessageSanitizer.humanizeToolName("find_by_name").label)
        assertEquals("浏览目录", MessageSanitizer.humanizeToolName("list_dir").label)
        assertEquals("Custom Action", MessageSanitizer.humanizeToolName("custom_action").label)
    }

    @Test
    fun humanizesModelNamesAndWorkspacePaths() {
        assertEquals("Gemini 4 Neon (XHigh)", MessageSanitizer.humanizeModelName("gemini-4-neon-xhigh"))
        assertEquals("Gemini 4 Neon (Medium)", MessageSanitizer.humanizeModelName("gemini-4-neon-medium"))
        assertEquals("Gemini 4 Hydrogen (XHigh)", MessageSanitizer.humanizeModelName("gemini-4-hydrogen-xhigh"))
        assertEquals("Gemini 4 Argon (High)", MessageSanitizer.humanizeModelName("gemini-4-argon-high"))
        assertEquals("Gemini 4 Carbon (High)", MessageSanitizer.humanizeModelName("gemini-4-carbon-high"))
        assertEquals("Gemini 3.8 Flash (High)", MessageSanitizer.humanizeModelName("gemini-3.8-flash-high"))
        assertEquals("Claude Opus 5.5 (High)", MessageSanitizer.humanizeModelName("claude-opus-5-5-high"))
        assertEquals("Claude Sonnet 5.5 (High)", MessageSanitizer.humanizeModelName("claude-sonnet-5-5-high"))
        assertEquals("GPT-OSS 120B (Medium)", MessageSanitizer.humanizeModelName("gpt-oss-120b-medium"))
        assertEquals("GPT-OSS 120B (Medium)", MessageSanitizer.humanizeModelName("GPT-OSS 120B (Medium)"))
        assertEquals("Gemini 4 Neon (High)", MessageSanitizer.humanizeModelName("gemini-4-neon-tiered-high"))
        assertEquals("Gemini 2.5 Pro", MessageSanitizer.humanizeModelName("gemini-2.5-pro"))
        assertEquals("GPT 4o", MessageSanitizer.humanizeModelName("gpt-4o"))
        assertEquals("默认模型", MessageSanitizer.humanizeModelName("   "))

        assertEquals("反重力手机端", MessageSanitizer.friendlyWorkspaceName("""d:\反重力手机端"""))
        assertEquals("project", MessageSanitizer.friendlyWorkspaceName("/Users/dev/project/"))
        assertEquals("默认工作区", MessageSanitizer.friendlyWorkspaceName(""))
    }

    @Test
    fun extractsToolTargetHintsCleanly() {
        val fileArgs = buildJsonObject {
            put("Path", """d:\反重力手机端\android\app\ChatScreen.kt""")
        }
        assertEquals("ChatScreen.kt", MessageSanitizer.extractToolTargetHint(fileArgs))

        val cmdArgs = buildJsonObject {
            put("CommandLine", "npm test")
        }
        assertEquals("npm test", MessageSanitizer.extractToolTargetHint(cmdArgs))

        assertNull(MessageSanitizer.extractToolTargetHint(null))
    }
}
