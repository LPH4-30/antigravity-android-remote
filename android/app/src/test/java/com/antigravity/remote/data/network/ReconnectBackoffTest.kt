package com.antigravity.remote.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectBackoffTest {

    @Test
    fun growsExponentiallyAndCapsAtMaxDelay() {
        val backoff = ReconnectBackoff(
            initialDelayMs = 1_000L,
            maxDelayMs = 10_000L,
            multiplier = 2.0,
            jitterRatio = 0.0
        )

        assertEquals(1_000L, backoff.nextDelayMs())
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(8_000L, backoff.nextDelayMs())
        assertEquals(10_000L, backoff.nextDelayMs())
        assertEquals(10_000L, backoff.nextDelayMs())
        assertEquals(6, backoff.attempts)

        backoff.reset()
        assertEquals(0, backoff.attempts)
        assertEquals(1_000L, backoff.nextDelayMs())
    }

    @Test
    fun appliesBoundedJitterWithinExpectedRange() {
        val minJitter = ReconnectBackoff(
            initialDelayMs = 1_000L,
            maxDelayMs = 30_000L,
            jitterRatio = 0.2,
            randomSource = { 0.0 }
        )
        val maxJitter = ReconnectBackoff(
            initialDelayMs = 1_000L,
            maxDelayMs = 30_000L,
            jitterRatio = 0.2,
            randomSource = { 1.0 }
        )

        val low = minJitter.nextDelayMs()
        val high = maxJitter.nextDelayMs()
        assertEquals(800L, low)
        assertEquals(1_200L, high)
        assertTrue(low < high)
    }
}
