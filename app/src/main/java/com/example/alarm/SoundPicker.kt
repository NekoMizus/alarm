package com.example.alarm

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SoundPicker(alarm: Alarm, change: (Alarm) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(alarm)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (playing) {
        val activity = LocalActivity.current
        DisposableEffect(activity, lifecycle) {
            val previousStream = activity?.volumeControlStream
            activity?.volumeControlStream = AudioManager.STREAM_ALARM
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) playing = false
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                if (previousStream != null) activity.volumeControlStream = previousStream
            }
        }
        DisposableEffect(alarm.sound, alarm.volume) {
            val preview = AlarmAudio(context)
            preview.play(alarm) { context.message(R.string.fallback) }
            onDispose { preview.stop() }
        }
        DisposableEffect(alarm.vibration) {
            val vibration = AlarmVibration(context)
            vibration.start(alarm.vibration)
            onDispose { vibration.stop() }
        }
        LaunchedEffect(Unit) {
            delay(8_000)
            playing = false
        }
    }

    fun select(uri: Uri?, file: Boolean) {
        if (uri == null) return
        if (RingtoneManager.isDefault(uri)) {
            change(alarm.copy(sound = "", soundName = ""))
            return
        }
        if (uri.scheme != "content") {
            context.message(R.string.bad_audio)
            return
        }
        scope.launch {
            val title = withContext(Dispatchers.IO) {
                runCatching {
                    if (file) {
                        val resolver = context.contentResolver
                        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        } ?: uri.lastPathSegment
                    } else {
                        RingtoneManager.getRingtone(context, uri)?.getTitle(context)
                    }
                }.getOrNull()
            }
            if (title.isNullOrBlank()) context.message(R.string.bad_audio)
            else change(current.copy(sound = uri.toString(), soundName = title.take(128)))
        }
    }

    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { select(it, true) }
    val tone = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@rememberLauncherForActivityResult
            select(IntentCompat.getParcelableExtra(data, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java), false)
        }
    }
    fun launchPicker(file: Boolean) {
        choosing = false
        try {
            if (file) document.launch(arrayOf("audio/*"))
            else tone.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, alarm.sound.takeIf { it.isNotEmpty() }
                    ?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
            })
        } catch (_: ActivityNotFoundException) {
            context.message(R.string.missing_action)
        }
    }

    val default = stringResource(R.string.phone_default)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable { playing = false; choosing = true }.padding(vertical = 6.dp)) {
            Text(stringResource(R.string.sound), fontWeight = FontWeight.SemiBold)
            Text(
                alarm.soundName.ifEmpty { default }, color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalIconButton(onClick = { playing = !playing }) {
            if (playing) Icon(Icons.Default.Close, stringResource(R.string.stop_preview))
            else Icon(Icons.Default.PlayArrow, stringResource(R.string.preview))
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.sound)) },
            text = {
                Column {
                    TextButton(onClick = { change(alarm.copy(sound = "", soundName = "")); choosing = false }) {
                        Text(default)
                    }
                    TextButton(onClick = { launchPicker(false) }) { Text(stringResource(R.string.phone_tones)) }
                    TextButton(onClick = { launchPicker(true) }) { Text(stringResource(R.string.choose_file)) }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}
