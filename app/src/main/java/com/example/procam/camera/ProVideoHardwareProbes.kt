package com.example.procam.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.os.Build

/**
 * Probes real device video codec support (H.264, HEVC, 10-bit profiles, APV Pro on API 36+),
 * constrained high-speed slow-motion capabilities, and full-sensor open-gate video sizes.
 */
class ProVideoHardwareProbes(private val context: Context) {
    fun probeCodecs(): List<CodecSupport> {
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        return listOf(
            CodecSupport(VideoCodec.AUTO, supported = true, supports10Bit = has10BitHevc(encoders)),
            probeCodec(encoders, VideoCodec.H264, "video/avc", minApi = 29, check10Bit = false),
            probeCodec(encoders, VideoCodec.HEVC, "video/hevc", minApi = 29, check10Bit = true),
            probeCodec(
                encoders,
                VideoCodec.APV_PRO,
                "video/apv",
                minApi = 36, // Android 16+
                check10Bit = true,
            ),
        )
    }

    private fun probeCodec(
        encoders: List<MediaCodecInfo>,
        codec: VideoCodec,
        mime: String,
        minApi: Int,
        check10Bit: Boolean,
    ): CodecSupport {
        if (Build.VERSION.SDK_INT < minApi) {
            return CodecSupport(codec, supported = false, note = "Requires Android API $minApi+")
        }
        val matches = encoders.filter { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
        if (matches.isEmpty()) {
            return CodecSupport(codec, supported = false, note = "No hardware/software encoder reports $mime")
        }
        val supports10Bit = if (check10Bit) has10BitForMime(matches, mime) else false
        return CodecSupport(
            codec = codec,
            supported = true,
            supports10Bit = supports10Bit,
            note = if (codec == VideoCodec.H264 || codec == VideoCodec.HEVC) {
                "CameraX Recorder selects codec automatically; explicit forcing requires custom MediaCodec pipeline"
            } else null,
        )
    }

    private fun has10BitHevc(encoders: List<MediaCodecInfo>): Boolean {
        val hevc = encoders.filter { info -> info.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) } }
        return has10BitForMime(hevc, "video/hevc")
    }

    private fun has10BitForMime(encoders: List<MediaCodecInfo>, mime: String): Boolean = encoders.any { info ->
        runCatching {
            val caps = info.getCapabilitiesForType(mime)
            val has10BitFormat = caps.colorFormats.any { it == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010 }
            has10BitFormat || caps.profileLevels.any { pl ->
                mime.equals("video/hevc", ignoreCase = true) &&
                    (pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
            }
        }.getOrDefault(false)
    }

    fun probeHighSpeed(cameraId: String): HighSpeedCapability {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return HighSpeedCapability(false, note = "CameraManager unavailable")
        return runCatching {
            val chars = manager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return HighSpeedCapability(false, note = "StreamConfigurationMap unavailable")
            val sizes = map.highSpeedVideoSizes?.map { Size2D(it.width, it.height) }.orEmpty()
            if (sizes.isEmpty()) {
                return HighSpeedCapability(false, note = "No high-speed slow-motion sizes reported on camera $cameraId")
            }
            val fpsBySize = mutableMapOf<Size2D, List<FpsRange>>()
            map.highSpeedVideoSizes?.forEach { sz ->
                val ranges = map.getHighSpeedVideoFpsRangesFor(sz)?.map { FpsRange(it.lower, it.upper) }.orEmpty()
                fpsBySize[Size2D(sz.width, sz.height)] = ranges
            }
            HighSpeedCapability(
                supported = true,
                sizes = sizes,
                fpsRangesBySize = fpsBySize,
                note = "Requires Camera2 constrained high-speed capture session (CameraX Recorder does not expose 120/240fps high-speed sessions)",
            )
        }.getOrElse { HighSpeedCapability(false, note = it.message) }
    }

    fun probeOpenGate(cameraId: String): OpenGateCapability {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return OpenGateCapability(false, note = "CameraManager unavailable")
        return runCatching {
            val chars = manager.getCameraCharacteristics(cameraId)
            val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                ?.let { Size2D(it.width(), it.height()) }
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val videoSizes = map?.getOutputSizes(MediaRecorder::class.java)
                ?.map { Size2D(it.width, it.height) }.orEmpty()
            OpenGateDetector.detect(active, videoSizes)
        }.getOrElse { OpenGateCapability(false, note = it.message) }
    }
}
