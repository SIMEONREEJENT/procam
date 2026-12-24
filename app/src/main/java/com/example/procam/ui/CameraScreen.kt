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
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                )
            }

            // Subtle top-center REC timer pill (only while recording)
            if (s.recording != Recording.IDLE && !cleanScreen.cleanFeedEnabled) {
                val tc = pro?.timecodeGenerator?.formatState(s) ?: formatDuration(s.seconds)
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Tokens.Record.copy(alpha = 0.85f))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(6.dp).background(Color.White, CircleShape))
                    Text(tc, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Minimal subtle top-right quick Flash / Audio / Scopes pill (1-tap flash testing!)
            if (!cleanScreen.cleanFeedEnabled) {
                Row(
                    Modifier.align(Alignment.TopEnd).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (pro != null) {
                        BlurStatusPill(
                            blurFlow = pro.blurConfig,
                            drawerOpen = activeDrawer == ActiveDrawer.BLUR,
                            onClick = { toggleDrawer(ActiveDrawer.BLUR) },
                        )
                    }
                    if (s.mode == Mode.PHOTO && pro != null) {
                        val activeHdr by pro.photoHdrMode.collectAsState()
                        val stackOn by pro.multiFrameStackEnabled.collectAsState()
                        val photoBadge = when {
                            pCfg.format == PhotoFormat.RAW_PLUS_JPEG -> "RAW+J"
                            pCfg.format == PhotoFormat.RAW_DNG -> "RAW"
                            activeHdr == PhotoHdrMode.ULTRA_HDR -> "UHDR"
                            activeHdr != PhotoHdrMode.OFF -> "HDR"
                            stackOn -> "STK3"
                            else -> null
                        }
                        if (photoBadge != null) {
                            Text(
                                photoBadge,
                                color = Tokens.Accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Tokens.PillBg)
                                    .clickable { toggleDrawer(ActiveDrawer.FPS) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (s.hasFlash) {
                        Text(
                            if (s.flashOn) "FL ON" else "FL",
                            color = if (s.flashOn) Tokens.Accent else Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Tokens.PillBg)
                                .clickable(enabled = !s.capturing) { camera.toggleFlash() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    if (pro != null) {
                        Text(
                            "Settings",
                            color = if (showSettingsPage) Tokens.Accent else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xB3000000))
                                .clickable { showSettingsPage = true }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        )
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

            // Dual sleek white horizontal audio bars along the bottom edge of the viewfinder (exact reference match!)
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
                visible = !cleanScreen.cleanFeedEnabled && activeDrawer in setOf(ActiveDrawer.LUT, ActiveDrawer.BLUR, ActiveDrawer.AUDIO, ActiveDrawer.MEDIA) && pro != null,
                enter = fadeIn(androidx.compose.animation.core.tween(110)),
                exit = fadeOut(androidx.compose.animation.core.tween(90)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                if (pro != null) {
                    when (activeDrawer) {
                        ActiveDrawer.LUT -> BmLutPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.BLUR -> BmBlurPanel(s, pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.AUDIO -> BmAudioPanel(pro) { activeDrawer = ActiveDrawer.NONE }
                        ActiveDrawer.MEDIA -> MediaBrowserSheet(pro) { activeDrawer = ActiveDrawer.NONE }
                        else -> Unit
                    }
                }
            }
        }

        // 3. EXACT 5-ITEM MONITORING TOOL STRIP: Zebra | Peaking | Histogram | LUT | Grid
        AnimatedVisibility(
            visible = !cleanScreen.cleanFeedEnabled,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .padding(horizontal = 8.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolToggleText("Zebra", monitorConfig.zebraEnabled) {
                    updateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
                }
                ToolToggleText("Peaking", monitorConfig.focusPeakingEnabled) {
                    updateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
                }
                ToolToggleText("Histogram", monitorConfig.histogramEnabled) {
                    updateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
                }
                ToolToggleText("LUT", activeDrawer == ActiveDrawer.LUT) {
                    toggleDrawer(ActiveDrawer.LUT)
                }
                ToolToggleText("Grid", guide != CompositionGuide.NONE) {
                    guide = if (guide == CompositionGuide.NONE) CompositionGuide.RULE_OF_THIRDS else CompositionGuide.NONE
                }
            }
        }

        // Subtle status message when present (e.g. "Photo saved", "Video saved", errors)
        s.message?.let { msg ->
            if (!cleanScreen.cleanFeedEnabled) {
                Text(
                    msg,
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 2.dp),
                )
            }
        }

        // 4. MODE SWITCHER: Photo | Video (exact reference layout, active = cyan-blue)
        AnimatedVisibility(
            visible = !cleanScreen.cleanFeedEnabled,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Column(Modifier.fillMaxWidth().background(Color.Black)) {
                Row(
                    Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Mode.entries.forEach { m ->
                        val label = if (m == Mode.PHOTO) "Photo" else "Video"
                        Text(
                            label,
                            color = if (m == s.mode) Tokens.Accent else Tokens.Muted,
                            fontSize = 15.sp,
                            fontWeight = if (m == s.mode) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier
                                .clickable(enabled = !s.busy) {
                                    activeDrawer = ActiveDrawer.NONE
                                    camera.setMode(m)
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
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
