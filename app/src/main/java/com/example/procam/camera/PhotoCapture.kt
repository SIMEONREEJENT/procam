package com.example.procam.camera

import android.content.Context
import android.provider.MediaStore
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.core.content.ContextCompat

class PhotoCapture(private val context: Context) {
    fun take(
        capture: ImageCapture,
        mirrorHorizontal: Boolean = false,
        slate: SlateInfo? = null,
        onResult: (uri: String?, error: String?) -> Unit,
    ) {
        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = mirrorHorizontal
        }
        val options = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            mediaValues("IMG", "image/jpeg", "Pictures", slate = slate),
        ).setMetadata(metadata).build()
        try {
            capture.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) = onResult(r.savedUri?.toString(), null)
                override fun onError(e: ImageCaptureException) = onResult(
                    null,
                    CaptureOutcomeMapper.photoErrorMessage(e.imageCaptureError, e.message),
                )
            })
        } catch (e: Exception) {
            // CameraX may reject a request synchronously (for example during teardown).
            // Always complete the callback so CameraUiState.capturing cannot remain stuck.
            onResult(null, "Photo failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Captures unprocessed sensor data as DNG (RAW) or simultaneous RAW+JPEG via CameraX 1.5+.
     * For RAW+JPEG, CameraX invokes [ImageCapture.OnImageSavedCallback.onImageSaved] twice
     * (once for DNG, once for JPEG); [onResult] completes once with the primary saved URI
     * while [onAdditionalSaved] receives the companion file URI for sidecar metadata.
     */
    fun takeRaw(
        capture: ImageCapture,
        rawPlusJpeg: Boolean,
        mirrorHorizontal: Boolean = false,
        slate: SlateInfo? = null,
        onAdditionalSaved: ((String) -> Unit)? = null,
        onResult: (uri: String?, error: String?) -> Unit,
    ) {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.US).format(java.util.Date())
        val baseName = slate?.baseFilename("RAW", stamp) ?: "RAW_$stamp"
        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = mirrorHorizontal
        }
        val rawOptions = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            mediaValues("RAW", "image/x-adobe-dng", "Pictures", customBaseName = baseName),
        ).setMetadata(metadata).build()
        val mainExecutor = ContextCompat.getMainExecutor(context)

        try {
            if (!rawPlusJpeg) {
                capture.takePicture(rawOptions, mainExecutor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(r: ImageCapture.OutputFileResults) = onResult(r.savedUri?.toString(), null)
                    override fun onError(e: ImageCaptureException) = onResult(
                        null,
                        CaptureOutcomeMapper.photoErrorMessage(e.imageCaptureError, e.message),
                    )
                })
            } else {
                val jpegOptions = ImageCapture.OutputFileOptions.Builder(
                    context.contentResolver,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    mediaValues("IMG", "image/jpeg", "Pictures", customBaseName = baseName),
                ).setMetadata(metadata).build()
                val savedCount = java.util.concurrent.atomic.AtomicInteger(0)
                val completed = java.util.concurrent.atomic.AtomicBoolean(false)
                val savedUris = java.util.Collections.synchronizedList(mutableListOf<String>())
                capture.takePicture(rawOptions, jpegOptions, mainExecutor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                        val uri = r.savedUri?.toString()
                        if (uri != null) {
                            savedUris.add(uri)
                            onAdditionalSaved?.invoke(uri)
                        }
                        if (savedCount.incrementAndGet() >= 2 && completed.compareAndSet(false, true)) {
                            // Prefer JPEG URI for MediaStore thumbnail compatibility; DNG is already saved alongside.
                            val primary = savedUris.lastOrNull { it.contains("image") } ?: savedUris.firstOrNull()
                            onResult(primary, null)
                        }
                    }

                    override fun onError(e: ImageCaptureException) {
                        if (completed.compareAndSet(false, true)) {
                            val fallback = savedUris.firstOrNull()
                            onResult(
                                fallback,
                                if (fallback != null) null else CaptureOutcomeMapper.photoErrorMessage(e.imageCaptureError, e.message),
                            )
                        }
                    }
                })
            }
        } catch (e: Exception) {
            onResult(null, "RAW capture failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Captures a temporary JPEG frame to cache for multi-frame stacking / HDR fusion without cluttering MediaStore. */
    fun takeToFile(
        capture: ImageCapture,
        file: java.io.File,
        mirrorHorizontal: Boolean = false,
        onResult: (file: java.io.File?, error: String?) -> Unit,
    ) {
        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = mirrorHorizontal
        }
        val options = ImageCapture.OutputFileOptions.Builder(file)
            .setMetadata(metadata)
            .build()
        try {
            capture.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) = onResult(file, null)
                override fun onError(e: ImageCaptureException) = onResult(
                    null,
                    CaptureOutcomeMapper.photoErrorMessage(e.imageCaptureError, e.message),
                )
            })
        } catch (e: Exception) {
            onResult(null, "Frame capture failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
