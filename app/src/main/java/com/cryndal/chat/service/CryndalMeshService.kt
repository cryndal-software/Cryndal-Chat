package com.cryndal.chat.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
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
 * Bluetooth/Wi-Fi Direct offline mesh, and queued message outbox active in the background
 * so incoming messages and voice calls are never missed.
 */
class CryndalMeshService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var statusJob: Job? = null

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, CryndalMeshService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                CryndalNotificationHelper.NOTIF_ID_SERVICE,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(CryndalNotificationHelper.NOTIF_ID_SERVICE, initialNotif)
        }

        val app = application as CryndalApp
        serviceScope.launch {
            val id = app.preferences.nodeIdentityFlow.first()
            if (id.isInitialized) {
                app.p2pManager.startNode(id)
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
        return START_STICKY
    }

    override fun onDestroy() {
        statusJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
