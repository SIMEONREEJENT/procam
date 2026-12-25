package com.example.procam.camera

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

enum class PhotoHdrMode(val label: String) {
    OFF("Off"),
    ULTRA_HDR("Ultra HDR"),
    EXTENSION_HDR("Device HDR"),
    SINGLE_FRAME("Tone Map"),
    BRACKET_3("3-Frame HDR");

    val isHardware: Boolean get() = this == ULTRA_HDR || this == EXTENSION_HDR

    companion object {
        fun supportedModes(lens: LensCapabilities?): List<PhotoHdrMode> = buildList {
            add(OFF)
            if (lens?.supportsUltraHdr == true) add(ULTRA_HDR)
            if (lens?.supportsExtensionHdr == true) add(EXTENSION_HDR)
            add(SINGLE_FRAME)
            add(BRACKET_3)
        }
    }
}

data class HdrToneParams(
    val shadowLift: Float = 0.25f,       // 0..1
    val highlightCompress: Float = 0.35f,// 0..1
    val whitePoint: Float = 1.35f,       // >= 1.0 (extended Reinhard)
    val saturationBoost: Float = 1.06f,  // subtle natural color preservation
    val blackPointAnchor: Int = 0,       // only > 0 when scene blacks are hazy/lifted
)

data class SceneDynamicRange(
    val p2: Int,
    val p50: Int,
    val p98: Int,
    val highContrast: Boolean,
)

/**
 * Pure Kotlin HDR image processing engine (zero external dependencies):
 * - Scene dynamic-range analysis from luma percentiles
 * - Single-frame shadow-lift + extended Reinhard highlight recovery tone mapping
 * - Real 3-frame Mertens-inspired exposure fusion (under / normal / over exposed frames)
 */
object HdrImageProcessor {
    /** Analyzes luma distribution from packed ARGB pixels to derive natural tone parameters. */
    fun analyzeScene(argb: IntArray): SceneDynamicRange {
        if (argb.isEmpty()) return SceneDynamicRange(0, 128, 255, false)
        val hist = IntArray(256)
        val step = max(1, argb.size / 16_384)
        var samples = 0
        var i = 0
        while (i < argb.size) {
            val p = argb[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val y = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
            hist[y]++
            samples++
            i += step
        }
        val p2 = percentile(hist, samples, 0.02f)
        val p50 = percentile(hist, samples, 0.50f)
        val p98 = percentile(hist, samples, 0.98f)
        val highContrast = (p98 - p2) > 190
        return SceneDynamicRange(p2, p50, p98, highContrast)
    }

    fun autoParams(range: SceneDynamicRange): HdrToneParams {
        // Keep shadow lift conservative on normal scenes so blacks stay deep instead of milky gray.
        val shadow = when {
            range.p2 < 10 && range.p50 < 90 -> 0.24f
            range.p2 < 16 && range.p50 < 110 -> 0.14f
            else -> 0.05f
        }
        val highlight = when {
            range.p98 > 248 -> 0.34f
            range.p98 > 236 -> 0.20f
            else -> 0.08f
        }
        // Only pull down the black point if the scene itself has lifted/hazy blacks.
        val blackAnchor = if (range.p2 > 18) (range.p2 - 6).coerceIn(0, 24) else 0
        return HdrToneParams(
            shadowLift = shadow,
            highlightCompress = highlight,
            whitePoint = 1.35f + highlight * 0.5f,
            saturationBoost = if (range.highContrast) 1.16f else 1.10f,
            blackPointAnchor = blackAnchor,
        )
    }

    /** Applies in-place HDR tone mapping with optional hazy-black anchoring, S-curve contrast, and rich saturation. */
    fun applyToneMap(argb: IntArray, params: HdrToneParams = HdrToneParams()) {
        if (argb.isEmpty()) return
        val blackAnchor = params.blackPointAnchor.coerceIn(0, 32).toFloat()
        val span = (255f - blackAnchor).coerceAtLeast(180f)

        val shadowGamma = (1.0 - params.shadowLift.coerceIn(0f, 1f) * 0.38).toFloat()
        val wpSq = (params.whitePoint.coerceAtLeast(1.0f)).let { it * it }
        val sat = params.saturationBoost.coerceIn(0.85f, 1.45f)
        val hiWeight = (params.highlightCompress.coerceIn(0f, 1f) * 0.58f).coerceIn(0f, 0.7f)

        // Precompute 256-entry luminance curve LUT: optional black anchor -> shadow lift -> highlight shoulder -> subtle S-curve.
        val lut = FloatArray(256)
        for (i in 0 until 256) {
            val anchored = ((i - blackAnchor) / span).coerceIn(0f, 1f)
            val lifted = anchored.pow(shadowGamma)
            val reinhard = (lifted * (1f + lifted / wpSq)) / (1f + lifted)
            val tone = lifted * (1f - hiWeight) + reinhard * hiWeight
            val sCurve = tone * tone * (3f - 2f * tone)
            val blended = tone * 0.82f + sCurve * 0.18f
            lut[i] = blended.coerceIn(0f, 1f)
        }

        applyLumaLutWithVibrance(argb, lut, sat)
    }

    /**
     * Gentle finishing pass AFTER multi-frame exposure fusion.
     * Avoids double-lifting shadows or double-compressing highlights: instead restores true black
     * point, crisp S-curve contrast, and natural color richness.
     */
    fun finishAfterFusion(argb: IntArray, contrast: Float = 0.34f, saturation: Float = 1.14f) {
        if (argb.isEmpty()) return
        val range = analyzeScene(argb)
        val lo = (range.p2 - 2).coerceIn(0, 42).toFloat()
        val hi = (range.p98 + 2).coerceIn(210, 255).toFloat()
        val span = (hi - lo).coerceAtLeast(150f)
        val cMix = contrast.coerceIn(0f, 0.75f)
        val lut = FloatArray(256)
        for (i in 0 until 256) {
            val norm = ((i - lo) / span).coerceIn(0f, 1f)
            val sCurve = norm * norm * (3f - 2f * norm)
            lut[i] = (norm * (1f - cMix) + sCurve * cMix).coerceIn(0f, 1f)
        }
        applyLumaLutWithVibrance(argb, lut, saturation.coerceIn(0.9f, 1.4f))
    }

    private fun applyLumaLutWithVibrance(argb: IntArray, lut: FloatArray, sat: Float) {
        for (i in argb.indices) {
            val p = argb[i]
            val a = p and 0xFF000000.toInt()
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
            if (lum == 0) continue

            val newLum = lut[lum] * 255f
            val scale = newLum / lum.toFloat()

            // Clamp ratio smoothly so bright pixels don't clip and wash to pastel.
            val safeScale = scale.coerceIn(0.45f, 1.85f)
            var rf = r * safeScale
            var gf = g * safeScale
            var bf = b * safeScale

            // Mild vibrance-weighted saturation boost: lifts muted tones more than already vivid ones.
            val maxC = max(rf, max(gf, bf))
            val minC = minOf(rf, minOf(gf, bf))
            val curSat = if (maxC > 1f) (maxC - minC) / maxC else 0f
            val dynSat = 1f + (sat - 1f) * (1f - curSat * 0.55f)

            rf = newLum + (rf - newLum) * dynSat
            gf = newLum + (gf - newLum) * dynSat
            bf = newLum + (bf - newLum) * dynSat

            val ri = rf.toInt().coerceIn(0, 255)
            val gi = gf.toInt().coerceIn(0, 255)
            val bi = bf.toInt().coerceIn(0, 255)
            argb[i] = a or (ri shl 16) or (gi shl 8) or bi
        }
    }

    /**
     * Fuses 2 or more exposure-bracketed ARGB frames of identical dimensions using
     * Mertens-style well-exposedness + local contrast weighting.
     */
    fun fuseExposures(frames: List<IntArray>): IntArray {
        require(frames.isNotEmpty()) { "At least one frame is required" }
        if (frames.size == 1) return frames[0].copyOf()
        val n = frames[0].size
        require(frames.all { it.size == n }) { "All frames must have identical pixel counts" }

        val out = IntArray(n)
        val sigmaSq2 = 2.0 * 0.24 * 0.24 // slightly wider Gaussian preserves natural contrast

        for (i in 0 until n) {
            var wSum = 0.0
            var rAcc = 0.0
            var gAcc = 0.0
            var bAcc = 0.0
            for (f in frames) {
                val p = f[i]
                val r = ((p shr 16) and 0xFF) / 255.0
                val g = ((p shr 8) and 0xFF) / 255.0
                val b = (p and 0xFF) / 255.0
                val luma = 0.299 * r + 0.587 * g + 0.114 * b

                // Favor well-exposed pixels while slightly preferring richer saturation.
                val d = luma - 0.48
                val exposed = exp(-(d * d) / sigmaSq2)
                val sat = abs(r - luma) + abs(g - luma) + abs(b - luma)
                val w = exposed * (0.72 + 0.28 * sat) + 1e-4

                wSum += w
                rAcc += r * w
                gAcc += g * w
                bAcc += b * w
            }
            val inv = 1.0 / wSum
            val ri = (rAcc * inv * 255.0).toInt().coerceIn(0, 255)
            val gi = (gAcc * inv * 255.0).toInt().coerceIn(0, 255)
            val bi = (bAcc * inv * 255.0).toInt().coerceIn(0, 255)
            out[i] = 0xFF000000.toInt() or (ri shl 16) or (gi shl 8) or bi
        }
        return out
    }

    private fun percentile(hist: IntArray, total: Int, p: Float): Int {
        if (total <= 0) return 0
        val target = (total * p).toInt().coerceIn(1, total)
        var acc = 0
        for (i in 0 until 256) {
            acc += hist[i]
            if (acc >= target) return i
        }
        return 255
    }
}
