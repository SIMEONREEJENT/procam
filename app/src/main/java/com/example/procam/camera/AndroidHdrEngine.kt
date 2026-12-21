package com.example.procam.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.camera.core.CameraControl
import androidx.camera.core.ImageCapture
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor

/**
 * Off-main-thread HDR image processing engine using [HdrImageProcessor].
 * - [PhotoHdrMode.SINGLE_FRAME]: applies auto-analyzed shadow-lift + highlight recovery LUT to JPEG.
 * - [PhotoHdrMode.BRACKET_3]: captures 3 EV-bracketed JPEGs (-2, 0, +2 clamped to lens range)
 *   and fuses them using Mertens-style well-exposedness weighting.
 *
 * Saves the processed JPEG into MediaStore (Pictures/ProCam).
 */
class AndroidHdrEngine(
    private val context: Context,
    private val ioExecutor: Executor,
    private val photos: PhotoCapture,
    private val log: DiagnosticLog,
) {
    fun processSingleFrameUri(uriString: String, onDone: (newUri: String?, note: String) -> Unit) {
        ioExecutor.execute {
            val result = runCatching {
                val bmp = decodeScaled(uriString, MAX_PROCESS_DIM) ?: error("Could not decode photo")
                val w = bmp.width
                val h = bmp.height
                val pixels = IntArray(w * h)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                bmp.recycle()

                val range = HdrImageProcessor.analyzeScene(pixels)
                val params = HdrImageProcessor.autoParams(range)
                HdrImageProcessor.applyToneMap(pixels, params)

                val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                outBmp.setPixels(pixels, 0, w, 0, 0, w, h)
                val savedUri = saveJpegToMediaStore(outBmp, "HDR")
                outBmp.recycle()
                log.log("HDR", "Tone map saved ($w×$h, p2=${range.p2}, p98=${range.p98})")
                savedUri to "HDR tone-mapped photo saved"
            }.getOrElse { e ->
                log.log("HDR", "Single-frame failed: ${e.message}")
                null to "HDR failed: ${e.message}"
            }
            onDone(result.first, result.second)
        }
    }

    fun captureBracket3(
        capture: ImageCapture,
        control: CameraControl,
        exposureRange: IntRange,
        originalExposure: Int,
        mirrorHorizontal: Boolean,
        onResult: (uri: String?, message: String?) -> Unit,
    ) {
        val lo = (originalExposure - 2).coerceIn(exposureRange.first, exposureRange.last)
        val mid = originalExposure.coerceIn(exposureRange.first, exposureRange.last)
        val hi = (originalExposure + 2).coerceIn(exposureRange.first, exposureRange.last)
        val evSteps = listOf(lo, mid, hi).distinct()
        if (evSteps.size < 2) {
            log.log("HDR", "Bracket unavailable (range=$exposureRange); falling back to single-frame tone map")
            photos.take(capture, mirrorHorizontal) { uri, err ->
                if (uri != null) processSingleFrameUri(uri) { hdrUri, msg -> onResult(hdrUri ?: uri, msg) }
                else onResult(null, err)
            }
            return
        }

        val capturedUris = mutableListOf<String>()
        fun restoreEv() {
            control.setExposureCompensationIndex(originalExposure)
        }

        fun takeStep(index: Int) {
            if (index >= evSteps.size) {
                restoreEv()
                fuseUris(capturedUris) { uri, msg -> onResult(uri, msg) }
                return
            }
            control.setExposureCompensationIndex(evSteps[index])
            photos.take(capture, mirrorHorizontal) { uri, err ->
                if (uri != null) {
                    capturedUris += uri
                    takeStep(index + 1)
                } else {
                    restoreEv()
                    log.log("HDR", "Bracket step $index failed: $err")
                    if (capturedUris.isNotEmpty()) {
                        processSingleFrameUri(capturedUris.last()) { hdrUri, msg -> onResult(hdrUri ?: capturedUris.last(), msg) }
                    } else {
                        onResult(null, err ?: "HDR bracket failed")
                    }
                }
            }
        }
        takeStep(0)
    }

    private fun fuseUris(uris: List<String>, onDone: (String?, String) -> Unit) {
        ioExecutor.execute {
            val result = runCatching {
                val bitmaps = uris.mapNotNull { decodeScaled(it, MAX_PROCESS_DIM) }
                if (bitmaps.isEmpty()) error("No bracket frames decoded")
                val w = bitmaps[0].width
                val h = bitmaps[0].height
                val frameArrays = bitmaps.map { bmp ->
                    val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
                    val arr = IntArray(w * h)
                    scaled.getPixels(arr, 0, w, 0, 0, w, h)
                    if (scaled !== bmp) scaled.recycle()
                    bmp.recycle()
                    arr
                }
                val fused = HdrImageProcessor.fuseExposures(frameArrays)
                val range = HdrImageProcessor.analyzeScene(fused)
                HdrImageProcessor.applyToneMap(fused, HdrImageProcessor.autoParams(range))

                val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                outBmp.setPixels(fused, 0, w, 0, 0, w, h)
                val saved = saveJpegToMediaStore(outBmp, "HDR3")
                outBmp.recycle()
                log.log("HDR", "3-frame fusion saved (${uris.size} frames, $w×$h)")
                saved to "3-frame HDR photo saved"
            }.getOrElse { e ->
                log.log("HDR", "Fusion failed: ${e.message}")
                uris.lastOrNull() to "HDR fusion failed: ${e.message}"
            }
            onDone(result.first, result.second)
        }
    }

    private fun decodeScaled(uriString: String, maxDim: Int): Bitmap? {
        val uri = Uri.parse(uriString)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun saveJpegToMediaStore(bitmap: Bitmap, prefix: String): String {
        val values = mediaValues(prefix, "image/jpeg", "Pictures")
        val uri = checkNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "MediaStore insert failed"
        }
        val bytes = ByteArrayOutputStream().use { bos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, bos)
            bos.toByteArray()
        }
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        return uri.toString()
    }

    companion object {
        // Capped for fast processing & low heat/memory on mobile GPUs/CPUs (~3.2 MP max).
        private const val MAX_PROCESS_DIM = 2048
    }
}
