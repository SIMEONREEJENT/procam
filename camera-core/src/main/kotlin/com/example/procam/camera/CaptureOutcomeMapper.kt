package com.example.procam.camera

/** Error codes mirrored from CameraX ImageCapture / VideoRecordEvent.Finalize constants. */
object CaptureErrorCodes {
    const val PHOTO_FILE_IO = 1
    const val PHOTO_CAMERA_CLOSED = 3

    const val VIDEO_NONE = 0
    const val VIDEO_INVALID_OUTPUT_OPTIONS = 5
    const val VIDEO_INSUFFICIENT_STORAGE = 3
    const val VIDEO_SOURCE_INACTIVE = 4
    const val VIDEO_NO_VALID_DATA = 8
}

object CaptureOutcomeMapper {
    fun photoErrorMessage(code: Int, detail: String?): String = when (code) {
        CaptureErrorCodes.PHOTO_FILE_IO -> "Could not save the photo to the gallery"
        CaptureErrorCodes.PHOTO_CAMERA_CLOSED -> "Camera closed before the photo was taken"
        else -> "Photo failed: ${detail ?: "error $code"}"
    }

    fun isUsableVideo(hasError: Boolean, errorCode: Int): Boolean =
        !hasError ||
            errorCode == CaptureErrorCodes.VIDEO_SOURCE_INACTIVE ||
            errorCode == CaptureErrorCodes.VIDEO_INSUFFICIENT_STORAGE

    fun videoFinalizeMessage(hasError: Boolean, errorCode: Int, savedUri: String?): String = when {
        !hasError -> "Video saved"
        errorCode == CaptureErrorCodes.VIDEO_INSUFFICIENT_STORAGE ->
            if (savedUri != null) "Storage full; video saved" else "Storage full; video not saved"
        savedUri != null -> "Recording stopped early; video saved"
        errorCode == CaptureErrorCodes.VIDEO_INVALID_OUTPUT_OPTIONS ->
            "Could not create the video in the gallery"
        errorCode == CaptureErrorCodes.VIDEO_NO_VALID_DATA ->
            "Too short or no data; nothing saved"
        else -> "Recording failed (error $errorCode)"
    }
}
