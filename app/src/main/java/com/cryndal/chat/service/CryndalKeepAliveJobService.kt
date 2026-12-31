/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.cryndal.chat.CryndalApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Persisted 15-minute JobScheduler watchdog that checks whether CryndalMeshService
 * is still alive after Doze or aggressive OEM task-killing (Transsion XOS, itel OS,
 * Tecno HiOS, MIUI, ColorOS) and runs a brief relay/outbox heartbeat.
 */
class CryndalKeepAliveJobService : JobService() {

    companion object {
        const val JOB_ID = 4043
        private const val INTERVAL_MS = 15 * 60 * 1000L

        fun schedule(context: Context) {
            runCatching {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                    ?: return
                val existing = scheduler.getPendingJob(JOB_ID)
                if (existing != null) return

                val component = ComponentName(context, CryndalKeepAliveJobService::class.java)
                val info = JobInfo.Builder(JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .setPeriodic(INTERVAL_MS)
                    .build()
                scheduler.schedule(info)
            }
        }

        fun cancel(context: Context) {
            runCatching {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                    ?: return
                scheduler.cancel(JOB_ID)
            }
        }
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext as? CryndalApp ?: return false
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val id = app.preferences.nodeIdentityFlow.first()
                if (id.isInitialized && id.backgroundServiceEnabled) {
                    CryndalMeshService.start(applicationContext)
                    app.p2pManager.startNode(id)
                    app.p2pManager.onBackgroundHeartbeat()
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
