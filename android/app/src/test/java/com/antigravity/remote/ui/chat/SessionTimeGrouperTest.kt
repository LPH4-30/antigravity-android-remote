package com.antigravity.remote.ui.chat

import com.antigravity.remote.data.model.SessionSummaryDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class SessionTimeGrouperTest {

    private val now = Instant.parse("2026-11-28T14:00:00Z")
    private val utc = ZoneOffset.UTC

    private fun session(
        id: String,
        title: String,
        updatedAt: String?,
        readOnly: Boolean = false,
        preview: String = ""
    ) = SessionSummaryDto(
        id = id,
        title = title,
        source = if (readOnly) "desktop" else "bridge",
        readOnly = readOnly,
        workspacePath = "d:\\反重力手机端",
        updatedAt = updatedAt,
        lastMessagePreview = preview
    )

    @Test
    fun groupsSessionsIntoTodayYesterdayLast7DaysAndEarlier() {
        val sessions = listOf(
            session("s_today", "Fix drawer gesture", "2026-11-28T10:30:00Z"),
            session("s_yesterday", "Add swarm graph", "2026-11-27T18:00:00Z"),
            session("s_5days", "Setup HTTPS tunnel", "2026-11-23T09:00:00Z"),
            session("s_old", "Initial pairing flow", "2026-11-01T12:00:00Z"),
            session("s_null", "Legacy conversation", null)
        )

        val groups = SessionTimeGrouper.group(sessions, now = now, zoneId = utc)
        assertEquals(
            listOf(
                SessionTimeBucket.TODAY,
                SessionTimeBucket.YESTERDAY,
                SessionTimeBucket.LAST_7_DAYS,
                SessionTimeBucket.EARLIER
            ),
            groups.map { it.bucket }
        )
        assertEquals(listOf("s_today"), groups[0].sessions.map { it.id })
        assertEquals(listOf("s_yesterday"), groups[1].sessions.map { it.id })
        assertEquals(listOf("s_5days"), groups[2].sessions.map { it.id })
        assertEquals(listOf("s_old", "s_null"), groups[3].sessions.map { it.id })
    }

    @Test
    fun filtersBySearchQueryAndSourceFilter() {
        val sessions = listOf(
            session("s1", "Swarm Graph Canvas", "2026-11-28T11:00:00Z", readOnly = false, preview = "hex honeycomb"),
            session("s2", "Desktop Refactor", "2026-11-28T09:00:00Z", readOnly = true, preview = "swarm board sync"),
            session("s3", "Unrelated Chat", "2026-11-26T08:00:00Z", readOnly = false, preview = "hello world")
        )

        // Search matches both title (s1) and preview (s2)
        val searchAll = SessionTimeGrouper.filterAndGroup(
            sessions = sessions,
            query = "swarm",
            sourceFilter = "all",
            now = now,
            zoneId = utc
        )
        assertEquals(1, searchAll.size)
        assertEquals(listOf("s1", "s2"), searchAll[0].sessions.map { it.id })

        // Source filter "desktop" narrows to readOnly = true
        val desktopOnly = SessionTimeGrouper.filterAndGroup(
            sessions = sessions,
            query = "swarm",
            sourceFilter = "desktop",
            now = now,
            zoneId = utc
        )
        assertEquals(1, desktopOnly.size)
        assertEquals(listOf("s2"), desktopOnly[0].sessions.map { it.id })

        // No matches returns empty list
        val empty = SessionTimeGrouper.filterAndGroup(
            sessions = sessions,
            query = "nonexistent-keyword",
            now = now,
            zoneId = utc
        )
        assertTrue(empty.isEmpty())
    }

    @Test
    fun groupsSessionsByDesktopProjectWithFallbackAndSortsMostRecentFirst() {
        val sessions = listOf(
            SessionSummaryDto(
                id = "s_old_proj",
                title = "Old task",
                source = "desktop",
                readOnly = true,
                workspacePath = "D:\\比赛提交文件",
                projectId = "proj_submit",
                projectName = "比赛提交文件",
                updatedAt = "2026-11-27T10:00:00Z"
            ),
            SessionSummaryDto(
                id = "s_fallback_ws",
                title = "Workspace fallback",
                source = "bridge",
                readOnly = false,
                workspacePath = "D:\\反重力手机端",
                projectId = null,
                projectName = null,
                updatedAt = "2026-11-28T13:30:00Z"
            ),
            SessionSummaryDto(
                id = "s_named_same_proj",
                title = "Named same project",
                source = "desktop",
                readOnly = true,
                workspacePath = "D:\\反重力手机端",
                projectId = "proj_mobile",
                projectName = "反重力手机端",
                updatedAt = "2026-11-28T11:00:00Z"
            ),
            SessionSummaryDto(
                id = "s_no_project",
                title = "Orphan chat",
                source = "desktop",
                readOnly = true,
                workspacePath = "",
                projectId = null,
                projectName = null,
                updatedAt = "2026-11-28T14:00:00Z"
            )
        )

        val groups = SessionProjectGrouper.group(sessions)
        assertEquals(
            listOf("反重力手机端", "比赛提交文件", SessionProjectGrouper.FALLBACK_PROJECT_NAME),
            groups.map { it.projectName }
        )
        // 反重力手机端 merges desktop + bridge sessions and keeps newest session first
        assertEquals(listOf("s_fallback_ws", "s_named_same_proj"), groups[0].sessions.map { it.id })
        assertEquals("proj_mobile", groups[0].projectId)
        assertEquals("D:\\反重力手机端", groups[0].workspacePath)
        assertEquals(listOf("s_old_proj"), groups[1].sessions.map { it.id })
        assertEquals(listOf("s_no_project"), groups[2].sessions.map { it.id })

        // Project name is searchable & respects source filter
        val filtered = SessionProjectGrouper.filterAndGroup(
            sessions = sessions,
            query = "比赛提交",
            sourceFilter = "desktop"
        )
        assertEquals(1, filtered.size)
        assertEquals("比赛提交文件", filtered[0].projectName)
    }
}
