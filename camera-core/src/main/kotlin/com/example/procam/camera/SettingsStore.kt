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
    val gridEnabled: Boolean = true,
    val guide: CompositionGuide = CompositionGuide.RULE_OF_THIRDS,
    val activeProfileName: String? = null,
    val photoHdrMode: PhotoHdrMode = PhotoHdrMode.OFF,
    val photoFormat: PhotoFormat = PhotoFormat.JPEG,
    val photoAspectRatio: PhotoAspectRatio = PhotoAspectRatio.RATIO_4_3,
    val photoTimer: PhotoTimer = PhotoTimer.OFF,
    val burstCount: Int = 1,
    val multiFrameStackEnabled: Boolean = false,
    val activeColorProfile: ColorProfile = ColorProfile.SDR_STANDARD,
    val activeLutFile: String? = null,
    val activeLutBake: Boolean = false,
    val blurMode: BlurMode = BlurMode.OFF,
    val blurStrength: Float = 0.55f,
    val blurFocusRadius: Float = 0.24f,
    val blurHighlightBoost: Float = 0.45f,
    val blurUseMl: Boolean = true,
    val blurPreferDeviceBokeh: Boolean = false,
    val blurBakeIntoVideo: Boolean = false,
    val faceTrackingEnabled: Boolean = false,
    val faceEyeAfEnabled: Boolean = true,
    val faceLinkBlur: Boolean = true,
    val enhancePreset: EnhancePreset = EnhancePreset.OFF,
    val enhanceDenoise: Float = 0f,
    val enhanceSharpen: Float = 0f,
    val enhanceClarity: Float = 0f,
    val enhanceContrast: Float = 0f,
    val enhanceVibrance: Float = 0f,
    val enhanceMicroTone: Boolean = false,
    val enhanceFaceAware: Boolean = true,
    val levelEnabled: Boolean = false,
    val levelMetersEnabled: Boolean = true,
    val useSlateNaming: Boolean = false,
    val slateProject: String = "PRO",
    val slateReel: String = "A001",
    val slateScene: String = "01",
    val slateTake: Int = 1,
    val orientationLock: OrientationLockMode = OrientationLockMode.AUTO,
    val volumeButtonAction: VolumeButtonAction = VolumeButtonAction.SHUTTER_OR_RECORD,
    val zebraEnabled: Boolean = false,
    val zebraThreshold: Int = 242,
    val focusPeakingEnabled: Boolean = false,
    val histogramEnabled: Boolean = false,
    val waveformEnabled: Boolean = false,
    val falseColorEnabled: Boolean = false,
    val paradeEnabled: Boolean = false,
    val vectorscopeEnabled: Boolean = false,
    val simpleHud: Boolean = false,
    val hapticsEnabled: Boolean = true,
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
        put("photoAspectRatio", s.photoAspectRatio.name)
        put("photoTimer", s.photoTimer.name)
        put("burstCount", s.burstCount.toString())
        put("multiFrameStackEnabled", s.multiFrameStackEnabled.toString())
        put("activeColorProfile", s.activeColorProfile.name)
        s.activeLutFile?.let { put("activeLutFile", it) }
        put("activeLutBake", s.activeLutBake.toString())
        put("blurMode", s.blurMode.name)
        put("blurStrength", s.blurStrength.toString())
        put("blurFocusRadius", s.blurFocusRadius.toString())
        put("blurHighlightBoost", s.blurHighlightBoost.toString())
        put("blurUseMl", s.blurUseMl.toString())
        put("blurPreferDeviceBokeh", s.blurPreferDeviceBokeh.toString())
        put("blurBakeIntoVideo", s.blurBakeIntoVideo.toString())
        put("faceTrackingEnabled", s.faceTrackingEnabled.toString())
        put("faceEyeAfEnabled", s.faceEyeAfEnabled.toString())
        put("faceLinkBlur", s.faceLinkBlur.toString())
        put("enhancePreset", s.enhancePreset.name)
        put("enhanceDenoise", s.enhanceDenoise.toString())
        put("enhanceSharpen", s.enhanceSharpen.toString())
        put("enhanceClarity", s.enhanceClarity.toString())
        put("enhanceContrast", s.enhanceContrast.toString())
        put("enhanceVibrance", s.enhanceVibrance.toString())
        put("enhanceMicroTone", s.enhanceMicroTone.toString())
        put("enhanceFaceAware", s.enhanceFaceAware.toString())
        put("levelEnabled", s.levelEnabled.toString())
        put("levelMetersEnabled", s.levelMetersEnabled.toString())
        put("useSlateNaming", s.useSlateNaming.toString())
        put("slateProject", s.slateProject)
        put("slateReel", s.slateReel)
        put("slateScene", s.slateScene)
        put("slateTake", s.slateTake.toString())
        put("orientationLock", s.orientationLock.name)
        put("volumeButtonAction", s.volumeButtonAction.name)
        put("zebraEnabled", s.zebraEnabled.toString())
        put("zebraThreshold", s.zebraThreshold.toString())
        put("focusPeakingEnabled", s.focusPeakingEnabled.toString())
        put("histogramEnabled", s.histogramEnabled.toString())
        put("waveformEnabled", s.waveformEnabled.toString())
        put("falseColorEnabled", s.falseColorEnabled.toString())
        put("paradeEnabled", s.paradeEnabled.toString())
        put("vectorscopeEnabled", s.vectorscopeEnabled.toString())
        put("simpleHud", s.simpleHud.toString())
        put("hapticsEnabled", s.hapticsEnabled.toString())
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
        gridEnabled = map["gridEnabled"]?.toBooleanStrictOrNull() ?: true,
        guide = enumOrDefault(map["guide"], CompositionGuide.RULE_OF_THIRDS),
        activeProfileName = map["activeProfileName"],
        photoHdrMode = enumOrDefault(map["photoHdrMode"], PhotoHdrMode.OFF),
        photoFormat = enumOrDefault(map["photoFormat"], PhotoFormat.JPEG),
        photoAspectRatio = enumOrDefault(map["photoAspectRatio"], PhotoAspectRatio.RATIO_4_3),
        photoTimer = enumOrDefault(map["photoTimer"], PhotoTimer.OFF),
        burstCount = (map["burstCount"]?.toIntOrNull() ?: 1).coerceIn(1, 10),
        multiFrameStackEnabled = map["multiFrameStackEnabled"]?.toBooleanStrictOrNull() ?: false,
        activeColorProfile = enumOrDefault(map["activeColorProfile"], ColorProfile.SDR_STANDARD),
        activeLutFile = map["activeLutFile"],
        activeLutBake = map["activeLutBake"]?.toBooleanStrictOrNull() ?: false,
        blurMode = enumOrDefault(map["blurMode"], BlurMode.OFF),
        blurStrength = (map["blurStrength"]?.toFloatOrNull() ?: 0.55f).coerceIn(0f, 1f),
        blurFocusRadius = (map["blurFocusRadius"]?.toFloatOrNull() ?: 0.24f).coerceIn(0.10f, 0.50f),
        blurHighlightBoost = (map["blurHighlightBoost"]?.toFloatOrNull() ?: 0.45f).coerceIn(0f, 1f),
        blurUseMl = map["blurUseMl"]?.toBooleanStrictOrNull() ?: true,
        blurPreferDeviceBokeh = map["blurPreferDeviceBokeh"]?.toBooleanStrictOrNull() ?: false,
        blurBakeIntoVideo = map["blurBakeIntoVideo"]?.toBooleanStrictOrNull() ?: false,
        faceTrackingEnabled = map["faceTrackingEnabled"]?.toBooleanStrictOrNull() ?: false,
        faceEyeAfEnabled = map["faceEyeAfEnabled"]?.toBooleanStrictOrNull() ?: true,
        faceLinkBlur = map["faceLinkBlur"]?.toBooleanStrictOrNull() ?: true,
        enhancePreset = enumOrDefault(map["enhancePreset"], EnhancePreset.OFF),
        enhanceDenoise = (map["enhanceDenoise"]?.toFloatOrNull() ?: 0f).coerceIn(0f, 1f),
        enhanceSharpen = (map["enhanceSharpen"]?.toFloatOrNull() ?: 0f).coerceIn(0f, 1f),
        enhanceClarity = (map["enhanceClarity"]?.toFloatOrNull() ?: 0f).coerceIn(0f, 1f),
        enhanceContrast = (map["enhanceContrast"]?.toFloatOrNull() ?: 0f).coerceIn(0f, 1f),
        enhanceVibrance = (map["enhanceVibrance"]?.toFloatOrNull() ?: 0f).coerceIn(0f, 1f),
        enhanceMicroTone = map["enhanceMicroTone"]?.toBooleanStrictOrNull() ?: false,
        enhanceFaceAware = map["enhanceFaceAware"]?.toBooleanStrictOrNull() ?: true,
        levelEnabled = map["levelEnabled"]?.toBooleanStrictOrNull() ?: false,
        levelMetersEnabled = map["levelMetersEnabled"]?.toBooleanStrictOrNull() ?: true,
        useSlateNaming = map["useSlateNaming"]?.toBooleanStrictOrNull() ?: false,
        slateProject = map["slateProject"] ?: "PRO",
        slateReel = map["slateReel"] ?: "A001",
        slateScene = map["slateScene"] ?: "01",
        slateTake = (map["slateTake"]?.toIntOrNull() ?: 1).coerceAtLeast(1),
        orientationLock = enumOrDefault(map["orientationLock"], OrientationLockMode.AUTO),
        volumeButtonAction = enumOrDefault(map["volumeButtonAction"], VolumeButtonAction.SHUTTER_OR_RECORD),
        zebraEnabled = map["zebraEnabled"]?.toBooleanStrictOrNull() ?: false,
        zebraThreshold = (map["zebraThreshold"]?.toIntOrNull() ?: 242).coerceIn(180, 255),
        focusPeakingEnabled = map["focusPeakingEnabled"]?.toBooleanStrictOrNull() ?: false,
        histogramEnabled = map["histogramEnabled"]?.toBooleanStrictOrNull() ?: false,
        waveformEnabled = map["waveformEnabled"]?.toBooleanStrictOrNull() ?: false,
        falseColorEnabled = map["falseColorEnabled"]?.toBooleanStrictOrNull() ?: false,
        paradeEnabled = map["paradeEnabled"]?.toBooleanStrictOrNull() ?: false,
        vectorscopeEnabled = map["vectorscopeEnabled"]?.toBooleanStrictOrNull() ?: false,
        simpleHud = map["simpleHud"]?.toBooleanStrictOrNull() ?: false,
        hapticsEnabled = map["hapticsEnabled"]?.toBooleanStrictOrNull() ?: true,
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
