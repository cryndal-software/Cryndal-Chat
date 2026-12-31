/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/**
 * Compact encrypted voice note recorder & inline player (Android 5.0+ API 21 compatible).
 * Uses AAC/M4A at 24 kbps / 16 kHz mono (~3 KB/sec) so short voice clips (<20s) stay well
 * under 65 KB and travel reliably over Nostr relays as well as LAN, Wi-Fi Direct, and Bluetooth.
 */
class VoiceNoteManager(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartedAt: Long = 0L

    private var player: MediaPlayer? = null
    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val voiceDir: File by lazy {
        File(context.filesDir, "cryndal_voice_notes").apply { mkdirs() }
    }

    fun startRecording(): Boolean {
        if (_isRecording.value) return false
        stopPlayback()
        return runCatching {
            val file = File(voiceDir, "vn_${UUID.randomUUID().toString().take(10)}.m4a")
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(24_000)
            r.setAudioSamplingRate(16_000)
            r.setAudioChannels(1)
            r.setMaxDuration(25_000)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            recordingFile = file
            recordingStartedAt = System.currentTimeMillis()
            _isRecording.value = true
            true
        }.getOrElse {
            cancelRecording()
            false
        }
    }

    fun stopRecording(): Pair<File, Long>? {
        if (!_isRecording.value) return null
        val file = recordingFile
        val duration = (System.currentTimeMillis() - recordingStartedAt).coerceAtLeast(300L)
        return runCatching {
            recorder?.stop()
            recorder?.release()
            recorder = null
            recordingFile = null
            _isRecording.value = false
            if (file != null && file.exists() && file.length() > 200L) {
                file to duration
            } else {
                file?.delete()
                null
            }
        }.getOrElse {
            cancelRecording()
            null
        }
    }

    fun cancelRecording() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        recordingFile?.delete()
        recordingFile = null
        _isRecording.value = false
    }

    fun togglePlayback(messageId: String, localPath: String) {
        if (_playingMessageId.value == messageId) {
            stopPlayback()
            return
        }
        stopPlayback()
        val file = File(localPath)
        if (!file.exists()) return
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    true
                }
                prepare()
                start()
            }
            player = mp
            _playingMessageId.value = messageId
        }.onFailure {
            stopPlayback()
        }
    }

    fun stopPlayback() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        _playingMessageId.value = null
    }

    fun saveIncomingVoiceNote(messageId: String, bytes: ByteArray): File {
        val safeId = messageId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24)
        val out = File(voiceDir, "vn_in_${safeId}.m4a")
        out.writeBytes(bytes)
        return out
    }
}
