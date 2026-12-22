package com.example.procam.camera

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class BlurMode(val label: String) {
    OFF("Off"),
    PORTRAIT("Portrait"),
    CINEMATIC("Cinema"),
}

data class BlurAperturePreset(val label: String, val fStop: Float, val strength: Float)

data class DepthBlurConfig(
    val mode: BlurMode = BlurMode.OFF,
    val strength: Float = 0.65f,
    val focalX: Float = 0.5f,
    val focalY: Float = 0.42f,
    val focusRadius: Float = 0.24f,
    val edgeSoftness: Float = 0.28f,
    val highlightBoost: Float = 0.35f,
    val bakeIntoVideo: Boolean = true,
    val preferDeviceBokeh: Boolean = true,
) {
    val isActive: Boolean get() = mode != BlurMode.OFF && strength > 0.01f

    val isRealTimeGpuActive: Boolean
        get() = (mode == BlurMode.CINEMATIC || mode == BlurMode.PORTRAIT) && strength > 0.01f

    val anamorphicAspect: Float
        get() = if (mode == BlurMode.CINEMATIC) 0.68f else 1.0f

    fun fStop(): Float = DepthBlurMath.fStopForStrength(strength)

    fun fStopLabel(): String {
        val f = fStop()
        return if (f >= 10f) "f/${f.toInt()}" else "f/${"%.1f".format(f)}"
    }

    fun sanitized(): DepthBlurConfig = copy(
        strength = strength.coerceIn(0f, 1f),
        focalX = focalX.coerceIn(0.05f, 0.95f),
        focalY = focalY.coerceIn(0.05f, 0.95f),
        focusRadius = focusRadius.coerceIn(0.10f, 0.50f),
        edgeSoftness = edgeSoftness.coerceIn(0.08f, 0.55f),
        highlightBoost = highlightBoost.coerceIn(0f, 1f),
    )

    companion object {
        val APERTURE_PRESETS = listOf(
            BlurAperturePreset("f/1.4", 1.4f, 1.00f),
            BlurAperturePreset("f/2.0", 2.0f, 0.80f),
            BlurAperturePreset("f/2.8", 2.8f, 0.60f),
            BlurAperturePreset("f/4.0", 4.0f, 0.42f),
            BlurAperturePreset("f/5.6", 5.6f, 0.25f),
            BlurAperturePreset("f/8", 8.0f, 0.12f),
        )
    }
}

/**
 * Pure-Kotlin depth/bokeh blur math & CPU-optimized post-processing engine.
 * - Uses logarithmic virtual aperture mapping (f/16 <-> f/1.4).
 * - Half-resolution 2-pass sliding-window separable blur runs in O(W*H) independent of radius,
 *   keeping RAM and CPU heat low while producing creamy Gaussian-like bokeh.
 * - Luminance-guided edge preservation near the focus transition prevents harsh circular halos.
 */
object DepthBlurMath {
    private const val MIN_FSTOP = 1.4f
    private const val MAX_FSTOP = 16.0f

    fun fStopForStrength(strength: Float): Float {
        val s = strength.coerceIn(0f, 1f)
        // Log-space interpolation: s=0 -> f/16, s=1 -> f/1.4
        val logMin = ln(MIN_FSTOP.toDouble())
        val logMax = ln(MAX_FSTOP.toDouble())
        return kotlin.math.exp(logMax + (logMin - logMax) * s.toDouble()).toFloat()
    }

    fun strengthForFStop(fStop: Float): Float {
        val f = fStop.coerceIn(MIN_FSTOP, MAX_FSTOP)
        val logMin = ln(MIN_FSTOP.toDouble())
        val logMax = ln(MAX_FSTOP.toDouble())
        return ((logMax - ln(f.toDouble())) / (logMax - logMin)).toFloat().coerceIn(0f, 1f)
    }

    /** Normalized blur weight (0 = sharp subject, 1 = full background bokeh). */
    fun computeBlurWeight(
        nx: Float,
        ny: Float,
        config: DepthBlurConfig,
        aspectRatio: Float = 1f,
    ): Float {
        if (!config.isActive) return 0f
        val ar = aspectRatio.coerceIn(0.4f, 2.5f)
        // Portrait favors a taller head-and-shoulders ellipse; Cinema uses a wider horizontal oval.
        val xScale = if (config.mode == BlurMode.CINEMATIC) 0.85f else 1.15f
        val yScale = if (config.mode == BlurMode.CINEMATIC) 1.12f else 0.78f
        val dx = (nx - config.focalX) * ar * xScale
        val dy = (ny - config.focalY) * yScale
        val dist = sqrt(dx * dx + dy * dy)
        return smoothstep(config.focusRadius, config.focusRadius + config.edgeSoftness, dist) *
            config.strength.coerceIn(0f, 1f)
    }

    /**
     * Applies CPU-optimized portrait/cinematic bokeh blur in place to packed ARGB pixels.
     * Downsamples to half resolution for the blur pass (~4x faster & less RAM), applies specular
     * highlight boost, runs two O(N) sliding-window separable box passes, then composites with
     * edge-aware luma preservation around the focal subject.
     */
    fun applyPortraitBokehCpu(
        argb: IntArray,
        width: Int,
        height: Int,
        config: DepthBlurConfig,
    ) {
        val cfg = config.sanitized()
        if (!cfg.isActive || width < 4 || height < 4 || argb.size < width * height) return

        val hw = (width / 2).coerceAtLeast(2)
        val hh = (height / 2).coerceAtLeast(2)
        val halfCount = hw * hh

        val rBuf = FloatArray(halfCount)
        val gBuf = FloatArray(halfCount)
        val bBuf = FloatArray(halfCount)
        val tmpR = FloatArray(halfCount)
        val tmpG = FloatArray(halfCount)
        val tmpB = FloatArray(halfCount)

        // 1. Half-resolution box downsample + specular highlight boost for creamy bokeh discs.
        val boostAmt = cfg.highlightBoost * 0.85f
        for (hy in 0 until hh) {
            val sy0 = (hy * 2).coerceAtMost(height - 1)
            val sy1 = (sy0 + 1).coerceAtMost(height - 1)
            val outRow = hy * hw
            for (hx in 0 until hw) {
                val sx0 = (hx * 2).coerceAtMost(width - 1)
                val sx1 = (sx0 + 1).coerceAtMost(width - 1)
                val p0 = argb[sy0 * width + sx0]
                val p1 = argb[sy0 * width + sx1]
                val p2 = argb[sy1 * width + sx0]
                val p3 = argb[sy1 * width + sx1]

                var r = (((p0 shr 16) and 0xFF) + ((p1 shr 16) and 0xFF) + ((p2 shr 16) and 0xFF) + ((p3 shr 16) and 0xFF)) * 0.25f
                var g = (((p0 shr 8) and 0xFF) + ((p1 shr 8) and 0xFF) + ((p2 shr 8) and 0xFF) + ((p3 shr 8) and 0xFF)) * 0.25f
                var b = ((p0 and 0xFF) + (p1 and 0xFF) + (p2 and 0xFF) + (p3 and 0xFF)) * 0.25f

                if (boostAmt > 0.01f) {
                    val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                    if (lum > 0.72f) {
                        val extra = ((lum - 0.72f) / 0.28f).pow(1.6f) * boostAmt * 110f
                        val scale = ((lum * 255f + extra) / (lum * 255f).coerceAtLeast(1f)).coerceAtMost(1.75f)
                        r *= scale
                        g *= scale
                        b *= scale
                    }
                }
                val idx = outRow + hx
                rBuf[idx] = r
                gBuf[idx] = g
                bBuf[idx] = b
            }
        }

        // 2. Two separable sliding-window box passes (approximates Gaussian/disc bokeh smoothly).
        val baseDim = min(hw, hh).toFloat()
        val radiusX = (baseDim * 0.030f * cfg.strength).toInt().coerceIn(2, 26)
        val radiusY = (radiusX * cfg.anamorphicAspect).toInt().coerceIn(2, 26)
        repeat(2) {
            boxBlurHorizontal(rBuf, tmpR, hw, hh, radiusX)
            boxBlurVertical(tmpR, rBuf, hw, hh, radiusY)
            boxBlurHorizontal(gBuf, tmpG, hw, hh, radiusX)
            boxBlurVertical(tmpG, gBuf, hw, hh, radiusY)
            boxBlurHorizontal(bBuf, tmpB, hw, hh, radiusX)
            boxBlurVertical(tmpB, bBuf, hw, hh, radiusY)
        }

        // 3. Measure focal-zone reference luma for lightweight edge-aware subject protection.
        val focalPx = (cfg.focalX * (width - 1)).toInt().coerceIn(0, width - 1)
        val focalPy = (cfg.focalY * (height - 1)).toInt().coerceIn(0, height - 1)
        val fp = argb[focalPy * width + focalPx]
        val focalLuma = (77 * ((fp shr 16) and 0xFF) + 150 * ((fp shr 8) and 0xFF) + 29 * (fp and 0xFF)) shr 8

        val aspect = width.toFloat() / height.toFloat()

        // 4. Composite full-res sharp frame with bilinear-sampled blurred background.
        for (y in 0 until height) {
            val ny = y.toFloat() / (height - 1).coerceAtLeast(1)
            val rowOff = y * width
            val hfy = (y * 0.5f).coerceIn(0f, (hh - 1).toFloat())
            val hy0 = hfy.toInt()
            val hy1 = min(hy0 + 1, hh - 1)
            val wy = hfy - hy0
            val iwy = 1f - wy

            for (x in 0 until width) {
                val nx = x.toFloat() / (width - 1).coerceAtLeast(1)
                var w = computeBlurWeight(nx, ny, cfg, aspect)
                if (w <= 0.005f) continue

                val idx = rowOff + x
                val sp = argb[idx]
                val a = sp and 0xFF000000.toInt()
                val sr = (sp shr 16) and 0xFF
                val sg = (sp shr 8) and 0xFF
                val sb = sp and 0xFF

                // Slight edge-aware holdback inside transition feather when pixel luma matches subject.
                if (w in 0.05f..0.75f) {
                    val sLum = (77 * sr + 150 * sg + 29 * sb) shr 8
                    val diff = abs(sLum - focalLuma)
                    if (diff < 36) {
                        val hold = 1f - (diff / 36f)
                        w *= (1f - hold * 0.25f)
                    }
                }

                val hfx = (x * 0.5f).coerceIn(0f, (hw - 1).toFloat())
                val hx0 = hfx.toInt()
                val hx1 = min(hx0 + 1, hw - 1)
                val wx = hfx - hx0
                val iwx = 1f - wx

                val i00 = hy0 * hw + hx0
                val i10 = hy0 * hw + hx1
                val i01 = hy1 * hw + hx0
                val i11 = hy1 * hw + hx1

                val br = (rBuf[i00] * iwx + rBuf[i10] * wx) * iwy + (rBuf[i01] * iwx + rBuf[i11] * wx) * wy
                val bg = (gBuf[i00] * iwx + gBuf[i10] * wx) * iwy + (gBuf[i01] * iwx + gBuf[i11] * wx) * wy
                val bb = (bBuf[i00] * iwx + bBuf[i10] * wx) * iwy + (bBuf[i01] * iwx + bBuf[i11] * wx) * wy

                val invW = 1f - w
                val outR = (sr * invW + br * w).toInt().coerceIn(0, 255)
                val outG = (sg * invW + bg * w).toInt().coerceIn(0, 255)
                val outB = (sb * invW + bb * w).toInt().coerceIn(0, 255)
                argb[idx] = a or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private fun boxBlurHorizontal(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int) {
        val norm = 1f / (radius * 2 + 1)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (k in -radius..radius) {
                sum += src[row + k.coerceIn(0, w - 1)]
            }
            dst[row] = sum * norm
            for (x in 1 until w) {
                val addIdx = min(x + radius, w - 1)
                val remIdx = max(x - radius - 1, 0)
                sum += src[row + addIdx] - src[row + remIdx]
                dst[row + x] = sum * norm
            }
        }
    }

    private fun boxBlurVertical(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int) {
        val norm = 1f / (radius * 2 + 1)
        for (x in 0 until w) {
            var sum = 0f
            for (k in -radius..radius) {
                sum += src[k.coerceIn(0, h - 1) * w + x]
            }
            dst[x] = sum * norm
            for (y in 1 until h) {
                val addRow = min(y + radius, h - 1) * w
                val remRow = max(y - radius - 1, 0) * w
                sum += src[addRow + x] - src[remRow + x]
                dst[y * w + x] = sum * norm
            }
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val span = (edge1 - edge0).coerceAtLeast(1e-4f)
        val t = ((x - edge0) / span).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
