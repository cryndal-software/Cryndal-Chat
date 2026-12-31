/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import com.cryndal.chat.ui.components.ConnectPeerSheet
import com.cryndal.chat.ui.components.InAppUpdateDialog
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
    onConsumedOpenPeerId: () -> Unit = {}
) {
    val context = LocalContext.current
    val identity by viewModel.localIdentity.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val vaultFiles by viewModel.vaultFiles.collectAsStateWithLifecycle()
    val nodeStatus by viewModel.nodeStatus.collectAsStateWithLifecycle()
    val discoveredPeers by viewModel.discoveredPeers.collectAsStateWithLifecycle()
    val connectedPeerIds by viewModel.connectedPeerIds.collectAsStateWithLifecycle()
    val typingPeerIds by viewModel.typingPeerIds.collectAsStateWithLifecycle()
    val playingVoiceMsgId by viewModel.playingVoiceMsgId.collectAsStateWithLifecycle()
    val isRecordingVoice by viewModel.isRecordingVoice.collectAsStateWithLifecycle()
    val isConnecting by viewModel.isConnecting.collectAsStateWithLifecycle()
    val isBackupBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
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
                contentWindowInsets = if (isInDetailChat) WindowInsets(0, 0, 0, 0) else WindowInsets.safeDrawing,
                bottomBar = {
                    if (!useRail && !isInDetailChat) {
                        Column {
                            androidx.compose.material3.HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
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
                                activeRelays = viewModel.getActiveRelays(),
                                cacheSizeBytes = viewModel.getCacheSizeBytes(),
                                peerCount = peers.size,
                                sharedFilesCount = vaultFiles.size,
                                shareableToken = viewModel.buildShareableNodeToken(),
                                isBackupBusy = isBackupBusy,
                                updateState = updateState,
                                onExportBackup = { uri, password -> viewModel.exportEncryptedBackup(context, uri, password) },
                                onImportBackup = { uri, password -> viewModel.importEncryptedBackup(context, uri, password) },
                                onCompressAvatar = { uri -> viewModel.compressAvatarFromUri(context, uri) },
                                onSaveProfile = { name, bio, avatar -> viewModel.updateProfile(name, bio, avatar) },
                                onUpdatePhone = { phone, dialCode -> viewModel.updatePhoneNumber(phone, dialCode) },
                                onFeedback = { msg -> viewModel.postFeedback(msg) },
                                onSetNotifications = { viewModel.setNotificationsEnabled(it) },
                                onSetBackgroundService = { viewModel.setBackgroundServiceEnabled(it) },
                                onSetAutoDiscovery = { viewModel.setAutoDiscovery(it) },
                                onSetOfflineMesh = { viewModel.setOfflineMesh(it) },
                                onSetWanRendezvous = { viewModel.setWanRendezvous(it) },
                                onSetSendReadReceipts = { viewModel.setSendReadReceipts(it) },
                                onSetSendTypingIndicators = { viewModel.setSendTypingIndicators(it) },
                                onSetDefaultDisappearMs = { viewModel.setDefaultDisappearMs(it) },
                                onSetCustomRelays = { viewModel.setCustomRelays(it) },
                                onSetNtfyEnabled = { viewModel.setNtfyEnabled(it) },
                                onSetNtfyServerUrl = { viewModel.setNtfyServerUrl(it) },
                                onResetNtfyTopic = { viewModel.resetNtfyTopic() },
                                onClearCache = { viewModel.clearMediaCache() },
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
                            val isPeerTyping = typingPeerIds.contains(peerId)

                            LaunchedEffect(peerId, messages.size) {
                                viewModel.markPeerRead(peerId)
                            }

                            ChatScreen(
                                peer = peer,
                                messages = messages,
                                localIdentity = currentIdentity,
                                allPeers = peers,
                                myShareableToken = viewModel.buildShareableNodeToken(),
                                isOnline = isOnline,
                                isPeerTyping = isPeerTyping,
                                isRecordingVoice = isRecordingVoice,
                                playingVoiceMsgId = playingVoiceMsgId,
                                hasMeshNeighbors = connectedPeerIds.isNotEmpty(),
                                isConnecting = isConnecting,
                                relayConnected = nodeStatus.relayCount > 0,
                                onBack = { navController.popBackStack() },
                                onChatOpened = { viewModel.onChatOpened(peerId) },
                                onTyping = { viewModel.sendTyping(peerId) },
                                onSendMessage = { text, replyToId, replyToPreview, replyToSender ->
                                    viewModel.sendMessage(peerId, text, replyToId, replyToPreview, replyToSender)
                                },
                                onSendFileUri = { uri -> viewModel.sendPickedFile(context, peerId, uri) },
                                onStartVoiceRecording = { viewModel.startVoiceNoteRecording() },
                                onStopAndSendVoice = { viewModel.stopAndSendVoiceNote(peerId) },
                                onCancelVoiceRecording = { viewModel.cancelVoiceNoteRecording() },
                                onToggleVoicePlayback = { msgId, path -> viewModel.toggleVoiceNotePlayback(msgId, path) },
                                onEditMessage = { msgId, newText -> viewModel.editMessage(peerId, msgId, newText) },
                                onDeleteMessage = { msgId -> viewModel.deleteMessage(peerId, msgId) },
                                onToggleReaction = { msgId, emoji -> viewModel.toggleReaction(peerId, msgId, emoji) },
                                onTogglePin = { msgId, pinned -> viewModel.togglePinMessage(peerId, msgId, pinned) },
                                onSetDisappearTimer = { durationMs -> viewModel.setDisappearTimer(peerId, durationMs) },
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
