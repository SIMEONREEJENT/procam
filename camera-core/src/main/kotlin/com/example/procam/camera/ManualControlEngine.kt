package com.example.procam.camera

import kotlin.math.roundToLong

enum class ControlMode { AUTO, MANUAL }

data class ManualControl<T>(
    val available: Boolean = false,
    val mode: ControlMode = ControlMode.AUTO,
    val value: T? = null,
)

data class ManualControlState(
    val iso: ManualControl<Int> = ManualControl(),
    val shutterNs: ManualControl<Long> = ManualControl(),
    val focusDistanceDiopters: ManualControl<Float> = ManualControl(),
    val whiteBalanceMode: ManualControl<WhiteBalanceMode> = ManualControl(value = WhiteBalanceMode.AUTO),
    val aeLocked: Boolean = false,
    val awbLocked: Boolean = false,
    val isoRange: IsoRange? = null,
    val shutterRangeNs: ShutterRangeNs? = null,
    val focusRangeDiopters: ClosedFloatingPointRange<Float>? = null,
    val supportedWbModes: Set<WhiteBalanceMode> = setOf(WhiteBalanceMode.AUTO),
    val supportsAeLock: Boolean = false,
    val supportsAwbLock: Boolean = false,
) {
    /** True when Camera2 AE must be turned OFF (either ISO or shutter is manual). */
    val isManualExposureActive: Boolean
        get() = (iso.available && iso.mode == ControlMode.MANUAL) ||
            (shutterNs.available && shutterNs.mode == ControlMode.MANUAL)

    fun shutterAngleDegrees(fps: Float): Float? {
        val ns = shutterNs.value ?: return null
        return ShutterMath.shutterAngleDegrees(ns, fps)
    }
}

object ShutterMath {
    private const val NS_PER_SECOND = 1_000_000_000.0

    /** Converts shutter time (ns) and frame rate to cinematic shutter angle in degrees. */
    fun shutterAngleDegrees(exposureTimeNs: Long, fps: Float): Float? {
        if (exposureTimeNs <= 0L || fps <= 0f || fps.isNaN()) return null
        val framePeriodNs = NS_PER_SECOND / fps.toDouble()
        return ((exposureTimeNs.toDouble() / framePeriodNs) * 360.0).toFloat()
    }

    /** Converts shutter angle (e.g. 180°) and frame rate to exposure time in nanoseconds. */
    fun exposureTimeNsForAngle(angleDegrees: Float, fps: Float): Long? {
        if (angleDegrees <= 0f || fps <= 0f || angleDegrees.isNaN() || fps.isNaN()) return null
        val framePeriodNs = NS_PER_SECOND / fps.toDouble()
        return (framePeriodNs * (angleDegrees.toDouble() / 360.0)).roundToLong()
    }

    fun formatShutterSpeed(exposureTimeNs: Long): String {
        if (exposureTimeNs <= 0L) return "--"
        val seconds = exposureTimeNs / NS_PER_SECOND
        return if (seconds >= 0.3) {
            "%.1fs".format(seconds)
        } else {
            val denom = (NS_PER_SECOND / exposureTimeNs.toDouble()).roundToLong().coerceAtLeast(1L)
            "1/$denom"
        }
    }
}

/**
 * Pure manual control engine enforcing Camera2 AE/AF/AWB interaction rules
 * and safe clamp/reset behavior across lens and mode switches.
 */
object ManualControlEngine {
    private const val DEFAULT_FALLBACK_SHUTTER_NS = 16_666_667L // ~1/60s

    fun fromCapabilities(caps: LensCapabilities): ManualControlState = ManualControlState(
        iso = ManualControl(available = caps.supportsManualExposure && caps.isoRange != null, mode = ControlMode.AUTO),
        shutterNs = ManualControl(available = caps.supportsManualExposure && caps.shutterRangeNs != null, mode = ControlMode.AUTO),
        focusDistanceDiopters = ManualControl(available = caps.focusDistance.supported, mode = ControlMode.AUTO),
        whiteBalanceMode = ManualControl(available = caps.whiteBalanceModes.isNotEmpty(), mode = ControlMode.AUTO, value = WhiteBalanceMode.AUTO),
        aeLocked = false,
        awbLocked = false,
        isoRange = caps.isoRange,
        shutterRangeNs = caps.shutterRangeNs,
        focusRangeDiopters = if (caps.focusDistance.supported) caps.focusDistance.range else null,
        supportedWbModes = caps.whiteBalanceModes.ifEmpty { setOf(WhiteBalanceMode.AUTO) },
        supportsAeLock = caps.supportsAeLock,
        supportsAwbLock = caps.supportsAwbLock,
    )

    /** Reconciles existing manual values when switching lens or mode: clamp if supported, else reset. */
    fun reconcileForLens(current: ManualControlState, newCaps: LensCapabilities): ManualControlState {
        val base = fromCapabilities(newCaps)
        val iso = if (base.iso.available && current.iso.mode == ControlMode.MANUAL && current.iso.value != null && base.isoRange != null) {
            base.iso.copy(mode = ControlMode.MANUAL, value = base.isoRange.clamp(current.iso.value))
        } else base.iso

        val shutter = if (base.shutterNs.available && current.shutterNs.mode == ControlMode.MANUAL && current.shutterNs.value != null && base.shutterRangeNs != null) {
            base.shutterNs.copy(mode = ControlMode.MANUAL, value = base.shutterRangeNs.clamp(current.shutterNs.value))
        } else base.shutterNs

        val focus = if (base.focusDistanceDiopters.available && current.focusDistanceDiopters.mode == ControlMode.MANUAL &&
            current.focusDistanceDiopters.value != null && base.focusRangeDiopters != null
        ) {
            base.focusDistanceDiopters.copy(
                mode = ControlMode.MANUAL,
                value = current.focusDistanceDiopters.value.coerceIn(base.focusRangeDiopters.start, base.focusRangeDiopters.endInclusive),
            )
        } else base.focusDistanceDiopters

        val wb = if (current.whiteBalanceMode.mode == ControlMode.MANUAL &&
            current.whiteBalanceMode.value != null &&
            current.whiteBalanceMode.value in base.supportedWbModes
        ) {
            base.whiteBalanceMode.copy(mode = ControlMode.MANUAL, value = current.whiteBalanceMode.value)
        } else base.whiteBalanceMode

        val manualAe = iso.mode == ControlMode.MANUAL || shutter.mode == ControlMode.MANUAL
        return base.copy(
            iso = iso,
            shutterNs = shutter,
            focusDistanceDiopters = focus,
            whiteBalanceMode = wb,
            aeLocked = !manualAe && base.supportsAeLock && current.aeLocked,
            awbLocked = base.supportsAwbLock && current.awbLocked && wb.mode == ControlMode.AUTO,
        )
    }

    fun setIsoManual(state: ManualControlState, iso: Int, lastAutoShutterNs: Long? = null): ManualControlState {
        val range = state.isoRange ?: return state
        if (!state.iso.available) return state
        val clampedIso = range.clamp(iso)
        val partnerShutter = ensurePartnerShutter(state, lastAutoShutterNs)
        return state.copy(
            iso = state.iso.copy(mode = ControlMode.MANUAL, value = clampedIso),
            shutterNs = partnerShutter,
            aeLocked = false, // AE_MODE_OFF cannot keep AE lock active.
        )
    }

    fun setIsoAuto(state: ManualControlState): ManualControlState =
        state.copy(iso = state.iso.copy(mode = ControlMode.AUTO, value = null))

    fun setShutterManual(state: ManualControlState, shutterNs: Long, lastAutoIso: Int? = null): ManualControlState {
        val range = state.shutterRangeNs ?: return state
        if (!state.shutterNs.available) return state
        val clampedShutter = range.clamp(shutterNs)
        val partnerIso = ensurePartnerIso(state, lastAutoIso)
        return state.copy(
            shutterNs = state.shutterNs.copy(mode = ControlMode.MANUAL, value = clampedShutter),
            iso = partnerIso,
            aeLocked = false,
        )
    }

    fun setShutterAuto(state: ManualControlState): ManualControlState =
        state.copy(shutterNs = state.shutterNs.copy(mode = ControlMode.AUTO, value = null))

    fun setExposureAllAuto(state: ManualControlState): ManualControlState = state.copy(
        iso = state.iso.copy(mode = ControlMode.AUTO, value = null),
        shutterNs = state.shutterNs.copy(mode = ControlMode.AUTO, value = null),
    )

    fun setManualFocus(state: ManualControlState, diopters: Float): ManualControlState {
        val range = state.focusRangeDiopters ?: return state
        if (!state.focusDistanceDiopters.available) return state
        val clamped = diopters.coerceIn(range.start, range.endInclusive)
        return state.copy(
            focusDistanceDiopters = state.focusDistanceDiopters.copy(mode = ControlMode.MANUAL, value = clamped),
        )
    }

    fun setAutoFocus(state: ManualControlState): ManualControlState = state.copy(
        focusDistanceDiopters = state.focusDistanceDiopters.copy(mode = ControlMode.AUTO, value = null),
    )

    fun setWhiteBalanceMode(state: ManualControlState, mode: WhiteBalanceMode): ManualControlState {
        if (mode !in state.supportedWbModes) return state
        return if (mode == WhiteBalanceMode.AUTO) {
            state.copy(whiteBalanceMode = state.whiteBalanceMode.copy(mode = ControlMode.AUTO, value = WhiteBalanceMode.AUTO))
        } else {
            state.copy(
                whiteBalanceMode = state.whiteBalanceMode.copy(mode = ControlMode.MANUAL, value = mode),
                awbLocked = false,
            )
        }
    }

    fun setAeLock(state: ManualControlState, locked: Boolean): ManualControlState {
        if (!state.supportsAeLock || state.isManualExposureActive) return state
        return state.copy(aeLocked = locked)
    }

    fun setAwbLock(state: ManualControlState, locked: Boolean): ManualControlState {
        if (!state.supportsAwbLock || state.whiteBalanceMode.mode == ControlMode.MANUAL) return state
        return state.copy(awbLocked = locked)
    }

    private fun ensurePartnerShutter(state: ManualControlState, lastAutoShutterNs: Long?): ManualControl<Long> {
        val range = state.shutterRangeNs ?: return state.shutterNs
        if (state.shutterNs.mode == ControlMode.MANUAL && state.shutterNs.value != null) return state.shutterNs
        val fallback = lastAutoShutterNs ?: DEFAULT_FALLBACK_SHUTTER_NS
        return state.shutterNs.copy(value = range.clamp(fallback))
    }

    private fun ensurePartnerIso(state: ManualControlState, lastAutoIso: Int?): ManualControl<Int> {
        val range = state.isoRange ?: return state.iso
        if (state.iso.mode == ControlMode.MANUAL && state.iso.value != null) return state.iso
        val fallback = lastAutoIso ?: ((range.min + range.max.coerceAtMost(range.min * 4)) / 2)
        return state.iso.copy(value = range.clamp(fallback))
    }
}
