package com.example.procam.camera

import com.example.procam.camera.Recording.*
import com.example.procam.camera.RecordingEvent.*
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreTest {
    @Test fun recordsOnlyAfterStartConfirmed() {
        assertEquals(PREPARING, IDLE.next(REQUEST))
        assertEquals(RECORDING, PREPARING.next(STARTED))
        assertEquals(IDLE, IDLE.next(STARTED))
    }
    @Test fun stopAndFailurePaths() {
        assertEquals(STOPPING, PREPARING.next(STOP))
        assertEquals(STOPPING, STOPPING.next(STARTED))
        assertEquals(IDLE, PREPARING.next(FINALIZED))
        assertEquals(IDLE, IDLE.next(STOP))
    }
    @Test fun busy() {
        assertEquals(false, CameraUiState().busy)
        assertEquals(true, CameraUiState(recording = PREPARING).busy)
        assertEquals(true, CameraUiState(capturing = true).busy)
    }
    @Test fun quality() {
        val s = listOf(VideoQuality.HD, VideoQuality.FHD)
        assertEquals(VideoQuality.HD, CameraConfig.resolveQuality(VideoQuality.HD, s))
        assertEquals(VideoQuality.FHD, CameraConfig.resolveQuality(VideoQuality.UHD, s))
        assertEquals(null, CameraConfig.resolveQuality(null, emptyList()))
    }
    @Test fun lens() {
        assertEquals(null, CameraConfig.resolveFront(false, false, false))
        assertEquals(true, CameraConfig.resolveFront(false, false, true))
        assertEquals(false, CameraConfig.resolveFront(true, true, false))
    }
    @Test fun duration() = assertEquals("01:01:05", formatDuration(3665))
}
