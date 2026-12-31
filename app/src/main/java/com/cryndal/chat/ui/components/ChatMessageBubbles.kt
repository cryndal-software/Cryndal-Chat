/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cryndal.chat.data.local.DeliveryStatus
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.ReactionsHelper
import com.cryndal.chat.data.local.TransferStatus
import java.io.File

private fun outgoingBubbleBrush(isDark: Boolean): Brush = if (isDark) {
    Brush.linearGradient(listOf(Color(0xFF0E604D), Color(0xFF094235)))
} else {
    Brush.linearGradient(listOf(Color(0xFFCFF7E6), Color(0xFFB6EFD7)))
}

private fun incomingBubbleColor(isDark: Boolean): Color = if (isDark) {
    Color(0xFF172430)
} else {
    Color(0xFFFFFFFF)
}

private fun incomingBubbleBorder(isDark: Boolean): BorderStroke = BorderStroke(
    0.6.dp,
    if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.08f)
)

private fun bubblePrimaryText(isOut: Boolean, isDark: Boolean, isDeleted: Boolean, fallback: Color): Color = when {
    isDeleted -> fallback
    isOut && isDark -> Color(0xFFECFFF9)
    isOut -> Color(0xFF052E24)
    isDark -> Color(0xFFEBF2F7)
    else -> Color(0xFF0F172A)
}

private fun bubbleSecondaryText(isOut: Boolean, isDark: Boolean): Color = when {
    isOut && isDark -> Color(0xFFBDEBD9).copy(alpha = 0.78f)
    isOut -> Color(0xFF0B4F3E).copy(alpha = 0.75f)
    isDark -> Color(0xFF94A8B8)
    else -> Color(0xFF526374)
}

private fun seenCheckTint(isDark: Boolean): Color = if (isDark) {
    Color(0xFF5EEAD4)
} else {
    Color(0xFF047857)
}

@Composable
fun EmptyChatWelcomeCard(
    peerName: String,
    avatarB64: String,
    isOnline: Boolean,
    onSayHi: () -> Unit
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = if (isDark) Color(0xFF13202B).copy(alpha = 0.88f) else Color.White.copy(alpha = 0.9f),
            border = BorderStroke(
                0.75.dp,
                if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.08f)
            ),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PeerAvatar(
                    name = peerName,
                    isOnline = isOnline,
                    avatarB64 = avatarB64,
                    size = 64.dp
                )
                Text(
                    text = peerName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Messages are end-to-end encrypted",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
                Text(
                    text = "Say hi to start your private conversation.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(2.dp))
                Surface(
                    onClick = onSayHi,
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("empty_chat_say_hi_button")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Say Hi",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ChatActionRow(
    label: String,
    icon: ImageVector,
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
fun ReactionsRow(reactionsJson: String, isOut: Boolean) {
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
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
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
fun MessageMetaRow(msg: MessageEntity, isOut: Boolean) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val metaColor = bubbleSecondaryText(isOut, isDark)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (msg.isPinned && !msg.isDeleted) {
            Icon(
                imageVector = Icons.Filled.PushPin,
                contentDescription = "Pinned",
                tint = seenCheckTint(isDark).copy(alpha = 0.9f),
                modifier = Modifier.size(10.dp)
            )
        }
        if (msg.isEdited && !msg.isDeleted) {
            Text(
                text = "edited",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontStyle = FontStyle.Italic,
                color = metaColor
            )
        }
        if (msg.expiresAt > 0L && !msg.isDeleted) {
            Icon(
                imageVector = Icons.Filled.Timer,
                contentDescription = "Disappearing message",
                tint = metaColor,
                modifier = Modifier.size(10.dp)
            )
        }
        Text(
            text = formatRelativeTime(msg.timestamp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = metaColor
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
                tint = if (isSeen) seenCheckTint(isDark) else metaColor,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TextMessageBubble(
    msg: MessageEntity,
    isGrouped: Boolean = false,
    onFeedback: (String) -> Unit,
    onLongClick: () -> Unit
) {
    val isOut = msg.isOutgoing
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val topCorner = if (isGrouped) 8.dp else 18.dp
    val bubbleShape = RoundedCornerShape(
        topStart = if (isOut) 18.dp else topCorner,
        topEnd = if (isOut) topCorner else 18.dp,
        bottomStart = if (isOut) 18.dp else 5.dp,
        bottomEnd = if (isOut) 5.dp else 18.dp
    )
    val bgBrush = when {
        msg.isDeleted -> SolidColor(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f))
        isOut -> outgoingBubbleBrush(isDark)
        else -> SolidColor(incomingBubbleColor(isDark))
    }
    val borderStroke = when {
        msg.isDeleted -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        isOut -> BorderStroke(
            0.5.dp,
            if (isDark) Color(0xFF2DD4BF).copy(alpha = 0.18f) else Color(0xFF059669).copy(alpha = 0.22f)
        )
        else -> incomingBubbleBorder(isDark)
    }
    val parsedRich = remember(msg.textContent, msg.isDeleted) {
        if (msg.isDeleted) null else RichChatPayload.parse(msg.textContent)
    }
    val textColor = bubblePrimaryText(
        isOut = isOut,
        isDark = isDark,
        isDeleted = msg.isDeleted,
        fallback = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 312.dp)
                .clip(bubbleShape)
                .background(bgBrush, bubbleShape)
                .border(borderStroke, bubbleShape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongClick
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!msg.isDeleted && !msg.replyToPreview.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isOut && isDark) {
                            Color.Black.copy(alpha = 0.22f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(24.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (isOut && isDark) Color(0xFF5EEAD4) else MaterialTheme.colorScheme.primary)
                            )
                            Column {
                                Text(
                                    text = msg.replyToSender?.ifBlank { "Reply" } ?: "Reply",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isOut && isDark) Color(0xFF5EEAD4) else MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = RichChatPayload.readablePreview(msg.replyToPreview),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = bubbleSecondaryText(isOut, isDark)
                                )
                            }
                        }
                    }
                }

                when (parsedRich) {
                    is ParsedRichMessage.Location -> {
                        LocationBubbleContent(location = parsedRich, isOut = isOut)
                        Box(modifier = Modifier.align(Alignment.End)) {
                            MessageMetaRow(msg = msg, isOut = isOut)
                        }
                    }
                    is ParsedRichMessage.Contact -> {
                        ContactBubbleContent(contact = parsedRich, isOut = isOut, onFeedback = onFeedback)
                        Box(modifier = Modifier.align(Alignment.End)) {
                            MessageMetaRow(msg = msg, isOut = isOut)
                        }
                    }
                    null -> {
                        val isShortSingleLine = !msg.isDeleted &&
                            msg.replyToPreview.isNullOrBlank() &&
                            msg.textContent.length <= 24 &&
                            !msg.textContent.contains('\n')
                        if (isShortSingleLine) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = msg.textContent,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = textColor
                                )
                                MessageMetaRow(msg = msg, isOut = isOut)
                            }
                        } else {
                            Text(
                                text = if (msg.isDeleted) "Message deleted" else msg.textContent,
                                style = MaterialTheme.typography.bodyLarge,
                                fontStyle = if (msg.isDeleted) FontStyle.Italic else FontStyle.Normal,
                                color = textColor
                            )
                            Box(modifier = Modifier.align(Alignment.End)) {
                                MessageMetaRow(msg = msg, isOut = isOut)
                            }
                        }
                    }
                }
            }
        }
        ReactionsRow(reactionsJson = msg.reactionsJson, isOut = isOut)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VoiceNoteBubble(
    msg: MessageEntity,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onLongClick: () -> Unit
) {
    val isOut = msg.isOutgoing
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val hasAudioFile = msg.fileLocalPath?.let { File(it).exists() } == true
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isOut) 18.dp else 5.dp,
        bottomEnd = if (isOut) 5.dp else 18.dp
    )
    val bgBrush = if (isOut) outgoingBubbleBrush(isDark) else SolidColor(incomingBubbleColor(isDark))
    val borderStroke = if (isOut) {
        BorderStroke(0.5.dp, if (isDark) Color(0xFF2DD4BF).copy(alpha = 0.18f) else Color(0xFF059669).copy(alpha = 0.22f))
    } else {
        incomingBubbleBorder(isDark)
    }
    val accent = if (isOut && isDark) Color(0xFF5EEAD4) else MaterialTheme.colorScheme.primary
    val waveHeights = remember(msg.id) { listOf(8, 15, 22, 12, 24, 16, 10, 20, 14, 18, 11, 23, 15, 9, 17, 12) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 228.dp, max = 288.dp)
                .clip(bubbleShape)
                .background(bgBrush, bubbleShape)
                .border(borderStroke, bubbleShape)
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
                        color = accent,
                        modifier = Modifier.requiredSize(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause voice note" else "Play voice note",
                                tint = if (isOut && isDark) Color(0xFF042F25) else MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (msg.isDeleted) {
                            Text(
                                text = "Voice note deleted",
                                style = MaterialTheme.typography.titleSmall,
                                fontStyle = FontStyle.Italic,
                                color = bubbleSecondaryText(isOut, isDark)
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                waveHeights.forEachIndexed { idx, h ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(h.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(
                                                if (isPlaying && idx % 2 == 0) accent
                                                else bubbleSecondaryText(isOut, isDark).copy(alpha = 0.55f)
                                            )
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${formatDurationMs(msg.voiceDurationMs)} · ${formatFileSize(msg.fileSize)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = bubbleSecondaryText(isOut, isDark)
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
fun FileMessageBubble(
    msg: MessageEntity,
    onOpenFile: (String, String?) -> Unit,
    onPreviewImage: () -> Unit,
    onLongClick: () -> Unit
) {
    val isOut = msg.isOutgoing
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val localFile = msg.fileLocalPath?.let { File(it) }
    val isImage = msg.fileMimeType?.startsWith("image/") == true
    val isVideo = msg.fileMimeType?.startsWith("video/") == true
    val isAudio = msg.fileMimeType?.startsWith("audio/") == true
    val canOpen = msg.transferStatus == TransferStatus.COMPLETED && localFile?.exists() == true
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isOut) 18.dp else 5.dp,
        bottomEnd = if (isOut) 5.dp else 18.dp
    )
    val bgBrush = if (isOut) outgoingBubbleBrush(isDark) else SolidColor(incomingBubbleColor(isDark))
    val borderStroke = if (isOut) {
        BorderStroke(0.5.dp, if (isDark) Color(0xFF2DD4BF).copy(alpha = 0.18f) else Color(0xFF059669).copy(alpha = 0.22f))
    } else {
        incomingBubbleBorder(isDark)
    }
    val accent = if (isOut && isDark) Color(0xFF5EEAD4) else MaterialTheme.colorScheme.primary
    val primaryText = bubblePrimaryText(isOut, isDark, false, MaterialTheme.colorScheme.onSurface)
    val secondaryText = bubbleSecondaryText(isOut, isDark)
    val fileIcon = when {
        isVideo -> Icons.Filled.Videocam
        isAudio -> Icons.Filled.AudioFile
        else -> Icons.Filled.Description
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(bubbleShape)
                .background(bgBrush, bubbleShape)
                .border(borderStroke, bubbleShape)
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
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isImage && localFile?.exists() == true) {
                    AsyncImage(
                        model = localFile,
                        contentDescription = msg.fileName ?: "Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .clip(RoundedCornerShape(13.dp))
                    )
                }
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(accent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = fileIcon,
                            contentDescription = null,
                            tint = accent
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = msg.fileName ?: "File",
                            style = MaterialTheme.typography.titleSmall,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatFileSize(msg.fileSize)} · ${msg.transferStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = secondaryText
                        )
                    }
                }
                if (msg.transferStatus == TransferStatus.TRANSFERRING) {
                    LinearProgressIndicator(
                        progress = { msg.fileProgress },
                        color = accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                            .clip(RoundedCornerShape(50))
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = 4.dp)
                ) {
                    MessageMetaRow(msg = msg, isOut = isOut)
                }
            }
        }
        ReactionsRow(reactionsJson = msg.reactionsJson, isOut = isOut)
    }
}
