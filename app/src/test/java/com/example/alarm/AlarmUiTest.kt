package com.example.alarm

import android.app.AlarmManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.os.Looper
import android.os.SystemClock
import android.os.Vibrator
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowAudioEffect
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class AlarmUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    // Robolectric's ShadowAudioEffect records the session on the API 23 native_setup signature.
    @Test @Config(sdk = [23])
    fun previewBoostsOnlyTheAlarmSessionAndStopsBothOutputs() {
        val vibrator = shadowOf(ui.activity.getSystemService(Vibrator::class.java))
        vibrator.setHasVibrator(true)
        val volumeKeys = ui.activity.volumeControlStream
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ ->
            player = media
            media.audioSessionId = 42
        }
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        ui.onNodeWithText("Add alarm").performClick()
        for (label in listOf("Volume", "Vibration")) {
            ui.onNodeWithContentDescription(label).performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(100f) }
        }
        ui.onNodeWithContentDescription("Preview sound and vibration").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Stop preview").assertIsDisplayed()
        ui.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            player?.isPlaying == true
        }
        val effect = ShadowAudioEffect.getAudioEffects().single() as LoudnessEnhancer
        assertEquals(42, shadowOf(effect).audioSession)
        assertTrue(effect.enabled)
        assertEquals(1200f, effect.targetGain, 0f)
        assertEquals(AudioManager.STREAM_ALARM, ui.activity.volumeControlStream)
        assertTrue(vibrator.isVibrating)
        ui.onNodeWithContentDescription("Stop preview").performClick()
        ui.waitForIdle()
        assertFalse(vibrator.isVibrating)
        assertTrue(ShadowAudioEffect.getAudioEffects().isEmpty())
        assertEquals(volumeKeys, ui.activity.volumeControlStream)
    }

    @Test fun ringingProgressTracksHoldTimeThroughPressureNoiseAndStopsAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val app = ui.activity.application
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        val acceleration = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        sensors.addSensor(pressure)
        sensors.addSensor(acceleration)
        val service = Robolectric.buildService(AlarmService::class.java).create()
        try {
            ui.runOnIdle {
                app.alarms.save(Alarm(liftEnabled = true), System.currentTimeMillis() - 2 * 86_400_000L)
                val alarm = app.alarms.items.single()
                val intent = Intent(app, AlarmService::class.java)
                    .putExtra("id", alarm.id).putExtra("due", alarm.due)
                service.get().onStartCommand(intent, 0, 1)
            }
            var time = SystemClock.elapsedRealtimeNanos()
            fun send(sensor: Sensor, count: Int, vararg values: Float) = ui.runOnIdle {
                repeat(count) {
                    time += 100_000_000
                    sensors.sendSensorEventToListeners(
                        SensorEventBuilder.newBuilder().setSensor(sensor)
                            .setTimestamp(time).setValues(values).build()
                    )
                }
            }
            fun progress() = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

            send(pressure, 8, 1000f)
            ui.onNodeWithText("Start lift").assertDoesNotExist()
            ui.onNodeWithText("Sound").assertDoesNotExist()
            ui.onNodeWithText("Vibration").assertDoesNotExist()
            ui.onNodeWithText("Stop alarm").assertDoesNotExist()
            send(acceleration, 1, 0f, 0f, 11f)
            send(pressure, 35, 999.70f)
            assertEquals(0f, progress(), 0f)
            send(pressure, 12, 1000f)
            send(acceleration, 4, 0f, 0f, 11f)
            send(pressure, 10, 999.82f)
            assertEquals(0f, progress(), 0f)
            send(pressure, 8, 999.79f)
            val started = progress()
            assertTrue(started > 0f)
            send(pressure, 8, 999.82f)
            ui.onNodeWithText("Keep it raised…").assertIsDisplayed()
            assertTrue(progress() > started)
            send(pressure, 8, 999.79f)
            send(pressure, 8, 999.82f)
            ui.onNodeWithText("All alarms are off").assertIsDisplayed()
            assertNull(AlarmService.active)
            assertTrue(sensors.listeners.isEmpty())
        } finally {
            service.destroy()
        }
    }

    @Test fun liftTestPlaysDraftSettingsAndCanMuteEachOutputWithoutResettingHeight() {
        val sensors = shadowOf(ui.activity.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        sensors.addSensor(pressure)
        val motor = shadowOf(ui.activity.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ -> player = media }
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        val alarm = Alarm(liftEnabled = true, enabled = false, label = "Trial", sound = "content://test/song", soundName = "Song")
        ui.runOnIdle { ui.activity.alarms.save(alarm) }
        ui.onNodeWithText("Trial").performClick()
        for ((label, level) in listOf("Volume" to 60f, "Vibration" to 100f)) {
            ui.onNodeWithContentDescription(label).performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(level) }
        }
        var time = SystemClock.elapsedRealtimeNanos()
        fun feed(hpa: Float, count: Int) = ui.runOnIdle {
            time = maxOf(time, SystemClock.elapsedRealtimeNanos())
            repeat(count) {
                time += 100_000_000
                sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(pressure)
                    .setTimestamp(time).setValues(floatArrayOf(hpa)).build())
            }
        }
        fun waitForPlayback() = ui.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            player?.isPlaying == true
        }
        ui.onNodeWithText("Test lift").performScrollTo().performClick()
        assertFalse(motor.isVibrating)
        feed(1000f, 8)
        waitForPlayback()
        val first = checkNotNull(player)
        assertEquals(alarm.sound, shadowOf(first).sourceUri.toString())
        assertEquals(.60f, shadowOf(first).leftVolume, .001f)
        assertTrue(motor.isVibrating)
        assertArrayEquals(longArrayOf(0, 980, 80, 980, 200), motor.pattern)
        feed(999.84f, 12)
        ui.onNodeWithText("Vibration").performClick()
        ui.waitForIdle()
        assertFalse(motor.isVibrating)
        assertTrue(first.isPlaying)
        ui.onNodeWithText("Sound").performClick()
        ui.waitForIdle()
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(first).state)
        ui.onNodeWithText("Vibration").performClick()
        ui.waitForIdle()
        assertTrue(motor.isVibrating)
        ui.onNodeWithText("Sound").performClick()
        waitForPlayback()
        feed(999.75f, 32)
        ui.onNodeWithText("Target reached").assertIsDisplayed()
        assertFalse(motor.isVibrating)
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(player!!).state)
        assertTrue(sensors.listeners.isEmpty())
        ui.onNodeWithText("Try again").performClick()
        feed(1001f, 8)
        waitForPlayback()
        ui.onNodeWithText("Done").performClick()
        ui.waitForIdle()
        assertFalse(motor.isVibrating)
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(player!!).state)
        player = null
        ui.onNodeWithText("Silent test").performScrollTo().performClick()
        feed(1000f, 8)
        ui.waitForIdle()
        assertNull(player)
        assertFalse(motor.isVibrating)
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Save").performClick()
        val saved = ui.activity.alarms.items.single()
        assertEquals(60, saved.volume)
        assertEquals(100, saved.vibration)
        assertNull(ui.activity.alarms.ringing)
        assertEquals(0f, ui.activity.alarms.baseline, 0f)
    }

    @Test fun testLiftUsesQuietMeasurementsAndHonorsManualMute() {
        val sensors = shadowOf(ui.activity.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        val acceleration = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        sensors.addSensor(pressure)
        sensors.addSensor(acceleration)
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ -> player = media }
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Lift").performScrollTo().performClick()
        ui.onNodeWithText("Test lift").performScrollTo().performClick()
        var time = SystemClock.elapsedRealtimeNanos()
        fun send(sensor: Sensor, count: Int, vararg values: Float) = ui.runOnIdle {
            time = maxOf(time, SystemClock.elapsedRealtimeNanos())
            repeat(count) {
                time += 100_000_000
                sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(sensor)
                    .setTimestamp(time).setValues(values).build())
            }
        }
        send(pressure, 8, 1000f)
        ui.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            player?.isPlaying == true
        }
        send(pressure, 20, 999.60f)
        ui.onNodeWithText("Highest reading", substring = true).assertDoesNotExist()
        send(acceleration, 4, 0f, 0f, 11f)
        send(pressure, 1, 999.60f)
        ui.onNodeWithText("Checking height", substring = true).assertIsDisplayed()
        assertEquals(0f, shadowOf(player!!).leftVolume, 0f)
        send(pressure, 10, 999.90f)
        ui.onNodeWithText("Highest reading", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Sound").performClick()
        send(pressure, 35, 999.75f)
        ui.onNodeWithText("Target reached").assertIsDisplayed()
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(player!!).state)
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun scheduledAlarmTakesOverFromLiftTestWithoutLosingSoundOrVibration() {
        val sensors = shadowOf(ui.activity.getSystemService(SensorManager::class.java))
        val pressure = ShadowSensor.newInstance(Sensor.TYPE_PRESSURE)
        sensors.addSensor(pressure)
        val motor = shadowOf(ui.activity.getSystemService(Vibrator::class.java))
        motor.setHasVibrator(true)
        var player: MediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { media, _ -> player = media }
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Lift").performScrollTo().performClick()
        ui.onNodeWithText("Test lift").performScrollTo().performClick()
        var time = SystemClock.elapsedRealtimeNanos()
        fun send(hpa: Float, count: Int) = ui.runOnIdle {
            time = maxOf(time, SystemClock.elapsedRealtimeNanos())
            repeat(count) {
                time += 100_000_000
                sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(pressure)
                    .setTimestamp(time).setValues(floatArrayOf(hpa)).build())
            }
        }
        send(1000f, 8)
        ui.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            player?.isPlaying == true
        }
        val trial = checkNotNull(player)
        val service = Robolectric.buildService(AlarmService::class.java).create()
        try {
            ui.runOnIdle {
                ui.activity.alarms.ringing = Alarm(liftEnabled = true, label = "Wake up", vibration = 100)
                ui.activity.alarms.baseline = 1000f
                service.get().onStartCommand(null, 0, 1)
            }
            ui.onNodeWithText("Wake up").assertIsDisplayed()
            ui.onNodeWithText("Done").assertDoesNotExist()
            ui.onNodeWithText("Sound").assertDoesNotExist()
            ui.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idle()
                trial !== player && player?.isPlaying == true
            }
            assertEquals(ShadowMediaPlayer.State.END, shadowOf(trial).state)
            send(999.75f, 15)
            assertTrue(service.get().reading.holding)
            assertTrue(motor.isVibrating)
            assertTrue(player!!.isPlaying)
            send(999.75f, 15)
            assertFalse(motor.isVibrating)
            assertEquals(ShadowMediaPlayer.State.END, shadowOf(player!!).state)
            assertNull(AlarmService.active)
            assertTrue(sensors.listeners.isEmpty())
        } finally {
            service.destroy()
        }
    }

    @Test fun canPracticeAndSchedulePuzzlesWithoutABarometer() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Test lift").assertDoesNotExist()
        ui.onNodeWithText("Try puzzles").performScrollTo().performClick()
        ui.onNodeWithText("Puzzle practice").assertIsDisplayed()
        ui.onNodeWithText("0 / 60 s").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Next alarm in").assertIsDisplayed()
        val saved = ui.activity.alarms.items.single()
        assertTrue(saved.enabled)
        assertFalse(saved.liftEnabled)
        assertEquals(0L, ui.activity.alarms.playMs)
    }

    @Test fun wakeCheckDefaultsOffAndPersistsItsDelayWithoutSchedulingDuringPractice() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Wake-up check").performScrollTo().assertIsOff().performClick()
        ui.onNodeWithText("5 min").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Check after").performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("12 min").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Try puzzles").performScrollTo().performClick()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Save").performClick()
        val alarm = AlarmStore(ui.activity).items.single()
        assertTrue(alarm.checkEnabled)
        assertEquals(12, alarm.checkMinutes)
        assertNull(ui.activity.alarms.wakeCheck)
    }

    @Test @Config(sdk = [23, 35])
    fun wakeCheckSurvivesRecreationAndConfirmsFromLockScreen() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val store = ui.activity.alarms
        val alarm = Alarm(checkEnabled = true, label = "Morning")
        val service = Robolectric.buildService(AlarmService::class.java).create()
        try {
            val check = ui.runOnIdle { store.beginCheck(alarm, System.currentTimeMillis() - 300_000) }
            ui.onNodeWithText("Wake-up check at").assertIsDisplayed()
            ui.onNodeWithText("I’m awake").assertDoesNotExist()
            ui.runOnIdle { service.get().onStartCommand(check.intent(ui.activity), 0, 1) }
            ui.onNodeWithText("Are you awake?").assertIsDisplayed()
            ui.activityRule.scenario.recreate()
            assertEquals(check.deadline, service.get().prompt!!.deadline)
            assertTrue(ui.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
            ui.onNodeWithText("I’m awake").performScrollTo().performClick()
            ui.onNodeWithText("Are you awake?").assertDoesNotExist()
            ui.onNodeWithText("Wake-up check at").assertDoesNotExist()
            assertNull(store.wakeCheck)
            assertNull(AlarmService.active)
        } finally {
            service.destroy()
        }
    }

    @Test fun timesAreValidatedPracticedAndSavedWithTheAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Edit times").performScrollTo().performClick()
        fun set(label: String, seconds: Int) {
            ui.onNodeWithText(label).performScrollTo().performTextReplacement(seconds.toString())
        }
        set("Nonstop", 35)
        set("Total play", 30)
        ui.onNodeWithText("Apply").assertIsNotEnabled()
        set("Total play", 70)
        set("Time per game", 12)
        set("Max gap between moves", 0)
        ui.onNodeWithText("Apply").assertIsNotEnabled()
        set("Max gap between moves", 3)
        ui.onNodeWithText("Apply").performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Try puzzles").performScrollTo().performClick()
        ui.onNodeWithText("0 / 35 s").assertIsDisplayed()
        ui.onNodeWithText("0 / 70 s").assertIsDisplayed()
        ui.onNodeWithText("Next in 12 s").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Save").performClick()
        assertEquals(PuzzleTiming(35, 70, 12, 3), AlarmStore(ui.activity).items.single().timing)
    }

    private fun swipeArrow() {
        val arrow = ui.onNodeWithContentDescription("Swipe ", substring = true)
        val label = arrow.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()
        arrow.performTouchInput {
            when (label) {
                "Swipe up" -> swipeUp()
                "Swipe down" -> swipeDown()
                "Swipe left" -> swipeLeft()
                "Swipe right" -> swipeRight()
                else -> error(label)
            }
        }
        ui.onNodeWithContentDescription(label).assertDoesNotExist()
    }

    @Test fun practiceAllowsPoppingBubblesAndSwipingArrows() {
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Try puzzles").performScrollTo().performClick()
        var bubbles = false
        var arrows = false
        repeat(Puzzle.entries.size) {
            if (ui.onAllNodesWithText("Bubble Pop").fetchSemanticsNodes().isNotEmpty()) {
                val targets = ui.onAllNodesWithContentDescription("Pop bubble", substring = true)
                targets.assertCountEquals(4)
                val popped = targets[0].fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()
                targets[0].performTouchInput { click() }
                ui.onNodeWithContentDescription(popped).assertDoesNotExist()
                targets.assertCountEquals(4)
                bubbles = true
            }
            if (ui.onAllNodesWithText("Arrow Chase").fetchSemanticsNodes().isNotEmpty()) {
                swipeArrow()
                arrows = true
            }
            ui.onNodeWithText("Next game").performScrollTo().performClick()
        }
        assertTrue(arrows && bubbles)
        ui.onNodeWithText("0 / 120 s").assertIsDisplayed()
    }

    @Test fun switchingFromLiftStartsPuzzlesAndRecreationPreservesEarnedTime() {
        val sensors = shadowOf(ui.activity.getSystemService(SensorManager::class.java))
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_PRESSURE))
        val service = Robolectric.buildService(AlarmService::class.java).create()
        try {
            ui.runOnIdle {
                ui.activity.alarms.ringing = Alarm(liftEnabled = true)
                service.get().onStartCommand(null, 0, 1)
            }
            ui.onNodeWithText("Play puzzles").performClick()
            ui.onNodeWithText("0 / 120 s").assertIsDisplayed()
            ui.onNodeWithText("Done").assertDoesNotExist()
            assertTrue(sensors.listeners.isEmpty())
            val session = checkNotNull(service.get().puzzles)
            val tiles = ui.onAllNodes(hasClickAction())
            repeat(3) { index ->
                if (session.board.puzzle == Puzzle.Swipe) swipeArrow()
                else tiles[index].performClick()
                ui.runOnIdle { shadowOf(Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.SECONDS) }
            }
            ui.runOnIdle {
                assertTrue(session.progress.streakMs >= 2_000)
                assertSame(service.get(), AlarmService.active)
            }
            val earned = session.progress.totalMs
            ui.activityRule.scenario.recreate()
            ui.onNodeWithText("0 / 60 s").assertIsDisplayed()
            assertSame(session, service.get().puzzles)
            assertEquals(earned, session.progress.totalMs)
            assertEquals(0L, session.progress.streakMs)
        } finally {
            service.destroy()
        }
    }

    @Test fun deniedExactAccessPreservesDraft() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        shadowOf(ui.activity.getSystemService(SensorManager::class.java))
            .addSensor(ShadowSensor.newInstance(Sensor.TYPE_PRESSURE))
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Label").performTextInput("Keep me")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Keep me").assertIsDisplayed()
        assertTrue(ui.activity.alarms.items.isEmpty())
    }

    @Test @Config(sdk = [23, 35])
    fun dismissTodayKeepsRepeatOnAndCanBeUndoneAfterRecreation() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val originalZone = TimeZone.getDefault()
        try {
            // Keep the local clock in the morning even when the suite runs near midnight.
            val utcHour = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneOffset.UTC).hour
            TimeZone.setDefault(TimeZone.getTimeZone(if (utcHour < 12) "UTC" else "GMT+12"))
            ui.activityRule.scenario.recreate()
            val store = ui.activity.alarms
            ui.runOnIdle { store.save(Alarm(hour = 13, days = 127)) }
            val original = store.items.single()
            ui.runOnIdle { store.save(Alarm(hour = 0, days = 127)) }
            val tomorrow = store.items.first()
            ui.onNodeWithText("Dismiss today").assertExists()
            ui.onNodeWithText("Dismiss tomorrow").performScrollTo().performClick()
            ui.activityRule.scenario.recreate()
            ui.onNodeWithText("Off tomorrow").performScrollTo().assertIsDisplayed()
            assertEquals(original, store.items.last())
            ui.onNodeWithContentDescription("Undo dismissal of tomorrow’s alarm", substring = true)
                .performScrollTo().performClick()
            assertEquals(tomorrow, store.items.first())
            ui.runOnIdle { store.delete(tomorrow) }
            ui.onNodeWithText("Dismiss today").performScrollTo().performClick()
            ui.activityRule.scenario.recreate()
            ui.onNodeWithText("Dismissed today").performScrollTo().assertIsDisplayed()
            ui.onNodeWithContentDescription("Alarm at", substring = true).assertIsOn()
            ui.onNodeWithText("Tomorrow at", substring = true).assertExists()
            assertTrue(store.items.single().due > original.due)
            ui.onNodeWithText("Undo").performScrollTo().performClick()
            ui.onNodeWithText("Dismiss today").assertExists()
            ui.onNodeWithText("Today at", substring = true).assertExists()
            assertEquals(original, store.items.single())
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    @Test fun createRecreateToggleDelete() {
        val manager = ui.activity.getSystemService(AlarmManager::class.java)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(ui.activity.getSystemService(SensorManager::class.java))
            .addSensor(ShadowSensor.newInstance(Sensor.TYPE_PRESSURE))
        ui.onNodeWithText("No alarms yet").assertIsDisplayed()
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Label").performTextInput("Morning")
        ui.onNodeWithContentDescription("Monday").performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Morning").assertIsDisplayed()
        ui.onNodeWithContentDescription("Monday").assertIsOn()
        ui.onNodeWithText("Lift").performScrollTo().performClick()
        ui.onNodeWithText("Test lift").performScrollTo().performClick()
        ui.onNodeWithText("Lift test").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Next alarm in").assertIsDisplayed()
        ui.onNodeWithText("Morning").assertIsDisplayed()
        assertNotNull(manager.nextAlarmClock)
        ui.onNodeWithContentDescription("Alarm at", substring = true).performClick()
        ui.onNodeWithText("All alarms are off").assertIsDisplayed()
        assertNull(manager.nextAlarmClock)
        ui.onNodeWithText("Morning").performClick()
        ui.onNodeWithText("Delete alarm").performScrollTo().performClick()
        ui.onNode(hasText("Delete alarm") and hasAnyAncestor(isDialog())).performClick()
        ui.onNodeWithText("No alarms yet").assertIsDisplayed()
        assertTrue(ui.activity.alarms.items.isEmpty())
    }
}
