package com.cryndal.chat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.service.CryndalNotificationHelper
import com.cryndal.chat.ui.CryndalAppRoot
import com.cryndal.chat.ui.CryndalViewModel
import com.cryndal.chat.ui.theme.CryndalChatTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val pendingOpenPeerId = MutableStateFlow<String?>(null)
    private val pendingOpenCall = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLinkIntent(intent)
        setContent {
            val cryndalViewModel: CryndalViewModel = viewModel()
            val identity by cryndalViewModel.localIdentity.collectAsStateWithLifecycle()
            val openPeerId by pendingOpenPeerId.collectAsStateWithLifecycle()
            val openCall by pendingOpenCall.collectAsStateWithLifecycle()

            CryndalChatTheme(
                themeMode = identity?.themeMode ?: ThemeMode.DARK
            ) {
                CryndalAppRoot(
                    viewModel = cryndalViewModel,
                    pendingOpenPeerId = openPeerId,
                    pendingOpenCall = openCall,
                    onConsumedOpenPeerId = { pendingOpenPeerId.value = null },
                    onConsumedOpenCall = { pendingOpenCall.value = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        val peerId = intent?.getStringExtra(CryndalNotificationHelper.EXTRA_OPEN_PEER_ID)
        if (!peerId.isNullOrBlank()) {
            pendingOpenPeerId.value = peerId
        }
        if (intent?.getBooleanExtra(CryndalNotificationHelper.EXTRA_OPEN_CALL, false) == true) {
            pendingOpenCall.value = true
        }
    }
}
