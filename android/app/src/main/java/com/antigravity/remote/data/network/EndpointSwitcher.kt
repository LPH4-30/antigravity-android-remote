package com.antigravity.remote.data.network

import com.antigravity.remote.data.storage.ActiveRoute
import com.antigravity.remote.data.storage.RouteMode

data class ResolvedEndpoint(
    val baseUrl: String,
    val activeRoute: ActiveRoute
)

/**
 * Pure, unit-testable smart endpoint selector for dual LAN + HTTPS Remote access.
 */
object EndpointSwitcher {

    const val DEFAULT_LAN_PROBE_TIMEOUT_MS = 1_500L

    suspend fun resolveBestEndpoint(
        baseUrl: String,
        lanBaseUrl: String?,
        remoteBaseUrl: String?,
        routeMode: RouteMode,
        isOnWifi: Boolean,
        probeHealth: suspend (String) -> Boolean
    ): ResolvedEndpoint {
        val lan = lanBaseUrl?.trim()?.takeIf { it.isNotEmpty() }
        val remote = remoteBaseUrl?.trim()?.takeIf { it.isNotEmpty() }

        return when (routeMode) {
            RouteMode.LAN_ONLY -> {
                val chosen = lan ?: baseUrl
                val route = if (lan != null || LanHostPolicy.isLanUrl(chosen)) {
                    ActiveRoute.LAN
                } else {
                    ActiveRoute.REMOTE
                }
                ResolvedEndpoint(baseUrl = chosen, activeRoute = route)
            }

            RouteMode.REMOTE_ONLY -> {
                val chosen = remote ?: baseUrl
                val route = if (remote != null || !LanHostPolicy.isLanUrl(chosen)) {
                    ActiveRoute.REMOTE
                } else {
                    ActiveRoute.LAN
                }
                ResolvedEndpoint(baseUrl = chosen, activeRoute = route)
            }

            RouteMode.AUTO -> {
                if (isOnWifi && lan != null) {
                    val lanHealthy = runCatching { probeHealth(lan) }.getOrDefault(false)
                    if (lanHealthy) {
                        ResolvedEndpoint(baseUrl = lan, activeRoute = ActiveRoute.LAN)
                    } else if (remote != null) {
                        ResolvedEndpoint(baseUrl = remote, activeRoute = ActiveRoute.REMOTE)
                    } else {
                        ResolvedEndpoint(baseUrl = lan, activeRoute = ActiveRoute.LAN)
                    }
                } else if (!isOnWifi && remote != null) {
                    // On cellular / non-Wi-Fi: immediately use HTTPS remote tunnel without wasting time on LAN
                    ResolvedEndpoint(baseUrl = remote, activeRoute = ActiveRoute.REMOTE)
                } else if (lan != null) {
                    ResolvedEndpoint(baseUrl = lan, activeRoute = ActiveRoute.LAN)
                } else if (remote != null) {
                    ResolvedEndpoint(baseUrl = remote, activeRoute = ActiveRoute.REMOTE)
                } else {
                    val route = if (LanHostPolicy.isLanUrl(baseUrl)) ActiveRoute.LAN else ActiveRoute.REMOTE
                    ResolvedEndpoint(baseUrl = baseUrl, activeRoute = route)
                }
            }
        }
    }
}
