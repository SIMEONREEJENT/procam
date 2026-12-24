package com.example.procam.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.ImageCapture
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.Recorder

fun VideoQuality.toCameraX(): Quality = when (this) {
    VideoQuality.UHD -> Quality.UHD
    VideoQuality.FHD -> Quality.FHD
    VideoQuality.HD -> Quality.HD
    VideoQuality.SD -> Quality.SD
}

fun DynamicRangeType.toCameraX(): DynamicRange = when (this) {
    DynamicRangeType.SDR -> DynamicRange.SDR
    DynamicRangeType.HLG10 -> DynamicRange.HLG_10_BIT
    DynamicRangeType.HDR10 -> DynamicRange.HDR10_10_BIT
    DynamicRangeType.HDR10_PLUS -> DynamicRange.HDR10_PLUS_10_BIT
    DynamicRangeType.DOLBY_VISION -> DynamicRange.DOLBY_VISION_10_BIT
}

class CapabilityRepository(
    private val provider: ProcessCameraProvider,
    private val context: Context? = null,
) {
    val hasBack get() = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
    val hasFront get() = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)

    fun qualities(selector: CameraSelector): List<VideoQuality> {
        val supported = Recorder.getVideoCapabilities(provider.getCameraInfo(selector))
            .getSupportedQualities(DynamicRange.SDR)
        return VideoQuality.entries.filter { it.toCameraX() in supported }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun inspectDevice(
        extensionHdrChecker: ((isFront: Boolean) -> Boolean)? = null,
        extensionBokehChecker: ((isFront: Boolean) -> Boolean)? = null,
    ): DeviceCapabilities {
        val lenses = provider.availableCameraInfos.map { inspectLens(it, extensionHdrChecker, extensionBokehChecker) }
        return DeviceCapabilities(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            sdkInt = Build.VERSION.SDK_INT,
            lenses = lenses,
        )
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun inspectLens(
        info: CameraInfo,
        extensionHdrChecker: ((isFront: Boolean) -> Boolean)? = null,
        extensionBokehChecker: ((isFront: Boolean) -> Boolean)? = null,
    ): LensCapabilities {
        val c2 = Camera2CameraInfo.from(info)
        val cameraId = c2.cameraId
        val manager = context?.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val chars = manager?.let { runCatching { it.getCameraCharacteristics(cameraId) }.getOrNull() }

        val facing = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
        val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT

        val hwLevel = when (c2.getCameraCharacteristic(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> HardwareLevel.LEGACY
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> HardwareLevel.LIMITED
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> HardwareLevel.FULL
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> HardwareLevel.LEVEL_3
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> HardwareLevel.EXTERNAL
            else -> HardwareLevel.UNKNOWN
        }

        val videoCaps = Recorder.getVideoCapabilities(info)
        val supportedDynamicRanges = buildSet {
            add(DynamicRangeType.SDR)
            videoCaps.supportedDynamicRanges.forEach { dr ->
                when (dr) {
                    DynamicRange.HLG_10_BIT -> add(DynamicRangeType.HLG10)
                    DynamicRange.HDR10_10_BIT -> add(DynamicRangeType.HDR10)
                    DynamicRange.HDR10_PLUS_10_BIT -> add(DynamicRangeType.HDR10_PLUS)
                    DynamicRange.DOLBY_VISION_10_BIT -> add(DynamicRangeType.DOLBY_VISION)
                }
            }
            // Also check Camera2 dynamic range profiles on API 33+ (some Pixel/OEM builds advertise HLG10 here).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val c2Profiles = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
                c2Profiles?.supportedProfiles?.forEach { p ->
                    when (p) {
                        android.hardware.camera2.params.DynamicRangeProfiles.HLG10 -> add(DynamicRangeType.HLG10)
                        android.hardware.camera2.params.DynamicRangeProfiles.HDR10 -> add(DynamicRangeType.HDR10)
                        android.hardware.camera2.params.DynamicRangeProfiles.HDR10_PLUS -> add(DynamicRangeType.HDR10_PLUS)
                        android.hardware.camera2.params.DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF,
                        android.hardware.camera2.params.DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM -> add(DynamicRangeType.DOLBY_VISION)
                    }
                }
            }
        }
        val videoQualities = VideoQuality.entries.filter {
            it.toCameraX() in videoCaps.getSupportedQualities(DynamicRange.SDR)
        }

        val map = c2.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val videoSizes = map?.getOutputSizes(MediaRecorder::class.java)
            ?.map { Size2D(it.width, it.height) }
            ?.distinct()
            ?.sortedByDescending { it.pixels }
            .orEmpty()
        val photoSizes = map?.getOutputSizes(ImageFormat.JPEG)
            ?.map { Size2D(it.width, it.height) }
            ?.distinct()
            ?.sortedByDescending { it.pixels }
            .orEmpty()
        val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
            ?.map { Size2D(it.width, it.height) }
            ?.distinct()
            ?.sortedByDescending { it.pixels }
            .orEmpty()

        val fpsRanges = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.map { FpsRange(it.lower, it.upper) }
            ?.distinct()
            ?.sortedWith(compareBy({ it.max }, { it.min }))
            .orEmpty()

        // Derive valid resolution + fps combos from CameraCharacteristics min frame duration.
        val combos = mutableListOf<ResolutionFpsCombo>()
        videoSizes.forEach { sz ->
            val quality = matchQuality(sz)
            val minDurationNs = runCatching {
                map?.getOutputMinFrameDuration(MediaRecorder::class.java, Size(sz.width, sz.height)) ?: 0L
            }.getOrDefault(0L)
            val maxFpsForSize = if (minDurationNs > 0L) (1_000_000_000.0 / minDurationNs).toInt() else Int.MAX_VALUE
            fpsRanges.filter { it.max <= maxFpsForSize }.forEach { range ->
                combos += ResolutionFpsCombo(sz, range, quality)
            }
        }

        val stabilization = buildSet {
            add(StabilizationMode.OFF)
            if (videoCaps.isStabilizationSupported) {
                add(StabilizationMode.STANDARD)
            }
            val videoStab = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            if (videoStab != null) {
                if (CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON in videoStab) {
                    add(StabilizationMode.STANDARD)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in videoStab
                ) {
                    add(StabilizationMode.PREVIEW)
                }
            }
            val ois = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            if (ois != null && CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON in ois) {
                add(StabilizationMode.OPTICAL)
            }
        }

        val iso = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?.let { IsoRange(it.lower, it.upper) }
        val shutter = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?.let { ShutterRangeNs(it.lower, it.upper) }
        val capabilities = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val supportsManualSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities
        val supportsManualPostProcessing = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities

        val imageCaps = runCatching { ImageCapture.getImageCaptureCapabilities(info) }.getOrNull()
        val hasUltraHdrFormat = imageCaps?.supportedOutputFormats?.contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR) == true
        val hasJpegR = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { map?.getOutputSizes(ImageFormat.JPEG_R)?.isNotEmpty() == true }.getOrDefault(false)
        } else false
        val supportsUltraHdr = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && (hasUltraHdrFormat || hasJpegR)
        val supportsExtensionHdr = extensionHdrChecker?.invoke(isFront) == true
        val supportsExtensionBokeh = extensionBokehChecker?.invoke(isFront) == true

        val minFocus = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val hyperfocal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0f
        val calibration = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
        val focusCap = FocusDistanceCapability(
            supported = minFocus > 0f && supportsManualSensor,
            minFocusDistanceDiopters = minFocus,
            hyperfocalDistanceDiopters = hyperfocal,
            calibrated = calibration == CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED,
        )

        val wbModes = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
            ?.toList()
            ?.mapNotNull { mapWbMode(it) }
            ?.toSet()
            ?: setOf(WhiteBalanceMode.AUTO)

        val aeLock = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) ?: false
        val awbLock = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) ?: false

        val tonemapModes = c2.getCameraCharacteristic(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: intArrayOf()
        val supportsFlatCurve = CameraCharacteristics.TONEMAP_MODE_CONTRAST_CURVE in tonemapModes

        val supportsRawSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in capabilities
        val supportedOutputFormats = imageCaps?.supportedOutputFormats.orEmpty()
        val hasRawOutput = supportsRawSensor && rawSizes.isNotEmpty() &&
            ImageCapture.OUTPUT_FORMAT_RAW in supportedOutputFormats
        val hasRawPlusJpegOutput = hasRawOutput &&
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG in supportedOutputFormats
        val rawCap = RawCapability(
            supported = hasRawOutput,
            supportsRawPlusJpeg = hasRawPlusJpegOutput,
            sizes = if (supportsRawSensor) rawSizes else emptyList(),
            note = when {
                hasRawPlusJpegOutput -> "CameraX 1.5 RAW (DNG) and simultaneous RAW+JPEG ready (${rawSizes.size} sizes)"
                hasRawOutput -> "CameraX 1.5 RAW (DNG) ready (${rawSizes.size} sizes); RAW+JPEG unavailable"
                supportsRawSensor -> "Sensor advertises RAW, but CameraX does not expose OUTPUT_FORMAT_RAW on this lens"
                else -> "Sensor does not advertise RAW capability"
            },
        )

        val exposure = info.exposureState
        val exposureRange = if (exposure.isExposureCompensationSupported) {
            exposure.exposureCompensationRange.let { it.lower..it.upper }
        } else 0..0
        val exposureStep = if (exposure.isExposureCompensationSupported) {
            exposure.exposureCompensationStep.toFloat()
        } else 0f

        val zoom = info.zoomState.value
        val physical = inspectPhysicalLenses(chars, manager, isFront)

        // Conservative CameraX rule: Preview + VideoCapture + ImageAnalysis requires >= LIMITED.
        val supportsAnalysisWithVideo = hwLevel != HardwareLevel.LEGACY && hwLevel != HardwareLevel.UNKNOWN
        val analysisNote = if (!supportsAnalysisWithVideo) {
            "Hardware level $hwLevel may not support Preview + Video + Analysis simultaneously"
        } else null

        val rawFaceModes = c2.getCameraCharacteristic(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
        val faceDetectModes = rawFaceModes.toList().mapNotNull { code ->
            when (code) {
                CameraCharacteristics.STATISTICS_FACE_DETECT_MODE_OFF -> FaceDetectMode.OFF
                CameraCharacteristics.STATISTICS_FACE_DETECT_MODE_SIMPLE -> FaceDetectMode.SIMPLE
                CameraCharacteristics.STATISTICS_FACE_DETECT_MODE_FULL -> FaceDetectMode.FULL
                else -> null
            }
        }.toSet()
        val maxFaceCount = c2.getCameraCharacteristic(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT) ?: 0

        val rawNrModes = c2.getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
        val nrModes = rawNrModes.toList().mapNotNull { code ->
            when (code) {
                CameraCharacteristics.NOISE_REDUCTION_MODE_OFF -> NoiseReductionSetting.OFF
                CameraCharacteristics.NOISE_REDUCTION_MODE_FAST -> NoiseReductionSetting.FAST
                CameraCharacteristics.NOISE_REDUCTION_MODE_HIGH_QUALITY -> NoiseReductionSetting.HIGH_QUALITY
                CameraCharacteristics.NOISE_REDUCTION_MODE_MINIMAL -> NoiseReductionSetting.MINIMAL
                CameraCharacteristics.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG -> NoiseReductionSetting.ZSL
                else -> null
            }
        }.toSet()

        val rawEdgeModes = c2.getCameraCharacteristic(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
        val edgeModes = rawEdgeModes.toList().mapNotNull { code ->
            when (code) {
                CameraCharacteristics.EDGE_MODE_OFF -> EdgeModeSetting.OFF
                CameraCharacteristics.EDGE_MODE_FAST -> EdgeModeSetting.FAST
                CameraCharacteristics.EDGE_MODE_HIGH_QUALITY -> EdgeModeSetting.HIGH_QUALITY
                CameraCharacteristics.EDGE_MODE_ZERO_SHUTTER_LAG -> EdgeModeSetting.ZSL
                else -> null
            }
        }.toSet()

        val sensorOrientation = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val activeArray = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?.let { Size2D(it.width(), it.height()) }

        return LensCapabilities(
            cameraId = cameraId,
            isFront = isFront,
            hardwareLevel = hwLevel,
            videoQualities = videoQualities,
            videoResolutions = videoSizes,
            photoResolutions = photoSizes,
            fpsRanges = fpsRanges,
            resolutionFpsCombos = combos,
            stabilizationModes = stabilization,
            isoRange = iso,
            shutterRangeNs = shutter,
            supportsManualExposure = supportsManualSensor && iso != null && shutter != null,
            focusDistance = focusCap,
            whiteBalanceModes = wbModes,
            supportsAeLock = aeLock,
            supportsAwbLock = awbLock,
            supportsFlatToneCurve = supportsFlatCurve,
            dynamicRanges = supportedDynamicRanges,
            raw = rawCap,
            hasFlash = info.hasFlashUnit(),
            exposureRange = exposureRange,
            exposureStepEv = exposureStep,
            minZoom = zoom?.minZoomRatio ?: 1f,
            maxZoom = zoom?.maxZoomRatio ?: 1f,
            physicalLenses = physical,
            supportsImageAnalysisWithVideo = supportsAnalysisWithVideo,
            imageAnalysisConstraintNote = analysisNote,
            supportsManualPostProcessing = supportsManualPostProcessing,
            supportsUltraHdr = supportsUltraHdr,
            supportsExtensionHdr = supportsExtensionHdr,
            supportsExtensionBokeh = supportsExtensionBokeh,
            faceDetectModes = faceDetectModes,
            maxFaceCount = maxFaceCount,
            noiseReductionModes = nrModes,
            edgeModes = edgeModes,
            sensorOrientationDegrees = sensorOrientation,
            activeArraySize = activeArray,
        )
    }

    private fun inspectPhysicalLenses(
        logicalChars: CameraCharacteristics?,
        manager: CameraManager?,
        isFront: Boolean,
    ): List<PhysicalLensInfo> {
        if (logicalChars == null || manager == null) return emptyList()
        val ids = logicalChars.physicalCameraIds
        if (ids.isEmpty()) return emptyList()
        return ids.mapNotNull { pid ->
            runCatching {
                val pc = manager.getCameraCharacteristics(pid)
                val focal = pc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val aperture = pc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
                val sensor = pc.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.let { it.width to it.height }
                PhysicalLensInfo(pid, focal, aperture, sensor, isFront)
            }.getOrNull()
        }
    }

    private fun matchQuality(size: Size2D): VideoQuality? {
        val h = minOf(size.width, size.height)
        val w = maxOf(size.width, size.height)
        return when {
            w >= 3840 && h >= 2160 -> VideoQuality.UHD
            w >= 1920 && h >= 1080 -> VideoQuality.FHD
            w >= 1280 && h >= 720 -> VideoQuality.HD
            w >= 640 && h >= 480 -> VideoQuality.SD
            else -> null
        }
    }

    private fun mapWbMode(code: Int): WhiteBalanceMode? = when (code) {
        CameraCharacteristics.CONTROL_AWB_MODE_AUTO -> WhiteBalanceMode.AUTO
        CameraCharacteristics.CONTROL_AWB_MODE_INCANDESCENT -> WhiteBalanceMode.INCANDESCENT
        CameraCharacteristics.CONTROL_AWB_MODE_FLUORESCENT -> WhiteBalanceMode.FLUORESCENT
        CameraCharacteristics.CONTROL_AWB_MODE_WARM_FLUORESCENT -> WhiteBalanceMode.WARM_FLUORESCENT
        CameraCharacteristics.CONTROL_AWB_MODE_DAYLIGHT -> WhiteBalanceMode.DAYLIGHT
        CameraCharacteristics.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> WhiteBalanceMode.CLOUDY_DAYLIGHT
        CameraCharacteristics.CONTROL_AWB_MODE_TWILIGHT -> WhiteBalanceMode.TWILIGHT
        CameraCharacteristics.CONTROL_AWB_MODE_SHADE -> WhiteBalanceMode.SHADE
        CameraCharacteristics.CONTROL_AWB_MODE_OFF -> WhiteBalanceMode.MANUAL_KELVIN
        else -> null
    }
}
