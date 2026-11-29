package com.antigravity.remote.data.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.antigravity.remote.MainActivity
import com.antigravity.remote.R
import com.antigravity.remote.data.model.ProtocolJson
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import com.antigravity.remote.data.model.WsApprovalRequiredPayload
import com.antigravity.remote.data.model.WsApprovalResolvedPayload
import com.antigravity.remote.data.model.WsEventEnvelope
import com.antigravity.remote.data.model.WsSessionStatePayload
import com.antigravity.remote.data.model.WsToolCallPayload
import com.antigravity.remote.data.model.WsToolResultPayload
import com.antigravity.remote.ui.chat.extractToolProgressDetail
import com.antigravity.remote.ui.chat.humanizeToolProgressHeadline
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.math.abs

/**
 * Publishes real-time task progress, command-approval alerts, and completion/error
 * notifications to the Android system notification shade.
 */
class TaskProgressNotifier(
    private val context: Context,
    private val resolveSessionTitle: (String) -> String
) {
    private val notificationManager = NotificationManagerCompat.from(context)
    private val lastProgressUpdateMs = mutableMapOf<String, Long>()
    private val stepCounts = mutableMapOf<String, Int>()
    private val activeRunningSessions = mutableSetOf<String>()
    private val lastQuota5hByGroup = mutableMapOf<String, Int>()
    private val lastQuotaWeekByGroup = mutableMapOf<String, Int>()
    private val lowQuotaAlertedKeys = mutableSetOf<String>()

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val sysManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS,
            "任务运行进度",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "在通知栏静默显示电脑端 Antigravity 任务的实时执行进度"
            setShowBadge(false)
        }

        val alertsChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "审批与任务完成提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "当需要你在手机上审批命令、或任务完成/异常时发送提醒"
            enableVibration(true)
        }

        val quotaChannel = NotificationChannel(
            CHANNEL_QUOTA,
            "剩余额度常驻提醒",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "在通知栏静默显示 Antigravity 各模型分组的剩余额度摘要"
            setShowBadge(false)
        }

        sysManager.createNotificationChannel(progressChannel)
        sysManager.createNotificationChannel(alertsChannel)
        sysManager.createNotificationChannel(quotaChannel)
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return notificationManager.areNotificationsEnabled()
    }

    private fun openAppPendingIntent(requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    private fun progressNotifId(sessionId: String): Int =
        10_000 + (abs(sessionId.hashCode()) % 10_000)

    private fun alertNotifId(sessionId: String): Int =
        20_000 + (abs(sessionId.hashCode()) % 10_000)

    fun handleEvent(event: WsEventEnvelope) {
        val sessionId = event.sessionId ?: return
        if (!canNotify()) return

        when (event.type) {
            "session.state" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsSessionStatePayload>(event.payload)
                }.getOrNull() ?: return
                val state = payload.runState.lowercase()
                val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                when (state) {
                    "running" -> {
                        activeRunningSessions.add(sessionId)
                        stepCounts.putIfAbsent(sessionId, 0)
                        showOngoingProgress(
                            sessionId = sessionId,
                            title = title,
                            text = payload.summary?.takeIf { it.isNotBlank() } ?: "任务正在电脑端运行…",
                            force = true
                        )
                    }
                    "paused" -> {
                        activeRunningSessions.add(sessionId)
                        showOngoingProgress(
                            sessionId = sessionId,
                            title = title,
                            text = "任务已暂停 · 点击返回 App 可随时继续",
                            force = true,
                            paused = true
                        )
                    }
                    "cancelling" -> {
                        showOngoingProgress(
                            sessionId = sessionId,
                            title = title,
                            text = "正在中止任务…",
                            force = true
                        )
                    }
                    "completed", "idle", "error" -> {
                        val wasRunning = activeRunningSessions.remove(sessionId)
                        val steps = stepCounts.remove(sessionId) ?: 0
                        lastProgressUpdateMs.remove(sessionId)
                        notificationManager.cancel(progressNotifId(sessionId))
                        if (wasRunning) {
                            val isError = state == "error"
                            val alertTitle = if (isError) "任务执行异常 · $title" else "任务已完成 · $title"
                            val alertText = when {
                                isError -> payload.error?.takeIf { it.isNotBlank() } ?: "请打开 App 查看详情"
                                steps > 0 -> "共执行 $steps 步，点击返回查看结果"
                                else -> "电脑端已回复，点击返回查看结果"
                            }
                            showAlertNotification(
                                sessionId = sessionId,
                                title = alertTitle,
                                text = alertText,
                                ongoing = false
                            )
                        }
                    }
                }
            }

            "session.thinking" -> {
                activeRunningSessions.add(sessionId)
                val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                showOngoingProgress(
                    sessionId = sessionId,
                    title = title,
                    text = "正在深度思考与规划…",
                    force = false
                )
            }

            "session.tool_call" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsToolCallPayload>(event.payload)
                }.getOrNull() ?: return
                activeRunningSessions.add(sessionId)
                val step = (stepCounts[sessionId] ?: 0) + 1
                val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                val headline = humanizeToolProgressHeadline(payload.name)
                val detail = extractToolProgressDetail(payload.args)
                val body = if (detail.isNotBlank()) "第 $step 步 · $headline：$detail" else "第 $step 步 · $headline"
                showOngoingProgress(
                    sessionId = sessionId,
                    title = title,
                    text = body,
                    force = true
                )
            }

            "session.tool_result" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsToolResultPayload>(event.payload)
                }.getOrNull() ?: return
                activeRunningSessions.add(sessionId)
                val completed = (stepCounts[sessionId] ?: 0) + 1
                stepCounts[sessionId] = completed
                val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                showOngoingProgress(
                    sessionId = sessionId,
                    title = title,
                    text = "已完成第 $completed 步（${humanizeToolProgressHeadline(payload.name)}）",
                    force = false
                )
            }

            "session.delta" -> {
                activeRunningSessions.add(sessionId)
                val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                showOngoingProgress(
                    sessionId = sessionId,
                    title = title,
                    text = "正在生成回复…",
                    force = false
                )
            }

            "session.approval_required" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsApprovalRequiredPayload>(event.payload)
                }.getOrNull() ?: return
                activeRunningSessions.add(sessionId)
                val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                val cmd = payload.approval.command.ifBlank { payload.approval.toolName }
                showOngoingProgress(
                    sessionId = sessionId,
                    title = title,
                    text = "等待你审批终端命令：$cmd",
                    force = true
                )
                showAlertNotification(
                    sessionId = sessionId,
                    title = "需要审批终端命令 · $title",
                    text = cmd,
                    ongoing = true
                )
            }

            "session.approval_resolved" -> {
                val payload = runCatching {
                    ProtocolJson.decodeFromJsonElement<WsApprovalResolvedPayload>(event.payload)
                }.getOrNull() ?: return
                notificationManager.cancel(alertNotifId(sessionId))
                if (payload.decision != "cancelled") {
                    val title = resolveSessionTitle(sessionId).ifBlank { "Antigravity 任务" }
                    showOngoingProgress(
                        sessionId = sessionId,
                        title = title,
                        text = if (payload.decision == "allow") "已允许命令，继续执行中…" else "已拒绝命令，等待 AI 调整…",
                        force = true
                    )
                }
            }
        }
    }

    private fun showOngoingProgress(
        sessionId: String,
        title: String,
        text: String,
        force: Boolean,
        paused: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val last = lastProgressUpdateMs[sessionId] ?: 0L
        if (!force && now - last < PROGRESS_THROTTLE_MS) return
        lastProgressUpdateMs[sessionId] = now

        val notifId = progressNotifId(sessionId)
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent(notifId))
        if (!paused) {
            builder.setProgress(0, 0, true)
        }
        val notification = builder.build()

        runCatching { notificationManager.notify(notifId, notification) }
    }

    private fun showAlertNotification(
        sessionId: String,
        title: String,
        text: String,
        ongoing: Boolean
    ) {
        val notifId = alertNotifId(sessionId)
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(!ongoing)
            .setOngoing(ongoing)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openAppPendingIntent(notifId))
            .build()

        runCatching { notificationManager.notify(notifId, notification) }
    }

    fun clearQuotaSummaryNotification() {
        runCatching { notificationManager.cancel(QUOTA_NOTIF_ID) }
        runCatching { notificationManager.cancel(QUOTA_NOTIF_GEMINI_ID) }
        runCatching { notificationManager.cancel(QUOTA_NOTIF_CLAUDE_ID) }
    }

    fun updateQuotaSummaryNotification(metrics: UsageMetricsResponseDto?, enabled: Boolean) {
        if (metrics != null) {
            checkAndNotifyQuotaTransitions(metrics, alertsAllowed = enabled)
        }
        if (!enabled || metrics == null || !canNotify()) {
            clearQuotaSummaryNotification()
            return
        }

        // Remove legacy single notification id so there are no duplicate cards
        runCatching { notificationManager.cancel(QUOTA_NOTIF_ID) }

        val external = metrics.externalQuota
        val isLive = external != null && external.available && external.groups.isNotEmpty()
        val creditsText = external?.aiCredits?.let {
            val formatted = if (it % 1.0 == 0.0) it.toInt().toString() else String.format("%.1f", it)
            "AI 积分：$formatted"
        }

        data class QuotaPoolCard(
            val notifId: Int,
            val label: String,
            val pct5h: Int,
            val pctWeek: Int,
            val reset5h: String,
            val resetWeek: String,
            val isLive: Boolean
        )

        val cards: List<QuotaPoolCard> = if (isLive) {
            external!!.groups.mapNotNull { g ->
                val notifId = when (g.id) {
                    "gemini" -> QUOTA_NOTIF_GEMINI_ID
                    "claude_gpt" -> QUOTA_NOTIF_CLAUDE_ID
                    else -> QUOTA_NOTIF_ID + abs(g.id.hashCode() % 50)
                }
                val p5 = (g.window5h?.remainingPercent ?: g.weekly?.remainingPercent ?: 0.0).toInt().coerceIn(0, 100)
                val pw = (g.weekly?.remainingPercent ?: g.window5h?.remainingPercent ?: 0.0).toInt().coerceIn(0, 100)
                QuotaPoolCard(
                    notifId = notifId,
                    label = shortGroupName(g.id, g.label),
                    pct5h = p5,
                    pctWeek = pw,
                    reset5h = formatShortReset(g.window5h?.resetAt),
                    resetWeek = formatShortReset(g.weekly?.resetAt),
                    isLive = true
                )
            }
        } else {
            metrics.groups.map { g ->
                val notifId = when (g.id) {
                    "gemini" -> QUOTA_NOTIF_GEMINI_ID
                    "claude_gpt" -> QUOTA_NOTIF_CLAUDE_ID
                    else -> QUOTA_NOTIF_ID + abs(g.id.hashCode() % 50)
                }
                val p5 = ((1.0 - g.window5h.usedRatio).coerceIn(0.0, 1.0) * 100.0).toInt()
                val pw = ((1.0 - g.week.usedRatio).coerceIn(0.0, 1.0) * 100.0).toInt()
                QuotaPoolCard(
                    notifId = notifId,
                    label = shortGroupName(g.id, g.label),
                    pct5h = p5,
                    pctWeek = pw,
                    reset5h = "",
                    resetWeek = formatShortReset(metrics.week.weekResetAt),
                    isLive = false
                )
            }
        }

        val activeIds = cards.map { it.notifId }.toSet()
        if (QUOTA_NOTIF_GEMINI_ID !in activeIds) runCatching { notificationManager.cancel(QUOTA_NOTIF_GEMINI_ID) }
        if (QUOTA_NOTIF_CLAUDE_ID !in activeIds) runCatching { notificationManager.cancel(QUOTA_NOTIF_CLAUDE_ID) }

        cards.forEachIndexed { idx, card ->
            val modePrefix = if (card.isLive) "" else "估算 "
            val title = "${card.label} · ${modePrefix}5小时 ${card.pct5h}% · 周 ${card.pctWeek}%"
            val compactText = buildString {
                if (card.reset5h.isNotBlank()) {
                    append("5小时刷新 ${card.reset5h}")
                } else if (card.resetWeek.isNotBlank()) {
                    append("周刷新 ${card.resetWeek}")
                } else {
                    append(if (card.isLive) "实时剩余额度" else "本机估算额度")
                }
            }
            val expandedText = buildString {
                append("5 小时限额剩余：${card.pct5h}%")
                if (card.reset5h.isNotBlank()) append("（刷新 ${card.reset5h}）")
                append("\n周限额剩余：${card.pctWeek}%")
                if (card.resetWeek.isNotBlank()) append("（刷新 ${card.resetWeek}）")
                if (idx == 0 && !creditsText.isNullOrBlank()) {
                    append("\n$creditsText")
                }
            }

            val notification = NotificationCompat.Builder(context, CHANNEL_QUOTA)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(compactText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
                .setProgress(100, card.pct5h, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(openAppPendingIntent(card.notifId))
                .build()

            runCatching { notificationManager.notify(card.notifId, notification) }
        }
    }

    private fun checkAndNotifyQuotaTransitions(metrics: UsageMetricsResponseDto, alertsAllowed: Boolean) {
        val external = metrics.externalQuota?.takeIf { it.available && it.groups.isNotEmpty() }
        val snapshots = if (external != null) {
            external.groups.map { g ->
                Triple(
                    shortGroupName(g.id, g.label),
                    g.id to g.window5h?.remainingPercent?.toInt()?.coerceIn(0, 100),
                    g.weekly?.remainingPercent?.toInt()?.coerceIn(0, 100)
                )
            }
        } else {
            metrics.groups.map { g ->
                val rem5h = ((1.0 - g.window5h.usedRatio).coerceIn(0.0, 1.0) * 100.0).toInt()
                val remWeek = ((1.0 - g.week.usedRatio).coerceIn(0.0, 1.0) * 100.0).toInt()
                Triple(shortGroupName(g.id, g.label), g.id to rem5h, remWeek)
            }
        }

        for ((label, idAnd5h, curWeek) in snapshots) {
            val (groupId, cur5h) = idAnd5h
            if (cur5h != null) {
                val prev5h = lastQuota5hByGroup[groupId]
                lastQuota5hByGroup[groupId] = cur5h
                val key5h = "${groupId}_5h"
                if (prev5h != null && alertsAllowed && canNotify()) {
                    if ((prev5h <= 75 && cur5h - prev5h >= 15) || (prev5h < 85 && cur5h >= 95)) {
                        lowQuotaAlertedKeys.remove(key5h)
                        showQuotaTransitionAlert(
                            notifId = QUOTA_ALERT_BASE_ID + abs(key5h.hashCode() % 1000),
                            title = "$label 5 小时额度已重置",
                            text = "当前剩余已刷新至 ${cur5h}%，可以继续顺畅使用了。"
                        )
                    } else if (prev5h > LOW_QUOTA_THRESHOLD && cur5h <= LOW_QUOTA_THRESHOLD && lowQuotaAlertedKeys.add(key5h)) {
                        showQuotaTransitionAlert(
                            notifId = QUOTA_ALERT_BASE_ID + abs(key5h.hashCode() % 1000),
                            title = "$label 5 小时额度偏低",
                            text = "当前仅剩 ${cur5h}%，建议关注刷新时间或切换模型分组。"
                        )
                    }
                }
                if (cur5h > LOW_QUOTA_RECOVER_THRESHOLD) {
                    lowQuotaAlertedKeys.remove(key5h)
                }
            }

            if (curWeek != null) {
                val prevWeek = lastQuotaWeekByGroup[groupId]
                lastQuotaWeekByGroup[groupId] = curWeek
                val keyWeek = "${groupId}_week"
                if (prevWeek != null && alertsAllowed && canNotify()) {
                    if ((prevWeek <= 75 && curWeek - prevWeek >= 15) || (prevWeek < 85 && curWeek >= 95)) {
                        lowQuotaAlertedKeys.remove(keyWeek)
                        showQuotaTransitionAlert(
                            notifId = QUOTA_ALERT_BASE_ID + abs(keyWeek.hashCode() % 1000),
                            title = "$label 每周额度已重置",
                            text = "本周剩余额度已刷新至 ${curWeek}%。"
                        )
                    } else if (prevWeek > LOW_QUOTA_THRESHOLD && curWeek <= LOW_QUOTA_THRESHOLD && lowQuotaAlertedKeys.add(keyWeek)) {
                        showQuotaTransitionAlert(
                            notifId = QUOTA_ALERT_BASE_ID + abs(keyWeek.hashCode() % 1000),
                            title = "$label 每周额度即将见底",
                            text = "本周仅剩 ${curWeek}%，请注意合理分配使用。"
                        )
                    }
                }
                if (curWeek > LOW_QUOTA_RECOVER_THRESHOLD) {
                    lowQuotaAlertedKeys.remove(keyWeek)
                }
            }
        }
    }

    private fun showQuotaTransitionAlert(notifId: Int, title: String, text: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openAppPendingIntent(notifId))
            .build()
        runCatching { notificationManager.notify(notifId, notification) }
    }

    private fun shortGroupName(id: String, label: String): String = when (id) {
        "gemini" -> "Gemini"
        "claude_gpt" -> "Claude/GPT"
        else -> label.ifBlank { id }
    }

    private fun formatShortReset(iso: String?): String {
        val trimmed = iso?.trim().orEmpty()
        if (trimmed.length >= 16 && trimmed[4] == '-' && trimmed[7] == '-') {
            return "${trimmed.substring(5, 10)} ${trimmed.substring(11, 16)}"
        }
        return trimmed
    }

    companion object {
        const val CHANNEL_PROGRESS = "antigravity_task_progress"
        const val CHANNEL_ALERTS = "antigravity_task_alerts"
        const val CHANNEL_QUOTA = "antigravity_quota_summary"
        private const val QUOTA_NOTIF_ID = 49001
        private const val QUOTA_NOTIF_GEMINI_ID = 49002
        private const val QUOTA_NOTIF_CLAUDE_ID = 49003
        private const val QUOTA_ALERT_BASE_ID = 49100
        private const val LOW_QUOTA_THRESHOLD = 15
        private const val LOW_QUOTA_RECOVER_THRESHOLD = 25
        private const val PROGRESS_THROTTLE_MS = 900L
    }
}
