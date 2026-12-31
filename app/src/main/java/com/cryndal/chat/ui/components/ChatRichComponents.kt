/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.PeerEntity
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

sealed interface ParsedRichMessage {
    data class Location(val lat: Double, val lng: Double, val label: String) : ParsedRichMessage
    data class Contact(val name: String, val phone: String, val nodeId: String, val invite: String) : ParsedRichMessage
}

object RichChatPayload {
    const val LOCATION_PREFIX = "cryndal:loc:"
    const val CONTACT_PREFIX = "cryndal:contact:"

    fun encodeLocation(lat: Double, lng: Double, label: String = "Current Location"): String {
        val obj = JSONObject().apply {
            put("lat", lat)
            put("lng", lng)
            put("label", label)
        }
        return LOCATION_PREFIX + obj.toString()
    }

    fun encodeContact(name: String, phone: String, nodeId: String, invite: String = ""): String {
        val obj = JSONObject().apply {
            put("name", name)
            put("phone", phone)
            put("nodeId", nodeId)
            if (invite.isNotBlank()) put("invite", invite)
        }
        return CONTACT_PREFIX + obj.toString()
    }

    fun parse(text: String): ParsedRichMessage? {
        return when {
            text.startsWith(LOCATION_PREFIX) -> runCatching {
                val obj = JSONObject(text.removePrefix(LOCATION_PREFIX))
                ParsedRichMessage.Location(
                    lat = obj.getDouble("lat"),
                    lng = obj.getDouble("lng"),
                    label = obj.optString("label", "Shared Location")
                )
            }.getOrNull()
            text.startsWith(CONTACT_PREFIX) -> runCatching {
                val obj = JSONObject(text.removePrefix(CONTACT_PREFIX))
                ParsedRichMessage.Contact(
                    name = obj.optString("name", "Contact"),
                    phone = obj.optString("phone", ""),
                    nodeId = obj.optString("nodeId", ""),
                    invite = obj.optString("invite", "")
                )
            }.getOrNull()
            else -> null
        }
    }

    fun readablePreview(text: String): String = when (val parsed = parse(text)) {
        is ParsedRichMessage.Location -> "Location: ${parsed.label}"
        is ParsedRichMessage.Contact -> "Contact: ${parsed.name}"
        null -> text
    }
}

@Composable
fun ChatWallpaperBackground(modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val topColor = if (isDark) Color(0xFF0A1219) else Color(0xFFEBF2F5)
    val midColor = if (isDark) Color(0xFF0D1821) else Color(0xFFE5EEF2)
    val bottomColor = if (isDark) Color(0xFF0A141C) else Color(0xFFDCE7EC)
    val glowColor = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.08f else 0.07f)
    val dotColor = if (isDark) Color.White.copy(alpha = 0.032f) else Color(0xFF0F172A).copy(alpha = 0.04f)
    val lineColor = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.045f else 0.04f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(topColor, midColor, bottomColor)))
            .background(
                Brush.radialGradient(
                    colors = listOf(glowColor, Color.Transparent),
                    radius = 900f
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 34.dp.toPx()
            val dotRadius = 1.6.dp.toPx()
            val cols = (size.width / step).toInt() + 1
            val rows = (size.height / step).toInt() + 1
            for (r in 0..rows) {
                for (c in 0..cols) {
                    val offsetX = if (r % 2 == 0) 0f else step / 2f
                    val x = c * step + offsetX
                    val y = r * step
                    drawCircle(
                        color = dotColor,
                        radius = dotRadius,
                        center = Offset(x, y)
                    )
                    if ((r + c) % 4 == 0) {
                        val arm = 4.5.dp.toPx()
                        drawLine(
                            color = lineColor,
                            start = Offset(x - arm, y),
                            end = Offset(x, y - arm),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = lineColor,
                            start = Offset(x, y - arm),
                            end = Offset(x + arm, y),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = lineColor,
                            start = Offset(x + arm, y),
                            end = Offset(x, y + arm),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = lineColor,
                            start = Offset(x, y + arm),
                            end = Offset(x - arm, y),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DayDividerPill(timestampMs: Long) {
    val label = formatDayLabel(timestampMs)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

fun isSameDay(ts1: Long, ts2: Long): Boolean {
    val c1 = Calendar.getInstance().apply { timeInMillis = ts1 }
    val c2 = Calendar.getInstance().apply { timeInMillis = ts2 }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
        c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}

private fun formatDayLabel(ts: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = ts }
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    ) {
        return "Today"
    }
    now.add(Calendar.DAY_OF_YEAR, -1)
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    ) {
        return "Yesterday"
    }
    return SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(ts))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatAttachmentSheet(
    isDirectOnline: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onVideo: () -> Unit,
    onDocument: () -> Unit,
    onLocation: () -> Unit,
    onContact: () -> Unit,
    onAudio: () -> Unit,
    onVoiceNote: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Share in chat",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (!isDirectOnline) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "Location, Contact & Voice ready",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Row 1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AttachmentTile(
                    label = "Camera",
                    icon = Icons.Filled.CameraAlt,
                    tint = Color(0xFFEC4899),
                    tag = "attach_camera",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onCamera() }
                )
                AttachmentTile(
                    label = "Gallery",
                    icon = Icons.Filled.PhotoLibrary,
                    tint = Color(0xFF8B5CF6),
                    tag = "attach_gallery",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onGallery() }
                )
                AttachmentTile(
                    label = "Video",
                    icon = Icons.Filled.Videocam,
                    tint = Color(0xFFF97316),
                    tag = "attach_video",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onVideo() }
                )
                AttachmentTile(
                    label = "Document",
                    icon = Icons.Filled.Description,
                    tint = Color(0xFF3B82F6),
                    tag = "attach_document",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onDocument() }
                )
            }

            // Row 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AttachmentTile(
                    label = "Location",
                    icon = Icons.Filled.LocationOn,
                    tint = Color(0xFF10B981),
                    tag = "attach_location",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onLocation() }
                )
                AttachmentTile(
                    label = "Contact",
                    icon = Icons.Filled.Person,
                    tint = Color(0xFF06B6D4),
                    tag = "attach_contact",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onContact() }
                )
                AttachmentTile(
                    label = "Audio",
                    icon = Icons.Filled.AudioFile,
                    tint = Color(0xFFF59E0B),
                    tag = "attach_audio",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onAudio() }
                )
                AttachmentTile(
                    label = "Voice Note",
                    icon = Icons.Filled.Mic,
                    tint = Color(0xFF00C49A),
                    tag = "attach_voice_note",
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onVoiceNote() }
                )
            }

            if (!isDirectOnline) {
                Text(
                    text = "Tip: Photos, videos & large files need direct P2P (same Wi-Fi or Bluetooth). Location, Contact & Voice Notes work everywhere over relays.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun AttachmentTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(tint, tint.copy(alpha = 0.78f))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(25.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun ShareContactDialog(
    localIdentity: LocalNodeIdentity?,
    peers: List<PeerEntity>,
    myShareableToken: String?,
    onSelect: (name: String, phone: String, nodeId: String, invite: String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share Contact") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (localIdentity != null && localIdentity.isInitialized) {
                    item {
                        ContactPickRow(
                            name = "${localIdentity.displayName} (You)",
                            subtitle = localIdentity.phoneNumber.ifEmpty { localIdentity.nodeId },
                            onClick = {
                                onSelect(
                                    localIdentity.displayName,
                                    localIdentity.phoneNumber,
                                    localIdentity.nodeId,
                                    myShareableToken.orEmpty()
                                )
                            }
                        )
                    }
                }
                items(peers, key = { it.peerId }) { p ->
                    ContactPickRow(
                        name = p.displayName,
                        subtitle = p.phoneNumber.ifEmpty { p.peerId },
                        onClick = {
                            onSelect(p.displayName, p.phoneNumber, p.peerId, "")
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ContactPickRow(
    name: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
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
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "C",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun LocationBubbleContent(
    location: ParsedRichMessage.Location,
    isOut: Boolean
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val primaryTextColor = when {
        isOut && isDark -> Color(0xFFECFFF9)
        isOut -> Color(0xFF052E24)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val secondaryTextColor = when {
        isOut && isDark -> Color(0xFFBCEAD9).copy(alpha = 0.8f)
        isOut -> Color(0xFF0B4F3E).copy(alpha = 0.78f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val accentTint = if (isOut && isDark) Color(0xFF6EE7B7) else MaterialTheme.colorScheme.primary
    val coords = String.format(Locale.US, "%.5f, %.5f", location.lat, location.lng)
    val openMaps = {
        val uri = Uri.parse("geo:${location.lat},${location.lng}?q=${location.lat},${location.lng}(${Uri.encode(location.label)})")
        val fallback = Uri.parse("https://www.openstreetmap.org/?mlat=${location.lat}&mlon=${location.lng}#map=16/${location.lat}/${location.lng}")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }.onFailure {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, fallback)) }
        }
    }
    Column(
        modifier = Modifier
            .width(235.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable { openMaps() },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF0E3A36), Color(0xFF154E57))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val grid = 22.dp.toPx()
                val roadColor = Color.White.copy(alpha = 0.12f)
                var x = grid
                while (x < size.width) {
                    drawLine(roadColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    x += grid
                }
                var y = grid
                while (y < size.height) {
                    drawLine(roadColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    y += grid
                }
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF10B981).copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.LocationOn,
                    contentDescription = "Location pin",
                    tint = Color(0xFF34D399),
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = location.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = primaryTextColor
                )
                Text(
                    text = coords,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = secondaryTextColor
                )
            }
            Icon(
                imageVector = Icons.Filled.OpenInNew,
                contentDescription = "Open map",
                tint = accentTint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun ContactBubbleContent(
    contact: ParsedRichMessage.Contact,
    isOut: Boolean,
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val primaryTextColor = when {
        isOut && isDark -> Color(0xFFECFFF9)
        isOut -> Color(0xFF052E24)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val secondaryTextColor = when {
        isOut && isDark -> Color(0xFFBCEAD9).copy(alpha = 0.8f)
        isOut -> Color(0xFF0B4F3E).copy(alpha = 0.78f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val accentTint = if (isOut && isDark) Color(0xFF6EE7B7) else MaterialTheme.colorScheme.primary
    val copyValue = contact.invite.ifBlank { contact.phone.ifBlank { contact.nodeId } }
    Row(
        modifier = Modifier
            .width(230.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isOut && isDark) Color.Black.copy(alpha = 0.22f)
                else MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)
            )
            .clickable {
                if (copyValue.isNotBlank()) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Cryndal Contact", copyValue))
                    onFeedback("Contact info copied")
                }
            }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(Color(0xFF06B6D4).copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = contact.name.firstOrNull()?.uppercaseChar()?.toString() ?: "C",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = accentTint
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = contact.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = primaryTextColor
            )
            Text(
                text = contact.phone.ifBlank { contact.nodeId },
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = secondaryTextColor
            )
        }
        Icon(
            imageVector = Icons.Filled.ContentCopy,
            contentDescription = "Copy contact",
            tint = accentTint,
            modifier = Modifier.size(16.dp)
        )
    }
}
