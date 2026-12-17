package com.cryndal.chat.p2p

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import com.cryndal.chat.crypto.CryndalCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    private var recordJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var activeVoiceKey: SecretKey? = null

    private val _localLevel = MutableStateFlow(0f)
    val localLevel: StateFlow<Float> = _localLevel.asStateFlow()

    private val _remoteLevel = MutableStateFlow(0f)
    val remoteLevel: StateFlow<Float> = _remoteLevel.asStateFlow()

    @SuppressLint("MissingPermission")
    fun startCallAudio(
        voiceKey: SecretKey,
        remoteHost: String,
        remoteUdpPort: Int,
        sendUdpVoice: (ByteArray, String, Int) -> Boolean,
        sendTcpFallback: (ByteArray) -> Unit
    ) {
        stopCallAudio()
        activeVoiceKey = voiceKey
        muted.set(false)
        running.set(true)

        configureAudioMode(inCall = true, speaker = false)

        val minPlayBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 4)

        val track = AudioTrack.Builder()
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
        audioTrack = track
        runCatching { track.play() }

        recordJob = scope.launch(Dispatchers.IO) {
            val minRecBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES * 4)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minRecBuf
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder?.release()
                return@launch
            }

            val aec = runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                } else null
            }.getOrNull()

            val pcmBuffer = ByteArray(FRAME_BYTES)
            var sequence = 0L

            try {
                recorder.startRecording()
                while (isActive && running.get()) {
                    val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
                    if (read > 0) {
                        if (muted.get()) {
                            _localLevel.value = 0f
                            continue
                        }
                        val sampleBytes = if (read == pcmBuffer.size) pcmBuffer else pcmBuffer.copyOf(read)
                        _localLevel.value = computeRmsLevel(sampleBytes)

                        val frameWithSeq = ByteBuffer.allocate(8 + sampleBytes.size)
                            .putLong(sequence++)
                            .put(sampleBytes)
                            .array()
                        val encrypted = CryndalCrypto.encryptGcm(
                            key = voiceKey,
                            plaintext = frameWithSeq,
                            aad = "voice".toByteArray()
                        )

                        val udpSent = if (remoteUdpPort > 0 && remoteHost.isNotBlank()) {
                            sendUdpVoice(encrypted, remoteHost, remoteUdpPort)
                        } else false
                        if (!udpSent) {
                            sendTcpFallback(encrypted)
                        }
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { aec?.release() }
                runCatching { recorder.release() }
            }
        }
    }

    fun onEncryptedVoicePacketReceived(encryptedFrame: ByteArray) {
        if (!running.get()) return
        val key = activeVoiceKey ?: return
        val track = audioTrack ?: return
        runCatching {
            val plain = CryndalCrypto.decryptGcm(
                key = key,
                encryptedFrame = encryptedFrame,
                aad = "voice".toByteArray()
            )
            if (plain.size <= 8) return
            val pcm = plain.copyOfRange(8, plain.size)
            _remoteLevel.value = computeRmsLevel(pcm)
            track.write(pcm, 0, pcm.size)
        }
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
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        }
        audioTrack = null
        activeVoiceKey = null
        _localLevel.value = 0f
        _remoteLevel.value = 0f
        configureAudioMode(inCall = false, speaker = false)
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
