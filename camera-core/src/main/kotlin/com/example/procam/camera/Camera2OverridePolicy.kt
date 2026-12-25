package com.example.procam.camera

/**
 * Pure policy describing which Camera2 CaptureRequest keys should be explicitly overridden.
 * Crucial invariant: when AE/AF/AWB are in AUTO mode, those keys MUST stay unset (null)
 * so CameraX retains full control over photo flash (CONTROL_AE_MODE_ON_ALWAYS_FLASH),
 * flash precapture, and tap-to-focus triggers.
 */
data class Camera2OverridePlan(
    val overrideAeModeOff: Boolean,
    val iso: Int?,
    val shutterNs: Long?,
    val aeLock: Boolean?,
    val overrideAfModeOff: Boolean,
    val focusDistanceDiopters: Float?,
    val overrideWbMode: WhiteBalanceMode?,
    val awbLock: Boolean?,
    val overrideRgbGains: RgbGains?,
    val clearColorCorrectionToAuto: Boolean = false,
    val overrideFlatToneCurve: Boolean,
    val clearToneCurveToHighQuality: Boolean,
    val overrideNoiseReductionMode: NoiseReductionSetting? = null,
    val overrideEdgeMode: EdgeModeSetting? = null,
    val overrideFaceDetectMode: FaceDetectMode? = null,
    val clearFaceDetectToOff: Boolean = false,
)

object Camera2OverridePolicy {
    fun build(
        state: ManualControlState,
        supportsFlatToneCurve: Boolean,
        flatToneCurveRequested: Boolean,
        previouslyHadFlatToneCurve: Boolean,
        manualKelvin: Int? = null,
        tint: Float = 0f,
        referenceGains: RgbGains? = null,
        previouslyHadManualColorCorrection: Boolean = false,
        supportsManualPostProcessing: Boolean = true,
        noiseReductionMode: NoiseReductionSetting = NoiseReductionSetting.AUTO,
        edgeMode: EdgeModeSetting = EdgeModeSetting.AUTO,
        faceDetectMode: FaceDetectMode? = null,
        previouslyHadFaceDetect: Boolean = false,
    ): Camera2OverridePlan {
        val manualAe = state.isManualExposureActive
        val manualFocusDist = state.focusDistanceDiopters.value
        val manualAf = state.focusDistanceDiopters.available &&
            state.focusDistanceDiopters.mode == ControlMode.MANUAL &&
            manualFocusDist != null

        val wbMode = state.whiteBalanceMode.value ?: WhiteBalanceMode.AUTO
        val manualWb = state.whiteBalanceMode.mode == ControlMode.MANUAL && wbMode != WhiteBalanceMode.AUTO
        val useKelvinGains = manualWb &&
            wbMode == WhiteBalanceMode.MANUAL_KELVIN &&
            manualKelvin != null &&
            supportsManualPostProcessing
        val gains = if (useKelvinGains) {
            WhiteBalanceKelvinMath.combineWithReference(manualKelvin!!, tint, referenceGains)
        } else null

        val useFlatCurve = flatToneCurveRequested && supportsFlatToneCurve

        val activeFaceMode = faceDetectMode?.takeIf { it != FaceDetectMode.OFF }
        return Camera2OverridePlan(
            overrideAeModeOff = manualAe,
            iso = if (manualAe) state.iso.value else null,
            shutterNs = if (manualAe) state.shutterNs.value else null,
            // Only override AE_LOCK when actively locked or clearing manual AE;
            // never pin CONTROL_AE_MODE_ON in auto photo mode or flash breaks!
            aeLock = when {
                manualAe -> false
                state.aeLocked && state.supportsAeLock -> true
                else -> null
            },
            overrideAfModeOff = manualAf,
            focusDistanceDiopters = if (manualAf) manualFocusDist else null,
            overrideWbMode = if (manualWb) wbMode else null,
            awbLock = when {
                manualWb -> false
                state.awbLocked && state.supportsAwbLock -> true
                else -> null
            },
            overrideRgbGains = gains,
            clearColorCorrectionToAuto = gains == null && previouslyHadManualColorCorrection,
            overrideFlatToneCurve = useFlatCurve,
            clearToneCurveToHighQuality = !useFlatCurve && previouslyHadFlatToneCurve && supportsFlatToneCurve,
            overrideNoiseReductionMode = noiseReductionMode.takeIf { it != NoiseReductionSetting.AUTO },
            overrideEdgeMode = edgeMode.takeIf { it != EdgeModeSetting.AUTO },
            overrideFaceDetectMode = activeFaceMode,
            clearFaceDetectToOff = activeFaceMode == null && previouslyHadFaceDetect,
        )
    }
}
