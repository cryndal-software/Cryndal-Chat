/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.data.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.cryndal.chat.BuildConfig
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageDao
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.NodePreferences
import com.cryndal.chat.data.local.PeerDao
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupSummary(
    val peerCount: Int,
    val messageCount: Int,
    val mediaCount: Int,
    val sizeBytes: Long
)

object CryndalBackupCrypto {
    private const val FORMAT_MAGIC = "CRYNDAL_BAK_V1"
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 100_000
    private val AAD = FORMAT_MAGIC.toByteArray(Charsets.UTF_8)

    private fun deriveKey(password: CharArray, salt: ByteArray, kdfName: String): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        val algo = if (kdfName == "PBKDF2-SHA256" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            "PBKDF2WithHmacSHA256"
        } else {
            "PBKDF2WithHmacSHA1"
        }
        val keyBytes = SecretKeyFactory.getInstance(algo).generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encryptPayload(plainJson: String, password: String): ByteArray {
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val kdfName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            "PBKDF2-SHA256"
        } else {
            "PBKDF2-SHA1"
        }
        val key = deriveKey(password.toCharArray(), salt, kdfName)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val ciphertext = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))

        val envelope = JSONObject().apply {
            put("magic", FORMAT_MAGIC)
            put("v", 1)
            put("kdf", kdfName)
            put("iter", ITERATIONS)
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }
        return envelope.toString().toByteArray(Charsets.UTF_8)
    }

    fun decryptPayload(rawBytes: ByteArray, password: String): String {
        val text = rawBytes.toString(Charsets.UTF_8)
        val envelope = JSONObject(text)
        require(envelope.optString("magic") == FORMAT_MAGIC) {
            "Invalid backup file format"
        }
        val kdfName = envelope.optString("kdf", "PBKDF2-SHA256")
        val salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
        val ciphertext = Base64.decode(envelope.getString("data"), Base64.NO_WRAP)

        val key = deriveKey(password.toCharArray(), salt, kdfName)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val plainBytes = cipher.doFinal(ciphertext)
        return plainBytes.toString(Charsets.UTF_8)
    }
}

class CryndalBackupManager(
    private val context: Context,
    private val preferences: NodePreferences,
    private val peerDao: PeerDao,
    private val messageDao: MessageDao
) {
    companion object {
        private const val MAX_SINGLE_MEDIA_BYTES = 1_500_000L
        private const val MAX_TOTAL_MEDIA_BYTES = 24_000_000L
    }

    suspend fun exportEncryptedBackup(
        targetUri: Uri,
        identity: LocalNodeIdentity,
        password: String
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            require(password.length >= 4) { "Use a backup password of at least 4 characters" }

            val peers = peerDao.getAllPeersSnapshot()
            val messages = messageDao.getAllMessagesSnapshot()
            var embeddedTotalBytes = 0L
            var mediaCount = 0

            val profileJson = JSONObject().apply {
                put("nodeId", identity.nodeId)
                put("displayName", identity.displayName)
                put("phoneNumber", identity.phoneNumber)
                put("countryDialCode", identity.countryDialCode)
                put("bio", identity.bio)
                put("avatarB64", identity.avatarB64)
                put("publicKeyB64", identity.publicKeyB64)
                put("privateKeyB64", identity.privateKeyB64)
                put("autoDiscovery", identity.autoDiscovery)
                put("wanRendezvousEnabled", identity.wanRendezvousEnabled)
                put("offlineMeshEnabled", identity.offlineMeshEnabled)
                put("notificationsEnabled", identity.notificationsEnabled)
                put("backgroundServiceEnabled", identity.backgroundServiceEnabled)
                put("themeMode", identity.themeMode.name)
                put("updateSource", identity.updateSource)
                put("customRelays", identity.customRelays)
                put("ntfyEnabled", identity.ntfyEnabled)
                put("ntfyServerUrl", identity.ntfyServerUrl)
                put("ntfyTopic", identity.ntfyTopic)
                put("sendReadReceipts", identity.sendReadReceipts)
                put("sendTypingIndicators", identity.sendTypingIndicators)
                put("defaultDisappearMs", identity.defaultDisappearMs)
            }

            val peersArray = JSONArray()
            peers.forEach { p ->
                peersArray.put(
                    JSONObject().apply {
                        put("peerId", p.peerId)
                        put("displayName", p.displayName)
                        put("phoneNumber", p.phoneNumber)
                        put("bio", p.bio)
                        put("avatarB64", p.avatarB64)
                        put("identityPublicKey", p.identityPublicKey)
                        put("fingerprint", p.fingerprint)
                        put("lastIp", p.lastIp)
                        put("lastPort", p.lastPort)
                        put("publicIp", p.publicIp)
                        put("publicUdpPort", p.publicUdpPort)
                        put("relayPubHex", p.relayPubHex)
                        put("ntfyTopic", p.ntfyTopic)
                        put("bluetoothAddress", p.bluetoothAddress)
                        put("transportMode", p.transportMode)
                        put("isVerified", p.isVerified)
                        put("isLoopback", p.isLoopback)
                        put("unreadCount", p.unreadCount)
                        put("disappearAfterMs", p.disappearAfterMs)
                        put("lastMessagePreview", p.lastMessagePreview)
                        put("lastMessageTime", p.lastMessageTime)
                        put("lastSeenAt", p.lastSeenAt)
                    }
                )
            }

            val messagesArray = JSONArray()
            messages.forEach { m ->
                val obj = JSONObject().apply {
                    put("id", m.id)
                    put("peerId", m.peerId)
                    put("senderId", m.senderId)
                    put("isOutgoing", m.isOutgoing)
                    put("type", m.type)
                    put("textContent", m.textContent)
                    if (m.fileId != null) put("fileId", m.fileId)
                    if (m.fileName != null) put("fileName", m.fileName)
                    put("fileSize", m.fileSize)
                    if (m.fileMimeType != null) put("fileMimeType", m.fileMimeType)
                    if (m.fileSha256 != null) put("fileSha256", m.fileSha256)
                    put("fileProgress", m.fileProgress.toDouble())
                    put("transferStatus", m.transferStatus)
                    put("deliveryStatus", m.deliveryStatus)
                    put("isEncryptedVerified", m.isEncryptedVerified)
                    if (m.replyToId != null) put("replyToId", m.replyToId)
                    if (m.replyToPreview != null) put("replyToPreview", m.replyToPreview)
                    if (m.replyToSender != null) put("replyToSender", m.replyToSender)
                    put("reactionsJson", m.reactionsJson)
                    put("isEdited", m.isEdited)
                    put("isDeleted", m.isDeleted)
                    put("isPinned", m.isPinned)
                    put("expiresAt", m.expiresAt)
                    put("voiceDurationMs", m.voiceDurationMs)
                    put("timestamp", m.timestamp)
                }

                val localPath = m.fileLocalPath
                if (!localPath.isNullOrBlank() && !m.isDeleted) {
                    val file = File(localPath)
                    if (file.exists() && file.isFile) {
                        val len = file.length()
                        if (len in 1..MAX_SINGLE_MEDIA_BYTES && (embeddedTotalBytes + len) <= MAX_TOTAL_MEDIA_BYTES) {
                            val bytes = file.readBytes()
                            obj.put("mediaFileName", file.name)
                            obj.put("mediaB64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                            embeddedTotalBytes += len
                            mediaCount++
                        }
                    }
                }
                messagesArray.put(obj)
            }

            val rootJson = JSONObject().apply {
                put("createdAt", System.currentTimeMillis())
                put("appVersion", BuildConfig.VERSION_NAME)
                put("profile", profileJson)
                put("peers", peersArray)
                put("messages", messagesArray)
            }

            val encryptedBytes = CryndalBackupCrypto.encryptPayload(rootJson.toString(), password)
            val stream = context.contentResolver.openOutputStream(targetUri)
                ?: throw IllegalStateException("Could not open backup destination")
            stream.use { it.write(encryptedBytes) }

            BackupSummary(
                peerCount = peers.size,
                messageCount = messages.size,
                mediaCount = mediaCount,
                sizeBytes = encryptedBytes.size.toLong()
            )
        }
    }

    suspend fun importEncryptedBackup(
        sourceUri: Uri,
        password: String
    ): Result<Pair<LocalNodeIdentity, BackupSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            require(password.isNotEmpty()) { "Enter your backup password" }
            val rawBytes = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read selected backup file")

            val plainJson = try {
                CryndalBackupCrypto.decryptPayload(rawBytes, password)
            } catch (e: Exception) {
                throw IllegalArgumentException("Wrong password or corrupted backup file", e)
            }

            val root = JSONObject(plainJson)
            val pObj = root.getJSONObject("profile")
            val restoredIdentity = LocalNodeIdentity(
                nodeId = pObj.getString("nodeId"),
                displayName = pObj.optString("displayName", "Cryndal User"),
                phoneNumber = pObj.optString("phoneNumber", ""),
                countryDialCode = pObj.optString("countryDialCode", "+880"),
                bio = pObj.optString("bio", ""),
                avatarB64 = pObj.optString("avatarB64", ""),
                publicKeyB64 = pObj.getString("publicKeyB64"),
                privateKeyB64 = pObj.getString("privateKeyB64"),
                fingerprint = "",
                relayPubHex = "",
                isInitialized = true,
                autoDiscovery = pObj.optBoolean("autoDiscovery", true),
                wanRendezvousEnabled = pObj.optBoolean("wanRendezvousEnabled", true),
                offlineMeshEnabled = pObj.optBoolean("offlineMeshEnabled", true),
                notificationsEnabled = pObj.optBoolean("notificationsEnabled", true),
                backgroundServiceEnabled = pObj.optBoolean("backgroundServiceEnabled", true),
                themeMode = runCatching {
                    ThemeMode.valueOf(pObj.optString("themeMode", ThemeMode.SYSTEM.name))
                }.getOrDefault(ThemeMode.SYSTEM),
                updateSource = pObj.optString("updateSource", LocalNodeIdentity.DEFAULT_UPDATE_REPO),
                customRelays = pObj.optString("customRelays", ""),
                ntfyEnabled = pObj.optBoolean("ntfyEnabled", true),
                ntfyServerUrl = pObj.optString("ntfyServerUrl", "https://ntfy.sh"),
                ntfyTopic = pObj.optString("ntfyTopic", ""),
                sendReadReceipts = pObj.optBoolean("sendReadReceipts", true),
                sendTypingIndicators = pObj.optBoolean("sendTypingIndicators", true),
                defaultDisappearMs = pObj.optLong("defaultDisappearMs", 0L)
            )

            val peersArray = root.optJSONArray("peers") ?: JSONArray()
            val messagesArray = root.optJSONArray("messages") ?: JSONArray()

            val vaultDir = File(context.filesDir, "cryndal_vault").apply { mkdirs() }
            val restoredPeers = mutableListOf<PeerEntity>()
            for (i in 0 until peersArray.length()) {
                val o = peersArray.getJSONObject(i)
                restoredPeers.add(
                    PeerEntity(
                        peerId = o.getString("peerId"),
                        displayName = o.optString("displayName", "Friend"),
                        phoneNumber = o.optString("phoneNumber", ""),
                        bio = o.optString("bio", ""),
                        avatarB64 = o.optString("avatarB64", ""),
                        identityPublicKey = o.optString("identityPublicKey", ""),
                        fingerprint = o.optString("fingerprint", ""),
                        lastIp = o.optString("lastIp", ""),
                        lastPort = o.optInt("lastPort", 0),
                        publicIp = o.optString("publicIp", ""),
                        publicUdpPort = o.optInt("publicUdpPort", 0),
                        relayPubHex = o.optString("relayPubHex", ""),
                        ntfyTopic = o.optString("ntfyTopic", ""),
                        bluetoothAddress = o.optString("bluetoothAddress", ""),
                        transportMode = o.optString("transportMode", "OFFLINE"),
                        isVerified = o.optBoolean("isVerified", false),
                        isLoopback = o.optBoolean("isLoopback", false),
                        unreadCount = o.optInt("unreadCount", 0),
                        disappearAfterMs = o.optLong("disappearAfterMs", 0L),
                        lastMessagePreview = o.optString("lastMessagePreview", ""),
                        lastMessageTime = o.optLong("lastMessageTime", System.currentTimeMillis()),
                        lastSeenAt = o.optLong("lastSeenAt", System.currentTimeMillis())
                    )
                )
            }

            var mediaCount = 0
            val restoredMessages = mutableListOf<MessageEntity>()
            for (i in 0 until messagesArray.length()) {
                val o = messagesArray.getJSONObject(i)
                var localPath: String? = null
                val mediaB64 = o.optString("mediaB64", "")
                val mediaFileName = o.optString("mediaFileName", "")
                if (mediaB64.isNotEmpty() && mediaFileName.isNotEmpty()) {
                    val safeName = mediaFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val outFile = File(vaultDir, safeName)
                    runCatching {
                        outFile.writeBytes(Base64.decode(mediaB64, Base64.NO_WRAP))
                        localPath = outFile.absolutePath
                        mediaCount++
                    }
                }
                restoredMessages.add(
                    MessageEntity(
                        id = o.getString("id"),
                        peerId = o.getString("peerId"),
                        senderId = o.optString("senderId", ""),
                        isOutgoing = o.optBoolean("isOutgoing", false),
                        type = o.optString("type", "TEXT"),
                        textContent = o.optString("textContent", ""),
                        fileId = if (o.has("fileId")) o.optString("fileId") else null,
                        fileName = if (o.has("fileName")) o.optString("fileName") else null,
                        fileSize = o.optLong("fileSize", 0L),
                        fileMimeType = if (o.has("fileMimeType")) o.optString("fileMimeType") else null,
                        fileLocalPath = localPath,
                        fileSha256 = if (o.has("fileSha256")) o.optString("fileSha256") else null,
                        fileProgress = o.optDouble("fileProgress", 1.0).toFloat(),
                        transferStatus = o.optString("transferStatus", "NONE"),
                        deliveryStatus = o.optString("deliveryStatus", "DELIVERED"),
                        isEncryptedVerified = o.optBoolean("isEncryptedVerified", true),
                        replyToId = if (o.has("replyToId")) o.optString("replyToId") else null,
                        replyToPreview = if (o.has("replyToPreview")) o.optString("replyToPreview") else null,
                        replyToSender = if (o.has("replyToSender")) o.optString("replyToSender") else null,
                        reactionsJson = o.optString("reactionsJson", ""),
                        isEdited = o.optBoolean("isEdited", false),
                        isDeleted = o.optBoolean("isDeleted", false),
                        isPinned = o.optBoolean("isPinned", false),
                        expiresAt = o.optLong("expiresAt", 0L),
                        voiceDurationMs = o.optLong("voiceDurationMs", 0L),
                        timestamp = o.optLong("timestamp", System.currentTimeMillis())
                    )
                )
            }

            preferences.restoreFromBackup(restoredIdentity)
            peerDao.deleteAllPeers()
            messageDao.deleteAllMessages()
            restoredPeers.forEach { peerDao.upsertPeer(it) }
            restoredMessages.forEach { messageDao.upsertMessage(it) }

            val summary = BackupSummary(
                peerCount = restoredPeers.size,
                messageCount = restoredMessages.size,
                mediaCount = mediaCount,
                sizeBytes = rawBytes.size.toLong()
            )
            restoredIdentity to summary
        }
    }
}
