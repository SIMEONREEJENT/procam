package com.example.procam.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Test double only. It never opens a device camera or creates media. */
internal class FakeCameraController : CameraController {
    private val mutableState = MutableStateFlow(CameraUiState(status = Status.READY))
    override val state = mutableState.asStateFlow()
    val calls = mutableListOf<String>()

    override fun attach(lifecycleOwner: LifecycleOwner, previewView: PreviewView) { calls += "attach" }
    override fun detach(lifecycleOwner: LifecycleOwner) { calls += "detach" }
    override fun retry() { calls += "retry" }
    override fun onBackground() { calls += "background"; stopRecording() }
    override fun release() { calls += "release" }
    override fun setMode(mode: Mode) { calls += "mode:$mode"; mutableState.value = state.value.copy(mode = mode) }
    override fun switchCamera() { calls += "switch"; mutableState.value = state.value.copy(front = !state.value.front) }
    override fun setQuality(q: VideoQuality) { calls += "quality:$q"; mutableState.value = state.value.copy(quality = q) }
    override fun setRotation(r: Int) { calls += "rotation:$r" }
    override fun toggleFlash() { calls += "flash"; mutableState.value = state.value.copy(flashOn = !state.value.flashOn) }
    override fun setExposure(index: Int) { calls += "exposure:$index"; mutableState.value = state.value.copy(exposure = index) }
    override fun focus(x: Float, y: Float) { calls += "focus:$x,$y" }
    override fun zoomBy(factor: Float) { calls += "zoom:$factor" }
    override fun takePhoto() { calls += "photo"; mutableState.value = state.value.copy(lastMedia = "fake://photo") }

    // Respects Rule 3: Start event must be confirmed before showing RECORDING.
    override fun startRecording(audio: Boolean) {
        calls += "record:$audio"
        mutableState.value = state.value.copy(recording = state.value.recording.next(RecordingEvent.REQUEST))
    }

    override fun stopRecording() {
        calls += "stop"
        mutableState.value = state.value.copy(recording = state.value.recording.next(RecordingEvent.STOP))
    }

    fun confirmRecordingStarted() {
        mutableState.value = state.value.copy(recording = state.value.recording.next(RecordingEvent.STARTED))
    }

    fun confirmRecordingFinalized() {
        mutableState.value = state.value.copy(recording = state.value.recording.next(RecordingEvent.FINALIZED))
    }
}
