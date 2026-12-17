package com.cryndal.chat.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.cryndal.chat.CryndalApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Restarts CryndalMeshService after device boot, app update, or aggressive OEM task-swipe
 * when background operation is enabled by the user.
 */
class CryndalRestartReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_RESTART_MESH = "com.cryndal.chat.ACTION_RESTART_MESH"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != ACTION_RESTART_MESH
        ) {
            return
        }
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? CryndalApp
                val id = app?.preferences?.nodeIdentityFlow?.first()
                if (id != null && id.isInitialized && id.backgroundServiceEnabled) {
                    CryndalMeshService.start(context.applicationContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
