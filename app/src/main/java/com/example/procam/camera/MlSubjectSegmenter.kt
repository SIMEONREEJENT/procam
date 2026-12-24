package com.example.procam.camera

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class SegmentationMaskData(
    val probabilities: FloatArray,
    val width: Int,
    val height: Int,
    val maxConfidence: Float,
)

/**
 * On-device ML Kit Selfie Segmentation adapter (bundled offline model, zero network).
 * - Uses SINGLE_IMAGE_MODE for high-accuracy Photo Portrait cutouts.
 * - Uses STREAM_MODE (with raw-size compact mask) for smooth, low-heat live GPU video/preview bokeh.
 * - Returns null cleanly when no person is detected so DepthBlurEngine falls back seamlessly
 *   to the manual tap-to-focus elliptical DoF zone.
 */
class MlSubjectSegmenter {
    private val singleClient by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(opts)
    }

    private val streamClient by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(opts)
    }

    private val streamBusy = AtomicBoolean(false)
    @Volatile private var lastStreamMs = 0L
    private val streamBuffers = arrayOfNulls<FloatArray>(2)
    private var streamBufferIdx = 0

    /** Runs synchronously on a background executor (e.g. ioExecutor) for still photo cutouts. */
    fun segmentBitmapBlocking(bitmap: Bitmap, timeoutMs: Long = 2500L): SegmentationMaskData? = runCatching {
        val image = InputImage.fromBitmap(bitmap, 0)
        val mask = Tasks.await(singleClient.process(image), timeoutMs, TimeUnit.MILLISECONDS)
        extractMask(mask.buffer, mask.width, mask.height, reuseStreamBuffer = false)
    }.getOrNull()

    /**
     * Non-blocking throttled (~5.5 fps default, slower when warm) stream segmentation for live
     * preview/video GPU blur. Drops frames whenever inference is still in flight so CPU/NPU stays cool.
     */
    fun segmentStreamAsync(
        bitmap: Bitmap,
        recycleOnComplete: Boolean = false,
        intervalMs: Long = STREAM_INTERVAL_MS,
        onMask: (SegmentationMaskData?) -> Unit,
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastStreamMs < intervalMs || !streamBusy.compareAndSet(false, true)) {
            if (recycleOnComplete) runCatching { bitmap.recycle() }
            return
        }
        lastStreamMs = now
        runCatching {
            val image = InputImage.fromBitmap(bitmap, 0)
            streamClient.process(image)
                .addOnSuccessListener { mask ->
                    onMask(extractMask(mask.buffer, mask.width, mask.height, reuseStreamBuffer = true))
                }
                .addOnFailureListener { onMask(null) }
                .addOnCompleteListener {
                    streamBusy.set(false)
                    if (recycleOnComplete) runCatching { bitmap.recycle() }
                }
        }.onFailure {
            streamBusy.set(false)
            if (recycleOnComplete) runCatching { bitmap.recycle() }
            onMask(null)
        }
    }

    private fun extractMask(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        reuseStreamBuffer: Boolean,
    ): SegmentationMaskData? {
        if (width <= 1 || height <= 1) return null
        buffer.rewind()
        val count = width * height
        val probs = if (reuseStreamBuffer) {
            val slot = streamBufferIdx and 1
            streamBufferIdx = slot xor 1
            val existing = streamBuffers[slot]
            if (existing != null && existing.size == count) existing
            else FloatArray(count).also { streamBuffers[slot] = it }
        } else {
            FloatArray(count)
        }
        var maxConf = 0f
        var strongCount = 0
        for (i in 0 until count) {
            if (buffer.remaining() < 4) break
            val p = buffer.float.coerceIn(0f, 1f)
            probs[i] = p
            if (p > maxConf) maxConf = p
            if (p > 0.55f) strongCount++
        }
        // Reject empty/noise masks so objects/landscapes fall back cleanly to manual elliptical blur.
        val coverage = strongCount.toFloat() / count.toFloat()
        if (maxConf < 0.45f || coverage < 0.02f) return null
        return SegmentationMaskData(probs, width, height, maxConf)
    }

    fun release() {
        runCatching { singleClient.close() }
        runCatching { streamClient.close() }
    }

    companion object {
        const val STREAM_INTERVAL_MS = 180L // ~5.5 fps cool live mask updates
        const val STREAM_INTERVAL_WARM_MS = 340L // ~3 fps when device thermal status is MODERATE+
    }
}
