package com.cryndal.chat.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cryndal.chat.BuildConfig
import com.cryndal.chat.crypto.InternationalCountryCodes
import com.cryndal.chat.data.local.CallLogEntity
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.service.OemBackgroundHelper
import com.cryndal.chat.ui.components.CryptographicSigil
import com.cryndal.chat.ui.components.PhoneNumberWithCountryField
import com.cryndal.chat.ui.components.ProfileAvatarPicker
import com.cryndal.chat.ui.components.formatRelativeTime
import com.cryndal.chat.update.AppUpdateState

@Composable
fun IdentityScreen(
    identity: LocalNodeIdentity,
    nodeStatus: NodeStatus,
    callLogs: List<CallLogEntity>,
    updateState: AppUpdateState = AppUpdateState.Idle,
    onCompressAvatar: (Uri) -> String,
    onSaveProfile: (displayName: String, bio: String, avatarB64: String) -> Unit,
    onUpdatePhone: (phone: String, dialCode: String) -> Unit,
    onSetNotifications: (Boolean) -> Unit,
    onSetBackgroundService: (Boolean) -> Unit,
    onSetAutoDiscovery: (Boolean) -> Unit,
    onSetOfflineMesh: (Boolean) -> Unit,
    onSetWanRendezvous: (Boolean) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onCheckForUpdates: () -> Unit = {},
    onSaveUpdateSource: (String) -> Unit = {},
    onRotateKeys: () -> Unit,
    onWipeAll: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var showEditProfile by remember { mutableStateOf(false) }
    var showEditPhone by remember { mutableStateOf(false) }
    var showEditUpdateSource by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }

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
                    text = "Customize what friends see and how Cryndal runs",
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

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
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

            // Simple Settings Toggles + OEM Background Exemption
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
                        SettingSwitchRow(
                            title = "Message & Call Notifications",
                            subtitle = "Show alerts when new messages or calls arrive",
                            checked = identity.notificationsEnabled,
                            onCheckedChange = onSetNotifications,
                            tag = "notifications_switch"
                        )
                        SettingSwitchRow(
                            title = "Keep Running in Background",
                            subtitle = "Stay reachable so you don't miss messages or calls",
                            checked = identity.backgroundServiceEnabled,
                            onCheckedChange = onSetBackgroundService,
                            tag = "background_service_switch"
                        )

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
                                        Text(
                                            text = "Note: Unlike WhatsApp/IMO (which use central push servers to wake force-closed apps), zero-server P2P needs Auto-Start + Lock in Recents to stay reachable after swiping away.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                            modifier = Modifier.padding(top = 4.dp)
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

                        SettingSwitchRow(
                            title = "Internet Friend Lookup",
                            subtitle = "Connect with friends in other cities & deliver offline messages",
                            checked = identity.wanRendezvousEnabled,
                            onCheckedChange = onSetWanRendezvous,
                            tag = "wan_rendezvous_switch"
                        )
                        SettingSwitchRow(
                            title = "Offline Bluetooth & Wi-Fi",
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

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Theme", style = MaterialTheme.typography.titleSmall)
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                val modes = listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM)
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

            // In-App Updates Card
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
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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

            // Collapsible Advanced Security & Network Diagnostics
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
                                    Text("Advanced Security & Network", style = MaterialTheme.typography.titleSmall)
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
                                    text = "LAN :${nodeStatus.tcpPort} · WAN ${nodeStatus.publicIp.ifEmpty { "—" }}:${nodeStatus.publicUdpPort} · Relays: ${nodeStatus.relayCount}",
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

            if (callLogs.isNotEmpty()) {
                item {
                    Text(
                        text = "Recent Calls (${callLogs.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                items(callLogs.take(10), key = { it.id }) { log ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (log.direction == "OUTGOING") {
                                    Icons.Filled.CallMade
                                } else {
                                    Icons.Filled.CallReceived
                                },
                                contentDescription = log.direction,
                                tint = if (log.status == "COMPLETED") {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(log.peerName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${log.status} · %02d:%02d".format(
                                        log.durationSeconds / 60,
                                        log.durationSeconds % 60
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = formatRelativeTime(log.timestamp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveProfile(newName, newBio, newAvatar)
                        showEditProfile = false
                    },
                    modifier = Modifier.testTag("save_alias_button")
                ) {
                    Text("Save")
                }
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
                        text = "Friends can add you using this number. It stays encrypted locally.",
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
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditPhone = false }) { Text("Cancel") }
            }
        )
    }

    if (showEditUpdateSource) {
        var repoInput by remember { mutableStateOf(identity.updateSource) }
        AlertDialog(
            onDismissRequest = { showEditUpdateSource = false },
            title = { Text("Update Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your GitHub repository (owner/repo) or a release manifest JSON URL. Cryndal checks for updates automatically on launch.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        singleLine = true,
                        label = { Text("GitHub owner/repo") },
                        placeholder = { Text("username/Cryndal-Chat") },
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
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditUpdateSource = false }) { Text("Cancel") }
            }
        )
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("Reset Cryndal Chat?") },
            text = {
                Text("This permanently erases your profile, encryption keys, chats, and downloaded files from this device.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showWipeConfirm = false
                        onWipeAll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_wipe_button")
                ) {
                    Text("Reset Everything")
                }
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
