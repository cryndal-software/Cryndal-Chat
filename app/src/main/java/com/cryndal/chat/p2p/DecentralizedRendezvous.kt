/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import android.util.Base64
import android.util.Log
import com.cryndal.chat.crypto.CryndalCrypto
import com.cryndal.chat.crypto.PhoneDirectoryCrypto
import com.cryndal.chat.crypto.Secp256k1Schnorr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.PrivateKey
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

data class RendezvousSignal(
    val kind: String, // "BEACON", "PUNCH_REQ", "E2EE_TEXT", "E2EE_VOICE", "E2EE_ACK", "CHAT_ACTION"
    val senderNodeId: String,
    val senderName: String,
    val senderBio: String = "",
    val senderAvatarB64: String = "",
    val senderPhone: String = "",
    val senderIdentityPubB64: String,
    val senderRelayPubHex: String,
    val senderNtfyTopic: String = "",
    val publicIp: String,
    val publicUdpPort: Int,
    val localIp: String,
    val localTcpPort: Int,
    val messageId: String = "",
    val text: String = "",
    val replyToId: String = "",
    val replyToPreview: String = "",
    val replyToSender: String = "",
    val voiceB64: String = "",
    val voiceDurationMs: Long = 0L,
    val actionType: String = "", // "EDIT", "DELETE", "REACT", "SEEN", "TYPING"
    val emoji: String = "",
    val expiresAt: Long = 0L,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Open-source serverless cross-city rendezvous, phone-number zero-knowledge directory,
 * delivery/read receipts, reactions, edit/delete, typing indicators, voice notes,
 * & stored offline delivery using public or user-configured Nostr WebSocket relays.
 */
class DecentralizedRendezvous(
    private val scope: CoroutineScope,
    private val onSignalReceived: suspend (RendezvousSignal) -> Unit
) {
    companion object {
        private const val TAG = "CryndalRendezvous"
        private const val EVENT_KIND_STORED_MSG = 4242     // Legacy regular stored event
        private const val EVENT_KIND_SIGNAL = 24242        // Ephemeral fast punch / typing signaling
        private const val EVENT_KIND_REPLACEABLE = 30078   // NIP-78 directory card, beacon & per-msg stored delivery
        private const val MAX_SEEN_EVENT_IDS = 4000

        val DEFAULT_PUBLIC_RELAYS = listOf(
            "wss://nos.lol",
            "wss://relay.damus.io",
            "wss://relay.primal.net",
            "wss://offchain.pub",
            "wss://relay.nostr.bg",
            "wss://nostr.oxtr.dev"
        )

        fun parseCustomRelays(raw: String): List<String> {
            return raw.split(',', '\n', ';', ' ')
                .map { it.trim().trimEnd('/') }
                .filter { it.startsWith("wss://", ignoreCase = true) && it.length > 8 }
                .distinct()
        }

        /**
         * NIP-01 canonical JSON serialization without org.json's `/` -> `\/` escaping bug.
         */
        fun escapeNip01Json(str: String): String {
            val sb = StringBuilder(str.length + 16)
            sb.append('"')
            for (c in str) {
                when (c) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> {
                        if (c < ' ') {
                            sb.append("\\u%04x".format(c.code))
                        } else {
                            sb.append(c)
                        }
                    }
                }
            }
            sb.append('"')
            return sb.toString()
        }

        fun serializeTagsNip01(tags: List<List<String>>): String {
            return tags.joinToString(prefix = "[", postfix = "]", separator = ",") { tag ->
                tag.joinToString(prefix = "[", postfix = "]", separator = ",") { item ->
                    escapeNip01Json(item)
                }
            }
        }
    }

    private class PublishAckState(val sentCount: AtomicInteger) {
        val rejectedCount = AtomicInteger(0)
        val result = CompletableDeferred<Boolean>()
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val socketEpochs = ConcurrentHashMap<WebSocket, Int>()
    private val connectingRelays = ConcurrentHashMap.newKeySet<String>()
    private val connectionEpoch = AtomicInteger(1)
    private val seenEventIds = ConcurrentHashMap.newKeySet<String>()
    private val seenEventOrder = ArrayDeque<String>()
    private val pendingDirectoryLookups =
        ConcurrentHashMap<String, Pair<String, CompletableDeferred<CryndalInviteToken.ParsedInvite?>>>()
    private val pendingPublishAcks = ConcurrentHashMap<String, PublishAckState>()
    private val pairwiseRelayKeys = ConcurrentHashMap<String, SecretKey>()
    private val relayFailCounts = ConcurrentHashMap<String, Int>()
    private val relayNextRetryAt = ConcurrentHashMap<String, Long>()
    private val consecutivePublishFailures = AtomicInteger(0)
    private val lastPhoneCardPublishAt = AtomicLong(0L)
    private val lastPhoneCardSignature = java.util.concurrent.atomic.AtomicReference("")
    private val lastPollAt = AtomicLong(0L)
    private val lastEventCreatedAtSec = AtomicLong(0L)
    private val hasCompletedInitialSync = AtomicBoolean(false)

    private var relaySecret32: ByteArray? = null
    private var relayPubHex: String = ""
    private var localIdentityPriv: PrivateKey? = null
    private var localIdentityPubB64: String = ""
    private var localNodeId: String = ""
    private var localDisplayName: String = ""
    private var localPhoneNumber: String = ""
    private var localBio: String = ""
    private var localAvatarB64: String = ""
    private var localNtfyTopic: String = ""
    @Volatile
    private var activeRelays: List<String> = DEFAULT_PUBLIC_RELAYS
    private var lastPublicIp: String = ""
    private var lastPublicUdpPort: Int = 0
    private var lastLocalIp: String = ""
    private var lastLocalTcpPort: Int = 0
    private var maintainJob: Job? = null

    private val _connectedRelayCount = MutableStateFlow(0)
    val connectedRelayCount: StateFlow<Int> = _connectedRelayCount.asStateFlow()

    fun getActiveRelays(): List<String> = activeRelays

    fun setCustomRelays(rawCustomUrls: String) {
        val custom = parseCustomRelays(rawCustomUrls)
        val merged = (custom + DEFAULT_PUBLIC_RELAYS).distinct()
        if (merged != activeRelays) {
            activeRelays = merged
            forceReconnectRelays()
        }
    }

    fun start(
        nodeId: String,
        displayName: String,
        phoneNumber: String,
        bio: String,
        avatarB64: String,
        identityPrivB64: String,
        identityPubB64: String,
        ntfyTopic: String = "",
        customRelaysRaw: String = ""
    ) {
        if (identityPrivB64.isEmpty() || identityPubB64.isEmpty()) return
        val identityKeyChanged = localIdentityPubB64 != identityPubB64
        localNodeId = nodeId
        localDisplayName = displayName
        localPhoneNumber = phoneNumber
        localBio = bio
        localAvatarB64 = avatarB64
        localNtfyTopic = ntfyTopic
        localIdentityPubB64 = identityPubB64
        localIdentityPriv = CryndalCrypto.decodePrivateKey(identityPrivB64)
        val custom = parseCustomRelays(customRelaysRaw)
        val mergedRelays = (custom + DEFAULT_PUBLIC_RELAYS).distinct()
        val relaysChanged = mergedRelays != activeRelays
        activeRelays = mergedRelays
        if (identityKeyChanged) {
            pairwiseRelayKeys.clear()
            hasCompletedInitialSync.set(false)
            lastEventCreatedAtSec.set(0L)
        }

        val seed = Base64.decode(identityPrivB64, Base64.NO_WRAP)
        val sec = Secp256k1Schnorr.deriveSecretFromSeed(seed)
        relaySecret32 = sec
        relayPubHex = Secp256k1Schnorr.toHex(Secp256k1Schnorr.deriveXOnlyPublicKey(sec))

        if (maintainJob?.isActive == true) {
            if (relaysChanged) {
                forceReconnectRelays()
                return
            }
            val epoch = connectionEpoch.get()
            activeRelays.forEach { url ->
                if (!sockets.containsKey(url) && !connectingRelays.contains(url)) {
                    connectRelay(url, epoch)
                }
            }
            return
        }
        maintainJob = scope.launch(Dispatchers.IO) {
            var ticks = 0
            while (isActive) {
                val epoch = connectionEpoch.get()
                val now = System.currentTimeMillis()
                activeRelays.forEach { url ->
                    if (!sockets.containsKey(url) && !connectingRelays.contains(url)) {
                        val nextAt = relayNextRetryAt[url] ?: 0L
                        if (now >= nextAt) {
                            connectRelay(url, epoch)
                        }
                    }
                }
                if (ticks > 0 && ticks % 2 == 0 && sockets.isNotEmpty()) {
                    pollStoredEventsNow(force = false)
                }
                ticks++
                delay(10_000)
            }
        }
    }

    /**
     * Tears down potentially half-open WebSockets after Wi-Fi <-> Mobile Data / network transitions
     * and immediately reconnects to all relays on the fresh network route.
     */
    fun forceReconnectRelays() {
        if (relaySecret32 == null || relayPubHex.length != 64) return
        scope.launch(Dispatchers.IO) {
            val newEpoch = connectionEpoch.incrementAndGet()
            val oldSockets = sockets.values.toList()
            sockets.clear()
            socketEpochs.clear()
            connectingRelays.clear()
            relayFailCounts.clear()
            relayNextRetryAt.clear()
            consecutivePublishFailures.set(0)
            _connectedRelayCount.value = 0
            oldSockets.forEach { runCatching { it.cancel() } }
            runCatching { client.connectionPool.evictAll() }
            delay(150)
            activeRelays.forEach { url ->
                connectRelay(url, newEpoch)
            }
        }
    }

    suspend fun ensureConnectedNow(waitMs: Long = 3500L): Int {
        if (relaySecret32 == null || relayPubHex.length != 64) return 0
        if (sockets.isNotEmpty()) return sockets.size
        val epoch = connectionEpoch.get()
        activeRelays.forEach { url ->
            if (!sockets.containsKey(url) && !connectingRelays.contains(url)) {
                connectRelay(url, epoch)
            }
        }
        var waited = 0L
        while (sockets.isEmpty() && waited < waitMs) {
            delay(120)
            waited += 120
        }
        return sockets.size
    }

    fun pollStoredEventsNow(force: Boolean = true) {
        if (relayPubHex.length != 64 || sockets.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastPollAt.get() < 8_000L) return
        if (force && now - lastPollAt.get() < 1_800L) return
        lastPollAt.set(now)

        val subId = "cryndal-sync-${UUID.randomUUID().toString().take(6)}"
        val nowSec = now / 1000L
        val sevenDaysAgo = nowSec - (7L * 24L * 3600L)
        val sinceStored = if (hasCompletedInitialSync.get() && lastEventCreatedAtSec.get() > 0L) {
            (lastEventCreatedAtSec.get() - 120L).coerceAtLeast(sevenDaysAgo)
        } else {
            sevenDaysAgo
        }
        val filter = JSONObject().apply {
            put(
                "kinds",
                JSONArray()
                    .put(EVENT_KIND_STORED_MSG)
                    .put(EVENT_KIND_SIGNAL)
                    .put(EVENT_KIND_REPLACEABLE)
            )
            put("#p", JSONArray().put(relayPubHex))
            put("since", sinceStored)
        }
        val reqMsg = JSONArray().put("REQ").put(subId).put(filter).toString()
        sockets.values.forEach { ws -> runCatching { ws.send(reqMsg) } }
    }

    fun updateNetworkSnapshot(
        publicIp: String,
        publicUdpPort: Int,
        localIp: String,
        localTcpPort: Int
    ) {
        lastPublicIp = publicIp
        lastPublicUdpPort = publicUdpPort
        lastLocalIp = localIp
        lastLocalTcpPort = localTcpPort
    }

    fun getRelayPubHex(): String = relayPubHex

    fun publishPhoneDirectoryCard(
        phoneNumber: String,
        publicIp: String,
        publicUdpPort: Int,
        localIp: String,
        localTcpPort: Int,
        force: Boolean = false
    ): Boolean {
        if (!PhoneDirectoryCrypto.isValidPhoneNumber(phoneNumber)) return false
        val sec = relaySecret32 ?: return false
        if (localIdentityPubB64.isBlank()) return false

        updateNetworkSnapshot(publicIp, publicUdpPort, localIp, localTcpPort)

        val normalized = PhoneDirectoryCrypto.normalizePhoneNumber(phoneNumber)
        val signature = "$normalized|$localDisplayName|$localBio|$localNtfyTopic|$publicIp:$publicUdpPort|$localIp:$localTcpPort|${localAvatarB64.hashCode()}"
        val now = System.currentTimeMillis()
        if (!force && signature == lastPhoneCardSignature.get() && (now - lastPhoneCardPublishAt.get()) < 50_000L) {
            return true
        }
        lastPhoneCardSignature.set(signature)
        lastPhoneCardPublishAt.set(now)

        val lookupTag = PhoneDirectoryCrypto.computeLookupTag(normalized)
        val dirKey = PhoneDirectoryCrypto.deriveDirectoryKey(normalized)

        val cardJson = JSONObject().apply {
            put("id", localNodeId)
            put("name", localDisplayName)
            put("bio", localBio)
            if (localAvatarB64.isNotEmpty()) put("ava", localAvatarB64)
            if (localNtfyTopic.isNotEmpty()) put("ntfy", localNtfyTopic)
            put("phone", normalized)
            put("pub", localIdentityPubB64)
            put("rPub", relayPubHex)
            put("pubIp", publicIp)
            put("pubPort", publicUdpPort)
            put("host", localIp)
            put("port", localTcpPort)
            put("ts", now)
        }.toString().toByteArray(Charsets.UTF_8)

        val sealed = CryndalCrypto.encryptGcm(dirKey, cardJson, lookupTag.toByteArray())
        val contentB64 = Base64.encodeToString(sealed, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val tags = listOf(
            listOf("d", lookupTag),
            listOf("t", lookupTag)
        )

        return broadcastSignedEvent(
            kind = EVENT_KIND_REPLACEABLE,
            tags = tags,
            content = contentB64,
            sec = sec
        ) != null
    }

    suspend fun lookupPeerByPhoneNumber(rawPhone: String): CryndalInviteToken.ParsedInvite? {
        if (!PhoneDirectoryCrypto.isValidPhoneNumber(rawPhone)) return null

        ensureConnectedNow(waitMs = 4000L)
        if (sockets.isEmpty()) return null

        val normalized = PhoneDirectoryCrypto.normalizePhoneNumber(rawPhone)
        val lookupTag = PhoneDirectoryCrypto.computeLookupTag(normalized)
        val subId = "dir-${UUID.randomUUID().toString().take(8)}"
        val deferred = CompletableDeferred<CryndalInviteToken.ParsedInvite?>()
        pendingDirectoryLookups[subId] = normalized to deferred

        val filterByD = JSONObject().apply {
            put("kinds", JSONArray().put(EVENT_KIND_REPLACEABLE))
            put("#d", JSONArray().put(lookupTag))
            put("limit", 5)
        }
        val filterByT = JSONObject().apply {
            put("kinds", JSONArray().put(EVENT_KIND_REPLACEABLE))
            put("#t", JSONArray().put(lookupTag))
            put("limit", 5)
        }
        val reqFrame = JSONArray()
            .put("REQ")
            .put(subId)
            .put(filterByD)
            .put(filterByT)
            .toString()

        sockets.values.forEach { it.send(reqFrame) }

        val result = withTimeoutOrNull(5500L) { deferred.await() }
        pendingDirectoryLookups.remove(subId)
        val closeFrame = JSONArray().put("CLOSE").put(subId).toString()
        sockets.values.forEach { it.send(closeFrame) }
        return result
    }

    fun sendEncryptedBeacon(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        publicIp: String,
        publicUdpPort: Int,
        localIp: String,
        localTcpPort: Int
    ) {
        sendSealedEvent(
            kind = EVENT_KIND_REPLACEABLE,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "BEACON",
            publicIp = publicIp,
            publicUdpPort = publicUdpPort,
            localIp = localIp,
            localTcpPort = localTcpPort,
            extraTagD = "cryndal:$localNodeId"
        )
    }

    fun sendPunchRequest(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        publicIp: String,
        publicUdpPort: Int,
        localIp: String,
        localTcpPort: Int
    ) {
        sendSealedEvent(
            kind = EVENT_KIND_SIGNAL,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "PUNCH_REQ",
            publicIp = publicIp,
            publicUdpPort = publicUdpPort,
            localIp = localIp,
            localTcpPort = localTcpPort
        )
    }

    suspend fun sendSealedTextMessage(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        messageId: String,
        text: String,
        timestamp: Long,
        replyToId: String = "",
        replyToPreview: String = "",
        replyToSender: String = "",
        expiresAt: Long = 0L
    ): Boolean {
        ensureConnectedNow(waitMs = 4000L)
        if (sockets.isEmpty()) return false

        val eventId = sendSealedEvent(
            kind = EVENT_KIND_REPLACEABLE,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "E2EE_TEXT",
            publicIp = lastPublicIp,
            publicUdpPort = lastPublicUdpPort,
            localIp = lastLocalIp,
            localTcpPort = lastLocalTcpPort,
            messageId = messageId,
            text = text,
            replyToId = replyToId,
            replyToPreview = replyToPreview,
            replyToSender = replyToSender,
            expiresAt = expiresAt,
            timestamp = timestamp,
            extraTagD = "cryndal-msg:$messageId"
        ) ?: return false

        return awaitPublishConfirmation(eventId, messageId)
    }

    suspend fun sendSealedVoiceNote(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        messageId: String,
        voiceB64: String,
        durationMs: Long,
        timestamp: Long,
        expiresAt: Long = 0L
    ): Boolean {
        ensureConnectedNow(waitMs = 4000L)
        if (sockets.isEmpty()) return false

        val eventId = sendSealedEvent(
            kind = EVENT_KIND_REPLACEABLE,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "E2EE_VOICE",
            publicIp = lastPublicIp,
            publicUdpPort = lastPublicUdpPort,
            localIp = lastLocalIp,
            localTcpPort = lastLocalTcpPort,
            messageId = messageId,
            text = "Voice note",
            voiceB64 = voiceB64,
            voiceDurationMs = durationMs,
            expiresAt = expiresAt,
            timestamp = timestamp,
            extraTagD = "cryndal-msg:$messageId",
            includeProfileMedia = false
        ) ?: return false

        return awaitPublishConfirmation(eventId, messageId)
    }

    private suspend fun awaitPublishConfirmation(eventId: String, messageId: String): Boolean {
        val ackState = pendingPublishAcks[eventId]
        val confirmed = if (ackState != null) {
            withTimeoutOrNull(3200L) { ackState.result.await() } == true
        } else {
            false
        }
        pendingPublishAcks.remove(eventId)
        if (confirmed) {
            consecutivePublishFailures.set(0)
        } else if (sockets.isNotEmpty()) {
            val fails = consecutivePublishFailures.incrementAndGet()
            Log.w(TAG, "Relay publish unconfirmed for $messageId (fail #$fails across ${sockets.size} socket(s))")
            if (fails >= 2) {
                consecutivePublishFailures.set(0)
                forceReconnectRelays()
            }
        }
        return confirmed
    }

    fun sendDeliveryAck(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        messageId: String
    ): Boolean {
        if (sockets.isEmpty() || messageId.isBlank()) return false
        return sendSealedEvent(
            kind = EVENT_KIND_REPLACEABLE,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "E2EE_ACK",
            publicIp = lastPublicIp,
            publicUdpPort = lastPublicUdpPort,
            localIp = lastLocalIp,
            localTcpPort = lastLocalTcpPort,
            messageId = messageId,
            timestamp = System.currentTimeMillis(),
            extraTagD = "cryndal-ack:$messageId",
            includeProfileMedia = false
        ) != null
    }

    fun sendChatAction(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        actionType: String, // "EDIT", "DELETE", "REACT", "SEEN", "TYPING"
        messageId: String = "",
        text: String = "",
        emoji: String = "",
        timestamp: Long = System.currentTimeMillis()
    ): Boolean {
        if (sockets.isEmpty()) return false
        val isEphemeral = actionType == "TYPING"
        return sendSealedEvent(
            kind = if (isEphemeral) EVENT_KIND_SIGNAL else EVENT_KIND_REPLACEABLE,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "CHAT_ACTION",
            publicIp = lastPublicIp,
            publicUdpPort = lastPublicUdpPort,
            localIp = lastLocalIp,
            localTcpPort = lastLocalTcpPort,
            messageId = messageId,
            text = text,
            actionType = actionType,
            emoji = emoji,
            timestamp = timestamp,
            extraTagD = if (isEphemeral) null else "cryndal-act:$actionType:${messageId.ifBlank { "global" }}",
            includeProfileMedia = false
        ) != null
    }

    private fun sendSealedEvent(
        kind: Int,
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        signalType: String,
        publicIp: String,
        publicUdpPort: Int,
        localIp: String,
        localTcpPort: Int,
        messageId: String = "",
        text: String = "",
        replyToId: String = "",
        replyToPreview: String = "",
        replyToSender: String = "",
        voiceB64: String = "",
        voiceDurationMs: Long = 0L,
        actionType: String = "",
        emoji: String = "",
        expiresAt: Long = 0L,
        timestamp: Long = System.currentTimeMillis(),
        extraTagD: String? = null,
        includeProfileMedia: Boolean = (signalType == "BEACON")
    ): String? {
        val sec = relaySecret32 ?: return null
        val priv = localIdentityPriv ?: return null
        if (peerRelayPubHex.length != 64 || peerIdentityPubB64.isBlank()) return null

        val sharedKey = derivePairwiseRelayKey(priv, peerIdentityPubB64) ?: return null

        val innerJson = JSONObject().apply {
            put("k", signalType)
            put("id", localNodeId)
            put("name", localDisplayName)
            if (includeProfileMedia) {
                if (localBio.isNotEmpty()) put("bio", localBio)
                if (localAvatarB64.isNotEmpty()) put("ava", localAvatarB64)
            }
            if (localNtfyTopic.isNotEmpty()) put("ntfy", localNtfyTopic)
            if (localPhoneNumber.isNotEmpty()) put("phone", localPhoneNumber)
            put("idPub", localIdentityPubB64)
            put("rPub", relayPubHex)
            put("pubIp", publicIp)
            put("pubPort", publicUdpPort)
            put("locIp", localIp)
            put("locPort", localTcpPort)
            if (messageId.isNotEmpty()) put("msgId", messageId)
            if (text.isNotEmpty()) put("txt", text)
            if (replyToId.isNotEmpty()) put("repId", replyToId)
            if (replyToPreview.isNotEmpty()) put("repPrev", replyToPreview.take(120))
            if (replyToSender.isNotEmpty()) put("repName", replyToSender.take(40))
            if (voiceB64.isNotEmpty()) put("vB64", voiceB64)
            if (voiceDurationMs > 0L) put("vDur", voiceDurationMs)
            if (actionType.isNotEmpty()) put("act", actionType)
            if (emoji.isNotEmpty()) put("em", emoji)
            if (expiresAt > 0L) put("exp", expiresAt)
            put("ts", timestamp)
        }.toString().toByteArray(Charsets.UTF_8)

        val sealedBytes = CryndalCrypto.encryptGcm(sharedKey, innerJson, "cryndal_relay".toByteArray())
        val contentB64 = Base64.encodeToString(sealedBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val tags = buildList {
            add(listOf("p", peerRelayPubHex))
            add(listOf("t", "cryndal-p2p"))
            add(listOf("ecdh", localIdentityPubB64))
            if (extraTagD != null) add(listOf("d", extraTagD))
        }

        return broadcastSignedEvent(kind = kind, tags = tags, content = contentB64, sec = sec)
    }

    private fun broadcastSignedEvent(
        kind: Int,
        tags: List<List<String>>,
        content: String,
        sec: ByteArray
    ): String? {
        val createdAt = System.currentTimeMillis() / 1000L
        val pubEscaped = escapeNip01Json(relayPubHex)
        val tagsJson = serializeTagsNip01(tags)
        val contentEscaped = escapeNip01Json(content)

        val serializedForId = "[0,$pubEscaped,$createdAt,$kind,$tagsJson,$contentEscaped]"

        val idBytes = MessageDigest.getInstance("SHA-256").digest(serializedForId.toByteArray(Charsets.UTF_8))
        val idHex = Secp256k1Schnorr.toHex(idBytes)
        val sigBytes = Secp256k1Schnorr.sign(sec, idBytes)
        val sigHex = Secp256k1Schnorr.toHex(sigBytes)

        val frame = """["EVENT",{"id":"$idHex","pubkey":$pubEscaped,"created_at":$createdAt,"kind":$kind,"tags":$tagsJson,"content":$contentEscaped,"sig":"$sigHex"}]"""

        val activeSockets = sockets.values.toList()
        if (activeSockets.isEmpty()) return null

        // Register ACK tracker BEFORE sending so fast relay ["OK", ...] frames can never race past insertion
        val tracker = PublishAckState(AtomicInteger(activeSockets.size))
        pendingPublishAcks[idHex] = tracker

        var sentCount = 0
        activeSockets.forEach { ws ->
            if (ws.send(frame)) sentCount++
        }
        if (sentCount == 0) {
            pendingPublishAcks.remove(idHex)
            return null
        }
        tracker.sentCount.set(sentCount)
        if (tracker.rejectedCount.get() >= sentCount) {
            tracker.result.complete(false)
        }
        return idHex
    }

    private fun connectRelay(url: String, targetEpoch: Int = connectionEpoch.get()) {
        if (!connectingRelays.add(url)) return
        val req = Request.Builder().url(url).build()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connectingRelays.remove(url)
                if (targetEpoch != connectionEpoch.get()) {
                    runCatching { webSocket.cancel() }
                    return
                }
                socketEpochs[webSocket] = targetEpoch
                sockets.put(url, webSocket)?.let { prev ->
                    if (prev !== webSocket) {
                        socketEpochs.remove(prev)
                        runCatching { prev.cancel() }
                    }
                }
                _connectedRelayCount.value = sockets.size
                relayFailCounts.remove(url)
                relayNextRetryAt.remove(url)
                subscribeForMe(webSocket)
                // Throttled internally so 6 relays opening simultaneously do not flood 36 duplicate directory cards
                if (PhoneDirectoryCrypto.isValidPhoneNumber(localPhoneNumber)) {
                    scope.launch(Dispatchers.IO) {
                        publishPhoneDirectoryCard(
                            phoneNumber = localPhoneNumber,
                            publicIp = lastPublicIp,
                            publicUdpPort = lastPublicUdpPort,
                            localIp = lastLocalIp,
                            localTcpPort = lastLocalTcpPort,
                            force = false
                        )
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (socketEpochs[webSocket] != connectionEpoch.get()) return
                scope.launch(Dispatchers.IO) {
                    handleRelayFrame(webSocket, text)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connectingRelays.remove(url)
                socketEpochs.remove(webSocket)
                sockets.remove(url, webSocket)
                _connectedRelayCount.value = sockets.size
                val fails = (relayFailCounts[url] ?: 0) + 1
                relayFailCounts[url] = fails
                val backoffMs = (10_000L shl fails.coerceAtMost(3)).coerceAtMost(60_000L)
                relayNextRetryAt[url] = System.currentTimeMillis() + backoffMs
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connectingRelays.remove(url)
                socketEpochs.remove(webSocket)
                sockets.remove(url, webSocket)
                _connectedRelayCount.value = sockets.size
            }
        }
        client.newWebSocket(req, listener)
    }

    private fun subscribeForMe(ws: WebSocket) {
        if (relayPubHex.length != 64) return
        val sinceStored = (System.currentTimeMillis() / 1000L) - (7L * 24L * 3600L)
        val filter = JSONObject().apply {
            put(
                "kinds",
                JSONArray()
                    .put(EVENT_KIND_STORED_MSG)
                    .put(EVENT_KIND_SIGNAL)
                    .put(EVENT_KIND_REPLACEABLE)
            )
            put("#p", JSONArray().put(relayPubHex))
            put("since", sinceStored)
        }
        val reqMsg = JSONArray().put("REQ").put("cryndal-sub").put(filter).toString()
        ws.send(reqMsg)
    }

    private fun recordSeenEvent(idHex: String): Boolean {
        if (!seenEventIds.add(idHex)) return false
        synchronized(seenEventOrder) {
            seenEventOrder.addLast(idHex)
            while (seenEventOrder.size > MAX_SEEN_EVENT_IDS) {
                val oldest = seenEventOrder.removeFirstOrNull() ?: break
                seenEventIds.remove(oldest)
            }
        }
        return true
    }

    private suspend fun handleRelayFrame(sourceWs: WebSocket, raw: String) {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        val frameType = arr.optString(0)
        if (frameType == "OK") {
            val eventId = arr.optString(1)
            val accepted = arr.optBoolean(2, false)
            val tracker = pendingPublishAcks[eventId]
            if (tracker != null) {
                if (accepted) {
                    tracker.result.complete(true)
                } else {
                    Log.w(TAG, "Relay rejected event $eventId: ${arr.optString(3)}")
                    if (tracker.rejectedCount.incrementAndGet() >= tracker.sentCount.get()) {
                        tracker.result.complete(false)
                    }
                }
            }
            return
        }
        if (frameType == "EOSE") {
            val subId = arr.optString(1)
            if (subId == "cryndal-sub") {
                hasCompletedInitialSync.set(true)
            }
            if (subId.startsWith("cryndal-sync-")) {
                hasCompletedInitialSync.set(true)
                runCatching { sourceWs.send(JSONArray().put("CLOSE").put(subId).toString()) }
            }
            return
        }
        if (frameType == "NOTICE") {
            Log.d(TAG, "Relay notice: ${arr.optString(1)}")
            return
        }
        if (arr.length() < 3 || frameType != "EVENT") return
        val subId = arr.optString(1)
        val ev = arr.optJSONObject(2) ?: return

        val dirPending = pendingDirectoryLookups[subId]
        if (dirPending != null) {
            val (targetPhone, deferred) = dirPending
            val lookupTag = PhoneDirectoryCrypto.computeLookupTag(targetPhone)
            val dirKey = PhoneDirectoryCrypto.deriveDirectoryKey(targetPhone)
            val encrypted = decodeFlexibleBase64(ev.optString("content"))
            if (encrypted != null) {
                val plain = runCatching {
                    CryndalCrypto.decryptGcm(dirKey, encrypted, lookupTag.toByteArray())
                }.getOrNull()
                if (plain != null) {
                    val card = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
                    if (card != null) {
                        val invite = CryndalInviteToken.ParsedInvite(
                            nodeId = card.optString("id").takeIf { it.isNotEmpty() },
                            displayName = card.optString("name").takeIf { it.isNotEmpty() },
                            host = card.optString("host"),
                            port = card.optInt("port", 0),
                            publicIp = card.optString("pubIp").takeIf { it.isNotEmpty() },
                            publicUdpPort = card.optInt("pubPort", 0),
                            identityPubKeyB64 = card.optString("pub").takeIf { it.isNotEmpty() },
                            relayPubHex = card.optString("rPub").takeIf { it.isNotEmpty() },
                            bio = card.optString("bio", ""),
                            avatarB64 = card.optString("ava", ""),
                            ntfyTopic = card.optString("ntfy", "")
                        )
                        if (invite.nodeId != null && invite.identityPubKeyB64 != null) {
                            deferred.complete(invite)
                        }
                    }
                }
            }
            return
        }

        val idHex = ev.optString("id")
        if (idHex.isEmpty() || !recordSeenEvent(idHex)) return
        val evCreatedAt = ev.optLong("created_at", 0L)
        if (evCreatedAt > lastEventCreatedAtSec.get()) {
            lastEventCreatedAtSec.set(evCreatedAt)
        }

        val senderRelayPub = ev.optString("pubkey")
        if (senderRelayPub == relayPubHex) return
        val contentB64 = ev.optString("content")
        val priv = localIdentityPriv ?: return

        val tags = ev.optJSONArray("tags") ?: return
        var senderEcdhPub: String? = null
        for (i in 0 until tags.length()) {
            val tag = tags.optJSONArray(i) ?: continue
            if (tag.optString(0) == "ecdh") {
                senderEcdhPub = tag.optString(1)
                break
            }
        }
        val peerPubB64 = senderEcdhPub ?: return
        val sharedKey = derivePairwiseRelayKey(priv, peerPubB64) ?: return

        val encrypted = decodeFlexibleBase64(contentB64) ?: return
        val plain = runCatching {
            CryndalCrypto.decryptGcm(sharedKey, encrypted, "cryndal_relay".toByteArray())
        }.getOrNull() ?: return

        val obj = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        val signal = RendezvousSignal(
            kind = obj.optString("k"),
            senderNodeId = obj.optString("id"),
            senderName = obj.optString("name"),
            senderBio = obj.optString("bio"),
            senderAvatarB64 = obj.optString("ava"),
            senderPhone = obj.optString("phone"),
            senderIdentityPubB64 = obj.optString("idPub"),
            senderRelayPubHex = obj.optString("rPub", senderRelayPub),
            senderNtfyTopic = obj.optString("ntfy", ""),
            publicIp = obj.optString("pubIp"),
            publicUdpPort = obj.optInt("pubPort", 0),
            localIp = obj.optString("locIp"),
            localTcpPort = obj.optInt("locPort", 0),
            messageId = obj.optString("msgId"),
            text = obj.optString("txt"),
            replyToId = obj.optString("repId"),
            replyToPreview = obj.optString("repPrev"),
            replyToSender = obj.optString("repName"),
            voiceB64 = obj.optString("vB64"),
            voiceDurationMs = obj.optLong("vDur", 0L),
            actionType = obj.optString("act"),
            emoji = obj.optString("em"),
            expiresAt = obj.optLong("exp", 0L),
            timestamp = obj.optLong("ts", System.currentTimeMillis())
        )
        onSignalReceived(signal)
    }

    private fun decodeFlexibleBase64(raw: String): ByteArray? {
        if (raw.isBlank()) return null
        return runCatching {
            Base64.decode(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: runCatching {
            Base64.decode(raw, Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun derivePairwiseRelayKey(myPriv: PrivateKey, peerPubB64: String): SecretKey? {
        pairwiseRelayKeys[peerPubB64]?.let { return it }
        return runCatching {
            val peerPub = CryndalCrypto.decodePublicKey(peerPubB64)
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(myPriv)
            agreement.doPhase(peerPub, true)
            val secret = agreement.generateSecret()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec("cryndal-relay-v2".toByteArray(), "HmacSHA256"))
            val derived = mac.doFinal(secret)
            SecretKeySpec(derived, "AES").also { pairwiseRelayKeys[peerPubB64] = it }
        }.getOrNull()
    }

    fun stop() {
        connectionEpoch.incrementAndGet()
        maintainJob?.cancel()
        maintainJob = null
        connectingRelays.clear()
        socketEpochs.clear()
        pairwiseRelayKeys.clear()
        relayFailCounts.clear()
        relayNextRetryAt.clear()
        sockets.values.forEach { runCatching { it.close(1000, "shutdown") } }
        sockets.clear()
        _connectedRelayCount.value = 0
    }
}
