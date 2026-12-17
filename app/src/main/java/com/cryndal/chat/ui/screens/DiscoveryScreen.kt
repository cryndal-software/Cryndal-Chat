package com.cryndal.chat.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.cryndal.chat.p2p.DiscoveredPeer
import com.cryndal.chat.p2p.DiscoveryTransport
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.ui.components.AnimatedRadarCanvas
import com.cryndal.chat.ui.components.PeerAvatar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoveryScreen(
    nodeStatus: NodeStatus,
    discoveredPeers: List<DiscoveredPeer>,
    shareableToken: String?,
    offlineMeshEnabled: Boolean,
    isConnecting: Boolean,
    onRefresh: () -> Unit,
    onGrantMeshPermissions: () -> Unit,
    onConnectDiscovered: (DiscoveredPeer) -> Unit,
    onOpenConnectSheet: () -> Unit,
    onRunLoopbackTest: () -> Unit,
    onCopyFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var permissionTick by remember { mutableIntStateOf(0) }

    val requiredMeshPermissions = remember {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.NEARBY_WIFI_DEVICES
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
            else -> arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }

    val allMeshPermsGranted = remember(permissionTick) {
        requiredMeshPermissions.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    val meshPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionTick++
        if (results.values.any { it }) {
            onGrantMeshPermissions()
            onRefresh()
        } else {
            onCopyFeedback("Bluetooth & Wi-Fi Direct permissions are needed for offline mesh")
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Mesh & WAN Radar",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = "Bluetooth Mesh · Wi-Fi Direct · Same Wi-Fi · Cross-City WAN",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("radar_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Refresh discovery"
                        )
                    }
                }
            }

            if (offlineMeshEnabled && !allMeshPermsGranted) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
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
                                    imageVector = Icons.Filled.Bluetooth,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Enable Offline Bluetooth & Wi-Fi Direct Mesh",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Text(
                                        text = "Grant nearby radio permissions to discover and relay encrypted messages with zero internet.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                            Button(
                                onClick = { meshPermissionLauncher.launch(requiredMeshPermissions) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("grant_mesh_permissions_button")
                            ) {
                                Text("Grant Nearby Mesh Permissions")
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AnimatedRadarCanvas(
                            isScanning = nodeStatus.isDiscovering || nodeStatus.bluetoothActive || nodeStatus.wifiDirectActive,
                            peerCount = discoveredPeers.size,
                            modifier = Modifier.size(150.dp)
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            RadioStatusBadge("Same Wi-Fi", nodeStatus.isDiscovering)
                            RadioStatusBadge("Wi-Fi Direct", nodeStatus.wifiDirectActive)
                            RadioStatusBadge("Bluetooth", nodeStatus.bluetoothActive)
                            RadioStatusBadge("Mesh Hops: ${nodeStatus.meshRelayedCount}", nodeStatus.meshRelayedCount > 0)
                        }

                        val lanLabel = if (nodeStatus.localAddresses.isNotEmpty()) {
                            "${nodeStatus.localAddresses.first()}:${nodeStatus.tcpPort}"
                        } else {
                            "127.0.0.1:${nodeStatus.tcpPort}"
                        }
                        val wanLabel = if (nodeStatus.publicIp.isNotEmpty()) {
                            "${nodeStatus.publicIp}:${nodeStatus.publicUdpPort}"
                        } else {
                            "Probing STUN..."
                        }
                        Text(
                            text = "WAN STUN: $wanLabel · ${nodeStatus.natType.name.replace('_', ' ')}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "LAN: $lanLabel · Relays: ${nodeStatus.relayCount}/3" +
                                if (nodeStatus.upnpMappedPort > 0) " · UPnP :${nodeStatus.upnpMappedPort}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenConnectSheet,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("radar_manual_connect_button")
                            ) {
                                Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Find / Connect")
                            }
                            Button(
                                onClick = onRunLoopbackTest,
                                enabled = !isConnecting,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("radar_loopback_button")
                            ) {
                                Icon(Icons.Filled.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Self-Test")
                            }
                        }
                    }
                }
            }

            if (shareableToken != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Your Global Cryndal Node Token (Cross-City)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Share your Phone Number or this Token with a friend in another city. Cryndal uses STUN UDP hole-punching + decentralized E2EE relay with zero main servers.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = shareableToken,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(shareableToken))
                                        onCopyFeedback("Node invite token copied")
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("copy_node_token_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Copy Token")
                                }
                                Button(
                                    onClick = {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, shareableToken)
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, "Share Cryndal Node Token"))
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("share_node_token_button")
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Share")
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Nearby Offline Mesh & Wi-Fi Peers (${discoveredPeers.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (discoveredPeers.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Scanning Bluetooth, Wi-Fi Direct & Same Wi-Fi...",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Bring another Cryndal device nearby for offline Bluetooth / Wi-Fi Direct mesh, join the same Wi-Fi/Hotspot, or search a friend's Phone Number via Find / Connect.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(discoveredPeers, key = { "${it.transport.name}_${it.serviceName}_${it.host}" }) { peer ->
                    val transportLabel = when (peer.transport) {
                        DiscoveryTransport.BLUETOOTH_MESH -> "BT MESH"
                        DiscoveryTransport.WIFI_DIRECT -> "WI-FI DIRECT"
                        DiscoveryTransport.MDNS_WIFI -> "SAME WI-FI"
                    }
                    val endpointLabel = when (peer.transport) {
                        DiscoveryTransport.BLUETOOTH_MESH -> peer.bluetoothAddress.ifEmpty { peer.host }
                        DiscoveryTransport.WIFI_DIRECT -> peer.wifiDirectAddress.ifEmpty { peer.host }
                        DiscoveryTransport.MDNS_WIFI -> "${peer.host}:${peer.port}"
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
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
                            PeerAvatar(name = peer.displayName, isOnline = true, size = 46.dp)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = peer.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = transportLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = endpointLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = { onConnectDiscovered(peer) },
                                enabled = !isConnecting,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("connect_discovered_${peer.peerId}")
                            ) {
                                Text("Pair")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioStatusBadge(label: String, active: Boolean) {
    val accent = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(50),
        color = if (active) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

