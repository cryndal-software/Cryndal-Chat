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
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Lightweight UPnP IGD port mapper over SSDP + SOAP.
 * On compatible home/office Wi-Fi routers, maps an external port directly to the local device
 * so cross-city peers can connect over TCP/UDP without any central server.
 */
object UpnpPortMapper {

    fun tryMapPort(localIp: String, internalPort: Int, protocol: String = "TCP"): Int? {
        if (localIp.isBlank() || internalPort <= 0) return null
        return runCatching {
            val locationUrl = discoverIgdLocation() ?: return null
            val controlUrl = fetchControlUrl(locationUrl) ?: return null
            val serviceType = if (controlUrl.second.isNotBlank()) {
                controlUrl.second
            } else {
                "urn:schemas-upnp-org:service:WANIPConnection:1"
            }
            val success = sendAddPortMapping(
                controlUrl = controlUrl.first,
                serviceType = serviceType,
                internalClient = localIp,
                internalPort = internalPort,
                externalPort = internalPort,
                protocol = protocol
            )
            if (success) internalPort else null
        }.getOrNull()
    }

    private fun discoverIgdLocation(): String? {
        val search = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: 239.255.255.250:1900\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: 2\r\n")
            append("ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)

        val socket = DatagramSocket()
        return try {
            socket.soTimeout = 1500
            socket.send(
                DatagramPacket(
                    search,
                    search.size,
                    InetAddress.getByName("239.255.255.250"),
                    1900
                )
            )
            val buf = ByteArray(2048)
            val packet = DatagramPacket(buf, buf.size)
            socket.receive(packet)
            val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
            text.lines().firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun fetchControlUrl(locationUrl: String): Pair<String, String>? {
        val conn = (URL(locationUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = 2000
        }
        val xml = conn.inputStream.bufferedReader().use { it.readText() }
        val base = URL(locationUrl)
        val wanIpRegex = Regex(
            """<serviceType>(urn:schemas-upnp-org:service:WAN(?:IP|PPP)Connection:\d+)</serviceType>.*?<controlURL>([^<]+)</controlURL>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        val match = wanIpRegex.find(xml) ?: return null
        val serviceType = match.groupValues[1].trim()
        val rawPath = match.groupValues[2].trim()
        val fullControl = if (rawPath.startsWith("http")) {
            rawPath
        } else {
            val slash = if (rawPath.startsWith("/")) "" else "/"
            "${base.protocol}://${base.host}${if (base.port > 0) ":${base.port}" else ""}$slash$rawPath"
        }
        return fullControl to serviceType
    }

    private fun sendAddPortMapping(
        controlUrl: String,
        serviceType: String,
        internalClient: String,
        internalPort: Int,
        externalPort: Int,
        protocol: String
    ): Boolean {
        val soap = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:AddPortMapping xmlns:u="$serviceType">
                  <NewRemoteHost></NewRemoteHost>
                  <NewExternalPort>$externalPort</NewExternalPort>
                  <NewProtocol>$protocol</NewProtocol>
                  <NewInternalPort>$internalPort</NewInternalPort>
                  <NewInternalClient>$internalClient</NewInternalClient>
                  <NewEnabled>1</NewEnabled>
                  <NewPortMappingDescription>CryndalChatP2P</NewPortMappingDescription>
                  <NewLeaseDuration>3600</NewLeaseDuration>
                </u:AddPortMapping>
              </s:Body>
            </s:Envelope>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 2000
            readTimeout = 2000
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceType#AddPortMapping\"")
        }
        conn.outputStream.use { it.write(soap) }
        return conn.responseCode in 200..299
    }
}
