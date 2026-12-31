/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Offline Wi-Fi Direct (P2P) Mesh Engine using WifiP2pManager + DNS-SD service discovery.
 * Connects Android devices directly over high-speed Wi-Fi Direct without any router, hotspot, or internet.
 */
class WifiDirectMeshEngine(
    private val context: Context,
    private val onGroupConnected: (groupOwnerIp: String, isGroupOwner: Boolean, knownPort: Int?) -> Unit
) {
    companion object {
        private const val TAG = "CryndalWifiDirect"
        private const val SERVICE_INSTANCE = "_cryndal_mesh"
        private const val SERVICE_TYPE = "_cryndal._tcp"
    }

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false

    private val discoveredPortsByAddr = mutableMapOf<String, Int>()
    private var lastKnownPort: Int? = null

    private val _isActive = MutableStateFlow(false)
    val isActiveFlow: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = _discoveredPeers.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    _isActive.value = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    val ch = channel ?: return
                    if (!hasPermissions()) return
                    manager?.requestPeers(ch) { peerList ->
                        peerList.deviceList.forEach { dev ->
                            addOrUpdateWifiDirectDevice(dev)
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val ch = channel ?: return
                    @Suppress("DEPRECATION")
                    val netInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO, NetworkInfo::class.java)
                    } else {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    }
                    if (netInfo?.isConnected == true) {
                        manager?.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                            val ownerIp = info?.groupOwnerAddress?.hostAddress
                            if (info != null && info.groupFormed && !ownerIp.isNullOrEmpty()) {
                                onGroupConnected(ownerIp, info.isGroupOwner, lastKnownPort)
                            }
                        }
                    }
                }
            }
        }
    }

    fun hasPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun start(nodeId: String, displayName: String, tcpPort: Int) {
        val mgr = manager ?: return
        if (!hasPermissions()) {
            _isActive.value = false
            return
        }
        if (channel == null) {
            channel = mgr.initialize(context, context.mainLooper, null)
        }
        val ch = channel ?: return

        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
        }

        _isActive.value = true

        // Register local Wi-Fi Direct DNS-SD service carrying our TCP port
        if (tcpPort > 0) {
            val txt = mapOf(
                "id" to nodeId,
                "name" to displayName.take(24),
                "port" to tcpPort.toString()
            )
            val svcInfo = WifiP2pDnsSdServiceInfo.newInstance(SERVICE_INSTANCE, SERVICE_TYPE, txt)
            runCatching {
                mgr.clearLocalServices(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        mgr.addLocalService(ch, svcInfo, null)
                    }
                    override fun onFailure(reason: Int) {
                        mgr.addLocalService(ch, svcInfo, null)
                    }
                })
            }
        }

        // Listen for DNS-SD TXT records from nearby Cryndal Wi-Fi Direct nodes
        mgr.setDnsSdResponseListeners(
            ch,
            { _, _, _ -> },
            { _, txtRecordMap, srcDevice ->
                val port = txtRecordMap["port"]?.toIntOrNull()
                val peerId = txtRecordMap["id"] ?: srcDevice.deviceAddress
                val name = txtRecordMap["name"] ?: srcDevice.deviceName ?: "Wi-Fi Direct Node"
                if (port != null && port > 0) {
                    discoveredPortsByAddr[srcDevice.deviceAddress] = port
                    lastKnownPort = port
                }
                addOrUpdateWifiDirectDevice(srcDevice, name, peerId, port ?: 0)
            }
        )

        val req = WifiP2pDnsSdServiceRequest.newInstance()
        runCatching {
            mgr.clearServiceRequests(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    mgr.addServiceRequest(ch, req, null)
                    mgr.discoverServices(ch, null)
                    mgr.discoverPeers(ch, null)
                }
                override fun onFailure(reason: Int) {
                    mgr.discoverPeers(ch, null)
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(deviceAddress: String, onInitiated: (Result<Unit>) -> Unit) {
        val mgr = manager ?: run {
            onInitiated(Result.failure(IllegalStateException("Wi-Fi Direct unavailable")))
            return
        }
        val ch = channel ?: run {
            onInitiated(Result.failure(IllegalStateException("Wi-Fi Direct channel not ready")))
            return
        }
        if (!hasPermissions()) {
            onInitiated(Result.failure(IllegalStateException("Wi-Fi Direct permission missing")))
            return
        }
        lastKnownPort = discoveredPortsByAddr[deviceAddress]
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
        }
        mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                onInitiated(Result.success(Unit))
            }
            override fun onFailure(reason: Int) {
                onInitiated(Result.failure(IllegalStateException("Wi-Fi Direct connect failed (code $reason)")))
            }
        })
    }

    private fun addOrUpdateWifiDirectDevice(
        device: WifiP2pDevice,
        customName: String? = null,
        customId: String? = null,
        port: Int = discoveredPortsByAddr[device.deviceAddress] ?: 0
    ) {
        val peer = DiscoveredPeer(
            serviceName = "wd_${device.deviceAddress}",
            peerId = customId ?: device.deviceAddress,
            displayName = customName ?: device.deviceName.ifBlank { "Wi-Fi Direct Peer" },
            host = device.deviceAddress,
            port = port,
            transport = DiscoveryTransport.WIFI_DIRECT,
            wifiDirectAddress = device.deviceAddress
        )
        _discoveredPeers.update { current ->
            current.filterNot { it.wifiDirectAddress == device.deviceAddress } + peer
        }
    }

    fun stop() {
        _isActive.value = false
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
        val ch = channel
        if (ch != null && hasPermissions()) {
            runCatching { manager?.stopPeerDiscovery(ch, null) }
            runCatching { manager?.clearLocalServices(ch, null) }
            runCatching { manager?.clearServiceRequests(ch, null) }
        }
    }
}
