package com.example.alarm

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

internal fun Modifier.helpDescription(label: String) = semantics { contentDescription = label }

@Composable
internal fun repeatText(days: Int): String = when (days) {
    0 -> stringResource(R.string.once)
    31 -> stringResource(R.string.weekdays)
    96 -> stringResource(R.string.weekends)
    127 -> stringResource(R.string.every_day)
    else -> DayOfWeek.values().filter { days and it.bit != 0 }
        .joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

@Composable
internal fun alarmTime(alarm: Alarm): String {
    val skeleton = if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"
    val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)
    return alarm.time.format(DateTimeFormatter.ofPattern(pattern))
}

@Composable
internal fun currentMillis(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000 - value % 60_000)
        }
    }
    return now
}

@Composable
internal fun HomeScreen(
    alarms: List<Alarm>, check: WakeCheck?, issue: Int?, sensor: Boolean, onSettings: (() -> Unit)?,
    onEdit: (Alarm) -> Unit, onToggle: (Alarm) -> Unit, onDismissalAction: (Alarm, DismissalAction) -> Unit,
) {
    val now = currentMillis()
    var help by rememberSaveable { mutableStateOf(false) }
    if (help) {
        AlertDialog(
            onDismissRequest = { help = false },
            title = { Text(stringResource(R.string.about)) },
            text = { Text(stringResource(R.string.about_detail)) },
            confirmButton = { TextButton(onClick = { help = false }) { Text(stringResource(R.string.ok)) } }
        )
    }
    val empty = alarms.isEmpty() && check == null
    val artHeight = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.height.toDp() * .32f).coerceIn(130.dp, 280.dp)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.alarms), Modifier.weight(1f), fontSize = 36.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-1.2).sp
            )
            IconButton(onClick = { help = true }) {
                Box(
                    Modifier.size(32.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("?", fontSize = 19.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.helpDescription(stringResource(R.string.about)))
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = if (empty) Arrangement.spacedBy(18.dp, Alignment.CenterVertically)
                                  else Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item {
                if (check != null) {
                    Daybreak(Modifier.fillMaxWidth().heightIn(min = 174.dp)) {
                        Column(Modifier.fillMaxWidth(.7f).padding(start = 20.dp, top = 20.dp, bottom = 66.dp)) {
                            Text(stringResource(R.string.check_pending), color = Ink, fontWeight = FontWeight.Medium)
                            Text(
                                DateFormat.getTimeFormat(LocalContext.current).format(Date(check.due)),
                                color = Ink, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold
                            )
                            if (check.alarm.label.isNotBlank()) Text(
                                check.alarm.label, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (empty) {
                    Daybreak(Modifier.fillMaxWidth().height(artHeight), centered = true)
                } else {
                    NextAlarm(alarms.filter { it.enabled }.minByOrNull { it.due }, now)
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (empty) {
                item {
                    Text(
                        stringResource(R.string.no_alarms), fontWeight = FontWeight.Bold, fontSize = 26.sp,
                        letterSpacing = (-0.6).sp, modifier = Modifier.padding(top = 10.dp)
                    )
                    Text(
                        stringResource(R.string.empty_detail), Modifier.widthIn(max = 310.dp).padding(top = 8.dp),
                        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (issue != null) item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(stringResource(issue), style = MaterialTheme.typography.bodyMedium)
                        if (onSettings != null) TextButton(onClick = onSettings) {
                            Text(stringResource(R.string.settings))
                        }
                    }
                }
            }
            items(alarms, key = { it.id }) { alarm ->
                AlarmRow(
                    alarm, sensor && alarm.liftEnabled, now,
                    edit = { onEdit(alarm) }, toggle = { onToggle(alarm) },
                    onDismissalAction = { onDismissalAction(alarm, it) }
                )
            }
        }
        Button(
            onClick = { onEdit(Alarm()) },
            modifier = Modifier.align(Alignment.CenterHorizontally)
                .padding(top = 8.dp, bottom = 20.dp).heightIn(min = 58.dp).widthIn(min = 184.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.add_alarm), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun NextAlarm(next: Alarm?, now: Long) {
    Daybreak(Modifier.fillMaxWidth().heightIn(min = 174.dp)) {
        Column(Modifier.fillMaxWidth(.7f).padding(start = 20.dp, top = 20.dp, bottom = 66.dp)) {
            Text(
                stringResource(if (next == null) R.string.no_upcoming else R.string.next_in),
                color = Ink, fontWeight = FontWeight.Medium, fontSize = 14.sp
            )
            if (next != null) {
                val minutes = (next.due - now + 59_999) / 60_000
                val date = next.due.localDate()
                val today = now.localDate()
                val day = when (date) {
                    today -> stringResource(R.string.today)
                    today.plusDays(1) -> stringResource(R.string.tomorrow)
                    else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
                }
                Text(
                    when {
                        minutes <= 0 -> stringResource(R.string.soon)
                        minutes < 60 -> stringResource(R.string.minutes, minutes)
                        else -> stringResource(R.string.hours_minutes, minutes / 60, minutes % 60)
                    },
                    color = Ink, fontSize = 29.sp, lineHeight = 34.sp,
                    letterSpacing = (-1).sp, fontWeight = FontWeight.Bold,
                )
                val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(next.due))
                Text(stringResource(R.string.next_time, day, time), color = Ink, fontSize = 14.sp)
            } else {
                Text(stringResource(R.string.all_off), color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AlarmRow(
    alarm: Alarm, lift: Boolean, now: Long,
    edit: () -> Unit, toggle: () -> Unit, onDismissalAction: (DismissalAction) -> Unit,
) {
    val time = alarmTime(alarm)
    val action = alarm.dismissalAction(now)
    val tomorrow = action?.date == now.localDate().plusDays(1)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.clickable(onClickLabel = stringResource(R.string.edit_alarm), onClick = edit)
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            val opacity = if (alarm.enabled) 1f else .63f
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).alpha(opacity)) {
                    if (alarm.label.isNotBlank()) Text(
                        alarm.label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        time, fontSize = 35.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-1).sp
                    )
                }
                Switch(
                    checked = alarm.enabled, onCheckedChange = { toggle() },
                    modifier = Modifier.helpDescription(stringResource(R.string.switch_alarm, time))
                )
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                val undo = action?.undo == true
                if (undo) {
                    Text(
                        stringResource(if (tomorrow) R.string.dismissed_tomorrow else R.string.dismissed_today),
                        Modifier.padding(end = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    AlarmDetails(alarm, lift, Modifier.alpha(opacity).padding(end = 4.dp))
                }
                if (action != null) {
                    val description = when {
                        undo && tomorrow -> R.string.undo_tomorrow_at
                        undo -> R.string.undo_dismissal_at
                        tomorrow -> R.string.dismiss_tomorrow_at
                        else -> R.string.dismiss_today_at
                    }
                    val label = when {
                        undo -> R.string.undo
                        tomorrow -> R.string.dismiss_tomorrow
                        else -> R.string.dismiss_today
                    }
                    FilledTonalButton(
                        onClick = { onDismissalAction(action) },
                        modifier = Modifier.helpDescription(stringResource(description, time)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(stringResource(label))
                    }
                }
            }
        }
    }
}

@Composable
private fun AlarmDetails(alarm: Alarm, lift: Boolean, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            repeatText(alarm.days), color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(8.dp))
        if (lift) Icon(Icons.Default.KeyboardArrowUp, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            if (lift) stringResource(R.string.meters, alarm.liftCm / 100f)
            else stringResource(R.string.puzzles), fontSize = 14.sp,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
