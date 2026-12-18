package com.cryndal.chat.p2p

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single-socket UDP Multiplexer supporting:
 * 1. RFC 5389 STUN endpoint discovery (preserving the NAT port mapping)
 * 2. Simultaneous UDP Hole Punching (PUNCH / PUNCH_ACK)
 * 3. Lightweight Reliable ARQ Framing (for ECDH handshake, E2EE chat, file chunks, call signaling)
 * 4. Low-latency E2EE Voice Datagram forwarding
 */
class UdpTunnelTransport(
    private val scope: CoroutineScope,
    private val onReliableFrameReceived: suspend (InetSocketAddress, P2pFrame) -> Unit,
    private val onVoiceBytesReceived: (ByteArray) -> Unit
) {
    companion object {
        private const val TAG = "CryndalUdpTunnel"
        private const val TYPE_PUNCH: Byte = 0x50
        private const val TYPE_RELIABLE: Byte = 0x52
        private const val TYPE_ACK: Byte = 0x41
        private const val TYPE_VOICE: Byte = 0x56
    }

    private var socket: DatagramSocket? = null
    private var receiveJob: Job? = null
    private val seqGen = AtomicInteger(1)
    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val pendingPunchAcks = ConcurrentHashMap<String, CompletableDeferred<InetSocketAddress>>()
    private val receivedSeqs = ConcurrentHashMap<String, MutableSet<Int>>()

    fun startAndDiscoverStun(): Pair<Int, StunEndpoint?> {
        stop()
        val sock = DatagramSocket(0)
        socket = sock
        val localPort = sock.localPort
        val stun = StunClient.discoverEndpoint(sock)
        startReceiveLoop(sock)
        return localPort to stun
    }

    fun rebindAndDiscoverStun(): Pair<Int, StunEndpoint?> = startAndDiscoverStun()

    fun refreshStun(): StunEndpoint? {
        val sock = socket ?: return null
        if (sock.isClosed) return null
        // Pause receive loop temporarily while reading STUN binding response cleanly
        receiveJob?.cancel()
        val stun = StunClient.discoverEndpoint(sock)
        startReceiveLoop(sock)
        return stun
    }

    private fun startReceiveLoop(sock: DatagramSocket) {
        receiveJob?.cancel()
        receiveJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(65535)
            val packet = DatagramPacket(buf, buf.size)
            while (isActive && !sock.isClosed) {
                val ok = runCatching {
                    sock.soTimeout = 0
                    sock.receive(packet)
                }.isSuccess
                if (!ok) break

                val len = packet.length
                if (len <= 0) continue
                val remoteAddr = InetSocketAddress(packet.address, packet.port)
                val data = packet.data.copyOfRange(0, len)

                when (data[0]) {
                    TYPE_PUNCH -> {
                        val isAck = len >= 2 && data[1] == 1.toByte()
                        if (!isAck) {
                            // Reply immediately with PUNCH_ACK to open symmetric return path
                            sendRaw(byteArrayOf(TYPE_PUNCH, 1), remoteAddr)
                        }
                        val key = "${remoteAddr.address.hostAddress}:${remoteAddr.port}"
                        pendingPunchAcks.remove(key)?.complete(remoteAddr)
                        // Also complete wildcard host matches if NAT remapped port slightly
                        pendingPunchAcks.entries
                            .firstOrNull { it.key.startsWith("${remoteAddr.address.hostAddress}:") }
                            ?.let { entry ->
                                pendingPunchAcks.remove(entry.key)?.complete(remoteAddr)
                            }
                    }
                    TYPE_ACK -> {
                        if (len >= 5) {
                            val seq = ByteBuffer.wrap(data, 1, 4).int
                            val key = "${remoteAddr.address.hostAddress}:${remoteAddr.port}#$seq"
                            pendingAcks.remove(key)?.complete(Unit)
                        }
                    }
                    TYPE_RELIABLE -> {
                        if (len >= 7) {
                            val bb = ByteBuffer.wrap(data, 1, len - 1)
                            val seq = bb.int
                            val frameType = bb.get()
                            val payload = ByteArray(bb.remaining())
                            bb.get(payload)

                            // Send ACK immediately
                            val ackBytes = ByteBuffer.allocate(5).put(TYPE_ACK).putInt(seq).array()
                            sendRaw(ackBytes, remoteAddr)

                            val peerKey = "${remoteAddr.address.hostAddress}:${remoteAddr.port}"
                            val seen = receivedSeqs.getOrPut(peerKey) { ConcurrentHashMap.newKeySet() }
                            if (seen.add(seq)) {
                                if (seen.size > 2000) seen.clear()
                                launch(Dispatchers.IO) {
                                    onReliableFrameReceived(remoteAddr, P2pFrame(frameType, payload))
                                }
                            }
                        }
                    }
                    TYPE_VOICE -> {
                        if (len > 1) {
                            onVoiceBytesReceived(data.copyOfRange(1, len))
                        }
                    }
                }
            }
        }
    }

    /**
     * Performs simultaneous UDP hole punching toward targetIp:targetPort.
     * Returns the confirmed remote InetSocketAddress if PUNCH_ACK arrives within timeoutMs.
     */
    suspend fun punchHole(targetIp: String, targetPort: Int, timeoutMs: Long = 4500L): InetSocketAddress? {
        if (targetIp.isBlank() || targetPort <= 0) return null
        val targetAddr = runCatching { InetSocketAddress(InetAddress.getByName(targetIp), targetPort) }.getOrNull()
            ?: return null
        val key = "${targetAddr.address.hostAddress}:$targetPort"
        val deferred = CompletableDeferred<InetSocketAddress>()
        pendingPunchAcks[key] = deferred

        val punchJob = scope.launch(Dispatchers.IO) {
            val probe = byteArrayOf(TYPE_PUNCH, 0)
            repeat(15) {
                if (deferred.isCompleted) return@launch
                sendRaw(probe, targetAddr)
                delay(280)
            }
        }

        val resolved = withTimeoutOrNull(timeoutMs) { deferred.await() }
        punchJob.cancel()
        pendingPunchAcks.remove(key)
        return resolved
    }

    fun sendPunchBurstAsync(targetIp: String, targetPort: Int) {
        if (targetIp.isBlank() || targetPort <= 0) return
        scope.launch(Dispatchers.IO) {
            val targetAddr = runCatching {
                InetSocketAddress(InetAddress.getByName(targetIp), targetPort)
            }.getOrNull() ?: return@launch
            val probe = byteArrayOf(TYPE_PUNCH, 0)
            repeat(10) {
                sendRaw(probe, targetAddr)
                delay(220)
            }
        }
    }

    suspend fun sendReliableFrame(
        target: InetSocketAddress,
        type: Byte,
        payload: ByteArray
    ): Boolean {
        val seq = seqGen.getAndIncrement()
        val packetBytes = ByteBuffer.allocate(1 + 4 + 1 + payload.size)
            .put(TYPE_RELIABLE)
            .putInt(seq)
            .put(type)
            .put(payload)
            .array()
        val ackKey = "${target.address.hostAddress}:${target.port}#$seq"
        val deferred = CompletableDeferred<Unit>()
        pendingAcks[ackKey] = deferred

        try {
            val delays = longArrayOf(180L, 280L, 450L, 700L, 1000L)
            for (waitMs in delays) {
                sendRaw(packetBytes, target)
                val acked = withTimeoutOrNull(waitMs) { deferred.await() }
                if (acked != null) return true
            }
            return false
        } finally {
            pendingAcks.remove(ackKey)
        }
    }

    fun sendVoiceDatagram(encryptedVoice: ByteArray, host: String, port: Int): Boolean {
        if (host.isBlank() || port <= 0) return false
        return runCatching {
            val target = InetSocketAddress(InetAddress.getByName(host), port)
            val bytes = ByteArray(1 + encryptedVoice.size)
            bytes[0] = TYPE_VOICE
            System.arraycopy(encryptedVoice, 0, bytes, 1, encryptedVoice.size)
            sendRaw(bytes, target)
        }.getOrDefault(false)
    }

    private fun sendRaw(bytes: ByteArray, target: InetSocketAddress): Boolean {
        val sock = socket ?: return false
        if (sock.isClosed) return false
        return runCatching {
            sock.send(DatagramPacket(bytes, bytes.size, target.address, target.port))
            true
        }.onFailure {
            Log.d(TAG, "UDP send failed: ${it.message}")
        }.getOrDefault(false)
    }

    fun stop() {
        receiveJob?.cancel()
        receiveJob = null
        runCatching { socket?.close() }
        socket = null
        pendingAcks.clear()
        pendingPunchAcks.clear()
        receivedSeqs.clear()
    }
}
