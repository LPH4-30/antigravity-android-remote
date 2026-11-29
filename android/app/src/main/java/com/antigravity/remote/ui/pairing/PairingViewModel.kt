package com.antigravity.remote.ui.pairing

import android.net.Uri
import com.antigravity.remote.data.network.BridgeApiClient
import com.antigravity.remote.data.network.DEFAULT_RELAY_URL
import com.antigravity.remote.data.network.LanHostPolicy
import com.antigravity.remote.data.network.PairingUriParser
import com.antigravity.remote.data.network.RelayApiClient
import com.antigravity.remote.data.network.RelayHostDto
import com.antigravity.remote.data.storage.CredentialsStore
import com.antigravity.remote.data.storage.RelayAccount
import com.antigravity.remote.data.storage.RouteMode
import com.antigravity.remote.data.storage.StoredCredentials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PairingUiState(
    val hostInput: String = "",
    val parsedRemoteUrl: String? = null,
    val codeInput: String = "",
    val deviceName: String = "Android 手机",
    val uriInput: String = "",
    val isPairing: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    // Self-hosted Relay & Google/Email account state
    val relayUrlInput: String = DEFAULT_RELAY_URL,
    val relayEmailInput: String = "",
    val relayPasswordInput: String = "",
    val relayRegisterMode: Boolean = false,
    val relayAccount: RelayAccount? = null,
    val relayHosts: List<RelayHostDto> = emptyList(),
    val isRelayBusy: Boolean = false,
    val connectingHostId: String? = null,
    val isCreatingRelayHost: Boolean = false,
    val createdHostName: String? = null,
    val createdHostCommand: String? = null
)

class PairingViewModel(
    private val apiClient: BridgeApiClient,
    private val credentialsStore: CredentialsStore,
    private val relayApiClient: RelayApiClient = RelayApiClient(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    private val _uiState = MutableStateFlow(
        PairingUiState(
            relayUrlInput = credentialsStore.relayAccount.value?.relayUrl ?: DEFAULT_RELAY_URL,
            relayAccount = credentialsStore.relayAccount.value
        )
    )
    val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            credentialsStore.relayAccount.collect { account ->
                _uiState.update { state ->
                    state.copy(
                        relayAccount = account,
                        relayUrlInput = account?.relayUrl ?: state.relayUrlInput
                    )
                }
                if (account != null) {
                    refreshRelayHosts()
                } else {
                    _uiState.update { it.copy(relayHosts = emptyList()) }
                }
            }
        }
    }

    fun updateHost(value: String) {
        val cleaned = value.replace(Regex("\\s+"), "")
        _uiState.update { it.copy(hostInput = cleaned, errorMessage = null) }
    }

    fun updateCode(value: String) {
        val digitsOnly = value.filter { it.isDigit() }.take(6)
        _uiState.update { it.copy(codeInput = digitsOnly, errorMessage = null) }
    }

    fun updateDeviceName(value: String) {
        _uiState.update { it.copy(deviceName = value, errorMessage = null) }
    }

    fun updateUriInput(value: String) {
        _uiState.update { it.copy(uriInput = value.trim(), errorMessage = null) }
    }

    fun updateRelayUrl(value: String) {
        _uiState.update { it.copy(relayUrlInput = value.trim(), errorMessage = null) }
    }

    fun updateRelayEmail(value: String) {
        _uiState.update { it.copy(relayEmailInput = value.trim(), errorMessage = null) }
    }

    fun updateRelayPassword(value: String) {
        _uiState.update { it.copy(relayPasswordInput = value, errorMessage = null) }
    }

    fun setRelayRegisterMode(register: Boolean) {
        _uiState.update { it.copy(relayRegisterMode = register, errorMessage = null) }
    }

    fun buildGoogleAuthUrl(): String {
        val base = _uiState.value.relayUrlInput.trim().trimEnd('/').ifEmpty { DEFAULT_RELAY_URL }
        val normalized = if (base.startsWith("http://") || base.startsWith("https://")) base else "https://$base"
        return "$normalized/auth/google?client=android"
    }

    fun applyIncomingDeepLink(rawUri: String, autoSubmitPair: Boolean = false) {
        val trimmed = rawUri.trim()
        if (trimmed.startsWith("antigravity-remote://oauth", ignoreCase = true)) {
            handleOAuthDeepLink(trimmed)
            return
        }
        applyPairingUri(trimmed, autoSubmit = autoSubmitPair)
    }

    private fun handleOAuthDeepLink(rawUri: String) {
        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull()
        val token = parsed?.getQueryParameter("token").orEmpty().trim()
        val relay = parsed?.getQueryParameter("relay").orEmpty().trim().ifEmpty { _uiState.value.relayUrlInput }
        val email = parsed?.getQueryParameter("email").orEmpty().trim()
        val name = parsed?.getQueryParameter("name").orEmpty().trim()

        if (token.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Google 登录回调缺少凭证，请重试") }
            return
        }
        val account = RelayAccount(
            relayUrl = relay,
            token = token,
            email = email,
            displayName = name.ifBlank { email }
        )
        credentialsStore.saveRelayAccount(account)
        _uiState.update {
            it.copy(
                relayAccount = account,
                relayUrlInput = relay,
                statusMessage = "已通过 Google 登录，正在获取在线电脑列表…",
                errorMessage = null
            )
        }
        refreshRelayHosts()
    }

    fun submitRelayEmailAuth(onSuccessCloseDialog: () -> Unit = {}) {
        val current = _uiState.value
        val relayUrl = current.relayUrlInput.trim().ifEmpty { DEFAULT_RELAY_URL }
        val email = current.relayEmailInput.trim()
        val password = current.relayPasswordInput
        if (email.isBlank() || !email.contains("@")) {
            _uiState.update { it.copy(errorMessage = "请输入有效的邮箱地址") }
            return
        }
        if (password.length < 6) {
            _uiState.update { it.copy(errorMessage = "密码至少需要 6 位") }
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    isRelayBusy = true,
                    errorMessage = null,
                    statusMessage = if (current.relayRegisterMode) "正在注册并登录…" else "正在登录中转服务器…"
                )
            }
            val result = if (current.relayRegisterMode) {
                relayApiClient.register(relayUrl, email, password, deviceName = current.deviceName)
            } else {
                relayApiClient.login(relayUrl, email, password, deviceName = current.deviceName)
            }
            result.onSuccess { auth ->
                val account = RelayAccount(
                    relayUrl = relayUrl,
                    token = auth.token,
                    email = auth.user.email.ifBlank { email },
                    displayName = auth.user.displayName.ifBlank { email }
                )
                credentialsStore.saveRelayAccount(account)
                _uiState.update {
                    it.copy(
                        isRelayBusy = false,
                        relayAccount = account,
                        relayPasswordInput = "",
                        statusMessage = "登录成功，请选择要连接的电脑主机",
                        errorMessage = null
                    )
                }
                onSuccessCloseDialog()
                refreshRelayHosts()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isRelayBusy = false,
                        statusMessage = null,
                        errorMessage = err.message ?: "中转服务器登录失败"
                    )
                }
            }
        }
    }

    fun refreshRelayHosts() {
        val account = _uiState.value.relayAccount ?: return
        scope.launch {
            _uiState.update { it.copy(isRelayBusy = true, errorMessage = null) }
            relayApiClient.listHosts(account.relayUrl, account.token)
                .onSuccess { resp ->
                    _uiState.update {
                        it.copy(
                            isRelayBusy = false,
                            relayHosts = resp.hosts,
                            statusMessage = if (resp.hosts.isEmpty()) "当前账号下还没有绑定电脑主机" else null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isRelayBusy = false,
                            errorMessage = err.message ?: "获取主机列表失败"
                        )
                    }
                }
        }
    }

    fun connectRelayHost(host: RelayHostDto) {
        val account = _uiState.value.relayAccount ?: return
        val deviceName = _uiState.value.deviceName.trim().ifBlank { "Android 手机" }
        scope.launch {
            _uiState.update {
                it.copy(
                    connectingHostId = host.id,
                    errorMessage = null,
                    statusMessage = "正在连接 ${host.name}…"
                )
            }
            relayApiClient.connectHost(account.relayUrl, account.token, host.id, deviceName)
                .onSuccess { resp ->
                    val lanUrl = (resp.lanUrl ?: host.lanUrl)
                        ?.let { LanHostPolicy.validateBaseUrl(it).getOrNull() }
                        ?.takeIf { LanHostPolicy.isLanUrl(it) }
                    val remoteUrl = resp.remoteBaseUrl.ifBlank { host.relayBaseUrl }
                    credentialsStore.save(
                        StoredCredentials(
                            baseUrl = remoteUrl,
                            token = resp.token,
                            deviceName = deviceName,
                            lanBaseUrl = lanUrl,
                            remoteBaseUrl = remoteUrl,
                            routeMode = RouteMode.AUTO
                        )
                    )
                    _uiState.update {
                        it.copy(
                            connectingHostId = null,
                            statusMessage = "已连接到 ${host.name}",
                            errorMessage = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            connectingHostId = null,
                            statusMessage = null,
                            errorMessage = err.message ?: "连接主机失败，请确认电脑端在线"
                        )
                    }
                }
        }
    }

    fun createRelayHost(hostName: String = "我的电脑") {
        val account = _uiState.value.relayAccount ?: return
        scope.launch {
            _uiState.update { it.copy(isCreatingRelayHost = true, errorMessage = null) }
            relayApiClient.createHost(account.relayUrl, account.token, hostName)
                .onSuccess { resp ->
                    val cmd = resp.connectCommand.ifBlank {
                        "node src/index.js --relay ${account.relayUrl.trimEnd('/')} --host-token ${resp.hostToken}"
                    }
                    _uiState.update {
                        it.copy(
                            isCreatingRelayHost = false,
                            createdHostName = resp.host.name.ifBlank { hostName },
                            createdHostCommand = cmd,
                            errorMessage = null
                        )
                    }
                    refreshRelayHosts()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isCreatingRelayHost = false,
                            errorMessage = err.message ?: "生成电脑绑定命令失败，请重试"
                        )
                    }
                }
        }
    }

    fun dismissCreatedHostDialog() {
        _uiState.update { it.copy(createdHostName = null, createdHostCommand = null) }
    }

    fun deleteRelayHost(hostId: String) {
        val account = _uiState.value.relayAccount ?: return
        scope.launch {
            _uiState.update { it.copy(isRelayBusy = true, errorMessage = null) }
            relayApiClient.deleteHost(account.relayUrl, account.token, hostId)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            isRelayBusy = false,
                            relayHosts = state.relayHosts.filterNot { it.id == hostId },
                            statusMessage = "已删除该电脑绑定记录"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isRelayBusy = false,
                            errorMessage = err.message ?: "删除主机失败，请重试"
                        )
                    }
                }
        }
    }

    fun signOutRelayAccount() {
        val account = _uiState.value.relayAccount
        credentialsStore.clearRelayAccount()
        _uiState.update {
            it.copy(
                relayAccount = null,
                relayHosts = emptyList(),
                statusMessage = null,
                errorMessage = null
            )
        }
        if (account != null) {
            scope.launch {
                relayApiClient.logout(account.relayUrl, account.token)
            }
        }
    }

    fun applyPairingUri(rawUri: String, autoSubmit: Boolean = false) {
        val trimmedUri = rawUri.trim()
        val parsed = PairingUriParser.parse(trimmedUri)
        parsed.onSuccess { result ->
            val msg = if (!result.remoteUrl.isNullOrBlank() && result.remoteUrl != result.host) {
                "已解析配对二维码（含局域网与远程加密地址）"
            } else {
                "已成功解析配对二维码"
            }
            _uiState.update {
                it.copy(
                    hostInput = result.host.trim(),
                    parsedRemoteUrl = result.remoteUrl,
                    codeInput = result.code.filter { ch -> ch.isDigit() }.take(6),
                    uriInput = trimmedUri,
                    errorMessage = null,
                    statusMessage = msg
                )
            }
            if (autoSubmit) {
                submitPair()
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(errorMessage = err.message ?: "无法解析配对链接", statusMessage = null)
            }
        }
    }

    fun submitPair() {
        val current = _uiState.value
        val cleanedHost = current.hostInput.replace(Regex("\\s+"), "")
        val cleanedCode = current.codeInput.filter { it.isDigit() }
        val hostValidation = LanHostPolicy.validateBaseUrl(cleanedHost)
        val baseUrl = hostValidation.getOrElse { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "主机地址无效") }
            return
        }
        if (!cleanedCode.matches(Regex("^\\d{6}$"))) {
            _uiState.update { it.copy(errorMessage = "请输入 6 位数字配对码") }
            return
        }
        val deviceName = current.deviceName.trim().ifBlank { "Android 手机" }
        val fallbackRemoteUrl = current.parsedRemoteUrl
            ?.let { LanHostPolicy.validateRemoteHttpsUrl(it).getOrNull() }
            ?.takeIf { !it.equals(baseUrl, ignoreCase = true) }

        scope.launch {
            _uiState.update {
                it.copy(
                    hostInput = cleanedHost,
                    codeInput = cleanedCode,
                    isPairing = true,
                    errorMessage = null,
                    statusMessage = "正在检测电脑端服务..."
                )
            }

            var effectiveBaseUrl = baseUrl
            val primaryHealth = if (fallbackRemoteUrl != null && LanHostPolicy.isLanUrl(baseUrl)) {
                apiClient.healthWithTimeout(baseUrl, 2_500L)
            } else {
                apiClient.health(baseUrl)
            }

            if (primaryHealth.isFailure) {
                if (fallbackRemoteUrl != null) {
                    _uiState.update { it.copy(statusMessage = "局域网不可达，正在切换远程加密通道...") }
                    val remoteHealth = apiClient.health(fallbackRemoteUrl)
                    if (remoteHealth.isFailure) {
                        _uiState.update {
                            it.copy(
                                isPairing = false,
                                statusMessage = null,
                                errorMessage = "无法连接电脑端（局域网与远程通道均不可达）：${remoteHealth.exceptionOrNull()?.message ?: "请确认电脑端桥接服务正在运行"}"
                            )
                        }
                        return@launch
                    }
                    effectiveBaseUrl = fallbackRemoteUrl
                } else {
                    val hint = if (LanHostPolicy.isLanUrl(baseUrl)) {
                        "请确认手机与电脑在同一 Wi-Fi，且电脑已放行 38472 端口（可运行 bridge\\allow-firewall.ps1）"
                    } else {
                        "请检查远程地址与网络状态"
                    }
                    _uiState.update {
                        it.copy(
                            isPairing = false,
                            statusMessage = null,
                            errorMessage = "无法连接到电脑端服务：${primaryHealth.exceptionOrNull()?.message ?: hint}"
                        )
                    }
                    return@launch
                }
            }

            _uiState.update { it.copy(statusMessage = "正在校验配对码...") }
            val pairResult = apiClient.pair(effectiveBaseUrl, cleanedCode, deviceName)
            pairResult.onSuccess { response ->
                val serverInfo = response.serverInfo
                val serverLan = serverInfo?.lanUrl
                    ?.let { LanHostPolicy.validateBaseUrl(it).getOrNull() }
                    ?.takeIf { LanHostPolicy.isLanUrl(it) }
                val serverRemote = serverInfo?.resolvedRemoteUrl
                    ?.let { LanHostPolicy.validateRemoteHttpsUrl(it).getOrNull() }
                val uriRemote = fallbackRemoteUrl ?: current.parsedRemoteUrl
                    ?.let { LanHostPolicy.validateRemoteHttpsUrl(it).getOrNull() }

                val isLan = LanHostPolicy.isLanUrl(effectiveBaseUrl)
                val lanBaseUrl = if (isLan) effectiveBaseUrl else (serverLan ?: baseUrl.takeIf { LanHostPolicy.isLanUrl(it) })
                val remoteBaseUrl = if (!isLan) effectiveBaseUrl else (serverRemote ?: uriRemote)

                credentialsStore.save(
                    StoredCredentials(
                        baseUrl = effectiveBaseUrl,
                        token = response.token,
                        deviceName = deviceName,
                        lanBaseUrl = lanBaseUrl,
                        remoteBaseUrl = remoteBaseUrl,
                        routeMode = RouteMode.AUTO
                    )
                )
                _uiState.update {
                    it.copy(
                        isPairing = false,
                        statusMessage = "配对成功",
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isPairing = false,
                        statusMessage = null,
                        errorMessage = err.message ?: "配对失败，请确认配对码是否正确"
                    )
                }
            }
        }
    }
}
