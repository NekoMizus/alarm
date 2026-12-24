package com.example.alarm

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal data class LiftReading(
    val ready: Boolean = false,
    val heightCm: Int = 0,
    val holding: Boolean = false,
    val holdMs: Int = 0,
    val checking: Boolean = false,
    val measuring: Boolean = false,
    val needsMotion: Boolean = false,
    val unavailable: Boolean = false,
) {
    val complete get() = holdMs >= LiftDetector.HOLD_MS
}

internal fun Context.hasBarometer() =
    getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_PRESSURE) != null

internal class LiftMonitor(
    context: Context,
    var targetCm: Int,
    private val baseline: Float = 0f,
    private val onBaseline: (Float) -> Unit = {},
    private val onPlaybackReady: () -> Unit,
    private val soundEnabled: () -> Boolean = { true },
    private val onReading: (LiftReading) -> Unit,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { onReading(LiftReading(unavailable = true)) }
    private lateinit var detector: LiftDetector
    private var startMs = 0L
    private var waiting = true
    private var hasAccelerometer = false
    private var checking = false
    private var settledAtMs = 0L
    private var nextCheckMs = 0L

    // Bound silence independently of sensor delivery. A hold already in progress
    // gets one extension, even if the phone continues moving.
    private val resumeSound = Runnable {
        checking = false
        // A slow lift can get another check within the original motion window.
        // Never carry over pressure samples or time from a partial hold.
        detector.clearPressureWindow()
        nextCheckMs = SystemClock.elapsedRealtime() + 3_000
        onReading(LiftReading(ready = true, needsMotion = detector.needsMotion()))
    }
    private val checkDeadline = Runnable {
        if (detector.isHolding) handler.postDelayed(resumeSound, LiftDetector.HOLD_MS + 500L)
        else resumeSound.run()
    }

    // Capture a clean reference before playback, but never let a slow sensor delay the alarm.
    private val startupTimeout = Runnable {
        val reference = detector.finishBaseline()
        if (reference != 0f) onBaseline(reference)
        beginPlayback()
    }

    private fun beginPlayback() {
        if (!waiting) return
        waiting = false
        handler.removeCallbacks(startupTimeout)
        onPlaybackReady()
    }

    fun start() {
        startMs = SystemClock.elapsedRealtime()
        val pressure = manager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        if (pressure == null || !manager.registerListener(this, pressure, 40_000)) {
            beginPlayback()
            timeout.run()
            return
        }
        val motion = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        hasAccelerometer = motion != null && manager.registerListener(this, motion, 10_000)
        detector = LiftDetector(baseline, hasAccelerometer)
        handler.postDelayed(timeout, 10_000)
        if (baseline != 0f) beginPlayback() else handler.postDelayed(startupTimeout, 1_000)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val time = event.timestamp / 1_000_000
        if (time < startMs) return
        val values = event.values
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            detector.acceleration(time, values[0], values[1], values[2])
            return
        }
        val initial = detector.baseline == 0f
        val useChecks = hasAccelerometer && soundEnabled()
        if (checking && !useChecks) {
            handler.removeCallbacks(checkDeadline)
            handler.removeCallbacks(resumeSound)
            checking = false
        }
        val measure = !useChecks || (checking && time >= settledAtMs)
        if (!detector.sample(time, values[0], targetCm, measure)) return
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 10_000)
        if (detector.baseline == 0f) return
        if (initial) {
            onBaseline(detector.baseline)
            beginPlayback()
        }
        // The first pressure event after pickup requests silence. Ignore buffered
        // samples and let the speaker settle before using any pressure for height.
        if (useChecks && !checking && !detector.needsMotion()) {
            val now = SystemClock.elapsedRealtime()
            if (now >= nextCheckMs) {
                checking = true
                settledAtMs = maxOf(time, now) + 300
                handler.postDelayed(checkDeadline, 3_000)
            }
        }
        onReading(
            LiftReading(
                ready = true,
                checking = checking,
                measuring = measure,
                heightCm = detector.heightCm,
                holding = detector.isHolding,
                holdMs = detector.holdMs,
                needsMotion = detector.needsMotion(),
            )
        )
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    fun stop() {
        startMs = Long.MAX_VALUE
        manager.unregisterListener(this)
        handler.removeCallbacksAndMessages(null)
    }
}
