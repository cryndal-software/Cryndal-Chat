/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLinkIntent(intent)
        setContent {
            val cryndalViewModel: CryndalViewModel = viewModel()
            val identity by cryndalViewModel.localIdentity.collectAsStateWithLifecycle()
            val openPeerId by pendingOpenPeerId.collectAsStateWithLifecycle()

            CryndalChatTheme(
                themeMode = identity?.themeMode ?: ThemeMode.SYSTEM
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
