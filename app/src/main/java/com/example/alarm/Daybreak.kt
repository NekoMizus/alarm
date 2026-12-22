package com.example.alarm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

internal val Ink = Color(0xFF26243B)

private val daylight = lightColorScheme(
    background = Color(0xFFFAF7F2), onBackground = Ink,
    surface = Color.White, onSurface = Ink,
    primary = Color(0xFFB43D1C), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4D6), onPrimaryContainer = Color(0xFF943218),
    secondaryContainer = Color(0xFFFFE9DB), onSecondaryContainer = Color(0xFF85331B),
    surfaceVariant = Color(0xFFF0EBE6), onSurfaceVariant = Color(0xFF686270),
    outlineVariant = Color(0xFFE8E2DF), surfaceContainerHigh = Color.White,
)
private val night = darkColorScheme(
    background = Color(0xFF161721), onBackground = Color(0xFFFEF6EE),
    surface = Color(0xFF242532), onSurface = Color(0xFFFEF6EE),
    primary = Color(0xFFFFA383), onPrimary = Color(0xFF531B0A),
    primaryContainer = Color(0xFF50342F), onPrimaryContainer = Color(0xFFFFB294),
    secondaryContainer = Color(0xFF543932), onSecondaryContainer = Color(0xFFFFBAA1),
    surfaceVariant = Color(0xFF333442), onSurfaceVariant = Color(0xFFCBC3CB),
    outlineVariant = Color(0xFF454552), surfaceContainerHigh = Color(0xFF242532),
)

@Composable
internal fun AlarmTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else daylight, content = content)
}

// A wide landscape leaves the upper left sky open for the next alarm.
@Composable
internal fun Daybreak(
    modifier: Modifier,
    centered: Boolean = false,
    rise: Float = 0f,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier.clip(RoundedCornerShape(28.dp))) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val sun = Offset(if (centered) w * .54f else w * .79f, h * (.46f - .19f * rise))
            val radius = minOf(w * .132f, h * .225f)
            drawRect(Brush.verticalGradient(listOf(Color(0xFFFFCFB1), Color(0xFFFFE4B5), Color(0xFFFFAA78))))
            drawCircle(Color(0x26FFFDE2), radius * 1.68f, sun)
            drawCircle(Color(0x48FFF6CC), radius * 1.32f, sun)
            drawCircle(Color(0xFFFFF9D4), radius, sun)
            scale(w / 360, h / 200, Offset.Zero) {
                fun ridge(color: Long, outline: Path.() -> Unit) {
                    val shape = Path().apply {
                        outline()
                        lineTo(360f, 201f)
                        lineTo(0f, 201f)
                        close()
                    }
                    drawPath(shape, Color(color))
                }
                fun wisp(x: Float, y: Float, length: Float) {
                    drawLine(Color(0x9AFFF9E0), Offset(x, y), Offset(x + length, y), 2f, StrokeCap.Round)
                }
                wisp(296f, 61f, 38f)
                wisp(327f, 56f, 12f)
                wisp(229f, 93f, 27f)
                if (centered) {
                    wisp(55f, 65f, 42f)
                    wisp(41f, 71f, 23f)
                    wisp(132f, 95f, 32f)
                }
                val flock = if (centered) 94f else 207f
                for ((x, y) in listOf(flock to 48f, flock + 19f to 37f, flock + 26f to 54f)) {
                    drawPath(Path().apply {
                        moveTo(x, y)
                        quadraticTo(x + 4, y, x + 6, y + 3)
                        quadraticTo(x + 7, y, x + 12, y - 1)
                    }, Color(0xFF824945), style = Stroke(1.6f, cap = StrokeCap.Round))
                }
                ridge(0xFFF6A06D) {
                    moveTo(0f, if (centered) 89f else 137f)
                    lineTo(64f, 140f)
                    lineTo(130f, 122f)
                    lineTo(162f, 134f)
                    lineTo(218f, 110f)
                    lineTo(241f, 120f)
                    lineTo(299f, 94f)
                    lineTo(327f, 101f)
                    lineTo(360f, 77f)
                }
                ridge(0xFFDA6C54) {
                    moveTo(0f, if (centered) 80f else 121f)
                    lineTo(59f, if (centered) 109f else 131f)
                    lineTo(91f, if (centered) 101f else 128f)
                    lineTo(184f, 148f)
                    lineTo(272f, 118f)
                    lineTo(294f, 121f)
                    lineTo(360f, 91f)
                }
                ridge(0xFFAB5358) {
                    moveTo(0f, 145f)
                    quadraticTo(70f, 125f, 192f, 158f)
                    quadraticTo(264f, 149f, 360f, 108f)
                }
                ridge(0xFF683E55) {
                    moveTo(0f, if (centered) 116f else 146f)
                    cubicTo(70f, 140f, 106f, 177f, 206f, 166f)
                    quadraticTo(291f, 160f, 360f, 126f)
                }
                val foreground = 0xFF37304D
                ridge(foreground) {
                    moveTo(0f, 150f)
                    cubicTo(65f, 151f, 121f, 191f, 206f, 186f)
                    quadraticTo(290f, 176f, 360f, 140f)
                }
                fun pine(x: Float, base: Float, height: Float) {
                    drawLine(Color(foreground), Offset(x, base), Offset(x, base - height), height * .042f)
                    for (i in 1..4) {
                        val half = height * (.04f + i * .032f)
                        val top = base - height + (i - 1) * height * .155f
                        drawPath(Path().apply {
                            moveTo(x, top)
                            lineTo(x - half, top + height * .37f)
                            lineTo(x + half, top + height * .37f)
                            close()
                        }, Color(foreground))
                    }
                }
                for (i in 0..18) {
                    pine(360f - i * 6, 147f + i * 2.4f, 14f + (i * 23 % 17))
                    pine(i * 5f, 157f + i * 1.4f, 10f + (i * 7 % 13))
                }
                pine(323f, 167f, 56f)
                pine(344f, 159f, 75f)
                pine(305f, 176f, 38f)
                if (centered) {
                    pine(18f, 168f, 72f)
                    pine(42f, 168f, 48f)
                    pine(75f, 182f, 37f)
                }
            }
        }
        content()
    }
}
