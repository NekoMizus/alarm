package com.example.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val alarmAudio = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ALARM)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .build()

internal class AlarmAudio(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var enhancer: LoudnessEnhancer? = null
    private var job: Job? = null
    private var gain = 1f

    // Keep the looping file and its audio session alive across lift checks.
    var muted = false
        set(value) {
            if (field == value) return
            field = value
            player?.let { applyVolume(it) }
            tone?.let { updateBeep(it) }
        }

    private fun applyVolume(media: MediaPlayer) {
        val volume = if (muted) 0f else gain
        media.setVolume(volume, volume)
    }

    private fun updateBeep(source: ToneGenerator) {
        job?.cancel()
        if (muted) {
            source.stopTone()
            return
        }
        job = scope.launch {
            while (isActive) {
                source.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 750)
                delay(1100)
            }
        }
    }

    private fun boost(volume: Int, sessionId: Int) {
        // Never attach to session zero (the global mix). Ramp up to +12 dB at 100%.
        if (sessionId <= 0 || volume <= 70) return
        try {
            val effect = LoudnessEnhancer(sessionId)
            enhancer = effect
            effect.setTargetGain((volume - 70) * 40) // millibels
            if (effect.setEnabled(true) == AudioEffect.SUCCESS) return
        } catch (_: RuntimeException) {
            // The device may not support this effect. Keep playing the selected sound.
        }
        releaseBoost()
    }

    private fun releaseBoost() {
        enhancer?.release()
        enhancer = null
    }

    private fun releaseSource() {
        releaseBoost()
        player?.release()
        player = null
        tone?.release()
        tone = null
    }

    fun play(alarm: Alarm, brief: Boolean = false, onFallback: () -> Unit = {}) {
        gain = alarm.volume / 100f
        val sources = listOfNotNull(
            alarm.sound.takeIf { it.isNotEmpty() }?.let(Uri::parse),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ).distinct().iterator()
        fun next() {
            releaseSource()
            job?.cancel()
            if (!scope.isActive) return
            if (!sources.hasNext()) {
                // The system alarm may itself be set to Silent.
                tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, alarm.volume) }.getOrNull()
                tone?.let {
                    boost(alarm.volume, it.audioSessionId)
                    updateBeep(it)
                }
                return
            }
            val uri = sources.next()
            // A remote document provider can block inside setDataSource even after cancellation.
            // Let the next tone start independently while that call finishes on its IO thread.
            val timer = scope.launch {
                delay(4_000)
                onFallback()
                next()
            }
            job = scope.launch {
                val media = MediaPlayer()
                var started = false
                try {
                    media.setAudioAttributes(alarmAudio)
                    withContext(Dispatchers.IO) {
                        media.setDataSource(context, uri)
                        media.prepare()
                    }
                    media.isLooping = !brief
                    applyVolume(media)
                    boost(alarm.volume, media.audioSessionId)
                    media.setOnErrorListener { failed, _, _ ->
                        if (player === failed) {
                            onFallback()
                            next()
                        }
                        true
                    }
                    media.start()
                    started = true
                    player = media
                } catch (_: Exception) {
                    // Missing, revoked or undecodable file. Try the next source.
                } finally {
                    timer.cancel()
                    if (!started) media.release()
                }
                if (!started && isActive) {
                    onFallback()
                    next()
                }
            }
        }
        next()
    }

    fun stop() {
        scope.cancel()
        releaseSource()
    }
}

@Suppress("DEPRECATION")
internal class AlarmVibration(context: Context) {
    // Android cancels vibration for the whole app. A closing preview must not stop a new alarm.
    private companion object {
        var current: AlarmVibration? = null
    }

    private val vibrator = context.applicationContext.getSystemService(Vibrator::class.java)

    fun start(level: Int) {
        current?.stop()
        if (level == 0 || !vibrator.hasVibrator()) return
        // Above halfway, lengthen each pulse and shorten both gaps, even on on/off motors.
        val extra = (level - 50).coerceAtLeast(0)
        val pulse = 80L + level * 4L + extra * 10L
        val timings = longArrayOf(0L, pulse, 180L - extra * 2L, pulse, 950L - extra * 15L)
        if (Build.VERSION.SDK_INT >= 26) {
            val amplitude = if (vibrator.hasAmplitudeControl()) level * 255 / 100
                            else VibrationEffect.DEFAULT_AMPLITUDE
            val effect = VibrationEffect.createWaveform(
                timings, intArrayOf(0, amplitude, 0, amplitude, 0), 0
            )
            vibrator.vibrate(effect, alarmAudio)
        } else {
            vibrator.vibrate(timings, 0, alarmAudio)
        }
        current = this
    }

    fun stop() {
        if (current !== this) return
        vibrator.cancel()
        current = null
    }
}
