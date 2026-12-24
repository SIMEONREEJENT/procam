package com.example.procam.camera

enum class HardwareLevel { LEGACY, LIMITED, FULL, LEVEL_3, EXTERNAL, UNKNOWN }

data class Size2D(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height.toLong()
    val aspectRatio: Double get() = if (height == 0) 0.0 else width.toDouble() / height.toDouble()
    override fun toString(): String = "${width}x${height}"
}

data class FpsRange(val min: Int, val max: Int) {
    fun containsExact(fps: Int): Boolean = min <= fps && fps <= max
    val isFixed: Boolean get() = min == max
    override fun toString(): String = if (min == max) "$max fps" else "$min–$max fps"
}

enum class StabilizationMode { OFF, STANDARD, PREVIEW, OPTICAL }

enum class DynamicRangeType { SDR, HLG10, HDR10, HDR10_PLUS, DOLBY_VISION }

enum class WhiteBalanceMode {
    AUTO,
    INCANDESCENT,
    FLUORESCENT,
    WARM_FLUORESCENT,
    DAYLIGHT,
    CLOUDY_DAYLIGHT,
    TWILIGHT,
    SHADE,
    MANUAL_KELVIN,
}

data class ResolutionFpsCombo(
    val size: Size2D,
    val fpsRange: FpsRange,
    val quality: VideoQuality? = null,
)

data class IsoRange(val min: Int, val max: Int) {
    fun clamp(value: Int): Int = value.coerceIn(min, max)
}

data class ShutterRangeNs(val minNs: Long, val maxNs: Long) {
    fun clamp(valueNs: Long): Long = valueNs.coerceIn(minNs, maxNs)
}

data class FocusDistanceCapability(
    val supported: Boolean,
    val minFocusDistanceDiopters: Float,
    val hyperfocalDistanceDiopters: Float = 0f,
    val calibrated: Boolean = false,
) {
    val range: ClosedFloatingPointRange<Float>
        get() = 0f..minFocusDistanceDiopters.coerceAtLeast(0f)
}

data class RawCapability(
    val supported: Boolean,
    val supportsRawPlusJpeg: Boolean,
    val sizes: List<Size2D> = emptyList(),
    val note: String? = null,
)

data class PhysicalLensInfo(
    val id: String,
    val focalLengthMm: Float?,
    val aperture: Float?,
    val sensorSizeMm: Pair<Float, Float>?,
    val isFront: Boolean,
)

data class LensCapabilities(
    val cameraId: String,
    val isFront: Boolean,
    val hardwareLevel: HardwareLevel,
    val videoQualities: List<VideoQuality>,
    val videoResolutions: List<Size2D>,
    val photoResolutions: List<Size2D>,
    val fpsRanges: List<FpsRange>,
    val resolutionFpsCombos: List<ResolutionFpsCombo>,
    val stabilizationModes: Set<StabilizationMode>,
    val isoRange: IsoRange?,
    val shutterRangeNs: ShutterRangeNs?,
    val supportsManualExposure: Boolean,
    val focusDistance: FocusDistanceCapability,
    val whiteBalanceModes: Set<WhiteBalanceMode>,
    val supportsAeLock: Boolean,
    val supportsAwbLock: Boolean,
    val supportsFlatToneCurve: Boolean,
    val dynamicRanges: Set<DynamicRangeType>,
    val raw: RawCapability,
    val hasFlash: Boolean,
    val exposureRange: IntRange,
    val exposureStepEv: Float,
    val minZoom: Float,
    val maxZoom: Float,
    val physicalLenses: List<PhysicalLensInfo>,
    val supportsImageAnalysisWithVideo: Boolean,
    val imageAnalysisConstraintNote: String? = null,
    val supportsManualPostProcessing: Boolean = false,
    val supportsUltraHdr: Boolean = false,
    val supportsExtensionHdr: Boolean = false,
    val supportsExtensionBokeh: Boolean = false,
    val faceDetectModes: Set<FaceDetectMode> = emptySet(),
    val maxFaceCount: Int = 0,
    val noiseReductionModes: Set<NoiseReductionSetting> = emptySet(),
    val edgeModes: Set<EdgeModeSetting> = emptySet(),
    val sensorOrientationDegrees: Int = 90,
    val activeArraySize: Size2D? = null,
) {
    /**
     * Frame rates from {24, 25, 30, 50, 60} backed by an exact fixed hardware AE FPS range
     * (e.g. [24, 24], [30, 30], [60, 60]). Variable ranges like [15, 30] do not guarantee fixed 25 fps.
     */
    fun supportedVideoFps(forSize: Size2D? = null): List<Int> {
        val candidates = listOf(24, 25, 30, 50, 60)
        val ranges = if (forSize == null) {
            fpsRanges
        } else {
            resolutionFpsCombos.filter { it.size == forSize }.map { it.fpsRange }
                .ifEmpty { emptyList() }
        }
        val fixed = candidates.filter { fps -> ranges.any { it.min == fps && it.max == fps } }
        return if (fixed.isNotEmpty()) fixed else candidates.filter { fps -> ranges.any { it.containsExact(fps) } }
    }

    fun isComboSupported(size: Size2D, fps: Int): Boolean =
        resolutionFpsCombos.any { it.size == size && it.fpsRange.containsExact(fps) }

    fun supportsDynamicRange(type: DynamicRangeType): Boolean = type in dynamicRanges

    fun supportsStabilization(mode: StabilizationMode): Boolean =
        mode == StabilizationMode.OFF || mode in stabilizationModes

    fun hasOpticalOrElectronicStabilization(): Boolean =
        stabilizationModes.any { it != StabilizationMode.OFF }
}

data class DeviceCapabilities(
    val deviceModel: String,
    val sdkInt: Int,
    val lenses: List<LensCapabilities>,
) {
    fun byCameraId(id: String): LensCapabilities? = lenses.firstOrNull { it.cameraId == id }
    fun defaultLens(front: Boolean): LensCapabilities? = lenses.firstOrNull { it.isFront == front }
        ?: lenses.firstOrNull()
}

object DiagnosticsFormatter {
    fun format(caps: DeviceCapabilities): String = buildString {
        appendLine("Device: ${caps.deviceModel} (API ${caps.sdkInt})")
        appendLine("Lenses: ${caps.lenses.size}")
        caps.lenses.forEach { lens ->
            appendLine()
            appendLine("=== Camera ${lens.cameraId} (${if (lens.isFront) "FRONT" else "BACK"}) ===")
            appendLine("Hardware level: ${lens.hardwareLevel}")
            appendLine("Video qualities: ${lens.videoQualities.joinToString { it.label }.ifEmpty { "none" }}")
            appendLine("Video sizes: ${lens.videoResolutions.joinToString().ifEmpty { "none" }}")
            appendLine("Photo sizes: ${lens.photoResolutions.joinToString().ifEmpty { "none" }}")
            appendLine("FPS ranges: ${lens.fpsRanges.joinToString().ifEmpty { "none" }}")
            appendLine("Standard video FPS: ${lens.supportedVideoFps().joinToString().ifEmpty { "none" }}")
            appendLine("Resolution+FPS combos: ${lens.resolutionFpsCombos.size}")
            appendLine("Stabilization: ${lens.stabilizationModes.joinToString().ifEmpty { "OFF only" }}")
            appendLine("Dynamic ranges: ${lens.dynamicRanges.joinToString().ifEmpty { "SDR" }}")
            appendLine("ISO range: ${lens.isoRange?.let { "${it.min}..${it.max}" } ?: "unavailable"}")
            appendLine("Shutter range (ns): ${lens.shutterRangeNs?.let { "${it.minNs}..${it.maxNs}" } ?: "unavailable"}")
            appendLine("Manual exposure (AE_OFF): ${lens.supportsManualExposure}")
            appendLine("Manual focus: ${if (lens.focusDistance.supported) "0..${lens.focusDistance.minFocusDistanceDiopters} D" else "unavailable"}")
            appendLine("WB modes: ${lens.whiteBalanceModes.joinToString().ifEmpty { "AUTO" }}")
            appendLine("AE lock / AWB lock: ${lens.supportsAeLock} / ${lens.supportsAwbLock}")
            appendLine("Manual post-processing (WB gains/CCM): ${lens.supportsManualPostProcessing}")
            appendLine("Flat tone curve: ${lens.supportsFlatToneCurve}")
            appendLine("Photo HDR: UltraHDR=${lens.supportsUltraHdr}, ExtensionHDR=${lens.supportsExtensionHdr}, ExtensionBokeh=${lens.supportsExtensionBokeh}")
            appendLine("Face detect: max=${lens.maxFaceCount}, modes=${lens.faceDetectModes.joinToString().ifEmpty { "none" }}")
            appendLine("Noise reduction: ${lens.noiseReductionModes.joinToString().ifEmpty { "auto only" }} | Edge: ${lens.edgeModes.joinToString().ifEmpty { "auto only" }}")
            appendLine("RAW/DNG: ${if (lens.raw.supported) "yes (RAW+JPEG: ${lens.raw.supportsRawPlusJpeg})" else "no"}${lens.raw.note?.let { " ($it)" } ?: ""}")
            appendLine("Zoom: ${lens.minZoom}x..${lens.maxZoom}x, Flash: ${lens.hasFlash}, EV: ${lens.exposureRange} (step ${lens.exposureStepEv})")
            appendLine("Analysis+Video monitoring: ${lens.supportsImageAnalysisWithVideo}${lens.imageAnalysisConstraintNote?.let { " ($it)" } ?: ""}")
            if (lens.physicalLenses.isNotEmpty()) {
                appendLine("Physical lenses: ${lens.physicalLenses.joinToString { p ->
                    "id=${p.id} f=${p.focalLengthMm ?: "?"}mm F/${p.aperture ?: "?"}"
                }}")
            }
        }
    }.trimEnd()
}
