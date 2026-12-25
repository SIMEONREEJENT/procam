package com.example.procam.camera

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import android.os.SystemClock
import android.util.Rational
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Applies [ManualControlState], Kelvin/tint WB, and optional flat tone curve to a bound CameraX [Camera]
 * via Camera2 interop (`Camera2CameraControl`).
 *
 * Optimizations & Camera2 correctness:
 * - Always supplies a valid [CaptureRequest.COLOR_CORRECTION_TRANSFORM] (captured live from AUTO frames,
 *   falling back to an identity 3x3 matrix) whenever [CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX]
 *   is enabled — omitting it causes pure black frames on Pixel/Tensor and other HALs.
 * - Anchors Kelvin/tint RGGB multipliers to the sensor's last valid AUTO WB gains so moving the slider
 *   produces smooth, natural shifts without a sudden green jump.
 * - Restores [CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY] when leaving manual Kelvin.
 * - Throttles metered ISO/shutter emissions to ~2 Hz (500ms) and slider writes to ~40ms.
 * - Preserves photo flash by leaving AE/AF/AWB/tonemap unset in AUTO mode ([Camera2OverridePolicy]).
 */
@OptIn(ExperimentalCamera2Interop::class)
class Camera2ManualControlAdapter {
    private val _state = MutableStateFlow(ManualControlState())
    val state = _state.asStateFlow()

    private val _lastMeteredIso = MutableStateFlow<Int?>(null)
    val lastMeteredIso = _lastMeteredIso.asStateFlow()

    private val _lastMeteredShutterNs = MutableStateFlow<Long?>(null)
    val lastMeteredShutterNs = _lastMeteredShutterNs.asStateFlow()

    private val _afLocked = MutableStateFlow(false)
    val afLocked = _afLocked.asStateFlow()

    private val _manualKelvin = MutableStateFlow(5600)
    val manualKelvin = _manualKelvin.asStateFlow()

    private val _tint = MutableStateFlow(0f)
    val tint = _tint.asStateFlow()

    private val _noiseReductionMode = MutableStateFlow(NoiseReductionSetting.AUTO)
    val noiseReductionMode = _noiseReductionMode.asStateFlow()

    private val _edgeMode = MutableStateFlow(EdgeModeSetting.AUTO)
    val edgeMode = _edgeMode.asStateFlow()

    private val _faceDetectMode = MutableStateFlow(FaceDetectMode.OFF)
    val faceDetectMode = _faceDetectMode.asStateFlow()

    var onDiagnostic: ((String) -> Unit)? = null

    val focusPull = FocusPullController()
    val smoothZoom = SmoothZoomController()

    private var boundCamera: Camera? = null
    private var currentCaps: LensCapabilities? = null
    private var currentMode: Mode = Mode.PHOTO
    private var flatToneCurveRequested = false
    private var previouslyAppliedFlatCurve = false
    private var previouslyAppliedManualColorCorrection = false
    private var previouslyAppliedFaceDetect = false

    @Volatile private var meteredColorTransform: ColorSpaceTransform? = null
    @Volatile private var meteredAutoGains: RgbGains? = null
    private var frozenReferenceGains: RgbGains? = null
    private var loggedManualWbSession = false

    private val transformScratch = Array(9) { Rational(0, 1) }
    private var lastMeterUpdateMs = 0L
    private var lastColorCorrectionUpdateMs = 0L
    private var lastHardwareApplyMs = 0L
    private var lastAppliedPlan: Camera2OverridePlan? = null

    fun bind(camera: Camera, caps: LensCapabilities, mode: Mode = currentMode) {
        boundCamera = camera
        currentCaps = caps
        currentMode = mode
        lastAppliedPlan = null
        lastColorCorrectionUpdateMs = 0L
        loggedManualWbSession = false
        val reconciled = ManualControlEngine.reconcileForLens(_state.value, caps)
        _state.value = reconciled
        if (!caps.supportsFlatToneCurve) flatToneCurveRequested = false
        applyToHardware(force = true)
    }

    fun clear() {
        boundCamera = null
        currentCaps = null
        lastAppliedPlan = null
        lastColorCorrectionUpdateMs = 0L
        meteredColorTransform = null
        meteredAutoGains = null
        frozenReferenceGains = null
        loggedManualWbSession = false
        focusPull.cancel()
        smoothZoom.cancel()
        previouslyAppliedFlatCurve = false
        previouslyAppliedManualColorCorrection = false
        previouslyAppliedFaceDetect = false
    }

    /** Throttled to ~2 Hz so Camera2 CaptureCallback never heats up the phone via 60fps UI recomposition. */
    fun updateMeteredExposure(iso: Int?, shutterNs: Long?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastMeterUpdateMs < METER_UPDATE_INTERVAL_MS) return
        lastMeterUpdateMs = now
        if (iso != null && _lastMeteredIso.value != iso) {
            _lastMeteredIso.value = iso
        }
        if (shutterNs != null) {
            val prev = _lastMeteredShutterNs.value
            val changed = prev == null || abs(shutterNs - prev) > prev / 12L
            if (changed) _lastMeteredShutterNs.value = shutterNs
        }
    }

    /**
     * Captures the live 3x3 CCM transform and RGGB gains while AWB is running in AUTO mode.
     * Throttled to ~1 Hz (after initial capture) to avoid per-frame allocations at 30-60 fps.
     * Both are validated so a zero/degenerate matrix from a HAL can never black out the viewfinder.
     */
    fun updateMeteredColorCorrection(transform: ColorSpaceTransform?, gains: RggbChannelVector?) {
        if (_state.value.whiteBalanceMode.value == WhiteBalanceMode.MANUAL_KELVIN &&
            _state.value.whiteBalanceMode.mode == ControlMode.MANUAL
        ) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        val needsInitial = meteredColorTransform == null || meteredAutoGains == null
        if (!needsInitial && now - lastColorCorrectionUpdateMs < COLOR_CORRECTION_UPDATE_INTERVAL_MS) {
            return
        }
        lastColorCorrectionUpdateMs = now
        if (transform != null && isValidColorTransform(transform)) {
            meteredColorTransform = transform
        }
        if (gains != null) {
            val candidate = RgbGains(gains.red, gains.greenEven, gains.greenOdd, gains.blue)
            if (WhiteBalanceKelvinMath.isValid(candidate)) {
                meteredAutoGains = candidate
            }
        }
    }

    fun setIsoManual(iso: Int) = mutate(throttle = true) {
        ManualControlEngine.setIsoManual(it, iso, _lastMeteredShutterNs.value)
    }

    fun setIsoAuto() = mutate { ManualControlEngine.setIsoAuto(it) }

    fun setShutterManual(shutterNs: Long) = mutate(throttle = true) {
        ManualControlEngine.setShutterManual(it, shutterNs, _lastMeteredIso.value)
    }

    fun setShutterAngle(preset: ShutterAnglePreset, fps: Float) {
        val ns = ShutterMath.exposureTimeNsForAngle(preset.degrees, fps) ?: return
        setShutterManual(ns)
    }

    fun setShutterAuto() = mutate { ManualControlEngine.setShutterAuto(it) }

    fun setExposureAllAuto() = mutate { ManualControlEngine.setExposureAllAuto(it) }

    fun setManualFocus(diopters: Float) = mutate(throttle = true) {
        _afLocked.value = false
        ManualControlEngine.setManualFocus(it, diopters)
    }

    fun setAutoFocus() = mutate {
        _afLocked.value = false
        ManualControlEngine.setAutoFocus(it)
    }

    fun setAfLock(locked: Boolean, holdDistanceDiopters: Float? = null) {
        _afLocked.value = locked
        if (locked && holdDistanceDiopters != null) {
            mutate { ManualControlEngine.setManualFocus(it, holdDistanceDiopters) }
        } else if (!locked && _state.value.focusDistanceDiopters.mode == ControlMode.MANUAL) {
            mutate { ManualControlEngine.setAutoFocus(it) }
        }
    }

    fun setWhiteBalanceMode(mode: WhiteBalanceMode) {
        if (mode == WhiteBalanceMode.MANUAL_KELVIN) {
            if (frozenReferenceGains == null) {
                frozenReferenceGains = meteredAutoGains
            }
        } else {
            frozenReferenceGains = null
            lastColorCorrectionUpdateMs = 0L
            loggedManualWbSession = false
        }
        mutate { ManualControlEngine.setWhiteBalanceMode(it, mode) }
    }

    fun setWhiteBalanceKelvinAndTint(kelvin: Int, tint: Float) {
        _manualKelvin.value = kelvin.coerceIn(WhiteBalanceKelvinMath.MIN_KELVIN, WhiteBalanceKelvinMath.MAX_KELVIN)
        _tint.value = tint.coerceIn(WhiteBalanceKelvinMath.MIN_TINT, WhiteBalanceKelvinMath.MAX_TINT)
        if (frozenReferenceGains == null) {
            frozenReferenceGains = meteredAutoGains
        }
        if (WhiteBalanceMode.MANUAL_KELVIN in _state.value.supportedWbModes) {
            mutate(throttle = true) { ManualControlEngine.setWhiteBalanceMode(it, WhiteBalanceMode.MANUAL_KELVIN) }
        }
    }

    fun setAeLock(locked: Boolean) = mutate { ManualControlEngine.setAeLock(it, locked) }

    fun setAwbLock(locked: Boolean) = mutate { ManualControlEngine.setAwbLock(it, locked) }

    fun setFlatToneCurve(enabled: Boolean) {
        val supports = currentCaps?.supportsFlatToneCurve == true
        flatToneCurveRequested = enabled && supports
        applyToHardware(force = true)
    }

    fun setNoiseReductionMode(mode: NoiseReductionSetting) {
        val allowed = currentCaps?.noiseReductionModes.orEmpty()
        val effective = if (mode == NoiseReductionSetting.AUTO || allowed.isEmpty() || mode in allowed) mode else NoiseReductionSetting.AUTO
        _noiseReductionMode.value = effective
        applyToHardware(force = true)
    }

    fun setEdgeMode(mode: EdgeModeSetting) {
        val allowed = currentCaps?.edgeModes.orEmpty()
        val effective = if (mode == EdgeModeSetting.AUTO || allowed.isEmpty() || mode in allowed) mode else EdgeModeSetting.AUTO
        _edgeMode.value = effective
        applyToHardware(force = true)
    }

    fun setFaceDetectMode(mode: FaceDetectMode) {
        val allowed = currentCaps?.faceDetectModes.orEmpty()
        val effective = when {
            mode == FaceDetectMode.OFF -> FaceDetectMode.OFF
            mode in allowed -> mode
            mode == FaceDetectMode.FULL && FaceDetectMode.SIMPLE in allowed -> FaceDetectMode.SIMPLE
            else -> FaceDetectMode.OFF
        }
        _faceDetectMode.value = effective
        applyToHardware(force = true)
    }

    fun flushPendingHardwareState() = applyToHardware(force = true)

    private fun mutate(throttle: Boolean = false, transform: (ManualControlState) -> ManualControlState) {
        val next = transform(_state.value)
        _state.value = next
        applyToHardware(force = !throttle)
    }

    private fun applyToHardware(force: Boolean) {
        val camera = boundCamera ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastHardwareApplyMs < HARDWARE_APPLY_INTERVAL_MS) return

        val supportsFlat = currentCaps?.supportsFlatToneCurve == true
        // Allow manual color correction when the camera reports MANUAL_POST_PROCESSING
        // or when capabilities haven't reported it as explicitly false (safe fallback: we always pass a valid CCM).
        val supportsManualCcm = currentCaps?.supportsManualPostProcessing ?: true
        val nrCandidate = _noiseReductionMode.value.takeIf {
            it == NoiseReductionSetting.AUTO || currentCaps?.noiseReductionModes?.contains(it) != false
        } ?: NoiseReductionSetting.AUTO
        val edgeCandidate = _edgeMode.value.takeIf {
            it == EdgeModeSetting.AUTO || currentCaps?.edgeModes?.contains(it) != false
        } ?: EdgeModeSetting.AUTO
        val faceCandidate = _faceDetectMode.value.takeIf {
            it == FaceDetectMode.OFF || currentCaps?.faceDetectModes?.contains(it) == true
        }

        val plan = Camera2OverridePolicy.build(
            state = _state.value,
            supportsFlatToneCurve = supportsFlat,
            flatToneCurveRequested = flatToneCurveRequested,
            previouslyHadFlatToneCurve = previouslyAppliedFlatCurve,
            manualKelvin = _manualKelvin.value,
            tint = _tint.value,
            referenceGains = frozenReferenceGains ?: meteredAutoGains,
            previouslyHadManualColorCorrection = previouslyAppliedManualColorCorrection,
            supportsManualPostProcessing = supportsManualCcm,
            noiseReductionMode = nrCandidate,
            edgeMode = edgeCandidate,
            faceDetectMode = faceCandidate,
            previouslyHadFaceDetect = previouslyAppliedFaceDetect,
        )
        if (!force && plan == lastAppliedPlan) return
        lastAppliedPlan = plan
        lastHardwareApplyMs = now

        val builder = CaptureRequestOptions.Builder()

        if (plan.overrideAeModeOff) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            plan.iso?.let { builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, it) }
            plan.shutterNs?.let { builder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, it) }
        }
        plan.aeLock?.let { builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, it) }

        val focusDist = plan.focusDistanceDiopters
        if (plan.overrideAfModeOff && focusDist != null) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focusDist)
        }

        plan.overrideWbMode?.let { mode ->
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, mapAwbMode(mode))
        }
        plan.awbLock?.let { builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, it) }

        val manualGains = plan.overrideRgbGains
        if (manualGains != null) {
            val ccm = meteredColorTransform ?: IDENTITY_COLOR_TRANSFORM
            val transformSource = if (meteredColorTransform != null) "live" else "identity"
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX,
            )
            // Crucial: always supply COLOR_CORRECTION_TRANSFORM alongside TRANSFORM_MATRIX mode,
            // otherwise HALs apply a zeroed 3x3 matrix and output pure black frames.
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_TRANSFORM,
                ccm,
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                RggbChannelVector(
                    manualGains.red.coerceIn(0.5f, 4.0f),
                    manualGains.greenEven.coerceIn(0.5f, 2.0f),
                    manualGains.greenOdd.coerceIn(0.5f, 2.0f),
                    manualGains.blue.coerceIn(0.5f, 4.0f),
                ),
            )
            previouslyAppliedManualColorCorrection = true
            if (!loggedManualWbSession) {
                loggedManualWbSession = true
                onDiagnostic?.invoke(
                    "WB manual ${_manualKelvin.value}K tint=${_tint.value} ccm=$transformSource " +
                        "gains=(${"%.2f".format(manualGains.red)},${"%.2f".format(manualGains.greenEven)},${"%.2f".format(manualGains.blue)})"
                )
            }
        } else if (plan.clearColorCorrectionToAuto) {
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY,
            )
            previouslyAppliedManualColorCorrection = false
            loggedManualWbSession = false
        }

        if (plan.overrideFlatToneCurve) {
            val pts = ColorEngineRules.FLAT_TONE_CURVE_POINTS
            builder.setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
            builder.setCaptureRequestOption(CaptureRequest.TONEMAP_CURVE, TonemapCurve(pts, pts, pts))
            previouslyAppliedFlatCurve = true
        } else if (plan.clearToneCurveToHighQuality) {
            builder.setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
            previouslyAppliedFlatCurve = false
        }

        plan.overrideNoiseReductionMode?.let { nr ->
            builder.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, mapNoiseReductionMode(nr))
        }
        plan.overrideEdgeMode?.let { edge ->
            builder.setCaptureRequestOption(CaptureRequest.EDGE_MODE, mapEdgeMode(edge))
        }
        if (plan.overrideFaceDetectMode != null) {
            builder.setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, mapFaceDetectMode(plan.overrideFaceDetectMode!!))
            previouslyAppliedFaceDetect = true
        } else if (plan.clearFaceDetectToOff) {
            builder.setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF)
            previouslyAppliedFaceDetect = false
        }

        Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(builder.build())
    }

    private fun isValidColorTransform(transform: ColorSpaceTransform): Boolean = runCatching {
        transform.copyElements(transformScratch, 0)
        val d0 = transformScratch[0].toDouble()
        val d4 = transformScratch[4].toDouble()
        val d8 = transformScratch[8].toDouble()
        if (!d0.isFinite() || !d4.isFinite() || !d8.isFinite()) return false
        abs(d0) + abs(d4) + abs(d8) > 0.25
    }.getOrDefault(false)

    private fun mapNoiseReductionMode(mode: NoiseReductionSetting): Int = when (mode) {
        NoiseReductionSetting.OFF -> CaptureRequest.NOISE_REDUCTION_MODE_OFF
        NoiseReductionSetting.FAST -> CaptureRequest.NOISE_REDUCTION_MODE_FAST
        NoiseReductionSetting.HIGH_QUALITY -> CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
        NoiseReductionSetting.MINIMAL -> CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL
        NoiseReductionSetting.ZSL -> CaptureRequest.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG
        NoiseReductionSetting.AUTO -> CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
    }

    private fun mapEdgeMode(mode: EdgeModeSetting): Int = when (mode) {
        EdgeModeSetting.OFF -> CaptureRequest.EDGE_MODE_OFF
        EdgeModeSetting.FAST -> CaptureRequest.EDGE_MODE_FAST
        EdgeModeSetting.HIGH_QUALITY -> CaptureRequest.EDGE_MODE_HIGH_QUALITY
        EdgeModeSetting.ZSL -> CaptureRequest.EDGE_MODE_ZERO_SHUTTER_LAG
        EdgeModeSetting.AUTO -> CaptureRequest.EDGE_MODE_HIGH_QUALITY
    }

    private fun mapFaceDetectMode(mode: FaceDetectMode): Int = when (mode) {
        FaceDetectMode.OFF -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        FaceDetectMode.SIMPLE -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
        FaceDetectMode.FULL -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
    }

    private fun mapAwbMode(mode: WhiteBalanceMode): Int = when (mode) {
        WhiteBalanceMode.AUTO -> CaptureRequest.CONTROL_AWB_MODE_AUTO
        WhiteBalanceMode.INCANDESCENT -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
        WhiteBalanceMode.FLUORESCENT -> CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
        WhiteBalanceMode.WARM_FLUORESCENT -> CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT
        WhiteBalanceMode.DAYLIGHT -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
        WhiteBalanceMode.CLOUDY_DAYLIGHT -> CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
        WhiteBalanceMode.TWILIGHT -> CaptureRequest.CONTROL_AWB_MODE_TWILIGHT
        WhiteBalanceMode.SHADE -> CaptureRequest.CONTROL_AWB_MODE_SHADE
        WhiteBalanceMode.MANUAL_KELVIN -> CaptureRequest.CONTROL_AWB_MODE_OFF
    }

    companion object {
        private const val METER_UPDATE_INTERVAL_MS = 500L
        private const val COLOR_CORRECTION_UPDATE_INTERVAL_MS = 1000L
        private const val HARDWARE_APPLY_INTERVAL_MS = 40L
        private val IDENTITY_COLOR_TRANSFORM = ColorSpaceTransform(
            intArrayOf(
                1, 1, 0, 1, 0, 1,
                0, 1, 1, 1, 0, 1,
                0, 1, 0, 1, 1, 1,
            )
        )
    }
}
