package com.example.alarm

import android.app.AlarmManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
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
        sendPressure(999.84f, 35)
        assertSame(second.get(), AlarmService.active)
        sendPressure(999.76f, 35)
        assertNull(AlarmService.active)
        assertNull(app.store.ringing)
        assertEquals(0f, app.store.baseline, 0f)
        assertTrue(sensors.listeners.isEmpty())
        second.destroy()
    }
}
