package com.antigravity.remote.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antigravity.remote.AppContainer
import com.antigravity.remote.ui.chat.ChatScreen
import com.antigravity.remote.ui.chat.SessionNavigationDrawerContent
import com.antigravity.remote.ui.monitor.MonitorScreen
import com.antigravity.remote.ui.monitor.SwarmBoardSheet
import com.antigravity.remote.ui.pairing.PairingScreen
import com.antigravity.remote.ui.settings.SettingsScreen
import com.antigravity.remote.ui.theme.AntigravityTheme
import com.antigravity.remote.ui.theme.LocalPlayfulPalette
import com.antigravity.remote.ui.theme.ThemePreference
import kotlinx.coroutines.launch

private enum class MainTab(val label: String, val icon: ImageVector) {
    CHAT("对话", Icons.Rounded.ChatBubbleOutline),
    MONITOR("监控", Icons.Rounded.MonitorHeart),
    SETTINGS("设置", Icons.Rounded.Settings)
}

@Composable
fun AntigravityRoot(
    container: AppContainer,
    initialPairingUri: String? = null,
    onDeepLinkConsumed: () -> Unit = {}
) {
    val credentials by container.credentialsStore.credentials.collectAsState()
    val themePref by container.credentialsStore.themePreference.collectAsState()
    val connectionState by container.wsClient.connectionState.collectAsState()
    val activeRoute by container.activeRoute.collectAsState()
    val monitorState by container.monitorViewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(initialPairingUri) {
        if (!initialPairingUri.isNullOrBlank()) {
            val isOAuth = initialPairingUri.trim().startsWith("antigravity-remote://oauth", ignoreCase = true)
            if (isOAuth || credentials == null) {
                container.pairingViewModel.applyIncomingDeepLink(initialPairingUri, autoSubmitPair = false)
            }
            onDeepLinkConsumed()
        }
    }

    LaunchedEffect(credentials?.token) {
        val token = credentials?.token
        if (!token.isNullOrBlank()) {
            container.resolveAndConnect(reason = "startup_or_pair", forceReconnect = false)
        } else {
            container.wsClient.disconnect()
        }
    }

    val isDark = when (themePref) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }

    AntigravityTheme(themePreference = themePref) {
        if (credentials == null) {
            PairingScreen(viewModel = container.pairingViewModel)
        } else {
            val chatState by container.chatViewModel.uiState.collectAsState()
            var currentTab by rememberSaveable { mutableStateOf(MainTab.CHAT) }
            val tabStateHolder = rememberSaveableStateHolder()
            val chatListState = rememberLazyListState()
            var monitorSelectedTab by rememberSaveable { mutableIntStateOf(0) }
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

            BackHandler(enabled = drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }

            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = currentTab == MainTab.CHAT,
                drawerContent = {
                    SessionNavigationDrawerContent(
                        sessions = chatState.sessions,
                        activeSessionId = chatState.activeSession?.id,
                        usageMetrics = monitorState.usageMetrics,
                        onCloseDrawer = { scope.launch { drawerState.close() } },
                        onSelectSession = { sessionId ->
                            scope.launch { drawerState.close() }
                            container.chatViewModel.selectSession(sessionId)
                            currentTab = MainTab.CHAT
                        },
                        onCreateNewSession = {
                            scope.launch { drawerState.close() }
                            currentTab = MainTab.CHAT
                            container.chatViewModel.openNewSessionDialog(null)
                        },
                        onCreateNewFolder = {
                            scope.launch { drawerState.close() }
                            currentTab = MainTab.CHAT
                            container.chatViewModel.setNewFolderDialogVisible(true)
                        },
                        onCreateNewSessionInWorkspace = { workspacePath ->
                            scope.launch { drawerState.close() }
                            currentTab = MainTab.CHAT
                            container.chatViewModel.openNewSessionDialog(workspacePath)
                        },
                        onDeleteSession = { session ->
                            scope.launch { drawerState.close() }
                            container.chatViewModel.requestDeleteSession(session)
                        },
                        onOpenQuotaOverview = {
                            scope.launch { drawerState.close() }
                            monitorSelectedTab = 0
                            currentTab = MainTab.MONITOR
                        },
                        onOpenMonitor = {
                            scope.launch { drawerState.close() }
                            currentTab = MainTab.MONITOR
                        },
                        onOpenSwarmBoard = {
                            scope.launch { drawerState.close() }
                            container.monitorViewModel.openSwarmBoard(null)
                        }
                    )
                }
            ) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        PlayfulBottomNavigationBar(
                            currentTab = currentTab,
                            onSelectTab = { currentTab = it }
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        tabStateHolder.SaveableStateProvider(key = currentTab) {
                            when (currentTab) {
                                MainTab.CHAT -> ChatScreen(
                                    viewModel = container.chatViewModel,
                                    listState = chatListState,
                                    imageBaseUrl = credentials?.baseUrl.orEmpty(),
                                    imageToken = credentials?.token.orEmpty(),
                                    usageMetrics = monitorState.usageMetrics,
                                    onOpenDrawer = {
                                        scope.launch { drawerState.open() }
                                    },
                                    onOpenSwarmUi = { swarmId ->
                                        container.monitorViewModel.openSwarmBoard(swarmId)
                                    },
                                    onOpenQuotaOverview = {
                                        monitorSelectedTab = 0
                                        currentTab = MainTab.MONITOR
                                    },
                                    onReconnect = {
                                        container.resolveAndConnect(reason = "chat_banner_retry", forceReconnect = true)
                                    }
                                )

                                MainTab.MONITOR -> MonitorScreen(
                                    viewModel = container.monitorViewModel,
                                    isDarkTheme = isDark,
                                    selectedTab = monitorSelectedTab,
                                    onSelectTab = { monitorSelectedTab = it },
                                    onOpenSession = { sessionId ->
                                        container.chatViewModel.selectSession(sessionId)
                                        currentTab = MainTab.CHAT
                                    },
                                    onOpenSwarm = { swarmId ->
                                        container.monitorViewModel.openSwarmBoard(swarmId)
                                    },
                                    onReconnect = {
                                        container.resolveAndConnect(reason = "monitor_banner_retry", forceReconnect = true)
                                    }
                                )

                                MainTab.SETTINGS -> {
                                    val quotaNotifEnabled by container.credentialsStore.quotaNotificationEnabled.collectAsState()
                                    SettingsScreen(
                                        credentials = credentials,
                                        connectionState = connectionState,
                                        activeRoute = activeRoute,
                                        themePreference = themePref,
                                        quotaNotificationEnabled = quotaNotifEnabled,
                                        onQuotaNotificationToggle = { enabled ->
                                            container.credentialsStore.setQuotaNotificationEnabled(enabled)
                                            if (enabled) {
                                                container.monitorViewModel.refreshQuota()
                                            }
                                        },
                                        onThemeChange = container.credentialsStore::setThemePreference,
                                    onRouteModeChange = container::setRouteMode,
                                    onUpdateRemoteUrl = container::updateRemoteBaseUrl,
                                    onReconnect = {
                                        container.resolveAndConnect(reason = "settings_manual_reconnect", forceReconnect = true)
                                    },
                                    onUnpairConfirmed = {
                                        val creds = credentials
                                        scope.launch {
                                            if (creds != null) {
                                                container.apiClient.revoke(creds.baseUrl, creds.token, confirmed = true)
                                            }
                                            container.wsClient.disconnect()
                                            container.credentialsStore.clear()
                                        }
                                    }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (monitorState.showSwarmSheet) {
                SwarmBoardSheet(
                    swarms = monitorState.swarms,
                    activeSwarm = monitorState.activeSwarm,
                    selectedSwarmId = monitorState.selectedSwarmId,
                    isLoading = monitorState.isLoadingSwarm,
                    errorText = monitorState.swarmError,
                    onSelectSwarm = container.monitorViewModel::selectSwarm,
                    onRefresh = container.monitorViewModel::refreshActiveSwarm,
                    onDismiss = container.monitorViewModel::closeSwarmBoard
                )
            }
        }
    }
}

@Composable
private fun PlayfulBottomNavigationBar(
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit
) {
    val palette = LocalPlayfulPalette.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 1.5.dp,
                color = palette.inkBorder.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopCenter)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.03f else 0.96f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "navScale_${tab.name}"
                    )
                    val pillBg by animateColorAsState(
                        targetValue = if (selected) palette.coralTint else Color.Transparent,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "navBg_${tab.name}"
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (selected) palette.coral else MaterialTheme.colorScheme.onSurfaceVariant,
                        label = "navIcon_${tab.name}"
                    )
                    val interaction = remember { MutableInteractionSource() }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .clip(CircleShape)
                            .background(pillBg)
                            .then(
                                if (selected) {
                                    Modifier.border(BorderStroke(1.5.dp, palette.inkBorder), CircleShape)
                                } else {
                                    Modifier
                                }
                            )
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onSelectTab(tab) }
                            )
                            .padding(vertical = 10.dp, horizontal = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = iconTint,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}
