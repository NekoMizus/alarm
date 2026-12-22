package com.example.alarm

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun AlarmEditor(
    draft: Alarm, hasSensor: Boolean, onChange: (Alarm) -> Unit,
    onCancel: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit,
) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    var testing by rememberSaveable { mutableStateOf(false) }
    var practicing by rememberSaveable { mutableStateOf(false) }
    var silentTest by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scroll = rememberScrollState()

    if (practicing) {
        BackHandler { practicing = false }
        PuzzleScreen(remember { PuzzleSession() }, stringResource(R.string.practice)) { practicing = false }
        return
    }
    if (testing) {
        BackHandler { testing = false }
        LiftTest(draft, silentTest) { testing = false }
        return
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.confirm_delete, alarmTime(draft))) },
            confirmButton = {
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            Text(
                stringResource(if (draft.id == 0) R.string.new_alarm else R.string.edit_alarm),
                modifier = Modifier.weight(1f).padding(start = 6.dp),
                fontSize = 22.sp, fontWeight = FontWeight.Bold
            )
            Button(onClick = onSave) { Text(stringResource(R.string.save)) }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Section {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .clickable(onClickLabel = stringResource(R.string.pick_time)) {
                            TimePickerDialog(
                                context, { _, hour, minute -> onChange(draft.copy(hour = hour, minute = minute)) },
                                draft.hour, draft.minute, DateFormat.is24HourFormat(context)
                            ).show()
                        }.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        alarmTime(draft), color = MaterialTheme.colorScheme.primary,
                        fontSize = 46.sp, lineHeight = 52.sp, letterSpacing = (-2).sp, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(12.dp))
                    Icon(Icons.Default.Edit, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
                OutlinedTextField(
                    draft.label, { if (it.length <= 64) onChange(draft.copy(label = it)) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                    label = { Text(stringResource(R.string.label)) }
                )
                Spacer(Modifier.height(18.dp))
                SettingTitle(stringResource(R.string.repeat), repeatText(draft.days))
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    DayOfWeek.values().forEach { day ->
                        val selected = draft.repeatsOn(day)
                        val locale = Locale.getDefault()
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp)
                                .helpDescription(day.getDisplayName(TextStyle.FULL, locale))
                                .toggleable(selected, role = Role.Checkbox) {
                                    onChange(draft.copy(days = draft.days xor day.bit))
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val colors = MaterialTheme.colorScheme
                            Box(
                                Modifier.padding(horizontal = 2.dp).widthIn(max = 40.dp)
                                    .aspectRatio(1f).background(if (selected) colors.primary else colors.surfaceVariant, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    day.getDisplayName(TextStyle.NARROW, locale),
                                    color = if (selected) colors.onPrimary else colors.onSurface,
                                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }
            Section {
                Text(stringResource(R.string.dismissal), fontWeight = FontWeight.SemiBold)
                val lift = hasSensor && draft.liftEnabled
                if (hasSensor) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        listOf(R.string.puzzles, R.string.lift_option).forEachIndexed { i, label ->
                            SegmentedButton(
                                selected = lift == (i == 1),
                                onClick = { onChange(draft.copy(liftEnabled = i == 1)) },
                                shape = SegmentedButtonDefaults.itemShape(i, 2)
                            ) { Text(stringResource(label)) }
                        }
                    }
                }
                if (lift) {
                    val liftTitle = stringResource(R.string.lift)
                    SettingTitle(liftTitle, stringResource(R.string.meters, draft.liftCm / 100f))
                    Slider(
                        value = draft.liftCm.toFloat(),
                        onValueChange = { onChange(draft.copy(liftCm = (it / 5).roundToInt() * 5)) },
                        valueRange = Alarm.MIN_LIFT.toFloat()..Alarm.MAX_LIFT.toFloat(),
                        steps = (Alarm.MAX_LIFT - Alarm.MIN_LIFT) / 5 - 1,
                        modifier = Modifier.helpDescription(liftTitle)
                    )
                    Text(
                        stringResource(R.string.lift_tip),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { silentTest = false; testing = true }) {
                            Text(stringResource(R.string.test_lift))
                        }
                        TextButton(onClick = { silentTest = true; testing = true }) {
                            Text(stringResource(R.string.silent_test))
                        }
                    }
                } else {
                    if (!hasSensor) Text(stringResource(R.string.puzzles), Modifier.padding(vertical = 8.dp))
                    Text(
                        stringResource(R.string.puzzle_tip),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onClick = { practicing = true }) {
                        Text(stringResource(R.string.try_puzzles))
                    }
                }
            }
            Section {
                SoundPicker(draft, onChange)
                Spacer(Modifier.height(16.dp))
                Level(R.string.volume, draft.volume, 1f) { onChange(draft.copy(volume = it)) }
                Level(R.string.vibration, draft.vibration, 0f) { onChange(draft.copy(vibration = it)) }
                Text(
                    stringResource(R.string.preview_tip),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (draft.id != 0) {
                TextButton(onClick = { deleting = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun Section(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

@Composable
private fun SettingTitle(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(
            value, Modifier.weight(1f).padding(start = 8.dp), color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium, fontSize = 14.sp, textAlign = TextAlign.End
        )
    }
}

@Composable
private fun Level(titleId: Int, value: Int, min: Float, change: (Int) -> Unit) {
    val title = stringResource(titleId)
    SettingTitle(title, if (value == 0) stringResource(R.string.off) else stringResource(R.string.percent, value))
    Slider(
        value.toFloat(), { change(it.roundToInt()) }, Modifier.helpDescription(title), valueRange = min..100f
    )
}
