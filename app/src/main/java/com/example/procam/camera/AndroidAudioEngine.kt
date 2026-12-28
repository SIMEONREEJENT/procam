package com.example.procam.camera

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android audio input manager using AudioManager + AudioDeviceCallback.
 * Tracks built-in, wired, USB, and Bluetooth input devices and handles disconnects gracefully.
 *
 * Recording level metering uses CameraX VideoRecordEvent.Status audioStats during recording.
 * Manual input gain and conflict-free pre-record monitoring are NOT provided by CameraX Recorder;
 * see [pipelineCapabilities] for the exact boundary and custom pipeline proposal.
 */
class AndroidAudioEngine(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val router = AudioInputRouter()
    private val levelTracker = AudioLevelTracker()
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false

    val pipelineCapabilities = AudioPipelineCapabilities()

    private val _routing = MutableStateFlow(AudioRoutingState())
    val routing = _routing.asStateFlow()

    private val _level = MutableStateFlow(AudioLevelReading(0f, AudioLevelTracker.MIN_DBFS, AudioLevelTracker.MIN_DBFS, false))
    val level = _level.asStateFlow()

    private val _headphones = MutableStateFlow(HeadphoneMonitorStatus(false, null, AudioOutputType.SPEAKER))
    val headphones = _headphones.asStateFlow()

    private val _gainConfig = MutableStateFlow(AudioGainConfig())
    val gainConfig = _gainConfig.asStateFlow()

    private val _windNoiseReduction = MutableStateFlow(
        WindNoiseReductionStatus(
            available = false,
            enabled = false,
            note = "CameraX Recorder manages microphone routing, gain, and noise suppression internally. These settings are preview-only until a custom AudioRecord + MediaCodec pipeline is added.",
        )
    )
    val windNoiseReduction = _windNoiseReduction.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refreshDevices()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refreshDevices()
    }

    fun startMonitoringDevices() {
        if (registered) return
        registered = true
        audioManager.registerAudioDeviceCallback(callback, handler)
        refreshDevices()
    }

    fun stopMonitoringDevices() {
        if (!registered) return
        registered = false
        audioManager.unregisterAudioDeviceCallback(callback)
    }

    fun refreshDevices() {
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.isSource }
            .mapNotNull { info ->
                val mappedType = mapType(info.type)
                // Filter out internal Android pseudo-inputs (telephony, remote submix, FM, etc.)
                if (mappedType == AudioInputType.UNKNOWN) return@mapNotNull null
                val baseName = info.productName?.toString()?.takeIf { it.isNotBlank() } ?: defaultNameFor(info.type)
                val suffix = if (mappedType == AudioInputType.BUILTIN && !info.address.isNullOrBlank()) {
                    " (${info.address})"
                } else ""
                AudioInputDevice(
                    id = info.id,
                    name = "$baseName$suffix",
                    type = mappedType,
                    sampleRates = info.sampleRates.toList(),
                    channelCounts = info.channelCounts.toList(),
                )
            }
        _routing.value = router.updateDevices(inputs)
        refreshHeadphones()
    }

    fun refreshHeadphones() {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val phone = outputs.firstOrNull { d ->
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        _headphones.value = if (phone != null) {
            val type = when (phone.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioOutputType.WIRED_HEADPHONES
                AudioDeviceInfo.TYPE_USB_HEADSET -> AudioOutputType.USB_HEADPHONES
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> AudioOutputType.BLUETOOTH_A2DP
                else -> AudioOutputType.BLUETOOTH_LE
            }
            HeadphoneMonitorStatus(true, phone.productName?.toString(), type)
        } else {
            HeadphoneMonitorStatus(false, null, AudioOutputType.SPEAKER)
        }
    }

    fun setGainDb(db: Float) {
        _gainConfig.value = _gainConfig.value.copy(gainDb = db.coerceIn(AudioGainConfig.MIN_DB, AudioGainConfig.MAX_DB))
    }

    fun setWindNoiseReduction(enabled: Boolean) {
        val current = _windNoiseReduction.value
        _windNoiseReduction.value = current.copy(enabled = enabled && current.available)
    }

    fun selectInput(deviceId: Int?) {
        _routing.value = router.selectDevice(deviceId)
    }

    fun updateFromCameraXAmplitude(amplitude: Double, mutedBySystem: Boolean) {
        _level.value = levelTracker.fromAmplitude(amplitude, muted = mutedBySystem)
    }

    fun resetMeter() {
        levelTracker.reset()
        _level.value = AudioLevelReading(0f, AudioLevelTracker.MIN_DBFS, AudioLevelTracker.MIN_DBFS, false)
    }

    private fun mapType(type: Int): AudioInputType = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> AudioInputType.BUILTIN
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_AUX_LINE -> AudioInputType.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> AudioInputType.USB
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET -> AudioInputType.BLUETOOTH
        else -> AudioInputType.UNKNOWN
    }

    private fun defaultNameFor(type: Int): String = when (mapType(type)) {
        AudioInputType.BUILTIN -> "Built-in microphone"
        AudioInputType.WIRED -> "Wired microphone"
        AudioInputType.USB -> "USB microphone"
        AudioInputType.BLUETOOTH -> "Bluetooth microphone"
        AudioInputType.UNKNOWN -> "Audio input"
    }
}
