package com.cryndal.chat.p2p

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.cryndal.chat.crypto.CryndalCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey
import kotlin.math.sqrt

class VoiceCallEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val SAMPLE_RATE = 16000
        private const val FRAME_SAMPLES = 320 // 20ms @ 16kHz
        private const val FRAME_BYTES = FRAME_SAMPLES * 2
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val trackLock = Any()

    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private var playbackChannel: Channel<ByteArray>? = null
    private var audioTrack: AudioTrack? = null
    private var activeVoiceKey: SecretKey? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val _localLevel = MutableStateFlow(0f)
    val localLevel: StateFlow<Float> = _localLevel.asStateFlow()

    private val _remoteLevel = MutableStateFlow(0f)
    val remoteLevel: StateFlow<Float> = _remoteLevel.asStateFlow()

    @SuppressLint("MissingPermission")
    fun startCallAudio(
        voiceKey: SecretKey,
        useUdpTransport: Boolean,
        remoteHost: String,
        remoteUdpPort: Int,
        sendUdpVoice: (ByteArray, String, Int) -> Boolean,
        sendTcpFallback: (ByteArray) -> Boolean,
        sendKeepalive: (() -> Unit)? = null
    ) {
        stopCallAudio()
        activeVoiceKey = voiceKey
        muted.set(false)
        running.set(true)

        requestCallAudioFocus()
        configureAudioMode(inCall = true, speaker = false)
        runCatching { audioManager.isMicrophoneMute = false }

        val minPlayBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 10)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minPlayBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        synchronized(trackLock) {
            audioTrack = track
            runCatching { track?.play() }
        }

        val rxChannel = Channel<ByteArray>(capacity = 14, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        playbackChannel = rxChannel
        playbackJob = scope.launch(Dispatchers.IO) {
            var lastPlayedSeq = -1L
            for (encryptedFrame in rxChannel) {
                if (!running.get()) break
                val key = activeVoiceKey ?: continue
                runCatching {
                    val plain = CryndalCrypto.decryptGcm(
                        key = key,
                        encryptedFrame = encryptedFrame,
                        aad = "voice".toByteArray()
                    )
                    if (plain.size <= 8) return@runCatching
                    val seq = ByteBuffer.wrap(plain, 0, 8).long
                    // Drop duplicate or ancient out-of-order UDP voice packets to prevent crackle
                    if (lastPlayedSeq >= 0L && seq <= lastPlayedSeq && (lastPlayedSeq - seq) < 50L) {
                        return@runCatching
                    }
                    lastPlayedSeq = seq
                    val pcm = plain.copyOfRange(8, plain.size)
                    _remoteLevel.value = computeRmsLevel(pcm)
                    synchronized(trackLock) {
                        val activeTrack = audioTrack ?: return@synchronized
                        if (activeTrack.state == AudioTrack.STATE_INITIALIZED) {
                            if (activeTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                runCatching { activeTrack.play() }
                            }
                            activeTrack.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                        }
                    }
                }
            }
        }

        recordJob = scope.launch(Dispatchers.IO) {
            // Brief settle so ringtone AudioTrack releases cleanly on MediaTek/Transsion HALs
            delay(80L)
            if (!isActive || !running.get()) return@launch
            configureAudioMode(inCall = true, speaker = false)

            val minRecBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES * 8)

            val initialRecorder = createRecorder(MediaRecorder.AudioSource.VOICE_COMMUNICATION, minRecBuf)
                ?: createRecorder(MediaRecorder.AudioSource.MIC, minRecBuf)
                ?: return@launch

            var activeRecorder: AudioRecord = initialRecorder

            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            fun attachFx(sessionId: Int) {
                runCatching {
                    aec?.release()
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                    }
                }
                runCatching {
                    ns?.release()
                    if (NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                    }
                }
                runCatching {
                    agc?.release()
                    if (AutomaticGainControl.isAvailable()) {
                        agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                    }
                }
            }
            attachFx(activeRecorder.audioSessionId)

            val pcmBuffer = ByteArray(FRAME_BYTES)
            var sequence = 0L
            var silentFrames = 0
            var mutedFrames = 0
            var switchedToMicFallback = false

            try {
                activeRecorder.startRecording()
                while (isActive && running.get()) {
                    val read = activeRecorder.read(pcmBuffer, 0, pcmBuffer.size)
                    if (read > 0) {
                        if (muted.get()) {
                            _localLevel.value = 0f
                            silentFrames = 0
                            mutedFrames++
                            // Keep carrier NAT UDP pinhole alive during silence/mute
                            if (mutedFrames % 100 == 0) {
                                sendKeepalive?.invoke()
                            }
                            continue
                        }
                        mutedFrames = 0
                        val sampleBytes = if (read == pcmBuffer.size) pcmBuffer else pcmBuffer.copyOf(read)
                        val rms = computeRmsLevel(sampleBytes)
                        _localLevel.value = rms

                        // Fallback quickly to MIC if OEM firmware (e.g., XOS/itel/MediaTek) outputs zeroed frames on VOICE_COMMUNICATION
                        if (!switchedToMicFallback && rms == 0f) {
                            silentFrames++
                            if (silentFrames >= 15) {
                                switchedToMicFallback = true
                                val fallback = createRecorder(MediaRecorder.AudioSource.MIC, minRecBuf)
                                if (fallback != null) {
                                    runCatching { activeRecorder.stop() }
                                    runCatching { activeRecorder.release() }
                                    activeRecorder = fallback
                                    attachFx(fallback.audioSessionId)
                                    fallback.startRecording()
                                    silentFrames = 0
                                    continue
                                }
                            }
                        } else {
                            silentFrames = 0
                        }

                        val frameWithSeq = ByteBuffer.allocate(8 + sampleBytes.size)
                            .putLong(sequence++)
                            .put(sampleBytes)
                            .array()
                        val encrypted = CryndalCrypto.encryptGcm(
                            key = voiceKey,
                            plaintext = frameWithSeq,
                            aad = "voice".toByteArray()
                        )

                        if (useUdpTransport && remoteUdpPort > 0 && remoteHost.isNotBlank()) {
                            val sentUdp = sendUdpVoice(encrypted, remoteHost, remoteUdpPort)
                            if (!sentUdp) {
                                sendTcpFallback(encrypted)
                            }
                        } else {
                            // Reliable direct stream (LAN TCP / WAN TCP / Wi-Fi Direct / Bluetooth)
                            val sentTcp = sendTcpFallback(encrypted)
                            if (!sentTcp && remoteUdpPort > 0 && remoteHost.isNotBlank()) {
                                sendUdpVoice(encrypted, remoteHost, remoteUdpPort)
                            }
                        }
                    }
                }
            } finally {
                runCatching { activeRecorder.stop() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { agc?.release() }
                runCatching { activeRecorder.release() }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(audioSource: Int, bufferSize: Int): AudioRecord? {
        val rec = runCatching {
            AudioRecord(
                audioSource,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        }.getOrNull()
        return if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
            rec
        } else {
            rec?.release()
            null
        }
    }

    fun onEncryptedVoicePacketReceived(encryptedFrame: ByteArray) {
        if (!running.get()) return
        // Non-blocking enqueue so UDP/TCP receive loops never stall on AudioTrack.write
        playbackChannel?.trySend(encryptedFrame)
    }

    fun setMuted(isMuted: Boolean) {
        muted.set(isMuted)
        if (isMuted) _localLevel.value = 0f
    }

    fun setSpeakerphone(enabled: Boolean) {
        configureAudioMode(inCall = running.get(), speaker = enabled)
    }

    fun stopCallAudio() {
        running.set(false)
        recordJob?.cancel()
        recordJob = null
        playbackChannel?.close()
        playbackChannel = null
        playbackJob?.cancel()
        playbackJob = null
        synchronized(trackLock) {
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.release()
            }
            audioTrack = null
        }
        activeVoiceKey = null
        _localLevel.value = 0f
        _remoteLevel.value = 0f
        abandonCallAudioFocus()
        configureAudioMode(inCall = false, speaker = false)
    }

    private fun requestCallAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
        }
    }

    private fun abandonCallAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        }
    }

    private fun configureAudioMode(inCall: Boolean, speaker: Boolean) {
        runCatching {
            if (inCall) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val targetType = if (speaker) {
                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    } else {
                        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                    val device = audioManager.availableCommunicationDevices
                        .firstOrNull { it.type == targetType }
                    if (device != null) {
                        audioManager.setCommunicationDevice(device)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = speaker
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = false
                }
                audioManager.mode = AudioManager.MODE_NORMAL
            }
        }
    }

    private fun computeRmsLevel(pcm16: ByteArray): Float {
        if (pcm16.size < 2) return 0f
        var sumSq = 0.0
        val count = pcm16.size / 2
        for (i in 0 until count) {
            val low = pcm16[i * 2].toInt() and 0xFF
            val high = pcm16[i * 2 + 1].toInt()
            val sample = (high shl 8) or low
            val norm = sample / 32768.0
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / count).toFloat()
        return (rms * 4.5f).coerceIn(0f, 1f)
    }
}
