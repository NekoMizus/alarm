package com.example.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

internal const val CHANNEL = "ringing"

class AlarmService : Service() {
    companion object {
        internal var active by mutableStateOf<AlarmService?>(null)
            private set
    }

    internal var alarm by mutableStateOf(Alarm())
        private set
    internal var reading by mutableStateOf(LiftReading())
        private set
    internal var playing by mutableStateOf(false)
        private set
    internal var quietSeconds by mutableStateOf(0)
        private set
    private val handler = Handler(Looper.getMainLooper())
    private val startupTimeout = Runnable { ring() }
    private var deadlineMs = 0L
    private val tick = Runnable { updateCountdown() }
    private var monitor: LiftMonitor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audio: AlarmAudio? = null
    private var vibration: AlarmVibration? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val fired = if (intent == null) alarms.ringing else alarms.consume(
            intent.getIntExtra("id", 0), intent.getLongExtra("due", 0), System.currentTimeMillis()
        )
        if (fired == null) {
            if (active === this) return START_STICKY
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // Overlapping alarms share the original reference and require the higher lift.
        if (intent != null && active == null) alarms.ringing = null
        val existing = alarms.ringing
        alarm = fired.copy(liftCm = maxOf(fired.liftCm, existing?.liftCm ?: 0))
        alarms.ringing = alarm
        startForeground(1, notification())
        active = this
        if (monitor == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alarm:lift").apply {
                    acquire(60 * 60 * 1000L)
                }
            val reference = alarms.baseline
            monitor = LiftMonitor(this, alarm.liftCm, reference, { alarms.baseline = it }, ::onReading)
            handler.postDelayed(startupTimeout, 1_000)
            monitor?.start()
            if (reference != 0f && !playing) ring()
        } else {
            monitor?.targetCm = alarm.liftCm
            if (playing || quietSeconds > 0) ring()
        }
        return START_STICKY
    }

    private fun onReading(value: LiftReading) {
        reading = value
        if (playing) return
        if (quietSeconds == 0 || value.unavailable || SystemClock.elapsedRealtime() >= deadlineMs) {
            ring()
        } else if (value.complete) {
            finishRing()
        }
    }

    private fun ring() {
        handler.removeCallbacks(startupTimeout)
        handler.removeCallbacks(tick)
        monitor?.pause()
        quietSeconds = 0
        reading = LiftReading(unavailable = reading.unavailable)
        stopOutputs()
        audio = AlarmAudio(this).also { it.play(alarm) }
        vibration = AlarmVibration(this).also { it.start(alarm.vibration) }
        playing = true
    }

    internal fun startLift() {
        if (active !== this || !playing || reading.unavailable) return
        stopOutputs()
        val now = SystemClock.elapsedRealtime()
        deadlineMs = now + 10_000
        monitor?.beginAttempt(alarms.baseline, now + 300)
        updateCountdown()
    }

    private fun updateCountdown() {
        val remaining = deadlineMs - SystemClock.elapsedRealtime()
        if (remaining <= 0) {
            ring()
            return
        }
        quietSeconds = ((remaining + 999) / 1_000).toInt()
        handler.postDelayed(tick, remaining - (quietSeconds - 1) * 1_000)
    }

    private fun stopOutputs() {
        playing = false
        audio?.stop()
        audio = null
        vibration?.stop()
        vibration = null
    }

    private fun notification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, getString(R.string.alarms), NotificationManager.IMPORTANCE_HIGH)
            channel.setSound(null, null)
            channel.enableVibration(false)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(alarm.label.ifBlank { getString(R.string.app_name) })
            .setContentText(getString(R.string.ring_prompt, alarm.liftCm / 100f))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .build()
    }

    // Only available if pressure registration fails or the sensor stops returning data.
    internal fun stopAfterSensorFailure() {
        if (reading.unavailable) finishRing()
    }

    private fun finishRing() {
        alarms.ringing = null
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        if (active === this) active = null
        handler.removeCallbacksAndMessages(null)
        monitor?.stop()
        monitor = null
        stopOutputs()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }
}
