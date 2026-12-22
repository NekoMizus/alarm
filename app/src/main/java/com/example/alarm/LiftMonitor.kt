package com.example.alarm

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.sqrt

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
    private val onReading: (LiftReading) -> Unit,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var timedOut = false
    private val timeout = Runnable {
        timedOut = true
        onReading(LiftReading(unavailable = true))
    }
    private var detector: LiftDetector? = null
    private var requireMotion = false
    private var lastPressureMs = -1L
    private var startMs = 0L

    fun start() {
        startMs = SystemClock.elapsedRealtime()
        val pressure = manager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        if (pressure == null || !manager.registerListener(this, pressure, 100_000)) {
            timeout.run()
            return
        }
        val motion = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        requireMotion = motion != null && manager.registerListener(this, motion, 50_000)
        detector = LiftDetector(baseline, requireMotion)
        handler.postDelayed(timeout, 10_000)
    }

    // While the alarm plays, watch for sensor failure without measuring a lift.
    fun pause() {
        val current = detector ?: return
        detector = null
        if (current.baseline == 0f) {
            val reference = current.finishBaseline()
            if (reference != 0f) onBaseline(reference)
        }
    }

    fun beginAttempt(reference: Float, settledAtMs: Long) {
        startMs = settledAtMs
        detector = LiftDetector(reference, requireMotion)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val time = event.timestamp / 1_000_000
        if (time < startMs) return
        val values = event.values
        val detector = detector
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            if (detector == null) return
            val a = sqrt(values[0] * values[0] + values[1] * values[1] + values[2] * values[2])
            if (abs(a - SensorManager.GRAVITY_EARTH) > 0.65f) detector.onMotion(time)
            return
        }
        if (time <= lastPressureMs || !LiftDetector.validPressure(values[0])) return
        lastPressureMs = time
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 10_000)
        val recovered = timedOut
        timedOut = false
        if (detector == null) {
            if (recovered) onReading(LiftReading())
            return
        }
        val initial = detector.baseline == 0f
        if (!detector.sample(time, values[0], targetCm)) return
        if (detector.baseline == 0f) return
        if (initial) onBaseline(detector.baseline)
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
        handler.removeCallbacks(timeout)
    }
}
