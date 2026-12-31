/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.SecureRandom

enum class NatType {
    UNKNOWN,
    CONE_OR_OPEN,
    SYMMETRIC
}

data class StunEndpoint(
    val publicIp: String,
    val publicPort: Int,
    val natType: NatType,
    val stunServerUsed: String
)

/**
 * Pure Kotlin RFC 5389 STUN client.
 * Queries stateless public STUN servers over the app's bound UDP socket
 * to discover the device's public IP:Port and NAT mapping behavior without any Cryndal server.
 */
object StunClient {

    val STUN_SERVERS = listOf(
        "stun.l.google.com" to 19302,
        "stun1.l.google.com" to 19302,
        "stun.cloudflare.com" to 3478
    )

    private const val BINDING_REQUEST: Short = 0x0001
    private const val BINDING_RESPONSE: Short = 0x0101
    private const val MAGIC_COOKIE = 0x2112A442
    private const val ATTR_MAPPED_ADDRESS: Short = 0x0001
    private const val ATTR_XOR_MAPPED_ADDRESS: Short = 0x0020

    private val random = SecureRandom()

    fun nextTransactionId(): ByteArray = ByteArray(12).also { random.nextBytes(it) }

    fun isBindingResponseHeader(data: ByteArray, length: Int): Boolean {
        if (length < 20) return false
        val msgType = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
        val cookie = ((data[4].toInt() and 0xFF) shl 24) or
            ((data[5].toInt() and 0xFF) shl 16) or
            ((data[6].toInt() and 0xFF) shl 8) or
            (data[7].toInt() and 0xFF)
        return msgType == (BINDING_RESPONSE.toInt() and 0xFFFF) && cookie == MAGIC_COOKIE
    }

    fun extractTxIdHex(data: ByteArray, length: Int): String? {
        if (length < 20) return null
        val sb = StringBuilder(24)
        for (i in 8 until 20) {
            sb.append("%02x".format(data[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    /**
     * Discovers public IP:Port using a temporary or provided DatagramSocket.
     * Note: Using the same socket later for UDP hole punching preserves the NAT port mapping.
     */
    fun discoverEndpoint(socket: DatagramSocket): StunEndpoint? {
        val originalTimeout = runCatching { socket.soTimeout }.getOrDefault(0)
        return try {
            socket.soTimeout = 2500
            val results = mutableListOf<Triple<String, Int, String>>()
            for ((host, port) in STUN_SERVERS) {
                val mapped = querySingleServer(socket, host, port)
                if (mapped != null) {
                    results.add(Triple(mapped.first, mapped.second, "$host:$port"))
                    if (results.size >= 2) break
                }
            }
            if (results.isEmpty()) return null

            val primary = results.first()
            val natType = if (results.size >= 2) {
                val second = results[1]
                if (primary.first == second.first && primary.second == second.second) {
                    NatType.CONE_OR_OPEN
                } else {
                    NatType.SYMMETRIC
                }
            } else {
                NatType.UNKNOWN
            }

            StunEndpoint(
                publicIp = primary.first,
                publicPort = primary.second,
                natType = natType,
                stunServerUsed = primary.third
            )
        } finally {
            runCatching { socket.soTimeout = originalTimeout }
        }
    }

    private fun querySingleServer(socket: DatagramSocket, host: String, port: Int): Pair<String, Int>? {
        return runCatching {
            val addr = InetAddress.getByName(host)
            val txId = ByteArray(12).also { random.nextBytes(it) }
            val request = buildBindingRequest(txId)
            socket.send(DatagramPacket(request, request.size, addr, port))

            val buf = ByteArray(512)
            val respPacket = DatagramPacket(buf, buf.size)
            // Drain any non-STUN packets briefly if socket is shared
            repeat(4) {
                socket.receive(respPacket)
                val parsed = parseBindingResponse(respPacket.data, respPacket.length, txId)
                if (parsed != null) return parsed
            }
            null
        }.getOrNull()
    }

    fun buildBindingRequest(transactionId: ByteArray): ByteArray {
        require(transactionId.size == 12)
        return ByteBuffer.allocate(20)
            .putShort(BINDING_REQUEST)
            .putShort(0) // message length
            .putInt(MAGIC_COOKIE)
            .put(transactionId)
            .array()
    }

    fun parseBindingResponse(data: ByteArray, length: Int, expectedTxId: ByteArray): Pair<String, Int>? {
        if (length < 20) return null
        val buf = ByteBuffer.wrap(data, 0, length)
        val msgType = buf.short
        val msgLen = buf.short.toInt() and 0xFFFF
        val cookie = buf.int
        if (msgType != BINDING_RESPONSE || cookie != MAGIC_COOKIE) return null

        val txId = ByteArray(12)
        buf.get(txId)
        if (!txId.contentEquals(expectedTxId)) return null

        var fallbackMapped: Pair<String, Int>? = null
        val endOffset = minOf(length, 20 + msgLen)
        while (buf.position() + 4 <= endOffset) {
            val attrType = buf.short
            val attrLen = buf.short.toInt() and 0xFFFF
            if (buf.position() + attrLen > endOffset) break

            val attrStart = buf.position()
            if (attrType == ATTR_XOR_MAPPED_ADDRESS && attrLen >= 8) {
                buf.get() // reserved
                val family = buf.get().toInt() and 0xFF
                val xPort = buf.short.toInt() and 0xFFFF
                if (family == 0x01) { // IPv4
                    val port = xPort xor (MAGIC_COOKIE ushr 16)
                    val xIp = buf.int
                    val ipInt = xIp xor MAGIC_COOKIE
                    return formatIpv4(ipInt) to port
                }
            } else if (attrType == ATTR_MAPPED_ADDRESS && attrLen >= 8) {
                buf.get()
                val family = buf.get().toInt() and 0xFF
                val port = buf.short.toInt() and 0xFFFF
                if (family == 0x01) {
                    val ipInt = buf.int
                    fallbackMapped = formatIpv4(ipInt) to port
                }
            }
            val paddedLen = (attrLen + 3) and 0xFFFC
            buf.position(minOf(endOffset, attrStart + paddedLen))
        }
        return fallbackMapped
    }

    private fun formatIpv4(ipInt: Int): String {
        return "${(ipInt ushr 24) and 0xFF}.${(ipInt ushr 16) and 0xFF}.${(ipInt ushr 8) and 0xFF}.${ipInt and 0xFF}"
    }
}
