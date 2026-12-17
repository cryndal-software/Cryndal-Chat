package com.cryndal.chat.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.cryndal.chat.CryndalApp
import com.cryndal.chat.MainActivity

class CryndalCallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ACCEPT_CALL = "com.cryndal.chat.ACTION_ACCEPT_CALL"
        const val ACTION_DECLINE_CALL = "com.cryndal.chat.ACTION_DECLINE_CALL"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? CryndalApp ?: return
        when (intent.action) {
            ACTION_DECLINE_CALL -> {
                CryndalNotificationHelper.cancelCallNotification(context)
                app.p2pManager.declineIncomingCall()
            }
            ACTION_ACCEPT_CALL -> {
                CryndalNotificationHelper.cancelCallNotification(context)
                val hasMic = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasMic) {
                    app.p2pManager.acceptIncomingCall()
                }
                val peerId = intent.getStringExtra(CryndalNotificationHelper.EXTRA_OPEN_PEER_ID).orEmpty()
                val launch = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                    if (peerId.isNotEmpty()) putExtra(CryndalNotificationHelper.EXTRA_OPEN_PEER_ID, peerId)
                    putExtra(CryndalNotificationHelper.EXTRA_OPEN_CALL, true)
                }
                runCatching { context.startActivity(launch) }
            }
        }
    }
}
