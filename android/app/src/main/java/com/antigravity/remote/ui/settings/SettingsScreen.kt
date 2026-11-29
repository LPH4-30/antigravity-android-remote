package com.antigravity.remote.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.remote.data.network.WsConnectionState
import com.antigravity.remote.data.storage.ActiveRoute
import com.antigravity.remote.data.storage.RouteMode
import com.antigravity.remote.data.storage.StoredCredentials
import com.antigravity.remote.ui.components.ConnectionStatus
import com.antigravity.remote.ui.components.EditorialCard
import com.antigravity.remote.ui.components.HighRiskConfirmDialog
import com.antigravity.remote.ui.components.PlayfulPillButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import com.antigravity.remote.ui.theme.StatusWarning
import com.antigravity.remote.ui.theme.ThemePreference

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    credentials: StoredCredentials?,
    connectionState: WsConnectionState,
    activeRoute: ActiveRoute,
    themePreference: ThemePreference,
    quotaNotificationEnabled: Boolean = false,
    onQuotaNotificationToggle: (Boolean) -> Unit = {},
    onThemeChange: (ThemePreference) -> Unit,
    onRouteModeChange: (RouteMode) -> Unit,
    onUpdateRemoteUrl: (String?) -> Result<String?>,
    onReconnect: () -> Unit,
    onUnpairConfirmed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    var showUnpairConfirm by remember { mutableStateOf(false) }
    var showEditRemoteDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            ),
            title = {
                Text(
                    text = "连接与偏好",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        )
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Connection status & dual-route editorial card
            EditorialCard(
                cornerRadius = 22.dp,
                shadowOffset = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val isRemote = activeRoute == ActiveRoute.REMOTE
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(if (isRemote) palette.skyTint else palette.mintTint)
                                    .border(1.2.dp, palette.inkBorder, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isRemote) Icons.Rounded.Lock else Icons.Rounded.Wifi,
                                    contentDescription = null,
                                    tint = if (isRemote) palette.sky else palette.mint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text("当前连接", style = MaterialTheme.typography.titleMedium)
                        }

                        // Active route pill badge: 局域网直连 (mint) vs 远程加密隧道 (sky blue)
                        val isRemote = activeRoute == ActiveRoute.REMOTE
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isRemote) palette.skyTint else palette.mintTint)
                                .border(1.2.dp, palette.inkBorder, CircleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (isRemote) Icons.Rounded.Lock else Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = if (isRemote) palette.sky else palette.mint,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (isRemote) "远程加密隧道" else "局域网直连",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Both saved addresses
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "局域网地址",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = credentials?.lanBaseUrl ?: "未设置",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        HorizontalDivider(thickness = 0.8.dp, color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "远程加密地址",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = credentials?.remoteBaseUrl ?: "未设置（仅局域网可用）",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = if (credentials?.remoteBaseUrl != null) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.skyTint)
                                    .border(1.dp, palette.inkBorder, CircleShape)
                                    .clickable { showEditRemoteDialog = true }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "编辑远程地址",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Text(
                        text = "本机名称：${credentials?.deviceName ?: "-"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 3-pill Route Mode selector (智能切换 / 仅局域网 / 仅远程)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "连接路由模式",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val currentMode = credentials?.routeMode ?: RouteMode.AUTO
                            val routeOptions = listOf(
                                RouteMode.AUTO to "智能切换",
                                RouteMode.LAN_ONLY to "仅局域网",
                                RouteMode.REMOTE_ONLY to "仅远程"
                            )
                            routeOptions.forEach { (mode, label) ->
                                val selected = currentMode == mode
                                val selectedBg = when (mode) {
                                    RouteMode.AUTO -> palette.coral
                                    RouteMode.LAN_ONLY -> palette.mint
                                    RouteMode.REMOTE_ONLY -> palette.sky
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(CircleShape)
                                        .background(if (selected) selectedBg else MaterialTheme.colorScheme.surfaceContainer)
                                        .border(
                                            BorderStroke(
                                                width = if (selected) 1.5.dp else 1.dp,
                                                color = if (selected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            CircleShape
                                        )
                                        .clickable { onRouteModeChange(mode) }
                                        .padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }

                    val (statusText, statusColor, pulsing) = when (connectionState.status) {
                        ConnectionStatus.CONNECTED -> Triple("已连接（实时同步中）", StatusRunning, true)
                        ConnectionStatus.CONNECTING -> Triple("正在连接电脑端...", StatusWarning, true)
                        ConnectionStatus.RECONNECTING ->
                            if (connectionState.reconnectAttempt > 0) {
                                Triple("自动重连中（第 ${connectionState.reconnectAttempt} 次）", StatusWarning, true)
                            } else {
                                Triple("正在重新连接...", StatusWarning, true)
                            }
                        ConnectionStatus.UNAUTHORIZED -> Triple("凭证已失效，请重新配对", palette.rose, false)
                        ConnectionStatus.DISCONNECTED -> Triple("当前未连接", StatusIdle, false)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PlayfulStatusDot(isPulsing = pulsing, color = statusColor, dotSize = 8.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                    PlayfulPillButton(
                        onClick = onReconnect,
                        containerColor = palette.butterTint,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shadowOffset = 2.dp,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("立即重新连接", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Theme selector editorial card
            EditorialCard(
                cornerRadius = 22.dp,
                shadowOffset = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(palette.butterTint)
                                .border(1.2.dp, palette.inkBorder, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Palette,
                                contentDescription = null,
                                tint = palette.coral,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Text("外观主题", style = MaterialTheme.typography.titleMedium)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val options = listOf(
                            ThemePreference.LIGHT to "浅色",
                            ThemePreference.DARK to "深色",
                            ThemePreference.SYSTEM to "跟随系统"
                        )
                        options.forEach { (pref, label) ->
                            val selected = themePreference == pref
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) palette.coral else MaterialTheme.colorScheme.surfaceContainer)
                                    .border(
                                        BorderStroke(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) palette.inkBorder else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        CircleShape
                                    )
                                    .clickable { onThemeChange(pref) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Persistent quota summary notification toggle card
            EditorialCard(
                cornerRadius = 22.dp,
                shadowOffset = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(palette.mintTint)
                            .border(1.2.dp, palette.inkBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = palette.coral,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("通知栏常驻剩余额度", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "在通知栏静默显示各模型分组剩余额度，无需打开应用也能一眼查看",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = quotaNotificationEnabled,
                        onCheckedChange = onQuotaNotificationToggle,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = palette.coral
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // High-risk unpair button (keeps 2-step confirmation dialog intact)
            PlayfulPillButton(
                onClick = { showUnpairConfirm = true },
                containerColor = palette.rose,
                contentColor = MaterialTheme.colorScheme.onError,
                shadowOffset = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("解除配对", style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    if (showEditRemoteDialog) {
        EditRemoteUrlDialog(
            initialUrl = credentials?.remoteBaseUrl.orEmpty(),
            onDismiss = { showEditRemoteDialog = false },
            onSave = { input ->
                val result = onUpdateRemoteUrl(input)
                if (result.isSuccess) {
                    showEditRemoteDialog = false
                }
                result.exceptionOrNull()?.message
            }
        )
    }

    if (showUnpairConfirm) {
        HighRiskConfirmDialog(
            title = "解除当前设备配对？",
            description = "将吊销电脑端的访问令牌并清除本机保存的凭证，之后需要重新输入配对码才能连接。",
            checkLabel = "我确认解除配对并退出当前主机",
            confirmText = "确认解除",
            onDismiss = { showUnpairConfirm = false },
            onConfirm = {
                showUnpairConfirm = false
                onUnpairConfirmed()
            }
        )
    }
}

@Composable
private fun EditRemoteUrlDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSave: (String?) -> String?
) {
    val palette = LocalPlayfulPalette.current
    var urlInput by remember { mutableStateOf(initialUrl) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "编辑远程加密地址",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "输入 HTTPS 远程地址，留空可清除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it.replace(Regex("\\s+"), "")
                        errorText = null
                    },
                    label = { Text("HTTPS 远程地址") },
                    placeholder = { Text("https://xxx.trycloudflare.com") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.inkBorder,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        cursorColor = palette.coral
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val err = onSave(urlInput)
                    if (err != null) {
                        errorText = err
                    }
                }
            ) {
                Text("保存并重连", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
