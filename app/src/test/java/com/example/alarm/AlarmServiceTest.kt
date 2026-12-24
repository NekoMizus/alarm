package com.example.alarm

import android.app.AlarmManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.MediaPlayer
import android.os.Looper
import android.os.SystemClock
import android.os.Vibrator
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowToneGenerator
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

    private fun monday(hour: Int) = LocalDate.of(2026, 1, 12).atTime(hour, 0)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun dismissingOneBackupSurvivesRestoreWithoutAffectingOtherAlarms() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val manager = app.getSystemService(AlarmManager::class.java)
        val now = monday(6)
        val store = app.store
        assertTrue(store.save(Alarm(hour = 7, days = 31), now))
        assertTrue(store.save(Alarm(hour = 8, days = 127), now))
        val (first, second) = store.items
        assertTrue(store.applyDismissalAction(first, checkNotNull(first.dismissalAction(now)), now))
        assertEquals(second, store.items.last())
        assertEquals(second.due, manager.nextAlarmClock.triggerTime)

        manager.cancelAll()
        val restored = AlarmStore(app)
        restored.restore(now = now)
        restored.restore(clockChanged = true, now = now)
        val skipped = restored.items.first()
        assertTrue(skipped.enabled)
        assertEquals(first.days, skipped.days)
        assertEquals(first.nextAfter(first.due), skipped.due)
        assertNull(restored.consume(first.id, first.due, first.due))
        assertEquals(second, restored.consume(second.id, second.due, second.due))
        assertEquals(skipped.due, manager.nextAlarmClock.triggerTime)
        assertEquals(skipped, restored.consume(first.id, skipped.due, skipped.due))
    }

    @Test fun dismissingOneTimeAlarmCancelsItAndUndoRestoresOnlyBeforeItWasDue() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val manager = app.getSystemService(AlarmManager::class.java)
        val now = monday(6)
        val store = app.store
        assertTrue(store.save(Alarm(hour = 7), now))
        val original = store.items.single()
        val dismiss = checkNotNull(original.dismissalAction(now))
        assertTrue(store.applyDismissalAction(original, dismiss, now))
        val dismissed = store.items.single()
        assertFalse(dismissed.enabled)
        assertNull(manager.nextAlarmClock)
        val undo = checkNotNull(dismissed.dismissalAction(now))
        assertTrue(store.applyDismissalAction(dismissed, undo, now))
        assertEquals(original, store.items.single())
        assertEquals(original.due, manager.nextAlarmClock.triggerTime)
        assertTrue(store.applyDismissalAction(original, dismiss, now))
        store.applyDismissalAction(dismissed, undo, original.due)
        assertEquals(dismissed, store.items.single())
        assertNull(manager.nextAlarmClock)
    }

    @Test fun dismissTomorrowSkipsJustThatDateAndCanBeUndoneAcrossMidnight() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val manager = app.getSystemService(AlarmManager::class.java)
        val evening = monday(22)
        val tomorrow = LocalDate.of(2026, 1, 13)
        val midnight = tomorrow.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        for (days in listOf(31, 0)) {
            val store = AlarmStore(app)
            assertTrue(store.save(Alarm(hour = 7, days = days), evening))
            val original = store.items.single()
            val dismiss = checkNotNull(original.dismissalAction(evening))
            assertTrue(store.applyDismissalAction(original, dismiss, evening))
            val restored = AlarmStore(app)
            restored.restore(clockChanged = true, now = midnight)
            val skipped = restored.items.single()
            assertEquals(tomorrow, skipped.dismissedOn)
            assertEquals(days != 0, skipped.enabled)
            if (days == 0) assertNull(manager.nextAlarmClock)
            else assertEquals(original.nextAfter(original.due), manager.nextAlarmClock.triggerTime)
            val undo = checkNotNull(skipped.dismissalAction(evening))
            assertEquals(undo, skipped.dismissalAction(midnight))
            assertTrue(restored.applyDismissalAction(skipped, undo, original.due - 1))
            assertEquals(original, restored.items.single())
            assertEquals(original.due, manager.nextAlarmClock.triggerTime)
            restored.delete(original)
        }
    }

    @Test fun lateOrStaleTapsCannotSkipTheNextRing() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val now = monday(6)
        val store = app.store
        assertTrue(store.save(Alarm(hour = 7, days = 127), now))
        val alarm = store.items.single()
        val dismiss = checkNotNull(alarm.dismissalAction(now))
        store.applyDismissalAction(alarm, dismiss, alarm.due)
        assertEquals(alarm, store.consume(alarm.id, alarm.due, alarm.due))
        val tomorrow = store.items.single()
        assertEquals(DismissalAction(tomorrow.due.localDate(), undo = false), tomorrow.dismissalAction(alarm.due))
        store.applyDismissalAction(alarm, dismiss, now)
        store.applyDismissalAction(tomorrow, dismiss, alarm.due)
        assertEquals(tomorrow, store.items.single())
    }

    @Test fun failedDismissalKeepsTheScheduleAndOnlyScheduleEditsClearIt() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val now = monday(6)
        val store = app.store
        assertTrue(store.save(Alarm(hour = 7, days = 127), now))
        val alarm = store.items.single()
        val dismiss = checkNotNull(alarm.dismissalAction(now))
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(store.applyDismissalAction(alarm, dismiss, now))
        assertEquals(alarm, AlarmStore(app).items.single())
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(store.applyDismissalAction(alarm, dismiss, now))
        val dismissed = store.items.single()
        assertTrue(store.save(dismissed.copy(label = "Backup"), now))
        assertEquals(dismissed.due, store.items.single().due)
        assertTrue(store.save(store.items.single().copy(hour = 8), now))
        assertEquals(monday(8), store.items.single().due)
        assertNull(store.items.single().dismissedOn)
    }

    @Test fun liftKeepsReferenceOnRestart() {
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
        assertTrue(app.store.save(Alarm(liftEnabled = true), now - 86_400_000L))
        val alarm = app.store.items.single()
        val intent = Intent(app, AlarmService::class.java).putExtra("id", alarm.id).putExtra("due", alarm.due)
        first.get().onStartCommand(intent, 0, 1)
        assertFalse(app.store.items.single().enabled)
        sendPressure(1000f, 7)
        assertEquals(1000f, app.store.baseline, 0f)
        assertNull(first.get().puzzles)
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

    private fun awaitPlayback(player: () -> MediaPlayer?): ShadowMediaPlayer {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (player()?.isPlaying != true) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline)
            Thread.yield()
        }
        return shadowOf(checkNotNull(player()))
    }

    @Test fun checkUsesBriefQuietAudioThenRestoresTheFullAlarmVolume() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ -> player = media }
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(90_000, 0) }
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        try {
            val alarm = Alarm(volume = 65, checkEnabled = true)
            val check = app.store.beginCheck(alarm, System.currentTimeMillis() - 300_000L)
            controller.get().onStartCommand(check.intent(app), 0, 1)
            val cue = awaitPlayback { player }
            assertEquals(.20f, cue.leftVolume, .001f)
            assertFalse(player!!.isLooping)
            shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
            assertEquals(ShadowMediaPlayer.State.END, cue.state)
            shadowOf(Looper.getMainLooper()).idleFor(58, TimeUnit.SECONDS)
            val full = awaitPlayback { player }
            assertEquals(.65f, full.leftVolume, .001f)
            assertTrue(player!!.isLooping)
        } finally {
            controller.destroy()
        }
    }

    @Test fun pickupMutesOnlyAudioAndRetriesRequireFreshQuietPressure() {
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        val acceleration = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        sensors.addSensor(pressure)
        sensors.addSensor(acceleration)
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ -> player = media }
        // Keep the simulated track longer than the trace to avoid Robolectric loop events.
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(60_000, 0) }
        val main = shadowOf(Looper.getMainLooper())
        fun advance(ms: Long) = main.idleFor(ms, TimeUnit.MILLISECONDS)
        fun send(sensor: Sensor, vararg values: Float) {
            sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(sensor)
                .setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(values).build())
        }
        fun pickup() {
            repeat(24) {
                advance(10)
                send(acceleration, 0f, 0f, 11.5f)
            }
            send(pressure, 999.6f)
        }
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            app.store.ringing = Alarm(volume = 60, liftEnabled = true)
            app.store.baseline = 1000f
            service.onStartCommand(null, 0, 1)
            val media = awaitPlayback { player }
            repeat(30) { advance(100); send(pressure, 999.6f) }
            assertEquals(.6f, media.leftVolume, .001f)
            pickup()
            assertEquals(0f, media.leftVolume, 0f)
            assertTrue(motor.isVibrating)
            repeat(5) { advance(40); send(pressure, 999.6f) }
            assertFalse(service.reading.holding)
            repeat(6) { advance(100); send(pressure, 1000f) }
            assertEquals(0, service.reading.heightCm)
            // Even if the pressure stream stalls, the alarm has to come back.
            advance(2500)
            assertEquals(.6f, media.leftVolume, .001f)
            repeat(22) { advance(100); send(pressure, 999.6f) }
            assertFalse(service.reading.holding)
            assertEquals(.6f, media.leftVolume, .001f)
            // Retry after three audible seconds even if the phone is now held still.
            advance(600)
            send(pressure, 999.6f)
            assertEquals(0f, media.leftVolume, 0f)
            repeat(20) { advance(100); send(pressure, 1000f) }
            assertFalse(service.reading.holding)
            repeat(12) { advance(100); send(pressure, 999.75f) }
            assertTrue(service.reading.holding)
            assertEquals(0f, media.leftVolume, 0f)
            advance(2400)
            assertEquals(.6f, media.leftVolume, .001f)
            assertFalse(service.reading.holding)
            repeat(30) { advance(100); send(pressure, 999.6f) }
            // The original pickup has expired. Only a new one can silence the alarm.
            assertEquals(.6f, media.leftVolume, .001f)
            pickup()
            assertEquals(0f, media.leftVolume, 0f)
            service.playPuzzles()
            assertEquals(.6f, media.leftVolume, .001f)
            advance(6000)
            assertTrue(sensors.listeners.isEmpty())
            assertNotNull(service.puzzles)
            assertTrue(motor.isVibrating)
        } finally {
            controller.destroy()
        }
    }

    @Test @Config(sdk = [23])
    fun latePlaybackAndFallbackBeepStayMutedUntilCheckEnds() {
        val main = shadowOf(Looper.getMainLooper())
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ -> player = media }
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        val audio = AlarmAudio(app)
        try {
            audio.play(Alarm(volume = 60))
            audio.muted = true
            val media = awaitPlayback { player }
            assertEquals(0f, media.leftVolume, 0f)
            media.invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
            main.idleFor(2, TimeUnit.SECONDS)
            assertTrue(ShadowToneGenerator.getPlayedTones().isEmpty())
            audio.muted = false
            main.idle()
            assertEquals(1, ShadowToneGenerator.getPlayedTones().size)
            audio.muted = true
            main.idleFor(2, TimeUnit.SECONDS)
            assertEquals(1, ShadowToneGenerator.getPlayedTones().size)
        } finally {
            audio.stop()
        }
    }

    @Test fun motorRunsThroughNoiseAndHoldUntilHandsFreeDismissal() {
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
        fun motion(vibrating: Boolean) {
            repeat(40) {
                advance(10)
                val z = if (!vibrating) 12f else if (it % 2 == 0) 12.8f else 6.8f
                sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder()
                    .setSensor(acceleration).setTimestamp(SystemClock.elapsedRealtimeNanos())
                    .setValues(floatArrayOf(0f, 0f, z)).build())
            }
        }
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        try {
            app.store.ringing = Alarm(vibration = 100, liftEnabled = true)
            service.onStartCommand(null, 0, 1)
            sample(1000f, 5)
            assertFalse(motor.isVibrating)
            sample(1000f)
            assertTrue(motor.isVibrating)
            motion(vibrating = true)
            sample(999.65f, 35)
            assertTrue(service.reading.needsMotion)
            assertEquals(0, service.reading.holdMs)
            sample(1000f, 70)
            assertTrue(motor.isVibrating)
            assertEquals(1000f, app.store.baseline, 0f)
            motion(vibrating = false)
            sample(999.90f, 16)
            assertTrue(service.reading.checking)
            sample(999.75f, 18)
            assertTrue(service.reading.holdMs in 1 until LiftDetector.HOLD_MS)
            assertTrue(service.reading.checking)
            assertNull(service.puzzles)
            assertTrue(motor.isVibrating)
            sample(999.75f, 12)
            assertNull(AlarmService.active)
            advance(10_000)
            assertFalse(motor.isVibrating)
        } finally {
            controller.destroy()
        }
    }

    @Test fun slowSensorCannotDelayRingingAndFailureSwitchesToPuzzles() {
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        sensors.addSensor(pressure)
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        app.store.ringing = Alarm(liftEnabled = true)
        service.onStartCommand(null, 0, 1)
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(pressure)
            .setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(1000f)).build())
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(1, TimeUnit.SECONDS)
        assertTrue(motor.isVibrating)
        assertEquals(1000f, app.store.baseline, 0f)
        main.idleFor(9, TimeUnit.SECONDS)
        assertTrue(service.reading.unavailable)
        assertTrue(motor.isVibrating)
        assertNotNull(service.puzzles)
        assertSame(service, AlarmService.active)
        assertTrue(sensors.listeners.isEmpty())
        assertFalse(app.store.ringing!!.liftEnabled)
        controller.destroy()
    }

    @Test fun liftSettingsFromBeforePuzzlesStillLoad() {
        val json = Alarm(liftCm = 190).encode().apply { remove("liftEnabled"); remove("timing") }
        assertEquals(Alarm(liftEnabled = true, liftCm = 190), Alarm.decode(json))
    }

    @Test fun puzzleAlarmRingsUntilTheFullMinuteEvenWithAPressureSensor() {
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_PRESSURE))
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        try {
            app.store.ringing = Alarm()
            controller.get().onStartCommand(null, 0, 1)
            val session = checkNotNull(controller.get().puzzles)
            assertTrue(sensors.listeners.isEmpty())
            session.resume(0)
            val last = playFor(session, 0, 59)
            assertTrue(motor.isVibrating)
            assertEquals(59_000L, app.store.playMs)
            session.tick(60_000)
            assertSame(controller.get(), AlarmService.active)
            session.play(session.board, (last + 1) % session.board.tiles.size, 60_000)
            assertNull(AlarmService.active)
            assertFalse(motor.isVibrating)
            assertNull(app.store.ringing)
            assertEquals(0L, app.store.playMs)
        } finally {
            controller.destroy()
        }
    }

    @Test fun customTimesSurviveSavingAndControlDismissal() {
        val defaults = Alarm().encode().apply { remove("timing") }
        assertEquals(PuzzleTiming(), Alarm.decode(defaults).timing)
        val timing = PuzzleTiming(nonstop = 7, total = 13, round = 6, gap = 2)
        app.store.ringing = Alarm(timing = timing)
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        try {
            controller.get().onStartCommand(null, 0, 1)
            val session = checkNotNull(controller.get().puzzles)
            assertEquals(timing, session.timing)
            session.resume(0)
            playFor(session, 0, 7)
            assertTrue(session.complete)
            assertEquals(7000L, session.progress.streakMs)
            assertNull(AlarmService.active)
        } finally {
            controller.destroy()
        }
    }

    @Test fun serviceRestartKeepsCumulativeTimeButBreaksTheStreak() {
        app.store.ringing = Alarm()
        repeat(3) { run ->
            val controller = Robolectric.buildService(AlarmService::class.java).create()
            try {
                controller.get().onStartCommand(null, 0, run + 1)
                val session = checkNotNull(controller.get().puzzles)
                val start = 50_000L * run
                session.resume(start)
                assertEquals(0L, session.progress.streakMs)
                assertEquals(40_000L * run, session.progress.totalMs)
                playFor(session, start, 40)
                if (run < 2) assertSame(controller.get(), AlarmService.active)
                else assertNull(AlarmService.active)
            } finally {
                controller.destroy()
            }
        }
        assertNull(app.store.ringing)
        assertEquals(0L, app.store.playMs)
    }

    private fun playFor(session: PuzzleSession, start: Long, seconds: Int): Int {
        var previous = -1
        for (second in 0..seconds) {
            val now = start + second * 1000L
            session.tick(now)
            val board = session.board
            val index = board.tiles.indices.first { it != previous && board.enabled(it) }
            session.play(board, index, now)
            previous = index
        }
        return previous
    }
}
