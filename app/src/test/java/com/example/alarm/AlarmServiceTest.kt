package com.example.alarm

import android.app.AlarmManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import android.os.Looper
import java.util.concurrent.TimeUnit
import android.os.Vibrator
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.SensorEventBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmServiceTest {
    private val app get() = RuntimeEnvironment.getApplication() as AlarmApp

    @Test @Config(sdk = [23, 35])
    fun strongVibrationKeepsMotorOnBetweenShortPausesEvenWithoutAmplitudeControl() {
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        motor.setHasAmplitudeControl(false)
        val vibration = AlarmVibration(app)
        vibration.start(0)
        assertFalse(motor.isVibrating)
        vibration.start(50)
        assertArrayEquals(longArrayOf(0, 280, 180, 280, 950), motor.pattern)
        vibration.stop()
        vibration.start(100)
        assertEquals(0, motor.repeat)
        assertArrayEquals(longArrayOf(0, 980, 80, 980, 200), motor.pattern)
        vibration.stop()
        assertFalse(motor.isVibrating)
    }

    @Test fun closingPreviewDoesNotCancelTheRingingAlarm() {
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        motor.setHasAmplitudeControl(true)
        val preview = AlarmVibration(app)
        val alarm = AlarmVibration(app)
        preview.start(50)
        alarm.start(100)
        preview.stop()
        assertTrue(motor.isVibrating)
        assertArrayEquals(longArrayOf(0, 980, 80, 980, 200), motor.pattern)
        alarm.stop()
        assertFalse(motor.isVibrating)
    }

    @Test fun deniedScheduleDoesNotSaveAnEnabledAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(app.store.save(Alarm()))
        assertTrue(app.store.items.isEmpty())
    }

    @Test fun repeatingAlarmSurvivesRestoreAndReschedulesOnlyOnce() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarm = Alarm(days = 31, sound = "content://test/tone", soundName = "Song", liftCm = 180)
        assertTrue(app.store.save(alarm))
        val restored = AlarmStore(app)
        val saved = restored.items.single()
        assertEquals(alarm.copy(id = saved.id, due = saved.due), saved)
        val manager = app.getSystemService(AlarmManager::class.java)
        manager.cancelAll()
        restored.restore()
        assertEquals(saved.due, manager.nextAlarmClock.triggerTime)
        assertEquals(saved, restored.consume(saved.id, saved.due, saved.due))
        assertTrue(restored.items.single().due > saved.due)
        assertNull(restored.consume(saved.id, saved.due, saved.due))
    }

    @Test fun serviceRejectsManualStopAndKeepsReferenceOnRestart() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        sensors.addSensor(pressure)
        var time = SystemClock.elapsedRealtimeNanos()
        fun sendPressure(hpa: Float, count: Int) {
            repeat(count) {
                time += 100_000_000
                val event = SensorEventBuilder.newBuilder().setSensor(pressure)
                    .setTimestamp(time).setValues(floatArrayOf(hpa)).build()
                sensors.sendSensorEventToListeners(event)
            }
        }
        val first = Robolectric.buildService(AlarmService::class.java).create()
        val now = System.currentTimeMillis()
        assertTrue(app.store.save(Alarm(), now - 86_400_000L))
        val alarm = app.store.items.single()
        val intent = Intent(app, AlarmService::class.java).putExtra("id", alarm.id).putExtra("due", alarm.due)
        first.get().onStartCommand(intent, 0, 1)
        assertFalse(app.store.items.single().enabled)
        sendPressure(1000f, 7)
        assertEquals(1000f, app.store.baseline, 0f)
        first.get().stopAfterSensorFailure()
        assertSame(first.get(), AlarmService.active)
        first.destroy()
        val second = Robolectric.buildService(AlarmService::class.java).create()
        second.get().onStartCommand(null, 0, 2)
        assertTrue(second.get().playing)
        second.get().startLift()
        time = maxOf(time, SystemClock.elapsedRealtimeNanos() + 300_000_000)
        sendPressure(999.84f, 35)
        assertSame(second.get(), AlarmService.active)
        sendPressure(999.76f, 35)
        assertNull(AlarmService.active)
        assertNull(app.store.ringing)
        assertEquals(0f, app.store.baseline, 0f)
        assertTrue(sensors.listeners.isEmpty())
        second.destroy()
    }

    @Test fun quietAttemptIgnoresMotorNoiseAndRetriesFromOriginalHeight() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        val acceleration = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        sensors.addSensor(pressure)
        sensors.addSensor(acceleration)
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        val main = shadowOf(Looper.getMainLooper())
        fun advance(ms: Long) = main.idleFor(ms, TimeUnit.MILLISECONDS)
        fun sample(hpa: Float, count: Int = 1) {
            repeat(count) {
                advance(100)
                sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(pressure)
                    .setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(hpa)).build())
            }
        }
        fun motion() = sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder()
            .setSensor(acceleration).setTimestamp(SystemClock.elapsedRealtimeNanos())
            .setValues(floatArrayOf(0f, 0f, 12f)).build())
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            app.store.ringing = Alarm(vibration = 100)
            service.onStartCommand(null, 0, 1)
            sample(1000f, 5)
            assertFalse(motor.isVibrating)
            sample(1000f)
            assertTrue(motor.isVibrating)
            motion()
            sample(999.65f, 35)
            assertFalse(service.reading.ready)
            service.startLift()
            assertFalse(motor.isVibrating)
            assertEquals(10, service.quietSeconds)
            advance(150)
            motion()
            sample(999.65f)
            assertFalse(service.reading.ready)
            sample(999.75f, 30)
            assertTrue(service.reading.needsMotion)
            assertEquals(0, service.reading.holdMs)
            service.startLift() // A second tap can't extend the deadline.
            advance(6750)
            assertTrue(motor.isVibrating)
            assertEquals(0, service.quietSeconds)
            assertEquals(1000f, app.store.baseline, 0f)
            service.startLift()
            advance(350)
            motion()
            sample(999.75f, 25)
            assertNull(AlarmService.active)
            advance(10_000)
            assertFalse(motor.isVibrating)
        } finally {
            controller.destroy()
        }
    }

    @Test fun slowSensorCannotDelayRingingAndFailureStillAllowsStop() {
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        sensors.addSensor(pressure)
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        app.store.ringing = Alarm()
        service.onStartCommand(null, 0, 1)
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(pressure)
            .setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(1000f)).build())
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(1, TimeUnit.SECONDS)
        assertTrue(service.playing)
        assertEquals(1000f, app.store.baseline, 0f)
        main.idleFor(9, TimeUnit.SECONDS)
        assertTrue(service.reading.unavailable)
        service.startLift()
        assertTrue(service.playing)
        service.stopAfterSensorFailure()
        assertNull(AlarmService.active)
        controller.destroy()
    }
}
