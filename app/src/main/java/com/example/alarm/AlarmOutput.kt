package com.example.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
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
    private var job: Job? = null

    fun play(alarm: Alarm, onFallback: () -> Unit = {}) {
        val sources = listOfNotNull(
            alarm.sound.takeIf { it.isNotEmpty() }?.let(Uri::parse),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ).distinct().iterator()
        fun next() {
            player?.release()
            player = null
            job?.cancel()
            if (!scope.isActive) return
            if (!sources.hasNext()) {
                // The system alarm may itself be set to Silent.
                tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, alarm.volume) }.getOrNull()
                job = scope.launch {
                    while (isActive) {
                        tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 750)
                        delay(1100)
                    }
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
                    media.isLooping = true
                    val gain = alarm.volume / 100f
                    media.setVolume(gain, gain)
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
        player?.release()
        player = null
        tone?.release()
        tone = null
    }
}

@Suppress("DEPRECATION")
internal class AlarmVibration(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    fun start(level: Int) {
        if (level == 0 || !vibrator.hasVibrator()) return
        val pulse = 80L + level * 4L
        val timings = longArrayOf(0L, pulse, 180L, pulse, 950L)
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
    }

    fun stop() = vibrator.cancel()
}
