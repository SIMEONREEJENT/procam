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

    fun getPresentationDisplay(displayId: Int): Display? =
        displayManager.getDisplay(displayId)?.takeIf { it.displayId != Display.DEFAULT_DISPLAY }
}

/**
 * Clean, HUD-free HDMI / USB-C monitor Presentation.
 * Shows live mirrored preview frames pushed via [updateFrame] so the primary camera stream
 * stays uninterrupted on devices whose HAL cannot bind a second concurrent Preview surface.
 */
class ExternalCleanFeedPresentation(
    outerContext: Context,
    display: Display,
) : android.app.Presentation(outerContext, display) {
    private var imageView: android.widget.ImageView? = null
    private var statusText: android.widget.TextView? = null

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val root = android.widget.FrameLayout(context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        val iv = android.widget.ImageView(context).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        val tv = android.widget.TextView(context).apply {
            text = "ProCam Clean Feed Ready"
            setTextColor(android.graphics.Color.argb(160, 255, 255, 255))
            textSize = 18f
            gravity = android.view.Gravity.CENTER
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER,
            )
        }
        root.addView(iv)
        root.addView(tv)
        setContentView(root)
        imageView = iv
        statusText = tv
    }

    fun updateFrame(bitmap: android.graphics.Bitmap) {
        statusText?.visibility = android.view.View.GONE
        imageView?.setImageBitmap(bitmap)
    }
}
