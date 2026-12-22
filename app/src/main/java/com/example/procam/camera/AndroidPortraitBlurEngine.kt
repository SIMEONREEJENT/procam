package com.example.procam.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor

/**
 * Off-main-thread CPU portrait/cinematic bokeh post-processor using [DepthBlurMath].
 * Uses half-resolution 2-pass sliding-window separable blur (O(N), ~4x less RAM/heat)
 * with specular highlight boost and edge-aware luma preservation.
 * Always dispatches callbacks back on the main thread.
 */
class AndroidPortraitBlurEngine(
    private val context: Context,
    private val ioExecutor: Executor,
    private val log: DiagnosticLog,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun processUri(
        uriString: String,
        config: DepthBlurConfig,
        onDone: (newUri: String?, note: String) -> Unit,
    ) {
        ioExecutor.execute {
            val result = runCatching {
                val bmp = decodeScaledWithExif(uriString, MAX_PROCESS_DIM)
                    ?: error("Could not decode photo for portrait blur")
                val w = bmp.width
                val h = bmp.height
                val pixels = IntArray(w * h)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                bmp.recycle()

                DepthBlurMath.applyPortraitBokehCpu(pixels, w, h, config)

                val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                outBmp.setPixels(pixels, 0, w, 0, 0, w, h)
                val savedUri = saveJpegToMediaStore(outBmp, "PORT")
                outBmp.recycle()
                log.log("BLUR", "Portrait blur saved ($w×$h, ${config.fStopLabel()}, focus=${"%.2f".format(config.focalX)},${"%.2f".format(config.focalY)})")
                savedUri to "Portrait blur saved (${config.fStopLabel()})"
            }.getOrElse { e ->
                log.log("BLUR", "Portrait blur failed: ${e.message}")
                null to "Portrait blur failed: ${e.message}"
            }
            mainHandler.post { onDone(result.first, result.second) }
        }
    }

    private fun decodeScaledWithExif(uriString: String, maxDim: Int): Bitmap? {
        val uri = Uri.parse(uriString)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (rotation == 0f) return decoded
        val matrix = Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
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
        private const val MAX_PROCESS_DIM = 2048
    }
}
