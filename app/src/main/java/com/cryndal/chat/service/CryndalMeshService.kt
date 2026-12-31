/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.cryndal.chat.CryndalApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground Service keeping Cryndal Chat's P2P listeners, Nostr relay subscriptions,
 * Bluetooth/Wi-Fi Direct offline mesh, and queued message outbox active in the background.
 * Uses remoteMessaging on Android 14+ (no 6h dataSync timeout cap), avoids holding a
 * persistent PARTIAL_WAKE_LOCK (which triggers Transsion XOS / itel OS / HiOS battery killers),
 * and pairs with CryndalKeepAliveJobService + allowWhileIdle alarm recovery.
 */
class CryndalMeshService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var statusJob: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile
    private var backgroundEnabled = true

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, CryndalMeshService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            CryndalKeepAliveJobService.cancel(context)
            runCatching {
                context.stopService(Intent(context, CryndalMeshService::class.java))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CryndalNotificationHelper.ensureChannels(this)
        val initialNotif = CryndalNotificationHelper.buildServiceNotification(
            this,
            "Ready for offline mesh & cross-city chats"
        )
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                startForeground(
                    CryndalNotificationHelper.NOTIF_ID_SERVICE,
                    initialNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                startForeground(
                    CryndalNotificationHelper.NOTIF_ID_SERVICE,
                    initialNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            }
            else -> {
                startForeground(CryndalNotificationHelper.NOTIF_ID_SERVICE, initialNotif)
            }
        }

        acquireWifiLock()
        CryndalKeepAliveJobService.schedule(applicationContext)

        val app = application as CryndalApp
        serviceScope.launch {
            val id = app.preferences.nodeIdentityFlow.first()
            backgroundEnabled = id.backgroundServiceEnabled
            if (id.isInitialized && id.backgroundServiceEnabled) {
                app.p2pManager.startNode(id)
                app.p2pManager.onBackgroundHeartbeat()
            } else {
                CryndalKeepAliveJobService.cancel(applicationContext)
            }
        }

        statusJob = serviceScope.launch {
            app.p2pManager.nodeStatus.collect { status ->
                val summary = buildString {
                    val live = status.activeSessionCount
                    if (live > 0) append("$live active chat(s) · ")
                    if (status.relayCount > 0) append("Online Relay") else append("Offline Ready")
                    if (status.bluetoothActive || status.wifiDirectActive) append(" + Mesh")
                }
                val updated = CryndalNotificationHelper.buildServiceNotification(
                    this@CryndalMeshService,
                    summary
                )
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                runCatching { nm.notify(CryndalNotificationHelper.NOTIF_ID_SERVICE, updated) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? CryndalApp
        serviceScope.launch {
            val id = app?.preferences?.nodeIdentityFlow?.first()
            if (id != null && id.isInitialized && id.backgroundServiceEnabled) {
                backgroundEnabled = true
                CryndalKeepAliveJobService.schedule(applicationContext)
                app.p2pManager.onBackgroundHeartbeat()
            }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        if (backgroundEnabled) {
            CryndalKeepAliveJobService.schedule(applicationContext)
            scheduleRestartAlarm()
        }
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (backgroundEnabled) {
            CryndalKeepAliveJobService.schedule(applicationContext)
            scheduleRestartAlarm()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseWifiLock()
        statusJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireWifiLock() {
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "cryndal:mesh_wifilock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun scheduleRestartAlarm() {
        runCatching {
            val restartIntent = Intent(applicationContext, CryndalRestartReceiver::class.java).apply {
                action = CryndalRestartReceiver.ACTION_RESTART_MESH
            }
            val pi = PendingIntent.getBroadcast(
                applicationContext,
                4042,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val triggerAt = SystemClock.elapsedRealtime() + 2500L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        }
    }
}
