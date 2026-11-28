package com.antigravity.remote.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParsingTest {

    @Test
    fun parsesHeadingsBulletsCodeBlocksAndStripsXmlTags() {
        val raw = """
            <USER_REQUEST>
            ## 本次完成了
            - 替换了 **趣味扁平插画** 主题
            - 使用 `MessageSanitizer` 清理标签
            1. 验证单测
            ```kotlin
            fun hello() = println("hi")
            ```
            </USER_REQUEST>
        """.trimIndent()

        val blocks = parseMarkdownBlocks(raw)
        assertEquals(5, blocks.size)
        assertEquals(MarkdownBlock.Heading(2, "本次完成了"), blocks[0])
        assertEquals(MarkdownBlock.BulletItem("替换了 **趣味扁平插画** 主题"), blocks[1])
        assertEquals(MarkdownBlock.BulletItem("使用 `MessageSanitizer` 清理标签"), blocks[2])
        assertEquals(MarkdownBlock.NumberedItem("1.", "验证单测"), blocks[3])
        assertEquals(MarkdownBlock.CodeBlock("kotlin", """fun hello() = println("hi")"""), blocks[4])
    }

    @Test
    fun parsesInlineBoldItalicCodeAndLinksWithoutRawMarkers() {
        val tokens = parseInlineTokens("查看 **本次未完成**：无，参考 *说明*、代码 `npm test` 和 [文档](file:///d:/doc.md)")

        assertTrue(tokens.contains(InlineToken.Bold("本次未完成")))
        assertTrue(tokens.contains(InlineToken.Italic("说明")))
        assertTrue(tokens.contains(InlineToken.Code("npm test")))
        assertTrue(tokens.contains(InlineToken.Link("文档", "file:///d:/doc.md")))
    }

    @Test
    fun detectsSidecarSwarmLinksAndEmitsPlayfulSwarmActionCardBlocks() {
        val standalone = "[Open the Swarm UI](sidecar://swarm/panel)"
        val standaloneBlocks = parseMarkdownBlocks(standalone, isAssistant = true)
        assertEquals(1, standaloneBlocks.size)
        assertEquals(
            MarkdownBlock.SwarmActionCard(
                label = "Open the Swarm UI",
                url = "sidecar://swarm/panel",
                swarmId = null
            ),
            standaloneBlocks[0]
        )

        val inlineWithId = "已启动多代理协作，可点此打开 [Open the Swarm UI](sidecar://swarm/d5609d5f-99e9-4945-ac84-b18e4ac0b4e4) 查看进度。"
        val inlineBlocks = parseMarkdownBlocks(inlineWithId, isAssistant = true)
        assertEquals(2, inlineBlocks.size)
        assertTrue(inlineBlocks[0] is MarkdownBlock.Paragraph)
        assertEquals(
            MarkdownBlock.SwarmActionCard(
                label = "Open the Swarm UI",
                url = "sidecar://swarm/d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
                swarmId = "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4"
            ),
            inlineBlocks[1]
        )

        assertEquals(null, parseSwarmIdFromSidecarUrl("sidecar://swarm"))
        assertEquals(null, parseSwarmIdFromSidecarUrl("sidecar://swarm/ui"))
        assertEquals(null, parseSwarmIdFromSidecarUrl("sidecar://swarm/swarm_board/?auto_open=false"))
        assertEquals(null, parseSwarmIdFromSidecarUrl("sidecar://swarm/swarm-board"))
        assertEquals(null, parseSwarmIdFromSidecarUrl("sidecar://swarm/swarm_ui"))
        assertEquals(null, parseSwarmIdFromSidecarUrl("sidecar://swarm/swarm-ui"))

        val realTranscriptBlocks = parseMarkdownBlocks(
            "[Open the Swarm UI](sidecar://swarm/swarm_board/?auto_open=false)",
            isAssistant = true
        )
        assertEquals(1, realTranscriptBlocks.size)
        assertEquals(
            MarkdownBlock.SwarmActionCard(
                label = "Open the Swarm UI",
                url = "sidecar://swarm/swarm_board/?auto_open=false",
                swarmId = null
            ),
            realTranscriptBlocks[0]
        )

        assertEquals(
            "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
            parseSwarmIdFromSidecarUrl("sidecar://swarm/d5609d5f-99e9-4945-ac84-b18e4ac0b4e4?tab=board")
        )
    }
}
