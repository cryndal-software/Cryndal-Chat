/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cryndal.chat.BuildConfig
import com.cryndal.chat.R
import com.cryndal.chat.crypto.InternationalCountryCodes
import com.cryndal.chat.data.local.DisappearTimers
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.p2p.DecentralizedRendezvous
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.service.OemBackgroundHelper
import com.cryndal.chat.ui.components.CryptographicSigil
import com.cryndal.chat.ui.components.PhoneNumberWithCountryField
import com.cryndal.chat.ui.components.ProfileAvatarPicker
import com.cryndal.chat.ui.components.formatFileSize
import com.cryndal.chat.update.AppUpdateState

@Composable
fun IdentityScreen(
    identity: LocalNodeIdentity,
    nodeStatus: NodeStatus,
    activeRelays: List<String> = DecentralizedRendezvous.DEFAULT_PUBLIC_RELAYS,
    cacheSizeBytes: Long = 0L,
    peerCount: Int = 0,
    sharedFilesCount: Int = 0,
    shareableToken: String? = null,
    isBackupBusy: Boolean = false,
    updateState: AppUpdateState = AppUpdateState.Idle,
    onExportBackup: (Uri, String) -> Unit = { _, _ -> },
    onImportBackup: (Uri, String) -> Unit = { _, _ -> },
    onCompressAvatar: (Uri) -> String,
    onSaveProfile: (displayName: String, bio: String, avatarB64: String) -> Unit,
    onUpdatePhone: (phone: String, dialCode: String) -> Unit,
    onFeedback: (String) -> Unit = {},
    onSetNotifications: (Boolean) -> Unit,
    onSetBackgroundService: (Boolean) -> Unit,
    onSetAutoDiscovery: (Boolean) -> Unit,
    onSetOfflineMesh: (Boolean) -> Unit,
    onSetWanRendezvous: (Boolean) -> Unit,
    onSetSendReadReceipts: (Boolean) -> Unit = {},
    onSetSendTypingIndicators: (Boolean) -> Unit = {},
    onSetDefaultDisappearMs: (Long) -> Unit = {},
    onSetCustomRelays: (String) -> Unit = {},
    onSetNtfyEnabled: (Boolean) -> Unit = {},
    onSetNtfyServerUrl: (String) -> Unit = {},
    onResetNtfyTopic: () -> Unit = {},
    onClearCache: () -> Unit = {},
    onSetThemeMode: (ThemeMode) -> Unit,
    onCheckForUpdates: () -> Unit = {},
    onSaveUpdateSource: (String) -> Unit = {},
    onRotateKeys: () -> Unit,
    onWipeAll: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val statusPresets = remember {
        listOf("Available", "Busy", "At work", "Away", "Offline mesh")
    }

    var showEditProfile by remember { mutableStateOf(false) }
    var showEditPhone by remember { mutableStateOf(false) }
    var showIdentityCard by remember { mutableStateOf(false) }
    var showEditUpdateSource by remember { mutableStateOf(false) }
    var showEditRelays by remember { mutableStateOf(false) }
    var showEditNtfyServer by remember { mutableStateOf(false) }
    var showDefaultDisappearDialog by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }
    var showPrivacyPolicy by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var displayedCacheBytes by remember(cacheSizeBytes) { mutableLongStateOf(cacheSizeBytes) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) pendingExportUri = uri
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) pendingImportUri = uri
    }

    val defaultSourceUrl = stringResource(R.string.about_source_url)
    val bugReportEmail = stringResource(R.string.about_bug_report_email)
    val sourceUrl = remember(identity.updateSource, defaultSourceUrl) {
        val raw = identity.updateSource.trim().trimEnd('/')
        when {
            raw.startsWith("https://") || raw.startsWith("http://") -> raw
            raw.contains("/") && !raw.contains(" ") -> "https://github.com/$raw"
            else -> defaultSourceUrl
        }
    }

    val oemGuidance = remember(context) { OemBackgroundHelper.getGuidance(context) }
    var isBatteryUnrestricted by remember {
        mutableStateOf(OemBackgroundHelper.isIgnoringBatteryOptimizations(context))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryUnrestricted = OemBackgroundHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val directPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val encoded = onCompressAvatar(uri)
            if (encoded.isNotEmpty()) {
                onSaveProfile(identity.displayName, identity.bio, encoded)
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = "Profile & Settings",
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = "Privacy, relays, push alerts, and app info",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Profile Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ProfileAvatarPicker(
                                name = identity.displayName,
                                avatarB64 = identity.avatarB64,
                                size = 70.dp,
                                onPickPhoto = {
                                    directPhotoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = identity.displayName,
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = identity.bio.ifBlank { "Tap edit to add a short bio" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { showEditProfile = true },
                                modifier = Modifier.testTag("edit_alias_button")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit profile")
                            }
                        }

                        // Compact Profile Stats Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ProfileStatPill(
                                label = "Friends",
                                value = peerCount.toString(),
                                modifier = Modifier.weight(1f)
                            )
                            ProfileStatPill(
                                label = "Files",
                                value = sharedFilesCount.toString(),
                                modifier = Modifier.weight(1f)
                            )
                            ProfileStatPill(
                                label = "Relays",
                                value = "${nodeStatus.relayCount}/${activeRelays.size}",
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Quick Status Presets (synced as bio)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            statusPresets.forEach { preset ->
                                val selected = identity.bio.equals(preset, ignoreCase = true)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onSaveProfile(identity.displayName, preset, identity.avatarB64)
                                        onFeedback("Status updated to $preset")
                                    },
                                    label = { Text(preset, maxLines = 1) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("status_preset_${preset.lowercase().replace(" ", "_")}")
                                )
                            }
                        }

                        // Profile Action Buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val inviteLine = if (!shareableToken.isNullOrBlank()) "\nInvite code: $shareableToken" else ""
                                    val phoneLine = if (identity.phoneNumber.isNotEmpty()) "\nPhone: ${identity.phoneNumber}" else ""
                                    val text = "Add me on Cryndal Chat!\nName: ${identity.displayName}$phoneLine\nNode ID: ${identity.nodeId}$inviteLine"
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(sendIntent, "Share Cryndal Profile"))
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("share_profile_button"),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Share", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val token = shareableToken.orEmpty().ifBlank { identity.nodeId }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Cryndal Invite", token))
                                    onFeedback(if (!shareableToken.isNullOrBlank()) "Invite code copied" else "Node ID copied")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("copy_invite_button"),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Invite", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { showIdentityCard = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("open_identity_card_button"),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Filled.Badge, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("ID Card", maxLines = 1)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Phone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Phone Number",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = identity.phoneNumber.ifEmpty { "Not linked (Tap edit to add)" },
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                                if (identity.phoneNumber.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("Cryndal Phone", identity.phoneNumber))
                                            onFeedback("Phone number copied")
                                        },
                                        modifier = Modifier.testTag("copy_phone_button")
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copy phone number", modifier = Modifier.size(18.dp))
                                    }
                                }
                                IconButton(
                                    onClick = { showEditPhone = true },
                                    modifier = Modifier.testTag("edit_phone_button")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit phone number")
                                }
                            }
                        }
                    }
                }
            }

            // Messaging & Privacy Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("Messaging & Privacy", style = MaterialTheme.typography.titleMedium)
                        SettingSwitchRow(
                            title = "Message Notifications",
                            subtitle = "Show alerts when new messages or voice notes arrive",
                            checked = identity.notificationsEnabled,
                            onCheckedChange = onSetNotifications,
                            tag = "notifications_switch"
                        )
                        SettingSwitchRow(
                            title = "Read Receipts (Seen)",
                            subtitle = "Let friends see when you read their messages",
                            checked = identity.sendReadReceipts,
                            onCheckedChange = onSetSendReadReceipts,
                            tag = "read_receipts_switch"
                        )
                        SettingSwitchRow(
                            title = "Typing Indicator",
                            subtitle = "Show 'typing...' when you are writing a reply",
                            checked = identity.sendTypingIndicators,
                            onCheckedChange = onSetSendTypingIndicators,
                            tag = "typing_indicator_switch"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showDefaultDisappearDialog = true }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Timer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Default Disappearing Messages", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = DisappearTimers.label(identity.defaultDisappearMs),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "Change",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Theme", style = MaterialTheme.typography.titleSmall)
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                val modes = listOf(ThemeMode.SYSTEM, ThemeMode.DARK, ThemeMode.LIGHT)
                                modes.forEachIndexed { idx, mode ->
                                    SegmentedButton(
                                        selected = identity.themeMode == mode,
                                        onClick = { onSetThemeMode(mode) },
                                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                                        modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}")
                                    ) {
                                        Text(mode.name.lowercase().replaceFirstChar { it.uppercase() })
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Open-Source Relay & Push Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("Open-Source Relay & Push", style = MaterialTheme.typography.titleMedium)

                        SettingSwitchRow(
                            title = "Internet Friend Lookup (Nostr)",
                            subtitle = "Deliver encrypted messages & voice notes across cities",
                            checked = identity.wanRendezvousEnabled,
                            onCheckedChange = onSetWanRendezvous,
                            tag = "wan_rendezvous_switch"
                        )

                        // Custom Nostr Relays Row
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Dns,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Nostr Relays", style = MaterialTheme.typography.titleSmall)
                                    val customCount = DecentralizedRendezvous.parseCustomRelays(identity.customRelays).size
                                    Text(
                                        text = "Active: ${nodeStatus.relayCount}/${activeRelays.size}" +
                                            if (customCount > 0) " ($customCount custom)" else " (public defaults)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { showEditRelays = true },
                                    modifier = Modifier.testTag("edit_relays_button")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit custom relays")
                                }
                            }
                        }

                        // ntfy.sh Zero-Metadata Wake-Up
                        SettingSwitchRow(
                            title = "ntfy.sh Wake-Up Ping",
                            subtitle = "Optional zero-metadata ping to speed up background delivery",
                            checked = identity.ntfyEnabled,
                            onCheckedChange = onSetNtfyEnabled,
                            tag = "ntfy_enabled_switch"
                        )
                        AnimatedVisibility(visible = identity.ntfyEnabled) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.NotificationsActive,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = identity.ntfyServerUrl,
                                                style = MaterialTheme.typography.labelLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "Topic: ${identity.ntfyTopic.ifBlank { "Generating..." }}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { showEditNtfyServer = true },
                                            modifier = Modifier.testTag("edit_ntfy_server_button")
                                        ) {
                                            Icon(Icons.Filled.Edit, contentDescription = "Edit ntfy server")
                                        }
                                        IconButton(
                                            onClick = onResetNtfyTopic,
                                            modifier = Modifier.testTag("reset_ntfy_topic_button")
                                        ) {
                                            Icon(Icons.Filled.Refresh, contentDescription = "Regenerate ntfy topic")
                                        }
                                    }
                                    Text(
                                        text = "Privacy: Only an empty wake-up ping ('1') is sent. Message text, photos, and phone numbers never touch ntfy.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        SettingSwitchRow(
                            title = "Offline Bluetooth & Wi-Fi Direct",
                            subtitle = "Chat with nearby friends even with zero internet",
                            checked = identity.offlineMeshEnabled,
                            onCheckedChange = onSetOfflineMesh,
                            tag = "offline_mesh_switch"
                        )
                        SettingSwitchRow(
                            title = "Same Wi-Fi Auto Discovery",
                            subtitle = "Find friends connected to the same Wi-Fi or hotspot",
                            checked = identity.autoDiscovery,
                            onCheckedChange = onSetAutoDiscovery,
                            tag = "auto_discovery_switch"
                        )
                        SettingSwitchRow(
                            title = "Keep Running in Background",
                            subtitle = "Stay reachable so you don't miss messages",
                            checked = identity.backgroundServiceEnabled,
                            onCheckedChange = onSetBackgroundService,
                            tag = "background_service_switch"
                        )

                        // OEM Background Exemption Box
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isBatteryUnrestricted) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
                            },
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = if (isBatteryUnrestricted) 0.4f else 0.35f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isBatteryUnrestricted) Icons.Filled.CheckCircle else Icons.Filled.BatterySaver,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isBatteryUnrestricted) {
                                                "Unrestricted Battery Active (${oemGuidance.brandLabel})"
                                            } else {
                                                oemGuidance.title
                                            },
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = oemGuidance.instructions,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { OemBackgroundHelper.requestIgnoreBatteryOptimization(context) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("battery_optimization_button")
                                    ) {
                                        Text(
                                            text = if (isBatteryUnrestricted) "Battery OK" else "Allow Battery",
                                            maxLines = 1
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { OemBackgroundHelper.openAutoStartSettings(context) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("oem_autostart_button")
                                    ) {
                                        Text(
                                            text = if (oemGuidance.hasDedicatedAutoStart) "Auto-Start" else "App Settings",
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Encrypted Local Backup & Restore Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Encrypted Local Backup", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "AES-256-GCM backup of profile, photo, number, keys, friends, chats & media",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                    exportBackupLauncher.launch("cryndal_backup_$stamp.cryndalbak")
                                },
                                enabled = !isBackupBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("backup_export_button")
                            ) {
                                if (isBackupBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.size(6.dp))
                                Text("Backup", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    importBackupLauncher.launch(arrayOf("*/*"))
                                },
                                enabled = !isBackupBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("backup_restore_button")
                            ) {
                                Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Restore", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Storage & Updates Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Filled.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Storage & Cache", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Media & voice notes: ${formatFileSize(displayedCacheBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    onClearCache()
                                    displayedCacheBytes = 0L
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("clear_cache_button")
                            ) {
                                Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Clear")
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("App Updates", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Current version: v${BuildConfig.VERSION_NAME}" +
                                        if (identity.updateSource.isNotBlank()) " · ${identity.updateSource}" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { showEditUpdateSource = true },
                                modifier = Modifier.testTag("edit_update_repo_button")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Configure update source")
                            }
                        }
                        OutlinedButton(
                            onClick = onCheckForUpdates,
                            enabled = updateState !is AppUpdateState.Checking && updateState !is AppUpdateState.Downloading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("check_updates_button")
                        ) {
                            if (updateState is AppUpdateState.Checking) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.size(8.dp))
                                Text("Checking...")
                            } else {
                                Text("Check for Updates")
                            }
                        }
                    }
                }
            }

            // Collapsible Advanced Security & Diagnostics
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = { showAdvanced = !showAdvanced },
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("advanced_security_toggle")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text("Advanced Security & Keys", style = MaterialTheme.typography.titleSmall)
                                }
                                Icon(
                                    imageVector = if (showAdvanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (showAdvanced) "Collapse" else "Expand"
                                )
                            }
                        }

                        AnimatedVisibility(visible = showAdvanced) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CryptographicSigil(
                                        fingerprint = identity.fingerprint,
                                        modifier = Modifier.size(56.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Node ID: ${identity.nodeId}", style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            text = identity.fingerprint,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    text = "LAN :${nodeStatus.tcpPort} · WAN ${nodeStatus.publicIp.ifEmpty { "—" }}:${nodeStatus.publicUdpPort} · Relays: ${nodeStatus.relayCount} · ntfy: ${if (nodeStatus.ntfyActive) "ON" else "OFF"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onRotateKeys,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("rotate_keys_button")
                                    ) {
                                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text("New Keys")
                                    }
                                    Button(
                                        onClick = { showWipeConfirm = true },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("wipe_vault_button")
                                    ) {
                                        Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text("Reset App")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // About Cryndal Software & Source Code Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.testTag("about_cryndal_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.about_developed_by),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Text(
                            text = "Open-source, zero-server, end-to-end encrypted messenger powered by ECDH (P-256), HKDF-SHA256, AES-256-GCM, BIP-340 Schnorr, and decentralized Nostr relays. Zero ads, zero trackers, zero central database.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sourceUrl)))
                                    }
                                }
                                .testTag("about_source_link_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Code,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Source Code", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = sourceUrl,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Cryndal Source", sourceUrl))
                                        onFeedback("Source link copied")
                                    },
                                    modifier = Modifier.testTag("copy_source_url_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy source URL", modifier = Modifier.size(18.dp))
                                }
                                Icon(
                                    imageVector = Icons.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        // Report a Bug Row
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                        data = Uri.parse("mailto:$bugReportEmail")
                                        putExtra(Intent.EXTRA_SUBJECT, "Cryndal Chat v${BuildConfig.VERSION_NAME} Bug Report")
                                    }
                                    runCatching { context.startActivity(emailIntent) }
                                }
                                .testTag("about_bug_report_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.BugReport,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Report a Bug", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = bugReportEmail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Cryndal Bug Report Email", bugReportEmail))
                                        onFeedback("Email copied")
                                    },
                                    modifier = Modifier.testTag("copy_bug_email_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy bug report email", modifier = Modifier.size(18.dp))
                                }
                                Icon(
                                    imageVector = Icons.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        // Privacy Policy Row
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { showPrivacyPolicy = true }
                                .testTag("about_privacy_policy_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PrivacyTip,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Privacy Policy", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "Zero tracking, end-to-end encrypted, on-device storage",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditProfile) {
        var newName by remember { mutableStateOf(identity.displayName) }
        var newBio by remember { mutableStateOf(identity.bio) }
        var newAvatar by remember { mutableStateOf(identity.avatarB64) }

        val dialogPhotoPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri != null) {
                val encoded = onCompressAvatar(uri)
                if (encoded.isNotEmpty()) newAvatar = encoded
            }
        }

        AlertDialog(
            onDismissRequest = { showEditProfile = false },
            title = { Text("Edit Profile") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ProfileAvatarPicker(
                        name = newName.ifBlank { "C" },
                        avatarB64 = newAvatar,
                        size = 76.dp,
                        onPickPhoto = {
                            dialogPhotoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )
                    if (newAvatar.isNotEmpty()) {
                        TextButton(
                            onClick = { newAvatar = "" },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("remove_avatar_button")
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Remove Photo")
                        }
                    }
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        singleLine = true,
                        label = { Text("Your Name") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_alias_input")
                    )
                    OutlinedTextField(
                        value = newBio,
                        onValueChange = { if (it.length <= 120) newBio = it },
                        maxLines = 2,
                        label = { Text("Bio / About") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_bio_input")
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        statusPresets.forEach { preset ->
                            FilterChip(
                                selected = newBio.equals(preset, ignoreCase = true),
                                onClick = { newBio = preset },
                                label = { Text(preset, maxLines = 1) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveProfile(newName, newBio, newAvatar)
                        showEditProfile = false
                    },
                    modifier = Modifier.testTag("save_alias_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showEditProfile = false }) { Text("Cancel") }
            }
        )
    }

    if (showEditPhone) {
        val (initialCountry, initialLocal) = remember(identity.phoneNumber, identity.countryDialCode) {
            if (identity.phoneNumber.isNotEmpty()) {
                InternationalCountryCodes.splitPhoneNumber(identity.phoneNumber)
            } else {
                InternationalCountryCodes.findByDialCode(identity.countryDialCode) to ""
            }
        }
        var selectedDial by remember { mutableStateOf(initialCountry.dialCode) }
        var newPhone by remember { mutableStateOf(initialLocal) }

        AlertDialog(
            onDismissRequest = { showEditPhone = false },
            title = { Text("Your Phone Number") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Friends can add you using this number. It is hashed with SHA-256 and never stored in plain text on any relay.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PhoneNumberWithCountryField(
                        phoneNumber = newPhone,
                        onPhoneNumberChange = { newPhone = it },
                        selectedDialCode = selectedDial,
                        onDialCodeSelected = { selectedDial = it.dialCode },
                        label = "Phone Number",
                        testTagPrefix = "edit_phone"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdatePhone(newPhone, selectedDial)
                        showEditPhone = false
                    },
                    modifier = Modifier.testTag("save_phone_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showEditPhone = false }) { Text("Cancel") }
            }
        )
    }

    if (showEditRelays) {
        var relayInput by remember { mutableStateOf(identity.customRelays) }
        AlertDialog(
            onDismissRequest = { showEditRelays = false },
            title = { Text("Custom Nostr Relays") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Add your own wss:// Nostr relay URLs (comma or newline separated). Default public open-source relays stay as fallback.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = relayInput,
                        onValueChange = { relayInput = it },
                        minLines = 3,
                        maxLines = 5,
                        label = { Text("wss://relay.example.com") },
                        placeholder = { Text("wss://relay.example.com") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_relays_input")
                    )
                    Text(
                        text = "Defaults: ${DecentralizedRendezvous.DEFAULT_PUBLIC_RELAYS.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSetCustomRelays(relayInput)
                        showEditRelays = false
                    },
                    modifier = Modifier.testTag("save_relays_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showEditRelays = false }) { Text("Cancel") }
            }
        )
    }

    if (showEditNtfyServer) {
        var serverInput by remember { mutableStateOf(identity.ntfyServerUrl) }
        AlertDialog(
            onDismissRequest = { showEditNtfyServer = false },
            title = { Text("ntfy Push Server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Use the default open-source https://ntfy.sh server or your own self-hosted ntfy / UnifiedPush endpoint.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = serverInput,
                        onValueChange = { serverInput = it },
                        singleLine = true,
                        label = { Text("Server URL") },
                        placeholder = { Text("https://ntfy.sh") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ntfy_server_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSetNtfyServerUrl(serverInput)
                        showEditNtfyServer = false
                    },
                    modifier = Modifier.testTag("save_ntfy_server_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showEditNtfyServer = false }) { Text("Cancel") }
            }
        )
    }

    if (showDefaultDisappearDialog) {
        val options = listOf(
            DisappearTimers.OFF to "Off (keep messages)",
            DisappearTimers.ONE_HOUR to "1 hour",
            DisappearTimers.ONE_DAY to "24 hours",
            DisappearTimers.SEVEN_DAYS to "7 days"
        )
        AlertDialog(
            onDismissRequest = { showDefaultDisappearDialog = false },
            title = { Text("Default Disappearing Timer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { (ms, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onSetDefaultDisappearMs(ms)
                                    showDefaultDisappearDialog = false
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = identity.defaultDisappearMs == ms,
                                onClick = {
                                    onSetDefaultDisappearMs(ms)
                                    showDefaultDisappearDialog = false
                                }
                            )
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDefaultDisappearDialog = false }) { Text("Done") }
            }
        )
    }

    if (showEditUpdateSource) {
        var repoInput by remember { mutableStateOf(identity.updateSource) }
        AlertDialog(
            onDismissRequest = { showEditUpdateSource = false },
            title = { Text("Source & Update Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your GitHub repository (owner/repo) or a release URL. Cryndal uses this for both the About source link and automatic update checks.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        singleLine = true,
                        label = { Text("GitHub owner/repo") },
                        placeholder = { Text(stringResource(R.string.about_source_repo)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_repo_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveUpdateSource(repoInput)
                        showEditUpdateSource = false
                    },
                    modifier = Modifier.testTag("save_update_repo_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showEditUpdateSource = false }) { Text("Cancel") }
            }
        )
    }

    if (showPrivacyPolicy) {
        AlertDialog(
            onDismissRequest = { showPrivacyPolicy = false },
            title = { Text("Privacy Policy") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${stringResource(R.string.app_name)} · ${stringResource(R.string.about_developed_by)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PrivacySection(
                        title = "1. Zero Central Servers & Zero Tracking",
                        body = "Cryndal Chat has no central account database, no ads, no analytics SDKs, and no telemetry. Cryndal Software does not collect, sell, or read your messages, voice notes, contacts, or location."
                    )
                    PrivacySection(
                        title = "2. End-to-End Encryption",
                        body = "All messages and voice notes are encrypted on your device before transmission using ECDH (secp256r1 / P-256), HKDF-SHA256, and AES-256-GCM. Relay events are signed with BIP-340 Schnorr keys. Only you and your recipient can decrypt content."
                    )
                    PrivacySection(
                        title = "3. Decentralized Relays & Local Mesh",
                        body = "Across the internet, encrypted packets pass through public or user-configured open-source Nostr WebSocket relays. Nearby chats work directly over Bluetooth, Wi-Fi Direct, or local Wi-Fi without internet."
                    )
                    PrivacySection(
                        title = "4. Phone Number Lookup",
                        body = "Adding a phone number is optional. When linked, only a salted SHA-256 lookup tag and an encrypted card are published so friends can locate your node. Your plain phone number is never stored publicly on relays."
                    )
                    PrivacySection(
                        title = "5. Optional ntfy.sh Wake-Up Ping",
                        body = "If you enable ntfy wake-up pings, the app sends only an empty wake-up signal ('1') to a random private topic so the recipient's app fetches encrypted messages from relays. Message text, media, and phone numbers are never sent to ntfy."
                    )
                    PrivacySection(
                        title = "6. Permissions & Device Storage",
                        body = "Microphone access is used only while recording voice notes. Bluetooth, Wi-Fi, and nearby permissions are used only for offline discovery. All chats, keys, and media remain stored locally on your device. You can set disappearing timers, clear cache, or reset all data anytime."
                    )
                    PrivacySection(
                        title = "7. Open Source & Updates",
                        body = "Update checks query the configured GitHub Releases API ($sourceUrl). You can inspect or audit the complete source code at any time."
                    )
                    PrivacySection(
                        title = "8. Contact & Bug Reports",
                        body = "For bug reports or privacy questions, email $bugReportEmail."
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:$bugReportEmail")
                            putExtra(Intent.EXTRA_SUBJECT, "Cryndal Chat Privacy Inquiry")
                        }
                        runCatching { context.startActivity(emailIntent) }
                    },
                    modifier = Modifier.testTag("privacy_contact_button")
                ) { Text("Contact") }
            },
            confirmButton = {
                Button(
                    onClick = { showPrivacyPolicy = false },
                    modifier = Modifier.testTag("privacy_policy_close_button")
                ) { Text("Close") }
            }
        )
    }

    if (showIdentityCard) {
        AlertDialog(
            onDismissRequest = { showIdentityCard = false },
            title = { Text("My Identity Card") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CryptographicSigil(
                        fingerprint = identity.fingerprint,
                        modifier = Modifier.size(92.dp)
                    )
                    Text(
                        text = identity.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (identity.bio.isNotBlank()) {
                        Text(
                            text = identity.bio,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Node ID", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(identity.nodeId, style = MaterialTheme.typography.bodySmall)
                            if (identity.phoneNumber.isNotEmpty()) {
                                Text("Phone", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(identity.phoneNumber, style = MaterialTheme.typography.bodySmall)
                            }
                            Text("Key Fingerprint", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(identity.fingerprint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Cryndal Node ID", identity.nodeId))
                                onFeedback("Node ID copied")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("copy_node_id_button")
                        ) { Text("Copy ID", maxLines = 1) }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Cryndal Fingerprint", identity.fingerprint))
                                onFeedback("Fingerprint copied")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("copy_fingerprint_button")
                        ) { Text("Copy Key", maxLines = 1) }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showIdentityCard = false },
                    modifier = Modifier.testTag("close_identity_card_button")
                ) { Text("Close") }
            }
        )
    }

    pendingExportUri?.let { targetUri ->
        var pass by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        val mismatch = confirm.isNotEmpty() && pass != confirm
        val valid = pass.length >= 4 && pass == confirm
        AlertDialog(
            onDismissRequest = { pendingExportUri = null },
            title = { Text("Encrypt Backup File") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose a strong password to encrypt your entire Cryndal backup. Keep it safe — without it the backup cannot be opened.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        singleLine = true,
                        label = { Text("Backup Password") },
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPass) "Hide password" else "Show password"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_password_input")
                    )
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        singleLine = true,
                        label = { Text("Confirm Password") },
                        isError = mismatch,
                        supportingText = if (mismatch) {
                            { Text("Passwords do not match") }
                        } else null,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_password_confirm_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingExportUri = null
                        onExportBackup(targetUri, pass)
                    },
                    enabled = valid,
                    modifier = Modifier.testTag("confirm_backup_export_button")
                ) { Text("Save Backup") }
            },
            dismissButton = {
                TextButton(onClick = { pendingExportUri = null }) { Text("Cancel") }
            }
        )
    }

    pendingImportUri?.let { sourceUri ->
        var pass by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("Restore Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter the password used when this backup was created. This replaces current local profile, friends, and chats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        singleLine = true,
                        label = { Text("Backup Password") },
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPass) "Hide password" else "Show password"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("restore_password_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingImportUri = null
                        onImportBackup(sourceUri, pass)
                    },
                    enabled = pass.isNotEmpty(),
                    modifier = Modifier.testTag("confirm_backup_restore_button")
                ) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) { Text("Cancel") }
            }
        )
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("Reset Cryndal Chat?") },
            text = {
                Text("This permanently erases your profile, encryption keys, chats, voice notes, and downloaded files from this device.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showWipeConfirm = false
                        onWipeAll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_wipe_button")
                ) { Text("Reset Everything") }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun PrivacySection(
    title: String,
    body: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ProfileStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
