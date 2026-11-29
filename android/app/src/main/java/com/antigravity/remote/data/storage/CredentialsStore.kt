package com.antigravity.remote.data.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.antigravity.remote.data.network.LanHostPolicy
import com.antigravity.remote.ui.theme.ThemePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RouteMode {
    AUTO,
    LAN_ONLY,
    REMOTE_ONLY
}

enum class ActiveRoute {
    LAN,
    REMOTE
}

data class StoredCredentials(
    val baseUrl: String,
    val token: String,
    val deviceName: String = "Android Phone",
    val expiresAt: String? = null,
    val lanBaseUrl: String? = null,
    val remoteBaseUrl: String? = null,
    val routeMode: RouteMode = RouteMode.AUTO
)

data class RelayAccount(
    val relayUrl: String,
    val token: String,
    val email: String = "",
    val displayName: String = ""
)

interface CredentialsStore {
    val credentials: StateFlow<StoredCredentials?>
    val themePreference: StateFlow<ThemePreference>
    val quotaNotificationEnabled: StateFlow<Boolean>
        get() = MutableStateFlow(false)
    val relayAccount: StateFlow<RelayAccount?>
        get() = MutableStateFlow(null)
    fun save(credentials: StoredCredentials)
    fun clear()
    fun setThemePreference(preference: ThemePreference)
    fun setQuotaNotificationEnabled(enabled: Boolean) {}
    fun saveRelayAccount(account: RelayAccount) {}
    fun clearRelayAccount() {}

    fun updateActiveBaseUrl(baseUrl: String) {
        val current = credentials.value ?: return
        if (current.baseUrl != baseUrl) {
            save(current.copy(baseUrl = baseUrl))
        }
    }

    fun updateLanBaseUrl(lanBaseUrl: String?) {
        val current = credentials.value ?: return
        if (current.lanBaseUrl != lanBaseUrl) {
            save(current.copy(lanBaseUrl = lanBaseUrl))
        }
    }

    fun updateRemoteBaseUrl(remoteBaseUrl: String?) {
        val current = credentials.value ?: return
        if (current.remoteBaseUrl != remoteBaseUrl) {
            save(current.copy(remoteBaseUrl = remoteBaseUrl))
        }
    }

    fun updateRouteMode(routeMode: RouteMode) {
        val current = credentials.value ?: return
        if (current.routeMode != routeMode) {
            save(current.copy(routeMode = routeMode))
        }
    }
}

class EncryptedCredentialsStore(context: Context) : CredentialsStore {

    private val prefs: SharedPreferences = createSecurePrefs(context)
    private val _credentials = MutableStateFlow(readCredentials())
    private val _themePreference = MutableStateFlow(readTheme())
    private val _quotaNotificationEnabled = MutableStateFlow(prefs.getBoolean(KEY_QUOTA_NOTIFICATION, false))
    private val _relayAccount = MutableStateFlow(readRelayAccount())

    override val credentials: StateFlow<StoredCredentials?> = _credentials.asStateFlow()
    override val themePreference: StateFlow<ThemePreference> = _themePreference.asStateFlow()
    override val quotaNotificationEnabled: StateFlow<Boolean> = _quotaNotificationEnabled.asStateFlow()
    override val relayAccount: StateFlow<RelayAccount?> = _relayAccount.asStateFlow()

    override fun save(credentials: StoredCredentials) {
        prefs.edit()
            .putString(KEY_BASE_URL, credentials.baseUrl)
            .putString(KEY_TOKEN, credentials.token)
            .putString(KEY_DEVICE_NAME, credentials.deviceName)
            .putString(KEY_EXPIRES_AT, credentials.expiresAt)
            .putString(KEY_LAN_BASE_URL, credentials.lanBaseUrl)
            .putString(KEY_REMOTE_BASE_URL, credentials.remoteBaseUrl)
            .putString(KEY_ROUTE_MODE, credentials.routeMode.name)
            .apply()
        _credentials.value = credentials
    }

    override fun clear() {
        prefs.edit()
            .remove(KEY_BASE_URL)
            .remove(KEY_TOKEN)
            .remove(KEY_DEVICE_NAME)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_LAN_BASE_URL)
            .remove(KEY_REMOTE_BASE_URL)
            .remove(KEY_ROUTE_MODE)
            .apply()
        _credentials.value = null
    }

    override fun setThemePreference(preference: ThemePreference) {
        prefs.edit().putString(KEY_THEME, preference.name).apply()
        _themePreference.value = preference
    }

    override fun setQuotaNotificationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_QUOTA_NOTIFICATION, enabled).apply()
        _quotaNotificationEnabled.value = enabled
    }

    override fun saveRelayAccount(account: RelayAccount) {
        prefs.edit()
            .putString(KEY_RELAY_URL, account.relayUrl)
            .putString(KEY_RELAY_TOKEN, account.token)
            .putString(KEY_RELAY_EMAIL, account.email)
            .putString(KEY_RELAY_DISPLAY_NAME, account.displayName)
            .apply()
        _relayAccount.value = account
    }

    override fun clearRelayAccount() {
        prefs.edit()
            .remove(KEY_RELAY_URL)
            .remove(KEY_RELAY_TOKEN)
            .remove(KEY_RELAY_EMAIL)
            .remove(KEY_RELAY_DISPLAY_NAME)
            .apply()
        _relayAccount.value = null
    }

    private fun readRelayAccount(): RelayAccount? {
        val url = prefs.getString(KEY_RELAY_URL, null)
        val token = prefs.getString(KEY_RELAY_TOKEN, null)
        if (url.isNullOrBlank() || token.isNullOrBlank()) return null
        return RelayAccount(
            relayUrl = url,
            token = token,
            email = prefs.getString(KEY_RELAY_EMAIL, "") ?: "",
            displayName = prefs.getString(KEY_RELAY_DISPLAY_NAME, "") ?: ""
        )
    }

    private fun readCredentials(): StoredCredentials? {
        val baseUrl = prefs.getString(KEY_BASE_URL, null)
        val token = prefs.getString(KEY_TOKEN, null)
        if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return null

        val savedLan = prefs.getString(KEY_LAN_BASE_URL, null)?.takeIf { it.isNotBlank() }
        val savedRemote = prefs.getString(KEY_REMOTE_BASE_URL, null)?.takeIf { it.isNotBlank() }
        val inferredLan = if (savedLan == null && savedRemote == null && LanHostPolicy.isLanUrl(baseUrl)) {
            baseUrl
        } else {
            savedLan
        }
        val inferredRemote = if (savedLan == null && savedRemote == null && !LanHostPolicy.isLanUrl(baseUrl)) {
            baseUrl
        } else {
            savedRemote
        }
        val routeModeName = prefs.getString(KEY_ROUTE_MODE, RouteMode.AUTO.name)
        val routeMode = runCatching { RouteMode.valueOf(routeModeName ?: RouteMode.AUTO.name) }
            .getOrDefault(RouteMode.AUTO)

        return StoredCredentials(
            baseUrl = baseUrl,
            token = token,
            deviceName = prefs.getString(KEY_DEVICE_NAME, "Android Phone") ?: "Android Phone",
            expiresAt = prefs.getString(KEY_EXPIRES_AT, null),
            lanBaseUrl = inferredLan,
            remoteBaseUrl = inferredRemote,
            routeMode = routeMode
        )
    }

    private fun readTheme(): ThemePreference {
        val name = prefs.getString(KEY_THEME, ThemePreference.LIGHT.name)
        return runCatching { ThemePreference.valueOf(name ?: ThemePreference.LIGHT.name) }
            .getOrDefault(ThemePreference.LIGHT)
    }

    companion object {
        private const val FILE_NAME = "antigravity_secure_creds"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_TOKEN = "bearer_token"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_LAN_BASE_URL = "lan_base_url"
        private const val KEY_REMOTE_BASE_URL = "remote_base_url"
        private const val KEY_ROUTE_MODE = "route_mode"
        private const val KEY_THEME = "theme_pref_v2"
        private const val KEY_QUOTA_NOTIFICATION = "quota_notification_enabled"
        private const val KEY_RELAY_URL = "relay_url"
        private const val KEY_RELAY_TOKEN = "relay_token"
        private const val KEY_RELAY_EMAIL = "relay_email"
        private const val KEY_RELAY_DISPLAY_NAME = "relay_display_name"

        private fun createSecurePrefs(context: Context): SharedPreferences {
            return runCatching {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    FILE_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.getOrElse {
                // Fallback only if keystore is unavailable in restricted test environments
                context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            }
        }
    }
}
