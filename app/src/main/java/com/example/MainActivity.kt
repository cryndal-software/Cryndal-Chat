package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.ThemeMode
import com.example.service.CryndalNotificationHelper
import com.example.ui.CryndalAppRoot
import com.example.ui.CryndalViewModel
import com.example.ui.theme.CryndalChatTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val pendingOpenPeerId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLinkIntent(intent)
        setContent {
            val cryndalViewModel: CryndalViewModel = viewModel()
            val identity by cryndalViewModel.localIdentity.collectAsStateWithLifecycle()
            val openPeerId by pendingOpenPeerId.collectAsStateWithLifecycle()

            CryndalChatTheme(
                themeMode = identity?.themeMode ?: ThemeMode.DARK
            ) {
                CryndalAppRoot(
                    viewModel = cryndalViewModel,
                    pendingOpenPeerId = openPeerId,
                    onConsumedOpenPeerId = { pendingOpenPeerId.value = null }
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
    }
}
