package com.antigravity.remote.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanHostPolicyTest {

    @Test
    fun allowsCleartextHttpStrictlyForLanAndLoopback() {
        val allowed = listOf(
            "192.168.0.102:38472" to "http://192.168.0.102:38472",
            "http://10.0.2.2:38472" to "http://10.0.2.2:38472",
            "http://172.16.10.5:38472" to "http://172.16.10.5:38472",
            "127.0.0.1:38472" to "http://127.0.0.1:38472",
            "localhost:38472" to "http://localhost:38472"
        )
        for ((input, expected) in allowed) {
            val res = LanHostPolicy.validateBaseUrl(input)
            assertTrue("Expected $input to be allowed", res.isSuccess)
            assertEquals(expected, res.getOrThrow())
            assertTrue(LanHostPolicy.isLanUrl(expected))
        }
    }

    @Test
    fun allowsPublicHostsOverHttps() {
        val tunnel = LanHostPolicy.validateBaseUrl("https://swift-fox.trycloudflare.com/")
        assertTrue(tunnel.isSuccess)
        assertEquals("https://swift-fox.trycloudflare.com", tunnel.getOrThrow())
        assertFalse(LanHostPolicy.isLanUrl(tunnel.getOrThrow()))

        val custom = LanHostPolicy.validateRemoteHttpsUrl("https://bridge.example.com:8443")
        assertTrue(custom.isSuccess)
        assertEquals("https://bridge.example.com:8443", custom.getOrThrow())
    }

    @Test
    fun rejectsCleartextHttpForPublicHostsWithClearChineseError() {
        val blocked = listOf(
            "http://swift-fox.trycloudflare.com",
            "http://example.com:38472",
            "example.com",
            "8.8.8.8:38472"
        )
        for (input in blocked) {
            val res = LanHostPolicy.validateBaseUrl(input)
            assertTrue("Expected $input to be rejected", res.isFailure)
            assertEquals(LanHostPolicy.PUBLIC_CLEARTEXT_ERROR, res.exceptionOrNull()?.message)
        }

        val remoteHttp = LanHostPolicy.validateRemoteHttpsUrl("http://192.168.0.102:38472")
        assertTrue(remoteHttp.isFailure)
        assertEquals(LanHostPolicy.PUBLIC_CLEARTEXT_ERROR, remoteHttp.exceptionOrNull()?.message)
    }

    @Test
    fun convertsHttpAndHttpsToWsAndWssCleanly() {
        assertEquals(
            "wss://swift-fox.trycloudflare.com/ws",
            LanHostPolicy.toWebSocketUrl("https://swift-fox.trycloudflare.com")
        )
        assertEquals(
            "ws://192.168.0.102:38472/ws",
            LanHostPolicy.toWebSocketUrl("http://192.168.0.102:38472/")
        )
    }
}
