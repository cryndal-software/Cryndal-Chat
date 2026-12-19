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
import com.cryndal.chat.data.local.CallLogDao
import com.cryndal.chat.data.local.CallLogEntity
import com.cryndal.chat.data.local.DeliveryStatus
import com.cryndal.chat.data.local.LocalNodeIdentity
import com.cryndal.chat.data.local.MessageDao
import com.cryndal.chat.data.local.MessageEntity
import com.cryndal.chat.data.local.MessageType
import com.cryndal.chat.data.local.PeerDao
import com.cryndal.chat.data.local.PeerEntity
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
    private val messageDao: MessageDao,
    private val callLogDao: CallLogDao,
    val voiceEngine: VoiceCallEngine
) {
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
    private val ringtonePlayer = CryndalRingtonePlayer(context, scope)

    private val sessions = ConcurrentHashMap<String, PeerSession>()
    private val udpSessionsByAddr = ConcurrentHashMap<String, String>()
    private val pendingUdpHandshakes = ConcurrentHashMap<String, PendingUdpHandshake>()
    private val lastUdpHelloReplies = ConcurrentHashMap<String, CachedUdpHelloReply>()
    private val incomingFiles = ConcurrentHashMap<String, IncomingFileBuffer>()
    private val seenMeshPacketIds = ConcurrentHashMap.newKeySet<String>()
    private val processedIncomingMsgIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingDirectAcks = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val pendingRelayCallPeers = ConcurrentHashMap<String, RendezvousSignal>()
    private val pendingCallSalts = ConcurrentHashMap<String, String>()
    private val lastRelayRetryAt = ConcurrentHashMap<String, Long>()
    private val seenCallIds = ConcurrentHashMap.newKeySet<String>()
    private val secureRandom = SecureRandom()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkRefreshJob: Job? = null
    private var callTimeoutJob: Job? = null
    private val flushInProgress = AtomicBoolean(false)
    @Volatile
    private var lastNetworkSignature: String = ""
    @Volatile
    private var lastBeaconBroadcastAt: Long = 0L

    val udpTransport = UdpTunnelTransport(
        scope = scope,
        onReliableFrameReceived = { addr, frame -> handleUdpFrame(addr, frame) },
        onVoiceBytesReceived = { bytes -> voiceEngine.onEncryptedVoicePacketReceived(bytes) }
    )

    val rendezvous = DecentralizedRendezvous(
        scope = scope,
        onSignalReceived = { sig -> handleRendezvousSignal(sig) }
    )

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

    private val _callState = MutableStateFlow<CallState>(CallState.Idle)
    val callState: StateFlow<CallState> = _callState.asStateFlow()

    private val _callFeedback = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val callFeedback: SharedFlow<String> = _callFeedback.asSharedFlow()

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
            currentIdentity?.avatarB64 != identity.avatarB64
        currentIdentity = identity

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
                identityPubB64 = identity.publicKeyB64
            )
            if (identityChanged) {
                publishPhoneCardIfConfigured()
            }
        } else {
            rendezvous.stop()
        }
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
            if (currentIdentity?.wanRendezvousEnabled == true) {
                rendezvous.pollStoredEventsNow()
            }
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
                    lastUdpHelloReplies.entries.removeIf { it.value.createdAtMs < cutoff }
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
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = existing?.unreadCount ?: 0,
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
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = existing?.unreadCount ?: 0,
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
                // Always send delivery receipt so sender gets double-check (Delivered) even across cities
                if (sig.senderRelayPubHex.length == 64 && sig.senderIdentityPubB64.isNotEmpty()) {
                    rendezvous.sendDeliveryAck(
                        peerRelayPubHex = sig.senderRelayPubHex,
                        peerIdentityPubB64 = sig.senderIdentityPubB64,
                        messageId = sig.messageId
                    )
                }
                if (isDuplicate) return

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
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = (existing?.unreadCount ?: 0) + 1,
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
            }
            "E2EE_ACK" -> {
                if (sig.messageId.isNotEmpty()) {
                    pendingDirectAcks.remove(sig.messageId)?.complete(Unit)
                    messageDao.updateDeliveryStatus(sig.messageId, DeliveryStatus.DELIVERED)
                }
            }
            "CALL_INVITE" -> {
                val ageMs = kotlin.math.abs(System.currentTimeMillis() - sig.timestamp)
                if (sig.callId.isEmpty() || ageMs > 90_000L) return
                if (sig.callSalt.isNotEmpty()) {
                    pendingCallSalts[sig.callId] = sig.callSalt
                }
                if (!seenCallIds.add(sig.callId)) {
                    // Already ringing/handled for this callId: only refresh punch endpoint if still ringing
                    val cur = _callState.value
                    if (cur is CallState.IncomingRinging && cur.callId == sig.callId) {
                        val prev = pendingRelayCallPeers[sig.senderNodeId]
                        if (prev == null ||
                            (sig.publicIp.isNotEmpty() && sig.publicIp != prev.publicIp) ||
                            (sig.publicUdpPort > 0 && sig.publicUdpPort != prev.publicUdpPort)
                        ) {
                            pendingRelayCallPeers[sig.senderNodeId] = sig
                            if (sig.publicIp.isNotEmpty() && sig.publicUdpPort > 0) {
                                udpTransport.sendPunchBurstAsync(sig.publicIp, sig.publicUdpPort)
                            }
                            scope.launch(Dispatchers.IO) { ensureDirectSessionForCall(sig, identity) }
                        }
                    }
                    return
                }
                if (seenCallIds.size > 500) seenCallIds.clear()

                pendingRelayCallPeers[sig.senderNodeId] = sig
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
                        transportMode = activeSession?.transportMode ?: TransportMode.RELAY_E2EE,
                        isVerified = existing?.isVerified ?: false,
                        unreadCount = existing?.unreadCount ?: 0,
                        lastMessagePreview = existing?.lastMessagePreview ?: "Incoming voice call",
                        lastMessageTime = existing?.lastMessageTime ?: sig.timestamp,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )

                if (_callState.value is CallState.Idle) {
                    _callState.value = CallState.IncomingRinging(
                        peerId = sig.senderNodeId,
                        peerName = resolvedName,
                        callId = sig.callId
                    )
                    ringtonePlayer.startIncomingRing()
                    CryndalNotificationHelper.showIncomingCallNotification(
                        context = context,
                        peerId = sig.senderNodeId,
                        callerName = resolvedName,
                        notificationsEnabled = identity.notificationsEnabled
                    )
                    // Start UDP punch & direct P2P warm-up immediately while phone rings
                    if (sig.publicIp.isNotEmpty() && sig.publicUdpPort > 0) {
                        udpTransport.sendPunchBurstAsync(sig.publicIp, sig.publicUdpPort)
                    }
                    scope.launch(Dispatchers.IO) {
                        ensureDirectSessionForCall(sig, identity)
                    }
                    scheduleCallRingTimeout(sig.callId, sig.senderNodeId, resolvedName, direction = "INCOMING")
                } else {
                    val st = _nodeStatus.value
                    rendezvous.sendCallSignal(
                        signalType = "CALL_DECLINE",
                        peerRelayPubHex = sig.senderRelayPubHex,
                        peerIdentityPubB64 = sig.senderIdentityPubB64,
                        callId = sig.callId,
                        publicIp = st.publicIp,
                        publicUdpPort = st.publicUdpPort,
                        localIp = st.localAddresses.firstOrNull().orEmpty(),
                        localTcpPort = st.tcpPort
                    )
                }
            }
            "CALL_ACCEPT" -> {
                pendingRelayCallPeers[sig.senderNodeId] = sig
                if (sig.callSalt.isNotEmpty() && sig.callId.isNotEmpty()) {
                    pendingCallSalts.putIfAbsent(sig.callId, sig.callSalt)
                }
                val current = _callState.value
                if (current is CallState.OutgoingRinging && current.callId == sig.callId) {
                    callTimeoutJob?.cancel()
                    ringtonePlayer.stop()
                    CryndalNotificationHelper.cancelCallNotification(context)
                    scope.launch(Dispatchers.IO) {
                        val session = ensureDirectSessionForCall(sig, identity)
                        if (session != null) {
                            beginActiveAudioCall(session, sig.callId, System.currentTimeMillis())
                        } else {
                            // Try one more quick UDP punch burst in case caller/callee NATs aligned slightly later
                            if (sig.publicIp.isNotEmpty() && sig.publicUdpPort > 0) {
                                udpTransport.sendPunchBurstAsync(sig.publicIp, sig.publicUdpPort)
                            }
                            delay(650)
                            val retrySession = ensureDirectSessionForCall(sig, identity)
                            if (retrySession != null) {
                                beginActiveAudioCall(retrySession, sig.callId, System.currentTimeMillis())
                            } else {
                                pendingCallSalts.remove(sig.callId)
                                _callState.value = CallState.Idle
                                _callFeedback.tryEmit("Call accepted, but your network NAT blocked direct voice. Try Wi-Fi or hotspot.")
                                logCallEvent(sig.senderNodeId, resolvedName, "OUTGOING", "MISSED", 0L)
                            }
                        }
                    }
                }
            }
            "CALL_DECLINE" -> {
                val current = _callState.value
                if (current is CallState.OutgoingRinging && (sig.callId.isEmpty() || current.callId == sig.callId)) {
                    callTimeoutJob?.cancel()
                    ringtonePlayer.stop()
                    CryndalNotificationHelper.cancelCallNotification(context)
                    pendingCallSalts.remove(current.callId)
                    _callState.value = CallState.Idle
                    logCallEvent(sig.senderNodeId, resolvedName, "OUTGOING", "DECLINED", 0L)
                }
            }
            "CALL_END" -> {
                callTimeoutJob?.cancel()
                ringtonePlayer.stop()
                CryndalNotificationHelper.cancelCallNotification(context)
                if (sig.callId.isNotEmpty()) pendingCallSalts.remove(sig.callId)
                val current = _callState.value
                if (current is CallState.Active && current.peerId == sig.senderNodeId) {
                    val dur = ((System.currentTimeMillis() - current.startedAtMillis) / 1000L).coerceAtLeast(1L)
                    pendingCallSalts.remove(current.callId)
                    voiceEngine.stopCallAudio()
                    _callState.value = CallState.Idle
                    logCallEvent(sig.senderNodeId, resolvedName, "INCOMING", "COMPLETED", dur)
                } else if (current is CallState.IncomingRinging && current.peerId == sig.senderNodeId) {
                    pendingCallSalts.remove(current.callId)
                    _callState.value = CallState.Idle
                    logCallEvent(sig.senderNodeId, resolvedName, "INCOMING", "MISSED", 0L)
                }
            }
        }
    }

    private suspend fun ensureDirectSessionForCall(sig: RendezvousSignal, identity: LocalNodeIdentity): PeerSession? {
        sessions[sig.senderNodeId]?.let { return it }
        // Run LAN TCP, WAN TCP, and UDP hole punch concurrently for fastest call connection
        coroutineScope {
            val lanJob = if (sig.localIp.isNotEmpty() && sig.localTcpPort > 0) {
                async {
                    runCatching {
                        val socket = Socket()
                        socket.connect(InetSocketAddress(sig.localIp, sig.localTcpPort), 1800)
                        performStreamHandshake(
                            remoteHost = sig.localIp,
                            remotePort = sig.localTcpPort,
                            input = DataInputStream(socket.getInputStream()),
                            out = DataOutputStream(socket.getOutputStream()),
                            closeFn = { runCatching { socket.close() } },
                            identity = identity,
                            isLoopbackClient = false,
                            isLoopbackServerEcho = false,
                            transportMode = TransportMode.LAN_TCP,
                            knownRelayPub = sig.senderRelayPubHex,
                            knownPhone = sig.senderPhone
                        )
                    }.isSuccess
                }
            } else null

            val wanTcpJob = if (sig.publicIp.isNotEmpty() && sig.localTcpPort > 0 && sig.publicIp != sig.localIp) {
                async {
                    runCatching {
                        val socket = Socket()
                        socket.connect(InetSocketAddress(sig.publicIp, sig.localTcpPort), 1800)
                        performStreamHandshake(
                            remoteHost = sig.publicIp,
                            remotePort = sig.localTcpPort,
                            input = DataInputStream(socket.getInputStream()),
                            out = DataOutputStream(socket.getOutputStream()),
                            closeFn = { runCatching { socket.close() } },
                            identity = identity,
                            isLoopbackClient = false,
                            isLoopbackServerEcho = false,
                            transportMode = TransportMode.WAN_TCP,
                            knownRelayPub = sig.senderRelayPubHex,
                            knownPhone = sig.senderPhone
                        )
                    }.isSuccess
                }
            } else null

            val udpJob = if (sig.publicIp.isNotEmpty() && sig.publicUdpPort > 0) {
                async {
                    val punched = udpTransport.punchHole(sig.publicIp, sig.publicUdpPort, timeoutMs = 4200L)
                    if (punched != null) {
                        performUdpHandshake(
                            remoteAddr = punched,
                            identity = identity,
                            knownRelayPub = sig.senderRelayPubHex,
                            knownPhone = sig.senderPhone
                        ).isSuccess
                    } else false
                }
            } else null

            lanJob?.await()
            wanTcpJob?.await()
            udpJob?.await()
        }
        return sessions[sig.senderNodeId]
    }

    private fun scheduleCallRingTimeout(callId: String, peerId: String, peerName: String, direction: String) {
        callTimeoutJob?.cancel()
        callTimeoutJob = scope.launch(Dispatchers.IO) {
            delay(40_000L)
            val cur = _callState.value
            val matches = (cur is CallState.IncomingRinging && cur.callId == callId) ||
                (cur is CallState.OutgoingRinging && cur.callId == callId)
            if (matches) {
                ringtonePlayer.stop()
                CryndalNotificationHelper.cancelCallNotification(context)
                pendingCallSalts.remove(callId)
                _callState.value = CallState.Idle
                logCallEvent(peerId, peerName, direction, "MISSED", 0L)
            }
        }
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
                bluetoothAddress = bluetoothAddress.ifEmpty { existingPeer?.bluetoothAddress.orEmpty() },
                transportMode = transportMode,
                isVerified = if (keyChanged) false else (existingPeer?.isVerified ?: false),
                isLoopback = isLoopback,
                unreadCount = existingPeer?.unreadCount ?: 0,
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
            val removedCurrent = sessions.remove(session.peerId, session)
            session.closeStream?.invoke()
            updateConnectedState()
            if (removedCurrent && !sessions.containsKey(session.peerId) && (
                (_callState.value as? CallState.Active)?.peerId == session.peerId ||
                    (_callState.value as? CallState.OutgoingRinging)?.peerId == session.peerId ||
                    (_callState.value as? CallState.IncomingRinging)?.peerId == session.peerId
                )
            ) {
                ringtonePlayer.stop()
                voiceEngine.stopCallAudio()
                _callState.value = CallState.Idle
            }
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
                    messageDao.updateDeliveryStatus(msgId, DeliveryStatus.DELIVERED)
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
                val text = obj.getString("text")
                val ts = obj.optLong("timestamp", System.currentTimeMillis())

                // Always send ACK back on direct socket even if duplicate (so sender updates to Delivered)
                runCatching {
                    val ackPayload = CryndalCrypto.encryptGcm(
                        session.keys.txKey,
                        JSONObject().put("id", msgId).toString().toByteArray(Charsets.UTF_8),
                        "ack".toByteArray()
                    )
                    writeSessionFrame(session, PacketType.MSG_ACK, ackPayload)
                }

                if (isDuplicateIncomingMessage(msgId)) return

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
                        timestamp = ts
                    )
                )
                val peerName = peerDao.getPeer(session.peerId)?.let { peer ->
                    peerDao.upsertPeer(
                        peer.copy(
                            unreadCount = peer.unreadCount + 1,
                            lastMessagePreview = text,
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
                    preview = text,
                    notificationsEnabled = notificationsEnabled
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
            PacketType.CALL_INVITE -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.rxKey, frame.payload, "call".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val callId = obj.getString("callId")
                val callSalt = obj.optString("callSalt", "")
                if (callSalt.isNotEmpty()) pendingCallSalts[callId] = callSalt
                if (_callState.value is CallState.Idle) {
                    _callState.value = CallState.IncomingRinging(
                        peerId = session.peerId,
                        peerName = session.displayName,
                        callId = callId
                    )
                    ringtonePlayer.startIncomingRing()
                    CryndalNotificationHelper.showIncomingCallNotification(
                        context = context,
                        peerId = session.peerId,
                        callerName = session.displayName,
                        notificationsEnabled = notificationsEnabled
                    )
                    scheduleCallRingTimeout(callId, session.peerId, session.displayName, direction = "INCOMING")
                } else {
                    sendControlPacket(session, PacketType.CALL_DECLINE, JSONObject().put("callId", callId))
                }
            }
            PacketType.CALL_ACCEPT -> {
                val plain = CryndalCrypto.decryptGcm(session.keys.rxKey, frame.payload, "call".toByteArray())
                val obj = JSONObject(String(plain, Charsets.UTF_8))
                val callId = obj.getString("callId")
                val callSalt = obj.optString("callSalt", "")
                if (callSalt.isNotEmpty()) pendingCallSalts.putIfAbsent(callId, callSalt)
                val current = _callState.value
                if (current is CallState.OutgoingRinging && current.callId == callId) {
                    callTimeoutJob?.cancel()
                    ringtonePlayer.stop()
                    CryndalNotificationHelper.cancelCallNotification(context)
                    beginActiveAudioCall(session, callId, startedAt = System.currentTimeMillis())
                }
            }
            PacketType.CALL_DECLINE -> {
                callTimeoutJob?.cancel()
                val current = _callState.value
                if (current is CallState.OutgoingRinging && current.peerId == session.peerId) {
                    ringtonePlayer.stop()
                    CryndalNotificationHelper.cancelCallNotification(context)
                    pendingCallSalts.remove(current.callId)
                    _callState.value = CallState.Idle
                    logCallEvent(session.peerId, session.displayName, "OUTGOING", "DECLINED", 0L)
                }
            }
            PacketType.CALL_END -> {
                callTimeoutJob?.cancel()
                ringtonePlayer.stop()
                CryndalNotificationHelper.cancelCallNotification(context)
                val current = _callState.value
                if (current is CallState.Active && current.peerId == session.peerId) {
                    val dur = ((System.currentTimeMillis() - current.startedAtMillis) / 1000L).coerceAtLeast(1L)
                    pendingCallSalts.remove(current.callId)
                    voiceEngine.stopCallAudio()
                    _callState.value = CallState.Idle
                    logCallEvent(session.peerId, session.displayName, "INCOMING", "COMPLETED", dur)
                } else if (current is CallState.IncomingRinging && current.peerId == session.peerId) {
                    pendingCallSalts.remove(current.callId)
                    _callState.value = CallState.Idle
                    logCallEvent(session.peerId, session.displayName, "INCOMING", "MISSED", 0L)
                }
            }
            PacketType.VOICE_FRAME -> {
                voiceEngine.onEncryptedVoicePacketReceived(frame.payload)
            }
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
            val session = sessions[peerId]
            if (session != null) {
                val ackDef = CompletableDeferred<Unit>()
                pendingDirectAcks[msg.id] = ackDef
                val payloadJson = JSONObject().apply {
                    put("id", msg.id)
                    put("text", msg.textContent)
                    put("timestamp", msg.timestamp)
                }.toString().toByteArray(Charsets.UTF_8)
                val deliveredDirect = runCatching {
                    val encrypted = CryndalCrypto.encryptGcm(session.keys.txKey, payloadJson, "chat".toByteArray())
                    writeSessionFrame(session, PacketType.CHAT_TEXT, encrypted)
                }.isSuccess
                if (deliveredDirect) {
                    val acked = withTimeoutOrNull(1200L) { ackDef.await() } != null
                    pendingDirectAcks.remove(msg.id)
                    if (acked) {
                        messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.DELIVERED)
                        lastRelayRetryAt.remove(msg.id)
                        continue
                    } else if (!session.isLoopbackEcho && session.transportMode != TransportMode.BLUETOOTH_MESH) {
                        // Direct IP socket is stale; evict and fall through to cross-city relay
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
            if (trySendViaMeshOrRelay(peerId, msg.id, msg.textContent, msg.timestamp, identity, peer)) {
                messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.SENT_RELAY)
            } else if (msg.deliveryStatus != DeliveryStatus.QUEUED) {
                messageDao.updateDeliveryStatus(msg.id, DeliveryStatus.QUEUED)
            }
        }
    }

    private suspend fun trySendViaMeshOrRelay(
        peerId: String,
        msgId: String,
        text: String,
        timestamp: Long,
        identity: LocalNodeIdentity,
        peer: PeerEntity?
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
            return rendezvous.sendSealedTextMessage(
                peerRelayPubHex = peer.relayPubHex,
                peerIdentityPubB64 = peer.identityPublicKey,
                messageId = msgId,
                text = text,
                timestamp = timestamp
            )
        }
        return false
    }

    suspend fun sendTextMessage(peerId: String, text: String): Result<Unit> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Empty message"))
        val identity = currentIdentity ?: return Result.failure(IllegalStateException("Profile not set up"))
        val myId = identity.nodeId
        val msgId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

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
                timestamp = now
            )
        )
        val peer = peerDao.getPeer(peerId)
        peer?.let {
            peerDao.upsertPeer(it.copy(lastMessagePreview = clean, lastMessageTime = now))
        }

        val session = sessions[peerId]
        if (session != null) {
            val ackDef = CompletableDeferred<Unit>()
            pendingDirectAcks[msgId] = ackDef

            val payloadJson = JSONObject().apply {
                put("id", msgId)
                put("text", clean)
                put("timestamp", now)
            }.toString().toByteArray(Charsets.UTF_8)

            val sentDirect = runCatching {
                val encrypted = CryndalCrypto.encryptGcm(session.keys.txKey, payloadJson, "chat".toByteArray())
                writeSessionFrame(session, PacketType.CHAT_TEXT, encrypted)
            }.isSuccess

            if (sentDirect) {
                messageDao.updateDeliveryStatus(msgId, DeliveryStatus.SENT_RELAY)
                // Watch for direct peer ACK; if socket is half-open (friend switched city/Wi-Fi), fall back seamlessly to Relay!
                scope.launch(Dispatchers.IO) {
                    try {
                        val acked = withTimeoutOrNull(1200L) { ackDef.await() } != null
                        if (acked) {
                            messageDao.updateDeliveryStatus(msgId, DeliveryStatus.DELIVERED)
                        } else if (!session.isLoopbackEcho && session.transportMode != TransportMode.BLUETOOTH_MESH) {
                            sessions.remove(peerId, session)
                            session.closeStream?.invoke()
                            updateConnectedState()
                            val sentRelay = trySendViaMeshOrRelay(peerId, msgId, clean, now, identity, peer)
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

        // Non-blocking background relay send so the UI never freezes or feels sluggish
        lastRelayRetryAt[msgId] = now
        scope.launch(Dispatchers.IO) {
            if (trySendViaMeshOrRelay(peerId, msgId, clean, now, identity, peer)) {
                messageDao.updateDeliveryStatus(msgId, DeliveryStatus.SENT_RELAY)
            }
        }

        return Result.success(Unit)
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

    fun startVoiceCall(peerId: String): Result<Unit> {
        if (_callState.value !is CallState.Idle) {
            return Result.failure(IllegalStateException("Another call is already active"))
        }
        val identity = currentIdentity
            ?: return Result.failure(IllegalStateException("Profile not initialized"))
        val callId = UUID.randomUUID().toString().take(8)
        val callSalt = newCallSalt()
        pendingCallSalts[callId] = callSalt
        val session = sessions[peerId]
        if (session != null) {
            _callState.value = CallState.OutgoingRinging(
                peerId = peerId,
                peerName = session.displayName,
                callId = callId
            )
            ringtonePlayer.startOutgoingRingback()
            scope.launch(Dispatchers.IO) {
                val payload = JSONObject().put("callId", callId).put("callSalt", callSalt)
                val directSent = runCatching {
                    sendControlPacket(session, PacketType.CALL_INVITE, payload)
                }.isSuccess
                if (directSent) {
                    scheduleCallRingTimeout(callId, peerId, session.displayName, "OUTGOING")
                    return@launch
                }
                // Direct socket went stale; evict and fall back seamlessly to relay call invite
                sessions.remove(peerId, session)
                session.closeStream?.invoke()
                updateConnectedState()
                startRelayVoiceCall(peerId, callId, callSalt, identity)
            }
            return Result.success(Unit)
        }

        scope.launch(Dispatchers.IO) {
            startRelayVoiceCall(peerId, callId, callSalt, identity)
        }
        return Result.success(Unit)
    }

    private suspend fun startRelayVoiceCall(
        peerId: String,
        callId: String,
        callSalt: String,
        identity: LocalNodeIdentity
    ) {
        val initialPeer = peerDao.getPeer(peerId)
        if (initialPeer == null) {
            pendingCallSalts.remove(callId)
            ringtonePlayer.stop()
            _callState.value = CallState.Idle
            _callFeedback.tryEmit("Friend info not found.")
            return
        }
        if (!identity.wanRendezvousEnabled) {
            pendingCallSalts.remove(callId)
            ringtonePlayer.stop()
            _callState.value = CallState.Idle
            _callFeedback.tryEmit("Turn on Internet Lookup in Profile to call across networks.")
            return
        }
        if (_callState.value !is CallState.OutgoingRinging) {
            _callState.value = CallState.OutgoingRinging(
                peerId = peerId,
                peerName = initialPeer.displayName,
                callId = callId
            )
            ringtonePlayer.startOutgoingRingback()
        }

        val connectedRelays = rendezvous.ensureConnectedNow(waitMs = 3000L)
        if (connectedRelays == 0) {
            pendingCallSalts.remove(callId)
            ringtonePlayer.stop()
            _callState.value = CallState.Idle
            _callFeedback.tryEmit("No internet relay available. Check Wi-Fi or Mobile Data.")
            return
        }

        val activeStateBefore = _callState.value
        if (activeStateBefore !is CallState.OutgoingRinging || activeStateBefore.callId != callId) return

        // Send CALL_INVITE immediately using cached snapshot so friend's phone rings right away
        var target = initialPeer
        var sentAtLeastOnce = false
        val cachedStatus = _nodeStatus.value
        if (target.relayPubHex.length == 64 && target.identityPublicKey.isNotEmpty()) {
            sentAtLeastOnce = rendezvous.sendCallSignalConfirmed(
                signalType = "CALL_INVITE",
                peerRelayPubHex = target.relayPubHex,
                peerIdentityPubB64 = target.identityPublicKey,
                callId = callId,
                publicIp = cachedStatus.publicIp,
                publicUdpPort = cachedStatus.publicUdpPort,
                localIp = cachedStatus.localAddresses.firstOrNull().orEmpty(),
                localTcpPort = cachedStatus.tcpPort,
                callSalt = callSalt,
                waitMs = 2200L
            )
            if (target.publicIp.isNotEmpty() && target.publicUdpPort > 0) {
                udpTransport.sendPunchBurstAsync(target.publicIp, target.publicUdpPort)
            }
            if (sentAtLeastOnce) {
                scheduleCallRingTimeout(callId, peerId, target.displayName, "OUTGOING")
            }
        }

        // Refresh STUN and friend's phone card concurrently (non-blocking for initial ring)
        val (freshStun, freshCard) = coroutineScope {
            val stunDef = async { udpTransport.refreshStun() }
            val cardDef = if (initialPeer.phoneNumber.isNotBlank()) {
                async { withTimeoutOrNull(2500L) { rendezvous.lookupPeerByPhoneNumber(initialPeer.phoneNumber) } }
            } else null
            stunDef.await() to cardDef?.await()
        }

        var localEndpointChanged = false
        if (freshStun != null) {
            localEndpointChanged = freshStun.publicIp != cachedStatus.publicIp ||
                freshStun.publicPort != cachedStatus.publicUdpPort
            _nodeStatus.update {
                it.copy(
                    publicIp = freshStun.publicIp,
                    publicUdpPort = freshStun.publicPort,
                    natType = freshStun.natType
                )
            }
        }

        var remoteEndpointChanged = false
        if (freshCard != null) {
            val updated = initialPeer.copy(
                lastIp = freshCard.host.ifEmpty { initialPeer.lastIp },
                lastPort = freshCard.port.takeIf { it > 0 } ?: initialPeer.lastPort,
                publicIp = freshCard.publicIp?.ifEmpty { initialPeer.publicIp } ?: initialPeer.publicIp,
                publicUdpPort = freshCard.publicUdpPort.takeIf { it > 0 } ?: initialPeer.publicUdpPort,
                relayPubHex = freshCard.relayPubHex?.ifEmpty { initialPeer.relayPubHex } ?: initialPeer.relayPubHex,
                identityPublicKey = freshCard.identityPubKeyB64?.ifEmpty { initialPeer.identityPublicKey } ?: initialPeer.identityPublicKey
            )
            remoteEndpointChanged = updated.publicIp != target.publicIp ||
                updated.publicUdpPort != target.publicUdpPort ||
                updated.relayPubHex != target.relayPubHex
            target = updated
            peerDao.upsertPeer(target)
        }

        if (target.relayPubHex.length != 64 || target.identityPublicKey.isEmpty()) {
            pendingCallSalts.remove(callId)
            ringtonePlayer.stop()
            _callState.value = CallState.Idle
            _callFeedback.tryEmit("Connect with ${target.displayName} once over same Wi-Fi or phone number first.")
            return
        }

        val activeAfterRefresh = _callState.value
        if (activeAfterRefresh !is CallState.OutgoingRinging || activeAfterRefresh.callId != callId) return

        // Send refreshed invite if first didn't confirm or endpoints changed after STUN/card lookup
        val st = _nodeStatus.value
        if (!sentAtLeastOnce || localEndpointChanged || remoteEndpointChanged) {
            val confirmed = rendezvous.sendCallSignalConfirmed(
                signalType = "CALL_INVITE",
                peerRelayPubHex = target.relayPubHex,
                peerIdentityPubB64 = target.identityPublicKey,
                callId = callId,
                publicIp = st.publicIp,
                publicUdpPort = st.publicUdpPort,
                localIp = st.localAddresses.firstOrNull().orEmpty(),
                localTcpPort = st.tcpPort,
                callSalt = callSalt,
                waitMs = 2600L
            )
            if (confirmed) {
                sentAtLeastOnce = true
                scheduleCallRingTimeout(callId, peerId, target.displayName, "OUTGOING")
            }
            if (target.publicIp.isNotEmpty() && target.publicUdpPort > 0) {
                udpTransport.sendPunchBurstAsync(target.publicIp, target.publicUdpPort)
            }
        }

        if (!sentAtLeastOnce) {
            pendingCallSalts.remove(callId)
            ringtonePlayer.stop()
            _callState.value = CallState.Idle
            _callFeedback.tryEmit("Could not send call ring. Please check your internet and try again.")
            return
        }

        // Keep re-sending CALL_INVITE every 4s (up to 2 retries) while still ringing for maximum delivery reliability
        repeat(2) {
            delay(4000L)
            val cur = _callState.value
            if (cur !is CallState.OutgoingRinging || cur.callId != callId) return
            val latestSt = _nodeStatus.value
            rendezvous.sendCallSignal(
                signalType = "CALL_INVITE",
                peerRelayPubHex = target.relayPubHex,
                peerIdentityPubB64 = target.identityPublicKey,
                callId = callId,
                publicIp = latestSt.publicIp,
                publicUdpPort = latestSt.publicUdpPort,
                localIp = latestSt.localAddresses.firstOrNull().orEmpty(),
                localTcpPort = latestSt.tcpPort,
                callSalt = callSalt
            )
            if (target.publicIp.isNotEmpty() && target.publicUdpPort > 0) {
                udpTransport.sendPunchBurstAsync(target.publicIp, target.publicUdpPort)
            }
        }
    }

    fun acceptIncomingCall() {
        callTimeoutJob?.cancel()
        ringtonePlayer.stop()
        CryndalNotificationHelper.cancelCallNotification(context)
        val current = _callState.value as? CallState.IncomingRinging ?: return
        val session = sessions[current.peerId]
        val relaySig = pendingRelayCallPeers[current.peerId]
        val callSalt = pendingCallSalts[current.callId].orEmpty()
        if (session != null && relaySig == null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val acceptObj = JSONObject().put("callId", current.callId).put("callSalt", callSalt)
                    sendControlPacket(session, PacketType.CALL_ACCEPT, acceptObj)
                    beginActiveAudioCall(session, current.callId, System.currentTimeMillis())
                }.onFailure {
                    pendingCallSalts.remove(current.callId)
                    _callState.value = CallState.Idle
                    _callFeedback.tryEmit("Call connection dropped.")
                }
            }
            return
        }

        val identity = currentIdentity ?: run {
            pendingCallSalts.remove(current.callId)
            _callState.value = CallState.Idle
            return
        }
        scope.launch(Dispatchers.IO) {
            val sig = relaySig
            val peer = peerDao.getPeer(current.peerId)
            val relayPub = sig?.senderRelayPubHex ?: peer?.relayPubHex.orEmpty()
            val idPub = sig?.senderIdentityPubB64 ?: peer?.identityPublicKey.orEmpty()
            if (relayPub.length != 64 || idPub.isEmpty()) {
                if (session != null) {
                    val acceptObj = JSONObject().put("callId", current.callId).put("callSalt", callSalt)
                    runCatching { sendControlPacket(session, PacketType.CALL_ACCEPT, acceptObj) }
                    beginActiveAudioCall(session, current.callId, System.currentTimeMillis())
                } else {
                    pendingCallSalts.remove(current.callId)
                    _callState.value = CallState.Idle
                    _callFeedback.tryEmit("Unable to answer call: missing peer key.")
                }
                return@launch
            }
            // If direct session is already warm, notify over direct immediately too while also sending relay ACCEPT
            if (session != null) {
                val acceptObj = JSONObject().put("callId", current.callId).put("callSalt", callSalt)
                runCatching { sendControlPacket(session, PacketType.CALL_ACCEPT, acceptObj) }
            }
            val stun = udpTransport.refreshStun()
            if (stun != null) {
                _nodeStatus.update {
                    it.copy(
                        publicIp = stun.publicIp,
                        publicUdpPort = stun.publicPort,
                        natType = stun.natType
                    )
                }
            }
            val st = _nodeStatus.value
            rendezvous.sendCallSignalConfirmed(
                signalType = "CALL_ACCEPT",
                peerRelayPubHex = relayPub,
                peerIdentityPubB64 = idPub,
                callId = current.callId,
                publicIp = st.publicIp,
                publicUdpPort = st.publicUdpPort,
                localIp = st.localAddresses.firstOrNull().orEmpty(),
                localTcpPort = st.tcpPort,
                callSalt = callSalt,
                waitMs = 2500L
            )

            // Wait for already-warming direct session or actively punch back concurrently
            val readySession = session ?: if (sig != null) {
                ensureDirectSessionForCall(sig, identity)
            } else {
                var found: PeerSession? = null
                repeat(12) {
                    found = sessions[current.peerId]
                    if (found != null) return@repeat
                    delay(300)
                }
                found
            }
            if (readySession != null) {
                beginActiveAudioCall(readySession, current.callId, System.currentTimeMillis())
            } else {
                pendingCallSalts.remove(current.callId)
                _callState.value = CallState.Idle
                _callFeedback.tryEmit("Could not open direct voice tunnel. Try Wi-Fi or hotspot.")
                logCallEvent(current.peerId, current.peerName, "INCOMING", "MISSED", 0L)
            }
        }
    }

    fun declineIncomingCall() {
        callTimeoutJob?.cancel()
        ringtonePlayer.stop()
        CryndalNotificationHelper.cancelCallNotification(context)
        val current = _callState.value as? CallState.IncomingRinging ?: return
        pendingCallSalts.remove(current.callId)
        val session = sessions[current.peerId]
        val sig = pendingRelayCallPeers.remove(current.peerId)
        _callState.value = CallState.Idle
        scope.launch(Dispatchers.IO) {
            if (session != null) {
                runCatching {
                    sendControlPacket(session, PacketType.CALL_DECLINE, JSONObject().put("callId", current.callId))
                }
            } else {
                val peer = peerDao.getPeer(current.peerId)
                val relayPub = sig?.senderRelayPubHex ?: peer?.relayPubHex.orEmpty()
                val idPub = sig?.senderIdentityPubB64 ?: peer?.identityPublicKey.orEmpty()
                if (relayPub.length == 64 && idPub.isNotEmpty()) {
                    val st = _nodeStatus.value
                    rendezvous.sendCallSignal(
                        signalType = "CALL_DECLINE",
                        peerRelayPubHex = relayPub,
                        peerIdentityPubB64 = idPub,
                        callId = current.callId,
                        publicIp = st.publicIp,
                        publicUdpPort = st.publicUdpPort,
                        localIp = st.localAddresses.firstOrNull().orEmpty(),
                        localTcpPort = st.tcpPort
                    )
                }
            }
            logCallEvent(current.peerId, current.peerName, "INCOMING", "DECLINED", 0L)
        }
    }

    fun endActiveCall() {
        callTimeoutJob?.cancel()
        ringtonePlayer.stop()
        CryndalNotificationHelper.cancelCallNotification(context)
        val current = _callState.value
        val (peerId, peerName, callId, startedAt) = when (current) {
            is CallState.Active -> Quad(current.peerId, current.peerName, current.callId, current.startedAtMillis)
            is CallState.OutgoingRinging -> Quad(current.peerId, current.peerName, current.callId, 0L)
            is CallState.IncomingRinging -> Quad(current.peerId, current.peerName, current.callId, 0L)
            CallState.Idle -> return
        }
        pendingCallSalts.remove(callId)
        voiceEngine.stopCallAudio()
        _callState.value = CallState.Idle
        val session = sessions[peerId]
        val sig = pendingRelayCallPeers.remove(peerId)
        scope.launch(Dispatchers.IO) {
            if (session != null) {
                runCatching {
                    sendControlPacket(session, PacketType.CALL_END, JSONObject().put("callId", callId))
                }
            }
            val peer = peerDao.getPeer(peerId)
            val relayPub = sig?.senderRelayPubHex ?: peer?.relayPubHex.orEmpty()
            val idPub = sig?.senderIdentityPubB64 ?: peer?.identityPublicKey.orEmpty()
            if (currentIdentity?.wanRendezvousEnabled == true && relayPub.length == 64 && idPub.isNotEmpty()) {
                val st = _nodeStatus.value
                rendezvous.sendCallSignal(
                    signalType = "CALL_END",
                    peerRelayPubHex = relayPub,
                    peerIdentityPubB64 = idPub,
                    callId = callId,
                    publicIp = st.publicIp,
                    publicUdpPort = st.publicUdpPort,
                    localIp = st.localAddresses.firstOrNull().orEmpty(),
                    localTcpPort = st.tcpPort
                )
            }
            val duration = if (startedAt > 0L) ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(1L) else 0L
            val status = if (startedAt > 0L) "COMPLETED" else "MISSED"
            val dir = if (current is CallState.IncomingRinging) "INCOMING" else "OUTGOING"
            logCallEvent(peerId, peerName, dir, status, duration)
        }
    }

    fun toggleMute() {
        val current = _callState.value as? CallState.Active ?: return
        val next = !current.isMuted
        voiceEngine.setMuted(next)
        _callState.value = current.copy(isMuted = next)
    }

    fun toggleSpeaker() {
        val current = _callState.value as? CallState.Active ?: return
        val next = !current.isSpeakerOn
        voiceEngine.setSpeakerphone(next)
        _callState.value = current.copy(isSpeakerOn = next)
    }

    private fun newCallSalt(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private suspend fun resolveCallVoiceKey(
        peerId: String,
        callId: String,
        fallbackSession: PeerSession
    ): SecretKey {
        val identity = currentIdentity ?: return fallbackSession.keys.voiceKey
        val salt = pendingCallSalts[callId] ?: return fallbackSession.keys.voiceKey
        val peerPub = peerDao.getPeer(peerId)?.identityPublicKey
            ?: pendingRelayCallPeers[peerId]?.senderIdentityPubB64
            ?: return fallbackSession.keys.voiceKey
        val localPriv = runCatching { CryndalCrypto.decodePrivateKey(identity.privateKeyB64) }.getOrNull()
            ?: return fallbackSession.keys.voiceKey
        return CryndalCrypto.deriveCallVoiceKey(localPriv, peerPub, callId, salt)
            ?: fallbackSession.keys.voiceKey
    }

    private fun beginActiveAudioCall(session: PeerSession, callId: String, startedAt: Long) {
        ringtonePlayer.stop()
        _callState.value = CallState.Active(
            peerId = session.peerId,
            peerName = session.displayName,
            callId = callId,
            startedAtMillis = startedAt
        )
        scope.launch(Dispatchers.IO) {
            val unifiedVoiceKey = resolveCallVoiceKey(session.peerId, callId, session)
            val current = _callState.value
            if (current !is CallState.Active || current.callId != callId) return@launch
            val useUdpTransport = session.transportMode == TransportMode.WAN_UDP || session.streamOut == null
            voiceEngine.startCallAudio(
                voiceKey = unifiedVoiceKey,
                useUdpTransport = useUdpTransport,
                remoteHost = session.host,
                remoteUdpPort = session.remoteUdpPort,
                sendUdpVoice = { encryptedVoice, host, port ->
                    udpTransport.sendVoiceDatagram(encryptedVoice, host, port)
                },
                sendTcpFallback = { encryptedVoice ->
                    session.streamOut?.let { out ->
                        runCatching {
                            P2pFraming.writeFrame(out, PacketType.VOICE_FRAME, encryptedVoice)
                            true
                        }.getOrDefault(false)
                    } ?: false
                },
                sendKeepalive = {
                    if (session.host.isNotEmpty() && session.remoteUdpPort > 0) {
                        udpTransport.sendKeepalivePunch(session.host, session.remoteUdpPort)
                    }
                }
            )
        }
    }

    private suspend fun sendControlPacket(session: PeerSession, packetType: Byte, obj: JSONObject) {
        val encrypted = CryndalCrypto.encryptGcm(
            key = session.keys.txKey,
            plaintext = obj.toString().toByteArray(Charsets.UTF_8),
            aad = "call".toByteArray()
        )
        writeSessionFrame(session, packetType, encrypted)
    }

    private suspend fun logCallEvent(
        peerId: String,
        peerName: String,
        direction: String,
        status: String,
        durationSeconds: Long
    ) {
        val now = System.currentTimeMillis()
        callLogDao.insertCallLog(
            CallLogEntity(
                id = UUID.randomUUID().toString(),
                peerId = peerId,
                peerName = peerName,
                direction = direction,
                status = status,
                durationSeconds = durationSeconds,
                timestamp = now
            )
        )
        val label = when {
            status == "COMPLETED" && durationSeconds > 0 ->
                "Encrypted Voice Call · %02d:%02d".format(durationSeconds / 60, durationSeconds % 60)
            status == "DECLINED" -> "Voice Call Declined"
            else -> "Missed Voice Call"
        }
        messageDao.upsertMessage(
            MessageEntity(
                id = "call_${UUID.randomUUID()}",
                peerId = peerId,
                senderId = peerId,
                isOutgoing = direction == "OUTGOING",
                type = MessageType.CALL_EVENT,
                textContent = label,
                isEncryptedVerified = true,
                timestamp = now
            )
        )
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
                    PacketType.CALL_INVITE -> {
                        val plain = CryndalCrypto.decryptGcm(keys.rxKey, frame.payload, "call".toByteArray())
                        val obj = JSONObject(String(plain, Charsets.UTF_8))
                        delay(450)
                        val accept = CryndalCrypto.encryptGcm(
                            keys.txKey,
                            JSONObject().put("callId", obj.getString("callId")).toString().toByteArray(),
                            "call".toByteArray()
                        )
                        P2pFraming.writeFrame(out, PacketType.CALL_ACCEPT, accept)
                    }
                    PacketType.VOICE_FRAME -> P2pFraming.writeFrame(out, PacketType.VOICE_FRAME, frame.payload)
                    PacketType.PING -> P2pFraming.writeFrame(out, PacketType.PONG, ByteArray(0))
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
        callTimeoutJob?.cancel()
        networkRefreshJob?.cancel()
        networkCallback?.let { cb ->
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        ringtonePlayer.stop()
        stopDiscovery()
        unregisterNsd()
        bluetoothMesh.stop()
        wifiDirectMesh.stop()
        rendezvous.stop()
        wanMaintainJob?.cancel()
        voiceEngine.stopCallAudio()
        udpTransport.stop()
        acceptJob?.cancel()
        runCatching { serverSocket?.close() }
        sessions.values.forEach { it.closeStream?.invoke() }
        sessions.clear()
        udpSessionsByAddr.clear()
        lastUdpHelloReplies.clear()
        pendingCallSalts.clear()
        updateConnectedState()
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
