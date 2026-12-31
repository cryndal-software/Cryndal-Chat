/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat

import android.app.Application
import com.cryndal.chat.data.local.CryndalDatabase
import com.cryndal.chat.data.local.NodePreferences
import com.cryndal.chat.data.repository.CryndalRepository
import com.cryndal.chat.p2p.P2pNodeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class CryndalApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database by lazy { CryndalDatabase.getInstance(this) }
    val preferences by lazy { NodePreferences(this) }
    val p2pManager by lazy {
        P2pNodeManager(
            context = this,
            scope = appScope,
            peerDao = database.peerDao(),
            messageDao = database.messageDao()
        )
    }
    val repository by lazy {
        CryndalRepository(
            peerDao = database.peerDao(),
            messageDao = database.messageDao(),
            preferences = preferences,
            p2pManager = p2pManager
        )
    }
}
