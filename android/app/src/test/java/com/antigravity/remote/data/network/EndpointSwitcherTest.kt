package com.antigravity.remote.data.network

import com.antigravity.remote.data.storage.ActiveRoute
import com.antigravity.remote.data.storage.RouteMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EndpointSwitcherTest {

    private val lanUrl = "http://192.168.0.102:38472"
    private val remoteUrl = "https://swift-fox.trycloudflare.com"

    @Test
    fun autoOnWifiPicksLanWhenLanHealthCheckPasses() = runTest {
        var probedUrl: String? = null
        val resolved = EndpointSwitcher.resolveBestEndpoint(
            baseUrl = remoteUrl,
            lanBaseUrl = lanUrl,
            remoteBaseUrl = remoteUrl,
            routeMode = RouteMode.AUTO,
            isOnWifi = true,
            probeHealth = { url ->
                probedUrl = url
                true
            }
        )
        assertEquals(lanUrl, probedUrl)
        assertEquals(lanUrl, resolved.baseUrl)
        assertEquals(ActiveRoute.LAN, resolved.activeRoute)
    }

    @Test
    fun autoOnWifiFallsBackToRemoteWhenLanIsUnreachable() = runTest {
        var probeCount = 0
        val resolved = EndpointSwitcher.resolveBestEndpoint(
            baseUrl = lanUrl,
            lanBaseUrl = lanUrl,
            remoteBaseUrl = remoteUrl,
            routeMode = RouteMode.AUTO,
            isOnWifi = true,
            probeHealth = {
                probeCount++
                false
            }
        )
        assertEquals(1, probeCount)
        assertEquals(remoteUrl, resolved.baseUrl)
        assertEquals(ActiveRoute.REMOTE, resolved.activeRoute)
    }

    @Test
    fun autoOnCellularImmediatelyPicksRemoteWithoutProbingLan() = runTest {
        var probeCount = 0
        val resolved = EndpointSwitcher.resolveBestEndpoint(
            baseUrl = lanUrl,
            lanBaseUrl = lanUrl,
            remoteBaseUrl = remoteUrl,
            routeMode = RouteMode.AUTO,
            isOnWifi = false,
            probeHealth = {
                probeCount++
                true
            }
        )
        assertEquals(0, probeCount)
        assertEquals(remoteUrl, resolved.baseUrl)
        assertEquals(ActiveRoute.REMOTE, resolved.activeRoute)
    }

    @Test
    fun remoteOnlyAlwaysPicksRemoteWithoutProbingLan() = runTest {
        var probeCount = 0
        val resolved = EndpointSwitcher.resolveBestEndpoint(
            baseUrl = lanUrl,
            lanBaseUrl = lanUrl,
            remoteBaseUrl = remoteUrl,
            routeMode = RouteMode.REMOTE_ONLY,
            isOnWifi = true,
            probeHealth = {
                probeCount++
                true
            }
        )
        assertEquals(0, probeCount)
        assertEquals(remoteUrl, resolved.baseUrl)
        assertEquals(ActiveRoute.REMOTE, resolved.activeRoute)
    }

    @Test
    fun lanOnlyAlwaysPicksLanWithoutProbing() = runTest {
        var probeCount = 0
        val resolved = EndpointSwitcher.resolveBestEndpoint(
            baseUrl = remoteUrl,
            lanBaseUrl = lanUrl,
            remoteBaseUrl = remoteUrl,
            routeMode = RouteMode.LAN_ONLY,
            isOnWifi = false,
            probeHealth = {
                probeCount++
                false
            }
        )
        assertEquals(0, probeCount)
        assertEquals(lanUrl, resolved.baseUrl)
        assertEquals(ActiveRoute.LAN, resolved.activeRoute)
    }

    @Test
    fun autoOnWifiFallsBackToLanWhenLanDownAndNoRemoteConfigured() = runTest {
        val resolved = EndpointSwitcher.resolveBestEndpoint(
            baseUrl = lanUrl,
            lanBaseUrl = lanUrl,
            remoteBaseUrl = null,
            routeMode = RouteMode.AUTO,
            isOnWifi = true,
            probeHealth = { false }
        )
        assertEquals(lanUrl, resolved.baseUrl)
        assertEquals(ActiveRoute.LAN, resolved.activeRoute)
    }
}
