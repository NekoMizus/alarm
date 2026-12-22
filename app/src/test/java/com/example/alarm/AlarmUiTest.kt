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
                app.alarms.save(Alarm(), System.currentTimeMillis() - 2 * 86_400_000L)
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
            send(acceleration, 1, 0f, 0f, 11f)
            send(pressure, 35, 999.70f)
            ui.onNodeWithText("Start lift").assertIsDisplayed().performClick()
            ui.onNodeWithText("Alarm resumes in 10 s").assertIsDisplayed()
            time = maxOf(time, SystemClock.elapsedRealtimeNanos() + 300_000_000)
            send(acceleration, 1, 0f, 0f, 11f)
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

    @Test fun missingBarometerOnlyAllowsDisabledAlarms() {
        ui.onNodeWithText("Add alarm").performClick()
        ui.onNodeWithText("Test lift").assertDoesNotExist()
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("All alarms are off").assertIsDisplayed()
        assertFalse(ui.activity.alarms.items.single().enabled)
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
