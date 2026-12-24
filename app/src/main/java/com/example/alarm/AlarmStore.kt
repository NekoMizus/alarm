package com.example.alarm

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

class AlarmApp : Application() {
    internal val store by lazy { AlarmStore(this) }
}

internal val Context.alarms get() = (applicationContext as AlarmApp).store

// Keep a snapshot independent of the editable alarm and its next scheduled occurrence.
internal data class WakeCheck(val id: Long, val alarm: Alarm, val due: Long) {
    val deadline get() = due + 60_000L

    fun intent(context: Context, confirm: Boolean = false) =
        Intent(context, if (confirm) ConfirmReceiver::class.java else AlarmService::class.java)
            .setAction(ACTION).setData(Uri.fromParts("wake-check", id.toString(), null))

    companion object {
        const val ACTION = "com.example.alarm.WAKE_CHECK"
    }
}

// The activity, receivers and service all mutate this small collection on the main thread.
internal class AlarmStore(private val context: Context) {
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val storage = if (Build.VERSION.SDK_INT >= 24) context.createDeviceProtectedStorageContext() else context
    private val prefs = storage.getSharedPreferences("alarms", Context.MODE_PRIVATE)
    private val show = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    var items by mutableStateOf(readItems())
        private set

    var wakeCheck by mutableStateOf(prefs.getString("checkAlarm", null)?.let {
        WakeCheck(prefs.getLong("checkId", 0), Alarm.decode(JSONObject(it)), prefs.getLong("checkDue", 0))
    })
        private set

    private fun readItems(): List<Alarm> {
        val array = JSONArray(prefs.getString("items", "[]"))
        return List(array.length()) { Alarm.decode(array.getJSONObject(it)) }
    }

    private fun persist(updated: List<Alarm>) {
        items = updated.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
        prefs.edit { putString("items", JSONArray(items.map { it.encode() }).toString()) }
    }

    fun canSchedule() = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    private fun operation(alarm: Alarm): PendingIntent {
        val intent = Intent(context, AlarmService::class.java)
            .putExtra("id", alarm.id).putExtra("due", alarm.due)
        return serviceIntent(intent, alarm.id)
    }

    private fun serviceIntent(intent: Intent, requestCode: Int = 0): PendingIntent {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(context, requestCode, intent, flags)
        } else {
            PendingIntent.getService(context, requestCode, intent, flags)
        }
    }

    private fun schedule(alarm: Alarm) = schedule(alarm.due) { operation(alarm) }

    private fun schedule(at: Long, operation: () -> PendingIntent): Boolean {
        if (!canSchedule()) return false
        return try {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), operation())
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun beginCheck(alarm: Alarm, now: Long): WakeCheck {
        val next = WakeCheck(prefs.getLong("checkId", 0) + 1, alarm, now + alarm.checkMinutes * 60_000L)
        // If exact alarm access was lost during the challenge, prompt immediately.
        val scheduled = schedule(next.due) { serviceIntent(next.intent(context)) }
        val check = if (scheduled) next else next.copy(due = now)
        prefs.edit {
            putLong("checkId", check.id)
            putLong("checkDue", check.due)
            putString("checkAlarm", check.alarm.encode().toString())
            remove("ringing")
            remove("baseline")
            remove("playMs")
            remove("retryLift")
        }
        wakeCheck = check
        return check
    }

    fun scheduleTimeout(check: WakeCheck) {
        if (wakeCheck == check) schedule(check.deadline) { serviceIntent(check.intent(context)) }
    }

    fun cancelCheck() {
        val check = wakeCheck ?: return
        wakeCheck = null
        prefs.edit { remove("checkAlarm"); remove("checkDue") }
        manager.cancel(serviceIntent(check.intent(context)))
    }

    fun confirmCheck(id: Long, now: Long = System.currentTimeMillis()) {
        val check = wakeCheck ?: return
        if (check.id != id || now !in check.due until check.deadline) return
        cancelCheck()
        AlarmService.active?.confirmed(check)
    }

    fun save(draft: Alarm, now: Long = System.currentTimeMillis()): Boolean {
        // Changing the schedule or cycling the switch starts a fresh schedule.
        val previous = items.find { it.id == draft.id }
        val dismissedOn = previous?.takeIf {
            it.time == draft.time && it.days == draft.days && it.enabled == draft.enabled
        }?.dismissedOn
        return saveSchedule(draft.copy(dismissedOn = dismissedOn), now)
    }

    fun applyDismissalAction(alarm: Alarm, action: DismissalAction, now: Long = System.currentTimeMillis()): Boolean {
        // A ring, edit or date change can invalidate the button before its tap arrives.
        if (alarm !in items || alarm.dismissalAction(now) != action) return true
        val updated = if (action.undo) {
            alarm.copy(dismissedOn = null, enabled = true)
        } else {
            alarm.copy(dismissedOn = action.date, enabled = alarm.days != 0)
        }
        return saveSchedule(updated, now)
    }

    private fun saveSchedule(draft: Alarm, now: Long): Boolean {
        val id = if (draft.id == 0) prefs.getInt("next", 1) else draft.id
        val alarm = draft.copy(id = id, due = if (draft.enabled) draft.nextAfter(now) else 0)
        if (alarm.enabled) {
            if (!schedule(alarm)) return false
        } else {
            manager.cancel(operation(alarm))
        }
        if (draft.id == 0) prefs.edit { putInt("next", id + 1) }
        persist(items.filterNot { it.id == id } + alarm)
        return true
    }

    fun delete(alarm: Alarm) {
        manager.cancel(operation(alarm))
        persist(items.filterNot { it.id == alarm.id })
    }

    fun restore(clockChanged: Boolean = false, now: Long = System.currentTimeMillis()) {
        if (!canSchedule()) return
        wakeCheck?.let { check ->
            if (AlarmService.active?.prompt != check) {
                schedule(maxOf(now, check.due)) { serviceIntent(check.intent(context)) }
            }
        }
        val updated = items.map { alarm ->
            if (!alarm.enabled) return@map alarm
            val next = when {
                clockChanged -> alarm.copy(due = alarm.nextAfter(now))
                alarm.due >= now - 60_000 -> alarm // Allow delivery that is already in flight.
                alarm.days == 0 -> alarm.copy(enabled = false, due = 0)
                else -> alarm.copy(due = alarm.nextAfter(now))
            }
            if (next.enabled) schedule(next) else manager.cancel(operation(alarm))
            next
        }
        if (updated != items) persist(updated)
    }

    // Reject canceled or already-consumed occurrences, including stale service starts.
    fun consume(id: Int, due: Long, now: Long): Alarm? {
        val fired = items.find { it.id == id && it.enabled && it.due == due && due <= now } ?: return null
        val next = if (fired.days == 0) fired.copy(enabled = false, due = 0)
                   else fired.copy(due = fired.nextAfter(now))
        if (next.enabled) schedule(next)
        persist(items.map { if (it.id == id) next else it })
        return fired
    }

    // A service restart or activity recreation must never establish a new bedside height.
    var ringing: Alarm?
        get() = prefs.getString("ringing", null)?.let { Alarm.decode(JSONObject(it)) }
        set(value) = prefs.edit {
            putString("ringing", value?.encode()?.toString())
            if (value == null) {
                remove("baseline")
                remove("playMs")
                remove("retryLift")
            }
        }

    var retryLift: Boolean
        get() = prefs.getBoolean("retryLift", false)
        set(value) = prefs.edit { putBoolean("retryLift", value) }

    var playMs: Long
        get() = prefs.getLong("playMs", 0L)
        set(value) = prefs.edit { putLong("playMs", value) }

    var baseline: Float
        get() = prefs.getFloat("baseline", 0f)
        set(value) = prefs.edit { putFloat("baseline", value) }
}

class ConfirmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WakeCheck.ACTION) return
        val id = intent.data?.schemeSpecificPart?.toLongOrNull() ?: return
        context.alarms.confirmCheck(id)
    }
}

class RestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            (Build.VERSION.SDK_INT < 24 && action == Intent.ACTION_BOOT_COMPLETED)
        ) context.alarms.ringing = null
        context.alarms.restore(action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED)
    }
}
