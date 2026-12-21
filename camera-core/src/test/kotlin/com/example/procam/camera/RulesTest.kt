package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class RulesTest {
    private val photo = CameraUiState(status = Status.READY)
    private val video = photo.copy(mode = Mode.VIDEO)

    @Test fun repeatedPhotoIsRejected() {
        assertEquals(true, photo.canTakePhoto)
        assertEquals(false, photo.copy(capturing = true).canTakePhoto)
    }
    @Test fun repeatedRecordIsRejected() {
        assertEquals(true, video.canStartRecording)
        val started = video.copy(recording = video.recording.next(RecordingEvent.REQUEST))
        assertEquals(false, started.canStartRecording)
        assertEquals(false, photo.canStartRecording)
    }
    @Test fun errorThenRecovery() {
        val failed = photo.onCamera(false, 3)
        assertEquals(Status.ERROR, failed.status)
        assertEquals(false, failed.canTakePhoto)
        val recovered = failed.onCamera(true, null)
        assertEquals(Status.READY, recovered.status)
        assertEquals(null, recovered.message)
    }
    @Test fun storage() {
        val p = StoragePolicy(minPhoto = 10, minVideo = 100, warnBelow = 1000)
        assertEquals(StorageLevel.OK, p.level(1000, Mode.VIDEO))
        assertEquals(StorageLevel.LOW, p.level(50, Mode.PHOTO))
        assertEquals(StorageLevel.FULL, p.level(50, Mode.VIDEO))
        assertEquals(StorageLevel.UNKNOWN, p.level(null, Mode.VIDEO))
    }
}
