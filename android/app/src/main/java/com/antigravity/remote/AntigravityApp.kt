package com.antigravity.remote

import android.app.Application
import android.content.Context
import com.antigravity.remote.data.network.BridgeApiClient
import com.antigravity.remote.data.network.BridgeWebSocketClient
import com.antigravity.remote.data.network.EndpointSwitcher
import com.antigravity.remote.data.network.LanHostPolicy
import com.antigravity.remote.data.network.NetworkMonitor
import com.antigravity.remote.data.network.OkHttpBridgeApiClient
import com.antigravity.remote.data.network.OkHttpBridgeWebSocketClient
import com.antigravity.remote.data.notifications.TaskProgressNotifier
import com.antigravity.remote.data.storage.ActiveRoute
import com.antigravity.remote.data.storage.CredentialsStore
import com.antigravity.remote.data.storage.EncryptedCredentialsStore
import com.antigravity.remote.data.storage.RouteMode
import com.antigravity.remote.ui.chat.ChatViewModel
import com.antigravity.remote.ui.components.ConnectionStatus
import com.antigravity.remote.ui.monitor.MonitorViewModel
import com.antigravity.remote.ui.pairing.PairingViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var switchJob: Job? = null
    private var lastSyncedConnectionBaseUrl: String? = null
    private var lastForegroundHandledAtMs: Long = 0L

    val credentialsStore: CredentialsStore = EncryptedCredentialsStore(context)
    val apiClient: BridgeApiClient = OkHttpBridgeApiClient()
    val wsClient: BridgeWebSocketClient = OkHttpBridgeWebSocketClient()
    val networkMonitor: NetworkMonitor = NetworkMonitor(context, appScope)

    val pairingViewModel: PairingViewModel = PairingViewModel(apiClient, credentialsStore)
    val chatViewModel: ChatViewModel = ChatViewModel(apiClient, wsClient, credentialsStore)
    val monitorViewModel: MonitorViewModel = MonitorViewModel(apiClient, wsClient, credentialsStore)
    val taskProgressNotifier: TaskProgressNotifier = TaskProgressNotifier(context) { sessionId ->
        val state = chatViewModel.uiState.value
        val matched = state.activeSession?.takeIf { it.id == sessionId }?.title
            ?: state.sessions.firstOrNull { it.id == sessionId }?.title
        matched?.takeIf { it.isNotBlank() } ?: "Antigravity 任务"
    }

    private val _activeRoute = MutableStateFlow(inferInitialActiveRoute())
    val activeRoute: StateFlow<ActiveRoute> = _activeRoute.asStateFlow()

    init {
        // Mirror live WebSocket task progress & approval events to Android system notifications
        appScope.launch {
            wsClient.events.collect { event ->
                taskProgressNotifier.handleEvent(event)
            }
        }

        // Keep optional persistent quota summary notification synchronized with latest usage metrics
        appScope.launch {
            combine(
                monitorViewModel.uiState,
                credentialsStore.quotaNotificationEnabled
            ) { monitorState, enabled ->
                monitorState.usageMetrics to enabled
            }.collect { (metrics, enabled) ->
                taskProgressNotifier.updateQuotaSummaryNotification(metrics, enabled)
            }
        }

        // React to Android Wi-Fi <-> 5G / AP changes and auto-switch + reconnect cleanly
        appScope.launch {
            networkMonitor.networkChanges.collect {
                if (credentialsStore.credentials.value != null) {
                    resolveAndConnect(reason = "network_change", forceReconnect = true)
                }
            }
        }

        // Whenever WebSocket becomes CONNECTED, silently sync latest remote/LAN URLs from /api/server/info
        appScope.launch {
            wsClient.connectionState.collect { wsState ->
                if (wsState.status == ConnectionStatus.CONNECTED) {
                    val creds = credentialsStore.credentials.value ?: return@collect
                    if (lastSyncedConnectionBaseUrl != creds.baseUrl) {
                        lastSyncedConnectionBaseUrl = creds.baseUrl
                        syncServerInfoSilently(creds.baseUrl, creds.token)
                    }
                } else if (wsState.status == ConnectionStatus.DISCONNECTED) {
                    lastSyncedConnectionBaseUrl = null
                }
            }
        }
    }

    private fun inferInitialActiveRoute(): ActiveRoute {
        val creds = credentialsStore.credentials.value ?: return ActiveRoute.LAN
        return if (LanHostPolicy.isLanUrl(creds.baseUrl)) ActiveRoute.LAN else ActiveRoute.REMOTE
    }

    fun onAppForegrounded() {
        val creds = credentialsStore.credentials.value ?: return
        val now = System.currentTimeMillis()
        val elapsed = now - lastForegroundHandledAtMs
        if (elapsed < 4_000L) return
        val wasLongBackground = lastForegroundHandledAtMs > 0L && elapsed >= 45_000L
        lastForegroundHandledAtMs = now

        val status = wsClient.connectionState.value.status
        if (status != ConnectionStatus.CONNECTED) {
            resolveAndConnect(reason = "app_resume_disconnected", forceReconnect = true)
            return
        }

        if (wasLongBackground) {
            appScope.launch {
                val alive = apiClient.healthWithTimeout(creds.baseUrl, 2_500L).isSuccess
                if (!alive) {
                    resolveAndConnect(reason = "app_resume_stale_socket", forceReconnect = true)
                } else {
                    monitorViewModel.refreshQuota()
                }
            }
        }
    }

    fun resolveAndConnect(reason: String, forceReconnect: Boolean = false) {
        val creds = credentialsStore.credentials.value ?: return
        switchJob?.cancel()
        switchJob = appScope.launch {
            val isOnWifi = networkMonitor.readCurrentIsOnWifi()
            val resolved = EndpointSwitcher.resolveBestEndpoint(
                baseUrl = creds.baseUrl,
                lanBaseUrl = creds.lanBaseUrl,
                remoteBaseUrl = creds.remoteBaseUrl,
                routeMode = creds.routeMode,
                isOnWifi = isOnWifi,
                probeHealth = { url ->
                    apiClient.healthWithTimeout(url, EndpointSwitcher.DEFAULT_LAN_PROBE_TIMEOUT_MS).isSuccess
                }
            )

            val urlChanged = resolved.baseUrl != creds.baseUrl
            _activeRoute.value = resolved.activeRoute
            if (urlChanged) {
                credentialsStore.updateActiveBaseUrl(resolved.baseUrl)
            }

            if (forceReconnect || urlChanged) {
                wsClient.forceReconnect(resolved.baseUrl, creds.token)
            } else {
                wsClient.connect(resolved.baseUrl, creds.token)
            }

            chatViewModel.refreshAll()
            monitorViewModel.refreshAll()

            // Silently pick up rotated Cloudflare tunnel URL when connected (especially on LAN)
            syncServerInfoSilently(resolved.baseUrl, creds.token)
        }
    }

    fun setRouteMode(mode: RouteMode) {
        credentialsStore.updateRouteMode(mode)
        resolveAndConnect(reason = "route_mode_change", forceReconnect = true)
    }

    fun updateRemoteBaseUrl(rawUrl: String?): Result<String?> {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            credentialsStore.updateRemoteBaseUrl(null)
            resolveAndConnect(reason = "remote_url_cleared", forceReconnect = true)
            return Result.success(null)
        }
        val validated = LanHostPolicy.validateRemoteHttpsUrl(trimmed).getOrElse {
            return Result.failure(it)
        }
        credentialsStore.updateRemoteBaseUrl(validated)
        resolveAndConnect(reason = "remote_url_updated", forceReconnect = true)
        return Result.success(validated)
    }

    private suspend fun syncServerInfoSilently(baseUrl: String, token: String) {
        val result = apiClient.getServerInfo(baseUrl, token)
        val info = result.getOrNull()?.toServerInfo() ?: return
        val current = credentialsStore.credentials.value ?: return

        val discoveredRemote = info.resolvedRemoteUrl?.let {
            LanHostPolicy.validateRemoteHttpsUrl(it).getOrNull()
        }
        val discoveredLan = info.lanUrl?.let {
            LanHostPolicy.validateBaseUrl(it).getOrNull()?.takeIf { url -> LanHostPolicy.isLanUrl(url) }
        }

        var updated = current
        if (discoveredRemote != null && discoveredRemote != current.remoteBaseUrl) {
            updated = updated.copy(remoteBaseUrl = discoveredRemote)
        }
        if (discoveredLan != null && current.lanBaseUrl.isNullOrBlank()) {
            updated = updated.copy(lanBaseUrl = discoveredLan)
        }
        if (updated != current) {
            credentialsStore.save(updated)
        }
    }
}

class AntigravityApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
