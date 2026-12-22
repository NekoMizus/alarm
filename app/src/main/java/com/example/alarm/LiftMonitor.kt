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
    private val timeout = Runnable { onReading(LiftReading(unavailable = true)) }
    private lateinit var detector: LiftDetector
    private var startMs = 0L

    fun start() {
        startMs = SystemClock.elapsedRealtime()
        val pressure = manager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        if (pressure == null || !manager.registerListener(this, pressure, 100_000)) {
            timeout.run()
            return
        }
        val motion = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        detector = LiftDetector(baseline, motion != null && manager.registerListener(this, motion, 50_000))
        handler.postDelayed(timeout, 10_000)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val time = event.timestamp / 1_000_000
        if (time < startMs) return
        val values = event.values
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val a = sqrt(values[0] * values[0] + values[1] * values[1] + values[2] * values[2])
            if (abs(a - SensorManager.GRAVITY_EARTH) > 0.65f) detector.onMotion(time)
            return
        }
        val initial = detector.baseline == 0f
        if (!detector.sample(time, values[0], targetCm)) return
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 10_000)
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
        manager.unregisterListener(this)
        handler.removeCallbacks(timeout)
    }
}
