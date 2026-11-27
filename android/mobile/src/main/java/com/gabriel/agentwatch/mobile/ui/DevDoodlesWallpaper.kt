package com.gabriel.agentwatch.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import com.gabriel.agentwatch.mobile.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Evenly spaced half-drop tiled developer iconography drawn behind conversations (ADR-0001).
 *
 * Uses `MaterialTheme.colorScheme.onSurfaceVariant` at 6% alpha so the pattern adapts cleanly to
 * both Material 3 Dynamic Color wallpapers and fixed Light/Dark palettes without competing with
 * chat bubble contrast.
 */
@Composable
fun DevDoodlesWallpaper(modifier: Modifier = Modifier) {
    val alpha = if (LocalIsDarkTheme.current) 0.11f else 0.09f
    val ink = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
    Canvas(modifier = modifier) {
        val cellPx = 62.dp.toPx()
        val strokePx = 1.5.dp.toPx()
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val iconSize = 21.dp.toPx()

        val cols = ceil(size.width / cellPx).toInt() + 2
        val rows = ceil(size.height / cellPx).toInt() + 2

        for (row in -1 until rows) {
            // Half-drop brick offset eliminates vertical/horizontal alleys between icons.
            val rowOffsetX = if ((row and 1) != 0) cellPx * 0.5f else 0f
            for (col in -1 until cols) {
                val cx = col * cellPx + rowOffsetX + cellPx * 0.5f
                val cy = row * cellPx + cellPx * 0.5f
                val hash = ((row * 7 + col * 13) % 12 + 12) % 12
                val tilt = TILTS[(row * 5 + col * 3).mod(TILTS.size)]
                rotate(degrees = tilt, pivot = Offset(cx, cy)) {
                    translate(left = cx - iconSize / 2f, top = cy - iconSize / 2f) {
                        drawDoodleGlyph(hash, iconSize, ink, stroke)
                    }
                }
            }
        }
    }
}

private val TILTS = floatArrayOf(-12f, 9f, -7f, 13f, -10f, 6f, 11f, -8f)

private fun DrawScope.drawDoodleGlyph(index: Int, s: Float, color: Color, stroke: Stroke) {
    when (index) {
        0 -> {
            // Terminal window with >_
            drawRoundRect(
                color = color,
                topLeft = Offset(s * 0.06f, s * 0.14f),
                size = Size(s * 0.88f, s * 0.72f),
                cornerRadius = CornerRadius(s * 0.14f),
                style = stroke
            )
            val chevron = Path().apply {
                moveTo(s * 0.26f, s * 0.36f)
                lineTo(s * 0.44f, s * 0.50f)
                lineTo(s * 0.26f, s * 0.64f)
            }
            drawPath(chevron, color, style = stroke)
            drawLine(color, Offset(s * 0.52f, s * 0.64f), Offset(s * 0.74f, s * 0.64f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        }
        1 -> {
            // Curly braces { }
            val left = Path().apply {
                moveTo(s * 0.38f, s * 0.14f)
                quadraticTo(s * 0.24f, s * 0.14f, s * 0.24f, s * 0.32f)
                lineTo(s * 0.24f, s * 0.42f)
                lineTo(s * 0.14f, s * 0.50f)
                lineTo(s * 0.24f, s * 0.58f)
                lineTo(s * 0.24f, s * 0.68f)
                quadraticTo(s * 0.24f, s * 0.86f, s * 0.38f, s * 0.86f)
            }
            val right = Path().apply {
                moveTo(s * 0.62f, s * 0.14f)
                quadraticTo(s * 0.76f, s * 0.14f, s * 0.76f, s * 0.32f)
                lineTo(s * 0.76f, s * 0.42f)
                lineTo(s * 0.86f, s * 0.50f)
                lineTo(s * 0.76f, s * 0.58f)
                lineTo(s * 0.76f, s * 0.68f)
                quadraticTo(s * 0.76f, s * 0.86f, s * 0.62f, s * 0.86f)
            }
            drawPath(left, color, style = stroke)
            drawPath(right, color, style = stroke)
        }
        2 -> {
            // Git branch
            val r = s * 0.11f
            drawCircle(color, r, Offset(s * 0.28f, s * 0.24f), style = stroke)
            drawCircle(color, r, Offset(s * 0.28f, s * 0.76f), style = stroke)
            drawCircle(color, r, Offset(s * 0.72f, s * 0.36f), style = stroke)
            drawLine(color, Offset(s * 0.28f, s * 0.35f), Offset(s * 0.28f, s * 0.65f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            val branch = Path().apply {
                moveTo(s * 0.72f, s * 0.47f)
                quadraticTo(s * 0.72f, s * 0.72f, s * 0.39f, s * 0.74f)
            }
            drawPath(branch, color, style = stroke)
        }
        3 -> {
            // Four-point spark
            val spark = Path().apply {
                moveTo(s * 0.50f, s * 0.10f)
                quadraticTo(s * 0.52f, s * 0.48f, s * 0.90f, s * 0.50f)
                quadraticTo(s * 0.52f, s * 0.52f, s * 0.50f, s * 0.90f)
                quadraticTo(s * 0.48f, s * 0.52f, s * 0.10f, s * 0.50f)
                quadraticTo(s * 0.48f, s * 0.48f, s * 0.50f, s * 0.10f)
                close()
            }
            drawPath(spark, color, style = stroke)
        }
        4 -> {
            // Approval chat bubble with checkmark
            drawRoundRect(
                color = color,
                topLeft = Offset(s * 0.10f, s * 0.16f),
                size = Size(s * 0.80f, s * 0.64f),
                cornerRadius = CornerRadius(s * 0.18f),
                style = stroke
            )
            val check = Path().apply {
                moveTo(s * 0.32f, s * 0.49f)
                lineTo(s * 0.45f, s * 0.62f)
                lineTo(s * 0.70f, s * 0.36f)
            }
            drawPath(check, color, style = stroke)
        }
        5 -> {
            // Microchip / CPU
            drawRoundRect(
                color = color,
                topLeft = Offset(s * 0.24f, s * 0.24f),
                size = Size(s * 0.52f, s * 0.52f),
                cornerRadius = CornerRadius(s * 0.10f),
                style = stroke
            )
            for (pos in floatArrayOf(0.38f, 0.62f)) {
                drawLine(color, Offset(s * pos, s * 0.10f), Offset(s * pos, s * 0.24f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(s * pos, s * 0.76f), Offset(s * pos, s * 0.90f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(s * 0.10f, s * pos), Offset(s * 0.24f, s * pos), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(s * 0.76f, s * pos), Offset(s * 0.90f, s * pos), stroke.width, StrokeCap.Round)
            }
        }
        6 -> {
            // Code angle brackets </>
            val left = Path().apply {
                moveTo(s * 0.32f, s * 0.28f)
                lineTo(s * 0.12f, s * 0.50f)
                lineTo(s * 0.32f, s * 0.72f)
            }
            val right = Path().apply {
                moveTo(s * 0.68f, s * 0.28f)
                lineTo(s * 0.88f, s * 0.50f)
                lineTo(s * 0.68f, s * 0.72f)
            }
            drawPath(left, color, style = stroke)
            drawPath(right, color, style = stroke)
            drawLine(color, Offset(s * 0.56f, s * 0.22f), Offset(s * 0.44f, s * 0.78f), stroke.width, StrokeCap.Round)
        }
        7 -> {
            // Folder outline
            val folder = Path().apply {
                moveTo(s * 0.12f, s * 0.28f)
                lineTo(s * 0.38f, s * 0.28f)
                lineTo(s * 0.46f, s * 0.36f)
                lineTo(s * 0.88f, s * 0.36f)
                lineTo(s * 0.88f, s * 0.78f)
                lineTo(s * 0.12f, s * 0.78f)
                close()
            }
            drawPath(folder, color, style = stroke)
        }
        8 -> {
            // Lightning bolt
            val bolt = Path().apply {
                moveTo(s * 0.56f, s * 0.10f)
                lineTo(s * 0.24f, s * 0.54f)
                lineTo(s * 0.50f, s * 0.54f)
                lineTo(s * 0.44f, s * 0.90f)
                lineTo(s * 0.76f, s * 0.46f)
                lineTo(s * 0.50f, s * 0.46f)
                close()
            }
            drawPath(bolt, color, style = stroke)
        }
        9 -> {
            // Padlock
            drawRoundRect(
                color = color,
                topLeft = Offset(s * 0.20f, s * 0.44f),
                size = Size(s * 0.60f, s * 0.44f),
                cornerRadius = CornerRadius(s * 0.10f),
                style = stroke
            )
            val shackle = Path().apply {
                moveTo(s * 0.34f, s * 0.44f)
                lineTo(s * 0.34f, s * 0.30f)
                quadraticTo(s * 0.34f, s * 0.14f, s * 0.50f, s * 0.14f)
                quadraticTo(s * 0.66f, s * 0.14f, s * 0.66f, s * 0.30f)
                lineTo(s * 0.66f, s * 0.44f)
            }
            drawPath(shackle, color, style = stroke)
        }
        10 -> {
            // Clock
            drawCircle(color, s * 0.38f, Offset(s * 0.50f, s * 0.50f), style = stroke)
            drawLine(color, Offset(s * 0.50f, s * 0.50f), Offset(s * 0.50f, s * 0.28f), stroke.width, StrokeCap.Round)
            drawLine(color, Offset(s * 0.50f, s * 0.50f), Offset(s * 0.66f, s * 0.58f), stroke.width, StrokeCap.Round)
        }
        else -> {
            // Gear / cog
            val center = Offset(s * 0.50f, s * 0.50f)
            drawCircle(color, s * 0.18f, center, style = stroke)
            val innerR = s * 0.26f
            val outerR = s * 0.40f
            for (k in 0 until 6) {
                val angle = k * (PI / 3.0)
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                drawLine(
                    color,
                    Offset(center.x + innerR * cosA, center.y + innerR * sinA),
                    Offset(center.x + outerR * cosA, center.y + outerR * sinA),
                    stroke.width,
                    StrokeCap.Round
                )
            }
        }
    }
}
