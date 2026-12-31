/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.data.repository

import android.content.Context
import android.net.Uri
import com.cryndal.chat.data.backup.BackupSummary
import com.cryndal.chat.data.backup.CryndalBackupManager
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageDao
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.NodePreferences
import com.cryndal.chat.data.local.PeerDao
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.p2p.CryndalInviteToken
import com.cryndal.chat.p2p.DiscoveredPeer
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.p2p.OutgoingFilePayload
import com.cryndal.chat.p2p.P2pNodeManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

class CryndalRepository(
    private val peerDao: PeerDao,
    private val messageDao: MessageDao,
    private val preferences: NodePreferences,
    private val p2pManager: P2pNodeManager
) {
    val localIdentity: Flow<LocalNodeIdentity> = preferences.nodeIdentityFlow
    val allPeers: Flow<List<PeerEntity>> = peerDao.observeAllPeers()
    val allVaultFiles: Flow<List<MessageEntity>> = messageDao.observeAllFiles()

    val nodeStatus: StateFlow<NodeStatus> = p2pManager.nodeStatus
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = p2pManager.discoveredPeers
    val connectedPeerIds: StateFlow<Set<String>> = p2pManager.connectedPeerIds
    val typingPeerIds: StateFlow<Set<String>> = p2pManager.typingPeerIds
    val feedback: SharedFlow<String> = p2pManager.feedback
    val playingVoiceMsgId: StateFlow<String?> = p2pManager.voiceNotes.playingMessageId
    val isRecordingVoice: StateFlow<Boolean> = p2pManager.voiceNotes.isRecording

    fun observePeer(peerId: String): Flow<PeerEntity?> = peerDao.observePeer(peerId)
    fun observeMessages(peerId: String): Flow<List<MessageEntity>> = messageDao.observeMessagesForPeer(peerId)

    suspend fun initializeNode(
        displayName: String,
        phoneNumber: String,
        countryDialCode: String,
        bio: String,
        avatarB64: String
    ) {
        preferences.initializeProfile(
            displayName = displayName,
            phoneNumber = phoneNumber,
            countryDialCode = countryDialCode,
            bio = bio,
            avatarB64 = avatarB64
        )
    }

    suspend fun ensureKeysAndStartNode(identity: LocalNodeIdentity) {
        val ensured = if (identity.nodeId.isEmpty() || (identity.ntfyEnabled && identity.ntfyTopic.isBlank())) {
            preferences.ensureKeyPairAndNodeId()
        } else identity
        p2pManager.startNode(ensured)
    }

    suspend fun updateProfile(displayName: String, bio: String, avatarB64: String) =
        preferences.updateProfile(displayName, bio, avatarB64)

    suspend fun updateDisplayName(name: String) = preferences.updateDisplayName(name)
    suspend fun updatePhoneNumber(phone: String, countryDialCode: String) =
        preferences.updatePhoneNumber(phone, countryDialCode)
    suspend fun setAutoDiscovery(enabled: Boolean) = preferences.setAutoDiscovery(enabled)
    suspend fun setWanRendezvous(enabled: Boolean) = preferences.setWanRendezvous(enabled)
    suspend fun setOfflineMesh(enabled: Boolean) = preferences.setOfflineMesh(enabled)
    suspend fun setNotificationsEnabled(enabled: Boolean) = preferences.setNotificationsEnabled(enabled)
    suspend fun setBackgroundServiceEnabled(enabled: Boolean) = preferences.setBackgroundServiceEnabled(enabled)
    suspend fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)
    suspend fun setUpdateSource(source: String) = preferences.setUpdateSource(source)
    suspend fun setCustomRelays(rawUrls: String) = preferences.setCustomRelays(rawUrls)
    suspend fun setNtfyEnabled(enabled: Boolean) = preferences.setNtfyEnabled(enabled)
    suspend fun setNtfyServerUrl(url: String) = preferences.setNtfyServerUrl(url)
    suspend fun resetNtfyTopic() = preferences.resetNtfyTopic()
    suspend fun setSendReadReceipts(enabled: Boolean) = preferences.setSendReadReceipts(enabled)
    suspend fun setSendTypingIndicators(enabled: Boolean) = preferences.setSendTypingIndicators(enabled)
    suspend fun setDefaultDisappearMs(durationMs: Long) = preferences.setDefaultDisappearMs(durationMs)
    suspend fun rotateKeys() = preferences.rotateIdentityKeys()

    fun getActiveRelays(): List<String> = p2pManager.getActiveRelays()
    fun getCacheSizeBytes(): Long = p2pManager.getStorageCacheSizeBytes()
    fun clearMediaCache(): Long = p2pManager.clearMediaCache()

    fun refreshNetwork() = p2pManager.refreshNetworkDiagnostics()
    fun startDiscovery() = p2pManager.startDiscovery()
    fun stopDiscovery() = p2pManager.stopDiscovery()
    fun startOfflineMeshAfterPermissionGrant() = p2pManager.startOfflineMeshAfterPermissionGrant()
    fun onChatOpened(peerId: String) = p2pManager.onChatOpened(peerId)

    fun connectByPhoneNumber(phone: String, onResult: (Result<String>) -> Unit) =
        p2pManager.connectByPhoneNumber(phone, onResult)

    fun reconnectSavedPeerNow(peer: PeerEntity, onResult: (Result<String>) -> Unit) =
        p2pManager.reconnectSavedPeerNow(peer, onResult)

    fun connectDiscoveredPeer(peer: DiscoveredPeer, onResult: (Result<String>) -> Unit) =
        p2pManager.connectDiscoveredPeer(peer, onResult)

    fun connectUsingInvite(
        invite: CryndalInviteToken.ParsedInvite,
        knownPhone: String = "",
        onResult: (Result<String>) -> Unit
    ) = p2pManager.connectUsingInvite(invite, knownPhone = knownPhone, onResult = onResult)

    fun connectToPeer(host: String, port: Int, onResult: (Result<String>) -> Unit) =
        p2pManager.connectToPeer(host, port, isLoopbackTest = false, onResult = onResult)

    fun startLoopbackTest(onResult: (Result<String>) -> Unit) =
        p2pManager.startLoopbackSelfTest(onResult)

    suspend fun markPeerRead(peerId: String) = peerDao.clearUnread(peerId)
    suspend fun setPeerVerified(peerId: String, verified: Boolean) = peerDao.setVerified(peerId, verified)

    suspend fun sendMessage(
        peerId: String,
        text: String,
        replyToId: String? = null,
        replyToPreview: String? = null,
        replyToSender: String? = null
    ): Result<Unit> = p2pManager.sendTextMessage(peerId, text, replyToId, replyToPreview, replyToSender)

    fun sendFile(peerId: String, payload: OutgoingFilePayload) =
        p2pManager.sendFile(peerId, payload)

    fun startVoiceNoteRecording(): Boolean = p2pManager.voiceNotes.startRecording()
    fun stopVoiceNoteRecording(): Pair<File, Long>? = p2pManager.voiceNotes.stopRecording()
    fun cancelVoiceNoteRecording() = p2pManager.voiceNotes.cancelRecording()
    fun toggleVoiceNotePlayback(messageId: String, localPath: String) =
        p2pManager.voiceNotes.togglePlayback(messageId, localPath)

    suspend fun sendVoiceNote(peerId: String, audioFile: File, durationMs: Long): Result<Unit> =
        p2pManager.sendVoiceNote(peerId, audioFile, durationMs)

    fun editMessage(peerId: String, messageId: String, newText: String) =
        p2pManager.sendEditMessage(peerId, messageId, newText)

    fun deleteMessage(peerId: String, messageId: String) =
        p2pManager.sendDeleteMessage(peerId, messageId)

    fun toggleReaction(peerId: String, messageId: String, emoji: String) =
        p2pManager.toggleReaction(peerId, messageId, emoji)

    fun togglePinMessage(peerId: String, messageId: String, pinned: Boolean) =
        p2pManager.togglePinMessage(peerId, messageId, pinned)

    fun setDisappearTimer(peerId: String, durationMs: Long) =
        p2pManager.setDisappearTimer(peerId, durationMs)

    fun sendTyping(peerId: String) = p2pManager.sendTypingIndicator(peerId)

    suspend fun deletePeerHistory(peerId: String) {
        messageDao.deleteMessagesForPeer(peerId)
        peerDao.deletePeer(peerId)
    }

    suspend fun exportEncryptedBackup(
        context: Context,
        targetUri: Uri,
        identity: LocalNodeIdentity,
        password: String
    ): Result<BackupSummary> {
        val manager = CryndalBackupManager(context.applicationContext, preferences, peerDao, messageDao)
        return manager.exportEncryptedBackup(targetUri, identity, password)
    }

    suspend fun importEncryptedBackup(
        context: Context,
        sourceUri: Uri,
        password: String
    ): Result<BackupSummary> {
        val manager = CryndalBackupManager(context.applicationContext, preferences, peerDao, messageDao)
        val result = manager.importEncryptedBackup(sourceUri, password)
        return result.map { (restoredIdentity, summary) ->
            p2pManager.shutdown()
            val fresh = preferences.ensureKeyPairAndNodeId()
            p2pManager.startNode(fresh.copy(
                nodeId = restoredIdentity.nodeId,
                displayName = restoredIdentity.displayName,
                phoneNumber = restoredIdentity.phoneNumber,
                countryDialCode = restoredIdentity.countryDialCode,
                bio = restoredIdentity.bio,
                avatarB64 = restoredIdentity.avatarB64
            ))
            summary
        }
    }

    suspend fun wipeAllLocalData() {
        p2pManager.shutdown()
        p2pManager.clearMediaCache()
        messageDao.deleteAllMessages()
        peerDao.deleteAllPeers()
        preferences.clearAll()
    }
}
