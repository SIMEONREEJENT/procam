package com.example.procam.camera

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Applies [ManualControlState], Kelvin/tint WB, and optional flat tone curve to a bound CameraX [Camera]
 * via Camera2 interop (`Camera2CameraControl`).
 *
 * Uses [Camera2OverridePolicy] so AUTO mode leaves CONTROL_AE_MODE, CONTROL_AF_MODE, CONTROL_AWB_MODE,
 * and TONEMAP_MODE unset — preserving CameraX photo flash (CONTROL_AE_MODE_ON_ALWAYS_FLASH) and
 * flash precapture completely.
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

    val focusPull = FocusPullController()
    val smoothZoom = SmoothZoomController()

    private var boundCamera: Camera? = null
    private var currentCaps: LensCapabilities? = null
    private var currentMode: Mode = Mode.PHOTO
    private var flatToneCurveRequested = false
    private var previouslyAppliedFlatCurve = false

    fun bind(camera: Camera, caps: LensCapabilities, mode: Mode = currentMode) {
        boundCamera = camera
        currentCaps = caps
        currentMode = mode
        val reconciled = ManualControlEngine.reconcileForLens(_state.value, caps)
        _state.value = reconciled
        if (!caps.supportsFlatToneCurve) flatToneCurveRequested = false
        applyToHardware()
    }

    fun clear() {
        boundCamera = null
        currentCaps = null
        focusPull.cancel()
        smoothZoom.cancel()
        previouslyAppliedFlatCurve = false
    }

    fun updateMeteredExposure(iso: Int?, shutterNs: Long?) {
        if (iso != null) _lastMeteredIso.value = iso
        if (shutterNs != null) _lastMeteredShutterNs.value = shutterNs
    }

    fun setIsoManual(iso: Int) = mutate {
        ManualControlEngine.setIsoManual(it, iso, _lastMeteredShutterNs.value)
    }

    fun setIsoAuto() = mutate { ManualControlEngine.setIsoAuto(it) }

    fun setShutterManual(shutterNs: Long) = mutate {
        ManualControlEngine.setShutterManual(it, shutterNs, _lastMeteredIso.value)
    }

    fun setShutterAngle(preset: ShutterAnglePreset, fps: Float) {
        val ns = ShutterMath.exposureTimeNsForAngle(preset.degrees, fps) ?: return
        setShutterManual(ns)
    }

    fun setShutterAuto() = mutate { ManualControlEngine.setShutterAuto(it) }

    fun setExposureAllAuto() = mutate { ManualControlEngine.setExposureAllAuto(it) }

    fun setManualFocus(diopters: Float) = mutate {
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

    fun setWhiteBalanceMode(mode: WhiteBalanceMode) = mutate {
        ManualControlEngine.setWhiteBalanceMode(it, mode)
    }

    fun setWhiteBalanceKelvinAndTint(kelvin: Int, tint: Float) {
        _manualKelvin.value = kelvin.coerceIn(WhiteBalanceKelvinMath.MIN_KELVIN, WhiteBalanceKelvinMath.MAX_KELVIN)
        _tint.value = tint.coerceIn(WhiteBalanceKelvinMath.MIN_TINT, WhiteBalanceKelvinMath.MAX_TINT)
        if (WhiteBalanceMode.MANUAL_KELVIN in _state.value.supportedWbModes) {
            mutate { ManualControlEngine.setWhiteBalanceMode(it, WhiteBalanceMode.MANUAL_KELVIN) }
        }
    }

    fun setAeLock(locked: Boolean) = mutate { ManualControlEngine.setAeLock(it, locked) }

    fun setAwbLock(locked: Boolean) = mutate { ManualControlEngine.setAwbLock(it, locked) }

    fun setFlatToneCurve(enabled: Boolean) {
        val supports = currentCaps?.supportsFlatToneCurve == true
        flatToneCurveRequested = enabled && supports
        applyToHardware()
    }

    private fun mutate(transform: (ManualControlState) -> ManualControlState) {
        val next = transform(_state.value)
        _state.value = next
        applyToHardware()
    }

    private fun applyToHardware() {
        val camera = boundCamera ?: return
        val supportsFlat = currentCaps?.supportsFlatToneCurve == true
        val plan = Camera2OverridePolicy.build(
            state = _state.value,
            supportsFlatToneCurve = supportsFlat,
            flatToneCurveRequested = flatToneCurveRequested,
            previouslyHadFlatToneCurve = previouslyAppliedFlatCurve,
            manualKelvin = _manualKelvin.value,
            tint = _tint.value,
        )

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

        plan.overrideRgbGains?.let { g ->
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX,
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                RggbChannelVector(g.red, g.greenEven, g.greenOdd, g.blue),
            )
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

        // Replaces the entire Camera2 interop options bundle; omitted keys revert to CameraX control
        // (essential so ImageCapture flashMode = FLASH_MODE_ON can trigger CONTROL_AE_MODE_ON_ALWAYS_FLASH).
        Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(builder.build())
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
}
