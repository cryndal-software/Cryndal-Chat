/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Lightweight open-source ntfy / UnifiedPush zero-metadata wake-up client.
 * Never transmits message text, sender identity, or phone numbers — only an empty
 * wake-up ping to a random topic so Cryndal knows to pull encrypted events from Nostr relays.
 */
class NtfyPushClient(
    private val scope: CoroutineScope,
    private val onWakePing: () -> Unit
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val pingClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private var streamJob: Job? = null
    private var activeCall: Call? = null
    @Volatile
    private var subscribedSignature: String = ""

    fun startSubscription(serverUrl: String, topic: String) {
        val cleanBase = serverUrl.trim().trimEnd('/')
        val cleanTopic = topic.trim()
        if (!cleanBase.startsWith("https://") && !cleanBase.startsWith("http://")) return
        if (cleanTopic.length < 8) return
        val sig = "$cleanBase|$cleanTopic"
        if (sig == subscribedSignature && streamJob?.isActive == true) return

        stop()
        subscribedSignature = sig
        streamJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 3_000L
            while (isActive) {
                try {
                    val req = Request.Builder()
                        .url("$cleanBase/$cleanTopic/json")
                        .get()
                        .build()
                    val call = httpClient.newCall(req)
                    activeCall = call
                    call.execute().use { resp ->
                        if (resp.isSuccessful) {
                            backoffMs = 3_000L
                            val bodyStream = resp.body?.byteStream() ?: return@use
                            BufferedReader(InputStreamReader(bodyStream)).use { reader ->
                                while (isActive) {
                                    val line = reader.readLine() ?: break
                                    if (line.isBlank()) continue
                                    val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                                    if (obj.optString("event") == "message") {
                                        onWakePing()
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    activeCall = null
                }
                if (!isActive) break
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
            }
        }
    }

    fun sendWakePing(serverUrl: String, topic: String) {
        val cleanBase = serverUrl.trim().trimEnd('/')
        val cleanTopic = topic.trim()
        if ((!cleanBase.startsWith("https://") && !cleanBase.startsWith("http://")) || cleanTopic.length < 8) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val body = "1".toRequestBody("text/plain".toMediaType())
                val req = Request.Builder()
                    .url("$cleanBase/$cleanTopic")
                    .header("Title", "Cryndal")
                    .header("Priority", "high")
                    .post(body)
                    .build()
                pingClient.newCall(req).execute().close()
            }
        }
    }

    fun stop() {
        subscribedSignature = ""
        streamJob?.cancel()
        streamJob = null
        runCatching { activeCall?.cancel() }
        activeCall = null
    }
}
