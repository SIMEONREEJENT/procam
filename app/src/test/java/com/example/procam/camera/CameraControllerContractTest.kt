package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the controller contract and UI-observable state using a hardware-free test double. */
class CameraControllerContractTest {
    private val camera = FakeCameraController()

    @Test fun commandsAreForwardableWithoutHardware() {
        camera.setMode(Mode.VIDEO)
        camera.switchCamera()
        camera.setQuality(VideoQuality.FHD)
        camera.setRotation(90)
        camera.toggleFlash()
        camera.setExposure(2)
        camera.focus(.25f, .75f)
        camera.zoomBy(1.5f)
        camera.startRecording(audio = false)
        assertEquals(Recording.PREPARING, camera.state.value.recording)
        camera.confirmRecordingStarted()
        assertEquals(Recording.RECORDING, camera.state.value.recording)
        camera.stopRecording()
        assertEquals(Recording.STOPPING, camera.state.value.recording)
        camera.confirmRecordingFinalized()

        assertEquals(
            listOf("mode:VIDEO", "switch", "quality:FHD", "rotation:90", "flash",
                "exposure:2", "focus:0.25,0.75", "zoom:1.5", "record:false", "stop"),
            camera.calls,
        )
        assertEquals(Mode.VIDEO, camera.state.value.mode)
        assertTrue(camera.state.value.front)
        assertEquals(VideoQuality.FHD, camera.state.value.quality)
        assertEquals(2, camera.state.value.exposure)
        assertTrue(camera.state.value.flashOn)
        assertEquals(Recording.IDLE, camera.state.value.recording)
    }

    @Test fun captureAndLifecycleCommandsAreObservable() {
        camera.takePhoto()
        camera.startRecording(audio = true)
        camera.onBackground()
        assertEquals(Recording.STOPPING, camera.state.value.recording)
        camera.confirmRecordingFinalized()
        camera.retry()
        camera.release()

        assertEquals("fake://photo", camera.state.value.lastMedia)
        assertEquals(Recording.IDLE, camera.state.value.recording)
        assertEquals(listOf("photo", "record:true", "background", "stop", "retry", "release"), camera.calls)
    }
}
