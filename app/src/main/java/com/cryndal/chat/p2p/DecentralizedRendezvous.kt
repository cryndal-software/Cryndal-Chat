package com.cryndal.chat.p2p

import android.util.Base64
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
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

data class RendezvousSignal(
    val kind: String, // "BEACON", "PUNCH_REQ", "E2EE_TEXT"
    val senderNodeId: String,
    val senderName: String,
    val senderIdentityPubB64: String,
    val senderRelayPubHex: String,
    val publicIp: String,
    val publicUdpPort: Int,
    val localIp: String,
    val localTcpPort: Int,
    val messageId: String = "",
    val text: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Serverless cross-city rendezvous, phone-number zero-knowledge directory, & signaling layer
 * using open public Nostr WebSocket relays.
 */
class DecentralizedRendezvous(
    private val scope: CoroutineScope,
    private val onSignalReceived: suspend (RendezvousSignal) -> Unit
) {
    companion object {
        private const val EVENT_KIND_SIGNAL = 24242
        private const val EVENT_KIND_REPLACEABLE = 30078
        private val PUBLIC_RELAYS = listOf(
            "wss://relay.damus.io",
            "wss://nos.lol",
            "wss://relay.primal.net"
        )
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val seenEventIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingDirectoryLookups = ConcurrentHashMap<String, Pair<String, CompletableDeferred<CryndalInviteToken.ParsedInvite?>>>()

    private var relaySecret32: ByteArray? = null
    private var relayPubHex: String = ""
    private var localIdentityPriv: PrivateKey? = null
    private var localIdentityPubB64: String = ""
    private var localNodeId: String = ""
    private var localDisplayName: String = ""
    private var localPhoneNumber: String = ""
    private var maintainJob: Job? = null

    private val _connectedRelayCount = MutableStateFlow(0)
    val connectedRelayCount: StateFlow<Int> = _connectedRelayCount.asStateFlow()

    fun start(
        nodeId: String,
        displayName: String,
        phoneNumber: String,
        identityPrivB64: String,
        identityPubB64: String
    ) {
        if (identityPrivB64.isEmpty() || identityPubB64.isEmpty()) return
        localNodeId = nodeId
        localDisplayName = displayName
        localPhoneNumber = phoneNumber
        localIdentityPubB64 = identityPubB64
        localIdentityPriv = CryndalCrypto.decodePrivateKey(identityPrivB64)

        val seed = Base64.decode(identityPrivB64, Base64.NO_WRAP)
        val sec = Secp256k1Schnorr.deriveSecretFromSeed(seed)
        relaySecret32 = sec
        relayPubHex = Secp256k1Schnorr.toHex(Secp256k1Schnorr.deriveXOnlyPublicKey(sec))

        if (maintainJob?.isActive == true) return
        maintainJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                PUBLIC_RELAYS.forEach { url ->
                    if (!sockets.containsKey(url)) {
                        connectRelay(url)
                    }
                }
                delay(20_000)
            }
        }
    }

    fun getRelayPubHex(): String = relayPubHex

    /**
     * Publishes an encrypted Node Card keyed by the user's normalized phone number hash
     * so friends in other cities can look them up by phone number without any central server.
     */
    fun publishPhoneDirectoryCard(
        phoneNumber: String,
        publicIp: String,
        publicUdpPort: Int,
        localIp: String,
        localTcpPort: Int
    ): Boolean {
        if (!PhoneDirectoryCrypto.isValidPhoneNumber(phoneNumber)) return false
        val sec = relaySecret32 ?: return false
        if (localIdentityPubB64.isBlank()) return false

        val normalized = PhoneDirectoryCrypto.normalizePhoneNumber(phoneNumber)
        val lookupTag = PhoneDirectoryCrypto.computeLookupTag(normalized)
        val dirKey = PhoneDirectoryCrypto.deriveDirectoryKey(normalized)

        val cardJson = JSONObject().apply {
            put("id", localNodeId)
            put("name", localDisplayName)
            put("phone", normalized)
            put("pub", localIdentityPubB64)
            put("rPub", relayPubHex)
            put("pubIp", publicIp)
            put("pubPort", publicUdpPort)
            put("host", localIp)
            put("port", localTcpPort)
            put("ts", System.currentTimeMillis())
        }.toString().toByteArray(Charsets.UTF_8)

        val sealed = CryndalCrypto.encryptGcm(dirKey, cardJson, lookupTag.toByteArray())
        val contentB64 = Base64.encodeToString(sealed, Base64.NO_WRAP)

        val tags = JSONArray().apply {
            put(JSONArray().put("t").put(lookupTag))
            put(JSONArray().put("d").put(lookupTag))
        }

        return broadcastSignedEvent(
            kind = EVENT_KIND_REPLACEABLE,
            tags = tags,
            content = contentB64,
            sec = sec
        )
    }

    suspend fun lookupPeerByPhoneNumber(rawPhone: String): CryndalInviteToken.ParsedInvite? {
        if (!PhoneDirectoryCrypto.isValidPhoneNumber(rawPhone)) return null
        if (sockets.isEmpty()) return null

        val normalized = PhoneDirectoryCrypto.normalizePhoneNumber(rawPhone)
        val lookupTag = PhoneDirectoryCrypto.computeLookupTag(normalized)
        val subId = "dir-${UUID.randomUUID().toString().take(8)}"
        val deferred = CompletableDeferred<CryndalInviteToken.ParsedInvite?>()
        pendingDirectoryLookups[subId] = normalized to deferred

        val filter = JSONObject().apply {
            put("kinds", JSONArray().put(EVENT_KIND_REPLACEABLE))
            put("#t", JSONArray().put(lookupTag))
            put("limit", 5)
        }
        val reqFrame = JSONArray().put("REQ").put(subId).put(filter).toString()
        sockets.values.forEach { it.send(reqFrame) }

        val result = withTimeoutOrNull(4500L) { deferred.await() }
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

    fun sendSealedTextMessage(
        peerRelayPubHex: String,
        peerIdentityPubB64: String,
        messageId: String,
        text: String,
        timestamp: Long
    ): Boolean {
        if (sockets.isEmpty()) return false
        return sendSealedEvent(
            kind = EVENT_KIND_SIGNAL,
            peerRelayPubHex = peerRelayPubHex,
            peerIdentityPubB64 = peerIdentityPubB64,
            signalType = "E2EE_TEXT",
            publicIp = "",
            publicUdpPort = 0,
            localIp = "",
            localTcpPort = 0,
            messageId = messageId,
            text = text,
            timestamp = timestamp
        )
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
        timestamp: Long = System.currentTimeMillis(),
        extraTagD: String? = null
    ): Boolean {
        val sec = relaySecret32 ?: return false
        val priv = localIdentityPriv ?: return false
        if (peerRelayPubHex.length != 64 || peerIdentityPubB64.isBlank()) return false

        val sharedKey = derivePairwiseRelayKey(priv, peerIdentityPubB64) ?: return false

        val innerJson = JSONObject().apply {
            put("k", signalType)
            put("id", localNodeId)
            put("name", localDisplayName)
            put("idPub", localIdentityPubB64)
            put("rPub", relayPubHex)
            put("pubIp", publicIp)
            put("pubPort", publicUdpPort)
            put("locIp", localIp)
            put("locPort", localTcpPort)
            if (messageId.isNotEmpty()) put("msgId", messageId)
            if (text.isNotEmpty()) put("txt", text)
            put("ts", timestamp)
        }.toString().toByteArray(Charsets.UTF_8)

        val sealedBytes = CryndalCrypto.encryptGcm(sharedKey, innerJson, "cryndal_relay".toByteArray())
        val contentB64 = Base64.encodeToString(sealedBytes, Base64.NO_WRAP)

        val tags = JSONArray().apply {
            put(JSONArray().put("p").put(peerRelayPubHex))
            put(JSONArray().put("t").put("cryndal-p2p"))
            put(JSONArray().put("ecdh").put(localIdentityPubB64))
            if (extraTagD != null) {
                put(JSONArray().put("d").put(extraTagD))
            }
        }

        return broadcastSignedEvent(kind = kind, tags = tags, content = contentB64, sec = sec)
    }

    private fun broadcastSignedEvent(
        kind: Int,
        tags: JSONArray,
        content: String,
        sec: ByteArray
    ): Boolean {
        val createdAt = System.currentTimeMillis() / 1000L
        val serializedForId = JSONArray().apply {
            put(0)
            put(relayPubHex)
            put(createdAt)
            put(kind)
            put(tags)
            put(content)
        }.toString()

        val idBytes = MessageDigest.getInstance("SHA-256").digest(serializedForId.toByteArray(Charsets.UTF_8))
        val idHex = Secp256k1Schnorr.toHex(idBytes)
        val sigBytes = Secp256k1Schnorr.sign(sec, idBytes)
        val sigHex = Secp256k1Schnorr.toHex(sigBytes)

        val eventObj = JSONObject().apply {
            put("id", idHex)
            put("pubkey", relayPubHex)
            put("created_at", createdAt)
            put("kind", kind)
            put("tags", tags)
            put("content", content)
            put("sig", sigHex)
        }
        val frame = JSONArray().put("EVENT").put(eventObj).toString()

        var sent = false
        sockets.values.forEach { ws ->
            if (ws.send(frame)) sent = true
        }
        return sent
    }

    private fun connectRelay(url: String) {
        val req = Request.Builder().url(url).build()
        client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sockets[url] = webSocket
                _connectedRelayCount.value = sockets.size
                subscribeForMe(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch(Dispatchers.IO) {
                    handleRelayFrame(text)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                sockets.remove(url)
                _connectedRelayCount.value = sockets.size
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                sockets.remove(url)
                _connectedRelayCount.value = sockets.size
            }
        })
    }

    private fun subscribeForMe(ws: WebSocket) {
        if (relayPubHex.length != 64) return
        val since = (System.currentTimeMillis() / 1000L) - 3600L
        val filter = JSONObject().apply {
            put("kinds", JSONArray().put(EVENT_KIND_SIGNAL).put(EVENT_KIND_REPLACEABLE))
            put("#p", JSONArray().put(relayPubHex))
            put("since", since)
        }
        val reqMsg = JSONArray().put("REQ").put("cryndal-sub").put(filter).toString()
        ws.send(reqMsg)
    }

    private suspend fun handleRelayFrame(raw: String) {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        if (arr.length() < 3 || arr.optString(0) != "EVENT") return
        val subId = arr.optString(1)
        val ev = arr.optJSONObject(2) ?: return

        // Handle directory lookup responses
        val dirPending = pendingDirectoryLookups[subId]
        if (dirPending != null) {
            val (targetPhone, deferred) = dirPending
            val lookupTag = PhoneDirectoryCrypto.computeLookupTag(targetPhone)
            val dirKey = PhoneDirectoryCrypto.deriveDirectoryKey(targetPhone)
            val encrypted = runCatching { Base64.decode(ev.optString("content"), Base64.NO_WRAP) }.getOrNull()
            if (encrypted != null) {
                val plain = runCatching {
                    CryndalCrypto.decryptGcm(dirKey, encrypted, lookupTag.toByteArray())
                }.getOrNull()
                if (plain != null) {
                    val card = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
                    if (card != null) {
                        deferred.complete(
                            CryndalInviteToken.ParsedInvite(
                                nodeId = card.optString("id").takeIf { it.isNotEmpty() },
                                displayName = card.optString("name").takeIf { it.isNotEmpty() },
                                host = card.optString("host"),
                                port = card.optInt("port", 0),
                                publicIp = card.optString("pubIp").takeIf { it.isNotEmpty() },
                                publicUdpPort = card.optInt("pubPort", 0),
                                identityPubKeyB64 = card.optString("pub").takeIf { it.isNotEmpty() },
                                relayPubHex = card.optString("rPub").takeIf { it.isNotEmpty() }
                            )
                        )
                    }
                }
            }
            return
        }

        val idHex = ev.optString("id")
        if (idHex.isEmpty() || !seenEventIds.add(idHex)) return
        if (seenEventIds.size > 500) seenEventIds.clear()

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

        val encrypted = runCatching { Base64.decode(contentB64, Base64.NO_WRAP) }.getOrNull() ?: return
        val plain = runCatching {
            CryndalCrypto.decryptGcm(sharedKey, encrypted, "cryndal_relay".toByteArray())
        }.getOrNull() ?: return

        val obj = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        val signal = RendezvousSignal(
            kind = obj.optString("k"),
            senderNodeId = obj.optString("id"),
            senderName = obj.optString("name"),
            senderIdentityPubB64 = obj.optString("idPub"),
            senderRelayPubHex = obj.optString("rPub", senderRelayPub),
            publicIp = obj.optString("pubIp"),
            publicUdpPort = obj.optInt("pubPort", 0),
            localIp = obj.optString("locIp"),
            localTcpPort = obj.optInt("locPort", 0),
            messageId = obj.optString("msgId"),
            text = obj.optString("txt"),
            timestamp = obj.optLong("ts", System.currentTimeMillis())
        )
        onSignalReceived(signal)
    }

    private fun derivePairwiseRelayKey(myPriv: PrivateKey, peerPubB64: String): SecretKey? {
        return runCatching {
            val peerPub = CryndalCrypto.decodePublicKey(peerPubB64)
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(myPriv)
            agreement.doPhase(peerPub, true)
            val secret = agreement.generateSecret()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec("cryndal-relay-v2".toByteArray(), "HmacSHA256"))
            val derived = mac.doFinal(secret)
            SecretKeySpec(derived, "AES")
        }.getOrNull()
    }

    fun stop() {
        maintainJob?.cancel()
        maintainJob = null
        sockets.values.forEach { runCatching { it.close(1000, "shutdown") } }
        sockets.clear()
        _connectedRelayCount.value = 0
    }
}
