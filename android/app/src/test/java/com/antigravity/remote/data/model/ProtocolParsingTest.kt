package com.antigravity.remote.data.model

import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolParsingTest {

    @Test
    fun parsesHealthAndPairResponses() {
        val healthJson = """
            {
              "ok": true,
              "service": "antigravity-bridge",
              "version": "1.0.0",
              "protocolVersion": "1.0",
              "uptimeSec": 42,
              "pairingRequired": true,
              "engine": { "driver": "agy-cli", "ready": true, "message": "Antigravity CLI ready" }
            }
        """.trimIndent()
        val health = ProtocolJson.decodeFromString<HealthResponse>(healthJson)
        assertTrue(health.ok)
        assertEquals("agy-cli", health.engine?.driver)
        assertEquals(42L, health.uptimeSec)

        val pairJson = """
            {
              "token": "agb_1234567890abcdef",
              "deviceId": "dev_8f3a1c2d",
              "serverInfo": {
                "name": "DESKTOP-WORKSTATION",
                "hostname": "DESKTOP-WORKSTATION",
                "version": "1.0.0",
                "protocolVersion": "1.0",
                "port": 38472,
                "engine": { "driver": "agy-cli", "ready": true }
              }
            }
        """.trimIndent()
        val pair = ProtocolJson.decodeFromString<PairResponse>(pairJson)
        assertEquals("agb_1234567890abcdef", pair.token)
        assertEquals(38472, pair.serverInfo?.port)
    }

    @Test
    fun parsesErrorEnvelopeWithConfirmationFlag() {
        val errJson = """
            {
              "error": {
                "code": "CONFIRMATION_REQUIRED",
                "message": "Destructive action requires confirmation",
                "requiresConfirmation": true
              }
            }
        """.trimIndent()
        val envelope = ProtocolJson.decodeFromString<ErrorEnvelope>(errJson)
        assertEquals("CONFIRMATION_REQUIRED", envelope.error.code)
        assertTrue(envelope.error.requiresConfirmation)
    }

    @Test
    fun parsesSessionDetailAndMonitoringResponses() {
        val sessionJson = """
            {
              "session": {
                "id": "sess_01",
                "title": "Fix WS reconnect",
                "source": "bridge",
                "readOnly": false,
                "workspacePath": "d:\\反重力手机端",
                "model": "gemini-2.5-pro",
                "runState": "running",
                "messageCount": 1,
                "messages": [
                  {
                    "id": "msg_a1",
                    "role": "assistant",
                    "content": "Running tests...",
                    "thinking": "Checking Gradle output",
                    "toolCalls": [
                      {
                        "id": "tc_1",
                        "name": "run_command",
                        "args": { "command": "npm test" },
                        "status": "completed",
                        "output": "12 passing"
                      }
                    ],
                    "status": "streaming"
                  }
                ]
              }
            }
        """.trimIndent()
        val detail = ProtocolJson.decodeFromString<SessionDetailResponse>(sessionJson).session
        assertEquals("sess_01", detail.id)
        assertFalse(detail.readOnly)
        assertEquals(1, detail.messages.size)
        assertEquals("run_command", detail.messages[0].toolCalls[0].name)

        val changesJson = """
            {
              "workspacePath": "d:\\反重力手机端",
              "isGitRepo": true,
              "branch": "main",
              "files": [
                { "path": "bridge/src/server.js", "status": "M", "staged": false, "additions": 45, "deletions": 12 }
              ]
            }
        """.trimIndent()
        val changes = ProtocolJson.decodeFromString<WorkspaceChangesResponse>(changesJson)
        assertEquals("main", changes.branch)
        assertEquals(45, changes.files.first().additions)
    }

    @Test
    fun parsesWebSocketEnvelopes() {
        val deltaEnvelope = ProtocolJson.decodeFromString<WsEventEnvelope>(
            """
            {
              "eventId": 43,
              "type": "session.delta",
              "timestamp": "2026-11-27T16:38:01.000Z",
              "sessionId": "sess_01",
              "payload": { "messageId": "msg_a1", "delta": "Hello ", "content": "Hello " }
            }
            """.trimIndent()
        )
        assertEquals(43L, deltaEnvelope.eventId)
        val delta = ProtocolJson.decodeFromJsonElement<WsSessionDeltaPayload>(deltaEnvelope.payload)
        assertEquals("msg_a1", delta.messageId)
        assertEquals("Hello ", delta.delta)

        val readyEnvelope = ProtocolJson.decodeFromString<WsEventEnvelope>(
            """
            {
              "eventId": 0,
              "type": "connection.ready",
              "sessionId": null,
              "payload": { "latestEventId": 99, "replayCount": 2, "replayTruncated": true }
            }
            """.trimIndent()
        )
        val ready = ProtocolJson.decodeFromJsonElement<WsConnectionReadyPayload>(readyEnvelope.payload)
        assertEquals(99L, ready.latestEventId)
        assertTrue(ready.replayTruncated)
    }

    @Test
    fun coercesExplicitNullWorkspacePathAndModelOnDesktopSessionsAndTasks() {
        val sessionsJson = """
            {
              "sessions": [
                {
                  "id": "desktop_conv_1",
                  "title": "Desktop Session",
                  "source": "desktop",
                  "readOnly": true,
                  "workspacePath": null,
                  "model": null,
                  "runState": "idle",
                  "messageCount": 3,
                  "lastMessagePreview": "Summary"
                }
              ]
            }
        """.trimIndent()
        val sessions = ProtocolJson.decodeFromString<SessionsListResponse>(sessionsJson).sessions
        assertEquals(1, sessions.size)
        assertEquals("", sessions[0].workspacePath)
        assertEquals("", sessions[0].model)
        assertTrue(sessions[0].readOnly)

        val detailJson = """
            {
              "session": {
                "id": "desktop_conv_1",
                "title": "Desktop Session",
                "source": "desktop",
                "readOnly": true,
                "workspacePath": null,
                "model": null,
                "runState": "idle",
                "messages": []
              }
            }
        """.trimIndent()
        val detail = ProtocolJson.decodeFromString<SessionDetailResponse>(detailJson).session
        assertEquals("", detail.workspacePath)
        assertEquals("", detail.model)

        val tasksJson = """
            {
              "tasks": [
                {
                  "id": "task_desktop_conv_1",
                  "sessionId": "desktop_conv_1",
                  "sessionTitle": "Desktop Session",
                  "source": "desktop",
                  "workspacePath": null,
                  "runState": "idle",
                  "summary": "Idle"
                }
              ]
            }
        """.trimIndent()
        val tasks = ProtocolJson.decodeFromString<TasksResponse>(tasksJson).tasks
        assertEquals(1, tasks.size)
        assertEquals("", tasks[0].workspacePath)
    }

    @Test
    fun parsesUsageMetricsDashboardBudgetAndSessionUsage() {
        val usageJson = """
            {
              "generatedAt": "2026-11-28T12:30:00.000Z",
              "today": {
                "inputTokens": 182400,
                "cacheReadTokens": 1520300,
                "outputTokens": 41200,
                "totalTokens": 1743900,
                "cacheHitRate": 0.8929,
                "requests": 48
              },
              "week": {
                "weekStart": "2026-11-22T16:00:00.000Z",
                "weekResetAt": "2026-11-29T16:00:00.000Z",
                "inputTokens": 1240000,
                "cacheReadTokens": 10850000,
                "outputTokens": 285000,
                "totalTokens": 12375000,
                "cacheHitRate": 0.8974,
                "requests": 312,
                "budgetTokens": 50000000,
                "budgetUsedRatio": 0.2475,
                "quotaSource": "local_estimated_budget"
              },
              "dailyTrend": [
                {
                  "date": "2026-11-28",
                  "label": "今",
                  "inputTokens": 182400,
                  "cacheReadTokens": 1520300,
                  "outputTokens": 41200,
                  "totalTokens": 1743900,
                  "cacheHitRate": 0.8929,
                  "requests": 48
                }
              ],
              "models": [
                {
                  "model": "gemini-4-neon-medium",
                  "displayName": "Gemini 4 Neon (Medium)",
                  "inputTokens": 920000,
                  "cacheReadTokens": 8450000,
                  "outputTokens": 195000,
                  "totalTokens": 9565000,
                  "cacheHitRate": 0.9018,
                  "requests": 240,
                  "share": 0.7729
                }
              ],
              "sessions": {
                "activeCount": 1,
                "totalHumanSessions": 16,
                "totalWorkerSessions": 39
              }
            }
        """.trimIndent()

        val metrics = ProtocolJson.decodeFromString<UsageMetricsResponseDto>(usageJson)
        assertEquals(1743900L, metrics.today.totalTokens)
        assertEquals(0.8929, metrics.today.cacheHitRate, 0.0001)
        assertEquals(50000000L, metrics.week.budgetTokens)
        assertEquals("local_estimated_budget", metrics.week.quotaSource)
        assertEquals(1, metrics.dailyTrend.size)
        assertEquals("今", metrics.dailyTrend[0].label)
        assertEquals("Gemini 4 Neon (Medium)", metrics.models[0].displayName)
        assertEquals(16, metrics.sessions.totalHumanSessions)

        val budgetResp = ProtocolJson.decodeFromString<UpdateBudgetResponseDto>("""{"weeklyBudgetTokens":100000000}""")
        assertEquals(100000000L, budgetResp.weeklyBudgetTokens)

        val sessionWithUsage = ProtocolJson.decodeFromString<SessionDetailResponse>(
            """
            {
              "session": {
                "id": "desktop_1",
                "title": "Demo",
                "source": "desktop",
                "readOnly": true,
                "usage": {
                  "inputTokens": 10000,
                  "cacheReadTokens": 90000,
                  "outputTokens": 2000,
                  "totalTokens": 102000,
                  "cacheHitRate": 0.9
                },
                "messages": []
              }
            }
            """.trimIndent()
        ).session
        assertEquals(102000L, sessionWithUsage.usage?.totalTokens)
        assertEquals(0.9, sessionWithUsage.usage?.cacheHitRate ?: 0.0, 0.0001)
    }

    @Test
    fun parsesCurrentModelCatalogWithLabelOrNameAndSwarmBoardResponses() {
        val modelsJson = """
            {
              "driver": "python-sdk",
              "defaultModel": "gemini-4-neon-medium",
              "models": [
                {
                  "id": "gemini-4-neon-xhigh",
                  "name": "Gemini 4 Neon (XHigh)",
                  "label": "Gemini 4 Neon (XHigh)",
                  "provider": "google",
                  "description": "旗舰深度推理与复杂任务"
                },
                {
                  "id": "gpt-oss-120b-medium",
                  "label": "GPT-OSS 120B (Medium)",
                  "description": "开源大模型"
                }
              ]
            }
        """.trimIndent()
        val modelsResp = ProtocolJson.decodeFromString<ModelsResponse>(modelsJson)
        assertEquals("gemini-4-neon-medium", modelsResp.defaultModel)
        assertEquals(2, modelsResp.models.size)
        assertEquals("Gemini 4 Neon (XHigh)", modelsResp.models[0].displayLabel)
        assertEquals("GPT-OSS 120B (Medium)", modelsResp.models[1].displayLabel)
        assertEquals("开源大模型", modelsResp.models[1].description)

        val swarmsJson = """
            {
              "swarms": [
                {
                  "id": "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
                  "title": "Antigravity Android Remote",
                  "goalTitle": "Fix models & add Swarm UI",
                  "goalLine": "Zero flicker + native mobile Swarm board",
                  "workingCount": 2,
                  "waitingCount": 1,
                  "killedCount": 3,
                  "totalMembers": 6,
                  "messageCount": 55,
                  "updatedAt": "2026-11-28T12:55:58.000Z",
                  "status": "active"
                }
              ]
            }
        """.trimIndent()
        val swarms = ProtocolJson.decodeFromString<SwarmListResponseDto>(swarmsJson).swarms
        assertEquals(1, swarms.size)
        assertEquals("active", swarms[0].status)
        assertEquals(2, swarms[0].workingCount)
        assertEquals(55, swarms[0].messageCount)

        val swarmDetailJson = """
            {
              "swarm": {
                "id": "d5609d5f-99e9-4945-ac84-b18e4ac0b4e4",
                "title": "Antigravity Android Remote",
                "createdAt": "2026-11-27T16:31:32Z",
                "updatedAt": "2026-11-28T12:55:58.000Z",
                "status": "active",
                "goal": {
                  "title": "Native Mobile Swarm UI",
                  "line": "View live Swarm team and message board on phone"
                },
                "threads": [
                  {
                    "id": "t-swarm-ui",
                    "title": "Mobile Swarm Board",
                    "goal": "Read-only mobile Swarm UI",
                    "tasks": ["bridge-fix", "android-fix", "fix-verifier"]
                  }
                ],
                "members": [
                  {
                    "name": "android-fix",
                    "role": "worker",
                    "model": "claude-opus-5-5-high",
                    "modelDisplayName": "Claude Opus 5.5 (High)",
                    "state": "working",
                    "killed": false,
                    "taskDescription": "Anti-flicker fixes and mobile Swarm UI",
                    "lastPostSeq": 53,
                    "lastPostTime": "2026-11-28 20:50:18"
                  }
                ],
                "messages": [
                  {
                    "seq": 55,
                    "agent": "bridge-fix",
                    "text": "@android-fix @fix-verifier @coordinator [done] Completed #49 and #52",
                    "time": "2026-11-28 20:55:58",
                    "kind": "post",
                    "isDone": true,
                    "mentions": ["@android-fix", "@fix-verifier", "@coordinator"]
                  }
                ]
              }
            }
        """.trimIndent()
        val detail = ProtocolJson.decodeFromString<SwarmDetailResponseDto>(swarmDetailJson).swarm
        assertEquals("Native Mobile Swarm UI", detail.goal?.title)
        assertEquals(listOf("bridge-fix", "android-fix", "fix-verifier"), detail.threads[0].tasks)
        assertEquals("working", detail.members[0].state)
        assertEquals("Claude Opus 5.5 (High)", detail.members[0].modelDisplayName)
        assertTrue(detail.messages[0].isDone)
        assertEquals(listOf("@android-fix", "@fix-verifier", "@coordinator"), detail.messages[0].mentions)
    }

    @Test
    fun parsesMessageAttachmentsAndTakeoverSessionResponse() {
        val detailJson = """
            {
              "session": {
                "id": "desktop_conv_img",
                "title": "Screenshot Debug",
                "source": "desktop",
                "readOnly": true,
                "messages": [
                  {
                    "id": "u_img_1",
                    "role": "user",
                    "content": "",
                    "attachments": [
                      {
                        "id": "att_1",
                        "name": "screenshot_01.png",
                        "url": "/api/desktop/media/conv_img/screenshot_01.png",
                        "mimeType": "image/png"
                      }
                    ],
                    "status": "completed"
                  }
                ]
              }
            }
        """.trimIndent()

        val session = ProtocolJson.decodeFromString<SessionDetailResponse>(detailJson).session
        assertEquals(1, session.messages.size)
        assertEquals(1, session.messages[0].attachments.size)
        val attachment = session.messages[0].attachments[0]
        assertEquals("att_1", attachment.id)
        assertEquals("screenshot_01.png", attachment.name)
        assertEquals("/api/desktop/media/conv_img/screenshot_01.png", attachment.url)
        assertEquals("image/png", attachment.mimeType)

        val takeoverJson = """
            {
              "session": {
                "id": "sess_takeover_1",
                "title": "续聊 · Screenshot Debug",
                "source": "bridge",
                "readOnly": false,
                "workspacePath": "d:\\反重力手机端",
                "model": "gemini-4-neon-medium",
                "runState": "running",
                "messages": [
                  {
                    "id": "hist_1",
                    "role": "user",
                    "content": "看看这张图",
                    "status": "completed"
                  }
                ]
              },
              "userMessageId": "msg_u_new",
              "assistantMessageId": "msg_a_new"
            }
        """.trimIndent()

        val takeover = ProtocolJson.decodeFromString<TakeoverSessionResponse>(takeoverJson)
        assertEquals("sess_takeover_1", takeover.session.id)
        assertFalse(takeover.session.readOnly)
        assertEquals("running", takeover.session.runState)
        assertEquals("msg_u_new", takeover.userMessageId)
        assertEquals("msg_a_new", takeover.assistantMessageId)
    }

    @Test
    fun parsesProjectMetadataAndUploadAttachmentModels() {
        val sessionsJson = """
            {
              "sessions": [
                {
                  "id": "desktop_p1",
                  "title": "Project Session",
                  "source": "desktop",
                  "readOnly": true,
                  "workspacePath": "D:\\比赛提交文件",
                  "projectId": "proj_abc",
                  "projectName": "比赛提交文件",
                  "runState": "idle"
                }
              ]
            }
        """.trimIndent()
        val summary = ProtocolJson.decodeFromString<SessionsListResponse>(sessionsJson).sessions.first()
        assertEquals("proj_abc", summary.projectId)
        assertEquals("比赛提交文件", summary.projectName)

        val uploadRespJson = """
            {
              "attachment": {
                "id": "up_123",
                "name": "demo_clip.mp4",
                "mimeType": "video/mp4",
                "size": 2048576,
                "kind": "video",
                "url": "/api/uploads/up_123/demo_clip.mp4"
              }
            }
        """.trimIndent()
        val uploadResp = ProtocolJson.decodeFromString<UploadAttachmentResponse>(uploadRespJson)
        assertEquals("up_123", uploadResp.attachment.id)
        assertEquals("demo_clip.mp4", uploadResp.attachment.name)
        assertEquals(2048576L, uploadResp.attachment.size)
        assertEquals("video", uploadResp.attachment.kind)
        assertEquals("video", uploadResp.attachment.resolvedKind)

        val pdfAttachment = MessageAttachmentDto(
            id = "up_pdf",
            name = "spec.pdf",
            url = "/api/uploads/up_pdf/spec.pdf",
            mimeType = "application/pdf",
            size = 4096L,
            kind = "file"
        )
        assertEquals("file", pdfAttachment.resolvedKind)

        val reqJson = ProtocolJson.encodeToString(
            SendMessageRequest.serializer(),
            SendMessageRequest(content = "请分析附件", attachments = listOf(pdfAttachment))
        )
        assertTrue(reqJson.contains("up_pdf"))
        assertTrue(reqJson.contains("spec.pdf"))
    }

    @Test
    fun parsesUsageMetricsModelGroupsAndGroupBudgetPayloads() {
        val usageJson = """
            {
              "generatedAt": "2026-11-28T16:20:00.000Z",
              "today": { "totalTokens": 2400000, "requests": 12 },
              "week": { "totalTokens": 45000000, "budgetTokens": 500000000, "budgetUsedRatio": 0.09 },
              "groups": [
                {
                  "id": "gemini",
                  "label": "Gemini 系列",
                  "week": {
                    "inputTokens": 3000000,
                    "cacheReadTokens": 27000000,
                    "outputTokens": 1000000,
                    "totalTokens": 31000000,
                    "cacheHitRate": 0.9,
                    "requests": 180,
                    "budgetTokens": 500000000,
                    "usedRatio": 0.062
                  },
                  "window5h": {
                    "inputTokens": 200000,
                    "cacheReadTokens": 1800000,
                    "outputTokens": 100000,
                    "totalTokens": 2100000,
                    "cacheHitRate": 0.9,
                    "requests": 14,
                    "budgetTokens": 100000000,
                    "usedRatio": 0.021
                  }
                },
                {
                  "id": "claude_gpt",
                  "label": "Claude / GPT 系列",
                  "week": {
                    "inputTokens": 1500000,
                    "cacheReadTokens": 12000000,
                    "outputTokens": 500000,
                    "totalTokens": 14000000,
                    "cacheHitRate": 0.8889,
                    "requests": 72,
                    "budgetTokens": 200000000,
                    "usedRatio": 0.07
                  },
                  "window5h": {
                    "inputTokens": 50000,
                    "cacheReadTokens": 250000,
                    "outputTokens": 20000,
                    "totalTokens": 320000,
                    "cacheHitRate": 0.8333,
                    "requests": 5,
                    "budgetTokens": 50000000,
                    "usedRatio": 0.0064
                  }
                }
              ]
            }
        """.trimIndent()

        val metrics = ProtocolJson.decodeFromString<UsageMetricsResponseDto>(usageJson)
        assertEquals(2, metrics.groups.size)
        val gemini = metrics.groups[0]
        assertEquals("gemini", gemini.id)
        assertEquals("Gemini 系列", gemini.label)
        assertEquals(31000000L, gemini.week.totalTokens)
        assertEquals(500000000L, gemini.week.budgetTokens)
        assertEquals(0.062, gemini.week.usedRatio, 0.0001)
        assertEquals(2100000L, gemini.window5h.totalTokens)
        assertEquals(100000000L, gemini.window5h.budgetTokens)
        assertEquals(0.021, gemini.window5h.usedRatio, 0.0001)

        val claudeGpt = metrics.groups[1]
        assertEquals("claude_gpt", claudeGpt.id)
        assertEquals("Claude / GPT 系列", claudeGpt.label)
        assertEquals(14000000L, claudeGpt.week.totalTokens)
        assertEquals(320000L, claudeGpt.window5h.totalTokens)
        assertEquals(50000000L, claudeGpt.window5h.budgetTokens)

        val reqJson = ProtocolJson.encodeToString(
            UpdateBudgetRequestDto.serializer(),
            UpdateBudgetRequestDto(
                geminiWeeklyBudget = 600_000_000L,
                gemini5hBudget = 120_000_000L,
                claudeGptWeeklyBudget = 250_000_000L,
                claudeGpt5hBudget = 60_000_000L
            )
        )
        assertFalse(reqJson.contains("weeklyBudgetTokens"))
        assertTrue(reqJson.contains("\"geminiWeeklyBudget\":600000000"))
        assertTrue(reqJson.contains("\"claudeGpt5hBudget\":60000000"))

        val resp = ProtocolJson.decodeFromString<UpdateBudgetResponseDto>(
            """{"weeklyBudgetTokens":50000000,"geminiWeeklyBudget":600000000,"gemini5hBudget":120000000,"claudeGptWeeklyBudget":250000000,"claudeGpt5hBudget":60000000}"""
        )
        assertEquals(600_000_000L, resp.geminiWeeklyBudget)
        assertEquals(120_000_000L, resp.gemini5hBudget)
        assertEquals(250_000_000L, resp.claudeGptWeeklyBudget)
        assertEquals(60_000_000L, resp.claudeGpt5hBudget)
    }
}
