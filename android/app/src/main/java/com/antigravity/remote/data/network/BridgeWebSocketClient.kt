package com.antigravity.remote.data.network

import com.antigravity.remote.data.model.ProtocolJson
import com.antigravity.remote.data.model.WsConnectionReadyPayload
import com.antigravity.remote.data.model.WsEventEnvelope
import com.antigravity.remote.data.model.WsPingMessage
import com.antigravity.remote.ui.components.ConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

data class WsConnectionState(
    val status: ConnectionStatus = ConnectionStatus.CONNECTING,
    val reconnectAttempt: Int = 0,
    val errorDetail: String? = null,
    val lastEventId: Long = 0L
)

interface BridgeWebSocketClient {
    val connectionState: StateFlow<WsConnectionState>
    val events: SharedFlow<WsEventEnvelope>
    val reconnectedSignal: SharedFlow<Boolean>
    fun connect(baseUrl: String, token: String)
    fun disconnect()
    fun reconnectNow()

    fun forceReconnect(baseUrl: String, token: String) {
        connect(baseUrl, token)
        reconnectNow()
    }
}

class OkHttpBridgeWebSocketClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build(),
    private val backoff: ReconnectBackoff = ReconnectBackoff(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : BridgeWebSocketClient {

    private val _connectionState = MutableStateFlow(WsConnectionState())
    override val connectionState: StateFlow<WsConnectionState> = _connectionState.asStateFlow()

    private val _events = MutableSharedFlow<WsEventEnvelope>(extraBufferCapacity = 256)
    override val events: SharedFlow<WsEventEnvelope> = _events.asSharedFlow()

    // Emits true whenever WS connects after a disconnect or with replayTruncated=true
    private val _reconnectedSignal = MutableSharedFlow<Boolean>(extraBufferCapacity = 16)
    override val reconnectedSignal: SharedFlow<Boolean> = _reconnectedSignal.asSharedFlow()

    private var currentBaseUrl: String? = null
    private var currentToken: String? = null
    private var activeSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var manualDisconnect: Boolean = false
    private var hasConnectedOnce: Boolean = false
    private var hadPriorDisconnect: Boolean = false
    private var emittedReconnectForCurrentSocket: Boolean = false

    override fun connect(baseUrl: String, token: String) {
        val currentStatus = _connectionState.value.status
        if (currentBaseUrl == baseUrl &&
            currentToken == token &&
            activeSocket != null &&
            currentStatus != ConnectionStatus.DISCONNECTED &&
            currentStatus != ConnectionStatus.UNAUTHORIZED
        ) {
            return
        }
        val urlChanged = currentBaseUrl != null && currentBaseUrl != baseUrl
        currentBaseUrl = baseUrl
        currentToken = token
        manualDisconnect = false
        reconnectJob?.cancel()
        backoff.reset()
        if (urlChanged && hasConnectedOnce) {
            hadPriorDisconnect = true
        }
        openSocket(isReconnect = false)
    }

    override fun forceReconnect(baseUrl: String, token: String) {
        currentBaseUrl = baseUrl
        currentToken = token
        manualDisconnect = false
        if (hasConnectedOnce) {
            hadPriorDisconnect = true
        }
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        backoff.reset()
        openSocket(isReconnect = true, overrideBaseUrl = baseUrl, overrideToken = token)
    }

    override fun disconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        activeSocket?.close(1000, "Client disconnected")
        activeSocket = null
        hasConnectedOnce = false
        hadPriorDisconnect = false
        emittedReconnectForCurrentSocket = false
        _connectionState.value = WsConnectionState(status = ConnectionStatus.DISCONNECTED)
    }

    override fun reconnectNow() {
        val baseUrl = currentBaseUrl ?: return
        val token = currentToken ?: return
        forceReconnect(baseUrl, token)
    }

    private fun openSocket(
        isReconnect: Boolean,
        overrideBaseUrl: String? = null,
        overrideToken: String? = null
    ) {
        val baseUrl = overrideBaseUrl ?: currentBaseUrl ?: return
        val token = overrideToken ?: currentToken ?: return

        val validated = LanHostPolicy.validateBaseUrl(baseUrl).getOrElse { err ->
            _connectionState.value = _connectionState.value.copy(
                status = ConnectionStatus.DISCONNECTED,
                reconnectAttempt = 0,
                errorDetail = err.message
            )
            return
        }

        val previousSocket = activeSocket
        activeSocket = null
        previousSocket?.cancel()
        heartbeatJob?.cancel()
        emittedReconnectForCurrentSocket = false

        val lastId = _connectionState.value.lastEventId
        val wsHttpUrl = "$validated/ws".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("token", token)
            ?.apply {
                if (lastId > 0L) addQueryParameter("lastEventId", lastId.toString())
            }
            ?.build()
            ?: return

        val wsUrl = LanHostPolicy.toWebSocketUrl(wsHttpUrl.toString(), path = "")

        val nextAttempt = if (isReconnect) {
            maxOf(_connectionState.value.reconnectAttempt, 1)
        } else {
            0
        }
        _connectionState.value = _connectionState.value.copy(
            status = if (isReconnect) ConnectionStatus.RECONNECTING else ConnectionStatus.CONNECTING,
            reconnectAttempt = nextAttempt,
            errorDetail = null
        )

        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $token")
            .build()

        activeSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== activeSocket) return
                val shouldEmitReconnect = hasConnectedOnce && hadPriorDisconnect
                hasConnectedOnce = true
                hadPriorDisconnect = false
                backoff.reset()
                _connectionState.value = _connectionState.value.copy(
                    status = ConnectionStatus.CONNECTED,
                    reconnectAttempt = 0,
                    errorDetail = null
                )
                startHeartbeat(webSocket)
                if (shouldEmitReconnect) {
                    emittedReconnectForCurrentSocket = true
                    _reconnectedSignal.tryEmit(true)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== activeSocket) return
                val envelope = runCatching {
                    ProtocolJson.decodeFromString<WsEventEnvelope>(text)
                }.getOrNull() ?: return

                if (envelope.eventId > _connectionState.value.lastEventId) {
                    _connectionState.value = _connectionState.value.copy(lastEventId = envelope.eventId)
                }

                if (envelope.type == "connection.ready") {
                    val ready = runCatching {
                        ProtocolJson.decodeFromJsonElement<WsConnectionReadyPayload>(envelope.payload)
                    }.getOrNull()
                    if (ready != null) {
                        if (ready.latestEventId > _connectionState.value.lastEventId) {
                            _connectionState.value = _connectionState.value.copy(
                                lastEventId = ready.latestEventId
                            )
                        }
                        if (ready.replayTruncated && hasConnectedOnce && isReconnect && !emittedReconnectForCurrentSocket) {
                            emittedReconnectForCurrentSocket = true
                            _reconnectedSignal.tryEmit(true)
                        }
                    }
                    return
                }

                if (envelope.type == "pong" || envelope.type == "ping") {
                    return
                }

                _events.tryEmit(envelope)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== activeSocket) return
                heartbeatJob?.cancel()
                if (!manualDisconnect) {
                    if (hasConnectedOnce) {
                        hadPriorDisconnect = true
                    }
                    scheduleReconnect(errorDetail = reason.ifBlank { "连接已关闭" })
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== activeSocket) return
                heartbeatJob?.cancel()
                if (manualDisconnect) return
                if (hasConnectedOnce) {
                    hadPriorDisconnect = true
                }
                if (response?.code == 401) {
                    _connectionState.value = _connectionState.value.copy(
                        status = ConnectionStatus.UNAUTHORIZED,
                        reconnectAttempt = 0,
                        errorDetail = "配对令牌已失效，请重新配对"
                    )
                    return
                }
                scheduleReconnect(errorDetail = t.message ?: "网络连接异常")
            }
        })
    }

    private fun startHeartbeat(webSocket: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(20_000L)
                val ping = ProtocolJson.encodeToString(WsPingMessage(ts = System.currentTimeMillis()))
                webSocket.send(ping)
            }
        }
    }

    private fun scheduleReconnect(errorDetail: String?) {
        if (manualDisconnect) return
        reconnectJob?.cancel()
        val delayMs = backoff.nextDelayMs()
        val attempt = maxOf(backoff.attempts, 1)
        _connectionState.value = _connectionState.value.copy(
            status = ConnectionStatus.RECONNECTING,
            reconnectAttempt = attempt,
            errorDetail = errorDetail
        )
        reconnectJob = scope.launch {
            delay(delayMs)
            if (!manualDisconnect) {
                openSocket(isReconnect = true)
            }
        }
    }
}
