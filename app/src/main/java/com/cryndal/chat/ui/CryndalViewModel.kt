/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cryndal.chat.CryndalApp
import com.cryndal.chat.crypto.PhoneDirectoryCrypto
import java.io.ByteArrayOutputStream
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.p2p.CryndalInviteToken
import com.cryndal.chat.p2p.DiscoveredPeer
import com.cryndal.chat.p2p.DiscoveryTransport
import com.cryndal.chat.p2p.NodeStatus
import com.cryndal.chat.p2p.OutgoingFilePayload
import com.cryndal.chat.update.AppUpdateManager
import com.cryndal.chat.update.AppUpdateState
import com.cryndal.chat.update.InstallLaunchResult
import com.cryndal.chat.update.UpdateReleaseInfo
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

    val nodeStatus: StateFlow<NodeStatus> = repo.nodeStatus
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = repo.discoveredPeers
    val connectedPeerIds: StateFlow<Set<String>> = repo.connectedPeerIds
    val typingPeerIds: StateFlow<Set<String>> = repo.typingPeerIds
    val playingVoiceMsgId: StateFlow<String?> = repo.playingVoiceMsgId
    val isRecordingVoice: StateFlow<Boolean> = repo.isRecordingVoice

    private val updateManager = AppUpdateManager(application, viewModelScope)
    val updateState: StateFlow<AppUpdateState> = updateManager.updateState

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private var didAutoCheckUpdates = false

    init {
        viewModelScope.launch {
            repo.feedback.collect { msg ->
                _events.tryEmit(msg)
            }
        }
        viewModelScope.launch {
            repo.localIdentity.collect { identity ->
                if (identity.isInitialized) {
                    repo.ensureKeysAndStartNode(identity)
                    if (!didAutoCheckUpdates) {
                        didAutoCheckUpdates = true
                        if (identity.updateSource.isNotBlank()) {
                            updateManager.checkForUpdates(identity.updateSource, manual = false)
                        }
                    }
                }
            }
        }
    }

    fun onChatOpened(peerId: String) {
        repo.onChatOpened(peerId)
    }

    fun checkForUpdatesManual() {
        val source = localIdentity.value?.updateSource.orEmpty()
        updateManager.checkForUpdates(source, manual = true)
    }

    fun setUpdateSource(source: String) {
        viewModelScope.launch {
            repo.setUpdateSource(source)
            _events.tryEmit("Update source saved")
        }
    }

    fun downloadUpdate(info: UpdateReleaseInfo) {
        updateManager.startDownload(info)
    }

    fun installUpdate(apkFile: File) {
        when (updateManager.launchInstaller(apkFile)) {
            InstallLaunchResult.LAUNCHED -> Unit
            InstallLaunchResult.NEEDS_PERMISSION ->
                _events.tryEmit("Allow 'Install unknown apps' for Cryndal Chat, then tap Install Now.")
            InstallLaunchResult.FAILED ->
                _events.tryEmit("Could not open APK installer. Please retry download.")
        }
    }

    fun refreshUpdateInstallPermission() {
        updateManager.refreshInstallPermissionState()
    }

    fun dismissUpdateDialog() {
        updateManager.cancelDownloadOrDismiss()
    }

    fun observePeer(peerId: String) = repo.observePeer(peerId)
    fun observeMessages(peerId: String) = repo.observeMessages(peerId)

    fun postFeedback(message: String) {
        _events.tryEmit(message)
    }

    fun initializeNode(
        displayName: String,
        phoneNumber: String,
        countryDialCode: String,
        bio: String,
        avatarB64: String
    ) {
        val trimmedName = displayName.trim()
        if (trimmedName.isEmpty()) {
            _events.tryEmit("Please enter your name.")
            return
        }
        val cleanPhone = if (phoneNumber.isNotBlank()) {
            if (!PhoneDirectoryCrypto.isValidPhoneNumber(phoneNumber, countryDialCode)) {
                _events.tryEmit("Please enter a valid phone number or leave it blank.")
                return
            }
            PhoneDirectoryCrypto.normalizePhoneNumber(phoneNumber, countryDialCode)
        } else ""

        viewModelScope.launch {
            repo.initializeNode(trimmedName, cleanPhone, countryDialCode, bio.trim(), avatarB64)
        }
    }

    fun updateProfile(displayName: String, bio: String, avatarB64: String) {
        val trimmed = displayName.trim()
        if (trimmed.isEmpty()) {
            _events.tryEmit("Name cannot be empty")
            return
        }
        viewModelScope.launch {
            repo.updateProfile(trimmed, bio.trim(), avatarB64)
            _events.tryEmit("Profile saved")
        }
    }

    fun updateDisplayName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            repo.updateDisplayName(trimmed)
            _events.tryEmit("Name updated")
        }
    }

    fun updatePhoneNumber(phone: String, countryDialCode: String) {
        if (phone.isNotBlank() && !PhoneDirectoryCrypto.isValidPhoneNumber(phone, countryDialCode)) {
            _events.tryEmit("Please enter a valid phone number")
            return
        }
        val normalized = if (phone.isNotBlank()) {
            PhoneDirectoryCrypto.normalizePhoneNumber(phone, countryDialCode)
        } else ""
        viewModelScope.launch {
            repo.updatePhoneNumber(normalized, countryDialCode)
            _events.tryEmit(
                if (normalized.isNotEmpty()) "Phone number $normalized saved"
                else "Phone number removed"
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
                if (enabled) "Internet friend lookup enabled"
                else "Offline nearby-only mode enabled"
            )
        }
    }

    fun setOfflineMesh(enabled: Boolean) {
        viewModelScope.launch {
            repo.setOfflineMesh(enabled)
            _events.tryEmit(
                if (enabled) "Nearby Bluetooth & Wi-Fi Direct enabled"
                else "Nearby Bluetooth & Wi-Fi Direct paused"
            )
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.setNotificationsEnabled(enabled)
            _events.tryEmit(if (enabled) "Message notifications on" else "Message notifications muted")
        }
    }

    fun setBackgroundServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.setBackgroundServiceEnabled(enabled)
            _events.tryEmit(
                if (enabled) "Background service kept active for instant delivery"
                else "Background service paused"
            )
        }
    }

    fun onMeshPermissionsGranted() {
        repo.startOfflineMeshAfterPermissionGrant()
        _events.tryEmit("Nearby Bluetooth & Wi-Fi Direct active")
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repo.setThemeMode(mode) }
    }

    fun setCustomRelays(rawUrls: String) {
        viewModelScope.launch {
            repo.setCustomRelays(rawUrls)
            _events.tryEmit("Nostr relay list updated")
        }
    }

    fun setNtfyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.setNtfyEnabled(enabled)
            _events.tryEmit(
                if (enabled) "ntfy.sh zero-metadata wake-up enabled"
                else "ntfy.sh wake-up disabled"
            )
        }
    }

    fun setNtfyServerUrl(url: String) {
        viewModelScope.launch {
            repo.setNtfyServerUrl(url)
            _events.tryEmit("Push server URL saved")
        }
    }

    fun resetNtfyTopic() {
        viewModelScope.launch {
            repo.resetNtfyTopic()
            _events.tryEmit("New private wake-up topic generated")
        }
    }

    fun setSendReadReceipts(enabled: Boolean) {
        viewModelScope.launch { repo.setSendReadReceipts(enabled) }
    }

    fun setSendTypingIndicators(enabled: Boolean) {
        viewModelScope.launch { repo.setSendTypingIndicators(enabled) }
    }

    fun setDefaultDisappearMs(durationMs: Long) {
        viewModelScope.launch {
            repo.setDefaultDisappearMs(durationMs)
            _events.tryEmit("Default disappearing timer updated")
        }
    }

    fun getActiveRelays(): List<String> = repo.getActiveRelays()
    fun getCacheSizeBytes(): Long = repo.getCacheSizeBytes()
    fun clearMediaCache() {
        val bytes = repo.clearMediaCache()
        val kb = bytes / 1024L
        _events.tryEmit("Cleared ${kb} KB of cached media & voice notes")
    }

    fun rotateKeys() {
        viewModelScope.launch {
            repo.rotateKeys()
            _events.tryEmit("Encryption keys refreshed")
        }
    }

    fun refreshDiscovery() {
        repo.refreshNetwork()
        repo.stopDiscovery()
        repo.startDiscovery()
        _events.tryEmit("Searching for nearby friends...")
    }

    fun connectUsingInput(
        rawInput: String,
        countryDialCode: String = "+880",
        onConnected: (String) -> Unit = {}
    ) {
        val trimmed = rawInput.trim()
        val looksLikePhone = !trimmed.startsWith("cryndal://") &&
            !trimmed.contains(":") &&
            !trimmed.contains(".") &&
            PhoneDirectoryCrypto.isValidPhoneNumber(trimmed, countryDialCode)

        if (looksLikePhone) {
            val normalizedPhone = PhoneDirectoryCrypto.normalizePhoneNumber(trimmed, countryDialCode)
            _isConnecting.value = true
            repo.connectByPhoneNumber(normalizedPhone) { result ->
                viewModelScope.launch {
                    _isConnecting.value = false
                    result.onSuccess { peerId ->
                        _events.tryEmit("Friend added! Starting chat")
                        onConnected(peerId)
                    }.onFailure { err ->
                        _events.tryEmit(err.localizedMessage ?: "No friend found for $normalizedPhone")
                    }
                }
            }
            return
        }

        val parsed = CryndalInviteToken.parse(trimmed)
        if (parsed == null) {
            _events.tryEmit("Enter a valid phone number, invite code, or IP:Port")
            return
        }
        _isConnecting.value = true
        repo.connectUsingInvite(parsed) { result ->
            viewModelScope.launch {
                _isConnecting.value = false
                result.onSuccess { peerId ->
                    _events.tryEmit("Connected! Starting chat")
                    onConnected(peerId)
                }.onFailure { err ->
                    _events.tryEmit("Could not reach friend: ${err.localizedMessage ?: "Try again"}")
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
        if (_isConnecting.value) return
        _isConnecting.value = true
        repo.reconnectSavedPeerNow(peer) { result ->
            viewModelScope.launch {
                _isConnecting.value = false
                result.onSuccess { statusMsg ->
                    _events.tryEmit(statusMsg)
                    onConnected(peer.peerId)
                }.onFailure { err ->
                    _events.tryEmit(err.localizedMessage ?: "Friend unreachable right now")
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
        if (status.tcpPort <= 0 && status.publicIp.isEmpty() && id.relayPubHex.isEmpty()) return null
        return CryndalInviteToken.encode(
            nodeId = id.nodeId,
            displayName = id.displayName,
            localHost = localHost,
            localTcpPort = status.tcpPort,
            publicIp = status.publicIp,
            publicUdpPort = status.publicUdpPort,
            identityPubKeyB64 = id.publicKeyB64,
            relayPubHex = id.relayPubHex,
            bio = id.bio,
            ntfyTopic = if (id.ntfyEnabled) id.ntfyTopic else ""
        )
    }

    fun compressAvatarFromUri(context: Context, uri: Uri): String {
        return runCatching {
            val rawBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return ""
            val maxDim = 108
            val scale = minOf(
                maxDim.toFloat() / rawBitmap.width.coerceAtLeast(1),
                maxDim.toFloat() / rawBitmap.height.coerceAtLeast(1),
                1f
            )
            val targetW = (rawBitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (rawBitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (targetW != rawBitmap.width || targetH != rawBitmap.height) {
                Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
            } else rawBitmap
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 65, bos)
            if (scaled !== rawBitmap) scaled.recycle()
            rawBitmap.recycle()
            Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")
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

    fun sendMessage(
        peerId: String,
        text: String,
        replyToId: String? = null,
        replyToPreview: String? = null,
        replyToSender: String? = null
    ) {
        viewModelScope.launch {
            val res = repo.sendMessage(peerId, text, replyToId, replyToPreview, replyToSender)
            res.onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Peer is offline")
            }
        }
    }

    fun sendPickedFile(context: Context, peerId: String, uri: Uri) {
        if (!connectedPeerIds.value.contains(peerId)) {
            _events.tryEmit("Direct connection needed for photos/files. Tap Sync or connect on same Wi-Fi/Bluetooth.")
            return
        }
        val payload = resolveFilePayload(context, uri)
        if (payload == null) {
            _events.tryEmit("Could not read selected file")
            return
        }
        repo.sendFile(peerId, payload)
        _events.tryEmit("Encrypting & sending ${payload.displayName}...")
    }

    fun exportEncryptedBackup(context: Context, targetUri: Uri, password: String) {
        val identity = localIdentity.value
        if (identity == null || !identity.isInitialized) {
            _events.tryEmit("Profile not ready yet")
            return
        }
        if (_isBackupBusy.value) return
        _isBackupBusy.value = true
        viewModelScope.launch {
            repo.exportEncryptedBackup(context, targetUri, identity, password)
                .onSuccess { summary ->
                    val kb = (summary.sizeBytes / 1024L).coerceAtLeast(1L)
                    _events.tryEmit("Encrypted backup saved (${summary.peerCount} friends, ${summary.messageCount} msgs, ${summary.mediaCount} media, ${kb} KB)")
                }
                .onFailure { err ->
                    _events.tryEmit(err.localizedMessage ?: "Backup failed")
                }
            _isBackupBusy.value = false
        }
    }

    fun importEncryptedBackup(context: Context, sourceUri: Uri, password: String) {
        if (_isBackupBusy.value) return
        _isBackupBusy.value = true
        viewModelScope.launch {
            repo.importEncryptedBackup(context, sourceUri, password)
                .onSuccess { summary ->
                    _events.tryEmit("Restored ${summary.peerCount} friends, ${summary.messageCount} messages & ${summary.mediaCount} media files")
                }
                .onFailure { err ->
                    _events.tryEmit(err.localizedMessage ?: "Restore failed — check password")
                }
            _isBackupBusy.value = false
        }
    }

    fun startVoiceNoteRecording() {
        if (!repo.startVoiceNoteRecording()) {
            _events.tryEmit("Could not access microphone for voice note")
        }
    }

    fun stopAndSendVoiceNote(peerId: String) {
        val result = repo.stopVoiceNoteRecording()
        if (result == null) {
            _events.tryEmit("Voice note too short — cancelled")
            return
        }
        val (file, durationMs) = result
        viewModelScope.launch {
            repo.sendVoiceNote(peerId, file, durationMs).onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Could not send voice note")
            }
        }
    }

    fun cancelVoiceNoteRecording() = repo.cancelVoiceNoteRecording()

    fun toggleVoiceNotePlayback(messageId: String, localPath: String) =
        repo.toggleVoiceNotePlayback(messageId, localPath)

    fun editMessage(peerId: String, messageId: String, newText: String) =
        repo.editMessage(peerId, messageId, newText)

    fun deleteMessage(peerId: String, messageId: String) =
        repo.deleteMessage(peerId, messageId)

    fun toggleReaction(peerId: String, messageId: String, emoji: String) =
        repo.toggleReaction(peerId, messageId, emoji)

    fun togglePinMessage(peerId: String, messageId: String, pinned: Boolean) =
        repo.togglePinMessage(peerId, messageId, pinned)

    fun setDisappearTimer(peerId: String, durationMs: Long) {
        repo.setDisappearTimer(peerId, durationMs)
        _events.tryEmit("Disappearing message timer updated")
    }

    fun sendTyping(peerId: String) = repo.sendTyping(peerId)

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
