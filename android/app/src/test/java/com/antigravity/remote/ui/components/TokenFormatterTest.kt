package com.antigravity.remote.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class TokenFormatterTest {

    @Test
    fun formatsCompactTokensForMobileDisplay() {
        assertEquals("0", TokenFormatter.formatTokens(-10))
        assertEquals("0", TokenFormatter.formatTokens(0))
        assertEquals("842", TokenFormatter.formatTokens(842))
        assertEquals("1.3K", TokenFormatter.formatTokens(1_250))
        assertEquals("42.5K", TokenFormatter.formatTokens(42_500))
        assertEquals("1.8M", TokenFormatter.formatTokens(1_840_000))
        assertEquals("50M", TokenFormatter.formatTokens(50_000_000))
        assertEquals("200.6M", TokenFormatter.formatTokens(200_600_000))
        assertEquals("1.2B", TokenFormatter.formatTokens(1_200_000_000))
    }

    @Test
    fun formatsPercentagesAndCacheHealthLabels() {
        assertEquals("86.4%", TokenFormatter.formatPercent(0.864))
        assertEquals("86%", TokenFormatter.formatPercent(0.864, decimals = 0))
        assertEquals("0.0%", TokenFormatter.formatPercent(Double.NaN))
        assertEquals("0%", TokenFormatter.formatPercent(-0.2, decimals = 0))

        assertEquals("缓存命中极佳", TokenFormatter.cacheHealthLabel(0.92))
        assertEquals("缓存命中良好", TokenFormatter.cacheHealthLabel(0.55))
        assertEquals("缓存预热中", TokenFormatter.cacheHealthLabel(0.15))
        assertEquals("暂无缓存数据", TokenFormatter.cacheHealthLabel(0.0))
    }

    @Test
    fun formatsWeeklyResetCountdowns() {
        val now = Instant.parse("2026-11-28T12:00:00Z").toEpochMilli()

        assertEquals(
            "距下周一重置还剩 2 天 4 小时",
            TokenFormatter.formatResetCountdown("2026-11-30T16:00:00Z", now)
        )
        assertEquals(
            "距下周一重置还剩 3 小时 30 分钟",
            TokenFormatter.formatResetCountdown("2026-11-28T15:30:00Z", now)
        )
        assertEquals(
            "距下周一重置不足 1 小时",
            TokenFormatter.formatResetCountdown("2026-11-28T12:40:00Z", now)
        )
        assertEquals(
            "即将重置",
            TokenFormatter.formatResetCountdown("2026-11-28T11:00:00Z", now)
        )
        assertEquals(
            "每周一 00:00 重置",
            TokenFormatter.formatResetCountdown("invalid-date", now)
        )
    }

    @Test
    fun formatsCompactResetCountdownsForDrawer() {
        val now = Instant.parse("2026-11-28T12:00:00Z").toEpochMilli()

        assertEquals("2天4时", TokenFormatter.formatShortResetCountdown("2026-11-30T16:00:00Z", now))
        assertEquals("2天", TokenFormatter.formatShortResetCountdown("2026-11-30T12:00:00Z", now))
        assertEquals("3时30分", TokenFormatter.formatShortResetCountdown("2026-11-28T15:30:00Z", now))
        assertEquals("3小时", TokenFormatter.formatShortResetCountdown("2026-11-28T15:00:00Z", now))
        assertEquals("<1小时", TokenFormatter.formatShortResetCountdown("2026-11-28T12:40:00Z", now))
        assertEquals("即将", TokenFormatter.formatShortResetCountdown("2026-11-28T11:00:00Z", now))
        assertEquals("周一", TokenFormatter.formatShortResetCountdown("invalid-date", now))
    }
}
