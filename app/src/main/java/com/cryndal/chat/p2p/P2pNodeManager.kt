/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Base64
import android.util.Log
import com.cryndal.chat.crypto.CryndalCrypto
import com.cryndal.chat.crypto.SessionKeyBundle
import com.cryndal.chat.data.local.DeliveryStatus
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageDao
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.MessageType
import com.cryndal.chat.data.local.PeerDao
import com.cryndal.chat.data.local.PeerEntity
import com.cryndal.chat.data.local.ReactionsHelper
import com.cryndal.chat.data.local.TransferStatus
import com.cryndal.chat.data.local.TransportMode
import com.cryndal.chat.service.CryndalMeshService
import com.cryndal.chat.service.CryndalNotificationHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPair
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class P2pNodeManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val peerDao: PeerDao,
    private val messageDao: MessageDao
) {
    val voiceNotes = VoiceNoteManager(context)
    companion object {
        private const val TAG = "CryndalP2P"
        private const val SERVICE_TYPE = "_cryndal._tcp."
        private const val CHUNK_SIZE = 24 * 1024
        private const val DEFAULT_MESH_TTL = 4
    }

    private data class PeerSession(
        val peerId: String,
        val displayName: String,
        val host: String,
        val tcpPort: Int,
        val remoteUdpPort: Int,
        val transportMode: String,
        val isLoopbackEcho: Boolean,
        val streamOut: DataOutputStream? = null,
        val closeStream: (() -> Unit)? = null,
        val udpAddr: InetSocketAddress? = null,
        val keys: SessionKeyBundle
    )

    private data class PendingUdpHandshake(
        val ephemeral: KeyPair,
        val deferred: CompletableDeferred<String>
    )

    private data class CachedUdpHelloReply(
        val remoteEphemeralPub: String,
        val replyBytes: ByteArray,
        val createdAtMs: Long
    )

    private data class IncomingFileBuffer(
        val fileId: String,
        val peerId: String,
        val fileName: String,
        val mimeType: String,
        val totalSize: Long,
        val expectedSha256: String,
        val totalChunks: Int,
        val tempFile: File,
        val outputStream: FileOutputStream,
        val digest: MessageDigest,
        var receivedChunks: Int = 0
    )

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val sessions = ConcurrentHashMap<String, PeerSession>()
    private val udpSessionsByAddr = ConcurrentHashMap<String, String>()
    private val pendingUdpHandshakes = ConcurrentHashMap<String, PendingUdpHandshake>()
    private val lastUdpHelloReplies = ConcurrentHashMap<String, CachedUdpHelloReply>()
    private val incomingFiles = ConcurrentHashMap<String, IncomingFileBuffer>()
    private val seenMeshPacketIds = ConcurrentHashMap.newKeySet<String>()
    private val processedIncomingMsgIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingDirectAcks = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val lastRelayRetryAt = ConcurrentHashMap<String, Long>()
    private val typingClearJobs = ConcurrentHashMap<String, Job>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkRefreshJob: Job? = null
    private val flushInProgress = AtomicBoolean(false)
    @Volatile
    private var lastNetworkSignature: String = ""
    @Volatile
    private var lastBeaconBroadcastAt: Long = 0L
    @Volatile
    private var lastTypingSentAt: Long = 0L

    val udpTransport = UdpTunnelTransport(
        scope = scope,
        onReliableFrameReceived = { addr, frame -> handleUdpFrame(addr, frame) },
        onVoiceBytesReceived = {}
    )

    val rendezvous = DecentralizedRendezvous(
        scope = scope,
        onSignalReceived = { sig -> handleRendezvousSignal(sig) }
    )

    private val ntfyPush = NtfyPushClient(scope) {
        scope.launch(Dispatchers.IO) {
            if (currentIdentity?.wanRendezvousEnabled == true) {
                rendezvous.ensureConnectedNow(waitMs = 3000L)
                rendezvous.pollStoredEventsNow(force = true)
            }
        }
    }

    val bluetoothMesh = BluetoothMeshEngine(
        context = context,
        scope = scope,
        onIncomingSocket = { btAddress, input, out, closeFn ->
            handleIncomingStreamSocket(
                remoteHost = btAddress,
                remotePort = 0,
                input = input,
                out = out,
                closeFn = closeFn,
                transportMode = TransportMode.BLUETOOTH_MESH,
                bluetoothAddress = btAddress
            )
        }
    )

    private var currentIdentity: LocalNodeIdentity? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var wanMaintainJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val pendingNsdQueue = ArrayDeque<NsdServiceInfo>()
    private var isResolvingNsd = false
    private var pendingWifiDirectResult: ((Result<String>) -> Unit)? = null

    val wifiDirectMesh = WifiDirectMeshEngine(
        context = context,
        onGroupConnected = { ownerIp, isGroupOwner, knownPort ->
            val cb = pendingWifiDirectResult
            if (!isGroupOwner && knownPort != null && knownPort > 0) {
                pendingWifiDirectResult = null
                connectOverWifiDirectTcp(ownerIp, knownPort) { res -> cb?.invoke(res) }
            } else if (isGroupOwner && cb != null) {
                scope.launch(Dispatchers.IO) {
                    delay(4500)
                    pendingWifiDirectResult?.let { stillWaiting ->
                        pendingWifiDirectResult = null
                        stillWaiting(Result.failure(IllegalStateException("Wi-Fi Direct group formed. Tap Pair again if chat didn't open.")))
                    }
                }
            }
        }
    )

    private val _nodeStatus = MutableStateFlow(NodeStatus())
    val nodeStatus: StateFlow<NodeStatus> = _nodeStatus.asStateFlow()

    private val _mdnsPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    private val _discoveredPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = _discoveredPeers.asStateFlow()

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    private val _typingPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val typingPeerIds: StateFlow<Set<String>> = _typingPeerIds.asStateFlow()

    private val _feedback = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val feedback: SharedFlow<String> = _feedback.asSharedFlow()

    val vaultDir: File by lazy {
        File(context.filesDir, "cryndal_vault").apply { mkdirs() }
    }

    init {
        scope.launch {
            rendezvous.connectedRelayCount.collect { count ->
                _nodeStatus.update { it.copy(relayCount = count) }
                if (count > 0) {
                    flushAllQueuedMessages()
                }
            }
        }
        scope.launch {
            bluetoothMesh.isActiveFlow.collect { active ->
                _nodeStatus.update { it.copy(bluetoothActive = active) }
            }
        }
        scope.launch {
            wifiDirectMesh.isActiveFlow.collect { active ->
                _nodeStatus.update { it.copy(wifiDirectActive = active) }
            }
        }
        scope.launch {
            combine(
                _mdnsPeers,
                bluetoothMesh.discoveredPeers,
                wifiDirectMesh.discoveredPeers
            ) { mdns, bt, wd ->
                (mdns + wd + bt).distinctBy { "${it.transport}:${it.peerId}:${it.host}" }
            }.collect { combined ->
                _discoveredPeers.value = combined
            }
        }
        registerNetworkChangeMonitor()
    }

    private fun registerNetworkChangeMonitor() {
        if (networkCallback != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val sig = buildNetworkSignature(network, connectivityManager.getNetworkCapabilities(network))
                if (sig != lastNetworkSignature) {
                    lastNetworkSignature = sig
                    scheduleNetworkHandoffRefresh(networkChanged = true)
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val sig = buildNetworkSignature(network, caps)
                if (sig != lastNetworkSignature) {
                    lastNetworkSignature = sig
                    scheduleNetworkHandoffRefresh(networkChanged = true)
                }
            }

            override fun onLost(network: Network) {
                lastNetworkSignature = "lost:${network.networkHandle}"
                scheduleNetworkHandoffRefresh(networkChanged = true)
            }
        }
        val registeredDefault = runCatching {
            connectivityManager.registerDefaultNetworkCallback(cb)
            networkCallback = cb
            true
        }.getOrDefault(false)
        if (!registeredDefault) {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            runCatching {
                connectivityManager.registerNetworkCallback(req, cb)
                networkCallback = cb
            }
        }
    }

    private fun buildNetworkSignature(network: Network, caps: NetworkCapabilities?): String {
        val transports = buildString {
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) append("W")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) append("C")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) append("E")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) append("V")
        }
        return "${network.networkHandle}:$transports"
    }

    private fun evictStaleIpSessions() {
        var evicted = false
        sessions.values.toList().forEach { s ->
            if (!s.isLoopbackEcho && (s.transportMode == TransportMode.LAN_TCP || s.transportMode == TransportMode.WAN_TCP || s.transportMode == TransportMode.WAN_UDP)) {
                sessions.remove(s.peerId, s)
                s.closeStream?.invoke()
                evicted = true
            }
        }
        udpSessionsByAddr.clear()
        if (evicted) {
            updateConnectedState()
        }
    }

    private fun scheduleNetworkHandoffRefresh(networkChanged: Boolean = true) {
        if (networkChanged) {
            // Immediately close half-open IP sessions so queued sends do not vanish into dead buffers
            evictStaleIpSessions()
        }
        networkRefreshJob?.cancel()
        networkRefreshJob = scope.launch(Dispatchers.IO) {
            delay(850)
            val id = currentIdentity ?: return@launch
            if (!id.isInitialized) return@launch

            val newLocalIps = enumerateLocalIpv4Addresses()
            _nodeStatus.update { it.copy(localAddresses = newLocalIps) }
            val port = _nodeStatus.value.tcpPort
            if (port > 0) {
                unregisterNsd()
                registerNsd(id, port)
                if (id.autoDiscovery) {
                    stopDiscovery()
                    startDiscovery()
                }
            }

            val (_, stun) = udpTransport.rebindAndDiscoverStun()
            if (stun != null) {
                _nodeStatus.update {
                    it.copy(
                        publicIp = stun.publicIp,
                        publicUdpPort = stun.publicPort,
                        natType = stun.natType
                    )
                }
            }
            if (id.wanRendezvousEnabled) {
                val st = _nodeStatus.value
                rendezvous.updateNetworkSnapshot(
                    publicIp = st.publicIp,
                    publicUdpPort = st.publicUdpPort,
                    localIp = st.localAddresses.firstOrNull().orEmpty(),
                    localTcpPort = st.tcpPort
                )
                rendezvous.forceReconnectRelays()
                publishPhoneCardIfConfigured()
                rendezvous.ensureConnectedNow(waitMs = 3500L)
                rendezvous.pollStoredEventsNow()
            }
            flushAllQueuedMessages(forceRetryUnacked = true)

            // Secondary stabilization pass for slower Cellular / dual-SIM handoffs
            delay(2800)
            if (id.wanRendezvousEnabled) {
                if (rendezvous.connectedRelayCount.value == 0) {
                    rendezvous.forceReconnectRelays()
                    rendezvous.ensureConnectedNow(waitMs = 3000L)
                }
                rendezvous.pollStoredEventsNow()
            }
            flushAllQueuedMessages(forceRetryUnacked = true)
        }
    }

    fun startNode(identity: LocalNodeIdentity) {
        if (!identity.isInitialized) return
        val identityChanged = currentIdentity?.nodeId != identity.nodeId ||
            currentIdentity?.displayName != identity.displayName ||
            currentIdentity?.phoneNumber != identity.phoneNumber ||
            currentIdentity?.bio != identity.bio ||
            currentIdentity?.avatarB64 != identity.avatarB64 ||
            currentIdentity?.ntfyTopic != identity.ntfyTopic ||
            currentIdentity?.ntfyEnabled != identity.ntfyEnabled ||
            currentIdentity?.customRelays != identity.customRelays
        currentIdentity = identity

        scope.launch(Dispatchers.IO) {
            runCatching { messageDao.deleteExpiredMessages(System.currentTimeMillis()) }
        }

        if (identity.backgroundServiceEnabled) {
            CryndalMeshService.start(context)
        } else {
            CryndalMeshService.stop(context)
        }

        if (serverSocket == null || serverSocket?.isClosed == true) {
            startNetworkListeners(identity)
        } else if (identityChanged) {
            unregisterNsd()
            registerNsd(identity, _nodeStatus.value.tcpPort)
            broadcastProfileSyncToSessions(identity)
        }

        if (identity.autoDiscovery && discoveryListener == null) {
            startDiscovery()
        } else if (!identity.autoDiscovery && discoveryListener != null) {
            stopDiscovery()
        }

        if (identity.offlineMeshEnabled) {
            bluetoothMesh.start(identity.nodeId, identity.displayName)
            wifiDirectMesh.start(identity.nodeId, identity.displayName, _nodeStatus.value.tcpPort)
        } else {
            bluetoothMesh.stop()
            wifiDirectMesh.stop()
        }

        if (identity.wanRendezvousEnabled) {
            rendezvous.start(
                nodeId = identity.nodeId,
                displayName = identity.displayName,
                phoneNumber = identity.phoneNumber,
                bio = identity.bio,
                avatarB64 = identity.avatarB64,
                identityPrivB64 = identity.privateKeyB64,
                identityPubB64 = identity.publicKeyB64,
                ntfyTopic = if (identity.ntfyEnabled) identity.ntfyTopic else "",
                customRelaysRaw = identity.customRelays
            )
            if (identityChanged) {
                publishPhoneCardIfConfigured()
            }
        } else {
            rendezvous.stop()
        }

        if (identity.ntfyEnabled && identity.wanRendezvousEnabled && identity.ntfyTopic.isNotBlank()) {
            ntfyPush.startSubscription(identity.ntfyServerUrl, identity.ntfyTopic)
            _nodeStatus.update { it.copy(ntfyActive = true) }
        } else {
            ntfyPush.stop()
            _nodeStatus.update { it.copy(ntfyActive = false) }
        }
    }

    fun getActiveRelays(): List<String> = rendezvous.getActiveRelays()

    fun getStorageCacheSizeBytes(): Long {
        val vaultBytes = vaultDir.listFiles()?.sumOf { it.length() } ?: 0L
        val voiceDir = File(context.filesDir, "cryndal_voice_notes")
        val voiceBytes = voiceDir.listFiles()?.sumOf { it.length() } ?: 0L
        return vaultBytes + voiceBytes
    }

    fun clearMediaCache(): Long {
        var cleared = 0L
        vaultDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                cleared += file.length()
                file.delete()
            }
        }
        val voiceDir = File(context.filesDir, "cryndal_voice_notes")
        voiceDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                cleared += file.length()
                file.delete()
            }
        }
        return cleared
    }

    fun startOfflineMeshAfterPermissionGrant() {
        val id = currentIdentity ?: return
        if (id.offlineMeshEnabled) {
            bluetoothMesh.start(id.nodeId, id.displayName)
            wifiDirectMesh.start(id.nodeId, id.displayName, _nodeStatus.value.tcpPort)
        }
    }

    private fun startNetworkListeners(identity: LocalNodeIdentity) {
        acceptJob?.cancel()
        acceptJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val (localUdpPort, stun) = udpTransport.startAndDiscoverStun()
                val srv = ServerSocket(0)
                serverSocket = srv
                val localIps = enumerateLocalIpv4Addresses()

                _nodeStatus.update {
                    it.copy(
                        isListening = true,
                        tcpPort = srv.localPort,
                        udpPort = localUdpPort,
                        localAddresses = localIps,
                        publicIp = stun?.publicIp.orEmpty(),
                        publicUdpPort = stun?.publicPort ?: 0,
                        natType = stun?.natType ?: NatType.UNKNOWN,
                        statusMessage = if (stun != null) {
                            "WAN ${stun.publicIp}:${stun.publicPort}"
                        } else {
                            "LAN :${srv.localPort}"
                        }
                    )
                }
                registerNsd(identity, srv.localPort)
                if (identity.offlineMeshEnabled) {
                    wifiDirectMesh.start(identity.nodeId, identity.displayName, srv.localPort)
                }
                publishPhoneCardIfConfigured()

                val primaryLocal = localIps.firstOrNull().orEmpty()
                if (primaryLocal.isNotEmpty()) {
                    launch(Dispatchers.IO) {
                        val mapped = UpnpPortMapper.tryMapPort(primaryLocal, srv.localPort, "TCP")
                        if (mapped != null) {
                            _nodeStatus.update { it.copy(upnpMappedPort = mapped) }
                        }
                    }
                }

                startWanBeaconLoop()

                while (isActive && !srv.isClosed) {
                    val client = runCatching { srv.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) {
                        val host = client.inetAddress?.hostAddress ?: "127.0.0.1"
                        handleIncomingStreamSocket(
                            remoteHost = host,
                            remotePort = client.port,
                            input = DataInputStream(client.getInputStream()),
                            out = DataOutputStream(client.getOutputStream()),
                            closeFn = { runCatching { client.close() } },
                            transportMode = TransportMode.LAN_TCP
                        )
                    }
                }
            }.onFailure { err ->
                Log.e(TAG, "Server error", err)
                _nodeStatus.update {
                    it.copy(isListening = false, statusMessage = "Listener offline: ${err.message}")
                }
            }
        }
    }

    private fun publishPhoneCardIfConfigured() {
        val id = currentIdentity ?: return
        if (!id.wanRendezvousEnabled || id.phoneNumber.isBlank()) return
        val st = _nodeStatus.value
        scope.launch(Dispatchers.IO) {
            delay(1500)
            rendezvous.publishPhoneDirectoryCard(
                phoneNumber = id.phoneNumber,
                publicIp = st.publicIp,
                publicUdpPort = st.publicUdpPort,
                localIp = st.localAddresses.firstOrNull().orEmpty(),
                localTcpPort = st.tcpPort
            )
        }
    }

    private fun startWanBeaconLoop() {
        wanMaintainJob?.cancel()
        wanMaintainJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(7_000)
                val id = currentIdentity ?: continue
                flushAllQueuedMessages(forceRetryUnacked = false)
                if (!id.wanRendezvousEnabled) continue
                val now = System.currentTimeMillis()
                if (now - lastBeaconBroadcastAt < 55_000L) continue
                lastBeaconBroadcastAt = now

                val st = _nodeStatus.value
                rendezvous.updateNetworkSnapshot(
                    publicIp = st.publicIp,
                    publicUdpPort = st.publicUdpPort,
                    localIp = st.localAddresses.firstOrNull().orEmpty(),
                    localTcpPort = st.tcpPort
                )
                if (id.phoneNumber.isNotBlank()) {
                    rendezvous.publishPhoneDirectoryCard(
                        phoneNumber = id.phoneNumber,
                        publicIp = st.publicIp,
                        publicUdpPort = st.publicUdpPort,
                        localIp = st.localAddresses.firstOrNull().orEmpty(),
                        localTcpPort = st.tcpPort
                    )
                }
                val peers = runCatching { peerDao.observeAllPeers().first() }.getOrDefault(emptyList())
                peers.filter { !it.isLoopback && it.relayPubHex.length == 64 }.forEach { peer ->
                    rendezvous.sendEncryptedBeacon(
                        peerRelayPubHex = peer.relayPubHex,
                        peerIdentityPubB64 = peer.identityPublicKey,
                        publicIp = st.publicIp,
                        publicUdpPort = st.publicUdpPort,
                        localIp = st.localAddresses.firstOrNull().orEmpty(),
                        localTcpPort = st.tcpPort
                    )
                }
            }
        }
    }

    fun refreshNetworkDiagnostics() {
        scheduleNetworkHandoffRefresh(networkChanged = false)
        scope.launch(Dispatchers.IO) {
            startOfflineMeshAfterPermissionGrant()
        }
    }

    fun onChatOpened(peerId: String) {
        scope.launch(Dispatchers.IO) {
            runCatching { messageDao.deleteExpiredMessages(System.currentTimeMillis()) }
            if (currentIdentity?.wanRendezvousEnabled == true) {
                rendezvous.pollStoredEventsNow()
            }
            sendSeenReceipt(peerId, System.currentTimeMillis())
            flushQueuedMessages(peerId, forceRetryUnacked = true)
        }
    }

    fun startDiscovery() {
        if (discoveryListener != null) return
        runCatching {
            multicastLock = wifiManager.createMulticastLock("cryndal_mdns_lock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _nodeStatus.update { it.copy(isDiscovering = true) }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.trimEnd('.') != SERVICE_TYPE.trimEnd('.')) return
                val myNodeId = currentIdentity?.nodeId.orEmpty()
                if (myNodeId.isNotEmpty() && serviceInfo.serviceName.contains(myNodeId)) return
                enqueueNsdResolve(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _mdnsPeers.update { list -> list.filterNot { it.serviceName == serviceInfo.serviceName } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _nodeStatus.update { it.copy(isDiscovering = false) }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _nodeStatus.update { it.copy(isDiscovering = false) }
                runCatching { nsdManager.stopServiceDiscovery(this) }
                discoveryListener = null
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _nodeStatus.update { it.copy(isDiscovering = false) }
            }
        }
        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            discoveryListener = null
            _nodeStatus.update { it.copy(isDiscovering = false) }
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        synchronized(pendingNsdQueue) {
            pendingNsdQueue.clear()
            isResolvingNsd = false
        }
        runCatching { multicastLock?.release() }
        multicastLock = null
        _nodeStatus.update { it.copy(isDiscovering = false) }
    }

    private fun enqueueNsdResolve(serviceInfo: NsdServiceInfo) {
        synchronized(pendingNsdQueue) {
            if (pendingNsdQueue.none { it.serviceName == serviceInfo.serviceName }) {
                pendingNsdQueue.addLast(serviceInfo)
            }
            if (!isResolvingNsd) {
                isResolvingNsd = true
                val next = pendingNsdQueue.removeFirstOrNull()
                if (next != null) {
                    resolveNextService(next)
                } else {
                    isResolvingNsd = false
                }
            }
        }
    }

    private fun resolveNextService(serviceInfo: NsdServiceInfo) {
        @Suppress("DEPRECATION")
        nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                advanceNsdQueue()
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val attrIp = runCatching {
                    info.attributes["ip"]?.let { String(it, Charsets.UTF_8) }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                val rawHost = info.host?.hostAddress
                val host = when {
                    rawHost != null && !rawHost.contains(":") -> rawHost
                    attrIp != null -> attrIp
                    else -> rawHost
                }
                val port = info.port
                if (host != null && port > 0) {
                    val parsed = parseServiceName(info.serviceName)
                    if (parsed.first != currentIdentity?.nodeId) {
                        val peer = DiscoveredPeer(
                            serviceName = info.serviceName,
                            peerId = parsed.first,
                            displayName = parsed.second,
                            host = host,
                            port = port,
                            transport = DiscoveryTransport.MDNS_WIFI
                        )
                        _mdnsPeers.update { current ->
                            current.filterNot {
                                it.peerId == peer.peerId || (it.host == peer.host && it.port == peer.port)
                            } + peer
                        }
                    }
                }
                advanceNsdQueue()
            }
        })
    }

    private fun advanceNsdQueue() {
        synchronized(pendingNsdQueue) {
            val next = pendingNsdQueue.removeFirstOrNull()
            if (next != null) {
                resolveNextService(next)
            } else {
                isResolvingNsd = false
            }
        }
    }

    private fun registerNsd(identity: LocalNodeIdentity, port: Int) {
        if (port <= 0) return
        val safeName = identity.displayName.replace("|", "_").take(20)
        val primaryIp = enumerateLocalIpv4Addresses().firstOrNull()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "Cryndal|${identity.nodeId}|$safeName"
            serviceType = SERVICE_TYPE
            setPort(port)
            if (primaryIp != null) {
                runCatching { setAttribute("ip", primaryIp) }
            }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterNsd() {
        registrationListener?.let { listener ->
            runCatching { nsdManager.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun connectByPhoneNumber(phone: String, onResult: (Result<String>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val invite = rendezvous.lookupPeerByPhoneNumber(phone)
            if (invite == null) {
                onResult(Result.failure(IllegalStateException("No Cryndal user found for $phone. Both phones need internet on & friend must open Cryndal with their phone number saved once.")))
                return@launch
            }
            connectUsingInvite(invite, knownPhone = phone, onResult = onResult)
        }
    }

    fun connectDiscoveredPeer(peer: DiscoveredPeer, onResult: (Result<String>) -> Unit) {
        when (peer.transport) {
            DiscoveryTransport.MDNS_WIFI -> connectToPeer(peer.host, peer.port, onResult = onResult)
            DiscoveryTransport.BLUETOOTH_MESH -> connectOverBluetooth(peer.bluetoothAddress, onResult)
            DiscoveryTransport.WIFI_DIRECT -> {
                if (peer.port > 0 && peer.host.contains(".")) {
                    connectOverWifiDirectTcp(peer.host, peer.port, onResult)
                } else {
                    pendingWifiDirectResult = onResult
                    wifiDirectMesh.connectToDevice(peer.wifiDirectAddress) { res ->
                        res.onFailure { err ->
                            pendingWifiDirectResult = null
                            onResult(Result.failure(err))
                        }
                    }
                }
            }
        }
    }

    fun connectOverBluetooth(address: String, onResult: (Result<String>) -> Unit = {}) {
        val identity = currentIdentity ?: run {
            onResult(Result.failure(IllegalStateException("Node not initialized")))
            return
        }
        scope.launch(Dispatchers.IO) {
            bluetoothMesh.connectOutbound(address) { input, out, closeFn ->
                val peerId = performStreamHandshake(
                    remoteHost = address,
                    remotePort = 0,
                    input = input,
                    out = out,
                    closeFn = closeFn,
                    identity = identity,
                    isLoopbackClient = false,
                    isLoopbackServerEcho = false,
                    transportMode = TransportMode.BLUETOOTH_MESH,
                    bluetoothAddress = address
                )
                onResult(Result.success(peerId))
            }.onFailure { err ->
                onResult(Result.failure(err))
            }
        }
    }

    private fun connectOverWifiDirectTcp(host: String, port: Int, onResult: (Result<String>) -> Unit = {}) {
        val identity = currentIdentity ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val socket = Socket()
                socket.connect(InetSocketAddress(host, port), 5000)
                val peerId = performStreamHandshake(
                    remoteHost = host,
                    remotePort = port,
                    input = DataInputStream(socket.getInputStream()),
                    out = DataOutputStream(socket.getOutputStream()),
                    closeFn = { runCatching { socket.close() } },
                    identity = identity,
                    isLoopbackClient = false,
                    isLoopbackServerEcho = false,
                    transportMode = TransportMode.WIFI_DIRECT
                )
                onResult(Result.success(peerId))
            }.onFailure {
                onResult(Result.failure(it))
            }
        }
    }

    fun reconnectSavedPeerNow(peer: PeerEntity, onResult: (Result<String>) -> Unit = {}) {
        val identity = currentIdentity ?: run {
            onResult(Result.failure(IllegalStateException("Profile not ready")))
            return
        }
        scope.launch(Dispatchers.IO) {
            // Fast path if Bluetooth-only peer with no IP/Relay handles
            if (peer.bluetoothAddress.isNotEmpty() && peer.lastIp.isEmpty() && peer.publicIp.isEmpty() && peer.relayPubHex.isEmpty()) {
                bluetoothMesh.connectOutbound(peer.bluetoothAddress) { input, out, closeFn ->
                    val peerId = performStreamHandshake(
                        remoteHost = peer.bluetoothAddress,
                        remotePort = 0,
                        input = input,
                        out = out,
                        closeFn = closeFn,
                        identity = identity,
                        isLoopbackClient = false,
                        isLoopbackServerEcho = false,
                        transportMode = TransportMode.BLUETOOTH_MESH,
                        bluetoothAddress = peer.bluetoothAddress
                    )
                    onResult(Result.success("Connected via Bluetooth!"))
                }.onFailure { err ->
                    onResult(Result.failure(err))
                }
                return@launch
            }

            // Always ensure relays + STUN + pending messages are refreshed cleanly
            if (identity.wanRendezvousEnabled) {
                if (rendezvous.connectedRelayCount.value == 0) {
                    rendezvous.forceReconnectRelays()
                    rendezvous.ensureConnectedNow(waitMs = 3000L)
                }
                rendezvous.pollStoredEventsNow()
            }

            val updatedInvite = if (peer.phoneNumber.isNotBlank() && identity.wanRendezvousEnabled) {
                rendezvous.lookupPeerByPhoneNumber(peer.phoneNumber)
            } else null

            val host = updatedInvite?.host?.ifEmpty { peer.lastIp } ?: peer.lastIp
            val port = updatedInvite?.port?.takeIf { it > 0 } ?: peer.lastPort
            val pubIp = updatedInvite?.publicIp?.ifEmpty { peer.publicIp } ?: peer.publicIp
            val pubUdp = updatedInvite?.publicUdpPort?.takeIf { it > 0 } ?: peer.publicUdpPort
            val relayPub = updatedInvite?.relayPubHex?.ifEmpty { peer.relayPubHex } ?: peer.relayPubHex
            val idPub = updatedInvite?.identityPubKeyB64?.ifEmpty { peer.identityPublicKey } ?: peer.identityPublicKey

            val st = _nodeStatus.value
            if (relayPub.length == 64 && idPub.isNotEmpty() && identity.wanRendezvousEnabled) {
                rendezvous.sendPunchRequest(
                    peerRelayPubHex = relayPub,
                    peerIdentityPubB64 = idPub,
                    publicIp = st.publicIp,
                    publicUdpPort = st.publicUdpPort,
                    localIp = st.localAddresses.firstOrNull().orEmpty(),
                    localTcpPort = st.tcpPort
                )
            }

            // Try LAN TCP, WAN TCP, and UDP punch concurrently (bounded ~3.2s instead of 14s serial)
            val directConnected = coroutineScope {
                val lanJob = if (host.isNotEmpty() && port > 0) {
                    async {
                        runCatching {
                            val socket = Socket()
                            socket.connect(InetSocketAddress(host, port), 1800)
                            performStreamHandshake(
                                remoteHost = host,
                                remotePort = port,
                                input = DataInputStream(socket.getInputStream()),
                                out = DataOutputStream(socket.getOutputStream()),
                                closeFn = { runCatching { socket.close() } },
                                identity = identity,
                                isLoopbackClient = false,
                                isLoopbackServerEcho = false,
                                transportMode = TransportMode.LAN_TCP,
                                knownRelayPub = relayPub,
                                knownPhone = peer.phoneNumber
                            )
                        }.isSuccess
                    }
                } else null

                val wanTcpJob = if (pubIp.isNotEmpty() && port > 0 && pubIp != host) {
                    async {
                        runCatching {
                            val socket = Socket()
                            socket.connect(InetSocketAddress(pubIp, port), 1800)
                            performStreamHandshake(
                                remoteHost = pubIp,
                                remotePort = port,
                                input = DataInputStream(socket.getInputStream()),
                                out = DataOutputStream(socket.getOutputStream()),
                                closeFn = { runCatching { socket.close() } },
                                identity = identity,
                                isLoopbackClient = false,
                                isLoopbackServerEcho = false,
                                transportMode = TransportMode.WAN_TCP,
                                knownRelayPub = relayPub,
                                knownPhone = peer.phoneNumber
                            )
                        }.isSuccess
                    }
                } else null

                val udpJob = if (pubIp.isNotEmpty() && pubUdp > 0) {
                    async {
                        val punched = udpTransport.punchHole(pubIp, pubUdp, timeoutMs = 2800L)
                        if (punched != null) {
                            performUdpHandshake(
                                remoteAddr = punched,
                                identity = identity,
                                knownRelayPub = relayPub,
                                knownPhone = peer.phoneNumber
                            ).isSuccess
                        } else false
                    }
                } else null

                val l = lanJob?.await() ?: false
                val w = wanTcpJob?.await() ?: false
                val u = udpJob?.await() ?: false
                l || w || u || sessions.containsKey(peer.peerId)
            }

            flushQueuedMessages(peer.peerId, forceRetryUnacked = true)

            if (directConnected || sessions.containsKey(peer.peerId)) {
                onResult(Result.success("Connected directly!"))
            } else if (identity.wanRendezvousEnabled && rendezvous.connectedRelayCount.value > 0 && relayPub.length == 64) {
                onResult(Result.success("Relay active · Messages synced"))
            } else {
                onResult(Result.failure(IllegalStateException("No connection available. Check Wi-Fi or Mobile Data.")))
            }
        }
    }

    fun connectUsingInvite(
        invite: CryndalInviteToken.ParsedInvite,
        knownPhone: String = "",
        onResult: (Result<String>) -> Unit = {}
    ) {
        val identity = currentIdentity ?: run {
            onResult(Result.failure(IllegalStateException("Node not initialized")))
            return
        }
        scope.launch(Dispatchers.IO) {
            var activeInvite = invite
            if (activeInvite.host.isNotEmpty() && activeInvite.port > 0) {
                val lanResult = runCatching {
                    val socket = Socket()
                    socket.connect(InetSocketAddress(activeInvite.host, activeInvite.port), 2200)
                    performStreamHandshake(
                        remoteHost = activeInvite.host,
                        remotePort = activeInvite.port,
                        input = DataInputStream(socket.getInputStream()),
                        out = DataOutputStream(socket.getOutputStream()),
                        closeFn = { runCatching { socket.close() } },
                        identity = identity,
                        isLoopbackClient = false,
                        isLoopbackServerEcho = false,
                        transportMode = TransportMode.LAN_TCP,
                        knownRelayPub = activeInvite.relayPubHex.orEmpty(),
                        knownPhone = knownPhone
                    )
                }
                if (lanResult.isSuccess) {
                    onResult(lanResult)
                    return@launch
                }
            }

            // Refresh peer's latest IP/UDP card automatically if they moved to a different network/city
            if (knownPhone.isNotBlank() && identity.wanRendezvousEnabled) {
                rendezvous.lookupPeerByPhoneNumber(knownPhone)?.let { refreshed ->
                    if (!refreshed.publicIp.isNullOrEmpty() || refreshed.port > 0) {
                        activeInvite = refreshed.copy(
                            relayPubHex = refreshed.relayPubHex ?: activeInvite.relayPubHex,
                            identityPubKeyB64 = refreshed.identityPubKeyB64 ?: activeInvite.identityPubKeyB64
                        )
                    }
                }
            }

            val st = _nodeStatus.value
            if (!activeInvite.relayPubHex.isNullOrEmpty() && !activeInvite.identityPubKeyB64.isNullOrEmpty() && identity.wanRendezvousEnabled) {
                rendezvous.sendPunchRequest(
                    peerRelayPubHex = activeInvite.relayPubHex!!,
                    peerIdentityPubB64 = activeInvite.identityPubKeyB64!!,
                    publicIp = st.publicIp,
                    publicUdpPort = st.publicUdpPort,
                    localIp = st.localAddresses.firstOrNull().orEmpty(),
                    localTcpPort = st.tcpPort
                )
            }

            if (!activeInvite.publicIp.isNullOrEmpty() && activeInvite.port > 0 && activeInvite.publicIp != activeInvite.host) {
                val wanTcp = runCatching {
                    val socket = Socket()
                    socket.connect(InetSocketAddress(activeInvite.publicIp, activeInvite.port), 2200)
                    performStreamHandshake(
                        remoteHost = activeInvite.publicIp!!,
                        remotePort = activeInvite.port,
                        input = DataInputStream(socket.getInputStream()),
                        out = DataOutputStream(socket.getOutputStream()),
                        closeFn = { runCatching { socket.close() } },
                        identity = identity,
                        isLoopbackClient = false,
                        isLoopbackServerEcho = false,
                        transportMode = TransportMode.WAN_TCP,
                        knownRelayPub = activeInvite.relayPubHex.orEmpty(),
                        knownPhone = knownPhone
                    )
                }
                if (wanTcp.isSuccess) {
                    onResult(wanTcp)
                    return@launch
                }
            }

            if (!activeInvite.publicIp.isNullOrEmpty() && activeInvite.publicUdpPort > 0) {
                val punchedAddr = udpTransport.punchHole(activeInvite.publicIp!!, activeInvite.publicUdpPort, timeoutMs = 4200L)
                if (punchedAddr != null) {
                    val udpRes = performUdpHandshake(
                        remoteAddr = punchedAddr,
                        identity = identity,
                        knownRelayPub = activeInvite.relayPubHex.orEmpty(),
                        knownPhone = knownPhone
                    )
                    if (udpRes.isSuccess) {
                        onResult(udpRes)
                        return@launch
                    }
                }
            }

            if (!activeInvite.nodeId.isNullOrEmpty() && !activeInvite.identityPubKeyB64.isNullOrEmpty() && !activeInvite.relayPubHex.isNullOrEmpty()) {
                val fingerprint = CryndalCrypto.computeCombinedSafetyNumber(
                    identity.publicKeyB64,
                    activeInvite.identityPubKeyB64!!
                )
                val existingPeer = peerDao.getPeer(activeInvite.nodeId!!)
                peerDao.upsertPeer(
                    PeerEntity(
                        peerId = activeInvite.nodeId!!,
                        displayName = activeInvite.displayName ?: existingPeer?.displayName ?: "Cryndal Friend",
                        phoneNumber = knownPhone.ifEmpty { existingPeer?.phoneNumber.orEmpty() },
                        bio = activeInvite.bio.ifEmpty { existingPeer?.bio.orEmpty() },
                        avatarB64 = activeInvite.avatarB64.ifEmpty { existingPeer?.avatarB64.orEmpty() },
                        identityPublicKey = activeInvite.identityPubKeyB64!!,
                        fingerprint = fingerprint,
                        lastIp = activeInvite.host,
                        lastPort = activeInvite.port,
                        publicIp = activeInvite.publicIp.orEmpty(),
                        publicUdpPort = activeInvite.publicUdpPort,
                        relayPubHex = activeInvite.relayPubHex!!,
                        transportMode = TransportMode.RELAY_E2EE,
                        isVerified = existingPeer?.isVerified ?: false,
                        unreadCount = existingPeer?.unreadCount ?: 0,
                        lastMessagePreview = existingPeer?.lastMessagePreview
                            ?: activeInvite.bio.ifEmpty { "Ready to chat (Offline & Online)" },
                        lastMessageTime = existingPeer?.lastMessageTime ?: System.currentTimeMillis(),
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
                if (identity.wanRendezvousEnabled) {
                    rendezvous.sendEncryptedBeacon(
                        peerRelayPubHex = activeInvite.relayPubHex!!,
                        peerIdentityPubB64 = activeInvite.identityPubKeyB64!!,
                        publicIp = st.publicIp,
                        publicUdpPort = st.publicUdpPort,
                        localIp = st.localAddresses.firstOrNull().orEmpty(),
                        localTcpPort = st.tcpPort
                    )
                }
                onResult(Result.success(activeInvite.nodeId!!))
                return@launch
            }

            onResult(Result.failure(IllegalStateException("Peer unreachable over LAN, Offline Mesh, STUN UDP punch, or Relay")))
        }
    }

    fun connectToPeer(host: String, port: Int, isLoopbackTest: Boolean = false, onResult: (Result<String>) -> Unit = {}) {
        val identity = currentIdentity ?: run {
            onResult(Result.failure(IllegalStateException("Node not initialized")))
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                val socket = Socket()
                socket.connect(InetSocketAddress(host, port), 5000)
                val peerId = performStreamHandshake(
                    remoteHost = host,
                    remotePort = port,
                    input = DataInputStream(socket.getInputStream()),
                    out = DataOutputStream(socket.getOutputStream()),
                    closeFn = { runCatching { socket.close() } },
                    identity = identity,
                    isLoopbackClient = isLoopbackTest,
                    isLoopbackServerEcho = false,
                    transportMode = TransportMode.LAN_TCP
                )
                onResult(Result.success(peerId))
            }.onFailure { err ->
                onResult(Result.failure(err))
            }
        }
    }

    fun startLoopbackSelfTest(onResult: (Result<String>) -> Unit = {}) {
        val port = _nodeStatus.value.tcpPort
        if (port <= 0) {
            onResult(Result.failure(IllegalStateException("Local P2P port not ready yet")))
            return
        }
        connectToPeer(host = "127.0.0.1", port = port, isLoopbackTest = true, onResult = onResult)
    }

    private suspend fun handleIncomingStreamSocket(
        remoteHost: String,
        remotePort: Int,
        input: DataInputStream,
        out: DataOutputStream,
        closeFn: () -> Unit,
        transportMode: String,
        bluetoothAddress: String = ""
    ) {
        val identity = currentIdentity ?: run {
            closeFn()
            return
        }
        runCatching {
            performStreamHandshake(
                remoteHost = remoteHost,
                remotePort = remotePort,
                input = input,
                out = out,
                closeFn = closeFn,
                identity = identity,
                isLoopbackClient = false,
                isLoopbackServerEcho = true,
                transportMode = transportMode,
                bluetoothAddress = bluetoothAddress
            )
        }.onFailure {
            closeFn()
        }
    }

    private suspend fun performStreamHandshake(
        remoteHost: String,
        remotePort: Int,
        input: DataInputStream,
        out: DataOutputStream,
        closeFn: () -> Unit,
        identity: LocalNodeIdentity,
        isLoopbackClient: Boolean,
        isLoopbackServerEcho: Boolean,
        transportMode: String,
        knownRelayPub: String = "",
        knownPhone: String = "",
        bluetoothAddress: String = ""
    ): String {
        val ephemeral = CryndalCrypto.generateEcKeyPair()
        val ephemeralPubB64 = CryndalCrypto.encodePublicKey(ephemeral.public)

        var remoteHello: JSONObject? = null
        if (isLoopbackServerEcho) {
            val firstFrame = P2pFraming.readFrame(input)
                ?: throw IllegalStateException("Peer closed before HELLO")
            if (firstFrame.type != PacketType.HELLO) throw IllegalStateException("Expected HELLO")
            remoteHello = JSONObject(String(firstFrame.payload, Charsets.UTF_8))
        }

        val isEchoResponder = isLoopbackServerEcho && remoteHello?.optBoolean("loopback", false) == true
        val effectiveNodeId = if (isEchoResponder) "echo-${identity.nodeId}" else identity.nodeId
        val effectiveName = if (isEchoResponder) "Loopback Echo Node" else identity.displayName
        val effectiveIdentityPub = if (isEchoResponder) ephemeralPubB64 else identity.publicKeyB64
        val st = _nodeStatus.value

        val helloJson = JSONObject().apply {
            put("nodeId", effectiveNodeId)
            put("displayName", effectiveName)
            put("phone", identity.phoneNumber)
            put("bio", if (isEchoResponder) "Built-in E2EE loop verification peer" else identity.bio)
            if (!isEchoResponder && identity.avatarB64.isNotEmpty()) put("ava", identity.avatarB64)
            put("identityPub", effectiveIdentityPub)
            put("ephemeralPub", ephemeralPubB64)
            put("udpPort", st.udpPort)
            put("pubIp", st.publicIp)
            put("pubUdpPort", st.publicUdpPort)
            put("relayPub", identity.relayPubHex.ifEmpty { rendezvous.getRelayPubHex() })
            put("loopback", isLoopbackClient)
        }.toString().toByteArray(Charsets.UTF_8)

        P2pFraming.writeFrame(out, PacketType.HELLO, helloJson)

        if (remoteHello == null) {
            val frame = P2pFraming.readFrame(input)
                ?: throw IllegalStateException("Remote closed before HELLO")
            if (frame.type != PacketType.HELLO) throw IllegalStateException("Expected HELLO response")
            remoteHello = JSONObject(String(frame.payload, Charsets.UTF_8))
        }

        val remotePeerId = remoteHello.getString("nodeId")
        val remoteName = remoteHello.getString("displayName")
        val remotePhone = remoteHello.optString("phone", "").ifEmpty { knownPhone }
        val remoteBio = remoteHello.optString("bio", "")
        val remoteAvatar = remoteHello.optString("ava", "")
        val remoteIdentityPub = remoteHello.getString("identityPub")
        val remoteEphemeralPub = CryndalCrypto.decodePublicKey(remoteHello.getString("ephemeralPub"))
        val remoteUdpPort = remoteHello.optInt("udpPort", 0)
        val remotePublicIp = remoteHello.optString("pubIp", "")
        val remotePublicUdpPort = remoteHello.optInt("pubUdpPort", 0)
        val remoteRelayPub = remoteHello.optString("relayPub", "").ifEmpty { knownRelayPub }

        val keys = CryndalCrypto.deriveSessionKeys(
            localEphemeralPrivate = ephemeral.private,
            remoteEphemeralPublic = remoteEphemeralPub,
            localNodeId = effectiveNodeId,
            remoteNodeId = remotePeerId,
            localIdentityPubB64 = effectiveIdentityPub,
            remoteIdentityPubB64 = remoteIdentityPub
        )

        if (isEchoResponder) {
            runEchoResponderLoop(input, out, closeFn, keys)
            return remotePeerId
        }

        persistPeerSessionRecord(
            peerId = remotePeerId,
            displayName = remoteName,
            phoneNumber = remotePhone,
            bio = remoteBio,
            avatarB64 = remoteAvatar,
            identityPub = remoteIdentityPub,
            fingerprint = keys.sessionFingerprint,
            lastIp = remoteHost,
            lastPort = remotePort,
            publicIp = remotePublicIp,
            publicUdpPort = remotePublicUdpPort,
            relayPubHex = remoteRelayPub,
            bluetoothAddress = bluetoothAddress,
            transportMode = transportMode,
            isLoopback = isLoopbackClient || remotePeerId.startsWith("echo-")
        )

        val session = PeerSession(
            peerId = remotePeerId,
            displayName = remoteName,
            host = remoteHost,
            tcpPort = remotePort,
            remoteUdpPort = if (transportMode == TransportMode.WAN_TCP && remotePublicUdpPort > 0) remotePublicUdpPort else remoteUdpPort,
            transportMode = transportMode,
            isLoopbackEcho = isLoopbackClient,
            streamOut = out,
            closeStream = closeFn,
            keys = keys
        )

        sessions.put(remotePeerId, session)?.let { old -> old.closeStream?.invoke() }
        updateConnectedState()

        if (pendingWifiDirectResult != null) {
            val cb = pendingWifiDirectResult
            pendingWifiDirectResult = null
            cb?.invoke(Result.success(remotePeerId))
        }

        scope.launch(Dispatchers.IO) {
            flushQueuedMessages(remotePeerId)
        }
        scope.launch(Dispatchers.IO) {
            readStreamSessionLoop(session, input)
        }
        return remotePeerId
    }

    private suspend fun performUdpHandshake(
        remoteAddr: InetSocketAddress,
        identity: LocalNodeIdentity,
        knownRelayPub: String = "",
        knownPhone: String = ""
    ): Result<String> {
        val addrKey = "${remoteAddr.address.hostAddress}:${remoteAddr.port}"
        val ephemeral = CryndalCrypto.generateEcKeyPair()
        val deferred = CompletableDeferred<String>()
        pendingUdpHandshakes[addrKey] = PendingUdpHandshake(ephemeral, deferred)

        val st = _nodeStatus.value
        val helloBytes = JSONObject().apply {
            put("nodeId", identity.nodeId)
            put("displayName", identity.displayName)
            put("phone", identity.phoneNumber)
            put("bio", identity.bio)
            if (identity.avatarB64.isNotEmpty()) put("ava", identity.avatarB64)
            put("identityPub", identity.publicKeyB64)
            put("ephemeralPub", CryndalCrypto.encodePublicKey(ephemeral.public))
            put("udpPort", st.publicUdpPort.takeIf { it > 0 } ?: st.udpPort)
            put("pubIp", st.publicIp)
            put("pubUdpPort", st.publicUdpPort)
            put("relayPub", identity.relayPubHex.ifEmpty { rendezvous.getRelayPubHex() })
            put("loopback", false)
        }.toString().toByteArray(Charsets.UTF_8)

        val sent = udpTransport.sendReliableFrame(remoteAddr, PacketType.HELLO, helloBytes)
        if (!sent) {
            pendingUdpHandshakes.remove(addrKey)
            return Result.failure(IllegalStateException("UDP HELLO not acknowledged"))
        }

        val peerId = withTimeoutOrNull(5000L) { deferred.await() }
        pendingUdpHandshakes.remove(addrKey)
        return if (peerId != null) {
            Result.success(peerId)
        } else {
            Result.failure(IllegalStateException("UDP ECDH handshake timed out"))
        }
    }

    private suspend fun handleUdpFrame(remoteAddr: InetSocketAddress, frame: P2pFrame) {
        val addrKey = "${remoteAddr.address.hostAddress}:${remoteAddr.port}"
        if (frame.type == PacketType.HELLO) {
            val identity = currentIdentity ?: return
            val remoteHello = runCatching { JSONObject(String(frame.payload, Charsets.UTF_8)) }.getOrNull() ?: return
            val remotePeerId = remoteHello.optString("nodeId")
            if (remotePeerId.isEmpty() || remotePeerId == identity.nodeId) return
            val remoteIdentityPub = remoteHello.optString("identityPub")
            val remoteEphemeralPubB64 = remoteHello.optString("ephemeralPub")
            if (remoteIdentityPub.isEmpty() || remoteEphemeralPubB64.isEmpty()) return

            val pending = pendingUdpHandshakes.remove(addrKey)
            if (pending == null) {
                val nowMs = System.currentTimeMillis()
                val cached = lastUdpHelloReplies[addrKey]
                if (cached != null &&
                    cached.remoteEphemeralPub == remoteEphemeralPubB64 &&
                    (nowMs - cached.createdAtMs) < 12_000L &&
                    sessions[remotePeerId] != null
                ) {
                    // Duplicate HELLO retry: re-send exact same reply bytes without rotating keys
                    udpTransport.sendReliableFrame(remoteAddr, PacketType.HELLO, cached.replyBytes)
                    return
                }
            }
            val ephemeral = pending?.ephemeral ?: CryndalCrypto.generateEcKeyPair()

            if (pending == null) {
                val st = _nodeStatus.value
                val replyHello = JSONObject().apply {
                    put("nodeId", identity.nodeId)
                    put("displayName", identity.displayName)
                    put("phone", identity.phoneNumber)
                    put("bio", identity.bio)
                    if (identity.avatarB64.isNotEmpty()) put("ava", identity.avatarB64)
                    put("identityPub", identity.publicKeyB64)
                    put("ephemeralPub", CryndalCrypto.encodePublicKey(ephemeral.public))
                    put("udpPort", st.publicUdpPort.takeIf { it > 0 } ?: st.udpPort)
                    put("pubIp", st.publicIp)
                    put("pubUdpPort", st.publicUdpPort)
                    put("relayPub", identity.relayPubHex.ifEmpty { rendezvous.getRelayPubHex() })
                    put("loopback", false)
                }.toString().toByteArray(Charsets.UTF_8)
                lastUdpHelloReplies[addrKey] = CachedUdpHelloReply(
                    remoteEphemeralPub = remoteEphemeralPubB64,
                    replyBytes = replyHello,
                    createdAtMs = System.currentTimeMillis()
                )
                if (lastUdpHelloReplies.size > 100) {
                    val cutoff = System.currentTimeMillis() - 30_000L
                    val it = lastUdpHelloReplies.entries.iterator()
                    while (it.hasNext()) {
                        if (it.next().value.createdAtMs < cutoff) {
                            it.remove()
                        }
                    }
                }
                udpTransport.sendReliableFrame(remoteAddr, PacketType.HELLO, replyHello)
            }

            val remoteName = remoteHello.optString("displayName", "Remote Node")
            val remotePhone = remoteHello.optString("phone", "")
            val remoteBio = remoteHello.optString("bio", "")
            val remoteAvatar = remoteHello.optString("ava", "")
            val remoteEphemeralPub = CryndalCrypto.decodePublicKey(remoteEphemeralPubB64)
            val remoteRelayPub = remoteHello.optString("relayPub", "")

            val keys = CryndalCrypto.deriveSessionKeys(
                localEphemeralPrivate = ephemeral.private,
                remoteEphemeralPublic = remoteEphemeralPub,
                localNodeId = identity.nodeId,
                remoteNodeId = remotePeerId,
                localIdentityPubB64 = identity.publicKeyB64,
                remoteIdentityPubB64 = remoteIdentityPub
            )

            persistPeerSessionRecord(
                peerId = remotePeerId,
                displayName = remoteName,
                phoneNumber = remotePhone,
                bio = remoteBio,
                avatarB64 = remoteAvatar,
                identityPub = remoteIdentityPub,
                fingerprint = keys.sessionFingerprint,
                lastIp = remoteAddr.address?.hostAddress.orEmpty(),
                lastPort = remoteAddr.port,
                publicIp = remoteAddr.address?.hostAddress.orEmpty(),
                publicUdpPort = remoteAddr.port,
                relayPubHex = remoteRelayPub,
                transportMode = TransportMode.WAN_UDP,
                isLoopback = false
            )

            val session = PeerSession(
                peerId = remotePeerId,
                displayName = remoteName,
                host = remoteAddr.address?.hostAddress.orEmpty(),
                tcpPort = 0,
                remoteUdpPort = remoteAddr.port,
                transportMode = TransportMode.WAN_UDP,
                isLoopbackEcho = false,
                udpAddr = remoteAddr,
                keys = keys
            )
            sessions[remotePeerId] = session
            udpSessionsByAddr[addrKey] = remotePeerId
            updateConnectedState()
            pending?.deferred?.complete(remotePeerId)
            scope.launch(Dispatchers.IO) { flushQueuedMessages(remotePeerId) }
            return
        }

        val peerId = udpSessionsByAddr[addrKey] ?: return
        val session = sessions[peerId] ?: return
        handleIncomingFrame(session, frame)
    }

    private suspend fun isDuplicateIncomingMessage(msgId: String): Boolean {
        if (msgId.isBlank()) return false
        if (!processedIncomingMsgIds.add(msgId)) return true
        if (processedIncomingMsgIds.size > 4000) processedIncomingMsgIds.clear()
        return messageDao.getMessageById(msgId) != null
    }

    private suspend fun handleRendezvousSignal(sig: RendezvousSignal) {
        val identity = currentIdentity ?: return
        if (sig.senderNodeId.isEmpty() || sig.senderNodeId == identity.nodeId) return

        val fingerprint = CryndalCrypto.computeCombinedSafetyNumber(
            identity.publicKeyB64,
            sig.senderIdentityPubB64
        )
        val existing = peerDao.getPeer(sig.senderNodeId)
        val activeSession = sessions[sig.senderNodeId]
        val resolvedName = sig.senderName.ifEmpty { existing?.displayName ?: "Cryndal Friend" }
        val resolvedBio = sig.senderBio.ifEmpty { existing?.bio.orEmpty() }
        val resolvedAvatar = sig.senderAvatarB64.ifEmpty { existing?.avatarB64.orEmpty() }
        val resolvedPhone = sig.senderPhone.ifEmpty { existing?.phoneNumber.orEmpty() }

        val resolvedNtfy = sig.senderNtfyTopic.ifEmpty { existing?.ntfyTopic.orEmpty() }

        when (sig.kind) {
            "BEACON" -> {
                peerDao.upsertPeer(
                    PeerEntity(
                        peerId = sig.senderNodeId,
                        displayName = resolvedName,
                        phoneNumber = resolvedPhone,
                        bio = resolvedBio,
                        avatarB64 = resolvedAvatar,
                        identityPublicKey = sig.senderIdentityPubB64,
                        fingerprint = fingerprint,
                        lastIp = sig.localIp.ifEmpty { existing?.lastIp.orEmpty() },
                        lastPort = sig.localTcpPort.takeIf { it > 0 } ?: (existing?.lastPort ?: 0),
                        publicIp = sig.publicIp.ifEmpty { existing?.publicIp.orEmpty() },
                        publicUdpPort = sig.publicUdpPort.takeIf { it > 0 } ?: (existing?.publicUdpPort ?: 0),
                        relayPubHex = sig.senderRelayPubHex,
                        ntfyTopic = resolvedNtfy,
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = existing?.unreadCount ?: 0,
                        disappearAfterMs = existing?.disappearAfterMs ?: 0L,
                        lastMessagePreview = existing?.lastMessagePreview ?: resolvedBio.ifEmpty { "Online via Internet" },
                        lastMessageTime = existing?.lastMessageTime ?: sig.timestamp,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
                flushQueuedMessages(sig.senderNodeId)
            }
            "PUNCH_REQ" -> {
                peerDao.upsertPeer(
                    PeerEntity(
                        peerId = sig.senderNodeId,
                        displayName = resolvedName,
                        phoneNumber = resolvedPhone,
                        bio = resolvedBio,
                        avatarB64 = resolvedAvatar,
                        identityPublicKey = sig.senderIdentityPubB64,
                        fingerprint = fingerprint,
                        lastIp = sig.localIp.ifEmpty { existing?.lastIp.orEmpty() },
                        lastPort = sig.localTcpPort.takeIf { it > 0 } ?: (existing?.lastPort ?: 0),
                        publicIp = sig.publicIp,
                        publicUdpPort = sig.publicUdpPort,
                        relayPubHex = sig.senderRelayPubHex,
                        ntfyTopic = resolvedNtfy,
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = existing?.unreadCount ?: 0,
                        disappearAfterMs = existing?.disappearAfterMs ?: 0L,
                        lastMessagePreview = existing?.lastMessagePreview ?: "Connecting directly...",
                        lastMessageTime = existing?.lastMessageTime ?: sig.timestamp,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
                if (sig.publicIp.isNotEmpty() && sig.publicUdpPort > 0) {
                    udpTransport.sendPunchBurstAsync(sig.publicIp, sig.publicUdpPort)
                }
                flushQueuedMessages(sig.senderNodeId)
            }
            "E2EE_TEXT" -> {
                if (sig.messageId.isEmpty() || sig.text.isEmpty()) return
                val isDuplicate = isDuplicateIncomingMessage(sig.messageId)
                if (sig.senderRelayPubHex.length == 64 && sig.senderIdentityPubB64.isNotEmpty()) {
                    rendezvous.sendDeliveryAck(
                        peerRelayPubHex = sig.senderRelayPubHex,
                        peerIdentityPubB64 = sig.senderIdentityPubB64,
                        messageId = sig.messageId
                    )
                }
                if (isDuplicate) return

                clearPeerTyping(sig.senderNodeId)
                messageDao.upsertMessage(
                    MessageEntity(
                        id = sig.messageId,
                        peerId = sig.senderNodeId,
                        senderId = sig.senderNodeId,
                        isOutgoing = false,
                        type = MessageType.TEXT,
                        textContent = sig.text,
                        deliveryStatus = DeliveryStatus.DELIVERED,
                        isEncryptedVerified = true,
                        replyToId = sig.replyToId.ifBlank { null },
                        replyToPreview = sig.replyToPreview.ifBlank { null },
                        replyToSender = sig.replyToSender.ifBlank { null },
                        expiresAt = sig.expiresAt,
                        timestamp = sig.timestamp
                    )
                )
                peerDao.upsertPeer(
                    PeerEntity(
                        peerId = sig.senderNodeId,
                        displayName = resolvedName,
                        phoneNumber = resolvedPhone,
                        bio = resolvedBio,
                        avatarB64 = resolvedAvatar,
                        identityPublicKey = sig.senderIdentityPubB64,
                        fingerprint = fingerprint,
                        lastIp = sig.localIp.ifEmpty { existing?.lastIp.orEmpty() },
                        lastPort = sig.localTcpPort.takeIf { it > 0 } ?: (existing?.lastPort ?: 0),
                        publicIp = sig.publicIp.ifEmpty { existing?.publicIp.orEmpty() },
                        publicUdpPort = sig.publicUdpPort.takeIf { it > 0 } ?: (existing?.publicUdpPort ?: 0),
                        relayPubHex = sig.senderRelayPubHex,
                        ntfyTopic = resolvedNtfy,
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = (existing?.unreadCount ?: 0) + 1,
                        disappearAfterMs = existing?.disappearAfterMs ?: 0L,
                        lastMessagePreview = sig.text,
                        lastMessageTime = sig.timestamp,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
                CryndalNotificationHelper.showIncomingMessageNotification(
                    context = context,
                    peerId = sig.senderNodeId,
                    senderName = resolvedName,
                    preview = sig.text,
                    notificationsEnabled = identity.notificationsEnabled
                )
                if (CryndalNotificationHelper.activeChatPeerId == sig.senderNodeId) {
                    sendSeenReceipt(sig.senderNodeId, System.currentTimeMillis())
                }
            }
            "E2EE_VOICE" -> {
                if (sig.messageId.isEmpty() || sig.voiceB64.isEmpty()) return
                val isDuplicate = isDuplicateIncomingMessage(sig.messageId)
                if (sig.senderRelayPubHex.length == 64 && sig.senderIdentityPubB64.isNotEmpty()) {
                    rendezvous.sendDeliveryAck(
                        peerRelayPubHex = sig.senderRelayPubHex,
                        peerIdentityPubB64 = sig.senderIdentityPubB64,
                        messageId = sig.messageId
                    )
                }
                if (isDuplicate) return

                val audioBytes = runCatching { Base64.decode(sig.voiceB64, Base64.NO_WRAP) }.getOrNull() ?: return
                val localFile = voiceNotes.saveIncomingVoiceNote(sig.messageId, audioBytes)
                clearPeerTyping(sig.senderNodeId)

                messageDao.upsertMessage(
                    MessageEntity(
                        id = sig.messageId,
                        peerId = sig.senderNodeId,
                        senderId = sig.senderNodeId,
                        isOutgoing = false,
                        type = MessageType.VOICE_NOTE,
                        textContent = "Voice note",
                        fileLocalPath = localFile.absolutePath,
                        fileMimeType = "audio/mp4",
                        fileSize = audioBytes.size.toLong(),
                        transferStatus = TransferStatus.COMPLETED,
                        deliveryStatus = DeliveryStatus.DELIVERED,
                        isEncryptedVerified = true,
                        expiresAt = sig.expiresAt,
                        voiceDurationMs = sig.voiceDurationMs,
                        timestamp = sig.timestamp
                    )
                )
                peerDao.upsertPeer(
                    PeerEntity(
                        peerId = sig.senderNodeId,
                        displayName = resolvedName,
                        phoneNumber = resolvedPhone,
                        bio = resolvedBio,
                        avatarB64 = resolvedAvatar,
                        identityPublicKey = sig.senderIdentityPubB64,
                        fingerprint = fingerprint,
                        lastIp = sig.localIp.ifEmpty { existing?.lastIp.orEmpty() },
                        lastPort = sig.localTcpPort.takeIf { it > 0 } ?: (existing?.lastPort ?: 0),
                        publicIp = sig.publicIp.ifEmpty { existing?.publicIp.orEmpty() },
                        publicUdpPort = sig.publicUdpPort.takeIf { it > 0 } ?: (existing?.publicUdpPort ?: 0),
                        relayPubHex = sig.senderRelayPubHex,
                        ntfyTopic = resolvedNtfy,
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = (existing?.unreadCount ?: 0) + 1,
                        disappearAfterMs = existing?.disappearAfterMs ?: 0L,
                        lastMessagePreview = "Voice note",
                        lastMessageTime = sig.timestamp,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
                CryndalNotificationHelper.showIncomingMessageNotification(
                    context = context,
                    peerId = sig.senderNodeId,
                    senderName = resolvedName,
                    preview = "Sent a voice note",
                    notificationsEnabled = identity.notificationsEnabled
                )
                if (CryndalNotificationHelper.activeChatPeerId == sig.senderNodeId) {
                    sendSeenReceipt(sig.senderNodeId, System.currentTimeMillis())
                }
            }
            "E2EE_ACK" -> {
                if (sig.messageId.isNotEmpty()) {
                    pendingDirectAcks.remove(sig.messageId)?.complete(Unit)
                    val existingMsg = messageDao.getMessageById(sig.messageId)
                    if (existingMsg != null && existingMsg.deliveryStatus != DeliveryStatus.SEEN) {
                        messageDao.updateDeliveryStatus(sig.messageId, DeliveryStatus.DELIVERED)
                    }
                }
            }
            "CHAT_ACTION" -> {
                applyIncomingChatAction(
                    peerId = sig.senderNodeId,
                    actionType = sig.actionType,
                    messageId = sig.messageId,
                    text = sig.text,
                    emoji = sig.emoji,
                    timestamp = sig.timestamp
                )
            }
        }
    }

    private suspend fun applyIncomingChatAction(
        peerId: String,
        actionType: String,
        messageId: String,
        text: String,
        emoji: String,
        timestamp: Long
    ) {
        when (actionType) {
            "EDIT" -> {
                if (messageId.isNotEmpty() && text.isNotBlank()) {
                    messageDao.updateMessageContent(messageId, text)
                }
            }
            "DELETE" -> {
                if (messageId.isNotEmpty()) {
                    messageDao.getMessageById(messageId)?.fileLocalPath?.let { path ->
                        runCatching { File(path).delete() }
                    }
                    messageDao.markMessageDeleted(messageId)
                }
            }
            "REACT" -> {
                if (messageId.isNotEmpty()) {
                    val existingMsg = messageDao.getMessageById(messageId) ?: return
                    val updated = ReactionsHelper.set(existingMsg.reactionsJson, "peer", emoji)
                    messageDao.updateMessageReactions(messageId, updated)
                }
            }
            "SEEN" -> {
                val upTo = if (timestamp > 0L) timestamp else System.currentTimeMillis()
                messageDao.markOutgoingSeenUpTo(peerId, upTo)
            }
            "TYPING" -> {
                _typingPeerIds.update { it + peerId }
                typingClearJobs[peerId]?.cancel()
                typingClearJobs[peerId] = scope.launch {
                    delay(4_500L)
                    clearPeerTyping(peerId)
                }
            }
        }
    }

    private fun clearPeerTyping(peerId: String) {
        typingClearJobs.remove(peerId)?.cancel()
        _typingPeerIds.update { it - peerId }
    }

    private suspend fun persistPeerSessionRecord(
        peerId: String,
        displayName: String,
        phoneNumber: String,
        bio: String = "",
        avatarB64: String = "",
        identityPub: String,
        fingerprint: String,
        lastIp: String,
        lastPort: Int,
        publicIp: String,
        publicUdpPort: Int,
        relayPubHex: String,
        bluetoothAddress: String = "",
        transportMode: String,
        isLoopback: Boolean
    ) {
        val existingPeer = peerDao.getPeer(peerId)
        val keyChanged = existingPeer != null && existingPeer.identityPublicKey != identityPub
        val finalBio = bio.ifEmpty { existingPeer?.bio.orEmpty() }
        val finalAvatar = avatarB64.ifEmpty { existingPeer?.avatarB64.orEmpty() }
        peerDao.upsertPeer(
            PeerEntity(
                peerId = peerId,
                displayName = displayName,
                phoneNumber = phoneNumber.ifEmpty { existingPeer?.phoneNumber.orEmpty() },
                bio = finalBio,
                avatarB64 = finalAvatar,
                identityPublicKey = identityPub,
                fingerprint = fingerprint,
                lastIp = lastIp,
                lastPort = lastPort,
                publicIp = publicIp.ifEmpty { existingPeer?.publicIp.orEmpty() },
                publicUdpPort = publicUdpPort.takeIf { it > 0 } ?: (existingPeer?.publicUdpPort ?: 0),
                relayPubHex = relayPubHex.ifEmpty { existingPeer?.relayPubHex.orEmpty() },
                ntfyTopic = existingPeer?.ntfyTopic.orEmpty(),
                bluetoothAddress = bluetoothAddress.ifEmpty { existingPeer?.bluetoothAddress.orEmpty() },
                transportMode = transportMode,
                isVerified = if (keyChanged) false else (existingPeer?.isVerified ?: false),
                isLoopback = isLoopback,
                unreadCount = existingPeer?.unreadCount ?: 0,
                disappearAfterMs = existingPeer?.disappearAfterMs ?: 0L,
                lastMessagePreview = existingPeer?.lastMessagePreview ?: finalBio.ifEmpty { "Ready to chat (Private & Encrypted)" },
                lastMessageTime = existingPeer?.lastMessageTime ?: System.currentTimeMillis(),
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun readStreamSessionLoop(session: PeerSession, input: DataInputStream) {
        try {
            while (scope.isActive) {
                val frame = P2pFraming.readFrame(input) ?: break
                handleIncomingFrame(session, frame)
            }
        } catch (err: Exception) {
            Log.d(TAG, "Stream session closed for ${session.peerId}: ${err.message}")
        } finally {
            sessions.remove(session.peerId, session)
            session.closeStream?.invoke()
            updateConnectedState()
        }
    }

    private suspend fun writeSessionFrame(session: PeerSession, type: Byte, payload: ByteArray) {
        if (session.streamOut != null) {
            P2pFraming.writeFrame(session.streamOut, type, payload)
        } else if (session.udpAddr != null) {
            val ok = udpTransport.sendReliableFrame(session.udpAddr, type, payload)
            if (!ok) throw IllegalStateException("UDP reliable frame ACK timeout")
        } else {
            throw IllegalStateException("No active transport for session")
        }
    }

    private suspend fun handleIncomingFrame(session: PeerSession, frame: P2pFrame) {
        val notificationsEnabled = currentIdentity?.notificationsEnabled ?: true
        when (frame.type) {
            PacketType.PING -> writeSessionFrame(session, PacketType.PONG, ByteArray(0))
            PacketType.MESH_ENVELOPE -> handleIncomingMeshEnvelope(session.peerId, frame.payload)
            PacketType.MSG_ACK -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.rxKey, frame.payload, "ack".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val msgId = obj.optString("id")
                if (msgId.isNotEmpty()) {
                    pendingDirectAcks.remove(msgId)?.complete(Unit)
                    val existingMsg = messageDao.getMessageById(msgId)
                    if (existingMsg != null && existingMsg.deliveryStatus != DeliveryStatus.SEEN) {
                        messageDao.updateDeliveryStatus(msgId, DeliveryStatus.DELIVERED)
                    }
                }
            }
            PacketType.PROFILE_SYNC -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.rxKey, frame.payload, "profile_sync".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val newName = obj.optString("displayName")
                val newBio = obj.optString("bio")
                val newAvatar = obj.optString("ava")
                val newPhone = obj.optString("phone")
                peerDao.getPeer(session.peerId)?.let { peer ->
                    peerDao.upsertPeer(
                        peer.copy(
                            displayName = newName.ifEmpty { peer.displayName },
                            bio = newBio,
                            avatarB64 = newAvatar.ifEmpty { peer.avatarB64 },
                            phoneNumber = newPhone.ifEmpty { peer.phoneNumber },
                            lastSeenAt = System.currentTimeMillis()
                        )
                    )
                }
            }
            PacketType.CHAT_TEXT -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.rxKey, frame.payload, "chat".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val msgId = obj.getString("id")
                val msgKind = obj.optString("type", MessageType.TEXT)
                val text = obj.optString("text", "")
                val ts = obj.optLong("timestamp", System.currentTimeMillis())
                val replyToId = obj.optString("replyToId", "").ifBlank { null }
                val replyToPreview = obj.optString("replyToPreview", "").ifBlank { null }
                val replyToSender = obj.optString("replyToSender", "").ifBlank { null }
                val expiresAt = obj.optLong("expiresAt", 0L)

                runCatching {
                    val ackPayload = CryndalCrypto.encryptGcm(
                        session.keys.txKey,
                        JSONObject().put("id", msgId).toString().toByteArray(Charsets.UTF_8),
                        "ack".toByteArray()
                    )
                    writeSessionFrame(session, PacketType.MSG_ACK, ackPayload)
                }

                if (isDuplicateIncomingMessage(msgId)) return
                clearPeerTyping(session.peerId)

                if (msgKind == MessageType.VOICE_NOTE) {
                    val voiceB64 = obj.optString("voiceB64", "")
                    val durationMs = obj.optLong("voiceDurationMs", 0L)
                    if (voiceB64.isEmpty()) return
                    val bytes = runCatching { Base64.decode(voiceB64, Base64.NO_WRAP) }.getOrNull() ?: return
                    val localFile = voiceNotes.saveIncomingVoiceNote(msgId, bytes)
                    messageDao.upsertMessage(
                        MessageEntity(
                            id = msgId,
                            peerId = session.peerId,
                            senderId = session.peerId,
                            isOutgoing = false,
                            type = MessageType.VOICE_NOTE,
                            textContent = "Voice note",
                            fileLocalPath = localFile.absolutePath,
                            fileMimeType = "audio/mp4",
                            fileSize = bytes.size.toLong(),
                            transferStatus = TransferStatus.COMPLETED,
                            deliveryStatus = DeliveryStatus.DELIVERED,
                            isEncryptedVerified = true,
                            expiresAt = expiresAt,
                            voiceDurationMs = durationMs,
                            timestamp = ts
                        )
                    )
                } else {
                    messageDao.upsertMessage(
                        MessageEntity(
                            id = msgId,
                            peerId = session.peerId,
                            senderId = session.peerId,
                            isOutgoing = false,
                            type = MessageType.TEXT,
                            textContent = text,
                            deliveryStatus = DeliveryStatus.DELIVERED,
                            isEncryptedVerified = true,
                            replyToId = replyToId,
                            replyToPreview = replyToPreview,
                            replyToSender = replyToSender,
                            expiresAt = expiresAt,
                            timestamp = ts
                        )
                    )
                }

                val previewText = if (msgKind == MessageType.VOICE_NOTE) "Voice note" else text
                val peerName = peerDao.getPeer(session.peerId)?.let { peer ->
                    peerDao.upsertPeer(
                        peer.copy(
                            unreadCount = peer.unreadCount + 1,
                            lastMessagePreview = previewText,
                            lastMessageTime = ts,
                            lastSeenAt = System.currentTimeMillis()
                        )
                    )
                    peer.displayName
                } ?: session.displayName

                CryndalNotificationHelper.showIncomingMessageNotification(
                    context = context,
                    peerId = session.peerId,
                    senderName = peerName,
                    preview = previewText,
                    notificationsEnabled = notificationsEnabled
                )
                if (CryndalNotificationHelper.activeChatPeerId == session.peerId) {
                    sendSeenReceipt(session.peerId, System.currentTimeMillis())
                }
            }
            PacketType.CHAT_ACTION -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.rxKey, frame.payload, "action".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                applyIncomingChatAction(
                    peerId = session.peerId,
                    actionType = obj.optString("actionType", ""),
                    messageId = obj.optString("messageId", ""),
                    text = obj.optString("text", ""),
                    emoji = obj.optString("emoji", ""),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                )
            }
            PacketType.FILE_META -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.fileKey, frame.payload, "file_meta".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val fileId = obj.getString("fileId")
                val fileName = sanitizeFileName(obj.getString("fileName"))
                val mimeType = obj.optString("mimeType", "application/octet-stream")
                val fileSize = obj.getLong("size")
                val sha256 = obj.getString("sha256")
                val totalChunks = obj.getInt("totalChunks")

                val destFile = File(vaultDir, "${fileId}_$fileName")
                val buffer = IncomingFileBuffer(
                    fileId = fileId,
                    peerId = session.peerId,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalSize = fileSize,
                    expectedSha256 = sha256,
                    totalChunks = totalChunks,
                    tempFile = destFile,
                    outputStream = FileOutputStream(destFile),
                    digest = MessageDigest.getInstance("SHA-256")
                )
                incomingFiles[fileId] = buffer

                messageDao.upsertMessage(
                    MessageEntity(
                        id = "file_$fileId",
                        peerId = session.peerId,
                        senderId = session.peerId,
                        isOutgoing = false,
                        type = MessageType.FILE,
                        textContent = fileName,
                        fileId = fileId,
                        fileName = fileName,
                        fileSize = fileSize,
                        fileMimeType = mimeType,
                        fileLocalPath = destFile.absolutePath,
                        fileSha256 = sha256,
                        fileProgress = 0f,
                        transferStatus = TransferStatus.TRANSFERRING,
                        isEncryptedVerified = true,
                        timestamp = System.currentTimeMillis()
                    )
                )
            }
            PacketType.FILE_CHUNK -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.fileKey, frame.payload, "file_chunk".toByteArray())
                val decoded = P2pFraming.decodeFileChunkBody(plain)
                val buf = incomingFiles[decoded.fileId] ?: return
                buf.outputStream.write(decoded.data)
                buf.digest.update(decoded.data)
                buf.receivedChunks += 1
                val progress = if (buf.totalChunks > 0) {
                    (buf.receivedChunks.toFloat() / buf.totalChunks.toFloat()).coerceIn(0f, 0.99f)
                } else 0.5f
                messageDao.updateFileProgress(buf.fileId, progress, TransferStatus.TRANSFERRING)
            }
            PacketType.FILE_COMPLETE -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.fileKey, frame.payload, "file_done".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val fileId = obj.getString("fileId")
                val buf = incomingFiles.remove(fileId) ?: return
                runCatching {
                    buf.outputStream.flush()
                    buf.outputStream.close()
                }
                val actualSha256 = buf.digest.digest().joinToString("") { "%02x".format(it) }
                val verified = actualSha256.equals(buf.expectedSha256, ignoreCase = true)
                val status = if (verified) TransferStatus.COMPLETED else TransferStatus.FAILED
                messageDao.markFileCompleted(
                    fileId = fileId,
                    status = status,
                    localPath = buf.tempFile.absolutePath,
                    sha256 = actualSha256
                )
                val peerName = peerDao.getPeer(session.peerId)?.let { peer ->
                    peerDao.upsertPeer(
                        peer.copy(
                            unreadCount = peer.unreadCount + 1,
                            lastMessagePreview = "Sent file: ${buf.fileName}",
                            lastMessageTime = System.currentTimeMillis(),
                            lastSeenAt = System.currentTimeMillis()
                        )
                    )
                    peer.displayName
                } ?: session.displayName
                CryndalNotificationHelper.showIncomingMessageNotification(
                    context = context,
                    peerId = session.peerId,
                    senderName = peerName,
                    preview = "Sent a file: ${buf.fileName}",
                    notificationsEnabled = notificationsEnabled
                )
            }
            else -> Unit
        }
    }

    private suspend fun handleIncomingMeshEnvelope(fromNeighborId: String, payload: ByteArray) {
        val identity = currentIdentity ?: return
        val obj = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull() ?: return
        val packetId = obj.optString("packetId")
        if (packetId.isEmpty() || !seenMeshPacketIds.add(packetId)) return
        if (seenMeshPacketIds.size > 1000) seenMeshPacketIds.clear()

        val targetPeerId = obj.optString("targetPeerId")
        val ttl = obj.optInt("ttl", 0)

        if (targetPeerId == identity.nodeId) {
            val senderId = obj.optString("senderId")
            val senderName = obj.optString("senderName", "Nearby Friend")
            val senderIdentityPub = obj.optString("senderIdentityPub")
            val senderRelayPub = obj.optString("senderRelayPub", "")
            val cipherB64 = obj.optString("cipherB64")
            val msgId = obj.optString("msgId", packetId)
            val ts = obj.optLong("ts", System.currentTimeMillis())

            val key = deriveMeshEndToEndKey(identity.privateKeyB64, senderIdentityPub) ?: return
            val encrypted = runCatching { Base64.decode(cipherB64, Base64.NO_WRAP) }.getOrNull() ?: return
            val plain = runCatching {
                CryndalCrypto.decryptGcm(key, encrypted, "mesh_e2ee".toByteArray())
            }.getOrNull() ?: return
            val text = String(plain, Charsets.UTF_8)

            val existing = peerDao.getPeer(senderId)
            val relayPubForAck = senderRelayPub.ifEmpty { existing?.relayPubHex.orEmpty() }
            if (identity.wanRendezvousEnabled && relayPubForAck.length == 64 && senderIdentityPub.isNotEmpty()) {
                rendezvous.sendDeliveryAck(relayPubForAck, senderIdentityPub, msgId)
            }
            if (isDuplicateIncomingMessage(msgId)) return

            val fingerprint = CryndalCrypto.computeCombinedSafetyNumber(identity.publicKeyB64, senderIdentityPub)
            messageDao.upsertMessage(
                MessageEntity(
                    id = msgId,
                    peerId = senderId,
                    senderId = senderId,
                    isOutgoing = false,
                    type = MessageType.TEXT,
                    textContent = text,
                    deliveryStatus = DeliveryStatus.DELIVERED,
                    isEncryptedVerified = true,
                    timestamp = ts
                )
            )
            peerDao.upsertPeer(
                PeerEntity(
                    peerId = senderId,
                    displayName = senderName,
                    phoneNumber = existing?.phoneNumber.orEmpty(),
                    bio = existing?.bio.orEmpty(),
                    avatarB64 = existing?.avatarB64.orEmpty(),
                    identityPublicKey = senderIdentityPub,
                    fingerprint = fingerprint,
                    relayPubHex = relayPubForAck,
                    transportMode = existing?.transportMode ?: TransportMode.MESH_HOP,
                    isVerified = existing?.isVerified ?: false,
                    unreadCount = (existing?.unreadCount ?: 0) + 1,
                    lastMessagePreview = text,
                    lastMessageTime = ts,
                    lastSeenAt = System.currentTimeMillis()
                )
            )
            CryndalNotificationHelper.showIncomingMessageNotification(
                context = context,
                peerId = senderId,
                senderName = senderName,
                preview = text,
                notificationsEnabled = identity.notificationsEnabled
            )
        } else if (ttl > 1) {
            val forwarded = obj.put("ttl", ttl - 1).toString().toByteArray(Charsets.UTF_8)
            var hopped = false
            sessions.values.filter { it.peerId != fromNeighborId }.forEach { neighbor ->
                runCatching {
                    writeSessionFrame(neighbor, PacketType.MESH_ENVELOPE, forwarded)
                    hopped = true
                }
            }
            if (hopped) {
                _nodeStatus.update { it.copy(meshRelayedCount = it.meshRelayedCount + 1) }
            }
        }
    }

    private fun broadcastProfileSyncToSessions(identity: LocalNodeIdentity) {
        scope.launch(Dispatchers.IO) {
            val profileBytes = JSONObject().apply {
                put("displayName", identity.displayName)
                put("bio", identity.bio)
                put("ava", identity.avatarB64)
                put("phone", identity.phoneNumber)
            }.toString().toByteArray(Charsets.UTF_8)
            sessions.values.forEach { session ->
                runCatching {
                    val encrypted = CryndalCrypto.encryptGcm(session.keys.txKey, profileBytes, "profile_sync".toByteArray())
                    writeSessionFrame(session, PacketType.PROFILE_SYNC, encrypted)
                }
            }
        }
    }

    private suspend fun flushAllQueuedMessages(forceRetryUnacked: Boolean = false) {
        if (!flushInProgress.compareAndSet(false, true)) return
        try {
            val queuedIds = runCatching {
                messageDao.getAllQueuedMessages().map { it.peerId }
            }.getOrDefault(emptyList())
            val unackedIds = if (forceRetryUnacked) {
                runCatching { peerDao.observeAllPeers().first().map { it.peerId } }.getOrDefault(emptyList())
            } else emptyList()
            (queuedIds + unackedIds).distinct().forEach { peerId ->
                flushQueuedMessages(peerId, forceRetryUnacked = forceRetryUnacked)
            }
        } finally {
            flushInProgress.set(false)
        }
    }

    private suspend fun flushQueuedMessages(peerId: String, forceRetryUnacked: Boolean = false) {
        val identity = currentIdentity ?: return
        val pending = runCatching { messageDao.getPendingMessagesForPeer(peerId) }.getOrDefault(emptyList())
        if (pending.isEmpty()) return

        var peer = peerDao.getPeer(peerId)
        if (peer != null && peer.relayPubHex.length != 64 && peer.phoneNumber.isNotBlank() && identity.wanRendezvousEnabled) {
            rendezvous.lookupPeerByPhoneNumber(peer.phoneNumber)?.let { card ->
                val newRelayPub = card.relayPubHex.orEmpty()
                val newIdPub = card.identityPubKeyB64.orEmpty()
                if (newRelayPub.length == 64 && newIdPub.isNotEmpty()) {
                    peer = peer!!.copy(
                        relayPubHex = newRelayPub,
                        identityPublicKey = newIdPub,
                        publicIp = card.publicIp ?: peer!!.publicIp,
                        publicUdpPort = card.publicUdpPort.takeIf { it > 0 } ?: peer!!.publicUdpPort
                    )
                    peerDao.upsertPeer(peer!!)
                }
            }
        }

        val now = System.currentTimeMillis()
        for (msg in pending) {
            val isVoice = msg.type == MessageType.VOICE_NOTE
            val voiceBytes = if (isVoice) {
                msg.fileLocalPath?.let { p -> File(p).takeIf { it.exists() }?.readBytes() }
            } else null
            val voiceB64 = voiceBytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }.orEmpty()
            if (isVoice && voiceB64.isEmpty()) continue

            val session = sessions[peerId]
            if (session != null) {
                val ackDef = CompletableDeferred<Unit>()
                pendingDirectAcks[msg.id] = ackDef
                val payloadJson = JSONObject().apply {
                    put("id", msg.id)
                    put("type", msg.type)
                    put("text", msg.textContent)
                    put("timestamp", msg.timestamp)
                    if (!msg.replyToId.isNullOrBlank()) put("replyToId", msg.replyToId)
                    if (!msg.replyToPreview.isNullOrBlank()) put("replyToPreview", msg.replyToPreview)
                    if (!msg.replyToSender.isNullOrBlank()) put("replyToSender", msg.replyToSender)
                    if (msg.expiresAt > 0L) put("expiresAt", msg.expiresAt)
                    if (isVoice) {
                        put("voiceB64", voiceB64)
                        put("voiceDurationMs", msg.voiceDurationMs)
                    }
                }.toString().toByteArray(Charsets.UTF_8)
                val deliveredDirect = runCatching {
                    val encrypted = CryndalCrypto.encryptGcm(session.keys.txKey, payloadJson, "chat".toByteArray())
                    writeSessionFrame(session, PacketType.CHAT_TEXT, encrypted)
                }.isSuccess
                if (deliveredDirect) {
                    val acked = withTimeoutOrNull(1200L) { ackDef.await() } != null
                    pendingDirectAcks.remove(msg.id)
                    if (acked) {
                        val existing = messageDao.getMessageById(msg.id)
                        if (existing?.deliveryStatus != DeliveryStatus.SEEN) {
                            messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.DELIVERED)
                        }
                        lastRelayRetryAt.remove(msg.id)
                        continue
                    } else if (!session.isLoopbackEcho && session.transportMode != TransportMode.BLUETOOTH_MESH) {
                        sessions.remove(peerId, session)
                        session.closeStream?.invoke()
                        updateConnectedState()
                    } else {
                        messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.SENT_RELAY)
                        continue
                    }
                } else {
                    pendingDirectAcks.remove(msg.id)
                    sessions.remove(peerId, session)
                    session.closeStream?.invoke()
                    updateConnectedState()
                }
            }

            if (msg.deliveryStatus == DeliveryStatus.SENT_RELAY && sessions[peerId] == null) {
                val lastTry = lastRelayRetryAt[msg.id] ?: msg.timestamp
                val cooldownElapsed = (now - lastTry) > 15_000L
                if (!forceRetryUnacked || !cooldownElapsed) continue
            }

            lastRelayRetryAt[msg.id] = now
            val sent = if (isVoice) {
                trySendVoiceViaRelay(peerId, msg.id, voiceB64, msg.voiceDurationMs, msg.timestamp, msg.expiresAt, identity, peer)
            } else {
                trySendViaMeshOrRelay(
                    peerId = peerId,
                    msgId = msg.id,
                    text = msg.textContent,
                    timestamp = msg.timestamp,
                    identity = identity,
                    peer = peer,
                    replyToId = msg.replyToId.orEmpty(),
                    replyToPreview = msg.replyToPreview.orEmpty(),
                    replyToSender = msg.replyToSender.orEmpty(),
                    expiresAt = msg.expiresAt
                )
            }
            if (sent) {
                messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.SENT_RELAY)
            } else if (msg.deliveryStatus != DeliveryStatus.QUEUED) {
                messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.QUEUED)
            }
        }
    }

    private suspend fun trySendVoiceViaRelay(
        peerId: String,
        msgId: String,
        voiceB64: String,
        durationMs: Long,
        timestamp: Long,
        expiresAt: Long,
        identity: LocalNodeIdentity,
        peer: PeerEntity?
    ): Boolean {
        if (peer != null && identity.wanRendezvousEnabled && peer.relayPubHex.length == 64 && peer.identityPublicKey.isNotEmpty()) {
            val ok = rendezvous.sendSealedVoiceNote(
                peerRelayPubHex = peer.relayPubHex,
                peerIdentityPubB64 = peer.identityPublicKey,
                messageId = msgId,
                voiceB64 = voiceB64,
                durationMs = durationMs,
                timestamp = timestamp,
                expiresAt = expiresAt
            )
            if (ok && peer.ntfyTopic.isNotBlank()) {
                ntfyPush.sendWakePing(identity.ntfyServerUrl, peer.ntfyTopic)
            }
            return ok
        }
        return false
    }

    private suspend fun trySendViaMeshOrRelay(
        peerId: String,
        msgId: String,
        text: String,
        timestamp: Long,
        identity: LocalNodeIdentity,
        peer: PeerEntity?,
        replyToId: String = "",
        replyToPreview: String = "",
        replyToSender: String = "",
        expiresAt: Long = 0L
    ): Boolean {
        if (peer != null && sessions.isNotEmpty() && peer.identityPublicKey.isNotEmpty()) {
            val meshKey = deriveMeshEndToEndKey(identity.privateKeyB64, peer.identityPublicKey)
            if (meshKey != null) {
                val packetId = UUID.randomUUID().toString()
                seenMeshPacketIds.add(packetId)
                val encrypted = CryndalCrypto.encryptGcm(meshKey, text.toByteArray(Charsets.UTF_8), "mesh_e2ee".toByteArray())
                val envBytes = JSONObject().apply {
                    put("packetId", packetId)
                    put("targetPeerId", peerId)
                    put("senderId", identity.nodeId)
                    put("senderName", identity.displayName)
                    put("senderIdentityPub", identity.publicKeyB64)
                    put("senderRelayPub", identity.relayPubHex.ifEmpty { rendezvous.getRelayPubHex() })
                    put("ttl", DEFAULT_MESH_TTL)
                    put("msgId", msgId)
                    put("cipherB64", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    put("ts", timestamp)
                }.toString().toByteArray(Charsets.UTF_8)
                var hopped = false
                sessions.values.forEach { neighbor ->
                    runCatching {
                        writeSessionFrame(neighbor, PacketType.MESH_ENVELOPE, envBytes)
                        hopped = true
                    }
                }
                if (hopped && (!identity.wanRendezvousEnabled || peer.relayPubHex.length != 64)) {
                    return true
                }
            }
        }

        if (peer != null && identity.wanRendezvousEnabled && peer.relayPubHex.length == 64 && peer.identityPublicKey.isNotEmpty()) {
            val ok = rendezvous.sendSealedTextMessage(
                peerRelayPubHex = peer.relayPubHex,
                peerIdentityPubB64 = peer.identityPublicKey,
                messageId = msgId,
                text = text,
                timestamp = timestamp,
                replyToId = replyToId,
                replyToPreview = replyToPreview,
                replyToSender = replyToSender,
                expiresAt = expiresAt
            )
            if (ok && peer.ntfyTopic.isNotBlank()) {
                ntfyPush.sendWakePing(identity.ntfyServerUrl, peer.ntfyTopic)
            }
            return ok
        }
        return false
    }

    private fun resolveExpiryTimestamp(peer: PeerEntity?, identity: LocalNodeIdentity, now: Long): Long {
        val timerMs = peer?.disappearAfterMs?.takeIf { it > 0L } ?: identity.defaultDisappearMs
        return if (timerMs > 0L) now + timerMs else 0L
    }

    suspend fun sendTextMessage(
        peerId: String,
        text: String,
        replyToId: String? = null,
        replyToPreview: String? = null,
        replyToSender: String? = null
    ): Result<Unit> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Empty message"))
        val identity = currentIdentity ?: return Result.failure(IllegalStateException("Profile not set up"))
        val myId = identity.nodeId
        val msgId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val peer = peerDao.getPeer(peerId)
        val expiresAt = resolveExpiryTimestamp(peer, identity, now)

        messageDao.upsertMessage(
            MessageEntity(
                id = msgId,
                peerId = peerId,
                senderId = myId,
                isOutgoing = true,
                type = MessageType.TEXT,
                textContent = clean,
                deliveryStatus = DeliveryStatus.QUEUED,
                isEncryptedVerified = true,
                replyToId = replyToId,
                replyToPreview = replyToPreview,
                replyToSender = replyToSender,
                expiresAt = expiresAt,
                timestamp = now
            )
        )
        peer?.let {
            peerDao.upsertPeer(it.copy(lastMessagePreview = clean, lastMessageTime = now))
        }

        val session = sessions[peerId]
        if (session != null) {
            val ackDef = CompletableDeferred<Unit>()
            pendingDirectAcks[msgId] = ackDef

            val payloadJson = JSONObject().apply {
                put("id", msgId)
                put("type", MessageType.TEXT)
                put("text", clean)
                put("timestamp", now)
                if (!replyToId.isNullOrBlank()) put("replyToId", replyToId)
                if (!replyToPreview.isNullOrBlank()) put("replyToPreview", replyToPreview)
                if (!replyToSender.isNullOrBlank()) put("replyToSender", replyToSender)
                if (expiresAt > 0L) put("expiresAt", expiresAt)
            }.toString().toByteArray(Charsets.UTF_8)

            val sentDirect = runCatching {
                val encrypted = CryndalCrypto.encryptGcm(session.keys.txKey, payloadJson, "chat".toByteArray())
                writeSessionFrame(session, PacketType.CHAT_TEXT, encrypted)
            }.isSuccess

            if (sentDirect) {
                messageDao.updateDeliveryStatus(msgId, DeliveryStatus.SENT_RELAY)
                scope.launch(Dispatchers.IO) {
                    try {
                        val acked = withTimeoutOrNull(1200L) { ackDef.await() } != null
                        if (acked) {
                            messageDao.updateDeliveryStatus(msgId, DeliveryStatus.DELIVERED)
                        } else if (!session.isLoopbackEcho && session.transportMode != TransportMode.BLUETOOTH_MESH) {
                            sessions.remove(peerId, session)
                            session.closeStream?.invoke()
                            updateConnectedState()
                            val sentRelay = trySendViaMeshOrRelay(
                                peerId = peerId,
                                msgId = msgId,
                                text = clean,
                                timestamp = now,
                                identity = identity,
                                peer = peer,
                                replyToId = replyToId.orEmpty(),
                                replyToPreview = replyToPreview.orEmpty(),
                                replyToSender = replyToSender.orEmpty(),
                                expiresAt = expiresAt
                            )
                            messageDao.updateDeliveryStatus(
                                msgId,
                                if (sentRelay) DeliveryStatus.SENT_RELAY else DeliveryStatus.QUEUED
                            )
                        }
                    } finally {
                        pendingDirectAcks.remove(msgId)
                    }
                }
                return Result.success(Unit)
            } else {
                pendingDirectAcks.remove(msgId)
                sessions.remove(peerId, session)
                session.closeStream?.invoke()
                updateConnectedState()
            }
        }

        lastRelayRetryAt[msgId] = now
        scope.launch(Dispatchers.IO) {
            if (trySendViaMeshOrRelay(
                    peerId = peerId,
                    msgId = msgId,
                    text = clean,
                    timestamp = now,
                    identity = identity,
                    peer = peer,
                    replyToId = replyToId.orEmpty(),
                    replyToPreview = replyToPreview.orEmpty(),
                    replyToSender = replyToSender.orEmpty(),
                    expiresAt = expiresAt
                )
            ) {
                messageDao.updateDeliveryStatus(msgId, DeliveryStatus.SENT_RELAY)
            }
        }

        return Result.success(Unit)
    }

    suspend fun sendVoiceNote(peerId: String, audioFile: File, durationMs: Long): Result<Unit> {
        val identity = currentIdentity ?: return Result.failure(IllegalStateException("Profile not set up"))
        val bytes = runCatching { audioFile.readBytes() }.getOrNull()
            ?: return Result.failure(IllegalStateException("Could not read voice note"))
        val voiceB64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val msgId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val peer = peerDao.getPeer(peerId)
        val expiresAt = resolveExpiryTimestamp(peer, identity, now)

        messageDao.upsertMessage(
            MessageEntity(
                id = msgId,
                peerId = peerId,
                senderId = identity.nodeId,
                isOutgoing = true,
                type = MessageType.VOICE_NOTE,
                textContent = "Voice note",
                fileLocalPath = audioFile.absolutePath,
                fileMimeType = "audio/mp4",
                fileSize = bytes.size.toLong(),
                transferStatus = TransferStatus.COMPLETED,
                deliveryStatus = DeliveryStatus.QUEUED,
                isEncryptedVerified = true,
                expiresAt = expiresAt,
                voiceDurationMs = durationMs,
                timestamp = now
            )
        )
        peer?.let {
            peerDao.upsertPeer(it.copy(lastMessagePreview = "Voice note", lastMessageTime = now))
        }

        val session = sessions[peerId]
        if (session != null) {
            val payloadJson = JSONObject().apply {
                put("id", msgId)
                put("type", MessageType.VOICE_NOTE)
                put("text", "Voice note")
                put("voiceB64", voiceB64)
                put("voiceDurationMs", durationMs)
                put("timestamp", now)
                if (expiresAt > 0L) put("expiresAt", expiresAt)
            }.toString().toByteArray(Charsets.UTF_8)
            val sentDirect = runCatching {
                val encrypted = CryndalCrypto.encryptGcm(session.keys.txKey, payloadJson, "chat".toByteArray())
                writeSessionFrame(session, PacketType.CHAT_TEXT, encrypted)
            }.isSuccess
            if (sentDirect) {
                messageDao.updateDeliveryStatus(msgId, DeliveryStatus.DELIVERED)
                return Result.success(Unit)
            }
        }

        lastRelayRetryAt[msgId] = now
        scope.launch(Dispatchers.IO) {
            if (trySendVoiceViaRelay(peerId, msgId, voiceB64, durationMs, now, expiresAt, identity, peer)) {
                messageDao.updateDeliveryStatus(msgId, DeliveryStatus.SENT_RELAY)
            }
        }
        return Result.success(Unit)
    }

    private fun dispatchChatAction(
        peerId: String,
        actionType: String,
        messageId: String = "",
        text: String = "",
        emoji: String = "",
        timestamp: Long = System.currentTimeMillis()
    ) {
        val identity = currentIdentity ?: return
        scope.launch(Dispatchers.IO) {
            val session = sessions[peerId]
            if (session != null) {
                val obj = JSONObject().apply {
                    put("actionType", actionType)
                    if (messageId.isNotEmpty()) put("messageId", messageId)
                    if (text.isNotEmpty()) put("text", text)
                    if (emoji.isNotEmpty()) put("emoji", emoji)
                    put("timestamp", timestamp)
                }.toString().toByteArray(Charsets.UTF_8)
                runCatching {
                    val enc = CryndalCrypto.encryptGcm(session.keys.txKey, obj, "action".toByteArray())
                    writeSessionFrame(session, PacketType.CHAT_ACTION, enc)
                }
            }
            val peer = peerDao.getPeer(peerId)
            if (peer != null && identity.wanRendezvousEnabled && peer.relayPubHex.length == 64 && peer.identityPublicKey.isNotEmpty()) {
                rendezvous.sendChatAction(
                    peerRelayPubHex = peer.relayPubHex,
                    peerIdentityPubB64 = peer.identityPublicKey,
                    actionType = actionType,
                    messageId = messageId,
                    text = text,
                    emoji = emoji,
                    timestamp = timestamp
                )
            }
        }
    }

    fun sendEditMessage(peerId: String, messageId: String, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            messageDao.updateMessageContent(messageId, clean)
            dispatchChatAction(peerId, "EDIT", messageId = messageId, text = clean)
        }
    }

    fun sendDeleteMessage(peerId: String, messageId: String) {
        scope.launch(Dispatchers.IO) {
            messageDao.getMessageById(messageId)?.fileLocalPath?.let { path ->
                runCatching { File(path).delete() }
            }
            messageDao.markMessageDeleted(messageId)
            dispatchChatAction(peerId, "DELETE", messageId = messageId)
        }
    }

    fun toggleReaction(peerId: String, messageId: String, emoji: String) {
        scope.launch(Dispatchers.IO) {
            val msg = messageDao.getMessageById(messageId) ?: return@launch
            val updated = ReactionsHelper.toggle(msg.reactionsJson, "me", emoji)
            val myEmoji = ReactionsHelper.parse(updated)["me"].orEmpty()
            messageDao.updateMessageReactions(messageId, updated)
            dispatchChatAction(peerId, "REACT", messageId = messageId, emoji = myEmoji)
        }
    }

    fun sendSeenReceipt(peerId: String, upToTimestamp: Long) {
        val identity = currentIdentity ?: return
        if (!identity.sendReadReceipts) return
        dispatchChatAction(peerId, "SEEN", timestamp = upToTimestamp)
    }

    fun sendTypingIndicator(peerId: String) {
        val identity = currentIdentity ?: return
        if (!identity.sendTypingIndicators) return
        val now = System.currentTimeMillis()
        if (now - lastTypingSentAt < 2_500L) return
        lastTypingSentAt = now
        dispatchChatAction(peerId, "TYPING", timestamp = now)
    }

    fun togglePinMessage(peerId: String, messageId: String, pinned: Boolean) {
        scope.launch(Dispatchers.IO) {
            messageDao.unpinAllForPeer(peerId)
            if (pinned) {
                messageDao.setMessagePinned(messageId, true)
            }
        }
    }

    fun setDisappearTimer(peerId: String, durationMs: Long) {
        scope.launch(Dispatchers.IO) {
            peerDao.setDisappearTimer(peerId, durationMs)
        }
    }

    fun sendFile(peerId: String, payload: OutgoingFilePayload) {
        val session = sessions[peerId] ?: return
        val myId = currentIdentity?.nodeId ?: "local"
        scope.launch(Dispatchers.IO) {
            val fileId = UUID.randomUUID().toString().take(12)
            val cleanName = sanitizeFileName(payload.displayName)
            val now = System.currentTimeMillis()

            val localCopy = File(vaultDir, "${fileId}_$cleanName")
            val rawBytes = runCatching {
                context.contentResolver.openInputStream(payload.uri)?.use { input ->
                    val bos = ByteArrayOutputStream()
                    FileOutputStream(localCopy).use { out ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            bos.write(buf, 0, r)
                        }
                    }
                    bos.toByteArray()
                }
            }.getOrNull() ?: return@launch

            val sha256 = CryndalCrypto.sha256Hex(rawBytes)
            val totalChunks = ((rawBytes.size + CHUNK_SIZE - 1) / CHUNK_SIZE).coerceAtLeast(1)

            messageDao.upsertMessage(
                MessageEntity(
                    id = "file_$fileId",
                    peerId = peerId,
                    senderId = myId,
                    isOutgoing = true,
                    type = MessageType.FILE,
                    textContent = cleanName,
                    fileId = fileId,
                    fileName = cleanName,
                    fileSize = rawBytes.size.toLong(),
                    fileMimeType = payload.mimeType,
                    fileLocalPath = localCopy.absolutePath,
                    fileSha256 = sha256,
                    fileProgress = 0f,
                    transferStatus = TransferStatus.TRANSFERRING,
                    isEncryptedVerified = true,
                    timestamp = now
                )
            )

            runCatching {
                val metaJson = JSONObject().apply {
                    put("fileId", fileId)
                    put("fileName", cleanName)
                    put("mimeType", payload.mimeType)
                    put("size", rawBytes.size.toLong())
                    put("sha256", sha256)
                    put("totalChunks", totalChunks)
                }.toString().toByteArray(Charsets.UTF_8)

                val encMeta = CryndalCrypto.encryptGcm(session.keys.fileKey, metaJson, "file_meta".toByteArray())
                writeSessionFrame(session, PacketType.FILE_META, encMeta)

                var offset = 0
                var chunkIndex = 0
                while (offset < rawBytes.size) {
                    val end = minOf(offset + CHUNK_SIZE, rawBytes.size)
                    val slice = rawBytes.copyOfRange(offset, end)
                    val chunkBody = P2pFraming.encodeFileChunkBody(fileId, chunkIndex, slice)
                    val encChunk = CryndalCrypto.encryptGcm(session.keys.fileKey, chunkBody, "file_chunk".toByteArray())
                    writeSessionFrame(session, PacketType.FILE_CHUNK, encChunk)

                    chunkIndex++
                    offset = end
                    val progress = (chunkIndex.toFloat() / totalChunks.toFloat()).coerceIn(0f, 0.99f)
                    messageDao.updateFileProgress(fileId, progress, TransferStatus.TRANSFERRING)
                }

                val doneJson = JSONObject().apply {
                    put("fileId", fileId)
                    put("sha256", sha256)
                }.toString().toByteArray(Charsets.UTF_8)
                val encDone = CryndalCrypto.encryptGcm(session.keys.fileKey, doneJson, "file_done".toByteArray())
                writeSessionFrame(session, PacketType.FILE_COMPLETE, encDone)

                messageDao.markFileCompleted(
                    fileId = fileId,
                    status = TransferStatus.COMPLETED,
                    localPath = localCopy.absolutePath,
                    sha256 = sha256
                )
                peerDao.getPeer(peerId)?.let { peer ->
                    peerDao.upsertPeer(
                        peer.copy(
                            lastMessagePreview = "Sent encrypted file: $cleanName",
                            lastMessageTime = System.currentTimeMillis()
                        )
                    )
                }
            }.onFailure {
                messageDao.updateFileProgress(fileId, 0f, TransferStatus.FAILED)
            }
        }
    }

    private suspend fun runEchoResponderLoop(
        input: DataInputStream,
        out: DataOutputStream,
        closeFn: () -> Unit,
        keys: SessionKeyBundle
    ) {
        try {
            val activeEchoFiles = HashMap<String, Pair<String, ByteArrayOutputStream>>()
            while (scope.isActive) {
                val frame = P2pFraming.readFrame(input) ?: break
                when (frame.type) {
                    PacketType.CHAT_TEXT -> {
                        val plain = CryndalCrypto.decryptGcm(keys.rxKey, frame.payload, "chat".toByteArray())
                        val incoming = JSONObject(String(plain, Charsets.UTF_8))
                        val replyText = "Echo [AES-256-GCM Verified]: ${incoming.getString("text")}"
                        val replyJson = JSONObject().apply {
                            put("id", UUID.randomUUID().toString())
                            put("text", replyText)
                            put("timestamp", System.currentTimeMillis())
                        }.toString().toByteArray(Charsets.UTF_8)
                        delay(180)
                        val encryptedReply = CryndalCrypto.encryptGcm(keys.txKey, replyJson, "chat".toByteArray())
                        P2pFraming.writeFrame(out, PacketType.CHAT_TEXT, encryptedReply)
                    }
                    PacketType.FILE_META -> {
                        val plain = CryndalCrypto.decryptGcm(keys.fileKey, frame.payload, "file_meta".toByteArray())
                        val meta = JSONObject(String(plain, Charsets.UTF_8))
                        activeEchoFiles[meta.getString("fileId")] =
                            meta.getString("fileName") to ByteArrayOutputStream()
                    }
                    PacketType.FILE_CHUNK -> {
                        val plain = CryndalCrypto.decryptGcm(keys.fileKey, frame.payload, "file_chunk".toByteArray())
                        val decoded = P2pFraming.decodeFileChunkBody(plain)
                        activeEchoFiles[decoded.fileId]?.second?.write(decoded.data)
                    }
                    PacketType.FILE_COMPLETE -> {
                        val plain = CryndalCrypto.decryptGcm(keys.fileKey, frame.payload, "file_done".toByteArray())
                        val done = JSONObject(String(plain, Charsets.UTF_8))
                        val fileId = done.getString("fileId")
                        val pair = activeEchoFiles.remove(fileId)
                        if (pair != null) {
                            val sha = CryndalCrypto.sha256Hex(pair.second.toByteArray())
                            val ack = JSONObject().apply {
                                put("id", UUID.randomUUID().toString())
                                put("text", "Loopback Vault verified '${pair.first}' (SHA-256: ${sha.take(12)}...)")
                                put("timestamp", System.currentTimeMillis())
                            }.toString().toByteArray(Charsets.UTF_8)
                            val encryptedAck = CryndalCrypto.encryptGcm(keys.txKey, ack, "chat".toByteArray())
                            P2pFraming.writeFrame(out, PacketType.CHAT_TEXT, encryptedAck)
                        }
                    }
                    PacketType.PING -> P2pFraming.writeFrame(out, PacketType.PONG, ByteArray(0))
                    else -> Unit
                }
            }
        } catch (_: Exception) {
        } finally {
            closeFn()
        }
    }

    private fun deriveMeshEndToEndKey(myPrivB64: String, peerPubB64: String): SecretKey? {
        return runCatching {
            val priv = CryndalCrypto.decodePrivateKey(myPrivB64)
            val pub = CryndalCrypto.decodePublicKey(peerPubB64)
            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(priv)
            ka.doPhase(pub, true)
            val secret = ka.generateSecret()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec("cryndal-mesh-hop-v1".toByteArray(), "HmacSHA256"))
            SecretKeySpec(mac.doFinal(secret), "AES")
        }.getOrNull()
    }

    private fun updateConnectedState() {
        val ids = sessions.keys.toSet()
        _connectedPeerIds.value = ids
        _nodeStatus.update { it.copy(activeSessionCount = ids.size) }
    }

    private fun parseServiceName(raw: String): Pair<String, String> {
        val parts = raw.split("|")
        return if (parts.size >= 3 && parts[0] == "Cryndal") {
            parts[1] to parts[2]
        } else {
            raw to raw
        }
    }

    private fun enumerateLocalIpv4Addresses(): List<String> {
        val ips = mutableListOf<String>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        addr.hostAddress?.let { ips.add(it) }
                    }
                }
            }
        }
        return ips.distinct()
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "encrypted_file.bin" }

    /**
     * Lightweight background sync used by JobScheduler / ForegroundService watchdog.
     * Acquires only a brief 8s partial WakeLock burst so aggressive OEM battery managers
     * (Transsion XOS, itel OS, HiOS, MIUI) do not flag Cryndal as a persistent battery drain.
     */
    fun onBackgroundHeartbeat() {
        val identity = currentIdentity ?: return
        if (!identity.isInitialized) return
        scope.launch(Dispatchers.IO) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val burstLock = runCatching {
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cryndal:sync_burst")?.apply {
                    setReferenceCounted(false)
                    acquire(8_000L)
                }
            }.getOrNull()
            try {
                runCatching { messageDao.deleteExpiredMessages(System.currentTimeMillis()) }
                if (identity.wanRendezvousEnabled) {
                    rendezvous.ensureConnectedNow(waitMs = 3000L)
                    rendezvous.pollStoredEventsNow(force = true)
                }
                flushAllQueuedMessages(forceRetryUnacked = false)
            } finally {
                runCatching {
                    if (burstLock?.isHeld == true) burstLock.release()
                }
            }
        }
    }

    fun shutdown() {
        networkRefreshJob?.cancel()
        networkCallback?.let { cb ->
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        typingClearJobs.values.forEach { it.cancel() }
        typingClearJobs.clear()
        _typingPeerIds.value = emptySet()
        voiceNotes.cancelRecording()
        voiceNotes.stopPlayback()
        ntfyPush.stop()
        stopDiscovery()
        unregisterNsd()
        bluetoothMesh.stop()
        wifiDirectMesh.stop()
        rendezvous.stop()
        wanMaintainJob?.cancel()
        udpTransport.stop()
        acceptJob?.cancel()
        runCatching { serverSocket?.close() }
        sessions.values.forEach { it.closeStream?.invoke() }
        sessions.clear()
        udpSessionsByAddr.clear()
        lastUdpHelloReplies.clear()
        updateConnectedState()
    }
}
