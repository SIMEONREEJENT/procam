package com.example.procam.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Minimal, zero-dependency vector iconography drawn on Canvas with uniform stroke weight
 * to match the dark Blackmagic-style ProCam HUD.
 */
@Composable
fun ProGearIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val rOuter = this.size.minDimension * 0.36f
        val rInner = this.size.minDimension * 0.16f
        val stroke = this.size.minDimension * 0.095f
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45).toDouble())
            drawLine(
                color = color,
                start = Offset(cx + cos(a).toFloat() * (rOuter - stroke * 0.6f), cy + sin(a).toFloat() * (rOuter - stroke * 0.6f)),
                end = Offset(cx + cos(a).toFloat() * (rOuter + stroke * 1.15f), cy + sin(a).toFloat() * (rOuter + stroke * 1.15f)),
                strokeWidth = stroke * 1.15f,
                cap = StrokeCap.Round,
            )
        }
        drawCircle(color, rOuter, Offset(cx, cy), style = Stroke(stroke))
        drawCircle(color, rInner, Offset(cx, cy), style = Stroke(stroke))
    }
}

@Composable
fun ProApertureIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.42f
        val sw = this.size.minDimension * 0.085f
        drawCircle(color, r, Offset(cx, cy), style = Stroke(sw))
        for (i in 0 until 6) {
            val a = Math.toRadians((i * 60).toDouble())
            val sx = cx + cos(a).toFloat() * (r * 0.38f)
            val sy = cy + sin(a).toFloat() * (r * 0.38f)
            val b = Math.toRadians((i * 60 + 55).toDouble())
            val ex = cx + cos(b).toFloat() * r
            val ey = cy + sin(b).toFloat() * r
            drawLine(color, Offset(sx, sy), Offset(ex, ey), sw * 0.9f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun ProPaletteIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.36f
        val sw = this.size.minDimension * 0.085f
        drawCircle(color, r * 0.65f, Offset(cx, cy - r * 0.36f), style = Stroke(sw))
        drawCircle(color, r * 0.65f, Offset(cx - r * 0.38f, cy + r * 0.30f), style = Stroke(sw))
        drawCircle(color, r * 0.65f, Offset(cx + r * 0.38f, cy + r * 0.30f), style = Stroke(sw))
    }
}

@Composable
fun ProFaceIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.09f
        val c = w * 0.24f
        val m = w * 0.1f
        // Corner frame brackets
        drawLine(color, Offset(m, m), Offset(m + c, m), sw, StrokeCap.Round)
        drawLine(color, Offset(m, m), Offset(m, m + c), sw, StrokeCap.Round)
        drawLine(color, Offset(w - m, m), Offset(w - m - c, m), sw, StrokeCap.Round)
        drawLine(color, Offset(w - m, m), Offset(w - m, m + c), sw, StrokeCap.Round)
        drawLine(color, Offset(m, h - m), Offset(m + c, h - m), sw, StrokeCap.Round)
        drawLine(color, Offset(m, h - m), Offset(m, h - m - c), sw, StrokeCap.Round)
        drawLine(color, Offset(w - m, h - m), Offset(w - m - c, h - m), sw, StrokeCap.Round)
        drawLine(color, Offset(w - m, h - m), Offset(w - m, h - m - c), sw, StrokeCap.Round)
        // Minimal eyes
        drawCircle(color, w * 0.07f, Offset(w * 0.38f, h * 0.44f))
        drawCircle(color, w * 0.07f, Offset(w * 0.62f, h * 0.44f))
        // Subtle smile arc
        drawLine(color, Offset(w * 0.40f, h * 0.64f), Offset(w * 0.60f, h * 0.64f), sw * 0.85f, StrokeCap.Round)
    }
}

@Composable
fun ProHdrIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.085f
        val cx = w / 2f
        val cy = h / 2f
        drawCircle(color, w * 0.24f, Offset(cx, cy), style = Stroke(sw))
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45).toDouble())
            drawLine(
                color,
                Offset(cx + cos(a).toFloat() * w * 0.34f, cy + sin(a).toFloat() * w * 0.34f),
                Offset(cx + cos(a).toFloat() * w * 0.45f, cy + sin(a).toFloat() * w * 0.45f),
                sw, StrokeCap.Round,
            )
        }
    }
}

@Composable
fun ProScopesIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.095f
        val heights = floatArrayOf(0.45f, 0.82f, 0.60f, 0.32f)
        heights.forEachIndexed { idx, frac ->
            val x = w * (0.20f + idx * 0.20f)
            drawLine(color, Offset(x, h * 0.84f), Offset(x, h * (0.84f - frac * 0.64f)), sw, StrokeCap.Round)
        }
    }
}

@Composable
fun ProAudioIcon(color: Color, muted: Boolean = false, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.085f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.36f, h * 0.14f),
            size = Size(w * 0.28f, h * 0.46f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(sw),
        )
        drawLine(color, Offset(w * 0.24f, h * 0.50f), Offset(w * 0.24f, h * 0.62f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.76f, h * 0.50f), Offset(w * 0.76f, h * 0.62f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.24f, h * 0.62f), Offset(w * 0.76f, h * 0.62f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.62f), Offset(w * 0.50f, h * 0.84f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.34f, h * 0.84f), Offset(w * 0.66f, h * 0.84f), sw, StrokeCap.Round)
        if (muted) {
            drawLine(Tokens.Record, Offset(w * 0.18f, h * 0.18f), Offset(w * 0.82f, h * 0.82f), sw * 1.15f, StrokeCap.Round)
        }
    }
}

@Composable
fun ProFlashIcon(color: Color, active: Boolean, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.58f, h * 0.08f)
            lineTo(w * 0.22f, h * 0.54f)
            lineTo(w * 0.49f, h * 0.54f)
            lineTo(w * 0.42f, h * 0.92f)
            lineTo(w * 0.78f, h * 0.46f)
            lineTo(w * 0.51f, h * 0.46f)
            close()
        }
        if (active) {
            drawPath(path, color = color)
        } else {
            drawPath(path, color = color, style = Stroke(w * 0.08f, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun ProFlipIcon(color: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val inset = w * 0.16f
        drawArc(color, -150f, 125f, false, Offset(inset, inset), Size(w - inset * 2, h - inset * 2), style = Stroke(sw, cap = StrokeCap.Round))
        drawArc(color, 30f, 125f, false, Offset(inset, inset), Size(w - inset * 2, h - inset * 2), style = Stroke(sw, cap = StrokeCap.Round))
        // Small arrowheads
        drawLine(color, Offset(w * 0.74f, h * 0.22f), Offset(w * 0.78f, h * 0.37f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.78f, h * 0.37f), Offset(w * 0.63f, h * 0.35f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.26f, h * 0.78f), Offset(w * 0.22f, h * 0.63f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.22f, h * 0.63f), Offset(w * 0.37f, h * 0.65f), sw, StrokeCap.Round)
    }
}

@Composable
fun ProToolsIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        // Grid + sliders feel
        drawLine(color, Offset(w * 0.18f, h * 0.32f), Offset(w * 0.82f, h * 0.32f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.18f, h * 0.68f), Offset(w * 0.82f, h * 0.68f), sw, StrokeCap.Round)
        drawCircle(color, w * 0.11f, Offset(w * 0.38f, h * 0.32f))
        drawCircle(color, w * 0.11f, Offset(w * 0.62f, h * 0.68f))
    }
}

@Composable
fun ProVideoIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.09f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.25f),
            size = Size(w * 0.56f, h * 0.50f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = Stroke(sw),
        )
        val tri = Path().apply {
            moveTo(w * 0.68f, h * 0.42f)
            lineTo(w * 0.90f, h * 0.28f)
            lineTo(w * 0.90f, h * 0.72f)
            lineTo(w * 0.68f, h * 0.58f)
            close()
        }
        drawPath(tri, color = color, style = Stroke(sw, join = StrokeJoin.Round))
    }
}

@Composable
fun ProPhotoIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.09f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.26f),
            size = Size(w * 0.80f, h * 0.52f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = Stroke(sw),
        )
        drawLine(color, Offset(w * 0.34f, h * 0.26f), Offset(w * 0.40f, h * 0.16f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, h * 0.16f), Offset(w * 0.60f, h * 0.16f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.60f, h * 0.16f), Offset(w * 0.66f, h * 0.26f), sw, StrokeCap.Round)
        drawCircle(color, w * 0.14f, Offset(w * 0.50f, h * 0.52f), style = Stroke(sw))
    }
}

@Composable
fun ProUpdateIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        drawLine(color, Offset(w * 0.50f, h * 0.16f), Offset(w * 0.50f, h * 0.64f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.32f, h * 0.48f), Offset(w * 0.50f, h * 0.66f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.68f, h * 0.48f), Offset(w * 0.50f, h * 0.66f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.22f, h * 0.80f), Offset(w * 0.78f, h * 0.80f), sw, StrokeCap.Round)
    }
}

@Composable
fun ProDiagIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        val path = Path().apply {
            moveTo(w * 0.10f, h * 0.54f)
            lineTo(w * 0.30f, h * 0.54f)
            lineTo(w * 0.42f, h * 0.22f)
            lineTo(w * 0.58f, h * 0.78f)
            lineTo(w * 0.70f, h * 0.54f)
            lineTo(w * 0.90f, h * 0.54f)
        }
        drawPath(path, color = color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ProChevronIcon(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.12f
        val path = Path().apply {
            moveTo(w * 0.34f, h * 0.22f)
            lineTo(w * 0.66f, h * 0.50f)
            lineTo(w * 0.34f, h * 0.78f)
        }
        drawPath(path, color = color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

