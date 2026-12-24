package com.example.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
    internal var prompt by mutableStateOf<WakeCheck?>(null)
        private set
    private val checkTimer = Handler(Looper.getMainLooper())
    private var monitor: LiftMonitor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audio: AlarmAudio? = null
    private var vibration: AlarmVibration? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val now = System.currentTimeMillis()
        val check = alarms.wakeCheck
        when {
            intent?.action == WakeCheck.ACTION || (intent == null && check != null) -> {
                if (check != null && (intent == null || intent.data == check.intent(this).data) && now >= check.due) {
                    if (now >= check.deadline) startChallenge(check.alarm)
                    else if (prompt != check) showPrompt(check, now)
                }
            }
            intent == null -> alarms.ringing?.let { startChallenge(it, restoring = true) }
            else -> alarms.consume(intent.getIntExtra("id", 0), intent.getLongExtra("due", 0), now)
                ?.let { startChallenge(it) }
        }
        if (active === this) return START_STICKY
        stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun startChallenge(fired: Alarm, restoring: Boolean = false) {
        val pending = alarms.wakeCheck
        if (pending != null) {
            clearPrompt()
            alarms.cancelCheck()
        }
        // Overlaps share one challenge. Never switch back to lift during play.
        if (!restoring && active == null) alarms.ringing = null
        val existing = alarms.ringing
        val delay = listOfNotNull(fired, existing, pending?.alarm)
            .filter { it.checkEnabled }.minOfOrNull { it.checkMinutes }
        if (!restoring) alarms.retryLift = fired.liftEnabled && (existing == null || alarms.retryLift)
        alarm = fired.copy(
            liftCm = maxOf(fired.liftCm, existing?.liftCm ?: 0),
            liftEnabled = fired.liftEnabled && existing?.liftEnabled != false && hasBarometer(),
            timing = puzzles?.timing ?: fired.timing,
            checkEnabled = delay != null,
            checkMinutes = delay ?: fired.checkMinutes,
        )
        alarms.ringing = alarm
        foreground()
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
    }

    private fun foreground() {
        startForeground(if (prompt == null) 1 else 2, notification())
        active = this
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alarm:ring").apply {
                    acquire(60 * 60 * 1000L)
                }
        }
    }

    private fun showPrompt(check: WakeCheck, now: Long) {
        alarm = check.alarm
        prompt = check
        foreground()
        // The service timer handles the live screen. The exact alarm survives process death.
        alarms.scheduleTimeout(check)
        val remaining = check.deadline - now
        cue()
        if (remaining > 30_000) checkTimer.postDelayed({ cue() }, remaining - 30_000)
        checkTimer.postDelayed({
            if (prompt == check && alarms.wakeCheck == check) startChallenge(check.alarm)
        }, remaining)
    }

    private fun cue() {
        stopOutputs()
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        audio = AlarmAudio(this).also {
            it.play(alarm.copy(sound = sound.toString(), volume = minOf(20, alarm.volume)), brief = true)
        }
        if (alarm.vibration > 0) {
            vibration = AlarmVibration(this).also { it.start(minOf(12, alarm.vibration)) }
            checkTimer.postDelayed({ vibration?.stop() }, 150)
        }
        checkTimer.postDelayed({ stopOutputs() }, 1_500)
    }

    private fun clearPrompt() {
        checkTimer.removeCallbacksAndMessages(null)
        prompt = null
        stopOutputs()
    }

    internal fun confirmed(check: WakeCheck) {
        if (prompt == check) finishService()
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
        val check = prompt
        val message = if (check != null) getString(R.string.check_notification)
                     else if (alarm.liftEnabled) getString(R.string.ring_prompt, alarm.liftCm / 100f)
                     else getString(R.string.puzzle_prompt, alarm.timing.nonstop, alarm.timing.total)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(if (check != null) getString(R.string.awake_question)
                else alarm.label.ifBlank { getString(R.string.app_name) })
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
        if (check != null) {
            val confirm = PendingIntent.getBroadcast(this, 0, check.intent(this, confirm = true),
                PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(R.drawable.ic_alarm, getString(R.string.awake_confirm), confirm)
            if (Build.VERSION.SDK_INT >= 24) {
                builder.setWhen(check.deadline).setUsesChronometer(true).setChronometerCountDown(true)
            }
        }
        return builder.build()
    }

    internal fun playPuzzles() {
        if (active !== this || puzzles != null || prompt != null) return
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
        if (alarm.checkEnabled) {
            val now = System.currentTimeMillis()
            val check = alarms.beginCheck(alarm.copy(liftEnabled = alarm.liftEnabled || alarms.retryLift), now)
            if (check.due == now) {
                release()
                showPrompt(check, now)
                return
            }
        } else alarms.ringing = null
        finishService()
    }

    private fun finishService() {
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
        clearPrompt()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }
}
