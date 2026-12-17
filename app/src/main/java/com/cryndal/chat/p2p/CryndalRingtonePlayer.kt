package com.cryndal.chat.p2p

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Generates and plays Cryndal Chat's signature harmonic polyphonic chime ringtone
 * for incoming calls and a warm pulse ringback tone for outgoing calls.
 * Respects device ringer mode (Silent/Vibrate).
 */
class CryndalRingtonePlayer(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var playJob: Job? = null
    private var activeTrack: AudioTrack? = null

    fun startIncomingRing() {
        stop()
        val ringerMode = runCatching { audioManager.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)
        if (ringerMode == AudioManager.RINGER_MODE_SILENT) return

        val incomingPcm = if (ringerMode == AudioManager.RINGER_MODE_NORMAL) {
            synthesizeIncomingCryndalChime()
        } else null

        playJob = scope.launch(Dispatchers.IO) {
            if (incomingPcm != null) {
                val track = createTrack(
                    sampleCount = incomingPcm.size,
                    usage = AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
                    contentType = AudioAttributes.CONTENT_TYPE_SONIFICATION
                )
                activeTrack = track
                runCatching { track?.play() }
                while (isActive) {
                    triggerIncomingVibration()
                    runCatching {
                        track?.write(incomingPcm, 0, incomingPcm.size, AudioTrack.WRITE_BLOCKING)
                    }
                    delay(1050L)
                }
            } else {
                while (isActive) {
                    triggerIncomingVibration()
                    delay(2000L)
                }
            }
        }
    }

    fun startOutgoingRingback() {
        stop()
        val ringbackPcm = synthesizeOutgoingRingbackTone()
        playJob = scope.launch(Dispatchers.IO) {
            val track = createTrack(
                sampleCount = ringbackPcm.size,
                usage = AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
                contentType = AudioAttributes.CONTENT_TYPE_SONIFICATION
            )
            activeTrack = track
            runCatching { track?.play() }
            while (isActive) {
                runCatching {
                    track?.write(ringbackPcm, 0, ringbackPcm.size, AudioTrack.WRITE_BLOCKING)
                }
                delay(1800L)
            }
        }
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.release()
        }
        activeTrack = null
        runCatching { getVibrator()?.cancel() }
    }

    private fun createTrack(sampleCount: Int, usage: Int, contentType: Int): AudioTrack? {
        val sampleRate = 22050
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleCount)
        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(contentType)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()
    }

    /**
     * Cryndal Signature Incoming Chime: E major 9 celestial crystal arpeggio
     * (E5 -> G#5 -> B5 -> D#6 -> E6) with warm octave shimmer & gentle envelope.
     */
    private fun synthesizeIncomingCryndalChime(): ShortArray {
        val sampleRate = 22050
        val durationSec = 1.45
        val totalSamples = (sampleRate * durationSec).toInt()
        val out = ShortArray(totalSamples)

        // Notes in Hz with start offset & decay rate
        val notes = listOf(
            Triple(659.25, 0.00, 4.2),   // E5
            Triple(830.61, 0.14, 4.2),   // G#5
            Triple(987.77, 0.28, 4.0),   // B5
            Triple(1244.51, 0.44, 3.6),  // D#6
            Triple(1318.51, 0.62, 2.8)   // E6 resolve
        )

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            var mix = 0.0
            for ((freq, start, decay) in notes) {
                val nt = t - start
                if (nt >= 0.0) {
                    val attack = (nt / 0.014).coerceAtMost(1.0)
                    val env = attack * exp(-decay * nt)
                    val fundamental = sin(2.0 * PI * freq * nt)
                    val harmonic2 = 0.28 * sin(2.0 * PI * (freq * 2.0) * nt)
                    val warmSub = 0.18 * sin(2.0 * PI * (freq * 0.5) * nt)
                    mix += (fundamental + harmonic2 + warmSub) * env
                }
            }
            // Global smooth fade out at end of phrase
            val tailFade = if (t > durationSec - 0.15) ((durationSec - t) / 0.15).coerceIn(0.0, 1.0) else 1.0
            val sampleVal = (mix * 0.34 * tailFade * Short.MAX_VALUE)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = sampleVal.toShort()
        }
        return out
    }

    /**
     * Subtle soft ringback tone for the caller (B4 + E5 warm double chime).
     */
    private fun synthesizeOutgoingRingbackTone(): ShortArray {
        val sampleRate = 22050
        val durationSec = 0.72
        val totalSamples = (sampleRate * durationSec).toInt()
        val out = ShortArray(totalSamples)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val env1 = if (t < 0.28) sin(PI * t / 0.28) else 0.0
            val env2 = if (t in 0.36..0.68) sin(PI * (t - 0.36) / 0.32) else 0.0
            val tone = (0.65 * sin(2.0 * PI * 493.88 * t) + 0.35 * sin(2.0 * PI * 659.25 * t)) * (env1 + env2)
            out[i] = (tone * 0.24 * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }

    private fun triggerIncomingVibration() {
        runCatching {
            val vib = getVibrator() ?: return
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 110, 220), -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(longArrayOf(0, 180, 110, 220), -1)
            }
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}
