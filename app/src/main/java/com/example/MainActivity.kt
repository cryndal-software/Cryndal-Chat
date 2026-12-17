package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.ThemeMode
import com.example.ui.CryndalAppRoot
import com.example.ui.CryndalViewModel
import com.example.ui.theme.CryndalChatTheme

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
