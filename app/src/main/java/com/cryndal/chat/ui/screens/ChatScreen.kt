/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.cryndal.chat.data.local.DisappearTimers
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.MessageType
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ReactionsHelper
import com.cryndal.chat.service.CryndalNotificationHelper
import com.cryndal.chat.ui.components.ChatActionRow
import com.cryndal.chat.ui.components.ChatAttachmentSheet
import com.cryndal.chat.ui.components.ChatWallpaperBackground
import com.cryndal.chat.ui.components.DayDividerPill
import com.cryndal.chat.ui.components.EmptyChatWelcomeCard
import com.cryndal.chat.ui.components.FileMessageBubble
import com.cryndal.chat.ui.components.FullscreenImageDialog
import com.cryndal.chat.ui.components.PeerAvatar
import com.cryndal.chat.ui.components.PeerProfileSheet
import com.cryndal.chat.ui.components.RichChatPayload
import com.cryndal.chat.ui.components.SafetyVerifySheet
import com.cryndal.chat.ui.components.ShareContactDialog
import com.cryndal.chat.ui.components.TextMessageBubble
import com.cryndal.chat.ui.components.VoiceNoteBubble
import com.cryndal.chat.ui.components.friendlyTransportLabel
import com.cryndal.chat.ui.components.isSameDay
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    peer: PeerEntity?,
    messages: List<MessageEntity>,
    localIdentity: LocalNodeIdentity? = null,
    allPeers: List<PeerEntity> = emptyList(),
    myShareableToken: String? = null,
    isOnline: Boolean,
    isPeerTyping: Boolean = false,
    isRecordingVoice: Boolean = false,
    playingVoiceMsgId: String? = null,
    hasMeshNeighbors: Boolean,
    isConnecting: Boolean = false,
    relayConnected: Boolean = false,
    onBack: () -> Unit,
    onChatOpened: () -> Unit = {},
    onTyping: () -> Unit = {},
    onSendMessage: (
        text: String,
        replyToId: String?,
        replyToPreview: String?,
        replyToSender: String?
    ) -> Unit,
    onSendFileUri: (Uri) -> Unit,
    onStartVoiceRecording: () -> Unit = {},
    onStopAndSendVoice: () -> Unit = {},
    onCancelVoiceRecording: () -> Unit = {},
    onToggleVoicePlayback: (msgId: String, localPath: String) -> Unit = { _, _ -> },
    onEditMessage: (msgId: String, newText: String) -> Unit = { _, _ -> },
    onDeleteMessage: (msgId: String) -> Unit = {},
    onToggleReaction: (msgId: String, emoji: String) -> Unit = { _, _ -> },
    onTogglePin: (msgId: String, pinned: Boolean) -> Unit = { _, _ -> },
    onSetDisappearTimer: (Long) -> Unit = {},
    onToggleVerified: (Boolean) -> Unit,
    onReconnectPeer: (PeerEntity) -> Unit,
    onOpenVaultFile: (String, String?) -> Unit,
    onDeleteHistory: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var showVerifySheet by remember { mutableStateOf(false) }
    var showProfileSheet by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showContactDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDisappearDialog by remember { mutableStateOf(false) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replyingTo by remember { mutableStateOf<MessageEntity?>(null) }
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var selectedActionMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var previewImageMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var recordElapsedSec by remember { mutableLongStateOf(0L) }
    var didInitialScroll by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val canMeshHop = hasMeshNeighbors && (peer?.identityPublicKey?.isNotEmpty() == true)
    val canRelay = peer?.relayPubHex?.length == 64
    val peerName = peer?.displayName ?: "Friend"
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val displayedMessages = remember(messages, searchQuery, isSearchOpen) {
        if (!isSearchOpen || searchQuery.isBlank()) messages
        else {
            val q = searchQuery.trim().lowercase()
            messages.filter { msg ->
                !msg.isDeleted && (
                    RichChatPayload.readablePreview(msg.textContent).lowercase().contains(q) ||
                        (msg.fileName?.lowercase()?.contains(q) == true)
                    )
            }
        }
    }

    val pinnedMessage = remember(messages) {
        messages.lastOrNull { it.isPinned && !it.isDeleted }
    }

    val activePeerId = peer?.peerId
    LaunchedEffect(activePeerId) {
        if (!activePeerId.isNullOrBlank()) {
            onChatOpened()
        }
    }
    DisposableEffect(activePeerId) {
        CryndalNotificationHelper.activeChatPeerId = activePeerId
        onDispose {
            onCancelVoiceRecording()
            if (CryndalNotificationHelper.activeChatPeerId == activePeerId) {
                CryndalNotificationHelper.activeChatPeerId = null
            }
        }
    }

    LaunchedEffect(isRecordingVoice) {
        if (isRecordingVoice) {
            recordElapsedSec = 0L
            while (isRecordingVoice) {
                delay(1000L)
                recordElapsedSec += 1L
                if (recordElapsedSec >= 25L) {
                    onStopAndSendVoice()
                    break
                }
            }
        } else {
            recordElapsedSec = 0L
        }
    }

    val cameraTakePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            onSendFileUri(uri)
        }
    }

    val launchCameraCapture: () -> Unit = {
        runCatching {
            val dir = File(context.cacheDir, "camera_photos").apply { mkdirs() }
            val photoFile = File(dir, "cryndal_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
            pendingCameraUri = uri
            cameraTakePictureLauncher.launch(uri)
        }.onFailure {
            pendingCameraUri = null
            onShowMessage("Could not open camera on this device.")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            onShowMessage("Camera permission is needed to take photos.")
        }
    }

    val openCameraWithCheck: () -> Unit = {
        if (!isOnline) {
            onShowMessage("Connect directly (same Wi-Fi/Bluetooth) to send camera photos.")
        } else {
            val hasCam = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasCam) {
                launchCameraCapture()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onSendFileUri(uri)
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onSendFileUri(uri)
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onSendFileUri(uri)
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onSendFileUri(uri)
    }

    val sendLocationFromDevice: () -> Unit = {
        sendCurrentLocationSafe(
            context = context,
            onLocationFound = { loc ->
                onSendMessage(
                    RichChatPayload.encodeLocation(loc.latitude, loc.longitude),
                    null,
                    null,
                    null
                )
            },
            onStatus = onShowMessage
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fine = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fine || coarse) {
            sendLocationFromDevice()
        } else {
            onShowMessage("Location permission is required to share your location.")
        }
    }

    val shareLocationWithPermission = {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine || hasCoarse) {
            sendLocationFromDevice()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartVoiceRecording()
        } else {
            onShowMessage("Microphone permission is needed for voice notes.")
        }
    }

    val startVoiceWithPermission = {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            onStartVoiceRecording()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(activePeerId, displayedMessages.size, isSearchOpen) {
        if (!isSearchOpen && displayedMessages.isNotEmpty()) {
            val targetIndex = displayedMessages.size
            if (!didInitialScroll) {
                didInitialScroll = true
                listState.scrollToItem(targetIndex)
            } else {
                listState.animateScrollToItem(targetIndex)
            }
        }
    }

    val canReconnect = !isOnline && peer != null && (
        peer.lastPort > 0 ||
            peer.publicUdpPort > 0 ||
            peer.relayPubHex.isNotEmpty() ||
            peer.bluetoothAddress.isNotEmpty() ||
            peer.phoneNumber.isNotEmpty()
        )
    val requireDirectHint = "Connect directly (same Wi-Fi/Bluetooth) to send large media. Location, Contact & Voice Notes work everywhere!"

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = Color.Transparent,
        topBar = {
            Column {
                TopAppBar(
                    windowInsets = WindowInsets.statusBars,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (isDark) Color(0xFF0E1A24).copy(alpha = 0.96f) else MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (isSearchOpen) {
                                    isSearchOpen = false
                                    searchQuery = ""
                                } else {
                                    onBack()
                                }
                            },
                            modifier = Modifier.testTag("chat_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    title = {
                        if (isSearchOpen) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                shape = RoundedCornerShape(24.dp),
                                placeholder = { Text("Search messages...") },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("chat_search_input")
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(enabled = peer != null) { showProfileSheet = true }
                                    .padding(vertical = 4.dp, horizontal = 2.dp)
                                    .testTag("chat_header_profile_button")
                            ) {
                                PeerAvatar(
                                    name = peerName,
                                    isOnline = isOnline,
                                    avatarB64 = peer?.avatarB64.orEmpty(),
                                    size = 40.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = peerName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (peer?.isVerified == true) {
                                            Icon(
                                                imageVector = Icons.Filled.VerifiedUser,
                                                contentDescription = "Verified",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        val isActive = isPeerTyping || isOnline || canMeshHop || (canRelay && relayConnected)
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (isActive) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                                )
                                        )
                                        Text(
                                            text = when {
                                                isConnecting -> "Syncing..."
                                                isPeerTyping -> "typing..."
                                                isOnline -> friendlyTransportLabel(peer?.transportMode.orEmpty())
                                                canMeshHop -> "Mesh ready"
                                                canRelay && relayConnected -> "Relay active"
                                                canRelay -> "Queued safely"
                                                else -> "Offline"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isActive || isConnecting) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        if (!isSearchOpen) {
                            if (canReconnect && peer != null) {
                                IconButton(
                                    onClick = { if (!isConnecting) onReconnectPeer(peer) },
                                    enabled = !isConnecting,
                                    modifier = Modifier.testTag("reconnect_peer_banner")
                                ) {
                                    if (isConnecting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Sync,
                                            contentDescription = "Sync",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { isSearchOpen = true },
                                modifier = Modifier.testTag("chat_search_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = "Search messages",
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    modifier = Modifier.testTag("chat_more_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = "More options"
                                    )
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (peer?.isVerified == true) "Security code (Verified)" else "Verify security code") },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.VerifiedUser,
                                                contentDescription = null,
                                                tint = if (peer?.isVerified == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        },
                                        enabled = peer != null,
                                        onClick = {
                                            showOverflowMenu = false
                                            showVerifySheet = true
                                        },
                                        modifier = Modifier.testTag("chat_verify_button")
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            val timerLabel = DisappearTimers.label(peer?.disappearAfterMs ?: 0L)
                                            Text("Disappearing: $timerLabel")
                                        },
                                        leadingIcon = { Icon(Icons.Filled.Timer, contentDescription = null) },
                                        enabled = peer != null,
                                        onClick = {
                                            showOverflowMenu = false
                                            showDisappearDialog = true
                                        },
                                        modifier = Modifier.testTag("chat_disappear_menu_item")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("View profile") },
                                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                                        enabled = peer != null,
                                        onClick = {
                                            showOverflowMenu = false
                                            showProfileSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete chat", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            onDeleteHistory()
                                            onBack()
                                        },
                                        modifier = Modifier.testTag("chat_delete_button")
                                    )
                                }
                            }
                        }
                    }
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            ChatWallpaperBackground()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxSize()
                ) {
                    // Pinned Message Banner
                    AnimatedVisibility(visible = pinnedMessage != null && !isSearchOpen) {
                        pinnedMessage?.let { pinned ->
                            Surface(
                                color = if (isDark) Color(0xFF12222E).copy(alpha = 0.94f) else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val idx = displayedMessages.indexOfFirst { it.id == pinned.id }
                                        if (idx >= 0) {
                                            scope.launch { listState.animateScrollToItem(idx + 1) }
                                        }
                                    }
                                    .testTag("pinned_message_banner")
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(26.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(MaterialTheme.colorScheme.primary)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Pinned message",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = if (pinned.type == MessageType.VOICE_NOTE) {
                                                    "Voice note"
                                                } else {
                                                    RichChatPayload.readablePreview(pinned.textContent)
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { onTogglePin(pinned.id, false) },
                                            modifier = Modifier.testTag("unpin_message_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Unpin message",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                }
                            }
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp, bottom = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (isDark) Color(0xFF13222E).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.85f),
                                    border = BorderStroke(
                                        0.5.dp,
                                        if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.08f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Lock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        val timerSuffix = if ((peer?.disappearAfterMs ?: 0L) > 0L) {
                                            " · ${DisappearTimers.label(peer!!.disappearAfterMs)}"
                                        } else ""
                                        Text(
                                            text = "End-to-end encrypted$timerSuffix",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (displayedMessages.isEmpty() && !isSearchOpen) {
                            item {
                                EmptyChatWelcomeCard(
                                    peerName = peerName,
                                    avatarB64 = peer?.avatarB64.orEmpty(),
                                    isOnline = isOnline,
                                    onSayHi = { onSendMessage("Hi $peerName!", null, null, null) }
                                )
                            }
                        }

                        itemsIndexed(displayedMessages, key = { _, msg -> msg.id }) { index, msg ->
                            val prev = displayedMessages.getOrNull(index - 1)
                            val showDayDivider = prev == null || !isSameDay(prev.timestamp, msg.timestamp)
                            val isGroupedWithPrev = !showDayDivider &&
                                prev != null &&
                                prev.isOutgoing == msg.isOutgoing &&
                                (msg.timestamp - prev.timestamp) < 5 * 60_000L
                            val topSpace = if (isGroupedWithPrev) 1.dp else 6.dp
                            Column {
                                if (showDayDivider) {
                                    DayDividerPill(timestampMs = msg.timestamp)
                                }
                                Box(modifier = Modifier.padding(top = topSpace)) {
                                    when (msg.type) {
                                        MessageType.FILE -> FileMessageBubble(
                                            msg = msg,
                                            onOpenFile = { path, mime -> onOpenVaultFile(path, mime) },
                                            onPreviewImage = { previewImageMessage = msg },
                                            onLongClick = { if (!msg.isDeleted) selectedActionMessage = msg }
                                        )
                                        MessageType.VOICE_NOTE -> VoiceNoteBubble(
                                            msg = msg,
                                            isPlaying = playingVoiceMsgId == msg.id,
                                            onTogglePlay = {
                                                msg.fileLocalPath?.let { path ->
                                                    onToggleVoicePlayback(msg.id, path)
                                                }
                                            },
                                            onLongClick = { if (!msg.isDeleted) selectedActionMessage = msg }
                                        )
                                        else -> TextMessageBubble(
                                            msg = msg,
                                            isGrouped = isGroupedWithPrev,
                                            onFeedback = onShowMessage,
                                            onLongClick = { if (!msg.isDeleted) selectedActionMessage = msg }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Floating Reply / Edit Pill above composer
                    AnimatedVisibility(visible = replyingTo != null || editingMessage != null) {
                        val activeMsg = editingMessage ?: replyingTo
                        if (activeMsg != null) {
                            val isEditing = editingMessage != null
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (isDark) Color(0xFF162431) else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    0.6.dp,
                                    if (isDark) Color.White.copy(alpha = 0.09f) else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isEditing) Icons.Filled.Edit else Icons.AutoMirrored.Filled.Reply,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isEditing) "Editing message" else {
                                                if (activeMsg.isOutgoing) "Replying to yourself" else "Replying to $peerName"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = if (activeMsg.type == MessageType.VOICE_NOTE) {
                                                "Voice note"
                                            } else {
                                                RichChatPayload.readablePreview(activeMsg.textContent)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (isEditing) draft = ""
                                            editingMessage = null
                                            replyingTo = null
                                        },
                                        modifier = Modifier.testTag("cancel_reply_edit_button")
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = "Cancel", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Floating Translucent Pill Composer / Voice Recorder Bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        if (isRecordingVoice) {
                            Surface(
                                shape = RoundedCornerShape(28.dp),
                                color = if (isDark) Color(0xFF162431) else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    0.6.dp,
                                    if (isDark) Color.White.copy(alpha = 0.09f) else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    IconButton(
                                        onClick = onCancelVoiceRecording,
                                        modifier = Modifier
                                            .requiredSize(48.dp)
                                            .testTag("voice_record_cancel_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = "Cancel voice note",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.error)
                                        )
                                        Text(
                                            text = "Recording  0:%02d / 0:25".format(recordElapsedSec),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                    }
                                    Surface(
                                        onClick = onStopAndSendVoice,
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .requiredSize(48.dp)
                                            .testTag("voice_record_send_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.Stop,
                                                contentDescription = "Stop and send voice note",
                                                tint = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(26.dp),
                                    color = if (isDark) Color(0xFF162431).copy(alpha = 0.96f) else Color.White.copy(alpha = 0.96f),
                                    border = BorderStroke(
                                        0.7.dp,
                                        if (isDark) Color.White.copy(alpha = 0.1f) else Color(0xFF0F172A).copy(alpha = 0.1f)
                                    ),
                                    shadowElevation = 2.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Bottom,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        IconButton(
                                            onClick = { showAttachSheet = true },
                                            modifier = Modifier
                                                .requiredSize(48.dp)
                                                .testTag("chat_attach_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Add,
                                                contentDescription = "Share attachment",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(23.dp)
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(
                                                    end = if (draft.isEmpty()) 2.dp else 16.dp,
                                                    top = 13.dp,
                                                    bottom = 13.dp
                                                ),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            if (draft.isEmpty()) {
                                                Text(
                                                    text = "Message",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            BasicTextField(
                                                value = draft,
                                                onValueChange = {
                                                    draft = it
                                                    if (it.isNotBlank() && editingMessage == null) onTyping()
                                                },
                                                minLines = 1,
                                                maxLines = 5,
                                                keyboardOptions = KeyboardOptions(
                                                    capitalization = KeyboardCapitalization.Sentences
                                                ),
                                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                                    color = MaterialTheme.colorScheme.onSurface
                                                ),
                                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("chat_message_input")
                                            )
                                        }
                                        if (draft.isEmpty()) {
                                            IconButton(
                                                onClick = openCameraWithCheck,
                                                modifier = Modifier
                                                    .requiredSize(48.dp)
                                                    .testTag("chat_camera_shortcut")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.CameraAlt,
                                                    contentDescription = "Take photo",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(21.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                val hasText = draft.isNotBlank()
                                if (hasText || editingMessage != null) {
                                    Surface(
                                        onClick = {
                                            val clean = draft.trim()
                                            if (clean.isEmpty()) return@Surface
                                            val editing = editingMessage
                                            if (editing != null) {
                                                onEditMessage(editing.id, clean)
                                                editingMessage = null
                                            } else {
                                                val rep = replyingTo
                                                val repPreview = rep?.let {
                                                    if (it.type == MessageType.VOICE_NOTE) {
                                                        "Voice note"
                                                    } else {
                                                        RichChatPayload.readablePreview(it.textContent).take(80)
                                                    }
                                                }
                                                val repSender = rep?.let {
                                                    if (it.isOutgoing) "You" else peerName
                                                }
                                                onSendMessage(clean, rep?.id, repPreview, repSender)
                                                replyingTo = null
                                            }
                                            draft = ""
                                        },
                                        enabled = hasText,
                                        shape = CircleShape,
                                        color = if (hasText) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        shadowElevation = if (hasText) 4.dp else 0.dp,
                                        modifier = Modifier
                                            .requiredSize(48.dp)
                                            .testTag("chat_send_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (editingMessage != null) Icons.Filled.Check else Icons.AutoMirrored.Filled.Send,
                                                contentDescription = if (editingMessage != null) "Save edit" else "Send message",
                                                tint = if (hasText) {
                                                    MaterialTheme.colorScheme.onPrimary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        onClick = startVoiceWithPermission,
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        shadowElevation = 4.dp,
                                        modifier = Modifier
                                            .requiredSize(48.dp)
                                            .testTag("chat_voice_note_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.Mic,
                                                contentDescription = "Record encrypted voice note",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // WhatsApp-style Attachment Bottom Sheet
    if (showAttachSheet) {
        ChatAttachmentSheet(
            isDirectOnline = isOnline,
            onCamera = openCameraWithCheck,
            onGallery = {
                if (isOnline) {
                    galleryPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                } else {
                    onShowMessage(requireDirectHint)
                }
            },
            onVideo = {
                if (isOnline) {
                    videoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                } else {
                    onShowMessage(requireDirectHint)
                }
            },
            onDocument = {
                if (isOnline) {
                    documentPicker.launch(arrayOf("*/*"))
                } else {
                    onShowMessage(requireDirectHint)
                }
            },
            onLocation = shareLocationWithPermission,
            onContact = { showContactDialog = true },
            onAudio = {
                if (isOnline) {
                    audioPicker.launch(arrayOf("audio/*"))
                } else {
                    onShowMessage(requireDirectHint)
                }
            },
            onVoiceNote = startVoiceWithPermission,
            onDismiss = { showAttachSheet = false }
        )
    }

    // Share Contact Picker Dialog
    if (showContactDialog) {
        ShareContactDialog(
            localIdentity = localIdentity,
            peers = allPeers,
            myShareableToken = myShareableToken,
            onSelect = { name, phone, nodeId, invite ->
                showContactDialog = false
                onSendMessage(
                    RichChatPayload.encodeContact(name, phone, nodeId, invite),
                    null,
                    null,
                    null
                )
            },
            onDismiss = { showContactDialog = false }
        )
    }

    // Message Action Dialog (Reactions + Reply + Copy + Pin + Edit + Delete)
    selectedActionMessage?.let { msg ->
        val isRichMsg = RichChatPayload.parse(msg.textContent) != null
        AlertDialog(
            onDismissRequest = { selectedActionMessage = null },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    val myEmoji = ReactionsHelper.parse(msg.reactionsJson)["me"]
                    ReactionsHelper.QUICK_EMOJIS.forEach { emoji ->
                        Surface(
                            onClick = {
                                onToggleReaction(msg.id, emoji)
                                selectedActionMessage = null
                            },
                            shape = CircleShape,
                            color = if (myEmoji == emoji) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier
                                .requiredSize(48.dp)
                                .testTag("react_emoji_$emoji")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(text = emoji, fontSize = 20.sp)
                            }
                        }
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ChatActionRow("Reply", Icons.AutoMirrored.Filled.Reply) {
                        editingMessage = null
                        replyingTo = msg
                        selectedActionMessage = null
                    }
                    if (msg.type == MessageType.TEXT && !msg.isDeleted) {
                        ChatActionRow("Copy text", Icons.Filled.ContentCopy) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(
                                ClipData.newPlainText(
                                    "Cryndal Message",
                                    RichChatPayload.readablePreview(msg.textContent)
                                )
                            )
                            onShowMessage("Copied to clipboard")
                            selectedActionMessage = null
                        }
                    }
                    ChatActionRow(if (msg.isPinned) "Unpin message" else "Pin message", Icons.Filled.PushPin) {
                        onTogglePin(msg.id, !msg.isPinned)
                        selectedActionMessage = null
                    }
                    if (msg.isOutgoing && msg.type == MessageType.TEXT && !msg.isDeleted && !isRichMsg) {
                        ChatActionRow("Edit message", Icons.Filled.Edit) {
                            replyingTo = null
                            editingMessage = msg
                            draft = msg.textContent
                            selectedActionMessage = null
                        }
                    }
                    if (msg.isOutgoing && !msg.isDeleted) {
                        ChatActionRow(
                            label = "Delete for everyone",
                            icon = Icons.Filled.DeleteOutline,
                            isError = true
                        ) {
                            onDeleteMessage(msg.id)
                            selectedActionMessage = null
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedActionMessage = null }) { Text("Close") }
            }
        )
    }

    // Disappearing Messages Timer Picker
    if (showDisappearDialog && peer != null) {
        val options = listOf(
            DisappearTimers.OFF to "Off (keep messages)",
            DisappearTimers.ONE_HOUR to "1 hour",
            DisappearTimers.ONE_DAY to "24 hours",
            DisappearTimers.SEVEN_DAYS to "7 days"
        )
        AlertDialog(
            onDismissRequest = { showDisappearDialog = false },
            title = { Text("Disappearing Messages") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "New messages in this chat automatically delete after the chosen timer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    options.forEach { (ms, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onSetDisappearTimer(ms)
                                    showDisappearDialog = false
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = peer.disappearAfterMs == ms,
                                onClick = {
                                    onSetDisappearTimer(ms)
                                    showDisappearDialog = false
                                }
                            )
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDisappearDialog = false }) { Text("Done") }
            }
        )
    }

    // In-chat Fullscreen Image Preview
    previewImageMessage?.let { imgMsg ->
        val file = imgMsg.fileLocalPath?.let { File(it) }
        if (file != null && file.exists()) {
            FullscreenImageDialog(
                file = file,
                title = imgMsg.fileName ?: "Photo",
                onOpenExternal = { onOpenVaultFile(file.absolutePath, imgMsg.fileMimeType) },
                onDismiss = { previewImageMessage = null }
            )
        }
    }

    if (showProfileSheet && peer != null) {
        PeerProfileSheet(
            peer = peer,
            isOnline = isOnline,
            onVerifySafety = { showVerifySheet = true },
            onDismiss = { showProfileSheet = false }
        )
    }

    if (showVerifySheet && peer != null) {
        SafetyVerifySheet(
            peerName = peer.displayName,
            fingerprint = peer.fingerprint,
            isVerified = peer.isVerified,
            onToggleVerified = onToggleVerified,
            onDismiss = { showVerifySheet = false }
        )
    }
}

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private fun sendCurrentLocationSafe(
    context: Context,
    onLocationFound: (Location) -> Unit,
    onStatus: (String) -> Unit
) {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    if (lm == null) {
        onStatus("Location service unavailable on this device.")
        return
    }
    val providers = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER
    )
    val bestCached = providers.mapNotNull { provider ->
        runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
    }.maxByOrNull { it.time }

    val ageMs = bestCached?.let { System.currentTimeMillis() - it.time } ?: Long.MAX_VALUE
    if (bestCached != null && ageMs < 15 * 60_000L) {
        onLocationFound(bestCached)
        return
    }

    val activeProvider = when {
        runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
            LocationManager.GPS_PROVIDER
        runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
            LocationManager.NETWORK_PROVIDER
        else -> null
    }
    if (activeProvider == null) {
        if (bestCached != null) {
            onLocationFound(bestCached)
        } else {
            onStatus("Turn on GPS / Location and try again.")
        }
        return
    }

    onStatus("Getting current location...")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            lm.getCurrentLocation(
                activeProvider,
                CancellationSignal(),
                ContextCompat.getMainExecutor(context)
            ) { loc ->
                if (loc != null) {
                    onLocationFound(loc)
                } else if (bestCached != null) {
                    onLocationFound(bestCached)
                } else {
                    onStatus("Could not get GPS fix. Try moving near a window.")
                }
            }
        }.onFailure {
            onStatus("Could not read location. Check GPS settings.")
        }
    } else {
        runCatching {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    onLocationFound(location)
                }
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            lm.requestSingleUpdate(activeProvider, listener, Looper.getMainLooper())
        }.onFailure {
            if (bestCached != null) onLocationFound(bestCached)
            else onStatus("Could not get GPS fix. Check Location settings.")
        }
    }
}
