package com.example.procam.camera

import kotlin.math.atan2
import kotlin.math.sqrt

enum class CompositionGuide(val label: String) {
    NONE("None"),
    RULE_OF_THIRDS("Rule of thirds"),
    CENTER_CROSSHAIR("Crosshair"),
    GOLDEN_RATIO("Golden ratio"),
    SAFE_ACTION_90("Action safe (90%)"),
    SAFE_TITLE_80("Title safe (80%)"),
    ASPECT_239_1("2.39:1"),
    ASPECT_185_1("1.85:1"),
    ASPECT_16_9("16:9"),
    ASPECT_4_3("4:3"),
    ASPECT_1_1("1:1"),
}

data class CameraProfile(
    val name: String,
    val mode: Mode,
    val videoConfig: VideoConfig = VideoConfig(),
    val photoConfig: PhotoConfig = PhotoConfig(),
    val colorProfile: ColorProfile = ColorProfile.SDR_STANDARD,
    val guide: CompositionGuide = CompositionGuide.NONE,
    val manualIso: Int? = null,
    val manualShutterNs: Long? = null,
    val manualFocusDiopters: Float? = null,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.AUTO,
)

data class MediaItemMetadata(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val fps: Float?,
    val bitrateBps: Long?,
    val sizeBytes: Long?,
    val dateTakenMs: Long?,
    val orientationDegrees: Int?,
    val isVideo: Boolean,
    val isRaw: Boolean,
    val isHdr: Boolean,
)

enum class ThermalLevel { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN, UNKNOWN }

data class BatterySnapshot(
    val percent: Int?, // 0..100
    val charging: Boolean,
)

data class LevelReading(
    val rollDegrees: Float,
    val pitchDegrees: Float,
    val isLevel: Boolean,
)

object LevelIndicatorMath {
    private const val LEVEL_TOLERANCE_DEG = 1.0f

    /** Computes roll/pitch angles from device accelerometer gravity vector (m/s^2). */
    fun fromGravity(gx: Float, gy: Float, gz: Float): LevelReading {
        val rollRad = atan2(gx.toDouble(), gy.toDouble())
        val horiz = sqrt((gx * gx + gy * gy).toDouble())
        val pitchRad = atan2(gz.toDouble(), horiz)
        val rollDeg = Math.toDegrees(rollRad).toFloat()
        val pitchDeg = Math.toDegrees(pitchRad).toFloat()
        val isLevel = kotlin.math.abs(rollDeg) <= LEVEL_TOLERANCE_DEG ||
            kotlin.math.abs(kotlin.math.abs(rollDeg) - 90f) <= LEVEL_TOLERANCE_DEG ||
            kotlin.math.abs(kotlin.math.abs(rollDeg) - 180f) <= LEVEL_TOLERANCE_DEG
        return LevelReading(rollDegrees = rollDeg, pitchDegrees = pitchDeg, isLevel = isLevel)
    }
}

data class HealthWarning(
    val category: String,
    val severity: String, // "INFO", "WARNING", "CRITICAL"
    val message: String,
)

/**
 * Evaluates thermal, battery, and storage conditions.
 * Never claims an exact remaining recording duration from free storage alone.
 */
object SystemHealthRules {
    fun evaluate(
        mode: Mode,
        thermal: ThermalLevel,
        battery: BatterySnapshot,
        freeBytes: Long?,
        storagePolicy: StoragePolicy = StoragePolicy(),
    ): List<HealthWarning> = buildList {
        when (thermal) {
            ThermalLevel.MODERATE ->
                add(HealthWarning("Thermal", "INFO", "Device warming up; frame rate or brightness may throttle."))
            ThermalLevel.SEVERE ->
                add(HealthWarning("Thermal", "WARNING", "Device hot; stop recording soon to prevent thermal shutdown."))
            ThermalLevel.CRITICAL, ThermalLevel.EMERGENCY, ThermalLevel.SHUTDOWN ->
                add(HealthWarning("Thermal", "CRITICAL", "Overheating; recording should stop immediately."))
            else -> Unit
        }

        val pct = battery.percent
        if (pct != null && !battery.charging) {
            when {
                pct <= 5 -> add(HealthWarning("Battery", "CRITICAL", "Battery critically low ($pct%)."))
                pct <= 15 -> add(HealthWarning("Battery", "WARNING", "Battery low ($pct%)."))
            }
        }

        when (storagePolicy.level(freeBytes, mode)) {
            StorageLevel.FULL -> add(
                HealthWarning("Storage", "CRITICAL", "Insufficient free storage for ${mode.name.lowercase()} capture.")
            )
            StorageLevel.LOW -> add(
                HealthWarning("Storage", "WARNING", "Low free storage (${freeBytes?.let { "%.1f GB".format(it / 1e9) } ?: "unknown"}). Actual recording duration depends on scene and encoder bitrate.")
            )
            StorageLevel.UNKNOWN -> add(
                HealthWarning("Storage", "INFO", "Free storage could not be determined.")
            )
            StorageLevel.OK -> Unit
        }
    }
}

object RecordingPresets {
    val CINEMA_24 = CameraProfile(
        name = "Cinema 24",
        mode = Mode.VIDEO,
        videoConfig = VideoConfig(
            quality = VideoQuality.FHD,
            fps = 24,
            bitratePreset = VideoBitratePreset.HIGH,
            stabilization = StabilizationMode.STANDARD,
        ),
        guide = CompositionGuide.ASPECT_239_1,
    )

    val ACTION_60 = CameraProfile(
        name = "Action 60",
        mode = Mode.VIDEO,
        videoConfig = VideoConfig(
            quality = VideoQuality.FHD,
            fps = 60,
            bitratePreset = VideoBitratePreset.HIGH,
            stabilization = StabilizationMode.STANDARD,
        ),
        guide = CompositionGuide.RULE_OF_THIRDS,
    )

    val HDR_HLG = CameraProfile(
        name = "HDR HLG10",
        mode = Mode.VIDEO,
        videoConfig = VideoConfig(
            quality = VideoQuality.UHD,
            fps = 30,
            bitratePreset = VideoBitratePreset.HIGH,
            dynamicRange = DynamicRangeType.HLG10,
        ),
        colorProfile = ColorProfile.HDR_HLG10,
    )

    val PHOTO_RAW = CameraProfile(
        name = "Photo RAW+JPEG",
        mode = Mode.PHOTO,
        photoConfig = PhotoConfig(
            aspectRatio = PhotoAspectRatio.RATIO_4_3,
            format = PhotoFormat.RAW_PLUS_JPEG,
        ),
        guide = CompositionGuide.RULE_OF_THIRDS,
    )

    val defaults = listOf(CINEMA_24, ACTION_60, HDR_HLG, PHOTO_RAW)
}
