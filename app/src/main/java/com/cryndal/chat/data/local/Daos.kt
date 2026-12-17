package com.cryndal.chat.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PeerDao {
    @Query("SELECT * FROM peers ORDER BY lastMessageTime DESC")
    fun observeAllPeers(): Flow<List<PeerEntity>>

    @Query("SELECT * FROM peers WHERE peerId = :peerId LIMIT 1")
    fun observePeer(peerId: String): Flow<PeerEntity?>

    @Query("SELECT * FROM peers WHERE peerId = :peerId LIMIT 1")
    suspend fun getPeer(peerId: String): PeerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: PeerEntity)

    @Query("UPDATE peers SET unreadCount = 0 WHERE peerId = :peerId")
    suspend fun clearUnread(peerId: String)

    @Query("UPDATE peers SET isVerified = :verified WHERE peerId = :peerId")
    suspend fun setVerified(peerId: String, verified: Boolean)

    @Query("DELETE FROM peers WHERE peerId = :peerId")
    suspend fun deletePeer(peerId: String)

    @Query("DELETE FROM peers")
    suspend fun deleteAllPeers()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE peerId = :peerId ORDER BY timestamp ASC")
    fun observeMessagesForPeer(peerId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE type = 'FILE' ORDER BY timestamp DESC")
    fun observeAllFiles(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE fileId = :fileId LIMIT 1")
    suspend fun getMessageByFileId(fileId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE peerId = :peerId AND isOutgoing = 1 AND type = 'TEXT' AND deliveryStatus != 'DELIVERED' ORDER BY timestamp ASC")
    suspend fun getPendingMessagesForPeer(peerId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE isOutgoing = 1 AND type = 'TEXT' AND deliveryStatus = 'QUEUED' ORDER BY timestamp ASC")
    suspend fun getAllQueuedMessages(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: MessageEntity)

    @Query("UPDATE messages SET deliveryStatus = :status WHERE id = :messageId")
    suspend fun updateDeliveryStatus(messageId: String, status: String)

    @Query("UPDATE messages SET fileProgress = :progress, transferStatus = :status WHERE fileId = :fileId")
    suspend fun updateFileProgress(fileId: String, progress: Float, status: String)

    @Query(
        "UPDATE messages SET fileProgress = 1.0, transferStatus = :status, fileLocalPath = :localPath, fileSha256 = :sha256 WHERE fileId = :fileId"
    )
    suspend fun markFileCompleted(fileId: String, status: String, localPath: String, sha256: String)

    @Query("DELETE FROM messages WHERE peerId = :peerId")
    suspend fun deleteMessagesForPeer(peerId: String)

    @Query("DELETE FROM messages")
    suspend fun deleteAllMessages()
}

@Dao
interface CallLogDao {
    @Query("SELECT * FROM call_logs ORDER BY timestamp DESC")
    fun observeCallLogs(): Flow<List<CallLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCallLog(log: CallLogEntity)

    @Query("DELETE FROM call_logs")
    suspend fun deleteAllCallLogs()
}
