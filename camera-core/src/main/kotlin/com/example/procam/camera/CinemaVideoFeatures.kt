package com.example.procam.camera

import kotlin.math.floor

enum class VideoCodec(val label: String, val mimeType: String?) {
    AUTO("Auto", null),
    H264("H.264", "video/avc"),
    HEVC("HEVC (H.265)", "video/hevc"),
    APV_PRO("APV Pro", "video/apv"),
}

data class CodecSupport(
    val codec: VideoCodec,
    val supported: Boolean,
    val supports10Bit: Boolean = false,
    val note: String? = null,
)

data class OffSpeedConfig(
    val enabled: Boolean = false,
    val captureFps: Int = 60,
    val playbackFps: Int = 24,
) {
    val slowMotionFactor: Float
        get() = if (playbackFps <= 0) 1f else captureFps.toFloat() / playbackFps.toFloat()
}

data class HighSpeedCapability(
    val supported: Boolean,
    val sizes: List<Size2D> = emptyList(),
    val fpsRangesBySize: Map<Size2D, List<FpsRange>> = emptyMap(),
    val note: String? = null,
)

data class OpenGateCapability(
    val supported: Boolean,
    val sensorActiveArray: Size2D? = null,
    val openGateVideoSizes: List<Size2D> = emptyList(),
    val note: String? = null,
)

object OpenGateDetector {
    /** Identifies video output sizes whose aspect ratio matches the full active sensor array. */
    fun detect(sensorActiveArray: Size2D?, videoSizes: List<Size2D>, tolerance: Double = 0.04): OpenGateCapability {
        if (sensorActiveArray == null || sensorActiveArray.height <= 0 || sensorActiveArray.width <= 0) {
            return OpenGateCapability(false, note = "Active sensor array size unavailable")
        }
        val sensorRatio = sensorActiveArray.aspectRatio
        val matching = videoSizes.filter { size ->
            size.height > 0 && kotlin.math.abs(size.aspectRatio - sensorRatio) <= tolerance
        }.sortedByDescending { it.pixels }
        return OpenGateCapability(
            supported = matching.isNotEmpty(),
            sensorActiveArray = sensorActiveArray,
            openGateVideoSizes = matching,
            note = if (matching.isEmpty()) "No video output size matches full sensor aspect ratio (${"%.2f".format(sensorRatio)})" else null,
        )
    }
}

enum class TimecodeMode { FREE_RUN, RECORD_RUN }

enum class TimecodeRate(val label: String, val nominalFps: Int, val dropFrame: Boolean) {
    FPS_23976("23.976", 24, false),
    FPS_24("24", 24, false),
    FPS_25("25", 25, false),
    FPS_2997_NDF("29.97 NDF", 30, false),
    FPS_2997_DF("29.97 DF", 30, true),
    FPS_30("30", 30, false),
    FPS_50("50", 50, false),
    FPS_5994_NDF("59.94 NDF", 60, false),
    FPS_5994_DF("59.94 DF", 60, true),
    FPS_60("60", 60, false),
}

/** Real SMPTE timecode formatter supporting free-run, record-run, and 29.97/59.94 drop-frame. */
class TimecodeGenerator(
    var rate: TimecodeRate = TimecodeRate.FPS_24,
    var mode: TimecodeMode = TimecodeMode.RECORD_RUN,
) {
    private var accumulatedFrames: Long = 0L

    fun reset() { accumulatedFrames = 0L }

    fun formatElapsedNanos(elapsedNanos: Long, wallClockMs: Long? = null): String {
        val totalFrames = when (mode) {
            TimecodeMode.RECORD_RUN -> nanosToFrames(elapsedNanos, rate)
            TimecodeMode.FREE_RUN -> {
                val msOfDay = (wallClockMs ?: 0L) % 86_400_000L
                nanosToFrames(msOfDay * 1_000_000L, rate)
            }
        }
        return formatFrames(totalFrames + accumulatedFrames, rate)
    }

    fun formatFrames(rawFrames: Long, rate: TimecodeRate = this.rate): String {
        val fps = rate.nominalFps
        var frames = rawFrames.coerceAtLeast(0L)
        val dayFrames = fps.toLong() * 86_400L
        frames %= dayFrames

        if (rate.dropFrame && (fps == 30 || fps == 60)) {
            val dropCount = if (fps == 30) 2L else 4L
            val framesPer10Min = fps.toLong() * 600L - dropCount * 9L
            val framesPerMin = fps.toLong() * 60L - dropCount
            val d = frames / framesPer10Min
            val m = frames % framesPer10Min
            frames += if (m < dropCount) {
                dropCount * 9L * d
            } else {
                dropCount * 9L * d + dropCount * ((m - dropCount) / framesPerMin)
            }
        }

        val ff = frames % fps
        val totalSec = frames / fps
        val ss = totalSec % 60
        val mm = (totalSec / 60) % 60
        val hh = (totalSec / 3600) % 24
        val sep = if (rate.dropFrame) ";" else ":"
        return "%02d:%02d:%02d%s%02d".format(hh, mm, ss, sep, ff)
    }

    private fun nanosToFrames(nanos: Long, rate: TimecodeRate): Long {
        val exactFps = when (rate) {
            TimecodeRate.FPS_23976 -> 24000.0 / 1001.0
            TimecodeRate.FPS_2997_NDF, TimecodeRate.FPS_2997_DF -> 30000.0 / 1001.0
            TimecodeRate.FPS_5994_NDF, TimecodeRate.FPS_5994_DF -> 60000.0 / 1001.0
            else -> rate.nominalFps.toDouble()
        }
        return floor((nanos.coerceAtLeast(0L) / 1_000_000_000.0) * exactFps).toLong()
    }
}

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Calculates exact normalized overlay rects for aspect ratio and safe-area guides. */
object GuideRectCalculator {
    fun aspectRect(frameAspect: Float, targetAspect: Float): NormalizedRect {
        if (frameAspect <= 0f || targetAspect <= 0f) return NormalizedRect(0f, 0f, 1f, 1f)
        return if (targetAspect > frameAspect) {
            // Letterbox (bars top & bottom)
            val h = (frameAspect / targetAspect).coerceIn(0f, 1f)
            val top = (1f - h) / 2f
            NormalizedRect(0f, top, 1f, 1f - top)
        } else {
            // Pillarbox (bars left & right)
            val w = (targetAspect / frameAspect).coerceIn(0f, 1f)
            val left = (1f - w) / 2f
            NormalizedRect(left, 0f, 1f - left, 1f)
        }
    }

    fun safeAreaRect(fraction: Float): NormalizedRect {
        val f = fraction.coerceIn(0.1f, 1f)
        val pad = (1f - f) / 2f
        return NormalizedRect(pad, pad, 1f - pad, 1f - pad)
    }

    fun forGuide(guide: CompositionGuide, frameAspect: Float): NormalizedRect? = when (guide) {
        CompositionGuide.SAFE_ACTION_90 -> safeAreaRect(0.90f)
        CompositionGuide.SAFE_TITLE_80 -> safeAreaRect(0.80f)
        CompositionGuide.ASPECT_239_1 -> aspectRect(frameAspect, 2.39f)
        CompositionGuide.ASPECT_185_1 -> aspectRect(frameAspect, 1.85f)
        CompositionGuide.ASPECT_16_9 -> aspectRect(frameAspect, 16f / 9f)
        CompositionGuide.ASPECT_4_3 -> aspectRect(frameAspect, 4f / 3f)
        CompositionGuide.ASPECT_1_1 -> aspectRect(frameAspect, 1f)
        else -> null
    }
}
