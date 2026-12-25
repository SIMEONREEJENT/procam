package com.example.procam.ui

import android.Manifest.permission.RECORD_AUDIO
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.*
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
    val volumeRegistrar = LocalVolumeKeyRegistrar.current

    var activeDrawer by remember { mutableStateOf(ActiveDrawer.NONE) }
    // Default Rule-of-thirds grid ON to match the Blackmagic reference screenshot.
    var guide by remember { mutableStateOf(CompositionGuide.RULE_OF_THIRDS) }
    var levelEnabled by remember { mutableStateOf(false) }
    var levelMetersEnabled by remember { mutableStateOf(true) }
    var useSlateNaming by remember { mutableStateOf(false) }
    var showSettingsPage by remember { mutableStateOf(false) }
    var monitorConfig by remember { mutableStateOf(MonitoringConfig()) }
    var paradeEnabled by remember { mutableStateOf(false) }
    var vectorscopeEnabled by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var activeLensLabel by remember { mutableStateOf("Wide") }

    val cleanScreen by (pro?.cleanScreen?.collectAsState() ?: remember { mutableStateOf(CleanScreenState()) })
    val vCfg by (pro?.activeVideoConfig?.collectAsState() ?: remember { mutableStateOf(VideoConfig()) })
    val pCfg by (pro?.activePhotoConfig?.collectAsState() ?: remember { mutableStateOf(PhotoConfig()) })
    val mState by (pro?.manualControls?.state?.collectAsState() ?: remember { mutableStateOf(ManualControlState()) })
    val kelvin by (pro?.manualControls?.manualKelvin?.collectAsState() ?: remember { mutableIntStateOf(5600) })
    val pauseState by (pro?.pauseState?.collectAsState() ?: remember { mutableStateOf(VideoPauseState.ACTIVE) })
    val usingFallback by (pro?.monitoringUsingFallback?.collectAsState() ?: remember { mutableStateOf(false) })

    val audioRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        camera.startRecording(it)
    }

    val photoSequence = remember(camera) {
        PhotoSequenceRunner(
            takeSingleShot = { onDone ->
                camera.takePhoto()
                onDone()
            },
            onCountdownTick = { countdown = it },
        )
    }

    val anyMonitoring = monitorConfig.anyEnabled || paradeEnabled || vectorscopeEnabled

    // Pause ImageAnalysis and per-frame Camera2 telemetry whenever Settings covers the viewfinder.
    LaunchedEffect(showSettingsPage, pro) {
        pro?.monitoring?.paused = showSettingsPage
        pro?.settingsOpen = showSettingsPage
    }

    // Guaranteed fallback scope sampler when Camera2 HAL rejects Preview + Video + ImageAnalysis.
    // Pauses automatically when Settings is open to reduce CPU/heat, and samples at a cool ~6 fps.
    LaunchedEffect(usingFallback, anyMonitoring, previewViewRef, pro, showSettingsPage) {
        if (pro != null && usingFallback && anyMonitoring && !showSettingsPage) {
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
                delay(160L) // ~6 fps cool & smooth fallback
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
    // Idle cost is zero when blur/ML is off, on Settings, on device bokeh, or under SEVERE+ heat.
    LaunchedEffect(pro, previewViewRef, mlMaskNeeded, showSettingsPage, activeExtBokeh) {
        if (pro != null && mlMaskNeeded && !showSettingsPage && !activeExtBokeh) {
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

    val orientationListener = remember(context, camera) {
        object : OrientationEventListener(context) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                camera.setRotation(
                    when (o) {
                        in 45..134 -> Surface.ROTATION_270
                        in 135..224 -> Surface.ROTATION_180
                        in 225..314 -> Surface.ROTATION_90
                        else -> Surface.ROTATION_0
                    }
                )
            }
        }
    }

    DisposableEffect(orientationListener, showSettingsPage) {
        if (showSettingsPage) orientationListener.disable() else orientationListener.enable()
        onDispose { orientationListener.disable() }
    }

    DisposableEffect(owner) {
        val lifecycle = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                photoSequence.cancel()
                camera.onBackground()
            }
        }
        owner.lifecycle.addObserver(lifecycle)
        onDispose {
            photoSequence.cancel()
            owner.lifecycle.removeObserver(lifecycle)
            camera.detach(owner)
        }
    }

    val screen = LocalView.current
    DisposableEffect(s.recording) {
        screen.keepScreenOn = s.recording != Recording.IDLE
        onDispose { screen.keepScreenOn = false }
    }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1400)
            focusPoint = null
        }
    }

    fun toggleDrawer(target: ActiveDrawer) {
        activeDrawer = if (activeDrawer == target) ActiveDrawer.NONE else target
    }

    fun updateMonitoring(next: MonitoringConfig) {
        monitorConfig = next
        pro?.setMonitoringConfig(next)
    }

    fun triggerShutter() {
        when {
            s.mode == Mode.PHOTO -> {
                if (photoSequence.isActive) {
                    photoSequence.cancel()
                } else if (pCfg.timer != PhotoTimer.OFF || pCfg.burst.count > 1) {
                    photoSequence.start(pCfg.timer, pCfg.burst)
                } else {
                    camera.takePhoto()
                }
            }
            s.recording != Recording.IDLE -> camera.stopRecording()
            context.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED -> camera.startRecording(true)
            else -> audioRequest.launch(RECORD_AUDIO)
        }
    }

    // Derived top bar labels matching reference screenshot exactly
    val lensDisplay = if (s.front) "Front" else activeLensLabel
    val fpsDisplay = if (s.mode == Mode.VIDEO) (vCfg.fps?.toString() ?: "Auto") else pCfg.aspectRatio.label
    val wbDisplay = when (val wb = mState.whiteBalanceMode.value) {
        WhiteBalanceMode.MANUAL_KELVIN -> "${kelvin}K"
        WhiteBalanceMode.AUTO, null -> "Auto"
        else -> wb.name.take(5)
    }

        // 1. EXACT BLACKMAGIC TOP BAR: Lens | FPS | Shutter | ISO | WB
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        AnimatedVisibility(
            visible = !cleanScreen.cleanFeedEnabled,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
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
            }
        }

        // 2. FULL-BLEED VIEWFINDER (NEVER resizes when sub-menus open — zero flicker & cool GPU!)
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
                        // Use hardware SurfaceView composer for significantly lower GPU & battery draw.
                        implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        previewViewRef = this
                        camera.attach(owner, this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Analysis masks (Zebra, Focus Peaking in cyan-blue, False Color)
            if (pro != null) {
                MonitoringMaskOverlay(
                    snapshotFlow = pro.monitoring.snapshot,
                    config = monitorConfig,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Composition guides (Rule of thirds grid by default, matching screenshot)
            GuidesOverlay(guide, Modifier.fillMaxSize())

            // Horizon level indicator (optional)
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

            // Tap-to-focus cyan-blue square reticle & pinch-to-zoom layer
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(cleanScreen.cleanFeedEnabled) {
                        detectTapGestures(
                            onTap = {
                                if (cleanScreen.cleanFeedEnabled) {
                                    pro?.toggleCleanScreen()
                                } else {
                                    focusPoint = it
                                    camera.focus(it.x, it.y)
                                    val vw = size.width.toFloat().coerceAtLeast(1f)
                                    val vh = size.height.toFloat().coerceAtLeast(1f)
                                    pro?.setBlurFocalPoint(it.x / vw, it.y / vh)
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
                // Show crisp cyan-blue focus square on tap, or subtle centered square briefly on focus.
                focusPoint?.let { pt ->
                    val box = 66.dp.toPx()
                    drawRect(
                        color = Tokens.Accent,
                        topLeft = Offset(pt.x - box / 2f, pt.y - box / 2f),
                        size = ComposeSize(box, box),
                        style = Stroke(2.dp.toPx()),
                    )
                }
            }

            // Compact top-left live scope dock (Histogram / Waveform / Parade / Vectorscope)
            if (pro != null && !cleanScreen.cleanFeedEnabled) {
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

            // Clean top viewfinder quick-action strip: active capture badges on left, key toggles on right.
            if (!cleanScreen.cleanFeedEnabled) {
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left: live status badges (tap to jump to HDR/Format drawer)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.mode == Mode.PHOTO && pro != null) {
                            val activeHdr by pro.photoHdrMode.collectAsState()
                            val stackOn by pro.multiFrameStackEnabled.collectAsState()
                            val photoBadge = when {
                                pCfg.format == PhotoFormat.RAW_PLUS_JPEG -> "RAW+J"
                                pCfg.format == PhotoFormat.RAW_DNG -> "RAW"
                                activeHdr == PhotoHdrMode.ULTRA_HDR -> "UHDR"
                                activeHdr != PhotoHdrMode.OFF -> activeHdr.label
                                stackOn -> "STK3"
                                else -> "HDR"
                            }
                            val badgeActive = pCfg.format != PhotoFormat.JPEG || activeHdr != PhotoHdrMode.OFF || stackOn || activeDrawer == ActiveDrawer.HDR
                            QuickPill(photoBadge, badgeActive) { toggleDrawer(ActiveDrawer.HDR) }
                        }
                        if (pro != null) {
                            val enhPreset by pro.enhancePreset.collectAsState()
                            val lutName by pro.activeLutName.collectAsState()
                            val colorActive = enhPreset != EnhancePreset.OFF || lutName != null || activeDrawer == ActiveDrawer.LUT
                            val colorLabel = when {
                                lutName != null -> "LUT"
                                enhPreset != EnhancePreset.OFF -> enhPreset.label
                                else -> "Color"
                            }
                            QuickPill(colorLabel, colorActive) { toggleDrawer(ActiveDrawer.LUT) }
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    // Right: Blur / Face-Eye / Flash / Settings
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (pro != null) {
                            BlurStatusPill(
                                blurFlow = pro.blurConfig,
                                drawerOpen = activeDrawer == ActiveDrawer.BLUR,
                                onClick = { toggleDrawer(ActiveDrawer.BLUR) },
                            )
                            val ftCfg by pro.faceTrackingConfig.collectAsState()
                            QuickPill(
                                label = if (ftCfg.enabled && ftCfg.eyeAfEnabled) "Eye AF" else "Face",
                                active = ftCfg.enabled || activeDrawer == ActiveDrawer.FACE,
                            ) { toggleDrawer(ActiveDrawer.FACE) }
                        }
                        if (s.hasFlash) {
                            QuickPill(
                                label = if (s.flashOn) "FL ON" else "FL",
                                active = s.flashOn,
                                enabled = !s.capturing,
                            ) { camera.toggleFlash() }
                        }
                        if (pro != null) {
                            QuickPill("Settings", showSettingsPage) { showSettingsPage = true }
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

            // Dual sleek white horizontal audio bars along the bottom edge of the viewfinder
            if (pro != null && levelMetersEnabled && !cleanScreen.cleanFeedEnabled) {
                DualAudioBars(
                    levelFlow = pro.audioEngine.level,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clickable { toggleDrawer(ActiveDrawer.AUDIO) },
                )
            }

            // Error retry overlay inside bottom-center when camera fails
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

            // Floating overlay dismiss scrim + uniform Blackmagic sub-menus.
            // Overlaid inside viewfinder so PreviewView NEVER resizes or flickers!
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
                enter = fadeIn(androidx.compose.animation.core.tween(110)),
                exit = fadeOut(androidx.compose.animation.core.tween(90)),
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
                            BmPhotoPanel(s, pro) { activeDrawer = ActiveDrawer.NONE }
                        }
                        ActiveDrawer.SHUTTER -> BmShutterPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.ISO -> BmIsoPanel(s, pro, camera::setExposure) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.WB -> BmWbPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        else -> Unit
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = !cleanScreen.cleanFeedEnabled && activeDrawer in setOf(ActiveDrawer.LUT, ActiveDrawer.BLUR, ActiveDrawer.FACE, ActiveDrawer.HDR, ActiveDrawer.AUDIO, ActiveDrawer.MEDIA) && pro != null,
                enter = fadeIn(androidx.compose.animation.core.tween(110)),
                exit = fadeOut(androidx.compose.animation.core.tween(90)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                if (pro != null) {
                    when (activeDrawer) {
                        ActiveDrawer.LUT -> BmLutPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.BLUR -> BmBlurPanel(s, pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.FACE -> BmFacePanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.HDR -> BmHdrPanel(s, pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.AUDIO -> BmAudioPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.MEDIA -> MediaBrowserSheet(pro) { activeDrawer = ActiveDrawer.NONE }
                        else -> Unit
                    }
                }
            }
        }

        // 3. UNIFIED 1-TAP PRO TOOL DOCK (scrollable so every tool is instantly reachable on any screen)
        AnimatedVisibility(
            visible = !cleanScreen.cleanFeedEnabled,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            val ftOn = pro?.faceTrackingConfig?.collectAsState()?.value?.enabled == true
            val hdrOn = pro?.photoHdrMode?.collectAsState()?.value?.let { it != PhotoHdrMode.OFF } == true
            val enhanceOn = pro?.enhancePreset?.collectAsState()?.value?.let { it != EnhancePreset.OFF } == true ||
                pro?.activeLutName?.collectAsState()?.value != null
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0B0D))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolDockChip("Blur", activeDrawer == ActiveDrawer.BLUR) { toggleDrawer(ActiveDrawer.BLUR) }
                ToolDockChip("Color", activeDrawer == ActiveDrawer.LUT || enhanceOn) { toggleDrawer(ActiveDrawer.LUT) }
                ToolDockChip("Face", activeDrawer == ActiveDrawer.FACE || ftOn) { toggleDrawer(ActiveDrawer.FACE) }
                ToolDockChip("HDR", activeDrawer == ActiveDrawer.HDR || hdrOn) { toggleDrawer(ActiveDrawer.HDR) }
                ToolDockChip("Zebra", monitorConfig.zebraEnabled) {
                    updateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
                }
                ToolDockChip("Peaking", monitorConfig.focusPeakingEnabled) {
                    updateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
                }
                ToolDockChip("Hist", monitorConfig.histogramEnabled) {
                    updateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
                }
                ToolDockChip("Grid", guide != CompositionGuide.NONE) {
                    guide = if (guide == CompositionGuide.NONE) CompositionGuide.RULE_OF_THIRDS else CompositionGuide.NONE
                }
                ToolDockChip("Audio", activeDrawer == ActiveDrawer.AUDIO) { toggleDrawer(ActiveDrawer.AUDIO) }
            }
        }

        // Subtle status message when present (e.g. "Photo saved", "Video saved", errors)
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

        // 4. REFINED MODE SWITCHER: pill container Photo | Video
        AnimatedVisibility(
            visible = !cleanScreen.cleanFeedEnabled,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Column(Modifier.fillMaxWidth().background(Color.Black)) {
                Row(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 8.dp, bottom = 6.dp)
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

                // 5. BOTTOM TRANSPORT ROW: Rounded-sq Thumb | Big Red/White Shutter | Dark Circle Flip
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThumbnailButton(s) {
                        if (pro != null) toggleDrawer(ActiveDrawer.MEDIA)
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (s.recording == Recording.RECORDING && pro != null) {
                            ProChip(
                                label = if (pauseState == VideoPauseState.PAUSED) "RES" else "PAUSE",
                                selected = pauseState == VideoPauseState.PAUSED,
                            ) {
                                if (pauseState == VideoPauseState.PAUSED) pro.resumeRecording()
                                else pro.pauseRecording()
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
                                    color = if (!enabled) Tokens.Muted else if (s.mode == Mode.VIDEO) Tokens.Record else Color.White,
                                    shape = if (s.recording == Recording.IDLE) CircleShape else RoundedCornerShape(6.dp),
                                ),
                        )
                    }

                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Tokens.ChipBg)
                            .clickable(enabled = s.canSwitch && !s.busy) { camera.switchCamera() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Flip",
                            fontSize = 14.sp,
                            color = if (s.canSwitch && !s.busy) Color.White else Tokens.Muted,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
        }
        // Full-screen Blackmagic Settings page overlay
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
                    onScopes = { p, v ->
                        paradeEnabled = p
                        vectorscopeEnabled = v
                        pro.setColorScopes(p, v)
                    },
                    guide = guide,
                    onGuide = { guide = it },
                    levelEnabled = levelEnabled,
                    onLevel = { levelEnabled = it },
                    levelMetersEnabled = levelMetersEnabled,
                    onLevelMeters = { levelMetersEnabled = it },
                    useSlateNaming = useSlateNaming,
                    onUseSlateNaming = { useSlateNaming = it },
                    onClose = { showSettingsPage = false },
                )
            }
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
        Text(
            text = label,
            color = Tokens.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
        )
        Text(
            text = value,
            color = if (highlighted) Tokens.Accent else Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ToolToggleText(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = if (active) Tokens.Accent else Tokens.Muted,
        fontSize = 13.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

@Composable
private fun QuickPill(
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = when {
            !enabled -> Tokens.Muted.copy(alpha = 0.45f)
            active -> Tokens.Accent
            else -> Color.White.copy(alpha = 0.88f)
        },
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) Color(0xCC122230) else Tokens.PillBg)
            .border(
                width = 0.6.dp,
                color = if (active) Tokens.Accent.copy(alpha = 0.65f) else Tokens.BorderSubtle,
                shape = RoundedCornerShape(7.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

@Composable
private fun ToolDockChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Color(0xFF14212D) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (active) Tokens.Accent else Color(0xFFD0D4DA),
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .width(if (active) 14.dp else 0.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(if (active) Tokens.Accent else Color.Transparent)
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
            .size(56.dp)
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

@Composable
private fun BlurStatusPill(
    blurFlow: kotlinx.coroutines.flow.StateFlow<DepthBlurConfig>,
    drawerOpen: Boolean,
    onClick: () -> Unit,
) {
    val blur by blurFlow.collectAsState()
    Text(
        if (blur.isActive) blur.fStopLabel() else "Blur",
        color = if (blur.isActive || drawerOpen) Tokens.Accent else Color.White.copy(alpha = 0.78f),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Tokens.PillBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

private val pixelCopyHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

/**
 * Grabs a small preview frame from either TextureView (COMPATIBLE) or SurfaceView (PERFORMANCE).
 * Keeping PreviewView on PERFORMANCE avoids continuous GPU texture-copy overhead when idle.
 */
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
