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
        onResult: (uri: String?, error: String?) -> Unit,
    ) {
        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = mirrorHorizontal
        }
        val options = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            mediaValues("IMG", "image/jpeg", "Pictures"),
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
     * CameraX 1.4.1 does not provide OUTPUT_FORMAT_RAW / OUTPUT_FORMAT_RAW_JPEG.
     * Reports unsupported honestly rather than writing a fake DNG or silently capturing JPEG.
     */
    fun takeRaw(
        capture: ImageCapture,
        rawPlusJpeg: Boolean,
        mirrorHorizontal: Boolean = false,
        onResult: (uri: String?, error: String?) -> Unit,
    ) {
        onResult(null, "RAW/DNG capture is unavailable on CameraX 1.4.1 (requires CameraX 1.5+ or a Camera2 capture path)")
    }
}
