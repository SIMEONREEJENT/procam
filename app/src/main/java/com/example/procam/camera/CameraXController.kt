package com.example.procam.camera

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * The only class that talks to camera hardware. The UI observes [state].
 * All lifecycle/recording/storage decisions live in [CameraSessionEngine] inside `:camera-core`.
 * Engine modules for Phases 1–8 are exposed here for upcoming UI integration without breaking
 * the [CameraController] contract.
 */
class CameraXController(private val context: Context) : CameraController {
    // Engine adapters (Phases 1–8)
    val settingsStore: SettingsStore = SharedPreferencesSettingsStore(context)
    private val restoredSettings = settingsStore.load()

    private val _state = MutableStateFlow(
        CameraUiState(
            mode = restoredSettings.mode,
            front = restoredSettings.front,
            quality = restoredSettings.quality,
        )
    )
    override val state = _state.asStateFlow()

    private val executor = ContextCompat.getMainExecutor(context)
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ProCam-IO").apply { isDaemon = true }
    }

    val manualControls = Camera2ManualControlAdapter()
    val monitoring = FrameAnalysisProcessor()
    val audioEngine = AndroidAudioEngine(context)
    val lutProcessor = LutGlSurfaceProcessor()
    val videoMetadataReader = VideoMetadataReader(context)
    val mediaBrowser = MediaStoreBrowser(context)
    val thermalMonitor = ThermalMonitor(context)
    val batteryMonitor = BatteryMonitor(context)
    val levelSensor = LevelSensorReader(context)
    val videoProbes = ProVideoHardwareProbes(context)
    val externalDisplayMonitor = ExternalDisplayMonitor(context)
    val lutLibrary = LutLibraryManager(context)
    val externalStorage = ExternalStorageManager(context)
    val profileRepository = ProfileRepository(context)
    val clipSidecars = ClipSidecarStore(context)
    val photoExifReader = PhotoExifReader(context)
    val cloudUploadQueue = CloudUploadQueue()
    val timecodeGenerator = TimecodeGenerator()
    val updater = GitHubUpdateChecker(context)
    val diagnosticLog = DiagnosticLog(maxEntries = 100)

    init {
        manualControls.onDiagnostic = { msg -> diagnosticLog.log("WB", msg) }
    }

    private val _photoHdrMode = MutableStateFlow(restoredSettings.photoHdrMode)
    val photoHdrMode = _photoHdrMode.asStateFlow()

    private val _multiFrameStackEnabled = MutableStateFlow(restoredSettings.multiFrameStackEnabled)
    val multiFrameStackEnabled = _multiFrameStackEnabled.asStateFlow()

    private val _activeExtensionHdr = MutableStateFlow(false)
    val activeExtensionHdr = _activeExtensionHdr.asStateFlow()

    private val _blurConfig = MutableStateFlow(
        DepthBlurConfig(
            mode = restoredSettings.blurMode,
            strength = restoredSettings.blurStrength,
            focusRadius = restoredSettings.blurFocusRadius,
            highlightBoost = restoredSettings.blurHighlightBoost,
            useMlSegmentation = restoredSettings.blurUseMl,
            preferDeviceBokeh = restoredSettings.blurPreferDeviceBokeh,
            bakeIntoVideo = restoredSettings.blurBakeIntoVideo,
        ).sanitized()
    )
    val blurConfig = _blurConfig.asStateFlow()

    private val _activeExtensionBokeh = MutableStateFlow(false)
    val activeExtensionBokeh = _activeExtensionBokeh.asStateFlow()

    private val _faceTrackingConfig = MutableStateFlow(
        FaceTrackingConfig(
            enabled = restoredSettings.faceTrackingEnabled,
            eyeAfEnabled = restoredSettings.faceEyeAfEnabled,
            linkBlurToFace = restoredSettings.faceLinkBlur,
        )
    )
    val faceTrackingConfig = _faceTrackingConfig.asStateFlow()

    private val _detectedFaces = MutableStateFlow<List<DetectedFace>>(emptyList())
    val detectedFaces = _detectedFaces.asStateFlow()

    private val _faceSensorAspect = MutableStateFlow(0.75f)
    val faceSensorAspect = _faceSensorAspect.asStateFlow()

    private val _activeLutFile = MutableStateFlow<String?>(restoredSettings.activeLutFile)
    val activeLutFile = _activeLutFile.asStateFlow()

    private val _activeLutName = MutableStateFlow<String?>(null)
    val activeLutName = _activeLutName.asStateFlow()

    private val _activeLutBake = MutableStateFlow(restoredSettings.activeLutBake)
    val activeLutBake = _activeLutBake.asStateFlow()

    private val _enhancePreset = MutableStateFlow(restoredSettings.enhancePreset)
    val enhancePreset = _enhancePreset.asStateFlow()

    private val _enhanceConfig = MutableStateFlow(
        ImageEnhanceConfig(
            denoise = restoredSettings.enhanceDenoise,
            sharpen = restoredSettings.enhanceSharpen,
            clarity = restoredSettings.enhanceClarity,
            contrast = restoredSettings.enhanceContrast,
            vibrance = restoredSettings.enhanceVibrance,
            microToneBalance = restoredSettings.enhanceMicroTone,
            faceAware = restoredSettings.enhanceFaceAware,
        ).sanitized()
    )
    val enhanceConfig = _enhanceConfig.asStateFlow()

    private val _guide = MutableStateFlow(restoredSettings.guide)
    val guide = _guide.asStateFlow()

    private val _levelEnabled = MutableStateFlow(restoredSettings.levelEnabled)
    val levelEnabled = _levelEnabled.asStateFlow()

    private val _levelMetersEnabled = MutableStateFlow(restoredSettings.levelMetersEnabled)
    val levelMetersEnabled = _levelMetersEnabled.asStateFlow()

    private val _useSlateNaming = MutableStateFlow(restoredSettings.useSlateNaming)
    val useSlateNaming = _useSlateNaming.asStateFlow()

    private val _simpleHud = MutableStateFlow(restoredSettings.simpleHud)
    val simpleHud = _simpleHud.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(restoredSettings.hapticsEnabled)
    val hapticsEnabled = _hapticsEnabled.asStateFlow()

    private val _recordingMuted = MutableStateFlow(false)
    val recordingMuted = _recordingMuted.asStateFlow()

    private val _monitoringConfig = MutableStateFlow(
        MonitoringConfig(
            zebraEnabled = restoredSettings.zebraEnabled,
            zebraThreshold = restoredSettings.zebraThreshold,
            focusPeakingEnabled = restoredSettings.focusPeakingEnabled,
            histogramEnabled = restoredSettings.histogramEnabled,
            waveformEnabled = restoredSettings.waveformEnabled,
            falseColorEnabled = restoredSettings.falseColorEnabled,
        )
    )
    val monitoringConfig = _monitoringConfig.asStateFlow()

    private val _paradeEnabled = MutableStateFlow(restoredSettings.paradeEnabled)
    val paradeEnabled = _paradeEnabled.asStateFlow()

    private val _vectorscopeEnabled = MutableStateFlow(restoredSettings.vectorscopeEnabled)
    val vectorscopeEnabled = _vectorscopeEnabled.asStateFlow()

    private val _screenFlashActive = MutableStateFlow(false)
    val screenFlashActive = _screenFlashActive.asStateFlow()

    private var lastFaceUpdateMs = 0L
    private var lastEyeAfMs = 0L
    private var lastEyeAfTarget: NormPoint? = null
    @Volatile var settingsOpen: Boolean = false

    private val _slateInfo = MutableStateFlow(
        SlateInfo(
            project = restoredSettings.slateProject,
            reel = restoredSettings.slateReel,
            scene = restoredSettings.slateScene,
            take = restoredSettings.slateTake,
        )
    )
    val slateInfo = _slateInfo.asStateFlow()

    private val _orientationLock = MutableStateFlow(restoredSettings.orientationLock)
    val orientationLock = _orientationLock.asStateFlow()

    private val _volumeButtonAction = MutableStateFlow(restoredSettings.volumeButtonAction)
    val volumeButtonAction = _volumeButtonAction.asStateFlow()

    private val _cleanScreen = MutableStateFlow(CleanScreenState())
    val cleanScreen = _cleanScreen.asStateFlow()

    private val _codecSupport = MutableStateFlow<List<CodecSupport>>(emptyList())
    val codecSupport = _codecSupport.asStateFlow()

    private val _highSpeedCapability = MutableStateFlow<HighSpeedCapability?>(null)
    val highSpeedCapability = _highSpeedCapability.asStateFlow()

    private val _openGateCapability = MutableStateFlow<OpenGateCapability?>(null)
    val openGateCapability = _openGateCapability.asStateFlow()

    private val _lensStops = MutableStateFlow<List<LensStop>>(emptyList())
    val lensStops = _lensStops.asStateFlow()

    private val _monitoringUsingFallback = MutableStateFlow(false)
    val monitoringUsingFallback = _monitoringUsingFallback.asStateFlow()

    private var remoteServer: LanRemoteServer? = null
    private var lastRawSensorRotation: Int = Surface.ROTATION_0

    private val _deviceCapabilities = MutableStateFlow<DeviceCapabilities?>(null)
    val deviceCapabilities = _deviceCapabilities.asStateFlow()

    private val _currentLensCapabilities = MutableStateFlow<LensCapabilities?>(null)
    val currentLensCapabilities = _currentLensCapabilities.asStateFlow()

    private val _lastVideoMetadata = MutableStateFlow<RecordedVideoMetadata?>(null)
    val lastVideoMetadata = _lastVideoMetadata.asStateFlow()

    private val _lastVideoDiffs = MutableStateFlow<List<VideoMetadataDiff>>(emptyList())
    val lastVideoDiffs = _lastVideoDiffs.asStateFlow()

    private val _activeVideoConfig = MutableStateFlow(
        VideoConfig(
            quality = restoredSettings.quality ?: VideoQuality.FHD,
            fps = restoredSettings.targetFps,
            bitratePreset = restoredSettings.bitratePreset,
            stabilization = restoredSettings.stabilization,
            dynamicRange = restoredSettings.dynamicRange,
            audioEnabled = restoredSettings.audioEnabled,
            mirrorFrontCamera = restoredSettings.mirrorFrontVideo,
        )
    )
    val activeVideoConfig = _activeVideoConfig.asStateFlow()

    private val _activePhotoConfig = MutableStateFlow(
        PhotoConfig(
            aspectRatio = restoredSettings.photoAspectRatio,
            format = restoredSettings.photoFormat,
            timer = restoredSettings.photoTimer,
            burst = BurstConfig(count = restoredSettings.burstCount),
            mirrorFrontCamera = restoredSettings.mirrorFrontPhoto,
        )
    )
    val activePhotoConfig = _activePhotoConfig.asStateFlow()

    private val _activeColorProfile = MutableStateFlow(restoredSettings.activeColorProfile)
    val activeColorProfile = _activeColorProfile.asStateFlow()

    private val _pauseState = MutableStateFlow(VideoPauseState.ACTIVE)
    val pauseState = _pauseState.asStateFlow()

    private val pauseController = VideoPauseController()
    private val photos = PhotoCapture(context)
    private val hdrEngine = AndroidHdrEngine(context, ioExecutor, photos, diagnosticLog)
    val subjectSegmenter = MlSubjectSegmenter()
    private val postProcessPipeline = AndroidPostProcessPipeline(context, ioExecutor, subjectSegmenter, diagnosticLog)
    private val recorder = VideoRecorder(context)

    private var owner: LifecycleOwner? = null
    private var view: PreviewView? = null
    private var provider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var capabilityRepository: CapabilityRepository? = null
    private var camera: Camera? = null
    private var photo: ImageCapture? = null
    private var video: VideoCapture<Recorder>? = null
    private var analysis: ImageAnalysis? = null
    private var activeLut: LutConfig? = null
    private var activeMonitoringConfig: MonitoringConfig = _monitoringConfig.value
    private var lastEffectiveVideoConfig: VideoConfig = VideoConfig()
    private var lastEffectivePhotoConfig: PhotoConfig = PhotoConfig()

    init {
        monitoring.updateConfig(_monitoringConfig.value)
        monitoring.paradeEnabled = _paradeEnabled.value
        monitoring.vectorscopeEnabled = _vectorscopeEnabled.value
        val savedLutFile = _activeLutFile.value
        if (!savedLutFile.isNullOrBlank()) {
            val loaded = lutLibrary.loadSaved(savedLutFile)
            if (loaded is LutParseResult.Success) {
                val cfg = loaded.lut.copy(bakeIntoRecording = _activeLutBake.value)
                activeLut = cfg
                _activeLutName.value = cfg.title
                lutProcessor.setLut(cfg)
            } else {
                _activeLutFile.value = null
            }
        }
        lutProcessor.setBlur(_blurConfig.value)
        lutProcessor.setGrading(
            contrast = _enhanceConfig.value.contrast,
            vibrance = _enhanceConfig.value.vibrance,
        )
    }

    private fun isExtensionHdrAvailable(front: Boolean): Boolean {
        val ext = extensionsManager ?: return false
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        return runCatching { ext.isExtensionAvailable(selector, ExtensionMode.HDR) }.getOrDefault(false)
    }

    private fun isExtensionBokehAvailable(front: Boolean): Boolean {
        val ext = extensionsManager ?: return false
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        return runCatching { ext.isExtensionAvailable(selector, ExtensionMode.BOKEH) }.getOrDefault(false)
    }

    private val port: CameraSessionPort = object : CameraSessionPort {
        override val isProviderReady: Boolean get() = provider != null

        override fun loadProvider(onResult: (Result<Unit>) -> Unit) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    val p = future.get()
                    provider = p
                    val repo = CapabilityRepository(p, context)
                    capabilityRepository = repo
                    _deviceCapabilities.value = runCatching { repo.inspectDevice(::isExtensionHdrAvailable, ::isExtensionBokehAvailable) }.getOrNull()
                    // Query CameraX vendor Extensions asynchronously without blocking initial preview bind.
                    runCatching {
                        val extFuture = ExtensionsManager.getInstanceAsync(context, p)
                        extFuture.addListener({
                            runCatching {
                                extensionsManager = extFuture.get()
                                _deviceCapabilities.value = runCatching { repo.inspectDevice(::isExtensionHdrAvailable, ::isExtensionBokehAvailable) }.getOrNull()
                                val sel = if (engine.state.front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                                runCatching { repo.inspectLens(p.getCameraInfo(sel), ::isExtensionHdrAvailable, ::isExtensionBokehAvailable) }.getOrNull()?.let {
                                    _currentLensCapabilities.value = it
                                    diagnosticLog.log(
                                        "EXT",
                                        "Extensions ready: backHDR=${isExtensionHdrAvailable(false)}, backBokeh=${isExtensionBokehAvailable(false)}, " +
                                            "frontHDR=${isExtensionHdrAvailable(true)}, frontBokeh=${isExtensionBokehAvailable(true)}, ultraHDR=${it.supportsUltraHdr}"
                                    )
                                }
                                val wantExtHdr = engine.state.mode == Mode.PHOTO &&
                                    _photoHdrMode.value == PhotoHdrMode.EXTENSION_HDR &&
                                    !_activeExtensionHdr.value &&
                                    isExtensionHdrAvailable(engine.state.front)
                                val wantExtBokeh = engine.state.mode == Mode.PHOTO &&
                                    _blurConfig.value.mode == BlurMode.PORTRAIT &&
                                    _blurConfig.value.preferDeviceBokeh &&
                                    !_activeExtensionBokeh.value &&
                                    isExtensionBokehAvailable(engine.state.front)
                                if ((wantExtHdr || wantExtBokeh) && !engine.state.busy) {
                                    engine.retry()
                                }
                            }
                        }, executor)
                    }
                    onResult(Result.success(Unit))
                } catch (e: Exception) {
                    onResult(Result.failure(e))
                }
            }, executor)
        }

        @OptIn(ExperimentalCamera2Interop::class)
        override fun bind(request: BindRequest): BindResult {
            val p = provider ?: return BindResult.Failed("Camera provider unavailable")
            val o = owner ?: return BindResult.Failed("No lifecycle owner")
            val v = view ?: return BindResult.Failed("No preview surface")
            val repo = capabilityRepository ?: CapabilityRepository(p, context).also { capabilityRepository = it }

            return try {
                camera?.cameraInfo?.cameraState?.removeObservers(o)
                manualControls.clear()
                p.unbindAll()
                camera = null; photo = null; video = null; analysis = null
                _activeExtensionHdr.value = false
                _activeExtensionBokeh.value = false
                _detectedFaces.value = emptyList()
                lastEyeAfTarget = null

                val back = repo.hasBack
                val front = repo.hasFront
                val useFront = CameraConfig.resolveFront(request.front, back, front)
                    ?: return BindResult.Failed("No camera found")
                val baseSelector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val lensInfo = p.getCameraInfo(baseSelector)
                val lensCaps = runCatching { repo.inspectLens(lensInfo, ::isExtensionHdrAvailable, ::isExtensionBokehAvailable) }.getOrNull()
                _currentLensCapabilities.value = lensCaps
                if (lensCaps != null) {
                    _lensStops.value = LensSelectorEngine.buildStops(lensCaps)
                    _highSpeedCapability.value = videoProbes.probeHighSpeed(lensCaps.cameraId)
                    _openGateCapability.value = videoProbes.probeOpenGate(lensCaps.cameraId)
                }
                if (_codecSupport.value.isEmpty()) {
                    _codecSupport.value = videoProbes.probeCodecs()
                }

                val requestedPhotoHdr = _photoHdrMode.value
                val curBlur = _blurConfig.value
                val wantsRawFormat = _activePhotoConfig.value.format != PhotoFormat.JPEG && lensCaps?.raw?.supported == true
                val wantExtensionBokeh = !wantsRawFormat &&
                    request.mode == Mode.PHOTO &&
                    curBlur.mode == BlurMode.PORTRAIT &&
                    curBlur.isActive &&
                    curBlur.preferDeviceBokeh &&
                    lensCaps?.supportsExtensionBokeh == true
                val wantExtensionHdr = !wantsRawFormat &&
                    !wantExtensionBokeh &&
                    request.mode == Mode.PHOTO &&
                    requestedPhotoHdr == PhotoHdrMode.EXTENSION_HDR &&
                    lensCaps?.supportsExtensionHdr == true
                val extensionMode = when {
                    wantExtensionBokeh -> ExtensionMode.BOKEH
                    wantExtensionHdr -> ExtensionMode.HDR
                    else -> null
                }
                val selector = if (extensionMode != null) {
                    runCatching {
                        extensionsManager?.getExtensionEnabledCameraSelector(baseSelector, extensionMode)
                    }.getOrNull() ?: baseSelector
                } else {
                    baseSelector
                }
                val usingVendorExtension = selector !== baseSelector
                val usingExtensionHdr = usingVendorExtension && extensionMode == ExtensionMode.HDR
                val usingExtensionBokeh = usingVendorExtension && extensionMode == ExtensionMode.BOKEH

                val previewBuilder = Preview.Builder()
                val previewExt = Camera2Interop.Extender(previewBuilder)
                val initialFaceMode = if (_faceTrackingConfig.value.enabled) {
                    when {
                        lensCaps?.faceDetectModes?.contains(FaceDetectMode.FULL) == true -> FaceDetectMode.FULL
                        lensCaps?.faceDetectModes?.contains(FaceDetectMode.SIMPLE) == true -> FaceDetectMode.SIMPLE
                        else -> FaceDetectMode.OFF
                    }
                } else FaceDetectMode.OFF
                if (initialFaceMode != FaceDetectMode.OFF) {
                    val code = if (initialFaceMode == FaceDetectMode.FULL) {
                        android.hardware.camera2.CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
                    } else {
                        android.hardware.camera2.CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
                    }
                    previewExt.setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, code)
                }
                val rotatedSensorAspect = lensCaps?.activeArraySize?.let { arr ->
                    val rot = ((lensCaps.sensorOrientationDegrees % 360) + 360) % 360
                    if (rot == 90 || rot == 270) {
                        arr.height.toFloat() / arr.width.coerceAtLeast(1).toFloat()
                    } else {
                        arr.width.toFloat() / arr.height.coerceAtLeast(1).toFloat()
                    }
                } ?: 0.75f
                _faceSensorAspect.value = rotatedSensorAspect

                // Feed live metered ISO, shutter speed, and AUTO color correction transform/gains back into
                // manualControls so Auto->Manual transitions smoothly without black frames or green casts.
                previewExt.setSessionCaptureCallback(
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            captureRequest: CaptureRequest,
                            result: TotalCaptureResult,
                        ) {
                            if (settingsOpen) return
                            manualControls.updateMeteredExposure(
                                iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                                shutterNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                            )
                            manualControls.updateMeteredColorCorrection(
                                transform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM),
                                gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS),
                            )
                            val ftCfg = _faceTrackingConfig.value
                            if (ftCfg.enabled && lensCaps?.activeArraySize != null) {
                                val nowMs = android.os.SystemClock.elapsedRealtime()
                                if (nowMs - lastFaceUpdateMs >= 100L) {
                                    lastFaceUpdateMs = nowMs
                                    val arr = lensCaps.activeArraySize!!
                                    val rot = lensCaps.sensorOrientationDegrees
                                    val rawFaces = result.get(CaptureResult.STATISTICS_FACES)
                                    val mapped = rawFaces?.mapNotNull { f ->
                                        val b = f.bounds ?: return@mapNotNull null
                                        if (b.width() <= 0 || b.height() <= 0) return@mapNotNull null
                                        val rect = FaceCoordinateMapper.mapRect(
                                            b.left, b.top, b.right, b.bottom,
                                            0, 0, arr.width, arr.height, rot, useFront,
                                        )
                                        val le = f.leftEyePosition?.takeIf {
                                            FaceCoordinateMapper.isInsideActiveArray(it.x, it.y, arr.width, arr.height)
                                        }?.let {
                                            FaceCoordinateMapper.mapPoint(it.x.toFloat(), it.y.toFloat(), 0, 0, arr.width, arr.height, rot, useFront)
                                        }
                                        val re = f.rightEyePosition?.takeIf {
                                            FaceCoordinateMapper.isInsideActiveArray(it.x, it.y, arr.width, arr.height)
                                        }?.let {
                                            FaceCoordinateMapper.mapPoint(it.x.toFloat(), it.y.toFloat(), 0, 0, arr.width, arr.height, rot, useFront)
                                        }
                                        val m = f.mouthPosition?.takeIf {
                                            FaceCoordinateMapper.isInsideActiveArray(it.x, it.y, arr.width, arr.height)
                                        }?.let {
                                            FaceCoordinateMapper.mapPoint(it.x.toFloat(), it.y.toFloat(), 0, 0, arr.width, arr.height, rot, useFront)
                                        }
                                        DetectedFace(f.id, f.score, rect, le, re, m)
                                    }.orEmpty()
                                    _detectedFaces.value = mapped

                                    val eyeTarget = EyeAfTargetSelector.pickTarget(mapped)
                                    if (eyeTarget != null) {
                                        val curBlurState = _blurConfig.value
                                        if (ftCfg.linkBlurToFace && curBlurState.isActive &&
                                            (kotlin.math.abs(eyeTarget.x - curBlurState.focalX) > 0.015f ||
                                                kotlin.math.abs(eyeTarget.y - curBlurState.focalY) > 0.015f)
                                        ) {
                                            setBlurFocalPoint(eyeTarget.x, eyeTarget.y)
                                        }
                                        if (ftCfg.eyeAfEnabled &&
                                            manualControls.state.value.focusDistanceDiopters.mode == ControlMode.AUTO &&
                                            nowMs - lastEyeAfMs >= 650L &&
                                            EyeAfTargetSelector.shouldRefocus(lastEyeAfTarget, eyeTarget)
                                        ) {
                                            lastEyeAfMs = nowMs
                                            lastEyeAfTarget = eyeTarget
                                            val pv = view
                                            if (pv != null && pv.width > 0 && pv.height > 0) {
                                                val viewAspect = pv.width.toFloat() / pv.height.toFloat()
                                                val projected = FaceCoordinateMapper.projectToFillCenter(eyeTarget, rotatedSensorAspect, viewAspect)
                                                val tx = (projected.x * pv.width).coerceIn(1f, (pv.width - 1).toFloat())
                                                val ty = (projected.y * pv.height).coerceIn(1f, (pv.height - 1).toFloat())
                                                executor.execute {
                                                    val pt = pv.meteringPointFactory.createPoint(tx, ty)
                                                    camera?.cameraControl?.startFocusAndMetering(
                                                        FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF).build()
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
                val preview = previewBuilder.build().also { it.surfaceProvider = v.surfaceProvider }

                val qualities = repo.qualities(baseSelector)
                val quality = CameraConfig.resolveQuality(request.quality, qualities)

                val useCases = mutableListOf<UseCase>(preview)
                var effectiveQuality = quality

                if (request.mode == Mode.PHOTO) {
                    val resolvedPhoto = lensCaps?.let {
                        PhotoEngineRules.resolveConfig(_activePhotoConfig.value, it).effective
                    } ?: _activePhotoConfig.value
                    lastEffectivePhotoConfig = resolvedPhoto

                    val imgBuilder = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setTargetRotation(request.rotation)
                        .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                    val ratio = when (resolvedPhoto.aspectRatio) {
                        PhotoAspectRatio.RATIO_4_3 -> AspectRatio.RATIO_4_3
                        PhotoAspectRatio.RATIO_16_9 -> AspectRatio.RATIO_16_9
                        PhotoAspectRatio.RATIO_1_1 -> AspectRatio.RATIO_4_3 // sensor crop fallback
                    }
                    imgBuilder.setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy(ratio, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                            .build()
                    )
                    val useRawPlusJpeg = resolvedPhoto.format == PhotoFormat.RAW_PLUS_JPEG && !usingVendorExtension
                    val useRawOnly = resolvedPhoto.format == PhotoFormat.RAW_DNG && !usingVendorExtension
                    val useUltraHdr = !useRawPlusJpeg && !useRawOnly &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        requestedPhotoHdr == PhotoHdrMode.ULTRA_HDR &&
                        lensCaps?.supportsUltraHdr == true &&
                        !usingVendorExtension
                    val outputFormat = when {
                        useRawPlusJpeg -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG
                        useRawOnly -> ImageCapture.OUTPUT_FORMAT_RAW
                        useUltraHdr -> ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
                        else -> ImageCapture.OUTPUT_FORMAT_JPEG
                    }
                    imgBuilder.setOutputFormat(outputFormat)
                    when {
                        useRawPlusJpeg -> diagnosticLog.log("RAW", "Photo bound with simultaneous RAW+JPEG (CameraX 1.5)")
                        useRawOnly -> diagnosticLog.log("RAW", "Photo bound with RAW/DNG output (CameraX 1.5)")
                        useUltraHdr -> diagnosticLog.log("HDR", "Photo bound with Ultra HDR (JPEG_R gainmap)")
                        usingExtensionHdr -> diagnosticLog.log("HDR", "Photo bound with CameraX ExtensionMode.HDR")
                        usingExtensionBokeh -> diagnosticLog.log("BLUR", "Photo bound with CameraX ExtensionMode.BOKEH")
                    }
                    val imgCapture = imgBuilder.build()
                    photo = imgCapture
                    useCases += imgCapture
                } else {
                    val requestedVideo = _activeVideoConfig.value.let {
                        if (quality != null) it.copy(quality = quality) else it
                    }
                    val resolvedVideo = lensCaps?.let {
                        VideoEngineRules.resolveConfig(requestedVideo, it).effective
                    } ?: requestedVideo
                    lastEffectiveVideoConfig = resolvedVideo
                    effectiveQuality = resolvedVideo.quality

                    val recBuilder = Recorder.Builder()
                    effectiveQuality?.let { recBuilder.setQualitySelector(QualitySelector.from(it.toCameraX())) }
                    resolvedVideo.targetBitrateBps()?.let { recBuilder.setTargetVideoEncodingBitRate(it) }

                    val vidBuilder = VideoCapture.Builder(recBuilder.build())
                        .setTargetRotation(request.rotation)
                        .setMirrorMode(
                            if (resolvedVideo.mirrorFrontCamera) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY
                            else MirrorMode.MIRROR_MODE_OFF
                        )
                    resolvedVideo.fps?.let { fps ->
                        vidBuilder.setTargetFrameRate(Range(fps, fps))
                    }
                    if (resolvedVideo.stabilization != StabilizationMode.OFF) {
                        vidBuilder.setVideoStabilizationEnabled(true)
                    }
                    if (resolvedVideo.dynamicRange != DynamicRangeType.SDR) {
                        vidBuilder.setDynamicRange(resolvedVideo.dynamicRange.toCameraX())
                    }
                    val vidCapture = vidBuilder.build()
                    video = vidCapture
                    useCases += vidCapture
                }

                // Attach off-main-thread monitoring analysis only when enabled, supported, and not in vendor extension mode.
                val anyMonitoring = activeMonitoringConfig.anyEnabled ||
                    monitoring.paradeEnabled ||
                    monitoring.vectorscopeEnabled
                monitoring.mirrorHorizontal = useFront
                val analysisAllowedByCaps = !usingVendorExtension &&
                    (lensCaps == null || MonitoringSupport.check(request.mode, lensCaps).supported)
                val wantAnalysis = anyMonitoring && analysisAllowedByCaps
                val imageAnalysis = if (wantAnalysis) {
                    ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        // Cap ImageAnalysis resolution to 320x240 so ISP & memory bandwidth drop ~10x
                        // while giving plenty of detail for 120x160 scopes/zebra/peaking.
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(Size(320, 240), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                                )
                                .build()
                        )
                        .build()
                        .also { it.setAnalyzer(monitoring.executor, monitoring) }
                } else null

                val wantLiveGrading = _enhanceConfig.value.contrast > 0.01f || _enhanceConfig.value.vibrance > 0.01f
                val wantGpuEffect = activeLut != null ||
                    ((curBlur.isRealTimeGpuActive || wantLiveGrading) && !usingVendorExtension)
                val bakeEffectToVideo = (activeLut?.bakeIntoRecording == true) ||
                    (request.mode == Mode.VIDEO && curBlur.mode == BlurMode.CINEMATIC && curBlur.isActive && curBlur.bakeIntoVideo)

                val bindCases: (CameraSelector, List<UseCase>, Boolean) -> Camera = { targetSelector, cases, allowEffect ->
                    if (wantGpuEffect && allowEffect) {
                        lutProcessor.setBlur(curBlur)
                        val effect = lutProcessor.createCameraEffect(
                            bakeIntoVideo = bakeEffectToVideo,
                        ) { /* keep camera running if GPU effect fails */ }
                        val groupBuilder = UseCaseGroup.Builder().addEffect(effect)
                        cases.forEach { groupBuilder.addUseCase(it) }
                        p.bindToLifecycle(o, targetSelector, groupBuilder.build())
                    } else {
                        p.bindToLifecycle(o, targetSelector, *cases.toTypedArray())
                    }
                }

                val bound = if (usingVendorExtension) {
                    try {
                        val c = bindCases(selector, useCases, false)
                        analysis = null
                        _activeExtensionHdr.value = usingExtensionHdr
                        _activeExtensionBokeh.value = usingExtensionBokeh
                        _monitoringUsingFallback.value = anyMonitoring
                        c
                    } catch (e: Exception) {
                        diagnosticLog.log("EXT", "Extension $extensionMode bind rejected (${e.javaClass.simpleName}); falling back to standard")
                        p.unbindAll()
                        _activeExtensionHdr.value = false
                        _activeExtensionBokeh.value = false
                        _monitoringUsingFallback.value = anyMonitoring
                        bindCases(baseSelector, useCases, true)
                    }
                } else if (imageAnalysis != null) {
                    try {
                        val c = bindCases(baseSelector, useCases + imageAnalysis, true)
                        analysis = imageAnalysis
                        _monitoringUsingFallback.value = false
                        diagnosticLog.log("CAM", "Bound ${request.mode} front=$useFront with YUV ImageAnalysis (320x240)")
                        c
                    } catch (e: Exception) {
                        // Device Camera2 HAL rejected Preview + Video + Analysis;
                        // fall back cleanly to Preview + Video + PreviewView bitmap scopes!
                        p.unbindAll()
                        analysis = null
                        _monitoringUsingFallback.value = true
                        diagnosticLog.log("CAM", "ImageAnalysis rejected (${e.javaClass.simpleName}); using preview fallback")
                        bindCases(baseSelector, useCases, true)
                    }
                } else {
                    analysis = null
                    _monitoringUsingFallback.value = anyMonitoring
                    diagnosticLog.log("CAM", "Bound ${request.mode} front=$useFront (analysis=$anyMonitoring, fallback=$anyMonitoring)")
                    bindCases(baseSelector, useCases, true)
                }

                camera = bound
                if (lensCaps != null) {
                    manualControls.bind(bound, lensCaps, request.mode)
                    manualControls.setFlatToneCurve(_activeColorProfile.value == ColorProfile.FLAT_TONE_CURVE)
                    manualControls.setFaceDetectMode(initialFaceMode)
                }

                val exposure = bound.cameraInfo.exposureState
                val expRange = if (exposure.isExposureCompensationSupported) {
                    exposure.exposureCompensationRange.let { r -> r.lower..r.upper }
                } else 0..0

                bound.cameraInfo.cameraState.observe(o) { cs ->
                    engine.onCameraState(cs.type == CameraState.Type.OPEN, cs.error?.code)
                }

                BindResult.Bound(
                    BoundCameraInfo(
                        front = useFront,
                        canSwitch = front && back,
                        hasFlash = bound.cameraInfo.hasFlashUnit(),
                        exposure = exposure.exposureCompensationIndex,
                        exposureRange = expRange,
                        qualities = qualities,
                        quality = effectiveQuality,
                    )
                )
            } catch (e: Exception) {
                BindResult.Failed("Could not start camera: ${e.message}")
            }
        }

        override fun unbindAll() {
            manualControls.clear()
            provider?.unbindAll()
            camera = null; photo = null; video = null; analysis = null
        }

        override fun clearObservers(ownerChanged: Boolean) {
            val prev = owner ?: return
            camera?.cameraInfo?.cameraState?.removeObservers(prev)
        }

        override fun enableTorch(on: Boolean) {
            camera?.cameraControl?.enableTorch(on)
        }

        override fun setFlashMode(on: Boolean) {
            val useScreenFlash = on && engine.state.front &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            _screenFlashActive.value = useScreenFlash
            photo?.flashMode = when {
                !on -> ImageCapture.FLASH_MODE_OFF
                useScreenFlash -> ImageCapture.FLASH_MODE_SCREEN
                else -> ImageCapture.FLASH_MODE_ON
            }
        }

        override fun setExposure(index: Int): Boolean {
            val ctrl = camera?.cameraControl ?: return false
            ctrl.setExposureCompensationIndex(index)
            return true
        }

        override fun setTargetRotation(rotation: Int, mode: Mode, recordingIdle: Boolean) {
            photo?.targetRotation = rotation
            if (recordingIdle) video?.targetRotation = rotation
        }

        override fun focus(x: Float, y: Float) {
            val factory = view?.meteringPointFactory ?: return
            camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(factory.createPoint(x, y)).build())
        }

        override fun zoomBy(factor: Float) {
            val zoom = camera?.cameraInfo?.zoomState?.value ?: return
            camera?.cameraControl?.setZoomRatio((zoom.zoomRatio * factor).coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio))
        }

        override fun takePhoto(onResult: (uri: String?, error: String?) -> Unit) {
            val capture = photo ?: return onResult(null, "Photo capture not ready")
            val cfg = lastEffectivePhotoConfig
            val mirror = engine.state.front && cfg.mirrorFrontCamera
            val activeSlate = if (_useSlateNaming.value) _slateInfo.value else null
            val wrapped: (String?, String?) -> Unit = { uri, err ->
                if (uri != null) {
                    recordSidecarForUri(uri)
                    if (_useSlateNaming.value) incrementTake()
                }
                diagnosticLog.log("PHOTO", if (uri != null) "Saved $uri" else "Error: $err")
                onResult(uri, err)
            }
            when (cfg.format) {
                PhotoFormat.RAW_DNG -> {
                    photos.takeRaw(capture, rawPlusJpeg = false, mirrorHorizontal = mirror, slate = activeSlate, onResult = wrapped)
                    return
                }
                PhotoFormat.RAW_PLUS_JPEG -> {
                    photos.takeRaw(
                        capture,
                        rawPlusJpeg = true,
                        mirrorHorizontal = mirror,
                        slate = activeSlate,
                        onAdditionalSaved = { extraUri -> recordSidecarForUri(extraUri) },
                        onResult = wrapped,
                    )
                    return
                }
                PhotoFormat.JPEG -> Unit
            }

            val hdr = _photoHdrMode.value
            val blur = _blurConfig.value
            val enhance = _enhanceConfig.value
            val capturedFaces = _detectedFaces.value
            val cropSquare = cfg.aspectRatio == PhotoAspectRatio.RATIO_1_1
            val useCpuPortraitBlur = blur.mode == BlurMode.PORTRAIT &&
                blur.isActive &&
                !_activeExtensionBokeh.value
            val pipeRequest = PostProcessRequest(
                applySingleFrameHdr = hdr == PhotoHdrMode.SINGLE_FRAME,
                enhanceConfig = enhance,
                blurConfig = if (useCpuPortraitBlur) blur else DepthBlurConfig(),
                detectedFaces = capturedFaces,
                cropSquare = cropSquare,
                slate = activeSlate,
                outputPrefix = when {
                    hdr == PhotoHdrMode.SINGLE_FRAME -> "HDR"
                    useCpuPortraitBlur -> "PORT"
                    enhance.isActive -> "ENH"
                    cropSquare -> "SQ"
                    else -> "PRO"
                },
            )
            val ctrl = camera?.cameraControl
            when {
                hdr == PhotoHdrMode.BRACKET_3 && ctrl != null -> {
                    hdrEngine.captureBracket3SinglePass(
                        capture = capture,
                        control = ctrl,
                        exposureRange = engine.state.exposureRange,
                        originalExposure = engine.state.exposure,
                        mirrorHorizontal = mirror,
                        pipeline = postProcessPipeline,
                        request = pipeRequest,
                        onResult = wrapped,
                    )
                }
                _multiFrameStackEnabled.value && hdr != PhotoHdrMode.ULTRA_HDR && !_activeExtensionHdr.value -> {
                    captureBurstStack(capture, mirror, pipeRequest, wrapped)
                }
                pipeRequest.hasAnyStage -> {
                    val tmpFile = java.io.File(context.cacheDir, "pipe_${System.currentTimeMillis()}.jpg")
                    photos.takeToFile(capture, tmpFile, mirrorHorizontal = mirror) { saved, err ->
                        if (saved != null) {
                            postProcessPipeline.processUri(
                                android.net.Uri.fromFile(saved).toString(),
                                pipeRequest,
                            ) { outUri, msg ->
                                if (outUri != null) {
                                    runCatching { saved.delete() }
                                    wrapped(outUri, null)
                                } else {
                                    saveTempFileFallback(saved, msg, wrapped)
                                }
                            }
                        } else {
                            runCatching { tmpFile.delete() }
                            wrapped(null, err)
                        }
                    }
                }
                else -> {
                    photos.take(capture, mirrorHorizontal = mirror, slate = activeSlate, onResult = wrapped)
                }
            }
        }

        private fun captureBurstStack(
            capture: ImageCapture,
            mirror: Boolean,
            request: PostProcessRequest,
            onResult: (String?, String?) -> Unit,
        ) {
            val frameCount = 3
            val stamp = System.currentTimeMillis()
            val files = mutableListOf<java.io.File>()
            fun finishStack() {
                if (files.size >= 2) {
                    postProcessPipeline.stackFilesAndProcess(files.toList(), request) { outUri, msg ->
                        wrappedStackResult(outUri, msg, onResult)
                    }
                } else if (files.size == 1) {
                    val only = files.first()
                    if (request.hasAnyStage) {
                        postProcessPipeline.processUri(android.net.Uri.fromFile(only).toString(), request) { outUri, msg ->
                            if (outUri != null) {
                                runCatching { only.delete() }
                                onResult(outUri, null)
                            } else {
                                saveTempFileFallback(only, msg, onResult)
                            }
                        }
                    } else {
                        saveTempFileFallback(only, null, onResult)
                    }
                } else {
                    onResult(null, "Multi-frame stack failed: no frames captured")
                }
            }
            fun step(index: Int) {
                if (index >= frameCount) {
                    finishStack()
                    return
                }
                val f = java.io.File(context.cacheDir, "stk_${stamp}_$index.jpg")
                photos.takeToFile(capture, f, mirrorHorizontal = mirror) { saved, err ->
                    if (saved != null) {
                        files += saved
                        step(index + 1)
                    } else {
                        diagnosticLog.log("STACK", "Frame $index failed: $err")
                        runCatching { f.delete() }
                        finishStack()
                    }
                }
            }
            step(0)
        }

        private fun wrappedStackResult(outUri: String?, msg: String?, onResult: (String?, String?) -> Unit) {
            onResult(outUri, if (outUri != null) null else msg)
        }

        private fun saveTempFileFallback(
            file: java.io.File,
            reason: String?,
            onResult: (String?, String?) -> Unit,
        ) {
            val activeSlate = if (_useSlateNaming.value) _slateInfo.value else null
            ioExecutor.execute {
                val saved = runCatching {
                    val values = mediaValues("IMG", "image/jpeg", "Pictures", slate = activeSlate)
                    val uri = checkNotNull(context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
                    file.inputStream().use { inp ->
                        checkNotNull(context.contentResolver.openOutputStream(uri)).use { out -> inp.copyTo(out) }
                    }
                    uri.toString()
                }.getOrNull()
                runCatching { file.delete() }
                executor.execute {
                    onResult(saved, if (saved != null) null else (reason ?: "Failed to save photo"))
                }
            }
        }

        override fun startRecording(audio: Boolean, rotation: Int, callbacks: RecordingCallbacks) {
            val capture = video ?: return callbacks.onFinalized(null, true, CaptureErrorCodes.VIDEO_INVALID_OUTPUT_OPTIONS)
            capture.targetRotation = rotation
            pauseController.reset()
            _pauseState.value = pauseController.pauseState
            _recordingMuted.value = false
            audioEngine.resetMeter()
            val activeSlate = if (_useSlateNaming.value) _slateInfo.value else null

            recorder.start(capture, audio, slate = activeSlate) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> callbacks.onStarted()
                    is VideoRecordEvent.Pause -> {
                        pauseController.onPaused(engine.state.recording)
                        _pauseState.value = pauseController.pauseState
                    }
                    is VideoRecordEvent.Resume -> {
                        pauseController.onResumed(engine.state.recording)
                        _pauseState.value = pauseController.pauseState
                    }
                    is VideoRecordEvent.Status -> {
                        callbacks.onDurationNanos(event.recordingStats.recordedDurationNanos)
                        val audioStats = event.recordingStats.audioStats
                        val muted = audioStats.audioState == AudioStats.AUDIO_STATE_MUTED ||
                            audioStats.audioState == AudioStats.AUDIO_STATE_DISABLED ||
                            audioStats.audioState == AudioStats.AUDIO_STATE_ENCODER_ERROR
                        audioEngine.updateFromCameraXAmplitude(audioStats.audioAmplitude, muted)
                    }
                    is VideoRecordEvent.Finalize -> {
                        pauseController.reset()
                        _pauseState.value = pauseController.pauseState
                        _recordingMuted.value = false
                        val uri = VideoRecorder.savedUri(event)
                        if (uri != null) {
                            recordSidecarForUri(uri)
                            incrementTake()
                            val requested = lastEffectiveVideoConfig
                            ioExecutor.execute {
                                val actual = videoMetadataReader.read(uri)
                                _lastVideoMetadata.value = actual
                                _lastVideoDiffs.value = if (actual != null) {
                                    VideoEngineRules.compareWithActual(requested, actual)
                                } else emptyList()
                            }
                        }
                        callbacks.onFinalized(uri, event.hasError(), event.error)
                    }
                }
            }
        }

        override fun stopRecording() {
            recorder.stop()
        }
    }

    private val engine: CameraSessionEngine = CameraSessionEngine(
        port = port,
        storageProbe = { freeBytes() },
        storagePolicy = StoragePolicy(),
        onStateChange = { _state.value = it },
        initialState = _state.value,
    )

    override fun attach(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        if (owner === lifecycleOwner && view === previewView) return
        val ownerChanged = owner != null && owner !== lifecycleOwner
        if (ownerChanged) {
            owner?.let { camera?.cameraInfo?.cameraState?.removeObservers(it) }
        }
        owner = lifecycleOwner
        view = previewView
        audioEngine.startMonitoringDevices()
        thermalMonitor.start()
        externalDisplayMonitor.start()
        engine.attach(ownerChanged)
    }

    override fun detach(lifecycleOwner: LifecycleOwner) {
        if (owner === lifecycleOwner) release()
    }

    override fun retry() = engine.retry()

    override fun onBackground() {
        engine.onBackground()
        levelSensor.stop()
    }

    override fun release() {
        owner?.let { camera?.cameraInfo?.cameraState?.removeObservers(it) }
        owner = null; view = null
        audioEngine.stopMonitoringDevices()
        thermalMonitor.stop()
        externalDisplayMonitor.stop()
        levelSensor.stop()
        engine.release()
    }

    fun shutdownExecutors() {
        remoteServer?.release()
        remoteServer = null
        updater.release()
        monitoring.release()
        lutProcessor.release()
        subjectSegmenter.release()
        ioExecutor.shutdownNow()
    }

    override fun setMode(mode: Mode) {
        engine.setMode(mode)
        persistCurrentSettings()
    }

    override fun switchCamera() {
        engine.switchCamera()
        persistCurrentSettings()
    }

    override fun setQuality(q: VideoQuality) {
        _activeVideoConfig.value = _activeVideoConfig.value.copy(quality = q)
        engine.setQuality(q)
        persistCurrentSettings()
    }

    override fun setRotation(r: Int) {
        lastRawSensorRotation = r
        engine.setRotation(OrientationResolver.resolve(r, _orientationLock.value))
    }
    override fun toggleFlash() = engine.toggleFlash()
    override fun setExposure(index: Int) = engine.setExposure(index)
    override fun focus(x: Float, y: Float) = engine.focus(x, y)
    override fun zoomBy(factor: Float) = engine.zoomBy(factor)
    override fun takePhoto() = engine.takePhoto()
    fun takePhoto(onComplete: () -> Unit) = engine.takePhoto(onComplete)
    override fun startRecording(audio: Boolean) = engine.startRecording(audio)
    override fun stopRecording() = engine.stopRecording()

    // Non-breaking engine control hooks:
    fun pauseRecording() {
        if (pauseController.canPause(engine.state.recording)) recorder.pause()
    }

    fun resumeRecording() {
        if (pauseController.canResume(engine.state.recording)) recorder.resume()
    }

    fun toggleRecordingMute(): Boolean {
        if (engine.state.recording != Recording.RECORDING) return false
        val next = !_recordingMuted.value
        val ok = recorder.setMuted(next)
        if (ok) _recordingMuted.value = next
        return ok
    }

    fun lockAeAf(x: Float, y: Float) {
        val factory = view?.meteringPointFactory ?: return
        val pt = factory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .disableAutoCancel()
            .build()
        camera?.cameraControl?.startFocusAndMetering(action)
        manualControls.setAeLock(true)
        manualControls.setAfLock(true, manualControls.state.value.focusDistanceDiopters.value ?: 0f)
    }

    fun unlockAeAf() {
        manualControls.setAeLock(false)
        manualControls.setAutoFocus()
        camera?.cameraControl?.cancelFocusAndMetering()
    }

    fun updateVideoConfig(config: VideoConfig) {
        _activeVideoConfig.value = config
        if (engine.state.mode == Mode.VIDEO && !engine.state.busy) engine.retry()
        persistCurrentSettings()
    }

    fun updatePhotoConfig(config: PhotoConfig) {
        var next = config
        if (next.burst.count > 1) {
            if (_multiFrameStackEnabled.value) _multiFrameStackEnabled.value = false
            if (_photoHdrMode.value == PhotoHdrMode.BRACKET_3) _photoHdrMode.value = PhotoHdrMode.OFF
        }
        val prevFormat = _activePhotoConfig.value.format
        val prevRatio = _activePhotoConfig.value.aspectRatio
        _activePhotoConfig.value = next
        if (engine.state.mode == Mode.PHOTO && !engine.state.busy &&
            (prevFormat != next.format || prevRatio != next.aspectRatio)
        ) {
            engine.retry()
        }
        persistCurrentSettings()
    }

    /** Applies a shooting preset atomically with at most ONE camera unbind/rebind cycle. */
    fun applyProfile(profile: CameraProfile) {
        val caps = _currentLensCapabilities.value
        val effectiveProfile = if (caps != null) ColorEngineRules.resolveProfile(profile.colorProfile, caps) else profile.colorProfile
        val targetDr = ColorEngineRules.dynamicRangeFor(effectiveProfile)
        _activeVideoConfig.value = profile.videoConfig.copy(dynamicRange = targetDr)
        _activePhotoConfig.value = profile.photoConfig
        _activeColorProfile.value = effectiveProfile
        _guide.value = profile.guide
        manualControls.setFlatToneCurve(effectiveProfile == ColorProfile.FLAT_TONE_CURVE)
        persistCurrentSettings()
        if (engine.state.mode != profile.mode) {
            engine.setMode(profile.mode)
        } else if (!engine.state.busy) {
            engine.retry()
        }
    }

    fun setMonitoringConfig(config: MonitoringConfig) {
        val hadAnalysis = analysis != null
        activeMonitoringConfig = config
        _monitoringConfig.value = config
        monitoring.updateConfig(config)
        val wantAnalysis = config.anyEnabled || monitoring.paradeEnabled || monitoring.vectorscopeEnabled
        // Never flicker/rebind when toggling between scopes while ImageAnalysis is already bound
        // or when fallback bitmap mode is active!
        if (!wantAnalysis && hadAnalysis && !engine.state.busy) {
            engine.retry()
        } else if (wantAnalysis && !hadAnalysis && !_monitoringUsingFallback.value && !engine.state.busy) {
            engine.retry()
        }
        persistCurrentSettings()
    }

    fun setColorProfile(profile: ColorProfile) {
        val caps = _currentLensCapabilities.value
        val effective = if (caps != null) ColorEngineRules.resolveProfile(profile, caps) else ColorProfile.SDR_STANDARD
        _activeColorProfile.value = effective
        val targetDr = ColorEngineRules.dynamicRangeFor(effective)
        _activeVideoConfig.value = _activeVideoConfig.value.copy(dynamicRange = targetDr)
        manualControls.setFlatToneCurve(effective == ColorProfile.FLAT_TONE_CURVE)
        if (engine.state.mode == Mode.VIDEO && !engine.state.busy) engine.retry()
        persistCurrentSettings()
    }

    fun setLut(lut: LutConfig?, fileName: String? = null) {
        val hadLut = activeLut != null
        activeLut = lut
        _activeLutFile.value = if (lut != null) (fileName ?: _activeLutFile.value) else null
        _activeLutName.value = lut?.title
        _activeLutBake.value = lut?.bakeIntoRecording == true
        lutProcessor.setLut(lut)
        persistCurrentSettings()
        val hasLut = lut != null
        if ((hadLut != hasLut || lut?.bakeIntoRecording == true) && !engine.state.busy) {
            engine.retry()
        }
    }

    fun setSlateInfo(slate: SlateInfo) {
        _slateInfo.value = slate
        persistCurrentSettings()
    }

    fun incrementTake() {
        _slateInfo.value = _slateInfo.value.nextTake()
        persistCurrentSettings()
    }

    fun setGuide(next: CompositionGuide) {
        _guide.value = next
        persistCurrentSettings()
    }

    fun setLevelEnabled(enabled: Boolean) {
        _levelEnabled.value = enabled
        persistCurrentSettings()
    }

    fun setLevelMetersEnabled(enabled: Boolean) {
        _levelMetersEnabled.value = enabled
        persistCurrentSettings()
    }

    fun setUseSlateNaming(enabled: Boolean) {
        _useSlateNaming.value = enabled
        persistCurrentSettings()
    }

    fun setSimpleHud(enabled: Boolean) {
        _simpleHud.value = enabled
        persistCurrentSettings()
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _hapticsEnabled.value = enabled
        persistCurrentSettings()
    }

    fun setOrientationLock(mode: OrientationLockMode) {
        _orientationLock.value = mode
        engine.setRotation(OrientationResolver.resolve(lastRawSensorRotation, mode))
        persistCurrentSettings()
    }

    fun setVolumeButtonAction(action: VolumeButtonAction) {
        _volumeButtonAction.value = action
        persistCurrentSettings()
    }

    fun toggleCleanScreen() { _cleanScreen.value = _cleanScreen.value.toggle() }

    fun setColorScopes(parade: Boolean, vectorscope: Boolean) {
        val hadAnalysis = analysis != null
        _paradeEnabled.value = parade
        _vectorscopeEnabled.value = vectorscope
        monitoring.paradeEnabled = parade
        monitoring.vectorscopeEnabled = vectorscope
        monitoring.clearIfIdle()
        val wantAnalysis = activeMonitoringConfig.anyEnabled || parade || vectorscope
        if (!wantAnalysis && hadAnalysis && !engine.state.busy) {
            engine.retry()
        } else if (wantAnalysis && !hadAnalysis && !_monitoringUsingFallback.value && !engine.state.busy) {
            engine.retry()
        }
        persistCurrentSettings()
    }

    fun selectLensStop(stop: LensStop) {
        val zoom = camera?.cameraInfo?.zoomState?.value ?: return
        camera?.cameraControl?.setZoomRatio(stop.zoomRatio.coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio))
    }

    fun handleVolumeKey(key: HardwareKeyEvent): Boolean {
        return when (HardwareKeyHandler.resolve(key, _volumeButtonAction.value, engine.state.mode)) {
            HardwareActionResult.NONE -> false
            HardwareActionResult.TRIGGER_CAPTURE -> { takePhoto(); true }
            HardwareActionResult.TOGGLE_RECORD -> {
                if (engine.state.recording == Recording.IDLE) startRecording(_activeVideoConfig.value.audioEnabled)
                else stopRecording()
                true
            }
            HardwareActionResult.FOCUS_PULL -> {
                val now = android.os.SystemClock.elapsedRealtime()
                manualControls.focusPull.pullAToB(1000L, now)
                true
            }
            HardwareActionResult.ZOOM_IN -> { zoomBy(1.1f); true }
            HardwareActionResult.ZOOM_OUT -> { zoomBy(0.9f); true }
        }
    }

    fun startRemoteServer(authToken: String, port: Int = LanRemoteServer.DEFAULT_PORT): Result<Unit> {
        remoteServer?.release()
        val srv = LanRemoteServer(port = port, authToken = authToken) { pkt ->
            when (pkt.command) {
                RemoteCommand.START_RECORD -> { startRecording(_activeVideoConfig.value.audioEnabled); "OK|REC_REQ" }
                RemoteCommand.STOP_RECORD -> { stopRecording(); "OK|STOP_REQ" }
                RemoteCommand.TAKE_PHOTO -> { takePhoto(); "OK|PHOTO_REQ" }
                RemoteCommand.SET_MODE_PHOTO -> { setMode(Mode.PHOTO); "OK|PHOTO" }
                RemoteCommand.SET_MODE_VIDEO -> { setMode(Mode.VIDEO); "OK|VIDEO" }
                RemoteCommand.SWITCH_CAMERA -> { switchCamera(); "OK|SWITCH" }
                RemoteCommand.SYNC_START -> { startRecording(_activeVideoConfig.value.audioEnabled); "OK|SYNC_START" }
                RemoteCommand.SYNC_STOP -> { stopRecording(); "OK|SYNC_STOP" }
                RemoteCommand.PING -> "PONG"
            }
        }
        remoteServer = srv
        return srv.start()
    }

    fun stopRemoteServer() {
        remoteServer?.release()
        remoteServer = null
    }

    fun getLocalIpAddress(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList()
            ?.filter { it.isUp && !it.isLoopback }
            ?.flatMap { it.inetAddresses.toList() }
            ?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    fun recordSidecarForUri(uri: String) {
        val m = manualControls.state.value
        val caps = _currentLensCapabilities.value
        clipSidecars.put(
            ClipSidecarMetadata(
                uri = uri,
                slate = _slateInfo.value,
                cameraId = caps?.cameraId,
                isFront = engine.state.front,
                iso = m.iso.value ?: manualControls.lastMeteredIso.value,
                shutterNs = m.shutterNs.value ?: manualControls.lastMeteredShutterNs.value,
                wbMode = m.whiteBalanceMode.value ?: WhiteBalanceMode.AUTO,
                kelvin = if (m.whiteBalanceMode.value == WhiteBalanceMode.MANUAL_KELVIN) manualControls.manualKelvin.value else null,
                tint = if (m.whiteBalanceMode.value == WhiteBalanceMode.MANUAL_KELVIN) manualControls.tint.value else null,
                fps = _activeVideoConfig.value.fps?.toFloat(),
                colorProfile = _activeColorProfile.value,
                lutTitle = activeLut?.title,
                codecLabel = _lastVideoMetadata.value?.mimeType,
            )
        )
    }

    fun setPhotoHdrMode(mode: PhotoHdrMode) {
        val prev = _photoHdrMode.value
        _photoHdrMode.value = mode
        if (mode == PhotoHdrMode.BRACKET_3 || mode == PhotoHdrMode.ULTRA_HDR) {
            if (_multiFrameStackEnabled.value) _multiFrameStackEnabled.value = false
            if (mode == PhotoHdrMode.BRACKET_3 && _activePhotoConfig.value.burst.count > 1) {
                _activePhotoConfig.value = _activePhotoConfig.value.copy(burst = _activePhotoConfig.value.burst.copy(count = 1))
            }
        }
        diagnosticLog.log("HDR", "Photo HDR mode set to $mode")
        persistCurrentSettings()
        if (engine.state.mode == Mode.PHOTO && !engine.state.busy &&
            (prev.isHardware || mode.isHardware) && prev != mode
        ) {
            engine.retry()
        }
    }

    fun setMultiFrameStackEnabled(enabled: Boolean) {
        _multiFrameStackEnabled.value = enabled
        if (enabled) {
            if (_photoHdrMode.value == PhotoHdrMode.BRACKET_3 || _photoHdrMode.value == PhotoHdrMode.ULTRA_HDR) {
                _photoHdrMode.value = PhotoHdrMode.OFF
            }
            if (_activePhotoConfig.value.burst.count > 1) {
                _activePhotoConfig.value = _activePhotoConfig.value.copy(burst = _activePhotoConfig.value.burst.copy(count = 1))
            }
        }
        diagnosticLog.log("STACK", "Multi-frame burst stack set to $enabled")
        persistCurrentSettings()
    }

    fun setBlurConfig(config: DepthBlurConfig) {
        val next = config.sanitized()
        val prev = _blurConfig.value
        _blurConfig.value = next
        lutProcessor.setBlur(next)
        if (!next.isRealTimeGpuActive || !next.useMlSegmentation) {
            lutProcessor.setSegmentationMask(null)
        }
        // Automatically engage Face/Eye tracking when entering Portrait mode on capable lenses.
        if (prev.mode != BlurMode.PORTRAIT && next.mode == BlurMode.PORTRAIT && !_faceTrackingConfig.value.enabled) {
            val caps = _currentLensCapabilities.value
            val hasFace = (caps?.maxFaceCount ?: 0) > 0 && caps?.faceDetectModes?.any { it != FaceDetectMode.OFF } == true
            if (hasFace) {
                setFaceTrackingConfig(FaceTrackingConfig(enabled = true, eyeAfEnabled = true, linkBlurToFace = true))
            }
        }
        persistCurrentSettings()

        val needRebindForEffect = prev.isRealTimeGpuActive != next.isRealTimeGpuActive ||
            (next.mode == BlurMode.CINEMATIC && prev.bakeIntoVideo != next.bakeIntoVideo) ||
            (prev.mode != next.mode && (prev.mode == BlurMode.CINEMATIC || next.mode == BlurMode.CINEMATIC))
        val needRebindForBokehExt = engine.state.mode == Mode.PHOTO &&
            _currentLensCapabilities.value?.supportsExtensionBokeh == true &&
            (prev.preferDeviceBokeh != next.preferDeviceBokeh ||
                (prev.mode == BlurMode.PORTRAIT) != (next.mode == BlurMode.PORTRAIT))
        if ((needRebindForEffect || needRebindForBokehExt) && !engine.state.busy) {
            diagnosticLog.log("BLUR", "Rebinding for blur mode=${next.mode} (${next.fStopLabel()}, bake=${next.bakeIntoVideo}, extBokeh=${next.preferDeviceBokeh})")
            engine.retry()
        }
    }

    fun setBlurFocalPoint(nx: Float, ny: Float) {
        val cur = _blurConfig.value
        val next = cur.copy(focalX = nx, focalY = ny).sanitized()
        _blurConfig.value = next
        lutProcessor.setBlur(next)
    }

    fun setFaceTrackingConfig(config: FaceTrackingConfig) {
        _faceTrackingConfig.value = config
        if (!config.enabled) {
            _detectedFaces.value = emptyList()
            lastEyeAfTarget = null
            manualControls.setFaceDetectMode(FaceDetectMode.OFF)
        } else {
            val caps = _currentLensCapabilities.value
            val mode = when {
                caps?.faceDetectModes?.contains(FaceDetectMode.FULL) == true -> FaceDetectMode.FULL
                caps?.faceDetectModes?.contains(FaceDetectMode.SIMPLE) == true -> FaceDetectMode.SIMPLE
                else -> FaceDetectMode.OFF
            }
            manualControls.setFaceDetectMode(mode)
            diagnosticLog.log("FACE", "Face tracking enabled (mode=$mode, eyeAF=${config.eyeAfEnabled}, linkBlur=${config.linkBlurToFace})")
        }
        persistCurrentSettings()
    }

    fun setEnhancePreset(preset: EnhancePreset) {
        val wasLive = _enhanceConfig.value.contrast > 0.01f || _enhanceConfig.value.vibrance > 0.01f
        val next = ImageEnhanceConfig.fromPreset(preset)
        _enhancePreset.value = preset
        _enhanceConfig.value = next
        lutProcessor.setGrading(next.contrast, next.vibrance)
        persistCurrentSettings()
        val nowLive = next.contrast > 0.01f || next.vibrance > 0.01f
        if (wasLive != nowLive && activeLut == null && !_blurConfig.value.isRealTimeGpuActive && !engine.state.busy) {
            engine.retry()
        }
        diagnosticLog.log("ENH", "Enhance preset set to ${preset.label}")
    }

    fun setEnhanceConfig(config: ImageEnhanceConfig) {
        val wasLive = _enhanceConfig.value.contrast > 0.01f || _enhanceConfig.value.vibrance > 0.01f
        val next = config.sanitized()
        _enhanceConfig.value = next
        lutProcessor.setGrading(next.contrast, next.vibrance)
        persistCurrentSettings()
        val nowLive = next.contrast > 0.01f || next.vibrance > 0.01f
        if (wasLive != nowLive && activeLut == null && !_blurConfig.value.isRealTimeGpuActive && !engine.state.busy) {
            engine.retry()
        }
    }

    fun resetAllSettings() {
        settingsStore.clear()
        val defaults = PersistedCameraSettings()
        _activeVideoConfig.value = VideoConfig(
            quality = VideoQuality.FHD,
            fps = defaults.targetFps,
            bitratePreset = defaults.bitratePreset,
            stabilization = defaults.stabilization,
            dynamicRange = defaults.dynamicRange,
            audioEnabled = defaults.audioEnabled,
            mirrorFrontCamera = defaults.mirrorFrontVideo,
        )
        _activePhotoConfig.value = PhotoConfig(
            aspectRatio = defaults.photoAspectRatio,
            format = defaults.photoFormat,
            timer = defaults.photoTimer,
            burst = BurstConfig(count = defaults.burstCount),
            mirrorFrontCamera = defaults.mirrorFrontPhoto,
        )
        _photoHdrMode.value = defaults.photoHdrMode
        _multiFrameStackEnabled.value = defaults.multiFrameStackEnabled
        _activeColorProfile.value = defaults.activeColorProfile
        activeLut = null
        _activeLutFile.value = null
        _activeLutName.value = null
        _activeLutBake.value = false
        lutProcessor.setLut(null)
        val defBlur = DepthBlurConfig()
        _blurConfig.value = defBlur
        lutProcessor.setBlur(defBlur)
        lutProcessor.setSegmentationMask(null)
        _faceTrackingConfig.value = FaceTrackingConfig()
        _detectedFaces.value = emptyList()
        manualControls.setFaceDetectMode(FaceDetectMode.OFF)
        _enhancePreset.value = EnhancePreset.OFF
        _enhanceConfig.value = ImageEnhanceConfig()
        lutProcessor.setGrading(0f, 0f)
        _guide.value = defaults.guide
        _levelEnabled.value = defaults.levelEnabled
        _levelMetersEnabled.value = defaults.levelMetersEnabled
        _useSlateNaming.value = defaults.useSlateNaming
        _slateInfo.value = SlateInfo()
        _orientationLock.value = defaults.orientationLock
        _volumeButtonAction.value = defaults.volumeButtonAction
        _simpleHud.value = defaults.simpleHud
        _hapticsEnabled.value = defaults.hapticsEnabled
        val defMon = MonitoringConfig()
        activeMonitoringConfig = defMon
        _monitoringConfig.value = defMon
        _paradeEnabled.value = false
        _vectorscopeEnabled.value = false
        monitoring.updateConfig(defMon)
        monitoring.paradeEnabled = false
        monitoring.vectorscopeEnabled = false
        monitoring.clearIfIdle()
        manualControls.setFlatToneCurve(false)
        diagnosticLog.log("SYS", "All settings reset to defaults")
        if (!engine.state.busy) engine.retry()
    }

    fun buildFullDiagnosticBundle(): String = buildString {
        val snap = monitoring.snapshot.value
        val bat = batteryMonitor.read()
        val thermal = thermalMonitor.readCurrent()
        val caps = _currentLensCapabilities.value
        appendLine("ProCam Diagnostics Bundle")
        appendLine("Version: v${updater.currentVersionName()} (build ${updater.currentVersionCode()})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        appendLine("Mode: ${engine.state.mode} | Front: ${engine.state.front} | Recording: ${engine.state.recording} | Flash: ${engine.state.flashOn}")
        appendLine("Photo HDR: ${_photoHdrMode.value} (ultra=${caps?.supportsUltraHdr}, ext=${caps?.supportsExtensionHdr}, activeExt=${_activeExtensionHdr.value}) | Format: ${_activePhotoConfig.value.format} (raw=${caps?.raw?.supported}, raw+jpg=${caps?.raw?.supportsRawPlusJpeg}) | Stack3: ${_multiFrameStackEnabled.value} | Color: ${_activeColorProfile.value}")
        appendLine("Blur: ${_blurConfig.value.mode} (${_blurConfig.value.fStopLabel()}, mlSeg=${_blurConfig.value.useMlSegmentation}, extBokeh=${caps?.supportsExtensionBokeh}, activeExtBokeh=${_activeExtensionBokeh.value})")
        appendLine("Face: enabled=${_faceTrackingConfig.value.enabled} eyeAF=${_faceTrackingConfig.value.eyeAfEnabled} mode=${manualControls.faceDetectMode.value} | NR=${manualControls.noiseReductionMode.value} Edge=${manualControls.edgeMode.value} | Enhance=${_enhancePreset.value}")
        appendLine("Thermal: $thermal | Battery: ${bat.percent ?: "?"}% (charging=${bat.charging})")
        appendLine("Monitoring: fallback=${_monitoringUsingFallback.value} | fps=${snap?.measuredFps?.let { "%.1f".format(it) } ?: "0"} | procMs=${snap?.avgProcessMs?.let { "%.1f".format(it) } ?: "0"} | dropped=${snap?.droppedFrames ?: 0}")
        appendLine("Audio inputs: ${audioEngine.routing.value.availableDevices.joinToString { "${it.name}(${it.type})" }.ifEmpty { "none" }}")
        appendLine("Headphones: ${audioEngine.headphones.value.connected} (${audioEngine.headphones.value.outputType})")
        appendLine("External displays: ${externalDisplayMonitor.displays.value.size}")
        appendLine()
        appendLine("=== Hardware Capabilities ===")
        appendLine(diagnosticsReport())
        appendLine()
        appendLine("=== Recent Events ===")
        appendLine(diagnosticLog.dump())
    }

    fun copyDiagnosticsToClipboard(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ProCam Diagnostics", buildFullDiagnosticBundle()))
        true
    }.getOrDefault(false)

    fun shareDiagnostics(ctx: Context): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ProCam Diagnostics v${updater.currentVersionName()} - ${Build.MODEL}")
            putExtra(Intent.EXTRA_TEXT, buildFullDiagnosticBundle())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(intent, "Share ProCam diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /**
     * Copies the full diagnostic bundle to clipboard (in case GitHub truncates long URLs)
     * and opens a pre-filled GitHub Issue draft in the browser. Zero tokens required.
     */
    fun openGitHubDiagnosticIssue(ctx: Context): Boolean = runCatching {
        val full = buildFullDiagnosticBundle()
        copyDiagnosticsToClipboard(ctx)
        val repo = UpdateRepoParser.parse(updater.repoSlug.value) ?: UpdateRepo("SIMEONREEJENT", "procam")
        val title = "Diagnostics: ${Build.MODEL} (v${updater.currentVersionName()})"
        // Keep query body safely under GitHub/browser URL limits; full copy is already on clipboard.
        val bodyText = "```\n${full.take(4500)}\n```" +
            if (full.length > 4500) "\n\n_(Truncated to fit URL — full report is on your clipboard; paste to replace.)_" else ""
        val uri = android.net.Uri.Builder()
            .scheme("https")
            .authority("github.com")
            .appendPath(repo.owner)
            .appendPath(repo.name)
            .appendPath("issues")
            .appendPath("new")
            .appendQueryParameter("title", title)
            .appendQueryParameter("body", bodyText)
            .build()
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    fun diagnosticsReport(): String = buildString {
        append(_deviceCapabilities.value?.let(DiagnosticsFormatter::format) ?: "Capabilities not loaded yet.")
        if (_codecSupport.value.isNotEmpty()) {
            appendLine()
            appendLine()
            appendLine("=== Video Codecs ===")
            _codecSupport.value.forEach { c ->
                appendLine("${c.codec.label}: supported=${c.supported}, 10bit=${c.supports10Bit}${c.note?.let { " ($it)" } ?: ""}")
            }
        }
        _highSpeedCapability.value?.let { hs ->
            appendLine("High-speed slow motion: supported=${hs.supported}, sizes=${hs.sizes.joinToString().ifEmpty { "none" }}${hs.note?.let { " ($it)" } ?: ""}")
        }
        _openGateCapability.value?.let { og ->
            appendLine("Open-gate full-sensor: supported=${og.supported}, sizes=${og.openGateVideoSizes.joinToString().ifEmpty { "none" }}${og.note?.let { " ($it)" } ?: ""}")
        }
    }

    private fun persistCurrentSettings() {
        val s = engine.state
        val v = _activeVideoConfig.value
        val p = _activePhotoConfig.value
        val b = _blurConfig.value
        val f = _faceTrackingConfig.value
        val e = _enhanceConfig.value
        val m = _monitoringConfig.value
        val sl = _slateInfo.value
        settingsStore.save(
            PersistedCameraSettings(
                mode = s.mode,
                front = s.front,
                quality = s.quality,
                targetFps = v.fps,
                bitratePreset = v.bitratePreset,
                stabilization = v.stabilization,
                dynamicRange = v.dynamicRange,
                mirrorFrontVideo = v.mirrorFrontCamera,
                mirrorFrontPhoto = p.mirrorFrontCamera,
                audioEnabled = v.audioEnabled,
                gridEnabled = _guide.value != CompositionGuide.NONE,
                guide = _guide.value,
                photoHdrMode = _photoHdrMode.value,
                photoFormat = p.format,
                photoAspectRatio = p.aspectRatio,
                photoTimer = p.timer,
                burstCount = p.burst.count,
                multiFrameStackEnabled = _multiFrameStackEnabled.value,
                activeColorProfile = _activeColorProfile.value,
                activeLutFile = _activeLutFile.value,
                activeLutBake = _activeLutBake.value,
                blurMode = b.mode,
                blurStrength = b.strength,
                blurFocusRadius = b.focusRadius,
                blurHighlightBoost = b.highlightBoost,
                blurUseMl = b.useMlSegmentation,
                blurPreferDeviceBokeh = b.preferDeviceBokeh,
                blurBakeIntoVideo = b.bakeIntoVideo,
                faceTrackingEnabled = f.enabled,
                faceEyeAfEnabled = f.eyeAfEnabled,
                faceLinkBlur = f.linkBlurToFace,
                enhancePreset = _enhancePreset.value,
                enhanceDenoise = e.denoise,
                enhanceSharpen = e.sharpen,
                enhanceClarity = e.clarity,
                enhanceContrast = e.contrast,
                enhanceVibrance = e.vibrance,
                enhanceMicroTone = e.microToneBalance,
                enhanceFaceAware = e.faceAware,
                levelEnabled = _levelEnabled.value,
                levelMetersEnabled = _levelMetersEnabled.value,
                useSlateNaming = _useSlateNaming.value,
                slateProject = sl.project,
                slateReel = sl.reel,
                slateScene = sl.scene,
                slateTake = sl.take,
                orientationLock = _orientationLock.value,
                volumeButtonAction = _volumeButtonAction.value,
                zebraEnabled = m.zebraEnabled,
                zebraThreshold = m.zebraThreshold,
                focusPeakingEnabled = m.focusPeakingEnabled,
                histogramEnabled = m.histogramEnabled,
                waveformEnabled = m.waveformEnabled,
                falseColorEnabled = m.falseColorEnabled,
                paradeEnabled = _paradeEnabled.value,
                vectorscopeEnabled = _vectorscopeEnabled.value,
                simpleHud = _simpleHud.value,
                hapticsEnabled = _hapticsEnabled.value,
            )
        )
    }
}
