package com.example.procam.camera

object CameraConfig {
    const val ALBUM = "ProCam"

    fun resolveQuality(requested: VideoQuality?, supported: List<VideoQuality>) =
        requested?.takeIf { it in supported } ?: supported.minByOrNull { it.ordinal }

    /** Returns whether to use the front lens, or null if there is no camera. */
    fun resolveFront(requested: Boolean, hasBack: Boolean, hasFront: Boolean) = when {
        !hasBack && !hasFront -> null
        requested -> hasFront
        else -> !hasBack
    }
}

fun formatDuration(s: Long) = "%02d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
