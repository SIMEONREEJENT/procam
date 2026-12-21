package com.example.procam.camera

import kotlin.math.pow
import kotlin.math.tanh

/** Gain control model (-24 dB .. +24 dB) with soft limiter math for future custom AudioRecord pipeline. */
data class AudioGainConfig(
    val gainDb: Float = 0f,
    val softLimiterEnabled: Boolean = true,
) {
    val clampedDb: Float get() = gainDb.coerceIn(MIN_DB, MAX_DB)
    val linearMultiplier: Float get() = 10.0.pow(clampedDb / 20.0).toFloat()

    fun applySample(normalizedSample: Float): Float {
        val gained = normalizedSample * linearMultiplier
        return if (softLimiterEnabled) {
            tanh(gained.toDouble()).toFloat()
        } else {
            gained.coerceIn(-1f, 1f)
        }
    }

    companion object {
        const val MIN_DB = -24f
        const val MAX_DB = 24f
    }
}

enum class AudioOutputType { SPEAKER, WIRED_HEADPHONES, USB_HEADPHONES, BLUETOOTH_A2DP, BLUETOOTH_LE, UNKNOWN }

data class HeadphoneMonitorStatus(
    val connected: Boolean,
    val deviceName: String?,
    val outputType: AudioOutputType,
    val livePassThroughSupportedInCameraX: Boolean = false,
    val note: String = "Live low-latency headphone pass-through requires a custom AudioRecord + AudioTrack pipeline.",
)

data class WindNoiseReductionStatus(
    val available: Boolean,
    val enabled: Boolean,
    val note: String,
)
