package com.cryndal.chat.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cryndal.chat.CryndalApp
import com.cryndal.chat.crypto.PhoneDirectoryCrypto
import com.cryndal.chat.data.local.CallLogEntity
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.p2p.CallState
import com.cryndal.chat.p2p.CryndalInviteToken
import com.cryndal.chat.p2p.DiscoveredPeer
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.p2p.OutgoingFilePayload
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class CryndalViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = (application as CryndalApp).repository

    val localIdentity: StateFlow<LocalNodeIdentity?> = repo.localIdentity
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val peers: StateFlow<List<PeerEntity>> = repo.allPeers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultFiles: StateFlow<List<MessageEntity>> = repo.allVaultFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val callLogs: StateFlow<List<CallLogEntity>> = repo.callLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val nodeStatus: StateFlow<NodeStatus> = repo.nodeStatus
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = repo.discoveredPeers
    val connectedPeerIds: StateFlow<Set<String>> = repo.connectedPeerIds
    val callState: StateFlow<CallState> = repo.callState
    val localAudioLevel: StateFlow<Float> = repo.localAudioLevel
    val remoteAudioLevel: StateFlow<Float> = repo.remoteAudioLevel

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            repo.localIdentity.collect { identity ->
                if (identity.isInitialized) {
                    repo.ensureKeysAndStartNode(identity)
                }
            }
        }
    }

    fun observePeer(peerId: String) = repo.observePeer(peerId)
    fun observeMessages(peerId: String) = repo.observeMessages(peerId)

    fun postFeedback(message: String) {
        _events.tryEmit(message)
    }

    fun initializeNode(displayName: String, phoneNumber: String) {
        val trimmedName = displayName.trim()
        if (trimmedName.isEmpty()) {
            _events.tryEmit("Enter a display alias to initialize your node.")
            return
        }
        val cleanPhone = if (phoneNumber.isNotBlank()) {
            if (!PhoneDirectoryCrypto.isValidPhoneNumber(phoneNumber)) {
                _events.tryEmit("Enter a valid phone number (with country code, e.g. +88017...) or leave blank.")
                return
            }
            PhoneDirectoryCrypto.normalizePhoneNumber(phoneNumber)
        } else ""

        viewModelScope.launch {
            repo.initializeNode(trimmedName, cleanPhone)
        }
    }

    fun updateDisplayName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            repo.updateDisplayName(trimmed)
            _events.tryEmit("Node alias updated")
        }
    }

    fun updatePhoneNumber(phone: String) {
        if (phone.isNotBlank() && !PhoneDirectoryCrypto.isValidPhoneNumber(phone)) {
            _events.tryEmit("Invalid phone number format")
            return
        }
        val normalized = if (phone.isNotBlank()) PhoneDirectoryCrypto.normalizePhoneNumber(phone) else ""
        viewModelScope.launch {
            repo.updatePhoneNumber(normalized)
            _events.tryEmit(
                if (normalized.isNotEmpty()) "Phone handle $normalized linked to encrypted directory"
                else "Phone handle removed"
            )
        }
    }

    fun setAutoDiscovery(enabled: Boolean) {
        viewModelScope.launch { repo.setAutoDiscovery(enabled) }
    }

    fun setWanRendezvous(enabled: Boolean) {
        viewModelScope.launch {
            repo.setWanRendezvous(enabled)
            _events.tryEmit(
                if (enabled) "Cross-city STUN & Decentralized Relay enabled"
                else "Switched to Offline / LAN-only mode"
            )
        }
    }

    fun setOfflineMesh(enabled: Boolean) {
        viewModelScope.launch {
            repo.setOfflineMesh(enabled)
            _events.tryEmit(
                if (enabled) "Bluetooth & Wi-Fi Direct offline mesh enabled"
                else "Offline Bluetooth/Wi-Fi Direct mesh paused"
            )
        }
    }

    fun onMeshPermissionsGranted() {
        repo.startOfflineMeshAfterPermissionGrant()
        _events.tryEmit("Bluetooth & Wi-Fi Direct offline mesh active")
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repo.setThemeMode(mode) }
    }

    fun rotateKeys() {
        viewModelScope.launch {
            repo.rotateKeys()
            _events.tryEmit("ECDH P-256 identity keys rotated")
        }
    }

    fun refreshDiscovery() {
        repo.refreshNetwork()
        repo.stopDiscovery()
        repo.startDiscovery()
        _events.tryEmit("Scanning Bluetooth, Wi-Fi Direct, mDNS & STUN WAN...")
    }

    fun connectUsingInput(rawInput: String, onConnected: (String) -> Unit = {}) {
        val trimmed = rawInput.trim()
        // If user entered a phone number, look up via zero-knowledge phone directory!
        val looksLikePhone = !trimmed.startsWith("cryndal://") &&
            !trimmed.contains(":") &&
            !trimmed.contains(".") &&
            PhoneDirectoryCrypto.isValidPhoneNumber(trimmed)

        if (looksLikePhone) {
            _isConnecting.value = true
            repo.connectByPhoneNumber(trimmed) { result ->
                viewModelScope.launch {
                    _isConnecting.value = false
                    result.onSuccess { peerId ->
                        _events.tryEmit("Connected via phone directory (E2EE)")
                        onConnected(peerId)
                    }.onFailure { err ->
                        _events.tryEmit(err.localizedMessage ?: "Phone number not found")
                    }
                }
            }
            return
        }

        val parsed = CryndalInviteToken.parse(trimmed)
        if (parsed == null) {
            _events.tryEmit("Enter a phone number (+880...), cryndal://v2/... token, or IP:Port")
            return
        }
        _isConnecting.value = true
        repo.connectUsingInvite(parsed) { result ->
            viewModelScope.launch {
                _isConnecting.value = false
                result.onSuccess { peerId ->
                    _events.tryEmit("E2EE tunnel established")
                    onConnected(peerId)
                }.onFailure { err ->
                    _events.tryEmit("Connection failed: ${err.localizedMessage ?: "Unreachable"}")
                }
            }
        }
    }

    fun connectDiscoveredPeer(peer: DiscoveredPeer, onConnected: (String) -> Unit = {}) {
        _isConnecting.value = true
        repo.connectDiscoveredPeer(peer) { result ->
            viewModelScope.launch {
                _isConnecting.value = false
                result.onSuccess { peerId ->
                    _events.tryEmit("Paired via ${peer.transport.name.replace('_', ' ')}")
                    onConnected(peerId)
                }.onFailure { err ->
                    _events.tryEmit(err.localizedMessage ?: "Connection failed")
                }
            }
        }
    }

    fun reconnectSavedPeer(peer: PeerEntity, onConnected: (String) -> Unit = {}) {
        if (peer.bluetoothAddress.isNotEmpty() && peer.lastIp.isEmpty() && peer.publicIp.isEmpty()) {
            _isConnecting.value = true
            repo.connectDiscoveredPeer(
                DiscoveredPeer(
                    serviceName = peer.peerId,
                    peerId = peer.peerId,
                    displayName = peer.displayName,
                    host = peer.bluetoothAddress,
                    port = 0,
                    transport = com.cryndal.chat.p2p.DiscoveryTransport.BLUETOOTH_MESH,
                    bluetoothAddress = peer.bluetoothAddress
                )
            ) { result ->
                viewModelScope.launch {
                    _isConnecting.value = false
                    result.onSuccess { onConnected(it) }
                        .onFailure { _events.tryEmit(it.localizedMessage ?: "Bluetooth peer unreachable") }
                }
            }
            return
        }

        val invite = CryndalInviteToken.ParsedInvite(
            nodeId = peer.peerId,
            displayName = peer.displayName,
            host = peer.lastIp,
            port = peer.lastPort,
            publicIp = peer.publicIp.takeIf { it.isNotEmpty() },
            publicUdpPort = peer.publicUdpPort,
            identityPubKeyB64 = peer.identityPublicKey.takeIf { it.isNotEmpty() },
            relayPubHex = peer.relayPubHex.takeIf { it.isNotEmpty() }
        )
        _isConnecting.value = true
        repo.connectUsingInvite(invite) { result ->
            viewModelScope.launch {
                _isConnecting.value = false
                result.onSuccess { id ->
                    _events.tryEmit("E2EE tunnel connected")
                    onConnected(id)
                }.onFailure { err ->
                    _events.tryEmit(err.localizedMessage ?: "Peer unreachable")
                }
            }
        }
    }

    fun runLoopbackTest(onConnected: (String) -> Unit = {}) {
        _isConnecting.value = true
        repo.startLoopbackTest { result ->
            viewModelScope.launch {
                _isConnecting.value = false
                result.onSuccess { peerId ->
                    _events.tryEmit("Loopback E2EE socket connected")
                    onConnected(peerId)
                }.onFailure { err ->
                    _events.tryEmit("Loopback test failed: ${err.localizedMessage}")
                }
            }
        }
    }

    fun buildShareableNodeToken(): String? {
        val id = localIdentity.value ?: return null
        val status = nodeStatus.value
        val localHost = status.localAddresses.firstOrNull() ?: ""
        if (status.tcpPort <= 0 && status.publicIp.isEmpty()) return null
        return CryndalInviteToken.encode(
            nodeId = id.nodeId,
            displayName = id.displayName,
            localHost = localHost,
            localTcpPort = status.tcpPort,
            publicIp = status.publicIp,
            publicUdpPort = status.publicUdpPort,
            identityPubKeyB64 = id.publicKeyB64,
            relayPubHex = id.relayPubHex
        )
    }

    fun markPeerRead(peerId: String) {
        viewModelScope.launch { repo.markPeerRead(peerId) }
    }

    fun setPeerVerified(peerId: String, verified: Boolean) {
        viewModelScope.launch {
            repo.setPeerVerified(peerId, verified)
            _events.tryEmit(if (verified) "Peer safety number marked verified" else "Verification cleared")
        }
    }

    fun sendMessage(peerId: String, text: String) {
        viewModelScope.launch {
            val res = repo.sendMessage(peerId, text)
            res.onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Peer is offline")
            }
        }
    }

    fun sendPickedFile(context: Context, peerId: String, uri: Uri) {
        val payload = resolveFilePayload(context, uri)
        if (payload == null) {
            _events.tryEmit("Could not read selected file")
            return
        }
        repo.sendFile(peerId, payload)
        _events.tryEmit("Encrypting & streaming ${payload.displayName}...")
    }

    fun startVoiceCall(peerId: String) {
        val res = repo.startVoiceCall(peerId)
        res.onFailure { err ->
            _events.tryEmit(err.localizedMessage ?: "Unable to start encrypted call")
        }
    }

    fun acceptCall() = repo.acceptCall()
    fun declineCall() = repo.declineCall()
    fun endCall() = repo.endCall()
    fun toggleMute() = repo.toggleMute()
    fun toggleSpeaker() = repo.toggleSpeaker()

    fun deletePeerHistory(peerId: String) {
        viewModelScope.launch {
            repo.deletePeerHistory(peerId)
            _events.tryEmit("Conversation purged from local vault")
        }
    }

    fun wipeAllData() {
        viewModelScope.launch {
            repo.wipeAllLocalData()
            _events.tryEmit("All local keys, chats, and vault files wiped")
        }
    }

    fun openVaultFile(context: Context, localPath: String, mimeType: String?) {
        val file = File(localPath)
        if (!file.exists()) {
            _events.tryEmit("File not found in local vault")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Open decrypted file"))
        }.onFailure {
            _events.tryEmit("No app found to open this file type")
        }
    }

    private fun resolveFilePayload(context: Context, uri: Uri): OutgoingFilePayload? {
        val cr = context.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        var name = "cryndal_attachment"
        var size = 0L
        cr.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        return OutgoingFilePayload(
            uri = uri,
            displayName = name,
            mimeType = mime,
            sizeBytes = size
        )
    }
}
