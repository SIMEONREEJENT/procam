package com.example.procam.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.procam.camera.*
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.cos
import kotlin.math.sin

/** Isolated composition guide & aspect-ratio matte overlay. Zero allocations per frame. */
@Composable
fun GuidesOverlay(
    guide: CompositionGuide,
    modifier: Modifier = Modifier,
) {
    if (guide == CompositionGuide.NONE) return
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val lineColor = Color.White.copy(alpha = 0.28f)
        val stroke = 1.dp.toPx()

        when (guide) {
            CompositionGuide.RULE_OF_THIRDS -> {
                for (i in 1..2) {
                    val x = w * i / 3f
                    val y = h * i / 3f
                    drawLine(lineColor, Offset(x, 0f), Offset(x, h), stroke)
                    drawLine(lineColor, Offset(0f, y), Offset(w, y), stroke)
                }
            }
            CompositionGuide.GOLDEN_RATIO -> {
                val r1 = 0.382f
                val r2 = 0.618f
                drawLine(lineColor, Offset(w * r1, 0f), Offset(w * r1, h), stroke)
                drawLine(lineColor, Offset(w * r2, 0f), Offset(w * r2, h), stroke)
                drawLine(lineColor, Offset(0f, h * r1), Offset(w, h * r1), stroke)
                drawLine(lineColor, Offset(0f, h * r2), Offset(w, h * r2), stroke)
            }
            CompositionGuide.CENTER_CROSSHAIR -> {
                val cx = w / 2f
                val cy = h / 2f
                val len = 18.dp.toPx()
                drawLine(Tokens.Accent.copy(alpha = 0.85f), Offset(cx - len, cy), Offset(cx + len, cy), 1.5.dp.toPx())
                drawLine(Tokens.Accent.copy(alpha = 0.85f), Offset(cx, cy - len), Offset(cx, cy + len), 1.5.dp.toPx())
            }
            CompositionGuide.SAFE_ACTION_90,
            CompositionGuide.SAFE_TITLE_80 -> {
                val r = GuideRectCalculator.forGuide(guide, w / h) ?: return@Canvas
                drawRect(
                    color = lineColor,
                    topLeft = Offset(r.left * w, r.top * h),
                    size = Size((r.right - r.left) * w, (r.bottom - r.top) * h),
                    style = Stroke(stroke),
                )
            }
            CompositionGuide.ASPECT_239_1,
            CompositionGuide.ASPECT_185_1,
            CompositionGuide.ASPECT_16_9,
            CompositionGuide.ASPECT_4_3,
            CompositionGuide.ASPECT_1_1 -> {
                val r = GuideRectCalculator.forGuide(guide, w / h) ?: return@Canvas
                val mask = Color.Black.copy(alpha = 0.62f)
                if (r.top > 0f) {
                    drawRect(mask, Offset.Zero, Size(w, r.top * h))
                    drawRect(mask, Offset(0f, r.bottom * h), Size(w, h - r.bottom * h))
                }
                if (r.left > 0f) {
                    drawRect(mask, Offset.Zero, Size(r.left * w, h))
                    drawRect(mask, Offset(r.right * w, 0f), Size(w - r.right * w, h))
                }
                drawRect(
                    color = Color.White.copy(alpha = 0.45f),
                    topLeft = Offset(r.left * w, r.top * h),
                    size = Size((r.right - r.left) * w, (r.bottom - r.top) * h),
                    style = Stroke(stroke),
                )
            }
            CompositionGuide.NONE -> Unit
        }
    }
}

/** Isolated horizon level indicator so sensor updates never recompose CameraScreen. */
@Composable
fun LevelIndicatorOverlay(
    readingFlow: StateFlow<LevelReading?>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!enabled) return
    val reading by readingFlow.collectAsState()
    val r = reading ?: return
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val color = if (r.isLevel) Tokens.Accent else Color.White.copy(alpha = 0.65f)
        val half = 48.dp.toPx()
        val gap = 12.dp.toPx()
        drawLine(color.copy(alpha = 0.45f), Offset(cx - half - 18.dp.toPx(), cy), Offset(cx - half - 4.dp.toPx(), cy), 1.dp.toPx())
        drawLine(color.copy(alpha = 0.45f), Offset(cx + half + 4.dp.toPx(), cy), Offset(cx + half + 18.dp.toPx(), cy), 1.dp.toPx())

        val rad = Math.toRadians(r.rollDegrees.toDouble())
        val dx = (cos(rad) * half).toFloat()
        val dy = (sin(rad) * half).toFloat()
        val gx = (cos(rad) * gap).toFloat()
        val gy = (sin(rad) * gap).toFloat()
        val stroke = if (r.isLevel) 2.5.dp.toPx() else 1.5.dp.toPx()
        drawLine(color, Offset(cx - dx, cy - dy), Offset(cx - gx, cy - gy), stroke)
        drawLine(color, Offset(cx + gx, cy + gy), Offset(cx + dx, cy + dy), stroke)
    }
}

/** Isolated hardware face & eye detection overlay so face tracking never recomposes CameraScreen. */
@Composable
fun FaceTrackingOverlay(
    facesFlow: StateFlow<List<DetectedFace>>,
    sensorAspectFlow: StateFlow<Float>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!enabled) return
    val faces by facesFlow.collectAsState()
    if (faces.isEmpty()) return
    val sensorAspect by sensorAspectFlow.collectAsState()

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas
        val viewAspect = w / h
        val stroke = 1.8.dp.toPx()
        val eyeRadius = 5.5.dp.toPx()
        val eyeCross = 9.dp.toPx()
        val faceColor = Tokens.Accent.copy(alpha = 0.88f)
        val eyeColor = Color.White.copy(alpha = 0.95f)
        val bestEye = EyeAfTargetSelector.pickTarget(faces)

        faces.forEach { face ->
            val proj = FaceCoordinateMapper.projectRectToFillCenter(face.bounds, sensorAspect, viewAspect)
            val l = (proj.left * w).coerceIn(0f, w)
            val t = (proj.top * h).coerceIn(0f, h)
            val r = (proj.right * w).coerceIn(0f, w)
            val b = (proj.bottom * h).coerceIn(0f, h)
            if (r - l < 8f || b - t < 8f) return@forEach
            val corner = (minOf(r - l, b - t) * 0.22f).coerceIn(10.dp.toPx(), 26.dp.toPx())

            // Crisp corner brackets (Blackmagic-style minimal frame)
            drawLine(faceColor, Offset(l, t), Offset(l + corner, t), stroke)
            drawLine(faceColor, Offset(l, t), Offset(l, t + corner), stroke)
            drawLine(faceColor, Offset(r, t), Offset(r - corner, t), stroke)
            drawLine(faceColor, Offset(r, t), Offset(r, t + corner), stroke)
            drawLine(faceColor, Offset(l, b), Offset(l + corner, b), stroke)
            drawLine(faceColor, Offset(l, b), Offset(l, b - corner), stroke)
            drawLine(faceColor, Offset(r, b), Offset(r - corner, b), stroke)
            drawLine(faceColor, Offset(r, b), Offset(r, b - corner), stroke)

            // Eye target reticles when hardware FULL face detect provides landmarks.
            listOfNotNull(face.leftEye, face.rightEye).forEach { eye ->
                val ep = FaceCoordinateMapper.projectToFillCenter(eye, sensorAspect, viewAspect)
                val ex = ep.x * w
                val ey = ep.y * h
                if (ex in 0f..w && ey in 0f..h) {
                    val isPrimary = bestEye != null && eye == bestEye
                    val ringColor = if (isPrimary) Tokens.Accent else Color.White.copy(alpha = 0.72f)
                    drawCircle(ringColor, if (isPrimary) eyeRadius else eyeRadius * 0.8f, Offset(ex, ey), style = Stroke(1.6.dp.toPx()))
                    drawLine(eyeColor, Offset(ex - eyeCross, ey), Offset(ex + eyeCross, ey), 1.dp.toPx())
                    drawLine(eyeColor, Offset(ex, ey - eyeCross), Offset(ex, ey + eyeCross), 1.dp.toPx())
                }
            }
        }
    }
}

/**
 * Isolated full-frame analysis mask overlay (zebra, focus peaking, false color).
 * Reuses a single Bitmap and IntArray buffer across frames for smooth 60fps rendering.
 * Peaking renders in crisp cyan-blue (#47B5FF) to match the Blackmagic reference style.
 */
@Composable
fun MonitoringMaskOverlay(
    snapshotFlow: StateFlow<MonitoringFrameSnapshot?>,
    config: MonitoringConfig,
    modifier: Modifier = Modifier,
) {
    if (!config.zebraEnabled && !config.focusPeakingEnabled && !config.falseColorEnabled) return
    val snap by snapshotFlow.collectAsState()
    val s = snap ?: return

    val w = s.width
    val h = s.height
    val bitmap = remember(w, h) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
    val pixels = remember(w, h) { IntArray(w * h) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    remember(s.frameSequence, config.zebraEnabled, config.focusPeakingEnabled, config.falseColorEnabled) {
        val count = w * h
        for (i in 0 until count) {
            val row = i / w
            val col = i % w
            pixels[i] = when {
                config.falseColorEnabled -> s.falseColorArgb[i]
                config.zebraEnabled && s.zebraMask[i].toInt() != 0 && ((row + col) and 3) < 2 -> 0xCCFFFFFF.toInt()
                config.focusPeakingEnabled && s.peakingMask[i].toInt() != 0 -> 0xFF47B5FF.toInt()
                else -> 0
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        s.frameSequence
    }

    Canvas(modifier) {
        drawImage(
            image = imageBitmap,
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        )
    }
}

/** Compact floating live scope dock (isolated recomposition, zero per-frame allocations). */
@Composable
fun ScopeDockOverlay(
    snapshotFlow: StateFlow<MonitoringFrameSnapshot?>,
    showHistogram: Boolean,
    showWaveform: Boolean,
    showParade: Boolean,
    showVectorscope: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!showHistogram && !showWaveform && !showParade && !showVectorscope) return
    val snap by snapshotFlow.collectAsState()
    val s = snap

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Tokens.PillBg)
            .border(0.5.dp, Tokens.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (s == null) {
            Text("Waiting for frames…", color = Tokens.Muted, fontSize = 10.sp)
        } else {
            if (showHistogram) HistogramMini(s, Modifier.size(width = 112.dp, height = 56.dp))
            if (showWaveform) WaveformMini(s, Modifier.size(width = 112.dp, height = 56.dp))
            if (showParade) ParadeMini(s, Modifier.size(width = 120.dp, height = 56.dp))
            if (showVectorscope) VectorscopeMini(s, Modifier.size(60.dp))
        }
    }
}

@Composable
private fun HistogramMini(s: MonitoringFrameSnapshot, modifier: Modifier) {
    Canvas(modifier.background(Color.Black.copy(alpha = 0.55f))) {
        val hist = s.histogram
        var maxVal = 1
        for (v in hist) if (v > maxVal) maxVal = v
        val step = size.width / 256f
        for (i in 0 until 256) {
            val h = (hist[i].toFloat() / maxVal) * size.height
            val color = when {
                i >= 250 -> Tokens.Record
                i <= 5 -> Tokens.Accent
                else -> Color.White.copy(alpha = 0.85f)
            }
            drawLine(color, Offset(i * step, size.height), Offset(i * step, size.height - h), step.coerceAtLeast(1f))
        }
    }
}

@Composable
private fun WaveformMini(s: MonitoringFrameSnapshot, modifier: Modifier) {
    val cols = s.waveformColumns
    val bins = s.waveformBins
    val bitmap = remember(cols, bins) { Bitmap.createBitmap(cols, bins, Bitmap.Config.ARGB_8888) }
    val pixels = remember(cols, bins) { IntArray(cols * bins) }
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    remember(s.frameSequence) {
        val wf = s.waveform
        var maxVal = 1
        for (v in wf) if (v > maxVal) maxVal = v
        for (c in 0 until cols) {
            for (b in 0 until bins) {
                val intensity = (wf[c * bins + b].toFloat() / maxVal * 255f).toInt().coerceIn(0, 255)
                val y = bins - 1 - b
                pixels[y * cols + c] = if (intensity > 4) (0xFF000000.toInt() or (intensity shl 16) or (intensity shl 8) or intensity) else 0x80000000.toInt()
            }
        }
        bitmap.setPixels(pixels, 0, cols, 0, 0, cols, bins)
        s.frameSequence
    }
    Canvas(modifier) {
        drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

@Composable
private fun ParadeMini(s: MonitoringFrameSnapshot, modifier: Modifier) {
    val cols = s.waveformColumns
    val bins = s.waveformBins
    val totalW = cols * 3
    val bitmap = remember(cols, bins) { Bitmap.createBitmap(totalW, bins, Bitmap.Config.ARGB_8888) }
    val pixels = remember(cols, bins) { IntArray(totalW * bins) }
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    remember(s.frameSequence) {
        pixels.fill(0x80000000.toInt())
        fun paint(src: IntArray, offsetX: Int, shift: Int) {
            var maxV = 1
            for (v in src) if (v > maxV) maxV = v
            for (c in 0 until cols) {
                for (b in 0 until bins) {
                    val v = (src[c * bins + b].toFloat() / maxV * 255f).toInt().coerceIn(0, 255)
                    if (v > 6) {
                        val y = bins - 1 - b
                        pixels[y * totalW + offsetX + c] = 0xFF000000.toInt() or (v shl shift)
                    }
                }
            }
        }
        paint(s.paradeR, 0, 16)
        paint(s.paradeG, cols, 8)
        paint(s.paradeB, cols * 2, 0)
        bitmap.setPixels(pixels, 0, totalW, 0, 0, totalW, bins)
        s.frameSequence
    }
    Canvas(modifier) {
        drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

@Composable
private fun VectorscopeMini(s: MonitoringFrameSnapshot, modifier: Modifier) {
    val n = 64
    val bitmap = remember { Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888) }
    val pixels = remember { IntArray(n * n) }
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    remember(s.frameSequence) {
        val vs = s.vectorscope
        var maxV = 1
        for (v in vs) if (v > maxV) maxV = v
        val len = minOf(vs.size, pixels.size)
        for (i in 0 until len) {
            val v = (vs[i].toFloat() / maxV * 255f).toInt().coerceIn(0, 255)
            pixels[i] = if (v > 4) (0xFF000000.toInt() or (v shl 8) or (v / 2)) else 0x80000000.toInt()
        }
        bitmap.setPixels(pixels, 0, n, 0, 0, n, n)
        s.frameSequence
    }
    Canvas(modifier) {
        drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        val r = size.minDimension / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Color.White.copy(alpha = 0.25f), r, c, style = Stroke(0.75.dp.toPx()))
        val rad = Math.toRadians(ColorScopeAnalyzer.SKIN_TONE_ANGLE_DEG.toDouble())
        drawLine(
            Tokens.Accent.copy(alpha = 0.5f),
            c,
            Offset(c.x + (cos(rad) * r).toFloat(), c.y - (sin(rad) * r).toFloat()),
            0.75.dp.toPx(),
        )
    }
}

/**
 * Dual sleek white horizontal audio level bars along the bottom of the viewfinder,
 * matching the Blackmagic reference screenshot exactly.
 */
@Composable
fun DualAudioBars(
    levelFlow: StateFlow<AudioLevelReading>,
    modifier: Modifier = Modifier,
) {
    val level by levelFlow.collectAsState()
    val rmsNorm = ((level.rmsDbfs + 60f) / 60f).coerceIn(0f, 1f)
    val peakNorm = ((level.peakDbfs + 60f) / 60f).coerceIn(0f, 1f)
    val barColor = when {
        level.clipping -> Tokens.Record
        level.mutedBySystem -> Tokens.Muted.copy(alpha = 0.4f)
        else -> Color.White.copy(alpha = 0.92f)
    }
    val trackColor = Color.White.copy(alpha = 0.14f)

    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val barH = 3.dp.toPx()
        val gap = 3.dp.toPx()
        // Top bar: peak / hold
        drawRect(trackColor, Offset(0f, 0f), Size(size.width, barH))
        drawRect(barColor, Offset(0f, 0f), Size(size.width * peakNorm.coerceAtLeast(0.02f), barH))
        // Bottom bar: RMS / live level
        val y2 = barH + gap
        drawRect(trackColor, Offset(0f, y2), Size(size.width, barH))
        drawRect(barColor, Offset(0f, y2), Size(size.width * rmsNorm.coerceAtLeast(0.01f), barH))
    }
}

/** Compact isolated audio level meter pill for use inside Audio drawer. */
@Composable
fun AudioMeterPill(
    levelFlow: StateFlow<AudioLevelReading>,
    modifier: Modifier = Modifier,
) {
    val level by levelFlow.collectAsState()
    val norm = ((level.rmsDbfs + 60f) / 60f).coerceIn(0f, 1f)
    val peakNorm = ((level.peakDbfs + 60f) / 60f).coerceIn(0f, 1f)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Tokens.PillBg)
            .border(0.5.dp, Tokens.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.width(96.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF2A2A2A))) {
            val fillColor = when {
                level.clipping -> Tokens.Record
                norm > 0.8f -> Tokens.Warn
                else -> Color.White
            }
            drawRect(fillColor, Offset.Zero, Size(size.width * norm, size.height))
            val px = size.width * peakNorm
            drawLine(Tokens.Accent, Offset(px, 0f), Offset(px, size.height), 1.5.dp.toPx())
        }
        Text(
            if (level.mutedBySystem) "MUTE" else if (level.clipping) "CLIP" else "%.0f dB".format(level.rmsDbfs),
            color = if (level.clipping || level.mutedBySystem) Tokens.Record else Tokens.Muted,
            fontSize = 10.sp,
        )
    }
}
