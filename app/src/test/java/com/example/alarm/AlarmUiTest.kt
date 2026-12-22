package com.example.alarm

import android.app.AlarmManager
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class AlarmUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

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
