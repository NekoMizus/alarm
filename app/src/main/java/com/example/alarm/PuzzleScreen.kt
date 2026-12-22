package com.example.alarm

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import java.util.Date

@Composable
internal fun PuzzleScreen(session: PuzzleSession, title: String, close: (() -> Unit)? = null) {
    var resumed by remember(session) { mutableStateOf(false) }
    LifecycleResumeEffect(session) {
        session.resume(SystemClock.elapsedRealtime())
        resumed = true
        onPauseOrDispose {
            session.pause()
            resumed = false
        }
    }
    if (resumed) LaunchedEffect(session) {
        while (!session.complete) {
            delay(100)
            session.tick(SystemClock.elapsedRealtime())
        }
    }

    val progress = session.progress
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 640.dp
        val gap = if (compact) 10.dp else 18.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = gap),
            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val clock = DateFormat.getTimeFormat(LocalContext.current).format(Date(currentMillis()))
            if (compact || close != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 20.sp)
                    if (close != null) TextButton(onClick = close) { Text(stringResource(R.string.done)) }
                    else Text(clock, fontWeight = FontWeight.Medium)
                }
            } else {
                Daybreak(Modifier.fillMaxWidth().height(124.dp),
                    rise = maxOf(progress.streakMs.toFloat() / PlayTime.STREAK_MS,
                        progress.totalMs.toFloat() / PlayTime.TOTAL_MS)) {
                    Column(Modifier.fillMaxWidth(.72f).padding(start = 20.dp, top = 12.dp)) {
                        Text(title, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(clock, color = Ink, style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
            PuzzleCard(session, compact)
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                Meter(R.string.nonstop, progress.streakMs, PlayTime.STREAK_MS)
                Spacer(Modifier.height(gap))
                Meter(R.string.total, progress.totalMs, PlayTime.TOTAL_MS)
            }
            val hint = when {
                session.complete -> R.string.practice_done
                progress.moves in 1..2 -> R.string.keep_going
                progress.moves == 0 && progress.totalMs > 0 -> R.string.paused
                else -> R.string.play_hint
            }
            Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Meter(label: Int, elapsed: Long, goal: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.play_seconds, minOf(elapsed, goal.toLong()) / 1000, goal / 1000),
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    }
    Spacer(Modifier.height(6.dp))
    LinearProgressIndicator(progress = { (elapsed.toFloat() / goal).coerceAtMost(1f) },
        modifier = Modifier.fillMaxWidth().height(8.dp))
}

@Composable
private fun PuzzleCard(session: PuzzleSession, compact: Boolean) {
    val board = session.board
    val colors = MaterialTheme.colorScheme
    val (name, prompt) = when (board.puzzle) {
        Puzzle.Order -> R.string.order to stringResource(R.string.order_prompt)
        Puzzle.Arithmetic -> R.string.arithmetic to board.question
        Puzzle.Odd -> R.string.odd to stringResource(R.string.odd_prompt)
        Puzzle.Pairs -> R.string.pairs to stringResource(R.string.pairs_prompt)
    }
    val gap = if (compact) 8.dp else 12.dp
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(if (compact) 12.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(name), Modifier.weight(1f), color = colors.primary,
                    fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.next_puzzle, session.secondsLeft),
                    style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            }
            Text(prompt, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge)
            repeat(2) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(3) { column ->
                        val index = row * 3 + column
                        val solved = index in board.solved
                        val missed = index in board.missed
                        val revealed = index in board.open
                        val hidden = board.puzzle == Puzzle.Pairs && !revealed
                        Surface(
                            onClick = { session.play(board, index, SystemClock.elapsedRealtime()) },
                            enabled = board.enabled(index) && !session.complete,
                            modifier = Modifier.weight(1f).heightIn(min = if (compact) 60.dp else 82.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = when {
                                solved || missed -> colors.surfaceVariant
                                revealed -> colors.primary
                                else -> colors.primaryContainer
                            }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (solved) Icon(Icons.Default.Check, stringResource(R.string.matched))
                                else Text(
                                    if (hidden) "?" else board.tiles[index].toString(),
                                    modifier = if (hidden) Modifier.helpDescription(
                                        stringResource(R.string.hidden_card, index + 1)) else Modifier,
                                    fontWeight = FontWeight.Bold, fontSize = 26.sp,
                                    textDecoration = if (missed) TextDecoration.LineThrough else null
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
