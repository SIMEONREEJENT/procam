package com.example.procam.camera

val CameraUiState.canTakePhoto get() = mode == Mode.PHOTO && status == Status.READY && !busy
val CameraUiState.canStartRecording get() = mode == Mode.VIDEO && status == Status.READY && !busy

fun CameraUiState.onCamera(open: Boolean, error: Int?) = when {
    error != null -> copy(status = Status.ERROR,
        message = "Camera error $error. Close other camera apps, then retry.")
    open -> copy(status = Status.READY, message = if (status == Status.ERROR) null else message)
    else -> copy(status = Status.INITIALIZING)
}
