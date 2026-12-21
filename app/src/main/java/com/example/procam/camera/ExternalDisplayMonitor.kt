package com.example.procam.camera

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Detects connected HDMI / USB-C DP / wireless presentation external monitors. */
class ExternalDisplayMonitor(context: Context) {
    private val displayManager = context.applicationContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false

    private val _displays = MutableStateFlow<List<ExternalDisplayInfo>>(emptyList())
    val displays = _displays.asStateFlow()

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refresh()
        override fun onDisplayRemoved(displayId: Int) = refresh()
        override fun onDisplayChanged(displayId: Int) = refresh()
    }

    fun start() {
        if (registered) return
        registered = true
        displayManager.registerDisplayListener(listener, handler)
        refresh()
    }

    fun stop() {
        if (!registered) return
        registered = false
        displayManager.unregisterDisplayListener(listener)
    }

    fun refresh() {
        val list = displayManager.displays
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
            .map { d ->
                val mode = d.mode
                ExternalDisplayInfo(
                    displayId = d.displayId,
                    name = d.name ?: "External Display",
                    width = mode.physicalWidth,
                    height = mode.physicalHeight,
                    refreshRateHz = mode.refreshRate,
                    isPresentation = (d.flags and Display.FLAG_PRESENTATION) != 0,
                )
            }
        _displays.value = list
    }
}
