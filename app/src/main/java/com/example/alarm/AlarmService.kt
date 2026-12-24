package com.example.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.PowerManager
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
    internal var puzzles by mutableStateOf<PuzzleSession?>(null)
        private set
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

        // Overlaps share one challenge. Never switch back to lift during play.
        if (intent != null && active == null) alarms.ringing = null
        val existing = alarms.ringing
        alarm = fired.copy(
            liftCm = maxOf(fired.liftCm, existing?.liftCm ?: 0),
            liftEnabled = fired.liftEnabled && existing?.liftEnabled != false && hasBarometer(),
            timing = puzzles?.timing ?: fired.timing,
        )
        alarms.ringing = alarm
        startForeground(1, notification())
        active = this
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alarm:ring").apply {
                    acquire(60 * 60 * 1000L)
                }
        }
        if (!alarm.liftEnabled) {
            playPuzzles()
            ring()
        } else if (monitor == null) {
            reading = LiftReading()
            monitor = LiftMonitor(
                this, alarm.liftCm, alarms.baseline,
                onBaseline = { alarms.baseline = it }, onPlaybackReady = ::ring
            ) {
                reading = it
                audio?.muted = it.checking
                if (it.unavailable) playPuzzles()
                if (it.complete) finishRing()
            }
            monitor?.start()
        } else {
            monitor?.targetCm = alarm.liftCm
            if (audio != null) ring()
        }
        return START_STICKY
    }

    private fun ring() {
        stopOutputs()
        audio = AlarmAudio(this).also {
            it.muted = alarm.liftEnabled && reading.checking
            it.play(alarm)
        }
        vibration = AlarmVibration(this).also { it.start(alarm.vibration) }
    }

    private fun stopOutputs() {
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
        val prompt = if (alarm.liftEnabled) getString(R.string.ring_prompt, alarm.liftCm / 100f)
                     else getString(R.string.puzzle_prompt, alarm.timing.nonstop, alarm.timing.total)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(alarm.label.ifBlank { getString(R.string.app_name) })
            .setContentText(prompt)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .build()
    }

    internal fun playPuzzles() {
        if (active !== this || puzzles != null) return
        monitor?.stop()
        monitor = null
        if (alarm.liftEnabled) {
            alarm = alarm.copy(liftEnabled = false)
            audio?.muted = false
            alarms.ringing = alarm
            startForeground(1, notification())
            if (audio == null) ring()
        }
        puzzles = PuzzleSession(alarms.playMs, alarm.timing) { total, complete ->
            if (active === this) {
                if (complete) finishRing() else alarms.playMs = total
            }
        }
    }

    private fun finishRing() {
        alarms.ringing = null
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        if (active === this) active = null
        puzzles?.pause()
        puzzles = null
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
