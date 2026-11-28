package com.antigravity.remote.ui.components

import com.antigravity.remote.data.model.GroupQuotaWindowDto
import com.antigravity.remote.data.model.ModelGroupUsageDto
import com.antigravity.remote.data.model.UsageMetricsResponseDto
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Concise mobile-first formatter for token counts, cache hit rates, and weekly quota countdowns.
 */
object TokenFormatter {

    fun formatTokens(count: Long): String {
        if (count <= 0L) return "0"
        return when {
            count >= 1_000_000_000L -> formatCompact(count / 1_000_000_000.0, "B")
            count >= 1_000_000L -> formatCompact(count / 1_000_000.0, "M")
            count >= 1_000L -> formatCompact(count / 1_000.0, "K")
            else -> count.toString()
        }
    }

    private fun formatCompact(value: Double, suffix: String): String {
        val roundedTenths = (value * 10.0).roundToLong()
        return if (roundedTenths % 10L == 0L) {
            "${roundedTenths / 10L}$suffix"
        } else {
            String.format(Locale.US, "%.1f%s", roundedTenths / 10.0, suffix)
        }
    }

    fun formatPercent(ratio: Double, decimals: Int = 1): String {
        val safe = if (ratio.isFinite()) ratio.coerceAtLeast(0.0) else 0.0
        val pct = safe * 100.0
        return if (decimals <= 0) {
            "${pct.roundToLong()}%"
        } else {
            String.format(Locale.US, "%.${decimals}f%%", pct)
        }
    }

    fun formatResetCountdown(
        weekResetAtIso: String,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): String {
        if (weekResetAtIso.isBlank()) return "每周一 00:00 重置"
        val resetInstant = runCatching { Instant.parse(weekResetAtIso) }.getOrNull()
            ?: return "每周一 00:00 重置"
        val diffSeconds = (resetInstant.toEpochMilli() - nowEpochMillis) / 1000L
        if (diffSeconds <= 0L) return "即将重置"

        val totalMinutes = diffSeconds / 60L
        val days = totalMinutes / (60L * 24L)
        val hours = (totalMinutes % (60L * 24L)) / 60L
        val minutes = totalMinutes % 60L

        return when {
            days > 0L -> "距下周一重置还剩 ${days} 天 ${hours} 小时"
            hours > 0L -> "距下周一重置还剩 ${hours} 小时 ${minutes} 分钟"
            else -> "距下周一重置不足 1 小时"
        }
    }

    fun formatShortResetCountdown(
        weekResetAtIso: String,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): String {
        if (weekResetAtIso.isBlank()) return "周一"
        val resetInstant = runCatching { Instant.parse(weekResetAtIso) }.getOrNull()
            ?: return "周一"
        val diffSeconds = (resetInstant.toEpochMilli() - nowEpochMillis) / 1000L
        if (diffSeconds <= 0L) return "即将"

        val totalMinutes = diffSeconds / 60L
        val days = totalMinutes / (60L * 24L)
        val hours = (totalMinutes % (60L * 24L)) / 60L
        val minutes = totalMinutes % 60L

        return when {
            days > 0L && hours > 0L -> "${days}天${hours}时"
            days > 0L -> "${days}天"
            hours > 0L && minutes > 0L -> "${hours}时${minutes}分"
            hours > 0L -> "${hours}小时"
            else -> "<1小时"
        }
    }

    fun cacheHealthLabel(hitRate: Double): String = when {
        hitRate >= 0.75 -> "缓存命中极佳"
        hitRate >= 0.45 -> "缓存命中良好"
        hitRate > 0.0 -> "缓存预热中"
        else -> "暂无缓存数据"
    }

    const val DEFAULT_GEMINI_WEEK_BUDGET = 500_000_000L
    const val DEFAULT_GEMINI_5H_BUDGET = 100_000_000L
    const val DEFAULT_CLAUDE_GPT_WEEK_BUDGET = 200_000_000L
    const val DEFAULT_CLAUDE_GPT_5H_BUDGET = 50_000_000L

    private val CLAUDE_GPT_REGEX = Regex("claude|gpt", RegexOption.IGNORE_CASE)

    /**
     * Returns the bridge-supplied 2-group breakdown (`gemini` + `claude_gpt`),
     * or synthesizes a clean fallback from `models` when talking to an older bridge.
     */
    fun resolveModelGroups(metrics: UsageMetricsResponseDto): List<ModelGroupUsageDto> {
        if (metrics.groups.isNotEmpty()) return metrics.groups

        var geminiTokens = 0L
        var geminiReqs = 0
        var claudeTokens = 0L
        var claudeReqs = 0
        metrics.models.forEach { m ->
            val key = "${m.model} ${m.displayName}"
            if (CLAUDE_GPT_REGEX.containsMatchIn(key)) {
                claudeTokens += m.totalTokens
                claudeReqs += m.requests
            } else {
                geminiTokens += m.totalTokens
                geminiReqs += m.requests
            }
        }
        return listOf(
            ModelGroupUsageDto(
                id = "gemini",
                label = "Gemini 系列",
                week = GroupQuotaWindowDto(
                    totalTokens = geminiTokens,
                    requests = geminiReqs,
                    budgetTokens = DEFAULT_GEMINI_WEEK_BUDGET,
                    usedRatio = geminiTokens.toDouble() / DEFAULT_GEMINI_WEEK_BUDGET.toDouble()
                ),
                window5h = GroupQuotaWindowDto(
                    budgetTokens = DEFAULT_GEMINI_5H_BUDGET,
                    usedRatio = 0.0
                )
            ),
            ModelGroupUsageDto(
                id = "claude_gpt",
                label = "Claude / GPT 系列",
                week = GroupQuotaWindowDto(
                    totalTokens = claudeTokens,
                    requests = claudeReqs,
                    budgetTokens = DEFAULT_CLAUDE_GPT_WEEK_BUDGET,
                    usedRatio = claudeTokens.toDouble() / DEFAULT_CLAUDE_GPT_WEEK_BUDGET.toDouble()
                ),
                window5h = GroupQuotaWindowDto(
                    budgetTokens = DEFAULT_CLAUDE_GPT_5H_BUDGET,
                    usedRatio = 0.0
                )
            )
        )
    }
}
