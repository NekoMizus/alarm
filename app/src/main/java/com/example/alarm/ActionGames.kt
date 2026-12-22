package com.example.alarm

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.random.Random

private val bubbleColors = listOf(
    Color(0xFFEC6942), Color(0xFF3A93BF), Color(0xFF9163CB), Color(0xFF269A86)
)

@Composable
internal fun BubbleField(board: Board, enabled: Boolean, modifier: Modifier, play: (Int) -> Unit) {
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))) {
        val width = maxWidth / 4
        val height = maxHeight / 2
        for (slot in Board.bubbleSlots) {
            val index = board.tiles.indexOf(slot)
            AnimatedVisibility(
                visible = index >= 0,
                modifier = Modifier.offset(width * (slot % 4), height * (slot / 4)),
                enter = scaleIn(tween(150), initialScale = .45f),
                exit = scaleOut(tween(120), targetScale = 1.18f) + fadeOut(tween(120))
            ) {
                // Jitter within disjoint regions so targets never cover one another.
                val limit = minOf(width - 4.dp, height - 6.dp, 72.dp).coerceAtLeast(48.dp)
                val diameter = 48.dp + (limit - 48.dp) * remember { Random.nextFloat() }
                val x = (width - diameter) * remember { Random.nextFloat() }
                val y = (height - diameter) * remember { Random.nextFloat() }
                val tint = remember { bubbleColors[index.coerceAtLeast(0)] }
                Canvas(
                    Modifier.offset(x, y).size(diameter).clip(CircleShape)
                        .helpDescription(stringResource(R.string.pop_bubble, slot + 1))
                        .clickable(enabled = enabled && index >= 0, role = Role.Button) { play(index) }
                ) {
                    val r = size.minDimension / 2
                    drawCircle(Brush.radialGradient(
                        listOf(Color.White.copy(alpha = .85f), tint.copy(alpha = .4f), tint),
                        center = center - Offset(r * .26f, r * .34f), radius = r * 1.35f
                    ))
                    drawCircle(tint, radius = r * .96f, style = Stroke(r * .08f))
                    drawArc(Color.White, 208f, 50f, false, topLeft = center * .28f,
                        size = size * .72f, style = Stroke(r * .13f, cap = StrokeCap.Round))
                    drawCircle(Color.White, r * .08f, center + Offset(r * .48f, r * .54f))
                }
            }
        }
    }
}

@Composable
internal fun SwipeField(board: Board, enabled: Boolean, modifier: Modifier, play: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val labels = listOf(R.string.up, R.string.right, R.string.down, R.string.left).map { stringResource(it) }
    val answer = board.answer
    Box(
        modifier.background(colors.primaryContainer, RoundedCornerShape(18.dp))
            .semantics {
                contentDescription = labels[answer]
                if (enabled) customActions = labels.mapIndexed { index, label ->
                    CustomAccessibilityAction(label) { play(index); true }
                }
            }
            .pointerInput(board, enabled) {
                if (!enabled) return@pointerInput
                var delta = Offset.Zero
                detectDragGestures(
                    onDragStart = { delta = Offset.Zero },
                    onDrag = { change, movement ->
                        change.consume()
                        delta += movement
                    },
                    onDragEnd = {
                        if (maxOf(abs(delta.x), abs(delta.y)) >= 32.dp.toPx()) {
                            val direction = if (abs(delta.x) > abs(delta.y)) {
                                if (delta.x > 0) Direction.Right else Direction.Left
                            } else {
                                if (delta.y > 0) Direction.Down else Direction.Up
                            }
                            play(direction.ordinal)
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(86.dp).rotate(answer * 90f)) {
            val length = size.width * .36f
            val tip = center - Offset(0f, length)
            fun line(end: Offset) = drawLine(colors.onPrimaryContainer, tip, end,
                strokeWidth = length * .32f, cap = StrokeCap.Round)
            line(center + Offset(0f, length))
            line(tip + Offset(length * .85f, length * .85f))
            line(tip + Offset(-length * .85f, length * .85f))
        }
        if (board.missed.isNotEmpty()) {
            Text(stringResource(R.string.swipe_again), Modifier.align(Alignment.BottomCenter).padding(6.dp),
                style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
        }
    }
}
