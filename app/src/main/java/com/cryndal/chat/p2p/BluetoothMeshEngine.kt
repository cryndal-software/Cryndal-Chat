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
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

/**
 * Offline Bluetooth Mesh Engine:
 * - BLE Advertising & Scanning for zero-internet nearby Cryndal node discovery
 * - Insecure RFCOMM ServerSocket & Client Socket (all E2EE handled by Cryndal ECDH + AES-256-GCM)
 */
class BluetoothMeshEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onIncomingSocket: suspend (
        address: String,
        input: DataInputStream,
        out: DataOutputStream,
        closeFn: () -> Unit
    ) -> Unit
) {
    companion object {
        private const val TAG = "CryndalBtMesh"
        val RFCOMM_UUID: UUID = UUID.fromString("0000c79d-5c51-4e7e-9c12-4372796e6461")
        val BLE_SERVICE_UUID: ParcelUuid = ParcelUuid.fromString("0000c79d-0000-1000-8000-00805f9b34fb")
    }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var serverSocket: BluetoothServerSocket? = null
    private var acceptJob: Job? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var scanCallback: ScanCallback? = null

    private val _isActive = MutableStateFlow(false)
    val isActiveFlow: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = _discoveredPeers.asStateFlow()

    fun hasPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun start(nodeId: String, displayName: String) {
        val bt = adapter ?: return
        if (!bt.isEnabled || !hasPermissions()) {
            _isActive.value = false
            return
        }

        _isActive.value = true
        seedBondedDevices()
        startRfcommServer(bt)
        startBleAdvertising(bt, nodeId)
        startBleScan(bt, nodeId)
    }

    @SuppressLint("MissingPermission")
    private fun seedBondedDevices() {
        val bt = adapter ?: return
        if (!hasPermissions()) return
        runCatching {
            bt.bondedDevices.orEmpty().forEach { device ->
                val major = device.bluetoothClass?.majorDeviceClass
                if (major == android.bluetooth.BluetoothClass.Device.Major.PHONE ||
                    major == android.bluetooth.BluetoothClass.Device.Major.COMPUTER
                ) {
                    addOrUpdateDevice(device, device.name ?: "Paired Phone (${device.address.takeLast(5)})")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRfcommServer(bt: BluetoothAdapter) {
        if (acceptJob?.isActive == true) return
        acceptJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val srv = bt.listenUsingInsecureRfcommWithServiceRecord("CryndalMesh", RFCOMM_UUID)
                serverSocket = srv
                while (isActive) {
                    val socket = runCatching { srv.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) {
                        val addr = socket.remoteDevice?.address ?: "bt-peer"
                        onIncomingSocket(
                            addr,
                            DataInputStream(socket.inputStream),
                            DataOutputStream(socket.outputStream)
                        ) { runCatching { socket.close() } }
                    }
                }
            }.onFailure {
                Log.d(TAG, "BT RFCOMM server stopped: ${it.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleAdvertising(bt: BluetoothAdapter, nodeId: String) {
        if (advertiseCallback != null) return
        val adv = bt.bluetoothLeAdvertiser ?: return
        advertiser = adv

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setConnectable(true)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .build()

        val nodeBytes = nodeId.take(16).toByteArray(Charsets.UTF_8)
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(BLE_SERVICE_UUID)
            .addServiceData(BLE_SERVICE_UUID, nodeBytes)
            .build()

        val scanResp = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                Log.d(TAG, "BLE mesh advertising started")
            }
            override fun onStartFailure(errorCode: Int) {
                Log.d(TAG, "BLE advertising error: $errorCode")
            }
        }
        advertiseCallback = cb
        runCatching { adv.startAdvertising(settings, data, scanResp, cb) }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan(bt: BluetoothAdapter, myNodeId: String) {
        if (scanCallback != null) return
        val scn = bt.bluetoothLeScanner ?: return
        scanner = scn

        val filter = ScanFilter.Builder()
            .setServiceUuid(BLE_SERVICE_UUID)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val svcBytes = result.scanRecord?.getServiceData(BLE_SERVICE_UUID)
                val peerNodeId = svcBytes?.let { String(it, Charsets.UTF_8) } ?: device.address
                if (peerNodeId == myNodeId) return
                val label = result.scanRecord?.deviceName ?: device.name ?: "Cryndal Nearby (${device.address.takeLast(5)})"
                addOrUpdateDevice(device, label, peerNodeId)
            }
        }
        scanCallback = cb
        runCatching { scn.startScan(listOf(filter), settings, cb) }
    }

    private fun addOrUpdateDevice(
        device: BluetoothDevice,
        displayName: String,
        peerId: String = device.address
    ) {
        val peer = DiscoveredPeer(
            serviceName = "bt_${device.address}",
            peerId = peerId,
            displayName = displayName,
            host = device.address,
            port = 0,
            transport = DiscoveryTransport.BLUETOOTH_MESH,
            bluetoothAddress = device.address
        )
        _discoveredPeers.update { current ->
            current.filterNot { it.bluetoothAddress == device.address } + peer
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connectOutbound(
        address: String,
        onConnected: suspend (DataInputStream, DataOutputStream, () -> Unit) -> Unit
    ): Result<Unit> {
        val bt = adapter ?: return Result.failure(IllegalStateException("Bluetooth unavailable"))
        if (!bt.isEnabled || !hasPermissions()) {
            return Result.failure(IllegalStateException("Enable Bluetooth & grant permissions first"))
        }
        return runCatching {
            if (bt.isDiscovering) bt.cancelDiscovery()
            val device = bt.getRemoteDevice(address)
            val socket: BluetoothSocket = device.createInsecureRfcommSocketToServiceRecord(RFCOMM_UUID)
            socket.connect()
            onConnected(
                DataInputStream(socket.inputStream),
                DataOutputStream(socket.outputStream)
            ) { runCatching { socket.close() } }
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        _isActive.value = false
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        if (hasPermissions()) {
            advertiseCallback?.let { cb -> runCatching { advertiser?.stopAdvertising(cb) } }
            scanCallback?.let { cb -> runCatching { scanner?.stopScan(cb) } }
        }
        advertiseCallback = null
        scanCallback = null
    }
}
