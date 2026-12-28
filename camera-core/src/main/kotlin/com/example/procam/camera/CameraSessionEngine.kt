package com.example.procam.camera

/** Snapshot of bound camera hardware facts returned by [CameraSessionPort.bind]. */
data class BoundCameraInfo(
    val front: Boolean,
    val canSwitch: Boolean,
    val hasFlash: Boolean,
    val exposure: Int,
    val exposureRange: IntRange,
    val qualities: List<VideoQuality>,
    val quality: VideoQuality?,
)

data class BindRequest(
    val mode: Mode,
    val front: Boolean,
    val quality: VideoQuality?,
    val rotation: Int,
)

sealed interface BindResult {
    data class Bound(val info: BoundCameraInfo) : BindResult
    data class Failed(val message: String) : BindResult
}

/** Small hardware-free port representing what [CameraSessionEngine] needs from CameraX. */
interface CameraSessionPort {
    val isProviderReady: Boolean
    fun loadProvider(onResult: (Result<Unit>) -> Unit)
    fun bind(request: BindRequest): BindResult
    fun unbindAll()
    fun clearObservers(ownerChanged: Boolean)
    fun enableTorch(on: Boolean)
    fun setFlashMode(on: Boolean)
    fun setExposure(index: Int): Boolean
    fun setTargetRotation(rotation: Int, mode: Mode, recordingIdle: Boolean)
    fun focus(x: Float, y: Float)
    fun zoomBy(factor: Float)
    fun takePhoto(onResult: (uri: String?, error: String?) -> Unit)
    fun startRecording(audio: Boolean, rotation: Int, callbacks: RecordingCallbacks)
    fun stopRecording()
}

interface RecordingCallbacks {
    fun onStarted()
    fun onDurationNanos(nanos: Long)
    fun onFinalized(savedUri: String?, hasError: Boolean, errorCode: Int)
}

fun interface StorageProbe {
    fun freeBytes(): Long?
}

/**
 * Pure Kotlin decision engine extracted from CameraXController.
 * Main-thread only. Guarantees:
 * - Recording shows as RECORDING only after Start callback.
 * - Unbind/rebind for app-initiated requests waits until Finalize.
 * - Unsupported actions are rejected cleanly without mutating state out of sync.
 */
class CameraSessionEngine(
    private val port: CameraSessionPort,
    private val storageProbe: StorageProbe,
    private val storagePolicy: StoragePolicy = StoragePolicy(),
    private val onStateChange: (CameraUiState) -> Unit,
    initialState: CameraUiState = CameraUiState(),
) {
    var state: CameraUiState = initialState
        private set

    private var attached = false
    private var loading = false
    private var hasBoundCamera = false
    private var rotation = 0

    private val recording = RecordingCoordinator(
        stopRecorder = { port.stopRecording() },
        onChange = { r -> update { it.copy(recording = r) } },
    )

    private inline fun update(transform: (CameraUiState) -> CameraUiState) {
        val next = transform(state)
        state = next
        onStateChange(next)
    }

    fun attach(ownerChanged: Boolean) {
        if (ownerChanged) {
            port.clearObservers(ownerChanged = true)
        }
        attached = true
        recording.whenIdle {
            if (!attached) return@whenIdle
            if (port.isProviderReady) performBind() else performLoad()
        }
    }

    fun detach() {
        port.clearObservers(ownerChanged = false)
        attached = false
        hasBoundCamera = false
        recording.whenIdle {
            port.unbindAll()
        }
    }

    fun release() = detach()

    fun retry() {
        if (state.busy || recording.state != Recording.IDLE) return
        update { it.copy(status = Status.INITIALIZING, message = null) }
        if (port.isProviderReady) performBind() else performLoad()
    }

    fun onBackground() {
        stopRecording()
        if (hasBoundCamera) {
            port.enableTorch(false)
            if (state.mode == Mode.VIDEO && state.flashOn) {
                update { it.copy(flashOn = false) }
            }
        }
    }

    fun onCameraState(open: Boolean, errorCode: Int?) {
        update { it.onCamera(open, errorCode) }
    }

    fun setMode(mode: Mode) {
        if (mode == state.mode) return
        reconfigure { it.copy(mode = mode) }
    }

    fun switchCamera() {
        if (!state.canSwitch) return
        reconfigure { it.copy(front = !it.front) }
    }

    fun setQuality(q: VideoQuality) {
        if (q !in state.qualities || q == state.quality) return
        reconfigure { it.copy(quality = q) }
    }

    fun setRotation(r: Int) {
        rotation = r
        port.setTargetRotation(r, state.mode, recording.state == Recording.IDLE)
    }

    fun toggleFlash() {
        if (!state.hasFlash || !hasBoundCamera) return
        val on = !state.flashOn
        if (state.mode == Mode.VIDEO) port.enableTorch(on) else port.setFlashMode(on)
        update { it.copy(flashOn = on) }
    }

    fun setExposure(index: Int) {
        if (!hasBoundCamera || index !in state.exposureRange) return
        if (!port.setExposure(index)) return
        update { it.copy(exposure = index) }
    }

    fun focus(x: Float, y: Float) {
        if (!hasBoundCamera) return
        port.focus(x, y)
    }

    fun zoomBy(factor: Float) {
        if (!hasBoundCamera || factor <= 0f || factor.isNaN()) return
        port.zoomBy(factor)
    }

    fun takePhoto(onComplete: (() -> Unit)? = null) {
        if (!hasBoundCamera || !state.canTakePhoto) {
            onComplete?.invoke()
            return
        }
        if (storagePolicy.level(storageProbe.freeBytes(), Mode.PHOTO) == StorageLevel.FULL) {
            update { it.copy(message = "Not enough storage for a photo") }
            onComplete?.invoke()
            return
        }
        update { it.copy(capturing = true, message = null) }
        port.takePhoto { uri, error ->
            update {
                it.copy(
                    capturing = false,
                    lastMedia = uri ?: it.lastMedia,
                    message = error ?: "Photo saved",
                )
            }
            onComplete?.invoke()
        }
    }

    fun startRecording(audio: Boolean) {
        if (!hasBoundCamera || !state.canStartRecording) return
        if (storagePolicy.level(storageProbe.freeBytes(), Mode.VIDEO) == StorageLevel.FULL) {
            update { it.copy(message = "Not enough storage to record") }
            return
        }
        if (!recording.request()) return
        port.setTargetRotation(rotation, Mode.VIDEO, recordingIdle = true)
        update { it.copy(seconds = 0, message = if (audio) null else "Recording without audio") }
        try {
            port.startRecording(audio, rotation, object : RecordingCallbacks {
                override fun onStarted() = recording.started()
                override fun onDurationNanos(nanos: Long) {
                    update { it.copy(seconds = nanos / 1_000_000_000L) }
                }
                override fun onFinalized(savedUri: String?, hasError: Boolean, errorCode: Int) {
                    val message = CaptureOutcomeMapper.videoFinalizeMessage(hasError, errorCode, savedUri)
                    update {
                        it.copy(
                            lastMedia = savedUri ?: it.lastMedia,
                            message = message,
                        )
                    }
                    recording.finalized()
                }
            })
        } catch (e: Exception) {
            update { it.copy(message = "Recording failed: ${e.message ?: e.javaClass.simpleName}") }
            recording.finalized()
        }
    }

    fun stopRecording() = recording.stop()

    fun currentStorageLevel(): StorageLevel = storagePolicy.level(storageProbe.freeBytes(), state.mode)

    fun refreshFreeBytes(): Long? = storageProbe.freeBytes()

    private fun reconfigure(change: (CameraUiState) -> CameraUiState) {
        if (state.busy || recording.state != Recording.IDLE) return
        update { change(it).copy(status = Status.INITIALIZING) }
        if (attached && port.isProviderReady) performBind()
    }

    private fun performLoad() {
        if (loading) return
        loading = true
        port.loadProvider { result ->
            loading = false
            result.onSuccess {
                if (attached) {
                    recording.whenIdle { if (attached) performBind() }
                }
            }.onFailure { e ->
                hasBoundCamera = false
                update { it.copy(status = Status.ERROR, message = "Camera unavailable: ${e.message}") }
            }
        }
    }

    private fun performBind() {
        if (!attached) return
        val result = port.bind(
            BindRequest(
                mode = state.mode,
                front = state.front,
                quality = state.quality,
                rotation = rotation,
            )
        )
        when (result) {
            is BindResult.Bound -> {
                hasBoundCamera = true
                val info = result.info
                update {
                    it.copy(
                        status = Status.INITIALIZING,
                        front = info.front,
                        canSwitch = info.canSwitch,
                        hasFlash = info.hasFlash,
                        flashOn = false,
                        exposure = info.exposure,
                        exposureRange = info.exposureRange,
                        qualities = info.qualities,
                        quality = info.quality,
                        message = null,
                    )
                }
            }
            is BindResult.Failed -> {
                hasBoundCamera = false
                update { it.copy(status = Status.ERROR, message = result.message) }
            }
        }
    }
}
