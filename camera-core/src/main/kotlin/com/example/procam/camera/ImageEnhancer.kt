package com.example.procam.camera

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class NoiseReductionSetting(val label: String) {
    AUTO("Auto"),
    OFF("Off"),
    FAST("Fast"),
    HIGH_QUALITY("HQ"),
    MINIMAL("Minimal"),
    ZSL("ZSL"),
}

enum class EdgeModeSetting(val label: String) {
    AUTO("Auto"),
    OFF("Off"),
    FAST("Fast"),
    HIGH_QUALITY("HQ"),
    ZSL("ZSL"),
}

enum class EnhancePreset(
    val label: String,
    val denoise: Float,
    val sharpen: Float,
    val clarity: Float,
    val contrast: Float,
    val vibrance: Float,
    val microTone: Boolean,
) {
    OFF("Off", 0f, 0f, 0f, 0f, 0f, false),
    NATURAL("Natural", 0.22f, 0.28f, 0.20f, 0.22f, 0.22f, true),
    CRISP("Vivid", 0.16f, 0.48f, 0.34f, 0.38f, 0.42f, true),
    LOW_LIGHT("Low Light", 0.70f, 0.30f, 0.16f, 0.20f, 0.18f, true),
}

data class ImageEnhanceConfig(
    val denoise: Float = 0f,
    val sharpen: Float = 0f,
    val clarity: Float = 0f,
    val contrast: Float = 0f,
    val vibrance: Float = 0f,
    val microToneBalance: Boolean = false,
    val faceAware: Boolean = true,
) {
    val isActive: Boolean
        get() = denoise > 0.01f || sharpen > 0.01f || clarity > 0.01f ||
            contrast > 0.01f || vibrance > 0.01f || microToneBalance

    fun sanitized(): ImageEnhanceConfig = copy(
        denoise = denoise.coerceIn(0f, 1f),
        sharpen = sharpen.coerceIn(0f, 1f),
        clarity = clarity.coerceIn(0f, 1f),
        contrast = contrast.coerceIn(0f, 1f),
        vibrance = vibrance.coerceIn(0f, 1f),
    )

    companion object {
        fun fromPreset(preset: EnhancePreset): ImageEnhanceConfig = ImageEnhanceConfig(
            denoise = preset.denoise,
            sharpen = preset.sharpen,
            clarity = preset.clarity,
            contrast = preset.contrast,
            vibrance = preset.vibrance,
            microToneBalance = preset.microTone,
        )
    }
}

/**
 * Pure-Kotlin, CPU-optimized post-capture image quality engine:
 * 1. Optional gentle micro-tone balance (auto 1%–99% dynamic range polish with soft highlight roll-off).
 * 2. Separate chroma (Cb/Cr) smoothing + edge-preserving bilateral luma denoise (keeps fine grain & detail).
 * 3. Subtle local contrast / micro-clarity via a fast half-res separable blur.
 * 4. Halo-safe unsharp mask with noise-coring threshold and optional face/eye weighting
 *    (avoids oversharpening broad skin while keeping eyes crisp).
 */
object ImageEnhancer {
    fun enhance(
        argb: IntArray,
        width: Int,
        height: Int,
        config: ImageEnhanceConfig,
        faces: List<DetectedFace> = emptyList(),
    ) {
        val cfg = config.sanitized()
        if (!cfg.isActive || width < 4 || height < 4 || argb.size < width * height) return

        val count = width * height
        val yPlane = FloatArray(count)
        val cbPlane = FloatArray(count)
        val crPlane = FloatArray(count)

        // Convert packed ARGB -> float YCbCr (Rec.601 full range).
        for (i in 0 until count) {
            val p = argb[i]
            val r = ((p shr 16) and 0xFF).toFloat()
            val g = ((p shr 8) and 0xFF).toFloat()
            val b = (p and 0xFF).toFloat()
            yPlane[i] = 0.299f * r + 0.587f * g + 0.114f * b
            cbPlane[i] = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
            crPlane[i] = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
        }

        // 1. Optional subtle micro-tone balance (gentle black/white point polish).
        if (cfg.microToneBalance) {
            applyMicroToneBalance(yPlane)
        }

        // 2. Chroma denoise + edge-preserving bilateral luma denoise.
        val yWork = if (cfg.denoise > 0.01f) {
            val outY = yPlane.copyOf()
            val outCb = cbPlane.copyOf()
            val outCr = crPlane.copyOf()
            val chromaMix = (cfg.denoise * 0.85f).coerceIn(0f, 0.9f)
            val lumaMix = (cfg.denoise * 0.60f).coerceIn(0f, 0.7f)
            val edgeThresh = 14f + cfg.denoise * 24f

            for (y in 1 until height - 1) {
                val row = y * width
                for (x in 1 until width - 1) {
                    val idx = row + x
                    val yc = yPlane[idx]
                    val cbc = cbPlane[idx]
                    val crc = crPlane[idx]

                    var yAcc = yc * 2f
                    var yW = 2f
                    var cbAcc = cbc * 2f
                    var crAcc = crc * 2f
                    var cW = 2f

                    // 4-connected cross neighbors for high speed + crisp diagonal preservation.
                    val neighbors = intArrayOf(idx - 1, idx + 1, idx - width, idx + width)
                    for (n in neighbors) {
                        val dy = abs(yPlane[n] - yc)
                        if (dy < edgeThresh) {
                            val w = 1f - (dy / edgeThresh)
                            yAcc += yPlane[n] * w
                            yW += w
                            cbAcc += cbPlane[n] * w
                            crAcc += crPlane[n] * w
                            cW += w
                        } else {
                            // Still apply mild chroma smoothing unless across a huge boundary.
                            val cw = if (dy < edgeThresh * 2f) 0.35f else 0.05f
                            cbAcc += cbPlane[n] * cw
                            crAcc += crPlane[n] * cw
                            cW += cw
                        }
                    }

                    val denoisedY = yAcc / yW
                    outY[idx] = yc + (denoisedY - yc) * lumaMix
                    outCb[idx] = cbc + (cbAcc / cW - cbc) * chromaMix
                    outCr[idx] = crc + (crAcc / cW - crc) * chromaMix
                }
            }
            System.arraycopy(outCb, 0, cbPlane, 0, count)
            System.arraycopy(outCr, 0, crPlane, 0, count)
            outY
        } else {
            yPlane
        }

        // 3. Optional local contrast / micro-clarity via fast half-res separable blur.
        val yClarified = if (cfg.clarity > 0.01f) {
            val out = yWork.copyOf()
            val hw = (width / 2).coerceAtLeast(2)
            val hh = (height / 2).coerceAtLeast(2)
            val low = FloatArray(hw * hh)
            val tmp = FloatArray(hw * hh)
            for (hy in 0 until hh) {
                val sy = (hy * 2).coerceAtMost(height - 1) * width
                for (hx in 0 until hw) {
                    low[hy * hw + hx] = yWork[sy + (hx * 2).coerceAtMost(width - 1)]
                }
            }
            val rad = (min(hw, hh) * 0.025f).toInt().coerceIn(2, 12)
            boxBlurH(low, tmp, hw, hh, rad)
            boxBlurV(tmp, low, hw, hh, rad)

            val strength = cfg.clarity * 0.55f
            for (y in 0 until height) {
                val hy = (y / 2).coerceAtMost(hh - 1) * hw
                val row = y * width
                for (x in 0 until width) {
                    val idx = row + x
                    val orig = yWork[idx]
                    val localAvg = low[hy + (x / 2).coerceAtMost(hw - 1)]
                    // Midtone bell weight avoids boosting clipped highlights or noisy deep shadows.
                    val midWeight = 1f - abs((orig / 127.5f) - 1f).coerceIn(0f, 1f)
                    val detail = (orig - localAvg).coerceIn(-36f, 36f)
                    out[idx] = (orig + detail * strength * (0.35f + 0.65f * midWeight)).coerceIn(0f, 255f)
                }
            }
            out
        } else {
            yWork
        }

        // 4. Halo-safe unsharp mask sharpening with optional face/eye awareness.
        val useFaceWeight = cfg.faceAware && faces.isNotEmpty()
        val yFinal = if (cfg.sharpen > 0.01f) {
            val out = yClarified.copyOf()
            val amount = cfg.sharpen * 1.15f
            val coringThreshold = 3.5f + cfg.denoise * 4.0f
            val maxBoost = 24f + cfg.sharpen * 18f

            for (y in 1 until height - 1) {
                val ny = y.toFloat() / (height - 1).coerceAtLeast(1)
                val row = y * width
                for (x in 1 until width - 1) {
                    val idx = row + x
                    val yc = yClarified[idx]
                    val blur = (yClarified[idx - 1] + yClarified[idx + 1] + yClarified[idx - width] + yClarified[idx + width]) * 0.25f
                    val high = yc - blur
                    if (abs(high) < coringThreshold) continue

                    var w = 1f
                    if (useFaceWeight) {
                        val nx = x.toFloat() / (width - 1).coerceAtLeast(1)
                        w = faceSharpenWeight(nx, ny, faces)
                    }
                    val delta = (high * amount * w).coerceIn(-maxBoost, maxBoost)
                    out[idx] = (yc + delta).coerceIn(0f, 255f)
                }
            }
            out
        } else {
            yClarified
        }

        // 4b. Optional filmic S-curve contrast on luma.
        if (cfg.contrast > 0.01f) {
            val cMix = cfg.contrast * 0.60f
            for (i in 0 until count) {
                val n = (yFinal[i] / 255f).coerceIn(0f, 1f)
                val s = n * n * (3f - 2f * n)
                yFinal[i] = ((n * (1f - cMix) + s * cMix) * 255f).coerceIn(0f, 255f)
            }
        }

        // Convert YCbCr -> packed ARGB in place, with optional skin-tone-safe vibrance boost.
        val vibAmt = cfg.vibrance * 0.72f
        for (i in 0 until count) {
            val a = argb[i] and 0xFF000000.toInt()
            val yy = yFinal[i]
            var cb = cbPlane[i] - 128f
            var cr = crPlane[i] - 128f
            if (vibAmt > 0.005f) {
                val chroma = hypot(cb.toDouble(), cr.toDouble()).toFloat()
                val satNorm = (chroma / 110f).coerceIn(0f, 1f)
                // Boost muted tones more than saturated ones; protect warm skin-tone hue quadrant (cr > 0, cb < 0).
                val skinGuard = if (cr > 6f && cb < -4f && chroma < 55f) 0.45f else 1f
                val boost = 1f + vibAmt * (1f - satNorm * 0.65f) * skinGuard
                cb *= boost
                cr *= boost
            }
            val r = (yy + 1.402f * cr).toInt().coerceIn(0, 255)
            val g = (yy - 0.344136f * cb - 0.714136f * cr).toInt().coerceIn(0, 255)
            val b = (yy + 1.772f * cb).toInt().coerceIn(0, 255)
            argb[i] = a or (r shl 16) or (g shl 8) or b
        }
    }

    private fun faceSharpenWeight(nx: Float, ny: Float, faces: List<DetectedFace>): Float {
        for (f in faces) {
            if (nx in f.bounds.left..f.bounds.right && ny in f.bounds.top..f.bounds.bottom) {
                val eyeRadius = max(f.bounds.width, f.bounds.height) * 0.14f
                val nearLeft = f.leftEye?.let { hypot(nx - it.x, ny - it.y) <= eyeRadius } == true
                val nearRight = f.rightEye?.let { hypot(nx - it.x, ny - it.y) <= eyeRadius } == true
                // Keep eyes ultra crisp, soften broad skin sharpening gently.
                return if (nearLeft || nearRight) 1.25f else 0.50f
            }
        }
        return 1f
    }

    private fun applyMicroToneBalance(yPlane: FloatArray) {
        val hist = IntArray(256)
        val step = max(1, yPlane.size / 16_384)
        var samples = 0
        var i = 0
        while (i < yPlane.size) {
            hist[yPlane[i].toInt().coerceIn(0, 255)]++
            samples++
            i += step
        }
        if (samples <= 0) return
        // Anchor true black point cleanly up to ~36 so hazy/washed shadows regain depth without crushing.
        val lo = percentile(hist, samples, 0.01f).toFloat().coerceAtMost(36f)
        val hi = percentile(hist, samples, 0.99f).toFloat().coerceAtLeast(218f)
        val span = (hi - lo).coerceAtLeast(165f)
        val mix = 0.45f
        for (idx in yPlane.indices) {
            val orig = yPlane[idx]
            val stretched = ((orig - lo) / span * 255f).coerceIn(0f, 255f)
            yPlane[idx] = orig + (stretched - orig) * mix
        }
    }

    private fun percentile(hist: IntArray, total: Int, p: Float): Int {
        val target = (total * p).toInt().coerceIn(1, total)
        var acc = 0
        for (i in 0 until 256) {
            acc += hist[i]
            if (acc >= target) return i
        }
        return 255
    }

    private fun boxBlurH(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int) {
        val norm = 1f / (radius * 2 + 1)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (k in -radius..radius) sum += src[row + k.coerceIn(0, w - 1)]
            dst[row] = sum * norm
            for (x in 1 until w) {
                sum += src[row + min(x + radius, w - 1)] - src[row + max(x - radius - 1, 0)]
                dst[row + x] = sum * norm
            }
        }
    }

    private fun boxBlurV(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int) {
        val norm = 1f / (radius * 2 + 1)
        for (x in 0 until w) {
            var sum = 0f
            for (k in -radius..radius) sum += src[k.coerceIn(0, h - 1) * w + x]
            dst[x] = sum * norm
            for (y in 1 until h) {
                sum += src[min(y + radius, h - 1) * w + x] - src[max(y - radius - 1, 0) * w + x]
                dst[y * w + x] = sum * norm
            }
        }
    }
}
