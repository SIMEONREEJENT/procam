package com.example.procam.camera

/**
 * Pure persistence contract. No Android/DataStore dependency in camera-core.
 * Default Android adapter uses SharedPreferences; DataStore can replace it once approved.
 */
data class PersistedCameraSettings(
    val mode: Mode = Mode.PHOTO,
    val front: Boolean = false,
    val quality: VideoQuality? = null,
    val targetFps: Int? = null,
    val bitratePreset: VideoBitratePreset = VideoBitratePreset.AUTO,
    val stabilization: StabilizationMode = StabilizationMode.OFF,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR,
    val mirrorFrontVideo: Boolean = true,
    val mirrorFrontPhoto: Boolean = true,
    val audioEnabled: Boolean = true,
    val gridEnabled: Boolean = false,
    val guide: CompositionGuide = CompositionGuide.NONE,
    val activeProfileName: String? = null,
    val photoHdrMode: PhotoHdrMode = PhotoHdrMode.OFF,
    val photoFormat: PhotoFormat = PhotoFormat.JPEG,
    val multiFrameStackEnabled: Boolean = false,
)

interface SettingsStore {
    fun load(): PersistedCameraSettings
    fun save(settings: PersistedCameraSettings)
    fun clear()
}

object SettingsCodec {
    fun toMap(s: PersistedCameraSettings): Map<String, String> = buildMap {
        put("mode", s.mode.name)
        put("front", s.front.toString())
        s.quality?.let { put("quality", it.name) }
        s.targetFps?.let { put("targetFps", it.toString()) }
        put("bitratePreset", s.bitratePreset.name)
        put("stabilization", s.stabilization.name)
        put("dynamicRange", s.dynamicRange.name)
        put("mirrorFrontVideo", s.mirrorFrontVideo.toString())
        put("mirrorFrontPhoto", s.mirrorFrontPhoto.toString())
        put("audioEnabled", s.audioEnabled.toString())
        put("gridEnabled", s.gridEnabled.toString())
        put("guide", s.guide.name)
        s.activeProfileName?.let { put("activeProfileName", it) }
        put("photoHdrMode", s.photoHdrMode.name)
        put("photoFormat", s.photoFormat.name)
        put("multiFrameStackEnabled", s.multiFrameStackEnabled.toString())
    }

    fun fromMap(map: Map<String, String>): PersistedCameraSettings = PersistedCameraSettings(
        mode = enumOrDefault(map["mode"], Mode.PHOTO),
        front = map["front"]?.toBooleanStrictOrNull() ?: false,
        quality = map["quality"]?.let { name -> VideoQuality.entries.firstOrNull { it.name == name } },
        targetFps = map["targetFps"]?.toIntOrNull(),
        bitratePreset = enumOrDefault(map["bitratePreset"], VideoBitratePreset.AUTO),
        stabilization = enumOrDefault(map["stabilization"], StabilizationMode.OFF),
        dynamicRange = enumOrDefault(map["dynamicRange"], DynamicRangeType.SDR),
        mirrorFrontVideo = map["mirrorFrontVideo"]?.toBooleanStrictOrNull() ?: true,
        mirrorFrontPhoto = map["mirrorFrontPhoto"]?.toBooleanStrictOrNull() ?: true,
        audioEnabled = map["audioEnabled"]?.toBooleanStrictOrNull() ?: true,
        gridEnabled = map["gridEnabled"]?.toBooleanStrictOrNull() ?: false,
        guide = enumOrDefault(map["guide"], CompositionGuide.NONE),
        activeProfileName = map["activeProfileName"],
        photoHdrMode = enumOrDefault(map["photoHdrMode"], PhotoHdrMode.OFF),
        photoFormat = enumOrDefault(map["photoFormat"], PhotoFormat.JPEG),
        multiFrameStackEnabled = map["multiFrameStackEnabled"]?.toBooleanStrictOrNull() ?: false,
    )

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T =
        raw?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default
}

class InMemorySettingsStore(initial: PersistedCameraSettings = PersistedCameraSettings()) : SettingsStore {
    private var current = initial
    override fun load(): PersistedCameraSettings = current
    override fun save(settings: PersistedCameraSettings) { current = settings }
    override fun clear() { current = PersistedCameraSettings() }
}
