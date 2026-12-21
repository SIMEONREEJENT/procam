package com.example.procam.camera

import kotlin.math.abs

enum class MonitoringOverlay { NONE, HISTOGRAM, WAVEFORM, ZEBRA, FOCUS_PEAKING, FALSE_COLOR }

data class MonitoringConfig(
    val histogramEnabled: Boolean = false,
    val waveformEnabled: Boolean = false,
    val zebraEnabled: Boolean = false,
    val zebraThreshold: Int = 235, // ~92% luma (0..255)
    val focusPeakingEnabled: Boolean = false,
    val peakingThreshold: Int = 48,
    val falseColorEnabled: Boolean = false,
) {
    val anyEnabled: Boolean
        get() = histogramEnabled || waveformEnabled || zebraEnabled || focusPeakingEnabled || falseColorEnabled
}

data class MonitoringSupportStatus(
    val supported: Boolean,
    val reason: String? = null,
)

object MonitoringSupport {
    fun check(mode: Mode, lens: LensCapabilities): MonitoringSupportStatus = when {
        mode == Mode.VIDEO && !lens.supportsImageAnalysisWithVideo ->
            MonitoringSupportStatus(false, lens.imageAnalysisConstraintNote ?: "Device does not support Preview + Video + Analysis simultaneously")
        lens.hardwareLevel == HardwareLevel.LEGACY ->
            MonitoringSupportStatus(false, "LEGACY camera hardware level does not reliably support analysis overlays with capture")
        else -> MonitoringSupportStatus(true)
    }
}

/** Drops incoming frames while processing is active so stale frames never queue up. */
class FrameDropper {
    private var busy = false
    var processedCount: Long = 0
        private set
    var droppedCount: Long = 0
        private set

    fun tryAcquire(): Boolean {
        if (busy) {
            droppedCount++
            return false
        }
        busy = true
        return true
    }

    fun release() {
        busy = false
        processedCount++
    }

    fun reset() {
        busy = false
        processedCount = 0
        droppedCount = 0
    }
}

class MonitoringMetrics(private val alpha: Double = 0.2) {
    var avgProcessMs: Double = 0.0
        private set
    var measuredFps: Double = 0.0
        private set
    private var lastFrameMs: Long = -1L

    fun recordFrame(processMs: Double, nowMs: Long) {
        avgProcessMs = if (avgProcessMs == 0.0) processMs else avgProcessMs * (1 - alpha) + processMs * alpha
        if (lastFrameMs >= 0L && nowMs > lastFrameMs) {
            val instantFps = 1000.0 / (nowMs - lastFrameMs).toDouble()
            measuredFps = if (measuredFps == 0.0) instantFps else measuredFps * (1 - alpha) + instantFps * alpha
        }
        lastFrameMs = nowMs
    }

    fun reset() {
        avgProcessMs = 0.0
        measuredFps = 0.0
        lastFrameMs = -1L
    }
}

/**
 * Reusable buffer-backed analyzers operating on a downsampled Y (luma) plane (0..255).
 * No per-frame allocations in steady state.
 */
class LumaMonitoringBuffers(
    val width: Int,
    val height: Int,
    val waveformColumns: Int = 64,
    val waveformBins: Int = 64,
) {
    val histogram: IntArray = IntArray(256)
    val waveform: IntArray = IntArray(waveformColumns * waveformBins)
    val zebraMask: ByteArray = ByteArray(width * height)
    val peakingMask: ByteArray = ByteArray(width * height)
    val falseColorArgb: IntArray = IntArray(width * height)
    var totalSamples: Int = 0
        internal set
    var clippedHighSamples: Int = 0
        internal set
    var clippedLowSamples: Int = 0
        internal set
}

object LumaMonitoringAnalyzer {
    fun analyze(
        luma: ByteArray,
        buffers: LumaMonitoringBuffers,
        config: MonitoringConfig,
    ) {
        val w = buffers.width
        val h = buffers.height
        val count = w * h
        require(luma.size >= count) { "luma buffer (${luma.size}) smaller than ${w}x${h}" }

        if (config.histogramEnabled) {
            buffers.histogram.fill(0)
            buffers.clippedHighSamples = 0
            buffers.clippedLowSamples = 0
            buffers.totalSamples = count
        }
        if (config.waveformEnabled) {
            buffers.waveform.fill(0)
        }

        val cols = buffers.waveformColumns
        val bins = buffers.waveformBins
        val zebraThresh = config.zebraThreshold.coerceIn(0, 255)

        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val idx = rowOffset + x
                val v = luma[idx].toInt() and 0xFF

                if (config.histogramEnabled) {
                    buffers.histogram[v]++
                    if (v >= 250) buffers.clippedHighSamples++
                    if (v <= 5) buffers.clippedLowSamples++
                }
                if (config.waveformEnabled) {
                    val col = (x * cols) / w
                    val bin = (v * bins) / 256
                    buffers.waveform[col * bins + bin]++
                }
                if (config.zebraEnabled) {
                    buffers.zebraMask[idx] = if (v >= zebraThresh) 1 else 0
                }
                if (config.falseColorEnabled) {
                    buffers.falseColorArgb[idx] = falseColorForLuma(v)
                }
            }
        }

        if (config.focusPeakingEnabled) {
            val peakThresh = config.peakingThreshold.coerceAtLeast(1)
            buffers.peakingMask.fill(0)
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val p00 = luma[row - w + x - 1].toInt() and 0xFF
                    val p01 = luma[row - w + x].toInt() and 0xFF
                    val p02 = luma[row - w + x + 1].toInt() and 0xFF
                    val p10 = luma[row + x - 1].toInt() and 0xFF
                    val p12 = luma[row + x + 1].toInt() and 0xFF
                    val p20 = luma[row + w + x - 1].toInt() and 0xFF
                    val p21 = luma[row + w + x].toInt() and 0xFF
                    val p22 = luma[row + w + x + 1].toInt() and 0xFF
                    val gx = -p00 + p02 - 2 * p10 + 2 * p12 - p20 + p22
                    val gy = -p00 - 2 * p01 - p02 + p20 + 2 * p21 + p22
                    val mag = abs(gx) + abs(gy)
                    buffers.peakingMask[row + x] = if (mag >= peakThresh * 4) 1 else 0
                }
            }
        }
    }

    /** Approximate IRE false-color mapping (ARGB 0xAARRGGBB). */
    fun falseColorForLuma(y: Int): Int = when {
        y < 13 -> 0xCC7B2CBF.toInt() // crushed blacks: purple
        y < 38 -> 0xCC2962FF.toInt() // deep shadows: blue
        y < 97 -> 0xCC00ACC1.toInt() // shadows/cool: cyan
        y in 102..118 -> 0xCC43A047.toInt() // ~40-46% middle gray: green
        y in 140..178 -> 0xCCF48FB1.toInt() // ~55-70% skin tones: pink
        y < 230 -> 0xCC9E9E9E.toInt() // neutral mid/high
        y < 245 -> 0xCCFDD835.toInt() // near clipping: yellow
        else -> 0xCCE53935.toInt() // clipped highlights: red
    }
}
