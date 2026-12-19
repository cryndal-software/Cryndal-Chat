package com.cryndal.chat.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.cryndal.chat.data.local.DeliveryStatus
import com.cryndal.chat.data.local.DisappearTimers
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.MessageType
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ReactionsHelper
import com.cryndal.chat.data.local.TransferStatus
import com.cryndal.chat.service.CryndalNotificationHelper
import com.cryndal.chat.ui.components.FullscreenImageDialog
import com.cryndal.chat.ui.components.PeerAvatar
import com.cryndal.chat.ui.components.PeerProfileSheet
import com.cryndal.chat.ui.components.SafetyVerifySheet
import com.cryndal.chat.ui.components.formatDurationMs
import com.cryndal.chat.ui.components.formatFileSize
import com.cryndal.chat.ui.components.formatRelativeTime
import com.cryndal.chat.ui.components.friendlyTransportLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    peer: PeerEntity?,
    messages: List<MessageEntity>,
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
    onSendFileUri: (android.net.Uri) -> Unit,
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
    var showAttachMenu by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDisappearDialog by remember { mutableStateOf(false) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replyingTo by remember { mutableStateOf<MessageEntity?>(null) }
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var selectedActionMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var previewImageMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var recordElapsedSec by remember { mutableLongStateOf(0L) }
    var didInitialScroll by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val canMeshHop = hasMeshNeighbors && (peer?.identityPublicKey?.isNotEmpty() == true)
    val canRelay = peer?.relayPubHex?.length == 64
    val peerName = peer?.displayName ?: "Friend"

    val displayedMessages = remember(messages, searchQuery, isSearchOpen) {
        if (!isSearchOpen || searchQuery.isBlank()) messages
        else {
            val q = searchQuery.trim().lowercase()
            messages.filter { msg ->
                !msg.isDeleted && (
                    msg.textContent.lowercase().contains(q) ||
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

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onSendFileUri(uri)
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onSendFileUri(uri)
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

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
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
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = peer != null) { showProfileSheet = true }
                                .padding(vertical = 4.dp, horizontal = 2.dp)
                                .testTag("chat_header_profile_button")
                        ) {
                            PeerAvatar(
                                name = peerName,
                                isOnline = isOnline,
                                avatarB64 = peer?.avatarB64.orEmpty(),
                                size = 38.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = peerName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        isPeerTyping -> "typing..."
                                        isOnline -> "Online · ${friendlyTransportLabel(peer?.transportMode.orEmpty())}"
                                        canMeshHop -> "Nearby mesh ready"
                                        canRelay && relayConnected -> "Relay active"
                                        canRelay -> "Auto-sends when online"
                                        else -> "Offline · Queued safely"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isPeerTyping || isOnline || canMeshHop || canRelay) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (!isSearchOpen) {
                        IconButton(
                            onClick = { isSearchOpen = true },
                            modifier = Modifier.testTag("chat_search_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = "Search messages"
                            )
                        }
                        IconButton(
                            onClick = { showVerifySheet = true },
                            modifier = Modifier.testTag("chat_verify_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VerifiedUser,
                                contentDescription = "Security code",
                                tint = if (peer?.isVerified == true) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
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
        }
    ) { innerPadding ->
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
                if (!isOnline && peer != null && (peer.lastPort > 0 || peer.publicUdpPort > 0 || peer.relayPubHex.isNotEmpty() || peer.bluetoothAddress.isNotEmpty() || peer.phoneNumber.isNotEmpty())) {
                    Surface(
                        onClick = { if (!isConnecting) onReconnectPeer(peer) },
                        enabled = !isConnecting,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("reconnect_peer_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    isConnecting -> "Refreshing relay & checking direct P2P..."
                                    canMeshHop -> "Nearby mesh ready · Tap to connect directly"
                                    canRelay && relayConnected -> "Encrypted relay active · Tap to sync or try direct"
                                    canRelay -> "Messages queue safely · Tap to connect"
                                    else -> "Friend offline · Tap to try reconnecting"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            if (isConnecting) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Connecting",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else {
                                Text(
                                    text = if (canRelay && relayConnected) "Sync" else "Connect",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                // Pinned Message Banner
                AnimatedVisibility(visible = pinnedMessage != null && !isSearchOpen) {
                    pinnedMessage?.let { pinned ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PushPin,
                                    contentDescription = "Pinned message",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (pinned.type == MessageType.VOICE_NOTE) "Voice note" else pinned.textContent,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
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
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    val timerSuffix = if ((peer?.disappearAfterMs ?: 0L) > 0L) {
                                        " · ${DisappearTimers.label(peer!!.disappearAfterMs)}"
                                    } else ""
                                    Text(
                                        text = "Open-Source E2EE · No Central Server$timerSuffix",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    items(displayedMessages, key = { it.id }) { msg ->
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
                                onLongClick = { if (!msg.isDeleted) selectedActionMessage = msg }
                            )
                        }
                    }
                }

                // Reply or Edit Bar above composer
                AnimatedVisibility(visible = replyingTo != null || editingMessage != null) {
                    val activeMsg = editingMessage ?: replyingTo
                    if (activeMsg != null) {
                        val isEditing = editingMessage != null
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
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
                                        text = if (activeMsg.type == MessageType.VOICE_NOTE) "Voice note" else activeMsg.textContent,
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
                                    Icon(Icons.Filled.Close, contentDescription = "Cancel")
                                }
                            }
                        }
                    }
                }

                // Composer / Voice Recorder Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    if (isRecordingVoice) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                                Text(
                                    text = "Recording... 0:%02d / 0:25".format(recordElapsedSec),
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
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box {
                                IconButton(
                                    onClick = {
                                        if (isOnline) {
                                            showAttachMenu = true
                                        } else {
                                            onShowMessage("Connect directly to send photos or large files.")
                                        }
                                    },
                                    modifier = Modifier
                                        .requiredSize(48.dp)
                                        .testTag("chat_attach_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "Attach photo or file",
                                        tint = if (isOnline) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                                DropdownMenu(
                                    expanded = showAttachMenu,
                                    onDismissRequest = { showAttachMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Photo or Video") },
                                        leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                                        onClick = {
                                            showAttachMenu = false
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                            )
                                        },
                                        modifier = Modifier.testTag("chat_pick_media_button")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Document / File") },
                                        leadingIcon = { Icon(Icons.Filled.AttachFile, contentDescription = null) },
                                        onClick = {
                                            showAttachMenu = false
                                            documentPicker.launch(arrayOf("*/*"))
                                        },
                                        modifier = Modifier.testTag("chat_pick_file_button")
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (draft.isEmpty()) {
                                        Text(
                                            text = if (isOnline || (canRelay && relayConnected)) "Message..." else "Message (auto-sends)...",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                                if (it.type == MessageType.VOICE_NOTE) "Voice note" else it.textContent.take(80)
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

    // Message Action Dialog (Reactions + Reply + Copy + Pin + Edit + Delete)
    selectedActionMessage?.let { msg ->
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
                                .requiredSize(44.dp)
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
                    ActionRow("Reply", Icons.AutoMirrored.Filled.Reply) {
                        editingMessage = null
                        replyingTo = msg
                        selectedActionMessage = null
                    }
                    if (msg.type == MessageType.TEXT && !msg.isDeleted) {
                        ActionRow("Copy text", Icons.Filled.ContentCopy) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Cryndal Message", msg.textContent))
                            onShowMessage("Copied to clipboard")
                            selectedActionMessage = null
                        }
                    }
                    ActionRow(if (msg.isPinned) "Unpin message" else "Pin message", Icons.Filled.PushPin) {
                        onTogglePin(msg.id, !msg.isPinned)
                        selectedActionMessage = null
                    }
                    if (msg.isOutgoing && msg.type == MessageType.TEXT && !msg.isDeleted) {
                        ActionRow("Edit message", Icons.Filled.Edit) {
                            replyingTo = null
                            editingMessage = msg
                            draft = msg.textContent
                            selectedActionMessage = null
                        }
                    }
                    if (msg.isOutgoing && !msg.isDeleted) {
                        ActionRow(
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

@Composable
private fun ActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isError: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ReactionsRow(reactionsJson: String, isOut: Boolean) {
    val map = remember(reactionsJson) { ReactionsHelper.parse(reactionsJson) }
    if (map.isEmpty()) return
    val grouped = remember(map) { map.values.groupingBy { it }.eachCount() }
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(top = 2.dp, start = if (isOut) 0.dp else 8.dp, end = if (isOut) 8.dp else 0.dp)
    ) {
        grouped.forEach { (emoji, count) ->
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = if (count > 1) "$emoji $count" else emoji,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun MessageMetaRow(msg: MessageEntity, isOut: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (msg.isPinned && !msg.isDeleted) {
            Icon(
                imageVector = Icons.Filled.PushPin,
                contentDescription = "Pinned",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(11.dp)
            )
        }
        if (msg.isEdited && !msg.isDeleted) {
            Text(
                text = "edited",
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (msg.expiresAt > 0L && !msg.isDeleted) {
            Icon(
                imageVector = Icons.Filled.Timer,
                contentDescription = "Disappearing message",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(11.dp)
            )
        }
        Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(11.dp)
        )
        Text(
            text = formatRelativeTime(msg.timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (isOut && !msg.isDeleted) {
            val (statusIcon, statusText, isSeen) = when (msg.deliveryStatus) {
                DeliveryStatus.SEEN -> Triple(Icons.Filled.DoneAll, "Seen", true)
                DeliveryStatus.DELIVERED -> Triple(Icons.Filled.DoneAll, "Delivered", false)
                DeliveryStatus.SENT_RELAY -> Triple(Icons.Filled.Check, "Sent", false)
                else -> Triple(Icons.Filled.Schedule, "Queued", false)
            }
            Icon(
                imageVector = statusIcon,
                contentDescription = statusText,
                tint = if (isSeen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TextMessageBubble(
    msg: MessageEntity,
    onLongClick: () -> Unit
) {
    val isOut = msg.isOutgoing
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isOut) 18.dp else 4.dp,
                bottomEnd = if (isOut) 4.dp else 18.dp
            ),
            color = when {
                msg.isDeleted -> MaterialTheme.colorScheme.surfaceContainerLow
                isOut -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = if (msg.isDeleted) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (isOut) 18.dp else 4.dp,
                        bottomEnd = if (isOut) 4.dp else 18.dp
                    )
                )
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongClick
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!msg.isDeleted && !msg.replyToPreview.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(
                                text = msg.replyToSender?.ifBlank { "Reply" } ?: "Reply",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = msg.replyToPreview,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Text(
                    text = if (msg.isDeleted) "Message deleted" else msg.textContent,
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = if (msg.isDeleted) FontStyle.Italic else FontStyle.Normal,
                    color = when {
                        msg.isDeleted -> MaterialTheme.colorScheme.onSurfaceVariant
                        isOut -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
                Box(modifier = Modifier.align(Alignment.End)) {
                    MessageMetaRow(msg = msg, isOut = isOut)
                }
            }
        }
        ReactionsRow(reactionsJson = msg.reactionsJson, isOut = isOut)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VoiceNoteBubble(
    msg: MessageEntity,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onLongClick: () -> Unit
) {
    val isOut = msg.isOutgoing
    val hasAudioFile = msg.fileLocalPath?.let { File(it).exists() } == true
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isOut) 18.dp else 4.dp,
                bottomEnd = if (isOut) 4.dp else 18.dp
            ),
            color = if (isOut) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .widthIn(min = 210.dp, max = 280.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (isOut) 18.dp else 4.dp,
                        bottomEnd = if (isOut) 4.dp else 18.dp
                    )
                )
                .combinedClickable(
                    onClick = { if (hasAudioFile && !msg.isDeleted) onTogglePlay() },
                    onLongClick = onLongClick
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        onClick = { if (hasAudioFile && !msg.isDeleted) onTogglePlay() },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.requiredSize(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause voice note" else "Play voice note",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (msg.isDeleted) "Voice note deleted" else "Voice note",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "${formatDurationMs(msg.voiceDurationMs)} · ${formatFileSize(msg.fileSize)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Box(modifier = Modifier.align(Alignment.End)) {
                    MessageMetaRow(msg = msg, isOut = isOut)
                }
            }
        }
        ReactionsRow(reactionsJson = msg.reactionsJson, isOut = isOut)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileMessageBubble(
    msg: MessageEntity,
    onOpenFile: (String, String?) -> Unit,
    onPreviewImage: () -> Unit,
    onLongClick: () -> Unit
) {
    val isOut = msg.isOutgoing
    val localFile = msg.fileLocalPath?.let { File(it) }
    val isImage = msg.fileMimeType?.startsWith("image/") == true
    val canOpen = msg.transferStatus == TransferStatus.COMPLETED && localFile?.exists() == true

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (isOut) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(RoundedCornerShape(18.dp))
                .combinedClickable(
                    onClick = {
                        if (canOpen) {
                            if (isImage) onPreviewImage()
                            else msg.fileLocalPath?.let { onOpenFile(it, msg.fileMimeType) }
                        }
                    },
                    onLongClick = onLongClick
                )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isImage && localFile?.exists() == true) {
                    AsyncImage(
                        model = localFile,
                        contentDescription = msg.fileName ?: "Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = msg.fileName ?: "File",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatFileSize(msg.fileSize)} · ${msg.transferStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (msg.transferStatus == TransferStatus.TRANSFERRING) {
                    LinearProgressIndicator(
                        progress = { msg.fileProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(modifier = Modifier.align(Alignment.End)) {
                    MessageMetaRow(msg = msg, isOut = isOut)
                }
            }
        }
        ReactionsRow(reactionsJson = msg.reactionsJson, isOut = isOut)
    }
}
