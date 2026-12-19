package com.cryndal.chat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cryndal.chat.p2p.CallState
import com.cryndal.chat.ui.components.E2eeStatusPill
import com.cryndal.chat.ui.components.PeerAvatar
import com.cryndal.chat.ui.components.VoiceWaveformCanvas
import kotlinx.coroutines.delay

@Composable
fun CallScreen(
    callState: CallState,
    peerAvatarB64: String = "",
    localAudioLevel: Float,
    remoteAudioLevel: Float,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val peerName = when (callState) {
        is CallState.OutgoingRinging -> callState.peerName
        is CallState.IncomingRinging -> callState.peerName
        is CallState.Active -> callState.peerName
        CallState.Idle -> ""
    }

    var elapsedSeconds by remember(callState) { mutableLongStateOf(0L) }
    LaunchedEffect(callState) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        if (callState is CallState.Active) {
            while (true) {
                elapsedSeconds = ((System.currentTimeMillis() - callState.startedAtMillis) / 1000L)
                    .coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceContainerLow,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            E2eeStatusPill(label = "Encrypted P2P Voice")

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                PeerAvatar(
                    name = peerName,
                    isOnline = true,
                    avatarB64 = peerAvatarB64,
                    size = 104.dp
                )
                Text(
                    text = peerName,
                    style = MaterialTheme.typography.headlineMedium
                )
                val statusLabel = when (callState) {
                    is CallState.OutgoingRinging -> "Calling..."
                    is CallState.IncomingRinging -> "Incoming voice call"
                    is CallState.Active -> "%02d:%02d · Encrypted Audio".format(
                        elapsedSeconds / 60,
                        elapsedSeconds % 60
                    )
                    CallState.Idle -> ""
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(12.dp))
                VoiceWaveformCanvas(
                    localLevel = localAudioLevel,
                    remoteLevel = remoteAudioLevel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                )
            }

            if (callState is CallState.IncomingRinging) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CallCircleControl(
                        icon = Icons.Filled.CallEnd,
                        label = "Decline",
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = Color.White,
                        testTag = "call_decline_button",
                        onClick = onDecline
                    )
                    CallCircleControl(
                        icon = Icons.Filled.Call,
                        label = "Accept",
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        testTag = "call_accept_button",
                        onClick = onAccept
                    )
                }
            } else {
                val isMuted = (callState as? CallState.Active)?.isMuted == true
                val isSpeaker = (callState as? CallState.Active)?.isSpeakerOn == true

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CallCircleControl(
                        icon = if (isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                        label = if (isMuted) "Unmute" else "Mute",
                        containerColor = if (isMuted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (isMuted) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        testTag = "call_mute_button",
                        onClick = onToggleMute
                    )
                    CallCircleControl(
                        icon = Icons.Filled.CallEnd,
                        label = "End",
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = Color.White,
                        testTag = "call_end_button",
                        onClick = onEndCall
                    )
                    CallCircleControl(
                        icon = Icons.Filled.VolumeUp,
                        label = "Speaker",
                        containerColor = if (isSpeaker) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (isSpeaker) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        testTag = "call_speaker_button",
                        onClick = onToggleSpeaker
                    )
                }
            }
        }
    }
}

@Composable
private fun CallCircleControl(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = containerColor,
            modifier = Modifier
                .size(64.dp)
                .testTag(testTag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
