package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeCameraSessionPort : CameraSessionPort {
    override var isProviderReady: Boolean = false
    var loadCallback: ((Result<Unit>) -> Unit)? = null
    var bindResult: BindResult = BindResult.Bound(
        BoundCameraInfo(
            front = false,
            canSwitch = true,
            hasFlash = true,
            exposure = 0,
            exposureRange = -4..4,
            qualities = listOf(VideoQuality.FHD, VideoQuality.HD),
            quality = VideoQuality.FHD,
        )
    )
    var bindCount = 0
    var unbindCount = 0
    var stopCount = 0
    var torchOn: Boolean? = null
    var flashOn: Boolean? = null
    var exposureResult = true
    var lastExposure: Int? = null
    var lastCallbacks: RecordingCallbacks? = null
    var lastPhotoCallback: ((String?, String?) -> Unit)? = null
    var observerClears = mutableListOf<Boolean>()
    var failStartRecording = false
    var lastBindRequest: BindRequest? = null

    override fun loadProvider(onResult: (Result<Unit>) -> Unit) {
        loadCallback = onResult
    }

    override fun bind(request: BindRequest): BindResult {
        bindCount++
        lastBindRequest = request
        return bindResult
    }

    override fun unbindAll() { unbindCount++ }
    override fun clearObservers(ownerChanged: Boolean) { observerClears += ownerChanged }
    override fun enableTorch(on: Boolean) { torchOn = on }
    override fun setFlashMode(on: Boolean) { flashOn = on }
    override fun setExposure(index: Int): Boolean {
        if (!exposureResult) return false
        lastExposure = index
        return true
    }
    override fun setTargetRotation(rotation: Int, mode: Mode, recordingIdle: Boolean) {}
    override fun focus(x: Float, y: Float) {}
    override fun zoomBy(factor: Float) {}
    override fun takePhoto(onResult: (uri: String?, error: String?) -> Unit) {
        lastPhotoCallback = onResult
    }
    override fun startRecording(audio: Boolean, rotation: Int, callbacks: RecordingCallbacks) {
        if (failStartRecording) throw IllegalStateException("recorder dead")
        lastCallbacks = callbacks
    }
    override fun stopRecording() { stopCount++ }
}

class CameraSessionEngineTest {
    private val port = FakeCameraSessionPort()
    private var freeBytes: Long? = 10_000_000_000L
    private val states = mutableListOf<CameraUiState>()
    private val engine = CameraSessionEngine(port, { freeBytes }, StoragePolicy(), states::add)

    private fun attachAndOpen(mode: Mode = Mode.PHOTO) {
        engine.attach(ownerChanged = false)
        port.isProviderReady = true
        port.loadCallback!!.invoke(Result.success(Unit))
        engine.onCameraState(open = true, errorCode = null)
        if (mode != Mode.PHOTO) {
            engine.setMode(mode)
            engine.onCameraState(open = true, errorCode = null)
        }
    }

    @Test fun recordingOnlyActiveAfterStartAndUnbindWaitsForFinalize() {
        attachAndOpen(Mode.VIDEO)
        engine.startRecording(audio = true)
        assertEquals(Recording.PREPARING, engine.state.recording)

        // App-initiated rebind / detach must NOT unbind until finalize!
        engine.detach()
        assertEquals(0, port.unbindCount)
        assertEquals(1, port.stopCount)
        assertEquals(Recording.STOPPING, engine.state.recording)

        // Late start event after stop request is ignored.
        port.lastCallbacks!!.onStarted()
        assertEquals(Recording.STOPPING, engine.state.recording)

        port.lastCallbacks!!.onFinalized("content://video/1", hasError = false, errorCode = 0)
        assertEquals(Recording.IDLE, engine.state.recording)
        assertEquals("content://video/1", engine.state.lastMedia)
        assertEquals("Video saved", engine.state.message)
        assertEquals(1, port.unbindCount)
    }

    @Test fun loadFailureAndRetryRecover() {
        engine.attach(ownerChanged = false)
        port.loadCallback!!.invoke(Result.failure(RuntimeException("boom")))
        assertEquals(Status.ERROR, engine.state.status)

        engine.retry()
        port.isProviderReady = true
        port.loadCallback!!.invoke(Result.success(Unit))
        assertEquals(1, port.bindCount)
        engine.onCameraState(open = true, errorCode = null)
        assertEquals(Status.READY, engine.state.status)
    }

    @Test fun lowStorageBlocksCapture() {
        attachAndOpen(Mode.PHOTO)
        freeBytes = 1_000L
        engine.takePhoto()
        assertFalse(engine.state.capturing)
        assertEquals("Not enough storage for a photo", engine.state.message)

        engine.setMode(Mode.VIDEO)
        engine.onCameraState(open = true, errorCode = null)
        freeBytes = 100_000_000L
        engine.startRecording(audio = true)
        assertEquals(Recording.IDLE, engine.state.recording)
        assertEquals("Not enough storage to record", engine.state.message)
    }

    @Test fun controlsRespectBoundsFlashAndBackground() {
        attachAndOpen(Mode.VIDEO)
        engine.toggleFlash()
        assertEquals(true, port.torchOn)
        assertTrue(engine.state.flashOn)

        engine.onBackground()
        assertEquals(false, port.torchOn)
        assertFalse(engine.state.flashOn)

        engine.setExposure(99)
        assertNull(port.lastExposure)
        engine.setExposure(2)
        assertEquals(2, port.lastExposure)
        assertEquals(2, engine.state.exposure)

        port.exposureResult = false
        engine.setExposure(3)
        assertEquals(2, engine.state.exposure) // unchanged when backend rejects
    }

    @Test fun modeSwitchAndQualityBlockedWhileRecording() {
        attachAndOpen(Mode.VIDEO)
        engine.startRecording(audio = true)
        port.lastCallbacks!!.onStarted()
        assertEquals(Recording.RECORDING, engine.state.recording)

        val bindsBefore = port.bindCount
        engine.setMode(Mode.PHOTO)
        engine.switchCamera()
        engine.setQuality(VideoQuality.HD)
        assertEquals(bindsBefore, port.bindCount)
        assertEquals(Mode.VIDEO, engine.state.mode)
        assertFalse(engine.state.front)
        assertEquals(VideoQuality.FHD, engine.state.quality)
    }

    @Test fun synchronousStartFailureResetsToIdle() {
        attachAndOpen(Mode.VIDEO)
        port.failStartRecording = true
        engine.startRecording(audio = true)
        assertEquals(Recording.IDLE, engine.state.recording)
        assertTrue(engine.state.message!!.startsWith("Recording failed:"))
    }

    @Test fun ownerChangeClearsObserversFirst() {
        engine.attach(ownerChanged = false)
        engine.attach(ownerChanged = true)
        assertEquals(listOf(true), port.observerClears)
    }

    @Test fun finalizeErrorMappings() {
        assertEquals("Video saved", CaptureOutcomeMapper.videoFinalizeMessage(false, 0, "u"))
        assertEquals("Storage full; video saved", CaptureOutcomeMapper.videoFinalizeMessage(true, CaptureErrorCodes.VIDEO_INSUFFICIENT_STORAGE, "u"))
        assertEquals("Storage full; video not saved", CaptureOutcomeMapper.videoFinalizeMessage(true, CaptureErrorCodes.VIDEO_INSUFFICIENT_STORAGE, null))
        assertEquals("Recording stopped early; video saved", CaptureOutcomeMapper.videoFinalizeMessage(true, CaptureErrorCodes.VIDEO_SOURCE_INACTIVE, "u"))
        assertEquals("Could not create the video in the gallery", CaptureOutcomeMapper.videoFinalizeMessage(true, CaptureErrorCodes.VIDEO_INVALID_OUTPUT_OPTIONS, null))
        assertEquals("Too short or no data; nothing saved", CaptureOutcomeMapper.videoFinalizeMessage(true, CaptureErrorCodes.VIDEO_NO_VALID_DATA, null))
    }
}
