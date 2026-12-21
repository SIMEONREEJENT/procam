package com.example.procam.camera

enum class PhotoAspectRatio(val label: String, val width: Int, val height: Int) {
    RATIO_4_3("4:3", 4, 3),
    RATIO_16_9("16:9", 16, 9),
    RATIO_1_1("1:1", 1, 1),
}

enum class PhotoFormat(val label: String) {
    JPEG("JPEG"),
    RAW_DNG("RAW (DNG)"),
    RAW_PLUS_JPEG("RAW+JPEG"),
}

enum class PhotoTimer(val label: String, val seconds: Int) {
    OFF("Off", 0),
    S3("3s", 3),
    S10("10s", 10),
}

enum class PhotoExtensionMode(val label: String) {
    NONE("Off"),
    HDR("HDR"),
    NIGHT("Night"),
    BOKEH("Portrait"),
    AUTO("Auto"),
}

data class BurstConfig(
    val count: Int = 1,
    val intervalMs: Long = 150L,
) {
    init {
        require(count >= 1) { "burst count must be >= 1" }
        require(intervalMs >= 0L) { "burst interval must be >= 0" }
    }
}

data class PhotoConfig(
    val aspectRatio: PhotoAspectRatio = PhotoAspectRatio.RATIO_4_3,
    val resolution: Size2D? = null,
    val format: PhotoFormat = PhotoFormat.JPEG,
    val timer: PhotoTimer = PhotoTimer.OFF,
    val burst: BurstConfig = BurstConfig(),
    val extensionMode: PhotoExtensionMode = PhotoExtensionMode.NONE,
    val mirrorFrontCamera: Boolean = true,
)

data class PhotoConfigResolution(
    val effective: PhotoConfig,
    val warnings: List<String> = emptyList(),
)

object PhotoEngineRules {
    fun resolveConfig(
        requested: PhotoConfig,
        lens: LensCapabilities,
        availableExtensions: Set<PhotoExtensionMode> = setOf(PhotoExtensionMode.NONE),
    ): PhotoConfigResolution {
        val warnings = mutableListOf<String>()

        val format = when (requested.format) {
            PhotoFormat.JPEG -> PhotoFormat.JPEG
            PhotoFormat.RAW_DNG -> if (lens.raw.supported) PhotoFormat.RAW_DNG else {
                warnings += "RAW/DNG unsupported on this lens; using JPEG"
                PhotoFormat.JPEG
            }
            PhotoFormat.RAW_PLUS_JPEG -> when {
                lens.raw.supported && lens.raw.supportsRawPlusJpeg -> PhotoFormat.RAW_PLUS_JPEG
                lens.raw.supported -> {
                    warnings += "RAW+JPEG unsupported on this lens; using RAW/DNG"
                    PhotoFormat.RAW_DNG
                }
                else -> {
                    warnings += "RAW/DNG unsupported on this lens; using JPEG"
                    PhotoFormat.JPEG
                }
            }
        }

        val extension = when {
            requested.extensionMode == PhotoExtensionMode.NONE -> PhotoExtensionMode.NONE
            format != PhotoFormat.JPEG -> {
                warnings += "CameraX Extensions require JPEG; disabled for ${format.label}"
                PhotoExtensionMode.NONE
            }
            requested.extensionMode in availableExtensions -> requested.extensionMode
            else -> {
                warnings += "Extension ${requested.extensionMode.label} unavailable on this lens"
                PhotoExtensionMode.NONE
            }
        }

        val resolution = requested.resolution?.takeIf { size ->
            if (format == PhotoFormat.RAW_DNG || format == PhotoFormat.RAW_PLUS_JPEG) {
                size in lens.raw.sizes || size in lens.photoResolutions
            } else {
                size in lens.photoResolutions
            }
        }
        if (requested.resolution != null && resolution == null) {
            warnings += "Photo resolution ${requested.resolution} unsupported; using default"
        }

        return PhotoConfigResolution(
            effective = requested.copy(
                format = format,
                extensionMode = extension,
                resolution = resolution,
            ),
            warnings = warnings,
        )
    }
}

/** Pure countdown/burst coordinator with clean cancellation semantics. */
class CaptureSequenceCoordinator {
    var timerRemainingSeconds: Int = 0
        private set
    var burstRemaining: Int = 0
        private set
    var active: Boolean = false
        private set

    fun start(timerSeconds: Int, burstCount: Int): Boolean {
        if (active) return false
        active = true
        timerRemainingSeconds = timerSeconds.coerceAtLeast(0)
        burstRemaining = burstCount.coerceAtLeast(1)
        return true
    }

    /** Returns true when countdown just hit zero and capture should begin. */
    fun tickTimerSecond(): Boolean {
        if (!active || timerRemainingSeconds <= 0) return false
        timerRemainingSeconds--
        return timerRemainingSeconds == 0
    }

    /** Marks one burst shot completed; returns true if more shots remain. */
    fun onShotCompleted(): Boolean {
        if (!active) return false
        burstRemaining = (burstRemaining - 1).coerceAtLeast(0)
        if (burstRemaining == 0) {
            active = false
            return false
        }
        return true
    }

    fun cancel() {
        active = false
        timerRemainingSeconds = 0
        burstRemaining = 0
    }
}
