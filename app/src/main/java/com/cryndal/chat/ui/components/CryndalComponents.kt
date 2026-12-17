package com.cryndal.chat.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cryndal.chat.p2p.CallState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun PeerAvatar(
    name: String,
    isOnline: Boolean,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surface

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
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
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

/**
 * Deterministic 5x5 symmetric geometric cryptographic sigil rendered from a key fingerprint.
 */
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
            text = if (isScanning) "$peerCount online" else "Paused",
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
    isConnecting: Boolean,
    onDismiss: () -> Unit,
    onConnectInput: (String) -> Unit,
    onRunLoopbackTest: () -> Unit
) {
    var input by remember { mutableStateOf("") }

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
                text = "Find Friend or Connect Peer",
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = "Enter a friend's Phone Number (+880...) for zero-server lookup across cities, paste a cryndal://v2/... token, or enter IP:Port.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Phone Number, Token, or IP:Port") },
                placeholder = { Text("+8801712345678 or cryndal://v2/...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("connect_peer_input")
            )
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
                    Text("Loopback Test")
                }
                Button(
                    onClick = { onConnectInput(input) },
                    enabled = !isConnecting && input.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("connect_submit_button")
                ) {
                    Text(if (isConnecting) "Handshaking..." else "Connect")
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
                text = "Safety Number · $peerName",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Compare this SHA-256 ECDH fingerprint with $peerName in person or on call to confirm zero MITM tampering.",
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
                    text = fingerprint.ifEmpty { "Pending handshake" },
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
                Text(if (isVerified) "Verified · Tap to Revoke" else "Mark Peer as Verified")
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
                    text = "Incoming E2EE Voice Call",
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
