package com.example.alarm

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import java.util.Date

@Composable
internal fun RingScreen(service: AlarmService) {
    val alarm = service.alarm
    LiftScreen(
        title = alarm.label.ifBlank { stringResource(R.string.ring_title) },
        targetCm = alarm.liftCm,
        reading = service.reading,
        awaitingLift = service.playing,
        quietSeconds = service.quietSeconds,
    ) {
        if (service.reading.unavailable) {
            Button(onClick = service::stopAfterSensorFailure) { Text(stringResource(R.string.stop_failure)) }
        } else if (service.playing) {
            Button(onClick = service::startLift, modifier = Modifier.heightIn(min = 56.dp).fillMaxWidth()) {
                Text(stringResource(R.string.start_lift), fontSize = 18.sp)
            }
        }
    }
}

@Composable
internal fun LiftTest(targetCm: Int, close: () -> Unit) {
    val context = LocalContext.current
    var reading by remember { mutableStateOf(LiftReading()) }
    var attempt by remember { mutableIntStateOf(0) }
    var peakCm by remember(attempt) { mutableIntStateOf(0) }
    DisposableEffect(attempt) {
        val monitor = LiftMonitor(context, targetCm) {
            if (!reading.complete) {
                reading = it
                peakCm = maxOf(peakCm, it.heightCm)
            }
        }
        monitor.start()
        onDispose { monitor.stop() }
    }
    LiftScreen(stringResource(R.string.test_title), targetCm, reading) {
        if (peakCm > 0) {
            Text(
                stringResource(R.string.peak, peakCm / 100f), Modifier.padding(bottom = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { reading = LiftReading(); attempt++ }) {
                Text(stringResource(R.string.test_again))
            }
            Button(onClick = close) { Text(stringResource(R.string.done)) }
        }
    }
}

@Composable
private fun LiftScreen(
    title: String, targetCm: Int, reading: LiftReading,
    awaitingLift: Boolean = false, quietSeconds: Int = 0, controls: @Composable () -> Unit,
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
        Text(
            DateFormat.getTimeFormat(LocalContext.current).format(Date(currentMillis())),
            fontWeight = FontWeight.Bold, fontSize = 48.sp, letterSpacing = (-2).sp, lineHeight = 62.sp
        )
        Spacer(Modifier.height(26.dp))
        val artHeight = with(LocalDensity.current) {
            (LocalWindowInfo.current.containerSize.height.toDp() * .25f).coerceIn(120.dp, 230.dp)
        }
        Daybreak(Modifier.fillMaxWidth().height(artHeight), centered = true, rise = fraction)
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(
                when {
                    reading.unavailable -> R.string.failure
                    awaitingLift -> R.string.quiet_hint
                    reading.complete -> R.string.test_success
                    !reading.ready -> R.string.establishing
                    reading.holding -> R.string.hold
                    reading.heightCm >= targetCm && reading.needsMotion -> R.string.move
                    else -> R.string.raise
                }
            ), fontWeight = FontWeight.SemiBold, fontSize = 22.sp,
            lineHeight = 28.sp, textAlign = TextAlign.Center
        )
        if (awaitingLift && !reading.unavailable) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.ring_goal, targetCm / 100f), textAlign = TextAlign.Center)
        } else if (!reading.unavailable) {
            Spacer(Modifier.height(12.dp))
            if (quietSeconds > 0) {
                Text(
                    stringResource(R.string.quiet_time, quietSeconds),
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                stringResource(R.string.meters, reading.heightCm.coerceAtLeast(0) / 100f),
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
