package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingCoordinatorTest {
    private var stops = 0
    private val c = RecordingCoordinator({ stops++ }, {})

    @Test fun rapidStartAndStop() {
        assertEquals(true, c.request())
        assertEquals(false, c.request())
        c.stop(); c.stop(); c.started()
        assertEquals(1, stops)
        assertEquals(Recording.STOPPING, c.state)
        c.finalized()
        assertEquals(Recording.IDLE, c.state)
    }
    @Test fun unbindWaitsForFinalize() {
        var released = 0
        var bound = 0
        c.request(); c.started()
        c.whenIdle { released++ }
        c.whenIdle { bound++ }
        assertEquals(0, released + bound)
        c.finalized()
        assertEquals(0, released)
        assertEquals(1, bound)
        assertEquals(1, stops)
    }
    @Test fun lateOrDuplicateEventsDoNotEmitTransitions() {
        val changes = mutableListOf<Recording>()
        val guarded = RecordingCoordinator({}, changes::add)
        guarded.started() // no start request exists
        guarded.finalized() // no recording exists
        assertEquals(emptyList<Recording>(), changes)

        guarded.request()
        guarded.stop()
        guarded.started() // late CameraX Start after stop request
        assertEquals(listOf(Recording.PREPARING, Recording.STOPPING), changes)
        guarded.finalized()
        guarded.finalized() // duplicate finalize is ignored
        assertEquals(listOf(Recording.PREPARING, Recording.STOPPING, Recording.IDLE), changes)
    }

    @Test fun idleRunsImmediatelyAndStopIsIgnored() {
        var ran = 0
        c.stop(); c.whenIdle { ran++ }
        assertEquals(1, ran)
        assertEquals(0, stops)
    }
}
