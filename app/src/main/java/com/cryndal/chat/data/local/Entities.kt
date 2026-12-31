/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object MessageType {
    const val TEXT = "TEXT"
    const val FILE = "FILE"
    const val VOICE_NOTE = "VOICE_NOTE"
}

object TransferStatus {
    const val NONE = "NONE"
    const val TRANSFERRING = "TRANSFERRING"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
}

object DeliveryStatus {
    const val QUEUED = "QUEUED"
    const val SENT_RELAY = "SENT_RELAY"
    const val DELIVERED = "DELIVERED"
    const val SEEN = "SEEN"
}

object TransportMode {
    const val LAN_TCP = "LAN_TCP"
    const val WIFI_DIRECT = "WIFI_DIRECT"
    const val BLUETOOTH_MESH = "BLUETOOTH_MESH"
    const val MESH_HOP = "MESH_HOP"
    const val WAN_TCP = "WAN_TCP"
    const val WAN_UDP = "WAN_UDP"
    const val RELAY_E2EE = "RELAY_E2EE"
    const val OFFLINE = "OFFLINE"
}

object DisappearTimers {
    const val OFF = 0L
    const val ONE_HOUR = 60L * 60L * 1000L
    const val ONE_DAY = 24L * 60L * 60L * 1000L
    const val SEVEN_DAYS = 7L * 24L * 60L * 60L * 1000L

    fun label(ms: Long): String = when (ms) {
        ONE_HOUR -> "1 hour"
        ONE_DAY -> "24 hours"
        SEVEN_DAYS -> "7 days"
        else -> "Off"
    }
}

@Entity(tableName = "peers")
data class PeerEntity(
    @PrimaryKey val peerId: String,
    val displayName: String,
    val phoneNumber: String = "",
    val bio: String = "",
    val avatarB64: String = "",
    val identityPublicKey: String,
    val fingerprint: String,
    val lastIp: String = "",
    val lastPort: Int = 0,
    val publicIp: String = "",
    val publicUdpPort: Int = 0,
    val relayPubHex: String = "",
    val ntfyTopic: String = "",
    val bluetoothAddress: String = "",
    val transportMode: String = TransportMode.OFFLINE,
    val isVerified: Boolean = false,
    val isLoopback: Boolean = false,
    val unreadCount: Int = 0,
    val disappearAfterMs: Long = DisappearTimers.OFF,
    val lastMessagePreview: String = "",
    val lastMessageTime: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    indices = [Index(value = ["peerId", "timestamp"])]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val peerId: String,
    val senderId: String,
    val isOutgoing: Boolean,
    val type: String = MessageType.TEXT,
    val textContent: String = "",
    val fileId: String? = null,
    val fileName: String? = null,
    val fileSize: Long = 0L,
    val fileMimeType: String? = null,
    val fileLocalPath: String? = null,
    val fileSha256: String? = null,
    val fileProgress: Float = 0f,
    val transferStatus: String = TransferStatus.NONE,
    val deliveryStatus: String = DeliveryStatus.DELIVERED,
    val isEncryptedVerified: Boolean = true,
    val replyToId: String? = null,
    val replyToPreview: String? = null,
    val replyToSender: String? = null,
    val reactionsJson: String = "",
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false,
    val isPinned: Boolean = false,
    val expiresAt: Long = 0L,
    val voiceDurationMs: Long = 0L,
    val timestamp: Long = System.currentTimeMillis()
)

object ReactionsHelper {
    val QUICK_EMOJIS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

    fun parse(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        val regex = Regex("\"(me|peer)\"\\s*:\\s*\"([^\"]+)\"")
        regex.findAll(json).forEach { match ->
            result[match.groupValues[1]] = match.groupValues[2]
        }
        return result
    }

    fun format(map: Map<String, String>): String {
        val clean = map.filterValues { it.isNotBlank() }
        if (clean.isEmpty()) return ""
        return clean.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
            val safeVal = v.replace("\"", "").replace("\\", "")
            "\"$k\":\"$safeVal\""
        }
    }

    fun toggle(currentJson: String, actor: String, emoji: String): String {
        val map = parse(currentJson).toMutableMap()
        if (emoji.isBlank() || map[actor] == emoji) {
            map.remove(actor)
        } else {
            map[actor] = emoji
        }
        return format(map)
    }

    fun set(currentJson: String, actor: String, emoji: String): String {
        val map = parse(currentJson).toMutableMap()
        if (emoji.isBlank()) {
            map.remove(actor)
        } else {
            map[actor] = emoji
        }
        return format(map)
    }
}

