package com.antigravity.remote.data.network

import kotlin.math.min
import kotlin.math.pow

/**
 * Exponential backoff calculator for WebSocket reconnects.
 * Pure Kotlin for deterministic unit testing.
 */
class ReconnectBackoff(
    private val initialDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 30_000L,
    private val multiplier: Double = 2.0,
    private val jitterRatio: Double = 0.2,
    private val randomSource: () -> Double = { Math.random() }
) {
    private var attemptCount: Int = 0

    val attempts: Int
        get() = attemptCount

    fun nextDelayMs(): Long {
        val exponent = attemptCount.toDouble()
        val base = min(
            maxDelayMs.toDouble(),
            initialDelayMs.toDouble() * multiplier.pow(exponent)
        )
        attemptCount++
        if (jitterRatio <= 0.0) {
            return base.toLong().coerceAtLeast(1L)
        }
        val offset = (randomSource().coerceIn(0.0, 1.0) * 2.0 - 1.0) * jitterRatio
        val withJitter = base * (1.0 + offset)
        return withJitter.toLong().coerceIn(1L, maxDelayMs)
    }

    fun reset() {
        attemptCount = 0
    }
}
