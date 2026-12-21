package com.example.procam.camera

import kotlin.math.log10
import kotlin.math.sqrt

enum class AudioInputType { BUILTIN, WIRED, USB, BLUETOOTH, UNKNOWN }

data class AudioInputDevice(
    val id: Int,
    val name: String,
    val type: AudioInputType,
    val sampleRates: List<Int> = emptyList(),
    val channelCounts: List<Int> = emptyList(),
)

data class AudioLevelReading(
    val amplitudeNormalized: Float, // 0f..1f
    val peakDbfs: Float,
    val rmsDbfs: Float,
    val clipping: Boolean,
    val mutedBySystem: Boolean = false,
)

data class AudioPipelineCapabilities(
    val supportsInputDeviceSelectionViaCameraX: Boolean = false,
    val supportsManualGainControl: Boolean = false,
    val supportsPreRecordMonitoring: Boolean = false,
    val supportsRecordingLevelStats: Boolean = true,
    val customPipelineProposal: String =
        "CameraX Recorder supports audio enable/disable and AudioStats.audioAmplitude during recording, " +
            "but not manual input gain, guaranteed per-device routing, or conflict-free pre-record monitoring. " +
            "Those require a dedicated AudioRecord + MediaCodec (AAC) + MediaMuxer pipeline (proposed separately before implementation).",
)

data class AudioRoutingState(
    val availableDevices: List<AudioInputDevice> = emptyList(),
    val preferredDeviceId: Int? = null,
    val activeDevice: AudioInputDevice? = null,
    val lastEvent: String? = null,
)

/**
 * Tracks audio input devices, honors user selection when connected,
 * and safely falls back on disconnect.
 */
class AudioInputRouter {
    var state: AudioRoutingState = AudioRoutingState()
        private set

    fun updateDevices(devices: List<AudioInputDevice>): AudioRoutingState {
        val prevActive = state.activeDevice
        val preferred = state.preferredDeviceId?.let { id -> devices.firstOrNull { it.id == id } }
        val fallback = devices.firstOrNull { it.type == AudioInputType.BUILTIN } ?: devices.firstOrNull()
        val nextActive = preferred ?: fallback
        val disconnected = prevActive != null && devices.none { it.id == prevActive.id }
        val event = when {
            disconnected && nextActive != null ->
                "Audio input '${prevActive?.name}' disconnected; switched to '${nextActive.name}'"
            disconnected ->
                "Audio input '${prevActive?.name}' disconnected; no input available"
            else -> null
        }
        state = AudioRoutingState(
            availableDevices = devices,
            preferredDeviceId = if (preferred != null) preferred.id else null,
            activeDevice = nextActive,
            lastEvent = event,
        )
        return state
    }

    fun selectDevice(deviceId: Int?): AudioRoutingState {
        if (deviceId == null) {
            val fallback = state.availableDevices.firstOrNull { it.type == AudioInputType.BUILTIN }
                ?: state.availableDevices.firstOrNull()
            state = state.copy(preferredDeviceId = null, activeDevice = fallback, lastEvent = "Audio input set to automatic")
            return state
        }
        val match = state.availableDevices.firstOrNull { it.id == deviceId } ?: return state
        state = state.copy(preferredDeviceId = match.id, activeDevice = match, lastEvent = null)
        return state
    }
}

class AudioLevelTracker(
    private val clipThresholdDbfs: Float = -0.5f,
    private val peakHoldDecayDb: Float = 1.5f,
) {
    private var peakHoldDbfs: Float = MIN_DBFS

    fun fromAmplitude(amplitudeNormalized: Double, muted: Boolean = false): AudioLevelReading {
        val amp = amplitudeNormalized.coerceIn(0.0, 1.0).toFloat()
        val dbfs = amplitudeToDbfs(amp)
        peakHoldDbfs = maxOf(dbfs, (peakHoldDbfs - peakHoldDecayDb).coerceAtLeast(MIN_DBFS))
        return AudioLevelReading(
            amplitudeNormalized = amp,
            peakDbfs = peakHoldDbfs,
            rmsDbfs = dbfs,
            clipping = !muted && dbfs >= clipThresholdDbfs,
            mutedBySystem = muted,
        )
    }

    fun fromPcm16(samples: ShortArray, count: Int = samples.size): AudioLevelReading {
        if (count <= 0) return fromAmplitude(0.0)
        var peak = 0
        var sumSq = 0.0
        for (i in 0 until count) {
            val s = kotlin.math.abs(samples[i].toInt())
            if (s > peak) peak = s
            val norm = samples[i] / 32768.0
            sumSq += norm * norm
        }
        val peakNorm = (peak / 32768.0).toFloat().coerceIn(0f, 1f)
        val rmsNorm = sqrt(sumSq / count.toDouble()).toFloat().coerceIn(0f, 1f)
        val peakDb = amplitudeToDbfs(peakNorm)
        val rmsDb = amplitudeToDbfs(rmsNorm)
        peakHoldDbfs = maxOf(peakDb, (peakHoldDbfs - peakHoldDecayDb).coerceAtLeast(MIN_DBFS))
        return AudioLevelReading(
            amplitudeNormalized = peakNorm,
            peakDbfs = peakHoldDbfs,
            rmsDbfs = rmsDb,
            clipping = peakDb >= clipThresholdDbfs,
        )
    }

    fun reset() {
        peakHoldDbfs = MIN_DBFS
    }

    companion object {
        const val MIN_DBFS = -96f

        fun amplitudeToDbfs(amplitude: Float): Float {
            if (amplitude <= 0.000016f) return MIN_DBFS
            return (20.0 * log10(amplitude.toDouble())).toFloat().coerceIn(MIN_DBFS, 0f)
        }
    }
}
