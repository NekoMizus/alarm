package com.example.alarm

import android.app.AlarmManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.os.Vibrator
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WakeCheckTest {
    private val app get() = RuntimeEnvironment.getApplication() as AlarmApp
    private val store get() = app.store
    private val manager get() = app.getSystemService(AlarmManager::class.java)
    private val alarm = Alarm(checkEnabled = true, timing = PuzzleTiming(nonstop = 5))
    private val now get() = System.currentTimeMillis()

    @Before fun allowAlarms() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun finish(service: AlarmService): WakeCheck {
        val session = checkNotNull(service.puzzles)
        session.resume(0)
        var previous = -1
        for (second in 0..5) {
            val board = session.board
            val index = board.tiles.indices.first { it != previous && board.enabled(it) }
            session.play(board, index, second * 1000L)
            previous = index
        }
        assertTrue(session.complete)
        return checkNotNull(store.wakeCheck)
    }

    private fun fire(service: AlarmService, draft: Alarm): Alarm {
        assertTrue(store.save(draft, now - 86_400_000L))
        val saved = store.items.last { it.label == draft.label }
        val intent = Intent(app, AlarmService::class.java).putExtra("id", saved.id).putExtra("due", saved.due)
        service.onStartCommand(intent, 0, 1)
        return saved
    }

    @Test fun oldAlarmsDefaultToOffAndDelayIsBounded() {
        val old = alarm.encode().apply { remove("checkEnabled"); remove("checkMinutes") }
        val saved = Alarm.decode(old)
        assertFalse(saved.checkEnabled)
        assertEquals(5, saved.checkMinutes)
        assertEquals(5, Alarm.decode(old.put("checkMinutes", 31)).checkMinutes)
        for (delay in listOf(1, 30)) {
            val enabled = alarm.copy(checkMinutes = delay)
            assertEquals(enabled, Alarm.decode(enabled.encode()))
        }
    }

    @Test fun repeatingScheduleAndPendingCheckSurviveEditsDeletionAndBoot() {
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        try {
            val fired = fire(controller.get(), alarm.copy(days = 127, checkMinutes = 2))
            val next = store.items.single()
            assertTrue(next.due > fired.due)
            val before = now
            val check = finish(controller.get())
            assertEquals(fired, check.alarm)
            assertTrue(check.due in before + 120_000L..now + 120_000L)
            assertNull(AlarmService.active)
            assertNull(store.ringing)
            assertEquals(0L, store.playMs)
            assertEquals(next, store.items.single())
            store.confirmCheck(check.id, check.due - 1)
            assertTrue(store.save(next.copy(checkEnabled = false)))
            store.delete(store.items.single())
            manager.cancelAll()
            RestoreReceiver().onReceive(app, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
            assertEquals(check, AlarmStore(app).wakeCheck)
            assertEquals(check.due, manager.nextAlarmClock.triggerTime)
            store.confirmCheck(check.id, check.due)
            assertNull(manager.nextAlarmClock)
            assertNull(AlarmStore(app).wakeCheck)
        } finally {
            controller.destroy()
        }
    }

    @Test @Config(sdk = [23, 35])
    fun promptRestoresDeadlineAndNotificationConfirmsOnlyTheLiveCheck() {
        val check = store.beginCheck(alarm.copy(vibration = 0), now - 310_000L)
        val first = Robolectric.buildService(AlarmService::class.java).create()
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        try {
            first.get().onStartCommand(check.intent(app), 0, 1)
            assertEquals(check, first.get().prompt)
            assertEquals(check.deadline, manager.nextAlarmClock.triggerTime)
            assertFalse(motor.isVibrating)
        } finally {
            first.destroy()
        }
        val second = Robolectric.buildService(AlarmService::class.java).create()
        try {
            second.get().onStartCommand(null, 0, 2)
            assertEquals(check.deadline, second.get().prompt!!.deadline)
            val notification = shadowOf(second.get()).lastForegroundNotification
            assertNotNull(notification.fullScreenIntent)
            val action = notification.actions.single().actionIntent
            assertEquals(check.intent(app, confirm = true).data, shadowOf(action).savedIntent.data)
            // Robolectric records explicit broadcasts without dispatching unfiltered manifest receivers.
            fun tap() {
                action.send()
                val sent = shadowOf(app).broadcastIntents.last()
                val receiver = app.packageManager.getReceiverInfo(checkNotNull(sent.component), 0)
                assertEquals(ConfirmReceiver::class.java.name, receiver.name)
                assertFalse(receiver.exported)
                ConfirmReceiver().onReceive(app, sent)
            }
            tap()
            assertNull(AlarmService.active)
            assertNull(store.wakeCheck)
            assertNull(manager.nextAlarmClock)
            val later = store.beginCheck(alarm, now - 300_000L)
            tap()
            second.get().onStartCommand(check.intent(app), 0, 3)
            assertEquals(later, store.wakeCheck)
            assertNull(AlarmService.active)
        } finally {
            second.destroy()
        }
    }

    @Test fun twoBriefCuesThenFullRetryAndAnotherCheck() {
        val check = store.beginCheck(alarm, now - 300_000L)
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        val main = shadowOf(Looper.getMainLooper())
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(check.intent(app), 0, 1)
            assertTrue(motor.isVibrating)
            main.idleFor(2, TimeUnit.SECONDS)
            assertFalse(motor.isVibrating)
            main.idleFor(28, TimeUnit.SECONDS)
            assertTrue(motor.isVibrating)
            main.idleFor(2, TimeUnit.SECONDS)
            assertFalse(motor.isVibrating)
            assertNull(service.puzzles)
            store.confirmCheck(check.id, check.deadline)
            assertEquals(check, service.prompt)
            main.idleFor(28, TimeUnit.SECONDS)
            assertNull(service.prompt)
            assertTrue(motor.isVibrating)
            assertEquals(alarm, service.alarm)
            assertEquals(0L, service.puzzles!!.progress.totalMs)
            assertNull(store.wakeCheck)
            val later = finish(service)
            assertNotEquals(check.id, later.id)
            assertFalse(motor.isVibrating)
            assertEquals(later.due, manager.nextAlarmClock.triggerTime)
        } finally {
            controller.destroy()
        }
    }

    @Test fun missedChecksRepeatWithoutReenablingOneTimeAlarmOrCarryingProgress() {
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            fire(service, alarm)
            repeat(3) {
                val pending = finish(service)
                assertFalse(store.items.single().enabled)
                assertNull(AlarmService.active)
                store.cancelCheck()
                val expired = store.beginCheck(pending.alarm, now - 360_000L)
                service.onStartCommand(expired.intent(app), 0, it + 2)
                assertNull(service.prompt)
                assertEquals(0L, service.puzzles!!.progress.totalMs)
                assertEquals(pending.alarm, service.alarm)
                store.confirmCheck(expired.id)
                assertSame(service, AlarmService.active)
            }
        } finally {
            controller.destroy()
        }
    }

    @Test fun backupDuringDelayDefersCheckUntilAfterTheNewChallenge() {
        val pending = store.beginCheck(alarm, now)
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            fire(service, alarm.copy(label = "Backup", checkEnabled = false))
            assertNull(store.wakeCheck)
            val session = checkNotNull(service.puzzles)
            service.onStartCommand(pending.intent(app), 0, 2)
            assertSame(session, service.puzzles)
            val next = finish(service)
            assertNotEquals(pending.id, next.id)
            assertEquals(pending.alarm.checkMinutes, next.alarm.checkMinutes)
            assertEquals("Backup", next.alarm.label)
        } finally {
            controller.destroy()
        }
    }

    @Test fun backupTakesOverAndOneCheckUsesShortestEnabledDelay() {
        val check = store.beginCheck(alarm.copy(checkMinutes = 3), now - 180_000L)
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(check.intent(app), 0, 1)
            fire(service, alarm.copy(label = "Backup", checkEnabled = false, checkMinutes = 1))
            assertNull(store.wakeCheck)
            assertNull(service.prompt)
            assertEquals(3, service.alarm.checkMinutes)
            val session = service.puzzles
            fire(service, alarm.copy(label = "Last", checkMinutes = 2))
            assertSame(session, service.puzzles)
            val next = finish(service)
            assertEquals(2, next.alarm.checkMinutes)
            assertTrue(next.alarm.checkEnabled)
            assertEquals("Last", next.alarm.label)
            service.onStartCommand(check.intent(app), 0, 4)
            assertNull(AlarmService.active)
            assertEquals(next, store.wakeCheck)
        } finally {
            controller.destroy()
        }
    }

    @Test fun liftRetryGetsFreshBaselineEvenAfterSwitchingToPuzzles() {
        shadowOf(app.getSystemService(SensorManager::class.java))
            .addSensor(ShadowSensor.newInstance(Sensor.TYPE_PRESSURE))
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            fire(service, alarm.copy(liftEnabled = true))
            store.baseline = 998f
            service.playPuzzles()
            val check = finish(service)
            assertTrue(check.alarm.liftEnabled)
            assertEquals(0f, store.baseline, 0f)
            store.cancelCheck()
            val expired = store.beginCheck(check.alarm, now - 360_000L)
            service.onStartCommand(expired.intent(app), 0, 2)
            assertNull(service.puzzles)
            assertEquals(0f, store.baseline, 0f)
            assertFalse(service.reading.complete)
        } finally {
            controller.destroy()
        }
    }

    @Test fun lostExactAccessImmediatelyPromptsInsteadOfDroppingTheCheck() {
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        try {
            fire(controller.get(), alarm)
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            val check = finish(controller.get())
            assertEquals(check, controller.get().prompt)
            store.confirmCheck(check.id)
            assertNull(AlarmService.active)
        } finally {
            controller.destroy()
        }
    }
}
