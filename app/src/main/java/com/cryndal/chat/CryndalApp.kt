package com.cryndal.chat

import android.app.Application
import com.cryndal.chat.data.local.CryndalDatabase
import com.cryndal.chat.data.local.NodePreferences
import com.cryndal.chat.data.repository.CryndalRepository
import com.cryndal.chat.p2p.P2pNodeManager
import com.cryndal.chat.p2p.VoiceCallEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class CryndalApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database by lazy { CryndalDatabase.getInstance(this) }
    val preferences by lazy { NodePreferences(this) }
    val voiceEngine by lazy { VoiceCallEngine(this, appScope) }
    val p2pManager by lazy {
        P2pNodeManager(
            context = this,
            scope = appScope,
            peerDao = database.peerDao(),
            messageDao = database.messageDao(),
            callLogDao = database.callLogDao(),
            voiceEngine = voiceEngine
        )
    }
    val repository by lazy {
        CryndalRepository(
            peerDao = database.peerDao(),
            messageDao = database.messageDao(),
            callLogDao = database.callLogDao(),
            preferences = preferences,
            p2pManager = p2pManager
        )
    }
}
