package com.example.procam.camera

enum class Mode { PHOTO, VIDEO }
enum class Status { INITIALIZING, READY, ERROR }
enum class Recording { IDLE, PREPARING, RECORDING, STOPPING }
enum class RecordingEvent { REQUEST, STARTED, STOP, FINALIZED }
enum class VideoQuality(val label: String) { UHD("4K"), FHD("1080p"), HD("720p"), SD("480p") }

/** Invalid events leave the state unchanged. */
fun Recording.next(e: RecordingEvent) = when (e) {
    RecordingEvent.REQUEST -> if (this == Recording.IDLE) Recording.PREPARING else this
    RecordingEvent.STARTED -> if (this == Recording.PREPARING) Recording.RECORDING else this
    RecordingEvent.STOP -> if (this == Recording.IDLE) this else Recording.STOPPING
    RecordingEvent.FINALIZED -> Recording.IDLE
}

data class CameraUiState(
    val status: Status = Status.INITIALIZING,
    val mode: Mode = Mode.PHOTO,
    val front: Boolean = false,
    val canSwitch: Boolean = false,
    val hasFlash: Boolean = false,
    val flashOn: Boolean = false,
    val exposure: Int = 0,
    val exposureRange: IntRange = 0..0,
    val capturing: Boolean = false,
    val recording: Recording = Recording.IDLE,
    val seconds: Long = 0,
    val qualities: List<VideoQuality> = emptyList(),
    val quality: VideoQuality? = null,
    val lastMedia: String? = null,
    val message: String? = null,
) {
    val busy get() = capturing || recording != Recording.IDLE
}
