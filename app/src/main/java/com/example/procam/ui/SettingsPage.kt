package com.example.procam.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.procam.camera.*
import kotlin.math.roundToInt

private val DividerColor = Color(0xFF1F2226)
private val ExpandedBg = Color(0xFF0C0E11)
private val CardBg = Color(0xFF101317)

/**
 * Collapsible Blackmagic-style Settings page with Reset to Defaults, synced LUT/preset controls,
 * honest audio notes, LAN remote IP readout, and a rock-solid, user-friendly App Updates card.
 */
@Composable
fun SettingsPage(
    uiState: CameraUiState,
    controller: CameraXController,
    onSetQuality: (VideoQuality) -> Unit,
    monitorConfig: MonitoringConfig,
    onUpdateMonitoring: (MonitoringConfig) -> Unit,
    paradeEnabled: Boolean,
    vectorscopeEnabled: Boolean,
    onScopes: (Boolean, Boolean) -> Unit,
    guide: CompositionGuide,
    onGuide: (CompositionGuide) -> Unit,
    levelEnabled: Boolean,
    onLevel: (Boolean) -> Unit,
    levelMetersEnabled: Boolean,
    onLevelMeters: (Boolean) -> Unit,
    useSlateNaming: Boolean,
    onUseSlateNaming: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var expandedRow by remember { mutableStateOf<String?>(null) }
    var showResetDialog by remember { mutableStateOf(false) }

    // Collapsible top-level categories (App Updates opens by default when relevant)
    var secVideo by remember { mutableStateOf(false) }
    var secAudio by remember { mutableStateOf(false) }
    var secMonitoring by remember { mutableStateOf(false) }
    var secPhoto by remember { mutableStateOf(false) }
    var secWorkflow by remember { mutableStateOf(false) }
    var secUpdates by remember { mutableStateOf(true) }
    var secDiagnostics by remember { mutableStateOf(false) }

    val vCfg by controller.activeVideoConfig.collectAsState()
    val pCfg by controller.activePhotoConfig.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val colorProfile by controller.activeColorProfile.collectAsState()
    val codecs by controller.codecSupport.collectAsState()
    val openGate by controller.openGateCapability.collectAsState()
    val highSpeed by controller.highSpeedCapability.collectAsState()
    val lastMeta by controller.lastVideoMetadata.collectAsState()
    val lastDiffs by controller.lastVideoDiffs.collectAsState()

    val routing by controller.audioEngine.routing.collectAsState()
    val headphones by controller.audioEngine.headphones.collectAsState()

    val slate by controller.slateInfo.collectAsState()
    val oriLock by controller.orientationLock.collectAsState()
    val volAction by controller.volumeButtonAction.collectAsState()
    val simpleHud by controller.simpleHud.collectAsState()
    val hapticsEnabled by controller.hapticsEnabled.collectAsState()
    val displays by controller.externalDisplayMonitor.displays.collectAsState()
    val thermal by controller.thermalMonitor.status.collectAsState()
    val volumes = remember { controller.externalStorage.listVolumes() }
    val battery = remember { controller.batteryMonitor.read() }
    val savedProfiles = remember { mutableStateListOf<CameraProfile>().apply { addAll(controller.profileRepository.loadAll()) } }

    // Synced directly to controller so Color drawer <-> Settings never drift apart.
    val activeLutFile by controller.activeLutFile.collectAsState()
    val activeLutName by controller.activeLutName.collectAsState()
    val bakeIntoVideo by controller.activeLutBake.collectAsState()
    var lutEntries by remember { mutableStateOf(controller.lutLibrary.listEntries()) }
    var lutStatus by remember { mutableStateOf<String?>(null) }

    val importLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val (res, fileName) = controller.lutLibrary.importFromUri(uri)
            when (res) {
                is LutParseResult.Success -> {
                    lutEntries = controller.lutLibrary.listEntries()
                    controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo), fileName)
                    lutStatus = "Loaded ${res.lut.title} (${res.lut.size}³)"
                }
                is LutParseResult.Error -> lutStatus = res.message
            }
        }
    }

    // ---- APP UPDATER STATE & PERMISSION RECOVERY ----
    val updateState by controller.updater.state.collectAsState()
    val repoSlug by controller.updater.repoSlug.collectAsState()
    val autoCheck by controller.updater.autoCheck.collectAsState()
    val lastCheckedMs by controller.updater.lastCheckedAtMs.collectAsState()
    val canInstall by controller.updater.canInstall.collectAsState()
    var repoInput by remember(repoSlug) { mutableStateOf(repoSlug) }
    var showAdvancedRepo by remember { mutableStateOf(false) }

    // Immediately re-check permission & APK file whenever user returns from Android Settings!
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        controller.updater.onAppResumed(ctx)
    }
    DisposableEffect(owner, controller.updater) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                controller.updater.onAppResumed(ctx)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    var tcMode by remember { mutableStateOf(controller.timecodeGenerator.mode) }
    var tcRate by remember { mutableStateOf(controller.timecodeGenerator.rate) }
    var remoteRunning by remember { mutableStateOf(false) }
    var remoteToken by remember {
        mutableStateOf(
            buildString {
                val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
                val rng = java.security.SecureRandom()
                repeat(8) { append(chars[rng.nextInt(chars.length)]) }
            }
        )
    }
    var remoteStatus by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var diagStatus by remember { mutableStateOf<String?>(null) }
    val photoHdrMode by controller.photoHdrMode.collectAsState()

    val supportedFps = lensCaps?.supportedVideoFps().orEmpty()
    val supportedProfiles = remember(lensCaps) {
        lensCaps?.let(ColorEngineRules::supportedProfiles) ?: listOf(ColorProfile.SDR_STANDARD)
    }
    val hasStab = lensCaps?.hasOpticalOrElectronicStabilization() == true
    val zebraPct = ((monitorConfig.zebraThreshold / 255f) * 100f).roundToInt()

    fun toggle(key: String) {
        expandedRow = if (expandedRow == key) null else key
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
    ) {
        // Header: Settings + Reset + Done
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Text("Settings", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Reset",
                    color = Tokens.Warn,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { showResetDialog = true }.padding(vertical = 6.dp),
                )
                Text(
                    "Done",
                    color = Tokens.Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onClose).padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            // ================= APP UPDATES (Redesigned, User-Friendly Card) =================
            CollapsibleSection(
                title = "App updates",
                summary = when (val st = updateState) {
                    is UpdateUiState.Available -> "${st.release.tagName} ready"
                    is UpdateUiState.Downloading -> "${st.progressPercent}%"
                    is UpdateUiState.NeedsInstallPermission -> "Permission needed"
                    is UpdateUiState.ReadyToInstall -> "Ready to install"
                    is UpdateUiState.UpToDate -> "Up to date"
                    is UpdateUiState.Checking -> "Checking…"
                    is UpdateUiState.Error -> "Action needed"
                    UpdateUiState.Idle -> "v${controller.updater.currentVersionName()}"
                },
                expanded = secUpdates,
                onToggle = { secUpdates = !secUpdates },
            ) {
                AppUpdateCard(
                    updater = controller.updater,
                    state = updateState,
                    repoInput = repoInput,
                    onRepoInput = {
                        repoInput = it
                        controller.updater.setRepoSlug(it)
                    },
                    autoCheck = autoCheck,
                    onToggleAutoCheck = { controller.updater.setAutoCheck(!autoCheck) },
                    lastCheckedMs = lastCheckedMs,
                    canInstall = canInstall,
                    showAdvancedRepo = showAdvancedRepo,
                    onToggleAdvancedRepo = { showAdvancedRepo = !showAdvancedRepo },
                    onRequestPermission = {
                        controller.updater.markWaitingForPermissionReturn()
                        runCatching {
                            permissionLauncher.launch(controller.updater.buildInstallPermissionIntent())
                        }.onFailure {
                            controller.updater.openInstallPermissionSettings(ctx)
                        }
                    },
                    onLaunchInstaller = { path -> controller.updater.launchInstaller(ctx, path) },
                )
            }

            // ================= VIDEO =================
            CollapsibleSection(
                title = "Video",
                summary = "${uiState.quality?.label ?: "Auto"} · ${vCfg.fps?.toString() ?: "Auto"} fps",
                expanded = secVideo,
                onToggle = { secVideo = !secVideo },
            ) {
                SettingsRow("Resolution", uiState.quality?.label ?: "Auto", hasChevron = true) { toggle("res") }
                ExpandedChoices(expandedRow == "res") {
                    uiState.qualities.forEach { q ->
                        ChoiceText(q.label, q == uiState.quality, enabled = !uiState.busy) {
                            onSetQuality(q)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("Frame rate", vCfg.fps?.toString() ?: "Auto", hasChevron = supportedFps.isNotEmpty()) {
                    if (supportedFps.isNotEmpty()) toggle("fps")
                }
                ExpandedChoices(expandedRow == "fps") {
                    ChoiceText("Auto", vCfg.fps == null, !uiState.busy) {
                        controller.updateVideoConfig(vCfg.copy(fps = null))
                        expandedRow = null
                    }
                    supportedFps.forEach { fps ->
                        ChoiceText("$fps", vCfg.fps == fps, !uiState.busy) {
                            controller.updateVideoConfig(vCfg.copy(fps = fps))
                            expandedRow = null
                        }
                    }
                }

                val codecSummary = codecs.firstOrNull { it.codec == VideoCodec.HEVC && it.supported }?.let { "HEVC (Auto)" } ?: "Auto"
                SettingsRow("Codec", codecSummary, hasChevron = true) { toggle("codec") }
                ExpandedInfo(expandedRow == "codec") {
                    codecs.forEach { c ->
                        Text(
                            "${c.codec.label}: ${if (c.supported) "Supported" else "Unavailable"}${if (c.supports10Bit) " · 10-bit" else ""}${c.note?.let { " — $it" } ?: ""}",
                            color = if (c.supported) Color(0xFFD0D3D6) else Tokens.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }

                SettingsRow("Bitrate preset", vCfg.bitratePreset.label, hasChevron = true) { toggle("bitrate") }
                ExpandedChoices(expandedRow == "bitrate") {
                    VideoBitratePreset.entries.forEach { preset ->
                        ChoiceText(preset.label, vCfg.bitratePreset == preset, !uiState.busy) {
                            controller.updateVideoConfig(vCfg.copy(bitratePreset = preset))
                            expandedRow = null
                        }
                    }
                }

                SettingsRow(
                    label = "Stabilization",
                    value = when {
                        !hasStab -> "Unavailable"
                        vCfg.stabilization == StabilizationMode.OFF -> "Off"
                        else -> "Standard"
                    },
                    valueColor = if (hasStab) Tokens.Accent else Tokens.Muted,
                ) {
                    if (hasStab && !uiState.busy) {
                        val next = if (vCfg.stabilization == StabilizationMode.OFF) StabilizationMode.STANDARD else StabilizationMode.OFF
                        controller.updateVideoConfig(vCfg.copy(stabilization = next))
                    }
                }

                SettingsRow(
                    label = "Color profile",
                    value = when (colorProfile) {
                        ColorProfile.SDR_STANDARD -> "SDR"
                        ColorProfile.HDR_HLG10 -> "HLG10"
                        ColorProfile.FLAT_TONE_CURVE -> "Flat"
                    },
                    hasChevron = supportedProfiles.size > 1,
                ) { toggle("color") }
                ExpandedChoices(expandedRow == "color") {
                    supportedProfiles.forEach { p ->
                        ChoiceText(p.label, colorProfile == p, !uiState.busy) {
                            controller.setColorProfile(p)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("Mirror front video", if (vCfg.mirrorFrontCamera) "On" else "Off") {
                    if (!uiState.busy) controller.updateVideoConfig(vCfg.copy(mirrorFrontCamera = !vCfg.mirrorFrontCamera))
                }

                SettingsRow(
                    label = "Open gate",
                    value = if (openGate?.supported == true) "${openGate?.openGateVideoSizes?.firstOrNull()}" else "Unsupported",
                    valueColor = if (openGate?.supported == true) Tokens.Accent else Tokens.Muted,
                ) { toggle("opengate") }
                ExpandedInfo(expandedRow == "opengate") {
                    Text(
                        openGate?.note ?: "Full-sensor video sizes: ${openGate?.openGateVideoSizes?.joinToString().orEmpty()}",
                        color = Tokens.Muted, fontSize = 11.sp,
                    )
                }

                SettingsRow(
                    label = "Slow motion (Camera2)",
                    value = if (highSpeed?.supported == true) "${highSpeed?.sizes?.size} sizes" else "Unsupported",
                    valueColor = if (highSpeed?.supported == true) Tokens.Accent else Tokens.Muted,
                ) { toggle("hs") }
                ExpandedInfo(expandedRow == "hs") {
                    Text(highSpeed?.note ?: "High-speed sizes detected.", color = Tokens.Muted, fontSize = 11.sp)
                }

                lastMeta?.let { meta ->
                    SettingsRow(
                        label = "Last recorded clip",
                        value = "${meta.width}×${meta.height} · ${meta.fps?.let { "%.0f".format(it) } ?: "?"}fps",
                        valueColor = if (lastDiffs.isEmpty()) Tokens.Good else Tokens.Warn,
                        hasChevron = true,
                    ) { toggle("lastclip") }
                    ExpandedInfo(expandedRow == "lastclip") {
                        Text(
                            "Actual: ${meta.width}×${meta.height}, ${meta.fps?.let { "%.2f".format(it) } ?: "?"} fps, ${meta.bitrateBps?.let { "%.1f Mbps".format(it / 1e6) } ?: "?"}, ${if (meta.isHdr) "HDR" else "SDR"}",
                            color = Color(0xFFD0D3D6), fontSize = 11.sp,
                        )
                        lastDiffs.forEach { d ->
                            Text("${d.field}: requested ${d.requested}, delivered ${d.actual}", color = Tokens.Warn, fontSize = 11.sp)
                        }
                    }
                }
            }

            // ================= AUDIO =================
            CollapsibleSection(
                title = "Audio",
                summary = if (vCfg.audioEnabled) "Enabled" else "Muted",
                expanded = secAudio,
                onToggle = { secAudio = !secAudio },
            ) {
                SettingsRow("Record audio", if (vCfg.audioEnabled) "On" else "Off") {
                    controller.updateVideoConfig(vCfg.copy(audioEnabled = !vCfg.audioEnabled))
                }
                SettingsRow("Level meters (Video)", if (levelMetersEnabled) "On" else "Off") {
                    onLevelMeters(!levelMetersEnabled)
                }
                SettingsRow(
                    label = "Headphones",
                    value = if (headphones.connected) headphones.outputType.name.replace("_", " ") else "Not connected",
                    valueColor = if (headphones.connected) Tokens.Accent else Tokens.Muted,
                    onClick = {},
                )
                SettingsRow(
                    label = "Detected microphones",
                    value = "${routing.availableDevices.size.coerceAtLeast(1)}",
                    valueColor = Tokens.Muted,
                    hasChevron = true,
                ) { toggle("mics") }
                ExpandedInfo(expandedRow == "mics") {
                    routing.availableDevices.forEach { d ->
                        Text("• ${d.name} (${d.type})", color = Color(0xFFD0D3D6), fontSize = 11.sp)
                    }
                    Text(
                        "CameraX Recorder manages microphone routing, manual gain, and wind noise suppression internally. Live mute/unmute is available while recording.",
                        color = Tokens.Muted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            // ================= MONITORING & COLOR =================
            CollapsibleSection(
                title = "Monitoring and color",
                summary = activeLutName ?: guide.label,
                expanded = secMonitoring,
                onToggle = { secMonitoring = !secMonitoring },
            ) {
                SettingsRow("Grid", guide.label, hasChevron = true) { toggle("grid") }
                ExpandedChoices(expandedRow == "grid") {
                    CompositionGuide.entries.forEach { g ->
                        ChoiceText(g.label, guide == g) {
                            onGuide(g)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow(
                    label = "Zebra and peaking",
                    value = buildString {
                        if (monitorConfig.zebraEnabled) append("$zebraPct%") else append("Off")
                        if (monitorConfig.focusPeakingEnabled) append(" · Peak")
                    },
                    hasChevron = true,
                ) { toggle("zebra") }
                ExpandedInfo(expandedRow == "zebra") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceText(if (monitorConfig.zebraEnabled) "Zebra On" else "Zebra Off", monitorConfig.zebraEnabled) {
                            onUpdateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
                        }
                        ChoiceText(if (monitorConfig.focusPeakingEnabled) "Peaking On" else "Peaking Off", monitorConfig.focusPeakingEnabled) {
                            onUpdateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
                        }
                    }
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(85 to 217, 90 to 230, 95 to 242, 100 to 254).forEach { (pct, thresh) ->
                            ChoiceText("$pct%", monitorConfig.zebraThreshold == thresh) {
                                onUpdateMonitoring(monitorConfig.copy(zebraEnabled = true, zebraThreshold = thresh))
                            }
                        }
                    }
                }

                SettingsRow("Histogram", if (monitorConfig.histogramEnabled) "On" else "Off") {
                    onUpdateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
                }
                SettingsRow("Waveform", if (monitorConfig.waveformEnabled) "On" else "Off") {
                    onUpdateMonitoring(monitorConfig.copy(waveformEnabled = !monitorConfig.waveformEnabled))
                }
                SettingsRow("RGB parade", if (paradeEnabled) "On" else "Off") {
                    onScopes(!paradeEnabled, vectorscopeEnabled)
                }
                SettingsRow("Vectorscope", if (vectorscopeEnabled) "On" else "Off") {
                    onScopes(paradeEnabled, !vectorscopeEnabled)
                }
                SettingsRow("False color", if (monitorConfig.falseColorEnabled) "On" else "Off") {
                    onUpdateMonitoring(monitorConfig.copy(falseColorEnabled = !monitorConfig.falseColorEnabled))
                }
                SettingsRow("Level indicator", if (levelEnabled) "On" else "Off") {
                    onLevel(!levelEnabled)
                }

                // Synced 3D LUT manager with starter pack + delete button for custom LUTs
                SettingsRow("LUT preview", activeLutName ?: "Off", hasChevron = true) { toggle("lut") }
                ExpandedInfo(expandedRow == "lut") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceText("Import .cube", false) { importLut.launch(arrayOf("*/*")) }
                        ChoiceText("Off", activeLutFile == null) {
                            controller.setLut(null, null)
                        }
                        if (activeLutFile != null) {
                            ChoiceText(if (bakeIntoVideo) "Bake: On" else "Preview only", bakeIntoVideo) {
                                val nextBake = !bakeIntoVideo
                                val file = activeLutFile!!
                                val loaded = controller.lutLibrary.loadSaved(file)
                                if (loaded is LutParseResult.Success) {
                                    controller.setLut(loaded.lut.copy(bakeIntoRecording = nextBake), file)
                                }
                            }
                            val entry = lutEntries.firstOrNull { it.fileName == activeLutFile }
                            if (entry != null && !entry.isBuiltIn) {
                                ChoiceText("Delete", false, color = Tokens.Record) {
                                    if (controller.lutLibrary.deleteSaved(entry.fileName)) {
                                        controller.setLut(null, null)
                                        lutEntries = controller.lutLibrary.listEntries()
                                        lutStatus = "Deleted ${entry.title}"
                                    }
                                }
                            }
                        }
                    }
                    if (lutEntries.isNotEmpty()) {
                        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            lutEntries.forEach { entry ->
                                ChoiceText(entry.title, activeLutFile == entry.fileName) {
                                    when (val res = controller.lutLibrary.loadSaved(entry.fileName)) {
                                        is LutParseResult.Success -> {
                                            controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo), entry.fileName)
                                            lutStatus = "${if (entry.isBuiltIn) "Starter" else "Custom"}: ${res.lut.title}"
                                        }
                                        is LutParseResult.Error -> lutStatus = res.message
                                    }
                                }
                            }
                        }
                    }
                    lutStatus?.let { Text(it, color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
                }
            }

            // ================= PHOTO AND STORAGE =================
            CollapsibleSection(
                title = "Photo and storage",
                summary = "${pCfg.aspectRatio.label} · ${pCfg.format.label}",
                expanded = secPhoto,
                onToggle = { secPhoto = !secPhoto },
            ) {
                SettingsRow("Aspect ratio", pCfg.aspectRatio.label, hasChevron = true) { toggle("aspect") }
                ExpandedChoices(expandedRow == "aspect") {
                    PhotoAspectRatio.entries.forEach { ar ->
                        ChoiceText(ar.label, pCfg.aspectRatio == ar, !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(aspectRatio = ar))
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("Self-timer", pCfg.timer.label, hasChevron = true) { toggle("timer") }
                ExpandedChoices(expandedRow == "timer") {
                    PhotoTimer.entries.forEach { t ->
                        ChoiceText(t.label, pCfg.timer == t, !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(timer = t))
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("Burst count", "${pCfg.burst.count}x", hasChevron = true) { toggle("burst") }
                ExpandedChoices(expandedRow == "burst") {
                    listOf(1, 3, 5, 10).forEach { count ->
                        ChoiceText("${count}x", pCfg.burst.count == count, !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(burst = pCfg.burst.copy(count = count)))
                            expandedRow = null
                        }
                    }
                }

                val supportedPhotoHdr = remember(lensCaps) { PhotoHdrMode.supportedModes(lensCaps) }
                SettingsRow("Photo HDR", photoHdrMode.label, hasChevron = true) { toggle("photohdr") }
                ExpandedInfo(expandedRow == "photohdr") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        supportedPhotoHdr.forEach { mode ->
                            ChoiceText(mode.label, photoHdrMode == mode, !uiState.busy) {
                                controller.setPhotoHdrMode(mode)
                                expandedRow = null
                            }
                        }
                    }
                    Text(
                        "Ultra HDR: ${if (lensCaps?.supportsUltraHdr == true) "Yes" else "No"} · Device HDR: ${if (lensCaps?.supportsExtensionHdr == true) "Yes" else "No"} · Device Bokeh: ${if (lensCaps?.supportsExtensionBokeh == true) "Yes" else "No"}",
                        color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                }

                val faceCfg by controller.faceTrackingConfig.collectAsState()
                val nrMode by controller.manualControls.noiseReductionMode.collectAsState()
                val edgeMode by controller.manualControls.edgeMode.collectAsState()
                val enhancePreset by controller.enhancePreset.collectAsState()
                val enhanceCfg by controller.enhanceConfig.collectAsState()
                val availableNr = remember(lensCaps) {
                    buildList {
                        add(NoiseReductionSetting.AUTO)
                        addAll(lensCaps?.noiseReductionModes.orEmpty().sortedBy { it.ordinal })
                    }
                }
                val availableEdge = remember(lensCaps) {
                    buildList {
                        add(EdgeModeSetting.AUTO)
                        addAll(lensCaps?.edgeModes.orEmpty().sortedBy { it.ordinal })
                    }
                }
                val hasFullFace = lensCaps?.faceDetectModes?.contains(FaceDetectMode.FULL) == true
                val hasAnyFace = (lensCaps?.maxFaceCount ?: 0) > 0 &&
                    (lensCaps?.faceDetectModes?.any { it != FaceDetectMode.OFF } == true)

                SettingsRow(
                    label = "Face & eye detection",
                    value = when {
                        !hasAnyFace -> "Unavailable"
                        faceCfg.enabled && hasFullFace -> "Eyes (${lensCaps?.maxFaceCount})"
                        faceCfg.enabled -> "Faces (${lensCaps?.maxFaceCount})"
                        else -> "Off"
                    },
                    valueColor = if (hasAnyFace) Tokens.Accent else Tokens.Muted,
                    hasChevron = hasAnyFace,
                ) { if (hasAnyFace) toggle("face") }
                ExpandedInfo(expandedRow == "face") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceText(if (faceCfg.enabled) "Tracking On" else "Tracking Off", faceCfg.enabled) {
                            controller.setFaceTrackingConfig(faceCfg.copy(enabled = !faceCfg.enabled))
                        }
                        ChoiceText(if (faceCfg.eyeAfEnabled) "Eye AF On" else "Eye AF Off", faceCfg.eyeAfEnabled, enabled = faceCfg.enabled) {
                            controller.setFaceTrackingConfig(faceCfg.copy(eyeAfEnabled = !faceCfg.eyeAfEnabled))
                        }
                        ChoiceText(if (faceCfg.linkBlurToFace) "Blur Lock On" else "Blur Lock Off", faceCfg.linkBlurToFace, enabled = faceCfg.enabled) {
                            controller.setFaceTrackingConfig(faceCfg.copy(linkBlurToFace = !faceCfg.linkBlurToFace))
                        }
                    }
                }

                SettingsRow("ISP noise reduction", nrMode.label, hasChevron = availableNr.size > 1) {
                    if (availableNr.size > 1) toggle("nr")
                }
                ExpandedChoices(expandedRow == "nr") {
                    availableNr.forEach { m ->
                        ChoiceText(m.label, nrMode == m) {
                            controller.manualControls.setNoiseReductionMode(m)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("ISP sharpening (edge)", edgeMode.label, hasChevron = availableEdge.size > 1) {
                    if (availableEdge.size > 1) toggle("edge")
                }
                ExpandedChoices(expandedRow == "edge") {
                    availableEdge.forEach { m ->
                        ChoiceText(m.label, edgeMode == m) {
                            controller.manualControls.setEdgeMode(m)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("After-capture enhance", if (enhanceCfg.isActive) enhancePreset.label else "Off", hasChevron = true) {
                    toggle("enhance")
                }
                ExpandedInfo(expandedRow == "enhance") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EnhancePreset.entries.forEach { p ->
                            ChoiceText(p.label, enhancePreset == p) { controller.setEnhancePreset(p) }
                        }
                    }
                    SliderSetting("Denoise", enhanceCfg.denoise) { controller.setEnhanceConfig(enhanceCfg.copy(denoise = it)) }
                    SliderSetting("Sharpen", enhanceCfg.sharpen) { controller.setEnhanceConfig(enhanceCfg.copy(sharpen = it)) }
                    SliderSetting("Clarity", enhanceCfg.clarity) { controller.setEnhanceConfig(enhanceCfg.copy(clarity = it)) }
                    SliderSetting("Contrast (Live GPU)", enhanceCfg.contrast) { controller.setEnhanceConfig(enhanceCfg.copy(contrast = it)) }
                    SliderSetting("Vibrance (Live GPU)", enhanceCfg.vibrance) { controller.setEnhanceConfig(enhanceCfg.copy(vibrance = it)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceText(if (enhanceCfg.microToneBalance) "Tone Balance On" else "Tone Balance Off", enhanceCfg.microToneBalance) {
                            controller.setEnhanceConfig(enhanceCfg.copy(microToneBalance = !enhanceCfg.microToneBalance))
                        }
                        ChoiceText(if (enhanceCfg.faceAware) "Face-Aware On" else "Face-Aware Off", enhanceCfg.faceAware) {
                            controller.setEnhanceConfig(enhanceCfg.copy(faceAware = !enhanceCfg.faceAware))
                        }
                    }
                }

                val stackEnabled by controller.multiFrameStackEnabled.collectAsState()
                val supportedFormats = remember(lensCaps) {
                    buildList {
                        add(PhotoFormat.JPEG)
                        if (lensCaps?.raw?.supported == true) add(PhotoFormat.RAW_DNG)
                        if (lensCaps?.raw?.supportsRawPlusJpeg == true) add(PhotoFormat.RAW_PLUS_JPEG)
                    }
                }

                SettingsRow(
                    label = "Multi-frame stack",
                    value = if (stackEnabled) "3-Frame Stack" else "Off",
                    valueColor = if (pCfg.format == PhotoFormat.JPEG) Tokens.Accent else Tokens.Muted,
                ) {
                    if (!uiState.busy && pCfg.format == PhotoFormat.JPEG) {
                        controller.setMultiFrameStackEnabled(!stackEnabled)
                    }
                }

                SettingsRow(
                    label = "RAW / DNG",
                    value = when {
                        pCfg.format != PhotoFormat.JPEG -> pCfg.format.label
                        lensCaps?.raw?.supportsRawPlusJpeg == true -> "RAW+JPEG ready"
                        lensCaps?.raw?.supported == true -> "DNG ready"
                        else -> "Unavailable"
                    },
                    valueColor = if (lensCaps?.raw?.supported == true) Tokens.Accent else Tokens.Muted,
                    hasChevron = supportedFormats.size > 1,
                ) { toggle("raw") }
                ExpandedInfo(expandedRow == "raw") {
                    if (supportedFormats.size > 1) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            supportedFormats.forEach { fmt ->
                                ChoiceText(fmt.label, pCfg.format == fmt, enabled = !uiState.busy) {
                                    controller.updatePhotoConfig(pCfg.copy(format = fmt))
                                    expandedRow = null
                                }
                            }
                        }
                    }
                    Text(lensCaps?.raw?.note ?: "CameraX 1.5 RAW/DNG requires sensor RAW capability.", color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }

                SettingsRow("Mirror front photo", if (pCfg.mirrorFrontCamera) "On" else "Off") {
                    if (!uiState.busy) controller.updatePhotoConfig(pCfg.copy(mirrorFrontCamera = !pCfg.mirrorFrontCamera))
                }

                SettingsRow(
                    label = "File name",
                    value = if (useSlateNaming) "Slate (${slate.reel}_S${slate.scene}_T%02d)".format(slate.take) else "Date and time",
                    hasChevron = true,
                ) { toggle("filename") }
                ExpandedInfo(expandedRow == "filename") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceText("Date and time", !useSlateNaming) { onUseSlateNaming(false) }
                        ChoiceText("Slate naming", useSlateNaming) { onUseSlateNaming(true) }
                        ChoiceText("Take +1", false) { controller.incrementTake() }
                    }
                    Text("Current slate: ${slate.project}_${slate.reel}_S${slate.scene}_T%03d".format(slate.take), color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }

                SettingsRow(
                    label = "Storage",
                    value = volumes.firstOrNull()?.freeBytes?.let { "%.1f GB free".format(it / 1e9) } ?: "Unknown",
                    hasChevron = true,
                ) { toggle("storage") }
                ExpandedInfo(expandedRow == "storage") {
                    volumes.forEach { v ->
                        Text("${v.label}: ${v.freeBytes?.let { "%.1f GB free".format(it / 1e9) } ?: "?"}${if (v.isRemovable) " (Removable)" else ""}", color = Color(0xFFD0D3D6), fontSize = 11.sp)
                    }
                }
            }

            // ================= WORKFLOW & CONTROLS =================
            CollapsibleSection(
                title = "Workflow and controls",
                summary = if (simpleHud) "Simple HUD" else "Pro HUD",
                expanded = secWorkflow,
                onToggle = { secWorkflow = !secWorkflow },
            ) {
                SettingsRow("HUD mode", if (simpleHud) "Simple (Auto)" else "Pro (Full)") {
                    controller.setSimpleHud(!simpleHud)
                }
                SettingsRow("Haptic feedback", if (hapticsEnabled) "On" else "Off") {
                    controller.setHapticsEnabled(!hapticsEnabled)
                }
                SettingsRow("Orientation lock", oriLock.label, hasChevron = true) { toggle("ori") }
                ExpandedChoices(expandedRow == "ori") {
                    OrientationLockMode.entries.forEach { m ->
                        ChoiceText(m.label, oriLock == m) {
                            controller.setOrientationLock(m)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow(
                    label = "Volume buttons",
                    value = volAction.name.lowercase().replace("_", " ").replaceFirstChar { it.uppercase() },
                    hasChevron = true,
                ) { toggle("vol") }
                ExpandedChoices(expandedRow == "vol") {
                    VolumeButtonAction.entries.forEach { a ->
                        ChoiceText(a.name.lowercase().replace("_", " ").replaceFirstChar { it.uppercase() }, volAction == a) {
                            controller.setVolumeButtonAction(a)
                            expandedRow = null
                        }
                    }
                }

                SettingsRow("Timecode", "${tcRate.label} · ${if (tcMode == TimecodeMode.FREE_RUN) "Free" else "Rec"}", hasChevron = true) {
                    toggle("tc")
                }
                ExpandedInfo(expandedRow == "tc") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceText("Record run", tcMode == TimecodeMode.RECORD_RUN) {
                            tcMode = TimecodeMode.RECORD_RUN
                            controller.timecodeGenerator.mode = tcMode
                        }
                        ChoiceText("Free run", tcMode == TimecodeMode.FREE_RUN) {
                            tcMode = TimecodeMode.FREE_RUN
                            controller.timecodeGenerator.mode = tcMode
                        }
                    }
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TimecodeRate.entries.forEach { rate ->
                            ChoiceText(rate.label, tcRate == rate) {
                                tcRate = rate
                                controller.timecodeGenerator.rate = rate
                            }
                        }
                    }
                }

                // Atomic shooting presets (single camera rebind!) + delete button for custom presets
                SettingsRow("Shooting presets", "${(RecordingPresets.defaults + savedProfiles).size} saved", hasChevron = true) {
                    toggle("presets")
                }
                ExpandedInfo(expandedRow == "presets") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecordingPresets.defaults.forEach { p ->
                            ChoiceText(p.name, false) { controller.applyProfile(p) }
                        }
                    }
                    if (savedProfiles.isNotEmpty()) {
                        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            savedProfiles.forEach { p ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ChoiceText(p.name, false) { controller.applyProfile(p) }
                                    ChoiceText("×", false, color = Tokens.Record) {
                                        controller.profileRepository.delete(p.name)
                                        savedProfiles.removeAll { it.name == p.name }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(top = 6.dp)) {
                        ChoiceText("Save current as preset", false) {
                            val name = "Custom ${savedProfiles.size + 1}"
                            val profile = CameraProfile(name, uiState.mode, vCfg, pCfg, colorProfile, guide)
                            controller.profileRepository.save(profile)
                            savedProfiles.add(profile)
                        }
                    }
                }

                SettingsRow(
                    label = "External HDMI display",
                    value = if (displays.isEmpty()) "None" else displays.first().name,
                    valueColor = if (displays.isEmpty()) Tokens.Muted else Tokens.Accent,
                    onClick = {},
                )

                SettingsRow(
                    label = "LAN remote control",
                    value = if (remoteRunning) "On (:${LanRemoteServer.DEFAULT_PORT})" else "Off",
                    valueColor = if (remoteRunning) Tokens.Good else Tokens.Muted,
                    hasChevron = true,
                ) { toggle("remote") }
                ExpandedInfo(expandedRow == "remote") {
                    val ip = remember(remoteRunning) { controller.getLocalIpAddress() ?: "No LAN IP" }
                    OutlinedTextField(
                        value = remoteToken,
                        onValueChange = { if (it.length <= 24) remoteToken = it.trim() },
                        label = { Text("Session token", fontSize = 11.sp, color = Tokens.Muted) },
                        singleLine = true,
                        enabled = !remoteRunning,
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = Color.White),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Tokens.Accent,
                            unfocusedBorderColor = DividerColor,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChoiceText(if (remoteRunning) "Stop server" else "Start server", remoteRunning) {
                            if (remoteRunning) {
                                controller.stopRemoteServer()
                                remoteRunning = false
                                remoteStatus = "Stopped"
                            } else {
                                val res = controller.startRemoteServer(remoteToken)
                                remoteRunning = res.isSuccess
                                remoteStatus = if (res.isSuccess) "$ip:${LanRemoteServer.DEFAULT_PORT} · Token $remoteToken" else res.exceptionOrNull()?.message
                            }
                        }
                    }
                    remoteStatus?.let { Text(it, color = Tokens.Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
                }
            }

            // ================= DIAGNOSTICS =================
            CollapsibleSection(
                title = "System and diagnostics",
                summary = "$thermal · ${battery.percent ?: "?"}%",
                expanded = secDiagnostics,
                onToggle = { secDiagnostics = !secDiagnostics },
            ) {
                SettingsRow(
                    label = "Thermal / Battery",
                    value = "$thermal · ${battery.percent ?: "?"}%${if (battery.charging) " +" else ""}",
                    valueColor = if (thermal == ThermalLevel.SEVERE || thermal == ThermalLevel.CRITICAL) Tokens.Record else Tokens.Muted,
                    onClick = {},
                )
                SettingsRow("Hardware diagnostics", if (showDiagnostics) "Hide" else "Show", hasChevron = true) {
                    showDiagnostics = !showDiagnostics
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChoiceText("Copy", false) {
                        diagStatus = if (controller.copyDiagnosticsToClipboard(ctx)) "Copied to clipboard" else "Copy failed"
                    }
                    ChoiceText("Share", false) {
                        diagStatus = if (controller.shareDiagnostics(ctx)) "Opened share sheet" else "Share failed"
                    }
                    ChoiceText("Report on GitHub", true) {
                        diagStatus = if (controller.openGitHubDiagnosticIssue(ctx)) "Opened GitHub draft (report copied)" else "Could not open browser"
                    }
                }
                diagStatus?.let { Text(it, color = Tokens.Good, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp)) }
                ExpandedInfo(showDiagnostics) {
                    Text(controller.buildFullDiagnosticBundle(), color = Color(0xFFB8BCC2), fontSize = 10.sp, lineHeight = 14.sp)
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = Color(0xFF16191D),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFD0D3D6),
            title = { Text("Reset all settings?") },
            text = { Text("Restore ProCam photo, video, color, blur, face tracking, monitoring, and HUD preferences to factory defaults. Saved photos and custom LUT files are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    controller.resetAllSettings()
                }) {
                    Text("Reset All", color = Tokens.Record, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel", color = Tokens.Accent)
                }
            },
        )
    }
}

@Composable
private fun AppUpdateCard(
    updater: GitHubUpdateChecker,
    state: UpdateUiState,
    repoInput: String,
    onRepoInput: (String) -> Unit,
    autoCheck: Boolean,
    onToggleAutoCheck: () -> Unit,
    lastCheckedMs: Long?,
    canInstall: Boolean,
    showAdvancedRepo: Boolean,
    onToggleAdvancedRepo: () -> Unit,
    onRequestPermission: () -> Unit,
    onLaunchInstaller: (String) -> Unit,
) {
    val badgeColor = when (state) {
        is UpdateUiState.UpToDate -> Tokens.Good
        is UpdateUiState.Available, is UpdateUiState.ReadyToInstall -> Tokens.Accent
        is UpdateUiState.NeedsInstallPermission -> Tokens.Warn
        is UpdateUiState.Error -> Tokens.Record
        else -> Tokens.Muted
    }
    val badgeText = when (state) {
        UpdateUiState.Idle -> "Ready"
        UpdateUiState.Checking -> "Checking…"
        is UpdateUiState.UpToDate -> "Up to date"
        is UpdateUiState.Available -> "New: ${state.release.tagName}"
        is UpdateUiState.Downloading -> "Downloading ${state.progressPercent}%"
        is UpdateUiState.NeedsInstallPermission -> "Step 1: Allow Installs"
        is UpdateUiState.ReadyToInstall -> "Ready to Install"
        is UpdateUiState.Error -> "Update Issue"
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(CardBg)
            .border(0.8.dp, DividerColor, RoundedCornerShape(10.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header: installed version + live status pill
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column {
                Text(
                    "ProCam v${updater.currentVersionName()}",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Build ${updater.currentVersionCode()} · " + (lastCheckedMs?.let { formatRelativeCheck(it) } ?: "Not checked yet"),
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                )
            }
            Text(
                badgeText,
                color = badgeColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        // State-specific details
        when (state) {
            is UpdateUiState.Available -> {
                Text(
                    "Release ${state.release.tagName} · ${UpdateCheckRules.formatMb(state.release.sizeBytes)}",
                    color = Tokens.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.release.releaseNotes.isNotBlank()) {
                    Text(
                        state.release.releaseNotes,
                        color = Color(0xFFBFC5CC),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            is UpdateUiState.Downloading -> {
                LinearProgressIndicator(
                    progress = { state.progressPercent / 100f },
                    color = Tokens.Accent,
                    trackColor = DividerColor,
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                )
                Text(
                    "Downloading ${state.release.assetName} (${UpdateCheckRules.formatMb(state.release.sizeBytes)})…",
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                )
            }
            is UpdateUiState.NeedsInstallPermission -> {
                Text(
                    state.hint ?: "Update downloaded and verified. Turn on 'Allow from this source' in Android Settings — ProCam will detect it automatically when you return.",
                    color = Tokens.Warn,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            is UpdateUiState.ReadyToInstall -> {
                Text(
                    "Verified ${state.release.tagName} (${state.release.assetName}). Tap below to install.",
                    color = Tokens.Good,
                    fontSize = 12.sp,
                )
            }
            is UpdateUiState.UpToDate -> {
                Text(
                    "You are running the latest published release of ProCam.",
                    color = Color(0xFFBFC5CC),
                    fontSize = 12.sp,
                )
            }
            is UpdateUiState.Error -> {
                Text(state.message, color = Tokens.Record, fontSize = 12.sp, lineHeight = 16.sp)
            }
            else -> Unit
        }

        // Primary Action Button(s)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is UpdateUiState.Checking -> {
                    UpdateActionButton("Checking…", Tokens.Muted, enabled = false, modifier = Modifier.weight(1f)) {}
                }
                is UpdateUiState.Downloading -> {
                    UpdateActionButton("Cancel Download", Tokens.Record, enabled = true, modifier = Modifier.weight(1f)) {
                        updater.cancelDownload()
                    }
                }
                is UpdateUiState.Available -> {
                    UpdateActionButton("Download ${state.release.tagName}", Tokens.Accent, true, Modifier.weight(1f)) {
                        updater.downloadAndInstall(state.release)
                    }
                }
                is UpdateUiState.NeedsInstallPermission -> {
                    UpdateActionButton("Open Install Permission", Tokens.Warn, true, Modifier.weight(1f)) {
                        onRequestPermission()
                    }
                }
                is UpdateUiState.ReadyToInstall -> {
                    UpdateActionButton("Install ${state.release.tagName}", Tokens.Good, true, Modifier.weight(1f)) {
                        onLaunchInstaller(state.apkPath)
                    }
                }
                is UpdateUiState.Error -> {
                    val rel = state.retryRelease
                    UpdateActionButton(if (rel != null) "Retry Download" else "Retry Check", Tokens.Accent, true, Modifier.weight(1f)) {
                        if (rel != null) updater.downloadAndInstall(rel) else updater.checkForUpdates()
                    }
                }
                else -> {
                    UpdateActionButton("Check for Updates", Tokens.Accent, true, Modifier.weight(1f)) {
                        updater.checkForUpdates()
                    }
                }
            }
            if (state is UpdateUiState.Available || state is UpdateUiState.ReadyToInstall || state is UpdateUiState.NeedsInstallPermission) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1A1E24))
                        .clickable { updater.checkForUpdates() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Recheck", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Clean secondary options
        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(
                "Auto-check on launch",
                color = Color(0xFFD0D3D6),
                fontSize = 12.sp,
                modifier = Modifier.clickable(onClick = onToggleAutoCheck),
            )
            Text(
                if (autoCheck) "On" else "Off",
                color = if (autoCheck) Tokens.Accent else Tokens.Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onToggleAutoCheck).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(
                "Install permission",
                color = Tokens.Muted,
                fontSize = 11.sp,
            )
            Text(
                if (canInstall) "Allowed" else "Not allowed yet",
                color = if (canInstall) Tokens.Good else Tokens.Warn,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            if (showAdvancedRepo) "Hide repository source" else "Source: $repoInput (edit)",
            color = Tokens.Muted,
            fontSize = 11.sp,
            modifier = Modifier.clickable(onClick = onToggleAdvancedRepo),
        )
        AnimatedVisibility(visible = showAdvancedRepo) {
            OutlinedTextField(
                value = repoInput,
                onValueChange = onRepoInput,
                label = { Text("GitHub repo (owner/repo)", fontSize = 11.sp, color = Tokens.Muted) },
                placeholder = { Text(UpdateCheckRules.DEFAULT_REPO_SLUG, fontSize = 12.sp, color = Tokens.Muted) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = Color.White),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Tokens.Accent,
                    unfocusedBorderColor = DividerColor,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun UpdateActionButton(
    label: String,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) accent else Color(0xFF1F2329))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (enabled) Color.Black else Tokens.Muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun formatRelativeCheck(timestampMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "Checked just now"
        diffSec < 3600L -> "Checked ${diffSec / 60L}m ago"
        diffSec < 86400L -> "Checked ${diffSec / 3600L}h ago"
        else -> "Checked ${diffSec / 86400L}d ago"
    }
}

@Composable
private fun CollapsibleSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(top = 18.dp, bottom = 8.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Text(title, color = if (expanded) Color.White else Tokens.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(summary, color = Tokens.Muted, fontSize = 11.sp)
                Text(if (expanded) "▾" else "›", color = Tokens.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)
        AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun SettingsRow(
    label: String,
    value: String,
    hasChevron: Boolean = false,
    valueColor: Color = Tokens.Accent,
    onClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 13.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                if (hasChevron) Text("›", color = valueColor, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)
    }
}

@Composable
private fun SliderSetting(label: String, value: Float, onChange: (Float) -> Unit) {
    Text("$label ${(value * 100).roundToInt()}%", color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    Slider(
        value = value,
        onValueChange = onChange,
        colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
    )
}

@Composable
private fun ExpandedChoices(visible: Boolean, content: @Composable RowScope.() -> Unit) {
    AnimatedVisibility(visible = visible) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(ExpandedBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun ExpandedInfo(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(visible = visible) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(ExpandedBg)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            content = content,
        )
    }
}

@Composable
private fun ChoiceText(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    color: Color = Tokens.Accent,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = when {
            !enabled -> Tokens.Muted.copy(alpha = 0.4f)
            selected -> Color.Black
            else -> if (color == Tokens.Record) Tokens.Record else Color.White
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) color else Color(0xFF1C1F23))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    )
}
