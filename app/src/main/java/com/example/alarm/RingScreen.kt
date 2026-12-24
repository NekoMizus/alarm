package com.example.alarm

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import java.util.Date

@Composable
internal fun RingScreen(service: AlarmService) {
    val alarm = service.alarm
    service.prompt?.let { check ->
        WakeCheckScreen(check) { service.alarms.confirmCheck(check.id) }
        return
    }
    val title = alarm.label.ifBlank { stringResource(R.string.ring_title) }
    service.puzzles?.let {
        PuzzleScreen(it, title)
        return
    }
    LiftScreen(
        title = title,
        targetCm = alarm.liftCm,
        reading = service.reading,
    ) {
        Button(onClick = service::playPuzzles) { Text(stringResource(R.string.play_puzzles)) }
    }
}

@Composable
private fun WakeCheckScreen(check: WakeCheck, confirm: () -> Unit) {
    fun remaining() = (check.deadline - System.currentTimeMillis()).coerceIn(0, 60_000)
    val left by produceState(remaining(), check.id) {
        while (true) {
            value = remaining()
            if (value == 0L) break
            delay((value - 1) % 1_000 + 1)
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (check.alarm.label.isNotBlank()) Text(
            check.alarm.label, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(bottom = 12.dp)
        )
        Text(stringResource(R.string.awake_question), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Daybreak(Modifier.fillMaxWidth().height(145.dp), centered = true)
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.check_countdown, (left + 999) / 1_000),
            fontSize = 44.sp, lineHeight = 54.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.check_notification), textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Button(onClick = confirm, enabled = left > 0, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
            Text(stringResource(R.string.awake_confirm), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun LiftTest(alarm: Alarm, silent: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    var sound by rememberSaveable { mutableStateOf(!silent) }
    var vibration by rememberSaveable { mutableStateOf(!silent && alarm.vibration > 0) }
    var attempt by remember { mutableIntStateOf(0) }
    var reading by remember(attempt) { mutableStateOf(LiftReading()) }
    var peakCm by remember(attempt) { mutableIntStateOf(0) }
    var ready by remember(attempt) { mutableStateOf(false) }
    var audio by remember(attempt) { mutableStateOf<AlarmAudio?>(null) }
    if (!reading.complete && !reading.unavailable) {
        LifecycleResumeEffect(attempt) {
            reading = LiftReading()
            peakCm = 0
            val monitor = LiftMonitor(
                context, alarm.liftCm, onPlaybackReady = { ready = true }, soundEnabled = { sound }
            ) {
                if (!reading.complete) {
                    reading = it
                    audio?.muted = it.checking
                    peakCm = maxOf(peakCm, it.heightCm)
                }
            }
            monitor.start()
            onPauseOrDispose {
                monitor.stop()
                ready = false
            }
        }
        if (ready && sound) {
            LifecycleResumeEffect(attempt) {
                val player = AlarmAudio(context)
                audio = player
                player.muted = reading.checking
                if (AlarmService.active == null) player.play(alarm) { context.message(R.string.fallback) }
                onPauseOrDispose {
                    player.stop()
                    audio = null
                }
            }
        }
        if (ready && vibration) {
            LifecycleResumeEffect(attempt) {
                val motor = AlarmVibration(context)
                if (AlarmService.active == null) motor.start(alarm.vibration)
                onPauseOrDispose { motor.stop() }
            }
        }
    }
    LiftScreen(stringResource(R.string.test_title), alarm.liftCm, reading, testControls = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TestToggle(stringResource(R.string.test_sound), sound) { sound = !sound }
            TestToggle(stringResource(R.string.vibration), vibration, alarm.vibration > 0) {
                vibration = !vibration
            }
        }
    }) {
        if (peakCm > 0) {
            Text(
                stringResource(R.string.peak, peakCm / 100f), Modifier.padding(bottom = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { attempt++ }) {
                Text(stringResource(R.string.test_again))
            }
            Button(onClick = close) { Text(stringResource(R.string.done)) }
        }
    }
}

@Composable
private fun TestToggle(label: String, selected: Boolean, enabled: Boolean = true, toggle: () -> Unit) {
    FilterChip(
        selected = selected, enabled = enabled, onClick = toggle, label = { Text(label) },
        leadingIcon = {
            Icon(if (selected) Icons.Default.Check else Icons.Default.Close, null, Modifier.size(18.dp))
        }
    )
}

@Composable
private fun LiftScreen(
    title: String, targetCm: Int, reading: LiftReading,
    testControls: (@Composable () -> Unit)? = null, controls: @Composable () -> Unit,
) {
    val fraction by animateFloatAsState(
        if (reading.holding) 1f else (reading.heightCm.toFloat() / targetCm).coerceIn(0f, 1f),
        label = "sunrise"
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontWeight = FontWeight.Medium, fontSize = 20.sp, textAlign = TextAlign.Center)
        if (testControls == null) {
            Text(
                DateFormat.getTimeFormat(LocalContext.current).format(Date(currentMillis())),
                fontWeight = FontWeight.Bold, fontSize = 48.sp, letterSpacing = (-2).sp, lineHeight = 62.sp
            )
            Spacer(Modifier.height(26.dp))
        } else {
            Spacer(Modifier.height(8.dp))
            testControls()
            Spacer(Modifier.height(12.dp))
        }
        val artHeight = with(LocalDensity.current) {
            val height = LocalWindowInfo.current.containerSize.height.toDp()
            if (testControls == null) (height * .25f).coerceIn(120.dp, 230.dp)
            else (height - 480.dp).coerceIn(80.dp, 200.dp)
        }
        Daybreak(Modifier.fillMaxWidth().height(artHeight), centered = true, rise = fraction)
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(
                when {
                    reading.unavailable -> R.string.failure
                    reading.complete -> R.string.test_success
                    !reading.ready -> R.string.establishing
                    reading.holding -> R.string.hold
                    reading.checking -> R.string.checking_lift
                    reading.heightCm >= targetCm && reading.needsMotion -> R.string.move
                    else -> R.string.raise
                }
            ), fontWeight = FontWeight.SemiBold, fontSize = 22.sp,
            lineHeight = 28.sp, textAlign = TextAlign.Center
        )
        if (!reading.unavailable) {
            Spacer(Modifier.height(12.dp))
            Text(
                if (reading.measuring) stringResource(R.string.meters, reading.heightCm.coerceAtLeast(0) / 100f)
                else stringResource(R.string.waiting_height),
                fontSize = 36.sp, lineHeight = 44.sp, color = MaterialTheme.colorScheme.primary
            )
            Text(stringResource(R.string.lift_goal, targetCm / 100f))
            Spacer(Modifier.height(18.dp))
            Text(
                stringResource(R.string.hold_time, reading.holdMs / 1000f, LiftDetector.HOLD_MS / 1000),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            LinearProgressIndicator(
                progress = { reading.holdMs.toFloat() / LiftDetector.HOLD_MS },
                modifier = Modifier.fillMaxWidth().height(10.dp)
            )
        }
        Spacer(Modifier.height(28.dp))
        controls()
    }
}
