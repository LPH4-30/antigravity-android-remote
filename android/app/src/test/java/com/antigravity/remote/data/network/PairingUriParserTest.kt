package com.antigravity.remote.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingUriParserTest {

    @Test
    fun parsesStandardBridgePairingUriWithSeparatePort() {
        val uri = "antigravity-remote://pair?host=192.168.0.54&port=38472&code=482913"
        val result = PairingUriParser.parse(uri).getOrThrow()
        assertEquals("http://192.168.0.54:38472", result.host)
        assertEquals("482913", result.code)
        assertNull(result.remoteUrl)
    }

    @Test
    fun parsesPairingUriWithHostAndPortCombined() {
        val uri = "antigravity-remote://pair?host=10.0.2.2:38472&code=123456"
        val result = PairingUriParser.parse(uri).getOrThrow()
        assertEquals("http://10.0.2.2:38472", result.host)
        assertEquals("123456", result.code)
        assertNull(result.remoteUrl)
    }

    @Test
    fun parsesDualLanAndRemoteHttpsParam() {
        val uri = "antigravity-remote://pair?host=192.168.0.102&port=38472&remote=https%3A%2F%2Fabc-123.trycloudflare.com&code=123456"
        val result = PairingUriParser.parse(uri).getOrThrow()
        assertEquals("http://192.168.0.102:38472", result.host)
        assertEquals("https://abc-123.trycloudflare.com", result.remoteUrl)
        assertEquals("123456", result.code)
    }

    @Test
    fun parsesDirectHttpsUrlAndRemoteOnlyPairingUri() {
        val remoteOnlyUri = "antigravity-remote://pair?remote=https%3A%2F%2Fxyz.trycloudflare.com&code=654321"
        val parsed = PairingUriParser.parse(remoteOnlyUri).getOrThrow()
        assertEquals("https://xyz.trycloudflare.com", parsed.host)
        assertEquals("https://xyz.trycloudflare.com", parsed.remoteUrl)
        assertEquals("654321", parsed.code)

        val directHttps = LanHostPolicy.validateBaseUrl("https://xyz.trycloudflare.com")
        assertTrue(directHttps.isSuccess)
        assertEquals("https://xyz.trycloudflare.com", directHttps.getOrThrow())
    }

    @Test
    fun rejectsInvalidSchemeOrBadCodeOrCleartextRemote() {
        assertTrue(PairingUriParser.parse("https://example.com?host=192.168.0.54&code=123456").isFailure)
        assertTrue(PairingUriParser.parse("antigravity-remote://pair?host=192.168.0.54&code=1234").isFailure)
        assertTrue(PairingUriParser.parse("antigravity-remote://pair?code=123456").isFailure)

        val cleartextRemote = PairingUriParser.parse(
            "antigravity-remote://pair?host=192.168.0.102&port=38472&remote=http%3A%2F%2Fabc.trycloudflare.com&code=123456"
        )
        assertTrue(cleartextRemote.isFailure)
        assertEquals(LanHostPolicy.PUBLIC_CLEARTEXT_ERROR, cleartextRemote.exceptionOrNull()?.message)
    }

    @Test
    fun blocksCleartextHttpForPublicHosts() {
        assertTrue(LanHostPolicy.isLanOrLocalHost("192.168.0.54"))
        assertTrue(LanHostPolicy.isLanOrLocalHost("10.0.2.2"))
        assertTrue(LanHostPolicy.isLanOrLocalHost("172.16.5.10"))
        assertTrue(LanHostPolicy.isLanOrLocalHost("localhost"))
        assertTrue(LanHostPolicy.isLanOrLocalHost("devbox.local"))
        assertFalse(LanHostPolicy.isLanOrLocalHost("8.8.8.8"))
        assertFalse(LanHostPolicy.isLanOrLocalHost("example.com"))

        val publicCleartext = PairingUriParser.parse("antigravity-remote://pair?host=example.com&port=80&code=123456")
        assertTrue(publicCleartext.isFailure)

        val publicHttps = PairingUriParser.parse("antigravity-remote://pair?url=https%3A%2F%2Fexample.com&code=123456")
        assertTrue(publicHttps.isSuccess)
    }
}
