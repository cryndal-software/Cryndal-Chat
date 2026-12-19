package com.cryndal.chat.data.repository

import com.cryndal.chat.data.local.CallLogDao
import com.cryndal.chat.data.local.CallLogEntity
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageDao
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.NodePreferences
import com.cryndal.chat.data.local.PeerDao
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.p2p.CallState
import com.cryndal.chat.p2p.CryndalInviteToken
import com.cryndal.chat.p2p.DiscoveredPeer
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.p2p.OutgoingFilePayload
import com.cryndal.chat.p2p.P2pNodeManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class CryndalRepository(
    private val peerDao: PeerDao,
    private val messageDao: MessageDao,
    private val callLogDao: CallLogDao,
    private val preferences: NodePreferences,
    private val p2pManager: P2pNodeManager
) {
    val localIdentity: Flow<LocalNodeIdentity> = preferences.nodeIdentityFlow
    val allPeers: Flow<List<PeerEntity>> = peerDao.observeAllPeers()
    val allVaultFiles: Flow<List<MessageEntity>> = messageDao.observeAllFiles()
    val callLogs: Flow<List<CallLogEntity>> = callLogDao.observeCallLogs()

    val nodeStatus: StateFlow<NodeStatus> = p2pManager.nodeStatus
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = p2pManager.discoveredPeers
    val connectedPeerIds: StateFlow<Set<String>> = p2pManager.connectedPeerIds
    val callState: StateFlow<CallState> = p2pManager.callState
    val callFeedback: SharedFlow<String> = p2pManager.callFeedback
    val localAudioLevel: StateFlow<Float> = p2pManager.voiceEngine.localLevel
    val remoteAudioLevel: StateFlow<Float> = p2pManager.voiceEngine.remoteLevel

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
        val ensured = if (identity.nodeId.isEmpty()) preferences.ensureKeyPairAndNodeId() else identity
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
    suspend fun rotateKeys() = preferences.rotateIdentityKeys()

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

    suspend fun sendMessage(peerId: String, text: String): Result<Unit> =
        p2pManager.sendTextMessage(peerId, text)

    fun sendFile(peerId: String, payload: OutgoingFilePayload) =
        p2pManager.sendFile(peerId, payload)

    fun startVoiceCall(peerId: String): Result<Unit> = p2pManager.startVoiceCall(peerId)
    fun acceptCall() = p2pManager.acceptIncomingCall()
    fun declineCall() = p2pManager.declineIncomingCall()
    fun endCall() = p2pManager.endActiveCall()
    fun toggleMute() = p2pManager.toggleMute()
    fun toggleSpeaker() = p2pManager.toggleSpeaker()

    suspend fun deletePeerHistory(peerId: String) {
        messageDao.deleteMessagesForPeer(peerId)
        peerDao.deletePeer(peerId)
    }

    suspend fun wipeAllLocalData() {
        p2pManager.shutdown()
        p2pManager.vaultDir.listFiles()?.forEach { it.delete() }
        messageDao.deleteAllMessages()
        peerDao.deleteAllPeers()
        callLogDao.deleteAllCallLogs()
        preferences.clearAll()
    }
}
