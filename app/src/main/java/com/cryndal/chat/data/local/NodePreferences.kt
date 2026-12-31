/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.data.local

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cryndal.chat.BuildConfig
import com.cryndal.chat.crypto.CryndalCrypto
import com.cryndal.chat.crypto.Secp256k1Schnorr
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.cryndalDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "cryndal_node_prefs"
)

enum class ThemeMode {
    SYSTEM, DARK, LIGHT
}

data class LocalNodeIdentity(
    val nodeId: String,
    val displayName: String,
    val phoneNumber: String,
    val countryDialCode: String,
    val bio: String,
    val avatarB64: String,
    val publicKeyB64: String,
    val privateKeyB64: String,
    val fingerprint: String,
    val relayPubHex: String,
    val isInitialized: Boolean,
    val autoDiscovery: Boolean,
    val wanRendezvousEnabled: Boolean,
    val offlineMeshEnabled: Boolean,
    val notificationsEnabled: Boolean,
    val backgroundServiceEnabled: Boolean,
    val themeMode: ThemeMode,
    val updateSource: String = BuildConfig.UPDATE_REPO.ifBlank { DEFAULT_UPDATE_REPO },
    val customRelays: String = "",
    val ntfyEnabled: Boolean = true,
    val ntfyServerUrl: String = "https://ntfy.sh",
    val ntfyTopic: String = "",
    val sendReadReceipts: Boolean = true,
    val sendTypingIndicators: Boolean = true,
    val defaultDisappearMs: Long = DisappearTimers.OFF
) {
    companion object {
        const val DEFAULT_UPDATE_REPO = "cryndal-software/Cryndal-Chat-experimental"
    }
}

class NodePreferences(private val context: Context) {

    private object Keys {
        val NODE_ID = stringPreferencesKey("node_id")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val PHONE_NUMBER = stringPreferencesKey("phone_number")
        val COUNTRY_DIAL_CODE = stringPreferencesKey("country_dial_code")
        val BIO = stringPreferencesKey("profile_bio")
        val AVATAR_B64 = stringPreferencesKey("profile_avatar_b64")
        val PUBLIC_KEY = stringPreferencesKey("identity_pub_key")
        val PRIVATE_KEY = stringPreferencesKey("identity_priv_key")
        val INITIALIZED = booleanPreferencesKey("node_initialized")
        val AUTO_DISCOVERY = booleanPreferencesKey("auto_discovery")
        val WAN_RENDEZVOUS = booleanPreferencesKey("wan_rendezvous")
        val OFFLINE_MESH = booleanPreferencesKey("offline_mesh")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val BACKGROUND_SERVICE = booleanPreferencesKey("background_service_enabled")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val UPDATE_SOURCE = stringPreferencesKey("update_source")
        val CUSTOM_RELAYS = stringPreferencesKey("custom_relays")
        val NTFY_ENABLED = booleanPreferencesKey("ntfy_enabled")
        val NTFY_SERVER_URL = stringPreferencesKey("ntfy_server_url")
        val NTFY_TOPIC = stringPreferencesKey("ntfy_topic")
        val SEND_READ_RECEIPTS = booleanPreferencesKey("send_read_receipts")
        val SEND_TYPING_INDICATORS = booleanPreferencesKey("send_typing_indicators")
        val DEFAULT_DISAPPEAR_MS = longPreferencesKey("default_disappear_ms")
    }

    val nodeIdentityFlow: Flow<LocalNodeIdentity> = context.cryndalDataStore.data.map { prefs ->
        val pub = prefs[Keys.PUBLIC_KEY] ?: ""
        val priv = prefs[Keys.PRIVATE_KEY] ?: ""
        val relayPub = if (priv.isNotEmpty()) {
            runCatching {
                val seed = Base64.decode(priv, Base64.NO_WRAP)
                val sec = Secp256k1Schnorr.deriveSecretFromSeed(seed)
                Secp256k1Schnorr.toHex(Secp256k1Schnorr.deriveXOnlyPublicKey(sec))
            }.getOrDefault("")
        } else ""

        LocalNodeIdentity(
            nodeId = prefs[Keys.NODE_ID] ?: "",
            displayName = prefs[Keys.DISPLAY_NAME] ?: "",
            phoneNumber = prefs[Keys.PHONE_NUMBER] ?: "",
            countryDialCode = prefs[Keys.COUNTRY_DIAL_CODE] ?: "+880",
            bio = prefs[Keys.BIO] ?: "",
            avatarB64 = prefs[Keys.AVATAR_B64] ?: "",
            publicKeyB64 = pub,
            privateKeyB64 = priv,
            fingerprint = if (pub.isNotEmpty()) CryndalCrypto.computeFingerprint(pub) else "",
            relayPubHex = relayPub,
            isInitialized = prefs[Keys.INITIALIZED] ?: false,
            autoDiscovery = prefs[Keys.AUTO_DISCOVERY] ?: true,
            wanRendezvousEnabled = prefs[Keys.WAN_RENDEZVOUS] ?: true,
            offlineMeshEnabled = prefs[Keys.OFFLINE_MESH] ?: true,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            backgroundServiceEnabled = prefs[Keys.BACKGROUND_SERVICE] ?: true,
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            updateSource = (prefs[Keys.UPDATE_SOURCE] ?: "")
                .ifBlank { BuildConfig.UPDATE_REPO }
                .ifBlank { LocalNodeIdentity.DEFAULT_UPDATE_REPO },
            customRelays = prefs[Keys.CUSTOM_RELAYS] ?: "",
            ntfyEnabled = prefs[Keys.NTFY_ENABLED] ?: true,
            ntfyServerUrl = (prefs[Keys.NTFY_SERVER_URL] ?: "").ifBlank { "https://ntfy.sh" },
            ntfyTopic = prefs[Keys.NTFY_TOPIC] ?: "",
            sendReadReceipts = prefs[Keys.SEND_READ_RECEIPTS] ?: true,
            sendTypingIndicators = prefs[Keys.SEND_TYPING_INDICATORS] ?: true,
            defaultDisappearMs = prefs[Keys.DEFAULT_DISAPPEAR_MS] ?: DisappearTimers.OFF
        )
    }

    private fun generateRandomNtfyTopic(): String =
        "cryndal-" + UUID.randomUUID().toString().replace("-", "").take(20)

    suspend fun ensureKeyPairAndNodeId(): LocalNodeIdentity {
        val current = nodeIdentityFlow.first()
        if (current.nodeId.isNotEmpty() &&
            current.publicKeyB64.isNotEmpty() &&
            current.privateKeyB64.isNotEmpty() &&
            (!current.ntfyEnabled || current.ntfyTopic.isNotBlank())
        ) {
            return current
        }
        val keyPair = if (current.publicKeyB64.isEmpty() || current.privateKeyB64.isEmpty()) {
            CryndalCrypto.generateEcKeyPair()
        } else null
        val pubB64 = keyPair?.let { CryndalCrypto.encodePublicKey(it.public) } ?: current.publicKeyB64
        val privB64 = keyPair?.let { CryndalCrypto.encodePrivateKey(it.private) } ?: current.privateKeyB64
        val newNodeId = "crn-${UUID.randomUUID().toString().replace("-", "").take(12)}"
        context.cryndalDataStore.edit { prefs ->
            if (prefs[Keys.NODE_ID].isNullOrEmpty()) prefs[Keys.NODE_ID] = newNodeId
            if (prefs[Keys.PUBLIC_KEY].isNullOrEmpty()) prefs[Keys.PUBLIC_KEY] = pubB64
            if (prefs[Keys.PRIVATE_KEY].isNullOrEmpty()) prefs[Keys.PRIVATE_KEY] = privB64
            if (prefs[Keys.THEME_MODE] == null) prefs[Keys.THEME_MODE] = ThemeMode.SYSTEM.name
            if (prefs[Keys.NTFY_ENABLED] == null) prefs[Keys.NTFY_ENABLED] = true
            val isNtfyOn = prefs[Keys.NTFY_ENABLED] ?: true
            if (isNtfyOn && prefs[Keys.NTFY_TOPIC].isNullOrBlank()) {
                prefs[Keys.NTFY_TOPIC] = generateRandomNtfyTopic()
            }
        }
        return nodeIdentityFlow.first()
    }

    suspend fun initializeProfile(
        displayName: String,
        phoneNumber: String,
        countryDialCode: String,
        bio: String,
        avatarB64: String
    ) {
        ensureKeyPairAndNodeId()
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.DISPLAY_NAME] = displayName.trim()
            prefs[Keys.PHONE_NUMBER] = phoneNumber.trim()
            prefs[Keys.COUNTRY_DIAL_CODE] = countryDialCode.trim().ifEmpty { "+880" }
            prefs[Keys.BIO] = bio.trim()
            prefs[Keys.AVATAR_B64] = avatarB64
            prefs[Keys.INITIALIZED] = true
        }
    }

    suspend fun updateProfile(displayName: String, bio: String, avatarB64: String) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.DISPLAY_NAME] = displayName.trim()
            prefs[Keys.BIO] = bio.trim()
            prefs[Keys.AVATAR_B64] = avatarB64
        }
    }

    suspend fun updateDisplayName(displayName: String) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.DISPLAY_NAME] = displayName.trim() }
    }

    suspend fun updatePhoneNumber(phoneNumber: String, countryDialCode: String) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.PHONE_NUMBER] = phoneNumber.trim()
            prefs[Keys.COUNTRY_DIAL_CODE] = countryDialCode.trim().ifEmpty { "+880" }
        }
    }

    suspend fun setAutoDiscovery(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.AUTO_DISCOVERY] = enabled }
    }

    suspend fun setWanRendezvous(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.WAN_RENDEZVOUS] = enabled }
    }

    suspend fun setOfflineMesh(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.OFFLINE_MESH] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setBackgroundServiceEnabled(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.BACKGROUND_SERVICE] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUpdateSource(source: String) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.UPDATE_SOURCE] = source.trim() }
    }

    suspend fun setCustomRelays(rawUrls: String) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.CUSTOM_RELAYS] = rawUrls.trim() }
    }

    suspend fun setNtfyEnabled(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.NTFY_ENABLED] = enabled
            if (enabled && prefs[Keys.NTFY_TOPIC].isNullOrBlank()) {
                prefs[Keys.NTFY_TOPIC] = generateRandomNtfyTopic()
            }
        }
    }

    suspend fun setNtfyServerUrl(url: String) {
        val clean = url.trim().trimEnd('/').ifBlank { "https://ntfy.sh" }
        context.cryndalDataStore.edit { prefs -> prefs[Keys.NTFY_SERVER_URL] = clean }
    }

    suspend fun resetNtfyTopic() {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.NTFY_TOPIC] = generateRandomNtfyTopic() }
    }

    suspend fun setSendReadReceipts(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.SEND_READ_RECEIPTS] = enabled }
    }

    suspend fun setSendTypingIndicators(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.SEND_TYPING_INDICATORS] = enabled }
    }

    suspend fun setDefaultDisappearMs(durationMs: Long) {
        context.cryndalDataStore.edit { prefs -> prefs[Keys.DEFAULT_DISAPPEAR_MS] = durationMs }
    }

    suspend fun rotateIdentityKeys() {
        val keyPair = CryndalCrypto.generateEcKeyPair()
        val pubB64 = CryndalCrypto.encodePublicKey(keyPair.public)
        val privB64 = CryndalCrypto.encodePrivateKey(keyPair.private)
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.PUBLIC_KEY] = pubB64
            prefs[Keys.PRIVATE_KEY] = privB64
        }
    }

    suspend fun restoreFromBackup(identity: LocalNodeIdentity) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.NODE_ID] = identity.nodeId
            prefs[Keys.DISPLAY_NAME] = identity.displayName
            prefs[Keys.PHONE_NUMBER] = identity.phoneNumber
            prefs[Keys.COUNTRY_DIAL_CODE] = identity.countryDialCode.ifBlank { "+880" }
            prefs[Keys.BIO] = identity.bio
            prefs[Keys.AVATAR_B64] = identity.avatarB64
            prefs[Keys.PUBLIC_KEY] = identity.publicKeyB64
            prefs[Keys.PRIVATE_KEY] = identity.privateKeyB64
            prefs[Keys.INITIALIZED] = true
            prefs[Keys.AUTO_DISCOVERY] = identity.autoDiscovery
            prefs[Keys.WAN_RENDEZVOUS] = identity.wanRendezvousEnabled
            prefs[Keys.OFFLINE_MESH] = identity.offlineMeshEnabled
            prefs[Keys.NOTIFICATIONS] = identity.notificationsEnabled
            prefs[Keys.BACKGROUND_SERVICE] = identity.backgroundServiceEnabled
            prefs[Keys.THEME_MODE] = identity.themeMode.name
            prefs[Keys.UPDATE_SOURCE] = identity.updateSource
            prefs[Keys.CUSTOM_RELAYS] = identity.customRelays
            prefs[Keys.NTFY_ENABLED] = identity.ntfyEnabled
            prefs[Keys.NTFY_SERVER_URL] = identity.ntfyServerUrl.ifBlank { "https://ntfy.sh" }
            prefs[Keys.NTFY_TOPIC] = identity.ntfyTopic.ifBlank { generateRandomNtfyTopic() }
            prefs[Keys.SEND_READ_RECEIPTS] = identity.sendReadReceipts
            prefs[Keys.SEND_TYPING_INDICATORS] = identity.sendTypingIndicators
            prefs[Keys.DEFAULT_DISAPPEAR_MS] = identity.defaultDisappearMs
        }
    }

    suspend fun clearAll() {
        context.cryndalDataStore.edit { it.clear() }
    }
}
