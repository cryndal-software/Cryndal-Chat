package com.cryndal.chat.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.cryndal.chat.R
import com.cryndal.chat.p2p.CallState
import com.cryndal.chat.ui.components.ConnectPeerSheet
import com.cryndal.chat.ui.components.InAppUpdateDialog
import com.cryndal.chat.ui.components.IncomingCallBanner
import com.cryndal.chat.ui.screens.CallScreen
import com.cryndal.chat.ui.screens.ChatScreen
import com.cryndal.chat.ui.screens.ChatsScreen
import com.cryndal.chat.ui.screens.DiscoveryScreen
import com.cryndal.chat.ui.screens.IdentityScreen
import com.cryndal.chat.ui.screens.OnboardingScreen
import com.cryndal.chat.ui.screens.VaultScreen

object CryndalRoutes {
    const val CHATS = "chats"
    const val RADAR = "radar"
    const val VAULT = "vault"
    const val IDENTITY = "identity"
    const val CHAT_DETAIL = "chat/{peerId}"

    fun chatDetail(peerId: String): String = "chat/${Uri.encode(peerId)}"
}

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

@Composable
fun CryndalAppRoot(
    viewModel: CryndalViewModel,
    pendingOpenPeerId: String? = null,
    pendingOpenCall: Boolean = false,
    onConsumedOpenPeerId: () -> Unit = {},
    onConsumedOpenCall: () -> Unit = {}
) {
    val context = LocalContext.current
    val identity by viewModel.localIdentity.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val vaultFiles by viewModel.vaultFiles.collectAsStateWithLifecycle()
    val callLogs by viewModel.callLogs.collectAsStateWithLifecycle()
    val nodeStatus by viewModel.nodeStatus.collectAsStateWithLifecycle()
    val discoveredPeers by viewModel.discoveredPeers.collectAsStateWithLifecycle()
    val connectedPeerIds by viewModel.connectedPeerIds.collectAsStateWithLifecycle()
    val callState by viewModel.callState.collectAsStateWithLifecycle()
    val localAudioLevel by viewModel.localAudioLevel.collectAsStateWithLifecycle()
    val remoteAudioLevel by viewModel.remoteAudioLevel.collectAsStateWithLifecycle()
    val isConnecting by viewModel.isConnecting.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshUpdateInstallPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    var showConnectSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val currentIdentity = identity ?: return

    if (!currentIdentity.isInitialized) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { _ ->
            OnboardingScreen(
                onCompressAvatar = { uri -> viewModel.compressAvatarFromUri(context, uri) },
                onInitialize = { name, phone, dialCode, bio, avatarB64 ->
                    viewModel.initializeNode(name, phone, dialCode, bio, avatarB64)
                }
            )
        }
        return
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isInDetailChat = currentDestination?.route?.startsWith("chat/") == true

    var showFullScreenIncomingCall by remember { mutableStateOf(false) }

    LaunchedEffect(pendingOpenCall, callState) {
        if (pendingOpenCall && callState is CallState.IncomingRinging) {
            showFullScreenIncomingCall = true
            onConsumedOpenCall()
        } else if (callState !is CallState.IncomingRinging) {
            showFullScreenIncomingCall = false
            if (pendingOpenCall) onConsumedOpenCall()
        }
    }

    LaunchedEffect(pendingOpenPeerId, currentIdentity.isInitialized) {
        if (!pendingOpenPeerId.isNullOrBlank()) {
            navController.navigate(CryndalRoutes.chatDetail(pendingOpenPeerId)) {
                launchSingleTop = true
            }
            onConsumedOpenPeerId()
        }
    }

    val tabs = remember {
        listOf(
            NavTab(CryndalRoutes.CHATS, R.string.nav_chats, Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline, "tab_chats"),
            NavTab(CryndalRoutes.RADAR, R.string.nav_radar, Icons.Filled.Radar, Icons.Outlined.Radar, "tab_radar"),
            NavTab(CryndalRoutes.VAULT, R.string.nav_vault, Icons.Filled.Folder, Icons.Outlined.Folder, "tab_vault"),
            NavTab(CryndalRoutes.IDENTITY, R.string.nav_identity, Icons.Filled.Person, Icons.Outlined.PersonOutline, "tab_identity")
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 680.dp && !isInDetailChat

            Scaffold(
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = if (isInDetailChat) {
                            Modifier
                                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                                .padding(bottom = 72.dp)
                        } else {
                            Modifier
                        }
                    )
                },
                contentWindowInsets = if (isInDetailChat) WindowInsets.statusBars else WindowInsets.safeDrawing,
                bottomBar = {
                    if (!useRail && !isInDetailChat) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            tabs.forEach { tab ->
                                val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(tab.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.tag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            tabs.forEach { tab ->
                                val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(tab.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.tag)
                                )
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = CryndalRoutes.CHATS,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable(CryndalRoutes.CHATS) {
                            ChatsScreen(
                                peers = peers,
                                connectedPeerIds = connectedPeerIds,
                                nodeStatus = nodeStatus,
                                notificationsEnabled = currentIdentity.notificationsEnabled,
                                onOpenChat = { peerId ->
                                    navController.navigate(CryndalRoutes.chatDetail(peerId))
                                },
                                onOpenRadar = {
                                    navController.navigate(CryndalRoutes.RADAR) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onOpenConnectSheet = { showConnectSheet = true }
                            )
                        }

                        composable(CryndalRoutes.RADAR) {
                            DiscoveryScreen(
                                nodeStatus = nodeStatus,
                                discoveredPeers = discoveredPeers,
                                shareableToken = viewModel.buildShareableNodeToken(),
                                offlineMeshEnabled = currentIdentity.offlineMeshEnabled,
                                isConnecting = isConnecting,
                                onRefresh = { viewModel.refreshDiscovery() },
                                onGrantMeshPermissions = { viewModel.onMeshPermissionsGranted() },
                                onConnectDiscovered = { disc ->
                                    viewModel.connectDiscoveredPeer(disc) { peerId ->
                                        navController.navigate(CryndalRoutes.chatDetail(peerId))
                                    }
                                },
                                onOpenConnectSheet = { showConnectSheet = true },
                                onRunLoopbackTest = {
                                    viewModel.runLoopbackTest { peerId ->
                                        navController.navigate(CryndalRoutes.chatDetail(peerId))
                                    }
                                },
                                onCopyFeedback = { msg -> viewModel.postFeedback(msg) }
                            )
                        }

                        composable(CryndalRoutes.VAULT) {
                            VaultScreen(
                                files = vaultFiles,
                                onOpenFile = { path, mime ->
                                    viewModel.openVaultFile(context, path, mime)
                                }
                            )
                        }

                        composable(CryndalRoutes.IDENTITY) {
                            IdentityScreen(
                                identity = currentIdentity,
                                nodeStatus = nodeStatus,
                                callLogs = callLogs,
                                updateState = updateState,
                                onCompressAvatar = { uri -> viewModel.compressAvatarFromUri(context, uri) },
                                onSaveProfile = { name, bio, avatar -> viewModel.updateProfile(name, bio, avatar) },
                                onUpdatePhone = { phone, dialCode -> viewModel.updatePhoneNumber(phone, dialCode) },
                                onSetNotifications = { viewModel.setNotificationsEnabled(it) },
                                onSetBackgroundService = { viewModel.setBackgroundServiceEnabled(it) },
                                onSetAutoDiscovery = { viewModel.setAutoDiscovery(it) },
                                onSetOfflineMesh = { viewModel.setOfflineMesh(it) },
                                onSetWanRendezvous = { viewModel.setWanRendezvous(it) },
                                onSetThemeMode = { viewModel.setThemeMode(it) },
                                onCheckForUpdates = { viewModel.checkForUpdatesManual() },
                                onSaveUpdateSource = { viewModel.setUpdateSource(it) },
                                onRotateKeys = { viewModel.rotateKeys() },
                                onWipeAll = { viewModel.wipeAllData() }
                            )
                        }

                        composable(
                            route = CryndalRoutes.CHAT_DETAIL,
                            arguments = listOf(navArgument("peerId") { type = NavType.StringType })
                        ) { backStack ->
                            val peerId = backStack.arguments?.getString("peerId").orEmpty()
                            val peer by viewModel.observePeer(peerId).collectAsStateWithLifecycle(initialValue = null)
                            val messages by viewModel.observeMessages(peerId).collectAsStateWithLifecycle(initialValue = emptyList())
                            val isOnline = connectedPeerIds.contains(peerId)

                            LaunchedEffect(peerId, messages.size) {
                                viewModel.markPeerRead(peerId)
                            }

                            ChatScreen(
                                peer = peer,
                                messages = messages,
                                isOnline = isOnline,
                                hasMeshNeighbors = connectedPeerIds.isNotEmpty(),
                                isConnecting = isConnecting,
                                relayConnected = nodeStatus.relayCount > 0,
                                onBack = { navController.popBackStack() },
                                onChatOpened = { viewModel.onChatOpened(peerId) },
                                onSendMessage = { text -> viewModel.sendMessage(peerId, text) },
                                onSendFileUri = { uri -> viewModel.sendPickedFile(context, peerId, uri) },
                                onStartCall = { viewModel.startVoiceCall(peerId) },
                                onToggleVerified = { verified -> viewModel.setPeerVerified(peerId, verified) },
                                onReconnectPeer = { p -> viewModel.reconnectSavedPeer(p) },
                                onOpenVaultFile = { path, mime ->
                                    viewModel.openVaultFile(context, path, mime)
                                },
                                onDeleteHistory = { viewModel.deletePeerHistory(peerId) },
                                onShowMessage = { msg -> viewModel.postFeedback(msg) }
                            )
                        }
                    }
                }
            }
        }

        val callMicLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                viewModel.acceptCall()
            } else {
                viewModel.postFeedback("Microphone permission is needed to answer voice calls.")
            }
        }
        val acceptWithMicCheck = {
            val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                viewModel.acceptCall()
            } else {
                callMicLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }

        val incoming = callState as? CallState.IncomingRinging
        if (incoming != null && !showFullScreenIncomingCall) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                IncomingCallBanner(
                    callState = incoming,
                    onAccept = acceptWithMicCheck,
                    onDecline = { viewModel.declineCall() }
                )
            }
        }

        val activeCallPeerId = when (val cs = callState) {
            is CallState.OutgoingRinging -> cs.peerId
            is CallState.IncomingRinging -> cs.peerId
            is CallState.Active -> cs.peerId
            CallState.Idle -> ""
        }
        val activeCallAvatar = remember(activeCallPeerId, peers) {
            peers.firstOrNull { it.peerId == activeCallPeerId }?.avatarB64.orEmpty()
        }

        AnimatedVisibility(
            visible = callState is CallState.OutgoingRinging ||
                callState is CallState.Active ||
                (callState is CallState.IncomingRinging && showFullScreenIncomingCall),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            CallScreen(
                callState = callState,
                peerAvatarB64 = activeCallAvatar,
                localAudioLevel = localAudioLevel,
                remoteAudioLevel = remoteAudioLevel,
                onAccept = acceptWithMicCheck,
                onDecline = { viewModel.declineCall() },
                onEndCall = { viewModel.endCall() },
                onToggleMute = { viewModel.toggleMute() },
                onToggleSpeaker = { viewModel.toggleSpeaker() }
            )
        }

        if (showConnectSheet) {
            ConnectPeerSheet(
                defaultDialCode = currentIdentity.countryDialCode,
                isConnecting = isConnecting,
                onDismiss = { showConnectSheet = false },
                onConnectInput = { input, dialCode ->
                    viewModel.connectUsingInput(input, dialCode) { peerId ->
                        showConnectSheet = false
                        navController.navigate(CryndalRoutes.chatDetail(peerId))
                    }
                },
                onRunLoopbackTest = {
                    viewModel.runLoopbackTest { peerId ->
                        showConnectSheet = false
                        navController.navigate(CryndalRoutes.chatDetail(peerId))
                    }
                }
            )
        }

        InAppUpdateDialog(
            updateState = updateState,
            onDownload = { info -> viewModel.downloadUpdate(info) },
            onInstall = { file -> viewModel.installUpdate(file) },
            onDismiss = { viewModel.dismissUpdateDialog() }
        )
    }
}
