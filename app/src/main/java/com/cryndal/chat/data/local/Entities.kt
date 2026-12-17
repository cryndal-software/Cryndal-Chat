package com.cryndal.chat.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object MessageType {
    const val TEXT = "TEXT"
    const val FILE = "FILE"
    const val CALL_EVENT = "CALL_EVENT"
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
    val bluetoothAddress: String = "",
    val transportMode: String = TransportMode.OFFLINE,
    val isVerified: Boolean = false,
    val isLoopback: Boolean = false,
    val unreadCount: Int = 0,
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
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "call_logs")
data class CallLogEntity(
    @PrimaryKey val id: String,
    val peerId: String,
    val peerName: String,
    val direction: String,
    val status: String,
    val durationSeconds: Long = 0L,
    val timestamp: Long = System.currentTimeMillis()
)
