/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import android.net.Uri
import android.util.Base64
import org.json.JSONObject

enum class DiscoveryTransport {
    MDNS_WIFI,
    BLUETOOTH_MESH,
    WIFI_DIRECT
}

data class DiscoveredPeer(
    val serviceName: String,
    val peerId: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val transport: DiscoveryTransport = DiscoveryTransport.MDNS_WIFI,
    val bluetoothAddress: String = "",
    val wifiDirectAddress: String = "",
    val fingerprintPrefix: String = ""
)

data class NodeStatus(
    val isListening: Boolean = false,
    val tcpPort: Int = 0,
    val udpPort: Int = 0,
    val localAddresses: List<String> = emptyList(),
    val publicIp: String = "",
    val publicUdpPort: Int = 0,
    val natType: NatType = NatType.UNKNOWN,
    val upnpMappedPort: Int = 0,
    val relayCount: Int = 0,
    val isDiscovering: Boolean = false,
    val bluetoothActive: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val meshRelayedCount: Int = 0,
    val activeSessionCount: Int = 0,
    val ntfyActive: Boolean = false,
    val statusMessage: String = "Initializing P2P node..."
)

object CryndalInviteToken {
    private const val PREFIX_V2 = "cryndal://v2/"
    private const val PREFIX_V1 = "cryndal://v1/"

    fun encode(
        nodeId: String,
        displayName: String,
        localHost: String,
        localTcpPort: Int,
        publicIp: String,
        publicUdpPort: Int,
        identityPubKeyB64: String,
        relayPubHex: String,
        bio: String = "",
        ntfyTopic: String = ""
    ): String {
        val json = JSONObject().apply {
            put("id", nodeId)
            put("name", displayName)
            put("host", localHost)
            put("port", localTcpPort)
            if (publicIp.isNotEmpty() && publicUdpPort > 0) {
                put("pubIp", publicIp)
                put("pubPort", publicUdpPort)
            }
            put("pub", identityPubKeyB64)
            if (relayPubHex.isNotEmpty()) {
                put("rPub", relayPubHex)
            }
            if (bio.isNotEmpty()) {
                put("bio", bio.take(120))
            }
            if (ntfyTopic.isNotEmpty()) {
                put("ntfy", ntfyTopic)
            }
        }.toString()
        val encoded = Base64.encodeToString(
            json.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$PREFIX_V2$encoded"
    }

    data class ParsedInvite(
        val nodeId: String?,
        val displayName: String?,
        val host: String,
        val port: Int,
        val publicIp: String?,
        val publicUdpPort: Int,
        val identityPubKeyB64: String?,
        val relayPubHex: String?,
        val bio: String = "",
        val avatarB64: String = "",
        val ntfyTopic: String = ""
    )

    fun parse(input: String): ParsedInvite? {
        val trimmed = input.trim()
        if (trimmed.startsWith(PREFIX_V2) || trimmed.startsWith(PREFIX_V1)) {
            val payload = if (trimmed.startsWith(PREFIX_V2)) {
                trimmed.removePrefix(PREFIX_V2)
            } else {
                trimmed.removePrefix(PREFIX_V1)
            }
            return runCatching {
                val decoded = String(
                    Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
                    Charsets.UTF_8
                )
                val obj = JSONObject(decoded)
                val host = obj.optString("host").trim()
                val port = obj.optInt("port", 0)
                val pubIp = obj.optString("pubIp").trim().takeIf { it.isNotEmpty() }
                val pubPort = obj.optInt("pubPort", 0)
                val idPub = obj.optString("pub").takeIf { it.isNotEmpty() }
                val rPub = obj.optString("rPub").takeIf { it.isNotEmpty() }
                val hasDirect = (host.isNotEmpty() && port > 0) || (pubIp != null && pubPort > 0)
                val hasRelay = idPub != null && rPub != null
                if (!hasDirect && !hasRelay) return null
                ParsedInvite(
                    nodeId = obj.optString("id").takeIf { it.isNotEmpty() },
                    displayName = obj.optString("name").takeIf { it.isNotEmpty() },
                    host = host,
                    port = port,
                    publicIp = pubIp,
                    publicUdpPort = pubPort,
                    identityPubKeyB64 = idPub,
                    relayPubHex = rPub,
                    bio = obj.optString("bio", ""),
                    avatarB64 = obj.optString("ava", ""),
                    ntfyTopic = obj.optString("ntfy", "")
                )
            }.getOrNull()
        }

        if (trimmed.contains(":")) {
            val parts = trimmed.split(":")
            if (parts.size == 2) {
                val host = parts[0].trim()
                val port = parts[1].trim().toIntOrNull()
                if (host.isNotEmpty() && port != null && port in 1..65535) {
                    return ParsedInvite(
                        nodeId = null,
                        displayName = null,
                        host = host,
                        port = port,
                        publicIp = host,
                        publicUdpPort = port,
                        identityPubKeyB64 = null,
                        relayPubHex = null
                    )
                }
            }
        }
        return null
    }
}

data class OutgoingFilePayload(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long
)
