package com.antigravity.remote.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.StatusWarning
import kotlinx.coroutines.delay

enum class ConnectionStatus {
    CONNECTED,
    CONNECTING,
    RECONNECTING,
    DISCONNECTED,
    UNAUTHORIZED
}

private const val INITIAL_CONNECTING_DEBOUNCE_MS = 1500L

@Composable
fun ConnectionStatusBanner(
    status: ConnectionStatus,
    reconnectAttempt: Int = 0,
    errorDetail: String? = null,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPlayfulPalette.current
    var showDebouncedConnecting by remember { mutableStateOf(false) }

    LaunchedEffect(status) {
        if (status == ConnectionStatus.CONNECTING) {
            showDebouncedConnecting = false
            delay(INITIAL_CONNECTING_DEBOUNCE_MS)
            showDebouncedConnecting = true
        } else {
            showDebouncedConnecting = false
        }
    }

    val visible = when (status) {
        ConnectionStatus.CONNECTED -> false
        ConnectionStatus.CONNECTING -> showDebouncedConnecting
        ConnectionStatus.RECONNECTING,
        ConnectionStatus.DISCONNECTED,
        ConnectionStatus.UNAUTHORIZED -> true
    }

    var renderedStatus by remember { mutableStateOf(status) }
    if (visible) {
        renderedStatus = status
    }

    AnimatedVisibility(visible = visible, modifier = modifier) {
        val displayStatus = if (visible) status else renderedStatus
        val isTransitioning = displayStatus == ConnectionStatus.RECONNECTING ||
            displayStatus == ConnectionStatus.CONNECTING
        val bgColor = if (isTransitioning) palette.butterTint else palette.roseTint
        val accentColor = if (isTransitioning) StatusWarning else palette.rose
        val message = when (displayStatus) {
            ConnectionStatus.CONNECTING -> "正在连接电脑端服务..."
            ConnectionStatus.RECONNECTING ->
                if (reconnectAttempt > 0) "连接已断开，正在第 $reconnectAttempt 次自动重连..."
                else "连接已断开，正在自动重连..."
            ConnectionStatus.UNAUTHORIZED -> "登录凭证已失效，请在设置页重新配对"
            ConnectionStatus.DISCONNECTED -> errorDetail ?: "当前处于离线状态"
            ConnectionStatus.CONNECTED -> ""
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bgColor)
                .border(BorderStroke(1.2.dp, palette.inkBorder.copy(alpha = 0.7f)), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (isTransitioning) Icons.Rounded.Sync else Icons.Rounded.CloudOff,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (displayStatus != ConnectionStatus.CONNECTING) {
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, palette.inkBorder, CircleShape)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "重连",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
