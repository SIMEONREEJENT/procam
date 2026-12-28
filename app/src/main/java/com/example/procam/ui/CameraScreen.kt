package com.example.procam.ui

import android.Manifest.permission.RECORD_AUDIO
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.util.Size
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.procam.CameraViewModel
import com.example.procam.LocalVolumeKeyRegistrar
import com.example.procam.camera.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun CameraScreen(vm: CameraViewModel = viewModel(factory = CameraViewModel.Factory)) {
    val camera = vm.camera
    val pro = camera as? CameraXController
    val s by camera.state.collectAsState()
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val volumeRegistrar = LocalVolumeKeyRegistrar.current

    var activeDrawer by remember { mutableStateOf(ActiveDrawer.NONE) }
    var showSettingsPage by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusLocked by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var activeLensLabel by remember { mutableStateOf("Wide") }
    var hudTargetRotation by remember { mutableFloatStateOf(0f) }

    // Intervalometer state (reuses the fixed completion-aware PhotoSequenceRunner)
    var intervalRunning by remember { mutableStateOf(false) }
    var intervalSeconds by remember { mutableIntStateOf(5) }
    var intervalCount by remember { mutableIntStateOf(10) }

    // In-app Quick Gallery preview state
    var galleryItems by remember { mutableStateOf<List<MediaItemMetadata>?>(null) }
    var galleryStartIndex by remember { mutableIntStateOf(0) }

    // Observe persisted controller state directly so every setting survives relaunch cleanly.
    val guide by (pro?.guide?.collectAsState() ?: remember { mutableStateOf(CompositionGuide.RULE_OF_THIRDS) })
    val levelEnabled by (pro?.levelEnabled?.collectAsState() ?: remember { mutableStateOf(false) })
    val levelMetersEnabled by (pro?.levelMetersEnabled?.collectAsState() ?: remember { mutableStateOf(true) })
    val useSlateNaming by (pro?.useSlateNaming?.collectAsState() ?: remember { mutableStateOf(false) })
    val simpleHud by (pro?.simpleHud?.collectAsState() ?: remember { mutableStateOf(false) })
    val hapticsEnabled by (pro?.hapticsEnabled?.collectAsState() ?: remember { mutableStateOf(true) })
    val monitorConfig by (pro?.monitoringConfig?.collectAsState() ?: remember { mutableStateOf(MonitoringConfig()) })
    val paradeEnabled by (pro?.paradeEnabled?.collectAsState() ?: remember { mutableStateOf(false) })
    val vectorscopeEnabled by (pro?.vectorscopeEnabled?.collectAsState() ?: remember { mutableStateOf(false) })

    val cleanScreen by (pro?.cleanScreen?.collectAsState() ?: remember { mutableStateOf(CleanScreenState()) })
    val vCfg by (pro?.activeVideoConfig?.collectAsState() ?: remember { mutableStateOf(VideoConfig()) })
    val pCfg by (pro?.activePhotoConfig?.collectAsState() ?: remember { mutableStateOf(PhotoConfig()) })
    val mState by (pro?.manualControls?.state?.collectAsState() ?: remember { mutableStateOf(ManualControlState()) })
    val kelvin by (pro?.manualControls?.manualKelvin?.collectAsState() ?: remember { mutableIntStateOf(5600) })
    val pauseState by (pro?.pauseState?.collectAsState() ?: remember { mutableStateOf(VideoPauseState.ACTIVE) })
    val recordingMuted by (pro?.recordingMuted?.collectAsState() ?: remember { mutableStateOf(false) })
    val usingFallback by (pro?.monitoringUsingFallback?.collectAsState() ?: remember { mutableStateOf(false) })
    val screenFlashActive by (pro?.screenFlashActive?.collectAsState() ?: remember { mutableStateOf(false) })
    val externalDisplays by (pro?.externalDisplayMonitor?.displays?.collectAsState() ?: remember { mutableStateOf(emptyList()) })

    val hudRotationDeg by animateFloatAsState(
        targetValue = hudTargetRotation,
        animationSpec = tween(durationMillis = 220),
        label = "hudRotation",
    )

    fun hapticTick() {
        if (hapticsEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    fun hapticConfirm() {
        if (hapticsEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    val audioRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        camera.startRecording(granted && vCfg.audioEnabled)
    }

    // FIXED: PhotoSequenceRunner now genuinely waits for capture completion before firing the next burst frame.
    val photoSequence = remember(camera, pro) {
        PhotoSequenceRunner(
            takeSingleShot = { onDone ->
                if (pro != null) {
                    pro.takePhoto { onDone() }
                } else {
                    camera.takePhoto()
                    onDone()
                }
            },
            onCountdownTick = { countdown = it },
        )
    }

    // Intervalometer loop (stops cleanly when disabled, leaving Photo mode, or reaching target shots).
    LaunchedEffect(intervalRunning, intervalSeconds, intervalCount, s.mode) {
        if (!intervalRunning) return@LaunchedEffect
        if (s.mode != Mode.PHOTO) {
            intervalRunning = false
            return@LaunchedEffect
        }
        var shot = 0
        while (intervalRunning && shot < intervalCount) {
            shot++
            var finished = false
            if (pro != null) {
                pro.takePhoto { finished = true }
            } else {
                camera.takePhoto()
                finished = true
            }
            while (!finished && intervalRunning) delay(50L)
            if (shot < intervalCount && intervalRunning) {
                delay(intervalSeconds * 1000L)
            }
        }
        intervalRunning = false
    }

    // External HDMI / USB-C Clean Feed Presentation when a monitor is connected.
    DisposableEffect(externalDisplays, pro, context) {
        val target = externalDisplays.firstOrNull { it.isPresentation } ?: externalDisplays.firstOrNull()
        val display = if (target != null && pro != null) pro.externalDisplayMonitor.getPresentationDisplay(target.displayId) else null
        val presentation = if (display != null) {
            runCatching { ExternalCleanFeedPresentation(context, display).also { it.show() } }.getOrNull()
        } else null
        onDispose {
            runCatching { presentation?.dismiss() }
        }
    }

    val anyMonitoring = monitorConfig.anyEnabled || paradeEnabled || vectorscopeEnabled

    // Pause ImageAnalysis and per-frame Camera2 telemetry whenever Settings or Gallery covers the viewfinder.
    val overlayBlocking = showSettingsPage || galleryItems != null
    LaunchedEffect(overlayBlocking, pro) {
        pro?.monitoring?.paused = overlayBlocking
        pro?.settingsOpen = overlayBlocking
    }

    // Fallback scope sampler when Camera2 HAL rejects Preview + Video + ImageAnalysis.
    LaunchedEffect(usingFallback, anyMonitoring, previewViewRef, pro, overlayBlocking) {
        if (pro != null && usingFallback && anyMonitoring && !overlayBlocking) {
            while (true) {
                val pv = previewViewRef
                if (pv != null) {
                    grabPreviewBitmap(pv, 120, 160) { bmp ->
                        if (bmp != null) {
                            pro.monitoring.executor.execute {
                                pro.monitoring.analyzeBitmap(bmp)
                                bmp.recycle()
                            }
                        }
                    }
                }
                delay(160L)
            }
        }
    }

    // Observe only the boolean gate at root so focal-point updates never recompose CameraScreen.
    val mlMaskNeeded by produceState(false, pro) {
        if (pro == null) {
            value = false
            return@produceState
        }
        pro.blurConfig.collect { cfg ->
            val needed = cfg.isRealTimeGpuActive && cfg.useMlSegmentation
            if (value != needed) value = needed
        }
    }
    val activeExtBokeh by (pro?.activeExtensionBokeh?.collectAsState() ?: remember { mutableStateOf(false) })

    // Thermal-aware live ML Kit Selfie Segmentation mask for Portrait & Cinema GPU bokeh.
    LaunchedEffect(pro, previewViewRef, mlMaskNeeded, overlayBlocking, activeExtBokeh) {
        if (pro != null && mlMaskNeeded && !overlayBlocking && !activeExtBokeh) {
            while (true) {
                val thermal = pro.thermalMonitor.readCurrent()
                val intervalMs = when (thermal) {
                    ThermalLevel.SEVERE,
                    ThermalLevel.CRITICAL,
                    ThermalLevel.EMERGENCY,
                    ThermalLevel.SHUTDOWN,
                    -> {
                        pro.lutProcessor.setSegmentationMask(null)
                        delay(1000L)
                        continue
                    }
                    ThermalLevel.MODERATE -> MlSubjectSegmenter.STREAM_INTERVAL_WARM_MS
                    else -> MlSubjectSegmenter.STREAM_INTERVAL_MS
                }
                val pv = previewViewRef
                if (pv != null) {
                    grabPreviewBitmap(pv, 192, 256) { bmp ->
                        if (bmp != null) {
                            pro.subjectSegmenter.segmentStreamAsync(
                                bmp,
                                recycleOnComplete = true,
                                intervalMs = intervalMs,
                            ) { mask ->
                                pro.lutProcessor.setSegmentationMask(mask)
                            }
                        }
                    }
                }
                delay(intervalMs)
            }
        } else {
            pro?.lutProcessor?.setSegmentationMask(null)
        }
    }

    LaunchedEffect(levelEnabled, pro) {
        if (levelEnabled) pro?.levelSensor?.start() else pro?.levelSensor?.stop()
    }

    // Opt-in auto-check for GitHub updates on launch (OFF by default).
    LaunchedEffect(pro) {
        if (pro != null && pro.updater.autoCheck.value && UpdateRepoParser.parse(pro.updater.repoSlug.value) != null) {
            pro.updater.checkForUpdates()
        }
    }

    DisposableEffect(volumeRegistrar, pro) {
        volumeRegistrar?.invoke { key -> pro?.handleVolumeKey(key) ?: false }
        onDispose { volumeRegistrar?.invoke(null) }
    }

    // Smooth in-place HUD icon rotation without tearing down PreviewView.
    val orientationListener = remember(context, camera) {
        object : OrientationEventListener(context) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                when (o) {
                    in 45..134 -> {
                        camera.setRotation(Surface.ROTATION_270)
                        hudTargetRotation = -90f
                    }
                    in 135..224 -> {
                        camera.setRotation(Surface.ROTATION_180)
                        hudTargetRotation = 180f
                    }
                    in 225..314 -> {
                        camera.setRotation(Surface.ROTATION_90)
                        hudTargetRotation = 90f
                    }
                    else -> {
                        camera.setRotation(Surface.ROTATION_0)
                        hudTargetRotation = 0f
                    }
                }
            }
        }
    }

    DisposableEffect(orientationListener, overlayBlocking) {
        if (overlayBlocking) orientationListener.disable() else orientationListener.enable()
        onDispose { orientationListener.disable() }
    }

    DisposableEffect(owner) {
        val lifecycle = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                intervalRunning = false
                photoSequence.cancel()
                camera.onBackground()
            }
        }
        owner.lifecycle.addObserver(lifecycle)
        onDispose {
            intervalRunning = false
            photoSequence.cancel()
            owner.lifecycle.removeObserver(lifecycle)
            camera.detach(owner)
        }
    }

    DisposableEffect(s.recording) {
        view.keepScreenOn = s.recording != Recording.IDLE
        onDispose { view.keepScreenOn = false }
    }

    // Auto-dismiss unlocked focus square after 2.6s (keep visible when AE/AF is locked).
    LaunchedEffect(focusPoint, focusLocked) {
        if (focusPoint != null && !focusLocked) {
            delay(2600)
            focusPoint = null
        }
    }

    fun toggleDrawer(target: ActiveDrawer) {
        hapticTick()
        activeDrawer = if (activeDrawer == target) ActiveDrawer.NONE else target
    }

    fun updateMonitoring(next: MonitoringConfig) {
        pro?.setMonitoringConfig(next)
    }

    fun triggerShutter() {
        hapticConfirm()
        when {
            s.mode == Mode.PHOTO -> {
                if (intervalRunning) {
                    intervalRunning = false
                } else if (photoSequence.isActive) {
                    photoSequence.cancel()
                } else if (pCfg.timer != PhotoTimer.OFF || pCfg.burst.count > 1) {
                    photoSequence.start(pCfg.timer, pCfg.burst)
                } else {
                    camera.takePhoto()
                }
            }
            s.recording != Recording.IDLE -> camera.stopRecording()
            !vCfg.audioEnabled -> camera.startRecording(false)
            context.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED -> camera.startRecording(true)
            else -> audioRequest.launch(RECORD_AUDIO)
        }
    }

    val lensDisplay = if (s.front) "Front" else activeLensLabel
    val fpsDisplay = if (s.mode == Mode.VIDEO) (vCfg.fps?.toString() ?: "Auto") else pCfg.aspectRatio.label
    val wbDisplay = when (val wb = mState.whiteBalanceMode.value) {
        WhiteBalanceMode.MANUAL_KELVIN -> "${kelvin}K"
        WhiteBalanceMode.AUTO, null -> "Auto"
        else -> wb.name.take(5)
    }

    val showFullPro = !simpleHud

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            // 1. CLEAN TOP METRIC BAR (Simple mode: Lens + HDR/FPS + Mode toggle; Pro mode: + Shutter | ISO | WB)
            AnimatedVisibility(
                visible = !cleanScreen.cleanFeedEnabled,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.Black)
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TopMetricCell(
                        label = "Lens",
                        value = lensDisplay,
                        highlighted = activeDrawer == ActiveDrawer.LENS,
                        modifier = Modifier.weight(1f),
                        onClick = { toggleDrawer(ActiveDrawer.LENS) },
                    )
                    TopMetricCell(
                        label = if (s.mode == Mode.VIDEO) "FPS" else "Ratio",
                        value = fpsDisplay,
                        highlighted = activeDrawer == ActiveDrawer.FPS,
                        modifier = Modifier.weight(1f),
                        onClick = { toggleDrawer(ActiveDrawer.FPS) },
                    )
                    if (showFullPro) {
                        ShutterMetricCell(
                            manualShutterNs = mState.shutterNs.value,
                            meteredFlow = pro?.manualControls?.lastMeteredShutterNs,
                            highlighted = mState.shutterNs.mode == ControlMode.MANUAL || activeDrawer == ActiveDrawer.SHUTTER,
                            modifier = Modifier.weight(1f),
                            onClick = { toggleDrawer(ActiveDrawer.SHUTTER) },
                        )
                        IsoMetricCell(
                            manualIso = mState.iso.value,
                            meteredFlow = pro?.manualControls?.lastMeteredIso,
                            highlighted = mState.iso.mode == ControlMode.MANUAL || activeDrawer == ActiveDrawer.ISO,
                            modifier = Modifier.weight(1f),
                            onClick = { toggleDrawer(ActiveDrawer.ISO) },
                        )
                        TopMetricCell(
                            label = "WB",
                            value = wbDisplay,
                            highlighted = mState.whiteBalanceMode.mode == ControlMode.MANUAL || activeDrawer == ActiveDrawer.WB,
                            modifier = Modifier.weight(1f),
                            onClick = { toggleDrawer(ActiveDrawer.WB) },
                        )
                    } else if (pro != null) {
                        val hdr by pro.photoHdrMode.collectAsState()
                        TopMetricCell(
                            label = "HDR",
                            value = if (hdr == PhotoHdrMode.OFF) "Off" else hdr.label.take(5),
                            highlighted = hdr != PhotoHdrMode.OFF || activeDrawer == ActiveDrawer.HDR,
                            modifier = Modifier.weight(1f),
                            onClick = { toggleDrawer(ActiveDrawer.HDR) },
                        )
                    }
                    // Compact Simple / Pro HUD toggle chip
                    Box(
                        Modifier
                            .padding(start = 2.dp, end = 2.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (showFullPro) Color(0xFF14212D) else Color(0xFF181A1E))
                            .border(0.6.dp, if (showFullPro) Tokens.Accent.copy(alpha = 0.6f) else Tokens.BorderSubtle, RoundedCornerShape(6.dp))
                            .clickable {
                                hapticTick()
                                pro?.setSimpleHud(!simpleHud)
                            }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (showFullPro) "PRO" else "AUTO",
                            color = if (showFullPro) Tokens.Accent else Tokens.Muted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }
            }

            // 2. FULL-BLEED VIEWFINDER (NEVER resizes when sub-menus open!)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Tokens.ViewfinderBg),
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            previewViewRef = this
                            camera.attach(owner, this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // Analysis masks (Zebra, Focus Peaking, False Color)
                if (pro != null) {
                    MonitoringMaskOverlay(
                        snapshotFlow = pro.monitoring.snapshot,
                        config = monitorConfig,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Composition guides
                GuidesOverlay(guide, Modifier.fillMaxSize())

                // Horizon level & face/eye tracking overlay
                if (pro != null) {
                    LevelIndicatorOverlay(
                        readingFlow = pro.levelSensor.reading,
                        enabled = levelEnabled,
                        modifier = Modifier.fillMaxSize(),
                    )
                    val ftCfg by pro.faceTrackingConfig.collectAsState()
                    FaceTrackingOverlay(
                        facesFlow = pro.detectedFaces,
                        sensorAspectFlow = pro.faceSensorAspect,
                        enabled = ftCfg.enabled && !cleanScreen.cleanFeedEnabled,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Tap-to-focus, long-press AE/AF lock, double-tap clean feed, and pinch-to-zoom layer
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(cleanScreen.cleanFeedEnabled) {
                            detectTapGestures(
                                onTap = {
                                    if (cleanScreen.cleanFeedEnabled) {
                                        pro?.toggleCleanScreen()
                                    } else {
                                        if (focusLocked) {
                                            focusLocked = false
                                            pro?.unlockAeAf()
                                        }
                                        focusPoint = it
                                        camera.focus(it.x, it.y)
                                        val vw = size.width.toFloat().coerceAtLeast(1f)
                                        val vh = size.height.toFloat().coerceAtLeast(1f)
                                        pro?.setBlurFocalPoint(it.x / vw, it.y / vh)
                                    }
                                },
                                onLongPress = {
                                    if (!cleanScreen.cleanFeedEnabled && pro != null) {
                                        hapticConfirm()
                                        focusPoint = it
                                        focusLocked = true
                                        pro.lockAeAf(it.x, it.y)
                                    }
                                },
                                onDoubleTap = { pro?.toggleCleanScreen() },
                            )
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, _, zoom, _ ->
                                if (s.status == Status.READY && zoom != 1f) camera.zoomBy(zoom)
                            }
                        }
                ) {
                    // Focus reticle + vertical EV slider right next to the square!
                    focusPoint?.let { pt ->
                        val reticleColor = if (focusLocked) Tokens.Warn else Tokens.Accent
                        val boxSize = 66.dp
                        Canvas(Modifier.fillMaxSize()) {
                            val box = boxSize.toPx()
                            drawRect(
                                color = reticleColor,
                                topLeft = Offset(pt.x - box / 2f, pt.y - box / 2f),
                                size = ComposeSize(box, box),
                                style = Stroke(if (focusLocked) 2.4.dp.toPx() else 1.8.dp.toPx()),
                            )
                        }
                        if (focusLocked) {
                            Text(
                                "AE/AF LOCK",
                                color = Tokens.Warn,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .offset {
                                        androidx.compose.ui.unit.IntOffset(
                                            (pt.x - 42.dp.toPx()).toInt().coerceAtLeast(8),
                                            (pt.y - 52.dp.toPx()).toInt().coerceAtLeast(8),
                                        )
                                    }
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = 0.7f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                        if (s.exposureRange.first < s.exposureRange.last && !mState.isManualExposureActive) {
                            val density = androidx.compose.ui.platform.LocalDensity.current
                            val evOffsetX = with(density) {
                                val rightSide = pt.x + 44.dp.toPx()
                                val maxX = 240.dp.toPx()
                                (if (rightSide < maxX) rightSide else pt.x - 76.dp.toPx()).toInt().coerceAtLeast(4)
                            }
                            val evOffsetY = with(density) { (pt.y - 52.dp.toPx()).toInt().coerceAtLeast(36) }
                            Column(
                                Modifier
                                    .offset { androidx.compose.ui.unit.IntOffset(evOffsetX, evOffsetY) }
                                    .width(34.dp)
                                    .height(104.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "+",
                                    color = reticleColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        camera.setExposure((s.exposure + 1).coerceIn(s.exposureRange))
                                    },
                                )
                                Text(
                                    "${if (s.exposure > 0) "+" else ""}${s.exposure}",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "−",
                                    color = reticleColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        camera.setExposure((s.exposure - 1).coerceIn(s.exposureRange))
                                    },
                                )
                            }
                        }
                    }
                }

                // Compact live scope dock (Pro mode only)
                if (pro != null && showFullPro && !cleanScreen.cleanFeedEnabled) {
                    ScopeDockOverlay(
                        snapshotFlow = pro.monitoring.snapshot,
                        showHistogram = monitorConfig.histogramEnabled,
                        showWaveform = monitorConfig.waveformEnabled,
                        showParade = paradeEnabled,
                        showVectorscope = vectorscopeEnabled,
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 46.dp),
                    )
                }

                // Subtle top-center REC timer pill (only while recording)
                if (s.recording != Recording.IDLE && !cleanScreen.cleanFeedEnabled) {
                    val tc = pro?.timecodeGenerator?.formatState(s) ?: formatDuration(s.seconds)
                    Row(
                        Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Tokens.Record.copy(alpha = 0.88f))
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(6.dp).background(Color.White, CircleShape))
                        Text(tc, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Clean top viewfinder strip: ACTIVE-ONLY status badges on left + Flash & Gear icons on right.
                // ZERO duplicates with the bottom dock!
                if (!cleanScreen.cleanFeedEnabled) {
                    Row(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (pro != null) {
                                if (s.mode == Mode.PHOTO) {
                                    val activeHdr by pro.photoHdrMode.collectAsState()
                                    val stackOn by pro.multiFrameStackEnabled.collectAsState()
                                    if (pCfg.format != PhotoFormat.JPEG) {
                                        StatusBadge(if (pCfg.format == PhotoFormat.RAW_PLUS_JPEG) "RAW+J" else "RAW") {
                                            toggleDrawer(ActiveDrawer.HDR)
                                        }
                                    }
                                    if (activeHdr != PhotoHdrMode.OFF) {
                                        StatusBadge(if (activeHdr == PhotoHdrMode.ULTRA_HDR) "UHDR" else activeHdr.label) {
                                            toggleDrawer(ActiveDrawer.HDR)
                                        }
                                    }
                                    if (stackOn) {
                                        StatusBadge("STK3") { toggleDrawer(ActiveDrawer.HDR) }
                                    }
                                    if (intervalRunning) {
                                        StatusBadge("INT ${intervalSeconds}s", accent = Tokens.Record) {
                                            intervalRunning = false
                                        }
                                    }
                                }
                                val blur by pro.blurConfig.collectAsState()
                                if (blur.isActive) {
                                    StatusBadge(blur.fStopLabel()) { toggleDrawer(ActiveDrawer.BLUR) }
                                }
                                val ftCfg by pro.faceTrackingConfig.collectAsState()
                                if (ftCfg.enabled) {
                                    StatusBadge(if (ftCfg.eyeAfEnabled) "EYE" else "FACE") { toggleDrawer(ActiveDrawer.FACE) }
                                }
                                val lutName by pro.activeLutName.collectAsState()
                                if (lutName != null) {
                                    StatusBadge("LUT") { toggleDrawer(ActiveDrawer.LUT) }
                                }
                                if (screenFlashActive && s.front && s.flashOn) {
                                    StatusBadge("SCR FL", accent = Tokens.Warn) { camera.toggleFlash() }
                                }
                                if (externalDisplays.isNotEmpty()) {
                                    StatusBadge("HDMI") {}
                                }
                            }
                        }

                        Spacer(Modifier.width(8.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (s.hasFlash || (s.front && s.mode == Mode.PHOTO)) {
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(if (s.flashOn) Color(0xCC122230) else Tokens.PillBg)
                                        .border(0.6.dp, if (s.flashOn) Tokens.Accent.copy(alpha = 0.7f) else Tokens.BorderSubtle, CircleShape)
                                        .clickable(enabled = !s.capturing) {
                                            hapticTick()
                                            camera.toggleFlash()
                                        }
                                        .graphicsLayer { rotationZ = hudRotationDeg },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ProFlashIcon(
                                        color = if (s.flashOn) Tokens.Accent else Color.White.copy(alpha = 0.88f),
                                        active = s.flashOn,
                                    )
                                }
                            }
                            if (pro != null) {
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Tokens.PillBg)
                                        .border(0.6.dp, Tokens.BorderSubtle, CircleShape)
                                        .clickable {
                                            hapticTick()
                                            showSettingsPage = true
                                        }
                                        .graphicsLayer { rotationZ = hudRotationDeg },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ProGearIcon(color = Color.White.copy(alpha = 0.9f), size = 18.dp)
                                }
                            }
                        }
                    }
                }

                // Countdown digit overlay
                if (countdown > 0) {
                    Text(
                        "$countdown",
                        color = Color.White,
                        fontSize = 84.sp,
                        fontWeight = FontWeight.Light,
                    )
                }

                // Dual white horizontal audio bars — VIDEO MODE ONLY (auto-hidden in Photo mode!)
                if (pro != null && s.mode == Mode.VIDEO && levelMetersEnabled && showFullPro && !cleanScreen.cleanFeedEnabled) {
                    DualAudioBars(
                        levelFlow = pro.audioEngine.level,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .clickable { toggleDrawer(ActiveDrawer.AUDIO) },
                    )
                }

                // Error retry overlay
                if (s.status == Status.ERROR) {
                    TextButton(
                        onClick = { camera.retry() },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Tokens.PanelBg),
                    ) {
                        Text("Retry Camera", color = Tokens.Accent)
                    }
                }

                // Floating overlay dismiss scrim
                if (!cleanScreen.cleanFeedEnabled && activeDrawer != ActiveDrawer.NONE && pro != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.25f))
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null,
                            ) { activeDrawer = ActiveDrawer.NONE },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = !cleanScreen.cleanFeedEnabled && activeDrawer in setOf(ActiveDrawer.LENS, ActiveDrawer.FPS, ActiveDrawer.SHUTTER, ActiveDrawer.ISO, ActiveDrawer.WB) && pro != null,
                    enter = fadeIn(tween(110)),
                    exit = fadeOut(tween(90)),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    if (pro != null) {
                        when (activeDrawer) {
                            ActiveDrawer.LENS -> BmLensPanel(
                                uiState = s,
                                controller = pro,
                                activeLensLabel = activeLensLabel,
                                onSelectLensLabel = { activeLensLabel = it },
                                onSwitchCamera = camera::switchCamera,
                                onOpenSettings = { showSettingsPage = true },
                                onClose = { activeDrawer = ActiveDrawer.NONE },
                            )
                            ActiveDrawer.FPS -> if (s.mode == Mode.VIDEO) {
                                BmFpsPanel(s, pro, camera::setQuality) { activeDrawer = ActiveDrawer.NONE }
                            } else {
                                BmPhotoPanel(
                                    uiState = s,
                                    controller = pro,
                                    intervalRunning = intervalRunning,
                                    intervalSeconds = intervalSeconds,
                                    intervalCount = intervalCount,
                                    onIntervalSeconds = { intervalSeconds = it },
                                    onIntervalCount = { intervalCount = it },
                                    onToggleIntervalometer = {
                                        intervalRunning = !intervalRunning
                                        if (intervalRunning) activeDrawer = ActiveDrawer.NONE
                                    },
                                    onClose = { activeDrawer = ActiveDrawer.NONE },
                                )
                            }
                            ActiveDrawer.SHUTTER -> BmShutterPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.ISO -> BmIsoPanel(s, pro, camera::setExposure) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.WB -> BmWbPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                            else -> Unit
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = !cleanScreen.cleanFeedEnabled && activeDrawer in setOf(ActiveDrawer.LUT, ActiveDrawer.BLUR, ActiveDrawer.FACE, ActiveDrawer.HDR, ActiveDrawer.TOOLS, ActiveDrawer.SCOPES, ActiveDrawer.AUDIO, ActiveDrawer.MEDIA) && pro != null,
                    enter = fadeIn(tween(110)),
                    exit = fadeOut(tween(90)),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    if (pro != null) {
                        when (activeDrawer) {
                            ActiveDrawer.LUT -> BmLutPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.BLUR -> BmBlurPanel(s, pro) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.FACE -> BmFacePanel(pro) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.HDR -> BmHdrPanel(s, pro) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.TOOLS -> BmToolsPanel(
                                monitorConfig = monitorConfig,
                                onUpdateMonitoring = ::updateMonitoring,
                                guide = guide,
                                onGuide = { pro.setGuide(it) },
                                levelEnabled = levelEnabled,
                                onLevel = { pro.setLevelEnabled(it) },
                                onClose = { activeDrawer = ActiveDrawer.NONE },
                            )
                            ActiveDrawer.SCOPES -> BmScopesPanel(
                                monitorConfig = monitorConfig,
                                onUpdateMonitoring = ::updateMonitoring,
                                paradeEnabled = paradeEnabled,
                                vectorscopeEnabled = vectorscopeEnabled,
                                onScopes = { p, v -> pro.setColorScopes(p, v) },
                                guide = guide,
                                onGuide = { pro.setGuide(it) },
                                levelEnabled = levelEnabled,
                                onLevel = { pro.setLevelEnabled(it) },
                                onClose = { activeDrawer = ActiveDrawer.NONE },
                            )
                            ActiveDrawer.AUDIO -> BmAudioPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                            ActiveDrawer.MEDIA -> MediaBrowserSheet(
                                controller = pro,
                                onOpenPreview = { list, idx ->
                                    activeDrawer = ActiveDrawer.NONE
                                    galleryItems = list
                                    galleryStartIndex = idx
                                },
                                onClose = { activeDrawer = ActiveDrawer.NONE },
                            )
                            else -> Unit
                        }
                    }
                }
            }

            // 3. MODE-AWARE 5-ITEM BOTTOM DOCK (zero horizontal overflow, crisp vector icons!)
            AnimatedVisibility(
                visible = !cleanScreen.cleanFeedEnabled && pro != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                if (pro != null) {
                    val ftOn by pro.faceTrackingConfig.collectAsState()
                    val hdrOn by pro.photoHdrMode.collectAsState()
                    val stackOn by pro.multiFrameStackEnabled.collectAsState()
                    val enhanceOn by pro.enhancePreset.collectAsState()
                    val lutFile by pro.activeLutFile.collectAsState()
                    val blurState by pro.blurConfig.collectAsState()

                    val colorActive = activeDrawer == ActiveDrawer.LUT || enhanceOn != EnhancePreset.OFF || lutFile != null
                    val toolsActive = activeDrawer == ActiveDrawer.TOOLS || monitorConfig.zebraEnabled ||
                        monitorConfig.focusPeakingEnabled || monitorConfig.histogramEnabled || levelEnabled
                    val scopesActive = activeDrawer == ActiveDrawer.SCOPES || monitorConfig.anyEnabled ||
                        paradeEnabled || vectorscopeEnabled || levelEnabled

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0A0B0D))
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.mode == Mode.PHOTO) {
                            DockIconItem("HDR", activeDrawer == ActiveDrawer.HDR || hdrOn != PhotoHdrMode.OFF || stackOn || pCfg.format != PhotoFormat.JPEG, hudRotationDeg, Modifier.weight(1f), {
                                ProHdrIcon(it)
                            }) { toggleDrawer(ActiveDrawer.HDR) }
                            DockIconItem("Blur", activeDrawer == ActiveDrawer.BLUR || blurState.isActive, hudRotationDeg, Modifier.weight(1f), {
                                ProApertureIcon(it)
                            }) { toggleDrawer(ActiveDrawer.BLUR) }
                            DockIconItem("Color", colorActive, hudRotationDeg, Modifier.weight(1f), {
                                ProPaletteIcon(it)
                            }) { toggleDrawer(ActiveDrawer.LUT) }
                            DockIconItem("Face", activeDrawer == ActiveDrawer.FACE || ftOn.enabled, hudRotationDeg, Modifier.weight(1f), {
                                ProFaceIcon(it)
                            }) { toggleDrawer(ActiveDrawer.FACE) }
                            DockIconItem("Tools", toolsActive, hudRotationDeg, Modifier.weight(1f), {
                                ProToolsIcon(it)
                            }) { toggleDrawer(ActiveDrawer.TOOLS) }
                        } else {
                            DockIconItem("Blur", activeDrawer == ActiveDrawer.BLUR || blurState.isActive, hudRotationDeg, Modifier.weight(1f), {
                                ProApertureIcon(it)
                            }) { toggleDrawer(ActiveDrawer.BLUR) }
                            DockIconItem("Color", colorActive, hudRotationDeg, Modifier.weight(1f), {
                                ProPaletteIcon(it)
                            }) { toggleDrawer(ActiveDrawer.LUT) }
                            DockIconItem("Face", activeDrawer == ActiveDrawer.FACE || ftOn.enabled, hudRotationDeg, Modifier.weight(1f), {
                                ProFaceIcon(it)
                            }) { toggleDrawer(ActiveDrawer.FACE) }
                            DockIconItem("Audio", activeDrawer == ActiveDrawer.AUDIO || !vCfg.audioEnabled, hudRotationDeg, Modifier.weight(1f), {
                                ProAudioIcon(it, muted = !vCfg.audioEnabled || recordingMuted)
                            }) { toggleDrawer(ActiveDrawer.AUDIO) }
                            DockIconItem("Scopes", scopesActive, hudRotationDeg, Modifier.weight(1f), {
                                ProScopesIcon(it)
                            }) { toggleDrawer(ActiveDrawer.SCOPES) }
                        }
                    }
                }
            }

            // Subtle status message
            s.message?.let { msg ->
                if (!cleanScreen.cleanFeedEnabled) {
                    Text(
                        msg,
                        color = Tokens.Muted,
                        fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 2.dp),
                    )
                }
            }

            // 4. MODE SWITCHER: Photo | Video
            AnimatedVisibility(
                visible = !cleanScreen.cleanFeedEnabled,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Column(Modifier.fillMaxWidth().background(Color.Black)) {
                    Row(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 7.dp, bottom = 5.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF141619))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Mode.entries.forEach { m ->
                            val active = m == s.mode
                            val label = if (m == Mode.PHOTO) "Photo" else "Video"
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(if (active) Color(0xFF262A30) else Color.Transparent)
                                    .clickable(enabled = !s.busy) {
                                        hapticTick()
                                        intervalRunning = false
                                        activeDrawer = ActiveDrawer.NONE
                                        camera.setMode(m)
                                    }
                                    .padding(horizontal = 20.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    color = if (active) Tokens.Accent else Tokens.Muted,
                                    fontSize = 14.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            }
                        }
                    }

                    // 5. BOTTOM TRANSPORT ROW: Thumb | Live Mute / Pause / Shutter | Flip icon
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.graphicsLayer { rotationZ = hudRotationDeg }) {
                            ThumbnailButton(s) {
                                if (pro != null) toggleDrawer(ActiveDrawer.MEDIA)
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Live Mute/Unmute button during video recording (CameraX 1.5 Recording.mute())
                            if (s.recording == Recording.RECORDING && pro != null && vCfg.audioEnabled) {
                                Box(
                                    Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(if (recordingMuted) Tokens.Record.copy(alpha = 0.25f) else Tokens.ChipBg)
                                        .border(1.dp, if (recordingMuted) Tokens.Record else Tokens.BorderSubtle, CircleShape)
                                        .clickable {
                                            hapticTick()
                                            pro.toggleRecordingMute()
                                        }
                                        .graphicsLayer { rotationZ = hudRotationDeg },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ProAudioIcon(
                                        color = if (recordingMuted) Tokens.Record else Color.White,
                                        muted = recordingMuted,
                                        size = 18.dp,
                                    )
                                }
                            }

                            val enabled = !s.capturing && s.recording != Recording.STOPPING &&
                                (s.status == Status.READY || s.recording != Recording.IDLE)
                            Box(
                                Modifier
                                    .size(Tokens.Shutter)
                                    .border(3.dp, Color.White, CircleShape)
                                    .clickable(enabled, onClickLabel = "Capture") { triggerShutter() }
                                    .padding(if (s.recording == Recording.IDLE) 7.dp else 22.dp)
                                    .background(
                                        color = if (!enabled) Tokens.Muted else if (s.mode == Mode.VIDEO || intervalRunning) Tokens.Record else Color.White,
                                        shape = if (s.recording == Recording.IDLE && !intervalRunning) CircleShape else RoundedCornerShape(6.dp),
                                    ),
                            )

                            if (s.recording == Recording.RECORDING && pro != null) {
                                ProChip(
                                    label = if (pauseState == VideoPauseState.PAUSED) "RES" else "PAUSE",
                                    selected = pauseState == VideoPauseState.PAUSED,
                                ) {
                                    hapticTick()
                                    if (pauseState == VideoPauseState.PAUSED) pro.resumeRecording()
                                    else pro.pauseRecording()
                                }
                            }
                        }

                        Box(
                            Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(Tokens.ChipBg)
                                .clickable(enabled = s.canSwitch && !s.busy) {
                                    hapticTick()
                                    camera.switchCamera()
                                }
                                .graphicsLayer { rotationZ = hudRotationDeg },
                            contentAlignment = Alignment.Center,
                        ) {
                            ProFlipIcon(color = if (s.canSwitch && !s.busy) Color.White else Tokens.Muted, size = 24.dp)
                        }
                    }
                }
            }
        }

        // Full-screen Settings page overlay
        AnimatedVisibility(
            visible = showSettingsPage && pro != null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (pro != null) {
                SettingsPage(
                    uiState = s,
                    controller = pro,
                    onSetQuality = camera::setQuality,
                    monitorConfig = monitorConfig,
                    onUpdateMonitoring = ::updateMonitoring,
                    paradeEnabled = paradeEnabled,
                    vectorscopeEnabled = vectorscopeEnabled,
                    onScopes = { p, v -> pro.setColorScopes(p, v) },
                    guide = guide,
                    onGuide = { pro.setGuide(it) },
                    levelEnabled = levelEnabled,
                    onLevel = { pro.setLevelEnabled(it) },
                    levelMetersEnabled = levelMetersEnabled,
                    onLevelMeters = { pro.setLevelMetersEnabled(it) },
                    useSlateNaming = useSlateNaming,
                    onUseSlateNaming = { pro.setUseSlateNaming(it) },
                    onClose = { showSettingsPage = false },
                )
            }
        }

        // Full-screen In-App Quick Gallery Preview overlay
        val itemsForGallery = galleryItems
        if (itemsForGallery != null && pro != null) {
            QuickGalleryViewer(
                initialItems = itemsForGallery,
                initialIndex = galleryStartIndex,
                controller = pro,
                onClose = { galleryItems = null },
            )
        }
    }
}

private fun TimecodeGenerator.formatState(state: CameraUiState): String =
    formatElapsedNanos(state.seconds * 1_000_000_000L, System.currentTimeMillis())

@Composable
private fun TopMetricCell(
    label: String,
    value: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = Tokens.Muted, fontSize = 10.sp, fontWeight = FontWeight.Normal)
        Text(
            text = value,
            color = if (highlighted) Tokens.Accent else Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun StatusBadge(
    label: String,
    accent: Color = Tokens.Accent,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = accent,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xCC101B26))
            .border(0.6.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

@Composable
private fun DockIconItem(
    label: String,
    active: Boolean,
    rotationDeg: Float,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit,
) {
    val tint = if (active) Tokens.Accent else Color(0xFFD0D4DA)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Color(0xFF14212D) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
    ) {
        Box(Modifier.graphicsLayer { rotationZ = rotationDeg }) {
            icon(tint)
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ThumbnailButton(s: CameraUiState, onClick: () -> Unit) {
    val context = LocalContext.current
    val image by produceState<android.graphics.Bitmap?>(null, s.lastMedia) {
        value = s.lastMedia?.let(android.net.Uri::parse)?.let { uri ->
            withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.loadThumbnail(uri, Size(128, 128), null) }.getOrNull()
            }
        }
    }
    Box(
        Modifier
            .size(54.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF232527))
            .border(1.dp, Color(0xFF4A4C4E), RoundedCornerShape(10.dp))
            .clickable(enabled = !s.busy, onClick = onClick),
    ) {
        image?.let {
            Image(it.asImageBitmap(), "Media browser", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun ShutterMetricCell(
    manualShutterNs: Long?,
    meteredFlow: kotlinx.coroutines.flow.StateFlow<Long?>?,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val metered = meteredFlow?.collectAsState()?.value
    val shutterDisplay = (manualShutterNs ?: metered)?.let(ShutterMath::formatShutterSpeed) ?: "Auto"
    TopMetricCell("Shutter", shutterDisplay, highlighted, modifier, onClick)
}

@Composable
private fun IsoMetricCell(
    manualIso: Int?,
    meteredFlow: kotlinx.coroutines.flow.StateFlow<Int?>?,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val metered = meteredFlow?.collectAsState()?.value
    val isoDisplay = (manualIso ?: metered)?.toString() ?: "Auto"
    TopMetricCell("ISO", isoDisplay, highlighted, modifier, onClick)
}

private val pixelCopyHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

private fun grabPreviewBitmap(
    pv: PreviewView,
    width: Int,
    height: Int,
    onResult: (android.graphics.Bitmap?) -> Unit,
) {
    val child = pv.getChildAt(0)
    when (child) {
        is android.view.TextureView -> {
            val bmp = runCatching { child.getBitmap(width, height) }.getOrNull()
            onResult(bmp)
        }
        is android.view.SurfaceView -> {
            if (!child.holder.surface.isValid || child.width <= 0 || child.height <= 0) {
                onResult(null)
                return
            }
            val bmp = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            runCatching {
                android.view.PixelCopy.request(
                    child,
                    bmp,
                    { code ->
                        if (code == android.view.PixelCopy.SUCCESS) {
                            onResult(bmp)
                        } else {
                            bmp.recycle()
                            onResult(null)
                        }
                    },
                    pixelCopyHandler,
                )
            }.onFailure {
                bmp.recycle()
                onResult(null)
            }
        }
        else -> onResult(null)
    }
}
