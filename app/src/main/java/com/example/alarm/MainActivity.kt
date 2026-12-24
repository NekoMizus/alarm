package com.example.alarm

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

private enum class Access(val message: Int) {
    Exact(R.string.exact_access), Notifications(R.string.notification_access),
    FullScreen(R.string.full_screen_access), Muted(R.string.muted)
}

private val alarmSaver = Saver<Alarm?, String>({ it?.encode()?.toString() }, { Alarm.decode(JSONObject(it)) })

class MainActivity : ComponentActivity() {
    private var warning by mutableStateOf<Access?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(0, 0))
        if (AlarmService.active != null) lockScreen(true)
        alarms.restore()
        setContent {
            AlarmTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = 580.dp).fillMaxWidth()) {
                            val active = AlarmService.active
                            if (active != null) {
                                DisposableEffect(active) {
                                    lockScreen(true)
                                    onDispose { lockScreen(false) }
                                }
                                RingScreen(active)
                            } else {
                                AlarmScreens()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        warning = checkAccess()
    }

    @Suppress("DEPRECATION")
    private fun lockScreen(ringing: Boolean) {
        val flags = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (ringing) window.addFlags(flags) else window.clearFlags(flags)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(ringing)
            setTurnScreenOn(ringing)
        } else {
            val legacy = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (ringing) window.addFlags(legacy) else window.clearFlags(legacy)
        }
    }

    private fun checkAccess(): Access? {
        val notifications = getSystemService(NotificationManager::class.java)
        return when {
            !alarms.canSchedule() -> Access.Exact
            !NotificationManagerCompat.from(this).areNotificationsEnabled() ||
                (Build.VERSION.SDK_INT >= 26 &&
                    notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
                -> Access.Notifications
            getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM) == 0 -> Access.Muted
            Build.VERSION.SDK_INT >= 34 && !notifications.canUseFullScreenIntent() -> Access.FullScreen
            else -> null
        }
    }

    private fun openSettings(access: Access) {
        val uri = Uri.fromParts("package", packageName, null)
        val intent = when (access) {
            Access.Exact -> if (Build.VERSION.SDK_INT >= 31) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri)
            } else return
            Access.FullScreen -> if (Build.VERSION.SDK_INT >= 34) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, uri)
            } else return
            Access.Muted -> Intent(Settings.ACTION_SOUND_SETTINGS)
            Access.Notifications -> if (Build.VERSION.SDK_INT >= 26) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            message(R.string.missing_action)
        }
    }

    @Composable
    private fun AlarmScreens() {
        var draft by rememberSaveable(stateSaver = alarmSaver) { mutableStateOf<Alarm?>(null) }
        var pending by rememberSaveable(stateSaver = alarmSaver) { mutableStateOf<Alarm?>(null) }
        var blocked by rememberSaveable { mutableStateOf<Access?>(null) }
        val sensor = hasBarometer()

        fun save(alarm: Alarm) {
            if (alarms.save(alarm)) draft = null else blocked = Access.Exact
        }

        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            val alarm = pending
            pending = null
            warning = checkAccess()
            if (allowed && alarm != null) save(alarm) else blocked = Access.Notifications
        }

        fun submit(alarm: Alarm) {
            warning = checkAccess()
            when {
                !alarm.enabled -> save(alarm)
                warning == Access.Exact -> blocked = Access.Exact
                Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> {
                    pending = alarm
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                warning == Access.Notifications -> blocked = Access.Notifications
                else -> save(alarm)
            }
        }

        blocked?.let { issue ->
            AlertDialog(
                onDismissRequest = { blocked = null },
                text = { Text(stringResource(issue.message)) },
                confirmButton = {
                    TextButton(onClick = { blocked = null; openSettings(issue) }) {
                        Text(stringResource(R.string.settings))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { blocked = null }) { Text(stringResource(R.string.cancel)) }
                }
            )
        }
        val edited = draft
        if (edited == null) {
            val issue = warning?.takeIf { alarms.items.isNotEmpty() || alarms.wakeCheck != null }
            HomeScreen(
                alarms.items, alarms.wakeCheck, issue?.message, sensor,
                onSettings = if (issue != null) ({ openSettings(issue) }) else null,
                onEdit = { draft = it }, onToggle = { submit(it.copy(enabled = !it.enabled)) },
                onDismissalAction = { alarm, action ->
                    if (!alarms.applyDismissalAction(alarm, action)) blocked = Access.Exact
                }
            )
        } else {
            BackHandler { draft = null }
            AlarmEditor(
                edited, sensor, onChange = { draft = it }, onCancel = { draft = null },
                onSave = { submit(edited.copy(label = edited.label.trim())) },
                onDelete = { alarms.delete(edited); draft = null }
            )
        }
    }
}

internal fun Context.message(res: Int) = Toast.makeText(this, res, Toast.LENGTH_LONG).show()
