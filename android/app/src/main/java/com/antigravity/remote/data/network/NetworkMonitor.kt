package com.antigravity.remote.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
import kotlinx.coroutines.launch

data class NetworkChangeEvent(
    val isOnWifi: Boolean,
    val hasInternet: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Monitors Android network transitions (Wi-Fi <-> 5G/Cellular, Wi-Fi AP changes, loss/recovery)
 * via ConnectivityManager.NetworkCallback with 400ms debouncing.
 */
class NetworkMonitor(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val connectivityManager: ConnectivityManager? =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnWifi = MutableStateFlow(readCurrentIsOnWifi())
    val isOnWifi: StateFlow<Boolean> = _isOnWifi.asStateFlow()

    private val _networkChanges = MutableSharedFlow<NetworkChangeEvent>(extraBufferCapacity = 16)
    val networkChanges: SharedFlow<NetworkChangeEvent> = _networkChanges.asSharedFlow()

    private var debounceJob: Job? = null
    private var lastReportedNetworkHandle: Long? = null
    private var lastReportedWifi: Boolean? = null
    private var lastReportedHasInternet: Boolean? = null
    private var initialized: Boolean = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scheduleNetworkUpdate(forceEmit = true)
        }

        override fun onLost(network: Network) {
            scheduleNetworkUpdate(forceEmit = true)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            scheduleNetworkUpdate(forceEmit = false)
        }
    }

    init {
        val cm = connectivityManager
        if (cm != null) {
            runCatching {
                cm.registerDefaultNetworkCallback(networkCallback)
            }
        }
    }

    fun readCurrentIsOnWifi(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = runCatching { cm.activeNetwork }.getOrNull() ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(activeNetwork) }.getOrNull() ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun readCurrentHasInternet(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = runCatching { cm.activeNetwork }.getOrNull() ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(activeNetwork) }.getOrNull() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun readCurrentNetworkHandle(): Long? {
        val cm = connectivityManager ?: return null
        val activeNetwork = runCatching { cm.activeNetwork }.getOrNull() ?: return null
        return runCatching { activeNetwork.networkHandle }.getOrNull()
    }

    private fun scheduleNetworkUpdate(forceEmit: Boolean) {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            val wifiNow = readCurrentIsOnWifi()
            val internetNow = readCurrentHasInternet()
            val handleNow = readCurrentNetworkHandle()

            _isOnWifi.value = wifiNow

            if (!initialized) {
                initialized = true
                lastReportedNetworkHandle = handleNow
                lastReportedWifi = wifiNow
                lastReportedHasInternet = internetNow
                return@launch
            }

            val changed = handleNow != lastReportedNetworkHandle ||
                wifiNow != lastReportedWifi ||
                internetNow != lastReportedHasInternet

            if (changed || (forceEmit && internetNow)) {
                lastReportedNetworkHandle = handleNow
                lastReportedWifi = wifiNow
                lastReportedHasInternet = internetNow
                if (internetNow) {
                    _networkChanges.tryEmit(
                        NetworkChangeEvent(
                            isOnWifi = wifiNow,
                            hasInternet = internetNow
                        )
                    )
                }
            }
        }
    }

    fun unregister() {
        debounceJob?.cancel()
        val cm = connectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(networkCallback) }
    }

    companion object {
        private const val DEBOUNCE_MS = 400L
    }
}
