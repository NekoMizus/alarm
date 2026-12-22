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
    private val onReading: (LiftReading) -> Unit,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { onReading(LiftReading(unavailable = true)) }
    private lateinit var detector: LiftDetector
    private var startMs = 0L
    private var waiting = true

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
            timeout.run()
            beginPlayback()
            return
        }
        val motion = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        detector = LiftDetector(baseline, motion != null && manager.registerListener(this, motion, 10_000))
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
        if (!detector.sample(time, values[0], targetCm)) return
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 10_000)
        if (detector.baseline == 0f) return
        if (initial) {
            onBaseline(detector.baseline)
            beginPlayback()
        }
        onReading(
            LiftReading(
                ready = true,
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
