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
 * Off-main-thread after-capture image quality engine wrapping [ImageEnhancer].
 * - Respects EXIF rotation and caps working resolution for fast, cool CPU processing.
 * - Supports chroma + edge-preserving luma denoise, micro-clarity, halo-safe sharpening,
 *   micro-tone balance, and optional face/eye sharpening weights.
 * - Always dispatches callbacks on the main thread.
 */
class AndroidImageEnhanceEngine(
    private val context: Context,
    private val ioExecutor: Executor,
    private val log: DiagnosticLog,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun processUri(
        uriString: String,
        config: ImageEnhanceConfig,
        faces: List<DetectedFace> = emptyList(),
        onDone: (newUri: String?, note: String) -> Unit,
    ) {
        ioExecutor.execute {
            val result = runCatching {
                val bmp = decodeScaledWithExif(uriString, MAX_PROCESS_DIM)
                    ?: error("Could not decode photo for enhancement")
                val w = bmp.width
                val h = bmp.height
                val pixels = IntArray(w * h)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                bmp.recycle()

                ImageEnhancer.enhance(pixels, w, h, config, faces)

                val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                outBmp.setPixels(pixels, 0, w, 0, 0, w, h)
                val savedUri = saveJpegToMediaStore(outBmp, "ENH")
                outBmp.recycle()
                log.log(
                    "ENH",
                    "Enhanced ($w×$h, nr=${"%.2f".format(config.denoise)}, sharp=${"%.2f".format(config.sharpen)}, " +
                        "clarity=${"%.2f".format(config.clarity)}, faces=${faces.size})"
                )
                savedUri to "Enhanced photo saved"
            }.getOrElse { e ->
                log.log("ENH", "Enhancement failed: ${e.message}")
                null to "Enhance failed: ${e.message}"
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
            bitmap.compress(Bitmap.CompressFormat.JPEG, 94, bos)
            bos.toByteArray()
        }
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        return uri.toString()
    }

    companion object {
        private const val MAX_PROCESS_DIM = 2048
    }
}
