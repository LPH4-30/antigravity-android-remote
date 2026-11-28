package com.antigravity.remote.ui.chat

import com.antigravity.remote.data.model.SessionSummaryDto
import com.antigravity.remote.ui.components.MessageSanitizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class SessionTimeBucket(val label: String) {
    TODAY("今天"),
    YESTERDAY("昨天"),
    LAST_7_DAYS("近 7 天"),
    EARLIER("更早")
}

data class SessionTimeGroup(
    val bucket: SessionTimeBucket,
    val sessions: List<SessionSummaryDto>
)

data class SessionProjectGroup(
    val key: String,
    val projectId: String?,
    val projectName: String,
    val workspacePath: String,
    val sessions: List<SessionSummaryDto>,
    val latestActivity: Instant? = null
)

/**
 * Pure helper for Gemini-style conversation history drawer:
 * supports live keyword search, source filtering, and time-bucket grouping
 * into 今天 / 昨天 / 近 7 天 / 更早.
 */
object SessionTimeGrouper {

    internal fun filterSessions(
        sessions: List<SessionSummaryDto>,
        query: String = "",
        sourceFilter: String = "all"
    ): List<SessionSummaryDto> {
        val bySource = when (sourceFilter) {
            "bridge" -> sessions.filter { !it.readOnly }
            "desktop" -> sessions.filter { it.readOnly }
            else -> sessions
        }
        val trimmedQuery = query.trim().lowercase()
        if (trimmedQuery.isEmpty()) return bySource
        return bySource.filter { session ->
            val cleanTitle = MessageSanitizer.cleanSessionTitle(session.title).lowercase()
            val cleanPreview = MessageSanitizer.cleanPreviewText(session.lastMessagePreview).lowercase()
            val folderName = MessageSanitizer.friendlyWorkspaceName(session.workspacePath, fallback = "").lowercase()
            val projectName = session.projectName.orEmpty().lowercase()
            cleanTitle.contains(trimmedQuery) ||
                session.title.lowercase().contains(trimmedQuery) ||
                cleanPreview.contains(trimmedQuery) ||
                session.lastMessagePreview.lowercase().contains(trimmedQuery) ||
                folderName.contains(trimmedQuery) ||
                projectName.contains(trimmedQuery)
        }
    }

    fun filterAndGroup(
        sessions: List<SessionSummaryDto>,
        query: String = "",
        sourceFilter: String = "all",
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<SessionTimeGroup> {
        val matched = filterSessions(sessions, query = query, sourceFilter = sourceFilter)
        return group(matched, now = now, zoneId = zoneId)
    }

    fun group(
        sessions: List<SessionSummaryDto>,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<SessionTimeGroup> {
        if (sessions.isEmpty()) return emptyList()
        val today = now.atZone(zoneId).toLocalDate()

        val buckets = linkedMapOf<SessionTimeBucket, MutableList<SessionSummaryDto>>()
        SessionTimeBucket.entries.forEach { buckets[it] = mutableListOf() }

        sessions.forEach { session ->
            val timestamp = parseInstant(session.updatedAt) ?: parseInstant(session.createdAt)
            val bucket = classifyDate(timestamp?.atZone(zoneId)?.toLocalDate(), today)
            buckets.getValue(bucket).add(session)
        }

        return buckets.entries
            .filter { it.value.isNotEmpty() }
            .map { (bucket, list) -> SessionTimeGroup(bucket = bucket, sessions = list) }
    }

    internal fun classifyDate(date: LocalDate?, today: LocalDate): SessionTimeBucket {
        if (date == null) return SessionTimeBucket.EARLIER
        val daysAgo = ChronoUnit.DAYS.between(date, today)
        return when {
            daysAgo <= 0L -> SessionTimeBucket.TODAY
            daysAgo == 1L -> SessionTimeBucket.YESTERDAY
            daysAgo in 2L..7L -> SessionTimeBucket.LAST_7_DAYS
            else -> SessionTimeBucket.EARLIER
        }
    }

    internal fun parseInstant(raw: String?): Instant? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant() }.getOrNull()
            ?: runCatching {
                val epoch = text.toLong()
                if (epoch > 10_000_000_000L) Instant.ofEpochMilli(epoch) else Instant.ofEpochSecond(epoch)
            }.getOrNull()
    }
}

/**
 * Groups conversations by their Desktop Project (`projectName` -> fallback to
 * `friendlyWorkspaceName(workspacePath)` -> fallback `"其他会话"`), sorting projects
 * with the most recently active conversation first (and `"其他会话"` last).
 */
object SessionProjectGrouper {

    const val FALLBACK_PROJECT_NAME = "其他会话"
    private const val FALLBACK_KEY = "__other__"

    fun filterAndGroup(
        sessions: List<SessionSummaryDto>,
        query: String = "",
        sourceFilter: String = "all"
    ): List<SessionProjectGroup> {
        val matched = SessionTimeGrouper.filterSessions(
            sessions = sessions,
            query = query,
            sourceFilter = sourceFilter
        )
        return group(matched)
    }

    fun group(sessions: List<SessionSummaryDto>): List<SessionProjectGroup> {
        if (sessions.isEmpty()) return emptyList()

        val buckets = linkedMapOf<String, MutableList<SessionSummaryDto>>()
        val displayNames = mutableMapOf<String, String>()

        sessions.forEach { session ->
            val resolvedName = resolveProjectName(session)
            val key = if (resolvedName == FALLBACK_PROJECT_NAME) {
                FALLBACK_KEY
            } else {
                resolvedName.lowercase()
            }
            buckets.getOrPut(key) { mutableListOf() }.add(session)
            displayNames.putIfAbsent(key, resolvedName)
        }

        return buckets.entries.map { (key, list) ->
            val sortedSessions = list.sortedWith(
                compareByDescending<SessionSummaryDto> { activityInstant(it)?.toEpochMilli() ?: Long.MIN_VALUE }
            )
            val latest = sortedSessions.firstNotNullOfOrNull { activityInstant(it) }
            val projectId = sortedSessions.firstNotNullOfOrNull { it.projectId?.takeIf(String::isNotBlank) }
            val workspacePath = sortedSessions.firstNotNullOfOrNull { it.workspacePath.takeIf(String::isNotBlank) }.orEmpty()
            SessionProjectGroup(
                key = key,
                projectId = projectId,
                projectName = displayNames.getValue(key),
                workspacePath = workspacePath,
                sessions = sortedSessions,
                latestActivity = latest
            )
        }.sortedWith(
            compareBy<SessionProjectGroup> { it.key == FALLBACK_KEY }
                .thenByDescending { it.latestActivity?.toEpochMilli() ?: Long.MIN_VALUE }
                .thenBy { it.projectName.lowercase() }
        )
    }

    internal fun resolveProjectName(session: SessionSummaryDto): String {
        val explicit = session.projectName?.trim().orEmpty()
        if (explicit.isNotEmpty()) return explicit
        val fromWorkspace = MessageSanitizer.friendlyWorkspaceName(session.workspacePath, fallback = "").trim()
        if (fromWorkspace.isNotEmpty()) return fromWorkspace
        return FALLBACK_PROJECT_NAME
    }

    private fun activityInstant(session: SessionSummaryDto): Instant? =
        SessionTimeGrouper.parseInstant(session.updatedAt) ?: SessionTimeGrouper.parseInstant(session.createdAt)
}
