package com.cryndal.chat.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cryndal.chat.BuildConfig
import com.cryndal.chat.crypto.CountryDialCode
import com.cryndal.chat.crypto.InternationalCountryCodes
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.TransportMode
import com.cryndal.chat.p2p.CallState
import com.cryndal.chat.update.AppUpdateState
import com.cryndal.chat.update.UpdateReleaseInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun PeerAvatar(
    name: String,
    isOnline: Boolean,
    avatarB64: String = "",
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surface

    val decodedBitmap = remember(avatarB64) {
        if (avatarB64.isBlank()) null
        else runCatching {
            val bytes = Base64.decode(avatarB64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(primary.copy(alpha = 0.28f), secondary.copy(alpha = 0.34f))
                    )
                )
                .border(1.5.dp, primary.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (decodedBitmap != null) {
                Image(
                    bitmap = decodedBitmap,
                    contentDescription = "$name profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (isOnline) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(surface)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(tertiary)
            )
        }
    }
}

@Composable
fun ProfileAvatarPicker(
    name: String,
    avatarB64: String,
    size: Dp = 88.dp,
    onPickPhoto: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onPickPhoto)
            .testTag("pick_profile_photo_button"),
        contentAlignment = Alignment.Center
    ) {
        PeerAvatar(
            name = name.ifBlank { "C" },
            isOnline = false,
            avatarB64 = avatarB64,
            size = size
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(28.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.CameraAlt,
                    contentDescription = "Choose profile photo",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
fun PhoneNumberWithCountryField(
    phoneNumber: String,
    onPhoneNumberChange: (String) -> Unit,
    selectedDialCode: String,
    onDialCodeSelected: (CountryDialCode) -> Unit,
    label: String = "Phone Number",
    placeholder: String = "1712345678",
    supportingText: String? = null,
    testTagPrefix: String = "phone"
) {
    var showCountrySheet by remember { mutableStateOf(false) }
    val selectedCountry = remember(selectedDialCode) {
        InternationalCountryCodes.findByDialCode(selectedDialCode)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = { showCountrySheet = true },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .height(56.dp)
                    .testTag("${testTagPrefix}_country_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${selectedCountry.flag} ${selectedCountry.dialCode}",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1
                    )
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = "Select country code",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            OutlinedTextField(
                value = phoneNumber,
                onValueChange = onPhoneNumberChange,
                label = { Text(label) },
                placeholder = { Text(placeholder) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("${testTagPrefix}_number_input")
            )
        }
        if (!supportingText.isNullOrBlank()) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }

    if (showCountrySheet) {
        CountryCodeSheet(
            selectedDialCode = selectedCountry.dialCode,
            onSelect = {
                onDialCodeSelected(it)
                showCountrySheet = false
            },
            onDismiss = { showCountrySheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CountryCodeSheet(
    selectedDialCode: String,
    onSelect: (CountryDialCode) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) InternationalCountryCodes.ALL
        else InternationalCountryCodes.ALL.filter {
            it.name.lowercase().contains(q) ||
                it.dialCode.contains(q) ||
                it.iso.lowercase().contains(q)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Select Country Code",
                style = MaterialTheme.typography.titleLarge
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search country or +code...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("country_search_input")
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filtered, key = { "${it.iso}_${it.dialCode}" }) { item ->
                    val isSelected = item.dialCode == selectedDialCode
                    Surface(
                        onClick = { onSelect(item) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            Color.Transparent
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("country_item_${item.iso}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(text = item.flag, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = item.dialCode,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeerProfileSheet(
    peer: PeerEntity,
    isOnline: Boolean,
    onVerifySafety: () -> Unit,
    onCall: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PeerAvatar(
                name = peer.displayName,
                isOnline = isOnline,
                avatarB64 = peer.avatarB64,
                size = 84.dp
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = peer.displayName,
                    style = MaterialTheme.typography.headlineSmall
                )
                if (peer.isVerified) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = "Verified friend",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = peer.bio.ifBlank { "No bio added yet" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (peer.phoneNumber.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Phone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(text = peer.phoneNumber, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = if (isOnline) "Connected (${friendlyTransportLabel(peer.transportMode)})"
                            else "Private End-to-End Encryption",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = "Messages stay encrypted between you and ${peer.displayName}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onVerifySafety()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("peer_profile_verify_button")
                ) {
                    Text("Security Code")
                }
                Button(
                    onClick = {
                        onDismiss()
                        onCall()
                    },
                    enabled = isOnline || peer.relayPubHex.length == 64,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("peer_profile_call_button")
                ) {
                    Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Voice Call")
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

fun friendlyTransportLabel(mode: String): String = when (mode) {
    TransportMode.BLUETOOTH_MESH -> "Bluetooth"
    TransportMode.WIFI_DIRECT -> "Wi-Fi Direct"
    TransportMode.LAN_TCP -> "Same Wi-Fi"
    TransportMode.MESH_HOP -> "Nearby Mesh"
    TransportMode.WAN_UDP, TransportMode.WAN_TCP, TransportMode.RELAY_E2EE -> "Online"
    else -> "Saved"
}

@Composable
fun E2eeStatusPill(
    label: String,
    isActive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val accent = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CryptographicSigil(
    fingerprint: String,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val hashBytes = remember(fingerprint) {
        fingerprint.toByteArray(Charsets.UTF_8)
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(8.dp)
    ) {
        val grid = 5
        val cellW = size.width / grid
        val cellH = size.height / grid
        for (row in 0 until grid) {
            for (col in 0 until 3) {
                val idx = (row * 3 + col) % maxOf(1, hashBytes.size)
                val b = abs(hashBytes.getOrElse(idx) { 1 }.toInt())
                val active = (b % 2) == 0
                if (active) {
                    val color = if ((b % 3) == 0) secondary else primary
                    val mirrorCol = grid - 1 - col
                    drawRoundRect(
                        color = color.copy(alpha = 0.88f),
                        topLeft = Offset(col * cellW + 2f, row * cellH + 2f),
                        size = Size(cellW - 4f, cellH - 4f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    if (mirrorCol != col) {
                        drawRoundRect(
                            color = color.copy(alpha = 0.88f),
                            topLeft = Offset(mirrorCol * cellW + 2f, row * cellH + 2f),
                            size = Size(cellW - 4f, cellH - 4f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AnimatedRadarCanvas(
    isScanning: Boolean,
    peerCount: Int,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val transition = rememberInfiniteTransition(label = "radar")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_pulse"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = minOf(size.width, size.height) / 2f - 8f

            for (i in 1..3) {
                drawCircle(
                    color = primary.copy(alpha = 0.16f),
                    radius = maxR * (i / 3f),
                    center = center,
                    style = Stroke(width = 2f)
                )
            }

            if (isScanning) {
                val r1 = maxR * pulse
                val r2 = maxR * ((pulse + 0.5f) % 1f)
                drawCircle(
                    color = primary.copy(alpha = (1f - pulse) * 0.45f),
                    radius = r1,
                    center = center,
                    style = Stroke(width = 3.5f)
                )
                drawCircle(
                    color = secondary.copy(alpha = (1f - ((pulse + 0.5f) % 1f)) * 0.35f),
                    radius = r2,
                    center = center,
                    style = Stroke(width = 2.5f)
                )
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.9f), secondary.copy(alpha = 0.5f)),
                    center = center,
                    radius = 22f
                ),
                radius = 18f,
                center = center
            )
        }
        Text(
            text = if (isScanning) "$peerCount found" else "Paused",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
        )
    }
}

@Composable
fun VoiceWaveformCanvas(
    localLevel: Float,
    remoteLevel: Float,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave_phase"
    )

    Canvas(modifier = modifier) {
        val barCount = 24
        val spacing = size.width / (barCount * 1.6f)
        val barW = spacing * 0.9f
        val step = size.width / barCount
        val energy = maxOf(localLevel, remoteLevel, 0.08f)

        for (i in 0 until barCount) {
            val centerDist = abs(i - barCount / 2f) / (barCount / 2f)
            val envelope = (1f - centerDist * 0.65f)
            val wave = 0.45f + 0.55f * abs(((i * 0.23f + phase) % 1f) - 0.5f) * 2f
            val h = (size.height * energy * envelope * wave).coerceIn(10f, size.height)
            val x = i * step + (step - barW) / 2f
            val y = (size.height - h) / 2f
            val color = if (i % 2 == 0) primary else secondary
            drawRoundRect(
                color = color.copy(alpha = 0.85f),
                topLeft = Offset(x, y),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectPeerSheet(
    defaultDialCode: String,
    isConnecting: Boolean,
    onDismiss: () -> Unit,
    onConnectInput: (String, String) -> Unit,
    onRunLoopbackTest: () -> Unit
) {
    var modeIndex by remember { mutableIntStateOf(0) }
    var dialCode by remember(defaultDialCode) { mutableStateOf(defaultDialCode.ifBlank { "+880" }) }
    var phoneInput by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Add a Friend",
                style = MaterialTheme.typography.headlineSmall
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = modeIndex == 0,
                    onClick = { modeIndex = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier.testTag("connect_mode_phone")
                ) {
                    Text("Phone Number")
                }
                SegmentedButton(
                    selected = modeIndex == 1,
                    onClick = { modeIndex = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier.testTag("connect_mode_token")
                ) {
                    Text("Invite Code / IP")
                }
            }

            if (modeIndex == 0) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.testTag("connect_phone_online_note")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                        )
                        Text(
                            text = "Note: To add a friend by phone number, both phones need internet ON and your friend must have opened Cryndal Chat with their phone number saved at least once. Nearby Bluetooth & Wi-Fi work offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                PhoneNumberWithCountryField(
                    phoneNumber = phoneInput,
                    onPhoneNumberChange = { phoneInput = it },
                    selectedDialCode = dialCode,
                    onDialCodeSelected = { dialCode = it.dialCode },
                    label = "Friend's Phone",
                    placeholder = "1712345678",
                    testTagPrefix = "connect_phone"
                )
            } else {
                Text(
                    text = "Paste a Cryndal invite link (cryndal://v2/...) or local IP:Port from your friend's screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text("Invite Code or IP:Port") },
                    placeholder = { Text("cryndal://v2/... or 192.168.1.5:4242") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("connect_peer_input")
                )
            }

            val activeInput = if (modeIndex == 0) phoneInput else tokenInput
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onRunLoopbackTest,
                    enabled = !isConnecting,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("loopback_test_button")
                ) {
                    Text("Self Test")
                }
                Button(
                    onClick = { onConnectInput(activeInput, dialCode) },
                    enabled = !isConnecting && activeInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("connect_submit_button")
                ) {
                    Text(if (isConnecting) "Finding..." else "Add Friend")
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SafetyVerifySheet(
    peerName: String,
    fingerprint: String,
    isVerified: Boolean,
    onToggleVerified: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.VerifiedUser,
                contentDescription = null,
                tint = if (isVerified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = "Security Code · $peerName",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Compare this code with $peerName in person or on a call to make sure your chat is private.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CryptographicSigil(
                fingerprint = fingerprint,
                modifier = Modifier.size(96.dp)
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = fingerprint.ifEmpty { "Waiting for first connection" },
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(14.dp)
                )
            }
            Button(
                onClick = { onToggleVerified(!isVerified) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("toggle_verify_peer_button")
            ) {
                Text(if (isVerified) "Verified · Tap to Remove" else "Mark as Verified")
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Close")
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
fun IncomingCallBanner(
    callState: CallState.IncomingRinging,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
        tonalElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PeerAvatar(name = callState.peerName, isOnline = true, size = 44.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = callState.peerName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Incoming Private Voice Call",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Surface(
                onClick = onDecline,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("banner_decline_call_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.CallEnd,
                        contentDescription = "Decline call",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Surface(
                onClick = onAccept,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("banner_accept_call_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = "Accept call",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun InAppUpdateDialog(
    updateState: AppUpdateState,
    onDownload: (UpdateReleaseInfo) -> Unit,
    onInstall: (File) -> Unit,
    onDismiss: () -> Unit
) {
    if (updateState is AppUpdateState.Idle) return

    var autoTriggeredFilePath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(updateState) {
        if (updateState is AppUpdateState.ReadyToInstall &&
            !updateState.needsInstallPermission &&
            autoTriggeredFilePath != updateState.apkFile.absolutePath
        ) {
            autoTriggeredFilePath = updateState.apkFile.absolutePath
            onInstall(updateState.apkFile)
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (updateState !is AppUpdateState.Downloading) onDismiss()
        },
        icon = {
            when (updateState) {
                is AppUpdateState.UpToDate, is AppUpdateState.ReadyToInstall -> Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                else -> Icon(
                    imageVector = Icons.Filled.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        },
        title = {
            val heading = when (updateState) {
                is AppUpdateState.Checking -> "Checking for Updates"
                is AppUpdateState.UpToDate -> "You're Up to Date"
                is AppUpdateState.Available -> "Update Available · v${updateState.info.versionName}"
                is AppUpdateState.Downloading -> "Downloading v${updateState.info.versionName}"
                is AppUpdateState.ReadyToInstall -> "Ready to Install v${updateState.info.versionName}"
                is AppUpdateState.Error -> "Update Check"
                AppUpdateState.Idle -> ""
            }
            Text(text = heading, style = MaterialTheme.typography.titleLarge)
        },
        text = {
            when (updateState) {
                is AppUpdateState.Checking -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = "Checking latest release for Cryndal Chat v${BuildConfig.VERSION_NAME}...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                is AppUpdateState.UpToDate -> {
                    Text(
                        text = "Cryndal Chat v${updateState.currentVersion} is the latest version installed.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                is AppUpdateState.Available -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Current: v${BuildConfig.VERSION_NAME}  →  New: v${updateState.info.versionName}" +
                                if (updateState.info.sizeBytes > 0) " (${formatFileSize(updateState.info.sizeBytes)})" else "",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "What's New:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 60.dp, max = 210.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = updateState.info.changelog,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
                is AppUpdateState.Downloading -> {
                    val percent = (updateState.progress * 100f).toInt().coerceIn(0, 100)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (updateState.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { updateState.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (updateState.totalBytes > 0L) {
                                    "${formatFileSize(updateState.downloadedBytes)} / ${formatFileSize(updateState.totalBytes)}"
                                } else {
                                    "${formatFileSize(updateState.downloadedBytes)} downloaded"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (updateState.totalBytes > 0L) "$percent%" else "Downloading...",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "Installer will open inside this app as soon as the download completes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is AppUpdateState.ReadyToInstall -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Update v${updateState.info.versionName} is downloaded and ready to install.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (updateState.needsInstallPermission) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = "Android needs permission to install updates from Cryndal Chat. Tap 'Allow & Install', enable it, then come back to complete installation.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
                is AppUpdateState.Error -> {
                    Text(
                        text = updateState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                AppUpdateState.Idle -> Unit
            }
        },
        confirmButton = {
            when (updateState) {
                is AppUpdateState.Available -> {
                    Button(
                        onClick = { onDownload(updateState.info) },
                        modifier = Modifier.testTag("update_download_button")
                    ) {
                        Text("Download & Install")
                    }
                }
                is AppUpdateState.ReadyToInstall -> {
                    Button(
                        onClick = { onInstall(updateState.apkFile) },
                        modifier = Modifier.testTag("update_install_now_button")
                    ) {
                        Text(if (updateState.needsInstallPermission) "Allow & Install" else "Install Now")
                    }
                }
                is AppUpdateState.Error -> {
                    val info = updateState.info
                    if (info != null) {
                        Button(
                            onClick = { onDownload(info) },
                            modifier = Modifier.testTag("update_retry_button")
                        ) {
                            Text("Retry Download")
                        }
                    } else {
                        Button(onClick = onDismiss) { Text("OK") }
                    }
                }
                is AppUpdateState.UpToDate -> {
                    Button(onClick = onDismiss) { Text("OK") }
                }
                is AppUpdateState.Checking, is AppUpdateState.Downloading, AppUpdateState.Idle -> Unit
            }
        },
        dismissButton = {
            when (updateState) {
                is AppUpdateState.Downloading -> {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("update_cancel_button")
                    ) {
                        Text("Cancel")
                    }
                }
                is AppUpdateState.Available, is AppUpdateState.ReadyToInstall -> {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("update_later_button")
                    ) {
                        Text("Later")
                    }
                }
                is AppUpdateState.Error -> {
                    if (updateState.info != null) {
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                }
                else -> Unit
            }
        }
    )
}

fun formatRelativeTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(timestamp))
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.2f MB".format(mb)
}
