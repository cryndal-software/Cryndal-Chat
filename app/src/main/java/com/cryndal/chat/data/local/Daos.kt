/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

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

    @Query("SELECT * FROM peers ORDER BY lastMessageTime DESC")
    suspend fun getAllPeersSnapshot(): List<PeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: PeerEntity)

    @Query("UPDATE peers SET unreadCount = 0 WHERE peerId = :peerId")
    suspend fun clearUnread(peerId: String)

    @Query("UPDATE peers SET isVerified = :verified WHERE peerId = :peerId")
    suspend fun setVerified(peerId: String, verified: Boolean)

    @Query("UPDATE peers SET disappearAfterMs = :durationMs WHERE peerId = :peerId")
    suspend fun setDisappearTimer(peerId: String, durationMs: Long)

    @Query("UPDATE peers SET ntfyTopic = :topic WHERE peerId = :peerId")
    suspend fun updateNtfyTopic(peerId: String, topic: String)

    @Query("DELETE FROM peers WHERE peerId = :peerId")
    suspend fun deletePeer(peerId: String)

    @Query("DELETE FROM peers")
    suspend fun deleteAllPeers()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE peerId = :peerId AND (expiresAt = 0 OR expiresAt > :nowMs) ORDER BY timestamp ASC")
    fun observeMessagesForPeer(peerId: String, nowMs: Long = System.currentTimeMillis()): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE type = 'FILE' AND isDeleted = 0 ORDER BY timestamp DESC")
    fun observeAllFiles(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE fileId = :fileId LIMIT 1")
    suspend fun getMessageByFileId(fileId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE peerId = :peerId AND isOutgoing = 1 AND (type = 'TEXT' OR type = 'VOICE_NOTE') AND isDeleted = 0 AND deliveryStatus != 'DELIVERED' AND deliveryStatus != 'SEEN' ORDER BY timestamp ASC")
    suspend fun getPendingMessagesForPeer(peerId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE isOutgoing = 1 AND (type = 'TEXT' OR type = 'VOICE_NOTE') AND isDeleted = 0 AND deliveryStatus = 'QUEUED' ORDER BY timestamp ASC")
    suspend fun getAllQueuedMessages(): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesSnapshot(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: MessageEntity)

    @Query("UPDATE messages SET deliveryStatus = :status WHERE id = :messageId")
    suspend fun updateDeliveryStatus(messageId: String, status: String)

    @Query("UPDATE messages SET deliveryStatus = 'SEEN' WHERE peerId = :peerId AND isOutgoing = 1 AND timestamp <= :upToTimestamp AND deliveryStatus != 'SEEN'")
    suspend fun markOutgoingSeenUpTo(peerId: String, upToTimestamp: Long)

    @Query("UPDATE messages SET textContent = :newText, isEdited = 1 WHERE id = :messageId AND isDeleted = 0")
    suspend fun updateMessageContent(messageId: String, newText: String)

    @Query("UPDATE messages SET textContent = 'Message deleted', isDeleted = 1, isPinned = 0, reactionsJson = '', fileLocalPath = null WHERE id = :messageId")
    suspend fun markMessageDeleted(messageId: String)

    @Query("UPDATE messages SET reactionsJson = :reactionsJson WHERE id = :messageId")
    suspend fun updateMessageReactions(messageId: String, reactionsJson: String)

    @Query("UPDATE messages SET isPinned = 0 WHERE peerId = :peerId")
    suspend fun unpinAllForPeer(peerId: String)

    @Query("UPDATE messages SET isPinned = :pinned WHERE id = :messageId")
    suspend fun setMessagePinned(messageId: String, pinned: Boolean)

    @Query("DELETE FROM messages WHERE expiresAt > 0 AND expiresAt <= :nowMs")
    suspend fun deleteExpiredMessages(nowMs: Long)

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
