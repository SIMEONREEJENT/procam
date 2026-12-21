package com.example.procam.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.StateFlow

interface CameraController {
    val state: StateFlow<CameraUiState>
    fun attach(lifecycleOwner: LifecycleOwner, previewView: PreviewView)
    fun detach(lifecycleOwner: LifecycleOwner)
    fun retry()
    fun onBackground()
    fun release()
    fun setMode(mode: Mode)
    fun switchCamera()
    fun setQuality(q: VideoQuality)
    fun setRotation(r: Int)
    fun toggleFlash()
    fun setExposure(index: Int)
    fun focus(x: Float, y: Float)
    fun zoomBy(factor: Float)
    fun takePhoto()
    fun startRecording(audio: Boolean)
    fun stopRecording()
}
