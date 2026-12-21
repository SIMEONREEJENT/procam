package com.example.procam.camera

data class SlateInfo(
    val project: String = "PRO",
    val reel: String = "A001",
    val scene: String = "01",
    val take: Int = 1,
) {
    fun nextTake(): SlateInfo = copy(take = (take + 1).coerceAtLeast(1))

    fun baseFilename(prefix: String, timestamp: String): String {
        val p = sanitize(project).ifEmpty { "PRO" }
        val r = sanitize(reel).ifEmpty { "A001" }
        val s = sanitize(scene).ifEmpty { "01" }
        val t = "T%03d".format(take.coerceAtLeast(1))
        return "${prefix}_${p}_${r}_S${s}_${t}_$timestamp"
    }

    companion object {
        fun sanitize(raw: String): String =
            raw.trim().uppercase().replace(Regex("[^A-Z0-9_-]"), "").take(16)
    }
}

data class ClipSidecarMetadata(
    val uri: String,
    val slate: SlateInfo,
    val cameraId: String?,
    val isFront: Boolean,
    val iso: Int?,
    val shutterNs: Long?,
    val wbMode: WhiteBalanceMode,
    val kelvin: Int?,
    val tint: Float?,
    val fps: Float?,
    val colorProfile: ColorProfile,
    val lutTitle: String?,
    val codecLabel: String?,
)

data class ExternalVolumeInfo(
    val id: String,
    val label: String,
    val path: String,
    val isRemovable: Boolean,
    val isPrimary: Boolean,
    val freeBytes: Long?,
    val totalBytes: Long?,
)

enum class CloudUploadStatus { PENDING, UPLOADING, COMPLETED, FAILED, CANCELLED }

data class CloudUploadItem(
    val id: String,
    val localUri: String,
    val displayName: String,
    val status: CloudUploadStatus = CloudUploadStatus.PENDING,
    val progress: Float = 0f,
    val attempts: Int = 0,
    val lastError: String? = null,
)

interface CloudUploadTransport {
    val isConfigured: Boolean
    val providerName: String
    fun upload(item: CloudUploadItem, onProgress: (Float) -> Unit): Result<Unit>
}

class UnconfiguredCloudTransport : CloudUploadTransport {
    override val isConfigured: Boolean = false
    override val providerName: String = "None"
    override fun upload(item: CloudUploadItem, onProgress: (Float) -> Unit): Result<Unit> =
        Result.failure(IllegalStateException("No cloud upload endpoint configured"))
}

/** Honest local upload queue: never simulates uploads when transport is unconfigured. */
class CloudUploadQueue(
    private val transport: CloudUploadTransport = UnconfiguredCloudTransport(),
    var wifiOnly: Boolean = true,
) {
    private val items = mutableListOf<CloudUploadItem>()

    val isConfigured: Boolean get() = transport.isConfigured
    fun snapshot(): List<CloudUploadItem> = items.toList()

    fun enqueue(id: String, localUri: String, displayName: String): CloudUploadItem {
        val item = CloudUploadItem(id = id, localUri = localUri, displayName = displayName)
        items += item
        return item
    }

    fun cancel(id: String): Boolean {
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val current = items[idx]
        if (current.status == CloudUploadStatus.COMPLETED) return false
        items[idx] = current.copy(status = CloudUploadStatus.CANCELLED)
        return true
    }

    fun processNext(isWifiConnected: Boolean): CloudUploadItem? {
        if (!transport.isConfigured) return null
        if (wifiOnly && !isWifiConnected) return null
        val idx = items.indexOfFirst { it.status == CloudUploadStatus.PENDING }
        if (idx < 0) return null
        val uploading = items[idx].copy(status = CloudUploadStatus.UPLOADING, attempts = items[idx].attempts + 1)
        items[idx] = uploading
        val result = transport.upload(uploading) { p ->
            val currentIdx = items.indexOfFirst { it.id == uploading.id }
            if (currentIdx >= 0) items[currentIdx] = items[currentIdx].copy(progress = p.coerceIn(0f, 1f))
        }
        val final = if (result.isSuccess) {
            uploading.copy(status = CloudUploadStatus.COMPLETED, progress = 1f, lastError = null)
        } else {
            uploading.copy(status = CloudUploadStatus.FAILED, lastError = result.exceptionOrNull()?.message)
        }
        items[idx] = final
        return final
    }
}

enum class VolumeButtonAction { DISABLED, SHUTTER_OR_RECORD, FOCUS_PULL, ZOOM_STEP }

enum class HardwareKeyEvent { VOLUME_UP, VOLUME_DOWN }

enum class HardwareActionResult { NONE, TRIGGER_CAPTURE, TOGGLE_RECORD, FOCUS_PULL, ZOOM_IN, ZOOM_OUT }

object HardwareKeyHandler {
    fun resolve(key: HardwareKeyEvent, action: VolumeButtonAction, mode: Mode): HardwareActionResult = when (action) {
        VolumeButtonAction.DISABLED -> HardwareActionResult.NONE
        VolumeButtonAction.SHUTTER_OR_RECORD -> if (mode == Mode.PHOTO) HardwareActionResult.TRIGGER_CAPTURE else HardwareActionResult.TOGGLE_RECORD
        VolumeButtonAction.FOCUS_PULL -> HardwareActionResult.FOCUS_PULL
        VolumeButtonAction.ZOOM_STEP -> if (key == HardwareKeyEvent.VOLUME_UP) HardwareActionResult.ZOOM_IN else HardwareActionResult.ZOOM_OUT
    }
}

enum class OrientationLockMode(val label: String) {
    AUTO("Auto"),
    PORTRAIT("Portrait"),
    LANDSCAPE_LEFT("Landscape L"),
    LANDSCAPE_RIGHT("Landscape R"),
}

object OrientationResolver {
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3

    fun resolve(sensorRotation: Int, lock: OrientationLockMode): Int = when (lock) {
        OrientationLockMode.AUTO -> sensorRotation
        OrientationLockMode.PORTRAIT -> ROTATION_0
        OrientationLockMode.LANDSCAPE_LEFT -> ROTATION_90
        OrientationLockMode.LANDSCAPE_RIGHT -> ROTATION_270
    }
}

/** Key-value codec for custom user camera profiles (zero JSON dependency). */
object ProfileCodec {
    fun encode(profiles: List<CameraProfile>): String = profiles.joinToString("\n") { p ->
        listOf(
            sanitizeField(p.name),
            p.mode.name,
            p.videoConfig.quality.name,
            p.videoConfig.fps?.toString().orEmpty(),
            p.videoConfig.bitratePreset.name,
            p.videoConfig.stabilization.name,
            p.videoConfig.dynamicRange.name,
            p.photoConfig.aspectRatio.name,
            p.photoConfig.format.name,
            p.colorProfile.name,
            p.guide.name,
            p.manualIso?.toString().orEmpty(),
            p.manualShutterNs?.toString().orEmpty(),
            p.manualFocusDiopters?.toString().orEmpty(),
            p.whiteBalanceMode.name,
        ).joinToString("|")
    }

    fun decode(raw: String): List<CameraProfile> = raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { line ->
            val f = line.split("|")
            if (f.size < 15) return@mapNotNull null
            CameraProfile(
                name = f[0],
                mode = enumOr(f[1], Mode.PHOTO),
                videoConfig = VideoConfig(
                    quality = enumOr(f[2], VideoQuality.FHD),
                    fps = f[3].toIntOrNull(),
                    bitratePreset = enumOr(f[4], VideoBitratePreset.AUTO),
                    stabilization = enumOr(f[5], StabilizationMode.OFF),
                    dynamicRange = enumOr(f[6], DynamicRangeType.SDR),
                ),
                photoConfig = PhotoConfig(
                    aspectRatio = enumOr(f[7], PhotoAspectRatio.RATIO_4_3),
                    format = enumOr(f[8], PhotoFormat.JPEG),
                ),
                colorProfile = enumOr(f[9], ColorProfile.SDR_STANDARD),
                guide = enumOr(f[10], CompositionGuide.NONE),
                manualIso = f[11].toIntOrNull(),
                manualShutterNs = f[12].toLongOrNull(),
                manualFocusDiopters = f[13].toFloatOrNull(),
                whiteBalanceMode = enumOr(f[14], WhiteBalanceMode.AUTO),
            )
        }.toList()

    private fun sanitizeField(s: String): String = s.replace("|", " ").replace("\n", " ").trim()

    private inline fun <reified T : Enum<T>> enumOr(raw: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: fallback
}
