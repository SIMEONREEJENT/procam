package com.example.procam.camera

import kotlin.math.ln
import kotlin.math.pow

data class RgbGains(
    val red: Float,
    val greenEven: Float,
    val greenOdd: Float,
    val blue: Float,
)

/** Converts correlated color temperature (Kelvin) + green/magenta tint into RGGB channel gains. */
object WhiteBalanceKelvinMath {
    const val MIN_KELVIN = 2000
    const val MAX_KELVIN = 10000
    const val MIN_TINT = -100f
    const val MAX_TINT = 100f

    fun gainsFor(kelvin: Int, tint: Float = 0f): RgbGains {
        val k = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN) / 100.0
        val r: Double
        val g: Double
        val b: Double

        if (k <= 66.0) {
            r = 255.0
            g = (99.4708025861 * ln(k) - 161.1195681661).coerceIn(0.0, 255.0)
            b = if (k <= 19.0) 0.0 else (138.5177312231 * ln(k - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
        } else {
            r = (329.698727446 * (k - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
            g = (288.1221695283 * (k - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
            b = 255.0
        }

        // Convert emitted RGB target to inverse compensation gains normalized around green.
        val rn = (r / 255.0).coerceAtLeast(0.05)
        val gn = (g / 255.0).coerceAtLeast(0.05)
        val bn = (b / 255.0).coerceAtLeast(0.05)

        val rawR = (gn / rn).toFloat()
        val rawB = (gn / bn).toFloat()

        // Tint: negative shifts greener, positive shifts magenta (reduces green gain slightly).
        val t = tint.coerceIn(MIN_TINT, MAX_TINT) / 100f
        val greenGain = (1.0f - t * 0.25f).coerceIn(0.5f, 1.5f)
        val redGain = (rawR * (1.0f + t * 0.10f)).coerceIn(0.5f, 4.0f)
        val blueGain = (rawB * (1.0f + t * 0.10f)).coerceIn(0.5f, 4.0f)

        return RgbGains(red = redGain, greenEven = greenGain, greenOdd = greenGain, blue = blueGain)
    }

    /**
     * Scales raw Bayer RGGB gains around a captured sensor AUTO reference (normalized so green ≈ 1.0)
     * and applies Kelvin/tint ratios relative to 5600K daylight so moving the slider stays natural
     * instead of jumping green on sensors whose native daylight gains are e.g. (2.0, 1.0, 1.0, 1.7).
     */
    fun combineWithReference(
        kelvin: Int,
        tint: Float = 0f,
        referenceGains: RgbGains? = null,
    ): RgbGains {
        val target = gainsFor(kelvin, tint)
        val neutral = gainsFor(5600, 0f)
        val ref = referenceGains?.takeIf { isValid(it) } ?: return target

        val refG = ((ref.greenEven + ref.greenOdd) * 0.5f).coerceAtLeast(0.25f)
        val nr = (ref.red / refG).coerceIn(0.5f, 4.0f)
        val nb = (ref.blue / refG).coerceIn(0.5f, 4.0f)

        val multR = (target.red / neutral.red.coerceAtLeast(0.05f))
        val multB = (target.blue / neutral.blue.coerceAtLeast(0.05f))
        val multG = (target.greenEven / neutral.greenEven.coerceAtLeast(0.05f))

        return RgbGains(
            red = (nr * multR).coerceIn(0.5f, 4.0f),
            greenEven = multG.coerceIn(0.5f, 2.0f),
            greenOdd = multG.coerceIn(0.5f, 2.0f),
            blue = (nb * multB).coerceIn(0.5f, 4.0f),
        )
    }

    fun isValid(gains: RgbGains): Boolean =
        gains.red.isFinite() && gains.red > 0.1f &&
            gains.greenEven.isFinite() && gains.greenEven > 0.1f &&
            gains.greenOdd.isFinite() && gains.greenOdd > 0.1f &&
            gains.blue.isFinite() && gains.blue > 0.1f
}

enum class ShutterAnglePreset(val label: String, val degrees: Float) {
    DEG_45("45°", 45f),
    DEG_90("90°", 90f),
    DEG_180("180°", 180f),
    DEG_270("270°", 270f),
    DEG_360("360°", 360f),
}

/** Smooth A-to-B focus pull ramp engine (diopters). */
class FocusPullController {
    var markA: Float? = null
        private set
    var markB: Float? = null
        private set
    var pulling: Boolean = false
        private set

    private var startDiopters = 0f
    private var endDiopters = 0f
    private var startTimeMs = 0L
    private var durationMs = 1000L

    fun setMarkA(diopters: Float) { markA = diopters }
    fun setMarkB(diopters: Float) { markB = diopters }
    fun clearMarks() { markA = null; markB = null; pulling = false }

    fun startPull(fromDiopters: Float, toDiopters: Float, durationMs: Long, nowMs: Long): Boolean {
        if (durationMs <= 0L) return false
        startDiopters = fromDiopters
        endDiopters = toDiopters
        this.durationMs = durationMs.coerceIn(100L, 15_000L)
        startTimeMs = nowMs
        pulling = true
        return true
    }

    fun pullAToB(durationMs: Long, nowMs: Long): Boolean {
        val a = markA ?: return false
        val b = markB ?: return false
        return startPull(a, b, durationMs, nowMs)
    }

    fun pullBToA(durationMs: Long, nowMs: Long): Boolean {
        val a = markA ?: return false
        val b = markB ?: return false
        return startPull(b, a, durationMs, nowMs)
    }

    fun cancel() { pulling = false }

    /** Returns current eased focus distance in diopters; flips [pulling] to false on completion. */
    fun sample(nowMs: Long): Float {
        if (!pulling) return endDiopters
        val t = ((nowMs - startTimeMs).toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
        // Smoothstep ease-in-out
        val eased = (t * t * (3.0 - 2.0 * t)).toFloat()
        val value = startDiopters + (endDiopters - startDiopters) * eased
        if (t >= 1.0) pulling = false
        return value
    }
}

/** Smooth zoom ramp engine clamped strictly to lens zoom bounds. */
class SmoothZoomController {
    var active: Boolean = false
        private set
    private var startZoom = 1f
    private var targetZoom = 1f
    private var startTimeMs = 0L
    private var durationMs = 300L

    fun startRamp(currentZoom: Float, desiredZoom: Float, minZoom: Float, maxZoom: Float, durationMs: Long, nowMs: Long): Float {
        val clampedStart = currentZoom.coerceIn(minZoom, maxZoom)
        val clampedTarget = desiredZoom.coerceIn(minZoom, maxZoom)
        if (kotlin.math.abs(clampedTarget - clampedStart) < 0.005f || durationMs <= 0L) {
            active = false
            return clampedTarget
        }
        startZoom = clampedStart
        targetZoom = clampedTarget
        this.durationMs = durationMs.coerceIn(50L, 10_000L)
        startTimeMs = nowMs
        active = true
        return clampedStart
    }

    fun sample(nowMs: Long): Float {
        if (!active) return targetZoom
        val t = ((nowMs - startTimeMs).toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
        val eased = (1.0 - (1.0 - t) * (1.0 - t)).toFloat()
        val z = startZoom + (targetZoom - startZoom) * eased
        if (t >= 1.0) active = false
        return z
    }

    fun cancel() { active = false }
}

enum class LensCategory(val label: String) {
    ULTRAWIDE("UW"),
    WIDE("1x"),
    TELE("Tele"),
}

data class LensStop(
    val category: LensCategory,
    val label: String,
    val zoomRatio: Float,
    val physicalCameraId: String? = null,
    val focalLengthMm: Float? = null,
)

/** Derives real lens preset buttons strictly from hardware zoom range & physical lenses. */
object LensSelectorEngine {
    fun buildStops(caps: LensCapabilities): List<LensStop> = buildList {
        val minZ = caps.minZoom
        val maxZ = caps.maxZoom
        if (minZ <= 0.85f) {
            val uwRatio = if (minZ in 0.45f..0.85f) minZ else 0.6f
            add(LensStop(LensCategory.ULTRAWIDE, "%.1fx".format(uwRatio), uwRatio))
        }
        add(LensStop(LensCategory.WIDE, "1x", 1f.coerceIn(minZ, maxZ)))
        if (maxZ >= 2.0f) {
            add(LensStop(LensCategory.TELE, "2x", 2.0f.coerceAtMost(maxZ)))
        }
        // Only add 5x stop when device has >=3 physical lenses (likely optical tele) or high zoom >=10x.
        if (maxZ >= 5.0f && (caps.physicalLenses.size >= 3 || maxZ >= 10.0f)) {
            add(LensStop(LensCategory.TELE, "5x", 5.0f))
        }
    }
}
