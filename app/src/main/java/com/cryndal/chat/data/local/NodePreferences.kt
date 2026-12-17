package com.cryndal.chat.data.local

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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
    val publicKeyB64: String,
    val privateKeyB64: String,
    val fingerprint: String,
    val relayPubHex: String,
    val isInitialized: Boolean,
    val autoDiscovery: Boolean,
    val wanRendezvousEnabled: Boolean,
    val offlineMeshEnabled: Boolean,
    val themeMode: ThemeMode
)

class NodePreferences(private val context: Context) {

    private object Keys {
        val NODE_ID = stringPreferencesKey("node_id")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val PHONE_NUMBER = stringPreferencesKey("phone_number")
        val PUBLIC_KEY = stringPreferencesKey("identity_pub_key")
        val PRIVATE_KEY = stringPreferencesKey("identity_priv_key")
        val INITIALIZED = booleanPreferencesKey("node_initialized")
        val AUTO_DISCOVERY = booleanPreferencesKey("auto_discovery")
        val WAN_RENDEZVOUS = booleanPreferencesKey("wan_rendezvous")
        val OFFLINE_MESH = booleanPreferencesKey("offline_mesh")
        val THEME_MODE = stringPreferencesKey("theme_mode")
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
            publicKeyB64 = pub,
            privateKeyB64 = priv,
            fingerprint = if (pub.isNotEmpty()) CryndalCrypto.computeFingerprint(pub) else "",
            relayPubHex = relayPub,
            isInitialized = prefs[Keys.INITIALIZED] ?: false,
            autoDiscovery = prefs[Keys.AUTO_DISCOVERY] ?: true,
            wanRendezvousEnabled = prefs[Keys.WAN_RENDEZVOUS] ?: true,
            offlineMeshEnabled = prefs[Keys.OFFLINE_MESH] ?: true,
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK)
        )
    }

    suspend fun ensureKeyPairAndNodeId(): LocalNodeIdentity {
        val current = nodeIdentityFlow.first()
        if (current.nodeId.isNotEmpty() && current.publicKeyB64.isNotEmpty() && current.privateKeyB64.isNotEmpty()) {
            return current
        }
        val keyPair = CryndalCrypto.generateEcKeyPair()
        val pubB64 = CryndalCrypto.encodePublicKey(keyPair.public)
        val privB64 = CryndalCrypto.encodePrivateKey(keyPair.private)
        val newNodeId = "crn-${UUID.randomUUID().toString().replace("-", "").take(12)}"
        context.cryndalDataStore.edit { prefs ->
            if (prefs[Keys.NODE_ID].isNullOrEmpty()) prefs[Keys.NODE_ID] = newNodeId
            if (prefs[Keys.PUBLIC_KEY].isNullOrEmpty()) prefs[Keys.PUBLIC_KEY] = pubB64
            if (prefs[Keys.PRIVATE_KEY].isNullOrEmpty()) prefs[Keys.PRIVATE_KEY] = privB64
            if (prefs[Keys.THEME_MODE] == null) prefs[Keys.THEME_MODE] = ThemeMode.DARK.name
        }
        return nodeIdentityFlow.first()
    }

    suspend fun initializeProfile(displayName: String, phoneNumber: String) {
        ensureKeyPairAndNodeId()
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.DISPLAY_NAME] = displayName.trim()
            prefs[Keys.PHONE_NUMBER] = phoneNumber.trim()
            prefs[Keys.INITIALIZED] = true
        }
    }

    suspend fun updateDisplayName(displayName: String) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.DISPLAY_NAME] = displayName.trim()
        }
    }

    suspend fun updatePhoneNumber(phoneNumber: String) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.PHONE_NUMBER] = phoneNumber.trim()
        }
    }

    suspend fun setAutoDiscovery(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.AUTO_DISCOVERY] = enabled
        }
    }

    suspend fun setWanRendezvous(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.WAN_RENDEZVOUS] = enabled
        }
    }

    suspend fun setOfflineMesh(enabled: Boolean) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.OFFLINE_MESH] = enabled
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.cryndalDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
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

    suspend fun clearAll() {
        context.cryndalDataStore.edit { it.clear() }
    }
}
