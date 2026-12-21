package com.example.procam.camera

/** Main-thread only. Orders start, stop, finalize and any camera work that must wait for them. */
class RecordingCoordinator(
    private val stopRecorder: () -> Unit,
    private val onChange: (Recording) -> Unit,
) {
    var state = Recording.IDLE
        private set
    private var pending: (() -> Unit)? = null

    private fun move(e: RecordingEvent) {
        state = state.next(e)
        onChange(state)
    }

    fun request(): Boolean {
        if (state != Recording.IDLE) return false
        move(RecordingEvent.REQUEST)
        return true
    }

    fun started() {
        // A late Start event after STOP was requested must not emit another transition.
        if (state != Recording.PREPARING) return
        move(RecordingEvent.STARTED)
    }

    fun stop() {
        if (state == Recording.IDLE || state == Recording.STOPPING) return
        move(RecordingEvent.STOP)
        stopRecorder()
    }

    fun finalized() {
        if (state == Recording.IDLE) return
        move(RecordingEvent.FINALIZED)
        val action = pending
        pending = null
        action?.invoke()
    }

    /** Runs now if idle, otherwise stops and runs after finalize. The latest request wins. */
    fun whenIdle(action: () -> Unit) {
        if (state == Recording.IDLE) return action()
        pending = action
        stop()
    }
}
