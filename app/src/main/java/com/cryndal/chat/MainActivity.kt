package com.cryndal.chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cryndal.chat.data.local.ThemeMode
import com.cryndal.chat.ui.CryndalAppRoot
import com.cryndal.chat.ui.CryndalViewModel
import com.cryndal.chat.ui.theme.CryndalChatTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val cryndalViewModel: CryndalViewModel = viewModel()
            val identity by cryndalViewModel.localIdentity.collectAsStateWithLifecycle()
            CryndalChatTheme(
                themeMode = identity?.themeMode ?: ThemeMode.DARK
            ) {
                CryndalAppRoot(viewModel = cryndalViewModel)
            }
        }
    }
}
