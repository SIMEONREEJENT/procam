package com.example.procam.camera

enum class VideoBitratePreset(val label: String, val multiplier: Float) {
    AUTO("Auto", 0f),
    STANDARD("Standard", 1.0f),
    HIGH("High", 1.6f),
    ULTRA("Ultra", 2.4f),
}

enum class VideoPauseState { ACTIVE, PAUSED }

data class VideoConfig(
    val quality: VideoQuality = VideoQuality.FHD,
    val resolution: Size2D? = null,
    val fps: Int? = null,
    val bitratePreset: VideoBitratePreset = VideoBitratePreset.AUTO,
    val stabilization: StabilizationMode = StabilizationMode.OFF,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR,
    val audioEnabled: Boolean = true,
    val mirrorFrontCamera: Boolean = true,
) {
    /** Target encoding bitrate in bps, or null when AUTO (let encoder decide). */
    fun targetBitrateBps(): Int? {
        if (bitratePreset == VideoBitratePreset.AUTO) return null
        val base = when (quality) {
            VideoQuality.UHD -> 35_000_000
            VideoQuality.FHD -> 16_000_000
            VideoQuality.HD -> 8_000_000
            VideoQuality.SD -> 4_000_000
        }
        val fpsScale = when (fps) {
            50, 60 -> 1.45f
            else -> 1.0f
        }
        val hdrScale = if (dynamicRange != DynamicRangeType.SDR) 1.25f else 1.0f
        return (base * bitratePreset.multiplier * fpsScale * hdrScale).toInt()
    }
}

data class VideoConfigResolution(
    val effective: VideoConfig,
    val warnings: List<String> = emptyList(),
)

data class RecordedVideoMetadata(
    val uri: String,
    val width: Int?,
    val height: Int?,
    val fps: Float?,
    val bitrateBps: Long?,
    val durationMs: Long?,
    val mimeType: String?,
    val rotationDegrees: Int?,
    val isHdr: Boolean,
    val hasAudio: Boolean,
)

data class VideoMetadataDiff(
    val field: String,
    val requested: String,
    val actual: String,
)

object VideoEngineRules {
    val STANDARD_FPS = listOf(24, 25, 30, 50, 60)

    /** Resolves a requested [VideoConfig] strictly against what [caps] reports as supported. */
    fun resolveConfig(requested: VideoConfig, caps: LensCapabilities): VideoConfigResolution {
        val warnings = mutableListOf<String>()

        val quality = CameraConfig.resolveQuality(requested.quality, caps.videoQualities)
            ?: requested.quality.also { warnings += "No supported video quality reported" }
        if (quality != requested.quality) {
            warnings += "${requested.quality.label} unsupported; fell back to ${quality.label}"
        }

        val resolution = requested.resolution?.takeIf { it in caps.videoResolutions }
            ?: caps.resolutionFpsCombos.firstOrNull { it.quality == quality }?.size
            ?: defaultSizeForQuality(quality, caps.videoResolutions)
        if (requested.resolution != null && requested.resolution != resolution) {
            warnings += "Resolution ${requested.resolution} unsupported; using ${resolution ?: quality.label}"
        }

        val supportedFps = caps.supportedVideoFps(resolution)
            .ifEmpty { caps.supportedVideoFps() }
        val fps = when {
            requested.fps == null -> null
            requested.fps in supportedFps -> requested.fps
            else -> {
                warnings += "${requested.fps} fps unsupported${resolution?.let { " at $it" } ?: ""}; falling back to auto"
                null
            }
        }

        val stabilization = if (caps.supportsStabilization(requested.stabilization)) {
            requested.stabilization
        } else {
            warnings += "Stabilization ${requested.stabilization} unsupported; turned off"
            StabilizationMode.OFF
        }

        val dynamicRange = if (caps.supportsDynamicRange(requested.dynamicRange)) {
            requested.dynamicRange
        } else {
            warnings += "Dynamic range ${requested.dynamicRange} unsupported; using SDR"
            DynamicRangeType.SDR
        }

        return VideoConfigResolution(
            effective = requested.copy(
                quality = quality,
                resolution = resolution,
                fps = fps,
                stabilization = stabilization,
                dynamicRange = dynamicRange,
            ),
            warnings = warnings,
        )
    }

    /** Compares requested config vs actual recorded file metadata. */
    fun compareWithActual(requested: VideoConfig, actual: RecordedVideoMetadata): List<VideoMetadataDiff> {
        val diffs = mutableListOf<VideoMetadataDiff>()
        if (requested.resolution != null && actual.width != null && actual.height != null) {
            // Account for 90/270 rotation swapping encoded dimensions vs displayed dimensions.
            val req = requested.resolution
            val matches = (actual.width == req.width && actual.height == req.height) ||
                (actual.width == req.height && actual.height == req.width)
            if (!matches) {
                diffs += VideoMetadataDiff("Resolution", "${req.width}x${req.height}", "${actual.width}x${actual.height}")
            }
        }
        if (requested.fps != null && actual.fps != null) {
            if (kotlin.math.abs(actual.fps - requested.fps) > 1.5f) {
                diffs += VideoMetadataDiff("Frame rate", "${requested.fps} fps", "%.2f fps".format(actual.fps))
            }
        }
        val reqBitrate = requested.targetBitrateBps()
        if (reqBitrate != null && actual.bitrateBps != null) {
            val deltaRatio = kotlin.math.abs(actual.bitrateBps - reqBitrate).toDouble() / reqBitrate.toDouble()
            if (deltaRatio > 0.25) {
                diffs += VideoMetadataDiff(
                    "Bitrate",
                    "%.1f Mbps".format(reqBitrate / 1_000_000.0),
                    "%.1f Mbps".format(actual.bitrateBps / 1_000_000.0),
                )
            }
        }
        if ((requested.dynamicRange != DynamicRangeType.SDR) != actual.isHdr) {
            diffs += VideoMetadataDiff(
                "Dynamic range",
                requested.dynamicRange.name,
                if (actual.isHdr) "HDR" else "SDR",
            )
        }
        return diffs
    }

    private fun defaultSizeForQuality(quality: VideoQuality, sizes: List<Size2D>): Size2D? {
        val targetHeight = when (quality) {
            VideoQuality.UHD -> 2160
            VideoQuality.FHD -> 1080
            VideoQuality.HD -> 720
            VideoQuality.SD -> 480
        }
        return sizes.firstOrNull { it.height == targetHeight || it.width == targetHeight }
    }
}

/** Pure pause/resume coordinator bound to [Recording] state. */
class VideoPauseController {
    var pauseState: VideoPauseState = VideoPauseState.ACTIVE
        private set

    fun canPause(recording: Recording): Boolean =
        recording == Recording.RECORDING && pauseState == VideoPauseState.ACTIVE

    fun canResume(recording: Recording): Boolean =
        recording == Recording.RECORDING && pauseState == VideoPauseState.PAUSED

    fun onPaused(recording: Recording): Boolean {
        if (!canPause(recording)) return false
        pauseState = VideoPauseState.PAUSED
        return true
    }

    fun onResumed(recording: Recording): Boolean {
        if (!canResume(recording)) return false
        pauseState = VideoPauseState.ACTIVE
        return true
    }

    fun reset() {
        pauseState = VideoPauseState.ACTIVE
    }
}
