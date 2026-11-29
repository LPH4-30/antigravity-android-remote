package com.antigravity.remote.ui.pairing

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.remote.data.network.LanHostPolicy
import com.antigravity.remote.data.network.RelayHostDto
import com.antigravity.remote.ui.components.EditorialCard
import com.antigravity.remote.ui.components.PlayfulPillButton
import com.antigravity.remote.ui.components.PlayfulStatusDot
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusIdle
import com.antigravity.remote.ui.theme.StatusRunning
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun PairingScreen(
    viewModel: PairingViewModel
) {
    val state by viewModel.uiState.collectAsState()
    val palette = LocalPlayfulPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var showManualCard by remember { mutableStateOf(false) }
    var showUriPanel by remember { mutableStateOf(false) }
    var showEmailLoginDialog by remember { mutableStateOf(false) }
    var pendingDeleteHost by remember { mutableStateOf<RelayHostDto?>(null) }

    val qrScannerLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val scanned = result.contents?.trim()
        if (!scanned.isNullOrBlank()) {
            viewModel.applyIncomingDeepLink(scanned, autoSubmitPair = true)
        }
    }

    val hostValid = remember(state.hostInput) {
        state.hostInput.isNotBlank() && LanHostPolicy.validateBaseUrl(state.hostInput).isSuccess
    }
    val codeValid = state.codeInput.length == 6

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = palette.inkBorder,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f),
        cursorColor = palette.coral
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Editorial Title (inspired by Remote Host screen)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "远程主机",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "在手机上接着用电脑上的 Antigravity",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Section label
            Text(
                text = "Antigravity Remote",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Main Remote Login & QR Pair Card
            EditorialCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 22.dp,
                shadowOffset = 3.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (state.relayAccount == null) {
                        // Header row with lock badge
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.lavenderTint)
                                    .border(1.2.dp, palette.inkBorder, RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = palette.lavender,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "连接 Antigravity Remote",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "同 Wi-Fi 直接扫码秒连；出门 5G 可登录中转服绑定电脑",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Primary Button: Scan QR Code
                        PlayfulPillButton(
                            onClick = {
                                val options = ScanOptions().apply {
                                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    setPrompt("请对准电脑端伴侣服务显示的配对二维码")
                                    setBeepEnabled(false)
                                    setOrientationLocked(true)
                                }
                                qrScannerLauncher.launch(options)
                            },
                            enabled = !state.isPairing,
                            containerColor = palette.coral,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shadowOffset = 3.dp,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCodeScanner,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (state.isPairing) "正在配对连接…" else "局域网扫码配对电脑",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }

                        Text(
                            text = "手机与电脑连同一 Wi-Fi，免注册扫电脑终端二维码即可秒连",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Google Sign-In Button (for 5G / public remote access)
                        PlayfulPillButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(viewModel.buildGoogleAuthUrl()))
                                runCatching { context.startActivity(intent) }
                            },
                            containerColor = palette.skyTint,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowOffset = 2.dp,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 13.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = null,
                                tint = palette.sky,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "使用 Google 登录（支持 5G 公网）",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }

                        Text(
                            text = "此登录仅用于中转服绑定与隔离你的个人电脑（与电脑上 Antigravity 本身的账号相互独立），登录后点「绑定新电脑」在电脑运行一条命令即可 5G 远程连回",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Self-hosted Email Login link
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            TextButton(onClick = { showEmailLoginDialog = true }) {
                                Text(
                                    text = "自建服务器 · 邮箱登录",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        // Signed-in Relay Account & Host List
                        val account = state.relayAccount!!
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(palette.skyTint)
                                        .border(1.2.dp, palette.inkBorder, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = null,
                                        tint = palette.sky,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = account.email.ifBlank { account.displayName },
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = account.relayUrl.removePrefix("https://").removePrefix("http://"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = viewModel::refreshRelayHosts,
                                    enabled = !state.isRelayBusy
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "刷新主机",
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(onClick = viewModel::signOutRelayAccount) {
                                    Icon(
                                        imageVector = Icons.Rounded.Logout,
                                        contentDescription = "退出账号",
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        if (state.isRelayBusy && state.relayHosts.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("正在获取在线电脑主机…", style = MaterialTheme.typography.bodySmall)
                            }
                        } else if (state.relayHosts.isEmpty()) {
                            Text(
                                text = "当前账号下暂无绑定的电脑主机。若要 5G/公网远程连接，请先点击下方「绑定新电脑」生成专属命令并在电脑上运行一次；若手机与电脑在同一 Wi-Fi，也可直接局域网扫码配对。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                state.relayHosts.forEach { host ->
                                    RelayHostRow(
                                        host = host,
                                        isConnecting = state.connectingHostId == host.id,
                                        onConnect = { viewModel.connectRelayHost(host) },
                                        onDelete = { pendingDeleteHost = host }
                                    )
                                }
                            }
                        }

                        PlayfulPillButton(
                            onClick = { viewModel.createRelayHost("我的电脑") },
                            enabled = !state.isCreatingRelayHost,
                            containerColor = palette.coral,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shadowOffset = 3.dp,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (state.isCreatingRelayHost) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("正在生成公网绑定命令…", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Computer,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("绑定新电脑（生成公网命令）", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        PlayfulPillButton(
                            onClick = {
                                val options = ScanOptions().apply {
                                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    setPrompt("请对准电脑端显示的配对二维码")
                                    setBeepEnabled(false)
                                    setOrientationLocked(true)
                                }
                                qrScannerLauncher.launch(options)
                            },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowOffset = 2.dp,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCodeScanner,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("局域网扫码配对电脑", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    // Status / Error banners
                    if (state.statusMessage != null) {
                        Text(
                            text = state.statusMessage!!,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.mintTint)
                                .border(1.dp, palette.mint.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }

                    if (state.errorMessage != null) {
                        Text(
                            text = state.errorMessage!!,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                                .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Server attribution footer
            Text(
                text = "默认提供公益中转节点（remoteagy.myzixi.xyz，仅加密转发不存储代码与对话），也可在「自建服务器 · 邮箱登录」中切换为你自己部署的中转地址",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            // Direct / Manual Host Section (like "+ 添加 SSH 主机" in reference)
            Text(
                text = "直连主机",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            EditorialCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 20.dp,
                shadowOffset = 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showManualCard = !showManualCard },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(palette.mintTint)
                                .border(1.2.dp, palette.inkBorder, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = palette.mint,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "手动添加局域网 / 远程主机",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "不经过中转服务器，输入地址与 6 位配对码直连",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = if (showManualCard) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    AnimatedVisibility(visible = showManualCard) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            OutlinedTextField(
                                value = state.hostInput,
                                onValueChange = viewModel::updateHost,
                                label = { Text("电脑端地址") },
                                placeholder = { Text("192.168.0.102:38472 或 https://remoteagy.myzixi.xyz/h/...") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Wifi,
                                        contentDescription = null,
                                        tint = if (hostValid) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                trailingIcon = if (hostValid) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "地址格式正确",
                                            tint = palette.mint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else null,
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = state.codeInput,
                                onValueChange = viewModel::updateCode,
                                label = { Text("6 位配对码") },
                                placeholder = { Text("例如 482913") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Pin,
                                        contentDescription = null,
                                        tint = if (codeValid) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = state.deviceName,
                                onValueChange = viewModel::updateDeviceName,
                                label = { Text("本机名称") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Smartphone,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )

                            PlayfulPillButton(
                                onClick = viewModel::submitPair,
                                enabled = !state.isPairing && hostValid && codeValid,
                                containerColor = palette.coral,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                shadowOffset = 2.dp,
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (state.isPairing) "正在连接…" else "配对并连接",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center
                            ) {
                                TextButton(onClick = { showUriPanel = !showUriPanel }) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("粘贴配对链接", style = MaterialTheme.typography.labelLarge)
                                }
                            }

                            AnimatedVisibility(visible = showUriPanel) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = state.uriInput,
                                        onValueChange = viewModel::updateUriInput,
                                        label = { Text("配对链接") },
                                        placeholder = { Text("antigravity-remote://pair?...") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            onClick = {
                                                val clipText = clipboard.getText()?.text.orEmpty().trim()
                                                if (clipText.isNotEmpty()) {
                                                    viewModel.applyIncomingDeepLink(clipText, autoSubmitPair = false)
                                                }
                                            }
                                        ) {
                                            Text("从剪贴板读取")
                                        }
                                        TextButton(
                                            onClick = { viewModel.applyIncomingDeepLink(state.uriInput, autoSubmitPair = false) }
                                        ) {
                                            Text("解析链接")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (!state.createdHostCommand.isNullOrBlank()) {
        var copied by remember(state.createdHostCommand) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = viewModel::dismissCreatedHostDialog,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "在电脑上运行此命令完成公网绑定",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "1. 打开电脑端的 bridge 目录终端；\n2. 粘贴运行下方命令（首次绑定会自动记住，以后直接常驻重连）；\n3. 回到手机点击「我已运行，刷新列表」即可 5G 公网一键连接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.createdHostCommand.orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    PlayfulPillButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(state.createdHostCommand.orEmpty()))
                            copied = true
                        },
                        containerColor = if (copied) palette.mintTint else palette.butterTint,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shadowOffset = 2.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (copied) "已复制到剪贴板" else "一键复制绑定命令",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dismissCreatedHostDialog()
                        viewModel.refreshRelayHosts()
                    }
                ) {
                    Text("我已运行，刷新列表")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissCreatedHostDialog) {
                    Text("关闭")
                }
            }
        )
    }

    if (pendingDeleteHost != null) {
        val target = pendingDeleteHost!!
        AlertDialog(
            onDismissRequest = { pendingDeleteHost = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(20.dp),
            title = { Text("删除已绑定的电脑？", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    text = "将从中转账号中移除「${target.name}」。如果该电脑仍在运行，需要重新生成绑定命令才能再次通过公网连接。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteHost = null
                        viewModel.deleteRelayHost(target.id)
                    }
                ) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteHost = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showEmailLoginDialog) {
        RelayEmailAuthDialog(
            relayUrl = state.relayUrlInput,
            email = state.relayEmailInput,
            password = state.relayPasswordInput,
            isRegisterMode = state.relayRegisterMode,
            isBusy = state.isRelayBusy,
            errorMessage = state.errorMessage,
            onRelayUrlChange = viewModel::updateRelayUrl,
            onEmailChange = viewModel::updateRelayEmail,
            onPasswordChange = viewModel::updateRelayPassword,
            onToggleMode = { viewModel.setRelayRegisterMode(!state.relayRegisterMode) },
            onDismiss = { showEmailLoginDialog = false },
            onSubmit = { viewModel.submitRelayEmailAuth(onSuccessCloseDialog = { showEmailLoginDialog = false }) }
        )
    }
}

@Composable
private fun RelayHostRow(
    host: RelayHostDto,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    onDelete: () -> Unit = {}
) {
    val palette = LocalPlayfulPalette.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.inkBorder.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (host.online) palette.mintTint else MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Computer,
                    contentDescription = null,
                    tint = if (host.online) palette.mint else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlayfulStatusDot(
                        isPulsing = host.online,
                        color = if (host.online) StatusRunning else StatusIdle,
                        dotSize = 7.dp
                    )
                    Text(
                        text = host.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (host.online) {
                        host.lanUrl?.removePrefix("http://") ?: "在线 · 中转已就绪"
                    } else {
                        "离线 · 请在电脑端启动伴侣服务"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            PlayfulPillButton(
                onClick = onConnect,
                enabled = host.online && !isConnecting,
                containerColor = if (host.online) palette.coral else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (host.online) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                shadowOffset = 1.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = if (isConnecting) "连接中" else "连接",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除主机",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun RelayEmailAuthDialog(
    relayUrl: String,
    email: String,
    password: String,
    isRegisterMode: Boolean,
    isBusy: Boolean,
    errorMessage: String?,
    onRelayUrlChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onToggleMode: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isRegisterMode) "注册专属中转账号" else "自建服务器 · 邮箱登录",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = onRelayUrlChange,
                    label = { Text("中转服务器地址") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = onEmailChange,
                    label = { Text("邮箱") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                TextButton(
                    onClick = onToggleMode,
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(
                        text = if (isRegisterMode) "已有账号？切换到登录" else "还没有账号？注册新账号",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = !isBusy) {
                Text(if (isBusy) "处理中…" else if (isRegisterMode) "注册并登录" else "登录")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
