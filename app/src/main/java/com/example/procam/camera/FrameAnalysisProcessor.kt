package com.example.procam.camera

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

data class MonitoringFrameSnapshot(
    val frameSequence: Long,
    val histogram: IntArray,
    val waveform: IntArray,
    val waveformColumns: Int,
    val waveformBins: Int,
    val width: Int,
    val height: Int,
    val zebraMask: ByteArray,
    val peakingMask: ByteArray,
    val falseColorArgb: IntArray,
    val paradeR: IntArray,
    val paradeG: IntArray,
    val paradeB: IntArray,
    val vectorscope: IntArray,
    val clippedHighSamples: Int,
    val clippedLowSamples: Int,
    val totalSamples: Int,
    val measuredFps: Double,
    val avgProcessMs: Double,
    val droppedFrames: Long,
    val usingPreviewFallback: Boolean = false,
)

/**
 * Off-main-thread ImageAnalysis processor for histogram, waveform, RGB parade, vectorscope,
 * zebra, focus peaking, and false color.
 *
 * Improvements:
 * - Handles sensor `rotationDegrees` (90/180/270) so portrait masks & scopes align with preview.
 * - Provides [analyzeBitmap] fallback for devices where Camera2 rejects Preview + Video + Analysis.
 * - Reuses fixed-size buffers and drops stale frames whenever processing is in flight.
 * - Never modifies camera output surfaces or saved files.
 */
class FrameAnalysisProcessor(
    private val targetWidth: Int = 120,
    private val targetHeight: Int = 160,
) : ImageAnalysis.Analyzer {
    val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ProCam-Monitor").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }

    private val configRef = AtomicReference(MonitoringConfig())
    private val dropper = FrameDropper()
    private val metrics = MonitoringMetrics()
    private var sequence: Long = 0L

    private val downsampledLuma = ByteArray(targetWidth * targetHeight)
    private val downsampledU = ByteArray(targetWidth * targetHeight)
    private val downsampledV = ByteArray(targetWidth * targetHeight)
    private val argbScratch = IntArray(targetWidth * targetHeight)

    private class PublishSlot(
        pixelCount: Int,
        waveformSize: Int,
        paradeSize: Int,
        vectorscopeSize: Int,
    ) {
        val histogram = IntArray(256)
        val waveform = IntArray(waveformSize)
        val zebra = ByteArray(pixelCount)
        val peaking = ByteArray(pixelCount)
        val falseColor = IntArray(pixelCount)
        val paradeR = IntArray(paradeSize)
        val paradeG = IntArray(paradeSize)
        val paradeB = IntArray(paradeSize)
        val vectorscope = IntArray(vectorscopeSize)
    }

    private val writeBuffers = LumaMonitoringBuffers(targetWidth, targetHeight)
    private val scopeBuffers = ColorScopeBuffers()
    private val publishRing = Array(3) {
        PublishSlot(
            pixelCount = targetWidth * targetHeight,
            waveformSize = writeBuffers.waveformColumns * writeBuffers.waveformBins,
            paradeSize = scopeBuffers.paradeR.size,
            vectorscopeSize = scopeBuffers.vectorscope.size,
        )
    }
    private var ringIndex = 0

    @Volatile var paradeEnabled: Boolean = false
    @Volatile var vectorscopeEnabled: Boolean = false
    @Volatile var mirrorHorizontal: Boolean = false
    @Volatile var paused: Boolean = false
    @Volatile private var lastAnalyzeMs: Long = 0L

    private val _snapshot = MutableStateFlow<MonitoringFrameSnapshot?>(null)
    val snapshot = _snapshot.asStateFlow()

    val needsAnalysis: Boolean
        get() = configRef.get().anyEnabled || paradeEnabled || vectorscopeEnabled

    fun updateConfig(config: MonitoringConfig) {
        configRef.set(config)
        clearIfIdle()
    }

    fun clearIfIdle() {
        if (!needsAnalysis) {
            _snapshot.value = null
            lastAnalyzeMs = 0L
            dropper.reset()
            metrics.reset()
        }
    }

    override fun analyze(image: ImageProxy) {
        val cfg = configRef.get()
        val anyScope = paradeEnabled || vectorscopeEnabled
        val nowMs = SystemClock.elapsedRealtime()
        if (paused || (!cfg.anyEnabled && !anyScope) || (nowMs - lastAnalyzeMs < MIN_FRAME_INTERVAL_MS) || !dropper.tryAcquire()) {
            image.close()
            return
        }
        lastAnalyzeMs = nowMs
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            val rot = image.imageInfo.rotationDegrees
            val mirror = mirrorHorizontal
            downsamplePlaneRotated(image.planes[0], image.width, image.height, rot, mirror, downsampledLuma, targetWidth, targetHeight, 0)
            if (anyScope && image.planes.size >= 3) {
                downsamplePlaneRotated(image.planes[1], image.width / 2, image.height / 2, rot, mirror, downsampledU, targetWidth, targetHeight, 128.toByte())
                downsamplePlaneRotated(image.planes[2], image.width / 2, image.height / 2, rot, mirror, downsampledV, targetWidth, targetHeight, 128.toByte())
            }
            processAndPublish(cfg, anyScope, startNs, fallback = false)
        } finally {
            dropper.release()
            image.close()
        }
    }

    /**
     * Fallback analyzer operating on a small Bitmap grabbed from PreviewView.
     * Used cleanly when Camera2 refuses simultaneous Preview + VideoCapture + ImageAnalysis.
     * Call off the main thread.
     */
    fun analyzeBitmap(bitmap: Bitmap) {
        val cfg = configRef.get()
        val anyScope = paradeEnabled || vectorscopeEnabled
        val nowMs = SystemClock.elapsedRealtime()
        if (paused || (!cfg.anyEnabled && !anyScope) || (nowMs - lastAnalyzeMs < MIN_FRAME_INTERVAL_MS) || !dropper.tryAcquire()) return
        lastAnalyzeMs = nowMs
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            val scaled = if (bitmap.width == targetWidth && bitmap.height == targetHeight) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, false)
            }
            scaled.getPixels(argbScratch, 0, targetWidth, 0, 0, targetWidth, targetHeight)
            if (scaled !== bitmap) scaled.recycle()

            val count = targetWidth * targetHeight
            for (i in 0 until count) {
                val p = argbScratch[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val y = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
                downsampledLuma[i] = y.toByte()
                if (anyScope) {
                    val u = (((-43 * r - 84 * g + 127 * b) shr 8) + 128).coerceIn(0, 255)
                    val v = (((127 * r - 106 * g - 21 * b) shr 8) + 128).coerceIn(0, 255)
                    downsampledU[i] = u.toByte()
                    downsampledV[i] = v.toByte()
                }
            }
            processAndPublish(cfg, anyScope, startNs, fallback = true)
        } finally {
            dropper.release()
        }
    }

    private fun processAndPublish(cfg: MonitoringConfig, anyScope: Boolean, startNs: Long, fallback: Boolean) {
        val slot = publishRing[ringIndex]
        ringIndex = (ringIndex + 1) % publishRing.size
        if (cfg.anyEnabled) {
            LumaMonitoringAnalyzer.analyze(downsampledLuma, writeBuffers, cfg)
            if (cfg.histogramEnabled) System.arraycopy(writeBuffers.histogram, 0, slot.histogram, 0, slot.histogram.size)
            if (cfg.waveformEnabled) System.arraycopy(writeBuffers.waveform, 0, slot.waveform, 0, slot.waveform.size)
            if (cfg.zebraEnabled) System.arraycopy(writeBuffers.zebraMask, 0, slot.zebra, 0, slot.zebra.size)
            if (cfg.focusPeakingEnabled) System.arraycopy(writeBuffers.peakingMask, 0, slot.peaking, 0, slot.peaking.size)
            if (cfg.falseColorEnabled) System.arraycopy(writeBuffers.falseColorArgb, 0, slot.falseColor, 0, slot.falseColor.size)
        }
        if (anyScope) {
            ColorScopeAnalyzer.analyzeYuv(
                downsampledLuma, downsampledU, downsampledV,
                targetWidth, targetHeight, scopeBuffers,
                computeParade = paradeEnabled, computeVectorscope = vectorscopeEnabled,
            )
            if (paradeEnabled) {
                System.arraycopy(scopeBuffers.paradeR, 0, slot.paradeR, 0, slot.paradeR.size)
                System.arraycopy(scopeBuffers.paradeG, 0, slot.paradeG, 0, slot.paradeG.size)
                System.arraycopy(scopeBuffers.paradeB, 0, slot.paradeB, 0, slot.paradeB.size)
            }
            if (vectorscopeEnabled) {
                System.arraycopy(scopeBuffers.vectorscope, 0, slot.vectorscope, 0, slot.vectorscope.size)
            }
        }

        val processMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000.0
        metrics.recordFrame(processMs, SystemClock.elapsedRealtime())

        _snapshot.value = MonitoringFrameSnapshot(
            frameSequence = ++sequence,
            histogram = slot.histogram,
            waveform = slot.waveform,
            waveformColumns = writeBuffers.waveformColumns,
            waveformBins = writeBuffers.waveformBins,
            width = targetWidth,
            height = targetHeight,
            zebraMask = slot.zebra,
            peakingMask = slot.peaking,
            falseColorArgb = slot.falseColor,
            paradeR = slot.paradeR,
            paradeG = slot.paradeG,
            paradeB = slot.paradeB,
            vectorscope = slot.vectorscope,
            clippedHighSamples = writeBuffers.clippedHighSamples,
            clippedLowSamples = writeBuffers.clippedLowSamples,
            totalSamples = writeBuffers.totalSamples,
            measuredFps = metrics.measuredFps,
            avgProcessMs = metrics.avgProcessMs,
            droppedFrames = dropper.droppedCount,
            usingPreviewFallback = fallback,
        )
    }

    fun release() {
        executor.shutdownNow()
    }

    private fun downsamplePlaneRotated(
        plane: ImageProxy.PlaneProxy,
        srcW: Int,
        srcH: Int,
        rotationDegrees: Int,
        mirrorX: Boolean,
        out: ByteArray,
        dstW: Int,
        dstH: Int,
        fillByte: Byte,
    ) {
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val limit = buf.limit()
        val normRot = ((rotationDegrees % 360) + 360) % 360

        for (dy in 0 until dstH) {
            val outRow = dy * dstW
            for (dx in 0 until dstW) {
                val mx = if (mirrorX) (dstW - 1 - dx) else dx
                val sx: Int
                val sy: Int
                when (normRot) {
                    90 -> {
                        sx = (dy * srcW) / dstH
                        sy = ((dstW - 1 - mx) * srcH) / dstW
                    }
                    180 -> {
                        sx = ((dstW - 1 - mx) * srcW) / dstW
                        sy = ((dstH - 1 - dy) * srcH) / dstH
                    }
                    270 -> {
                        sx = ((dstH - 1 - dy) * srcW) / dstH
                        sy = (mx * srcH) / dstW
                    }
                    else -> {
                        sx = (mx * srcW) / dstW
                        sy = (dy * srcH) / dstH
                    }
                }
                val idx = sy * rowStride + sx * pixelStride
                out[outRow + dx] = if (idx in 0 until limit) buf.get(idx) else fillByte
            }
        }
    }

    companion object {
        private const val MIN_FRAME_INTERVAL_MS = 120L // ~8 fps cool scope/overlay updates
    }
}
