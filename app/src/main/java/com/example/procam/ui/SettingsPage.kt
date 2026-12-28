package com.example.procam.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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

private val SettingsCardBg = Color(0xFF11151B)
private val SettingsCardBorder = Color(0xFF232934)
private val SettingsInsetBg = Color(0xFF0A0D11)
private val SettingsInsetBorder = Color(0xFF1B2029)
private val SettingsDivider = Color(0xFF1B2028)
private val SettingsTrayBg = Color(0xFF131820)

/**
 * Grouped-card Settings page with clear visual hierarchy:
 * - Each category lives in an elevated rounded card with a tinted vector icon badge, bold title,
 *   live summary subtitle, and smoothly rotating chevron.
 * - Expanded child rows sit inside a recessed darker container using distinct Switch controls
 *   for toggles, pill selectors for pickers, and muted labels for read-only diagnostics.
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

    var secUpdates by remember { mutableStateOf(true) }
    var secVideo by remember { mutableStateOf(false) }
    var secAudio by remember { mutableStateOf(false) }
    var secMonitoring by remember { mutableStateOf(false) }
    var secPhoto by remember { mutableStateOf(false) }
    var secWorkflow by remember { mutableStateOf(false) }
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
            .padding(horizontal = 16.dp),
    ) {
        // Header
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp, start = 4.dp, end = 4.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Column {
                Text("Settings", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Tap a category card to expand", color = Tokens.Muted, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFF1A1614))
                        .border(0.6.dp, Tokens.Warn.copy(alpha = 0.35f), RoundedCornerShape(9.dp))
                        .clickable { showResetDialog = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text("Reset", color = Tokens.Warn, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Tokens.Accent)
                        .clickable(onClick = onClose)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text("Done", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ================= APP UPDATES =================
            SettingsCategoryCard(
                title = "App updates",
                subtitle = when (val st = updateState) {
                    is UpdateUiState.Available -> "Update ${st.release.tagName} available"
                    is UpdateUiState.Downloading -> "Downloading ${st.progressPercent}%"
                    is UpdateUiState.NeedsInstallPermission -> "Permission needed to finish install"
                    is UpdateUiState.ReadyToInstall -> "Ready to install ${st.release.tagName}"
                    is UpdateUiState.UpToDate -> "Up to date · v${controller.updater.currentVersionName()}"
                    is UpdateUiState.Checking -> "Checking GitHub releases…"
                    is UpdateUiState.Error -> "Could not complete update check"
                    UpdateUiState.Idle -> "Installed v${controller.updater.currentVersionName()} (build ${controller.updater.currentVersionCode()})"
                },
                accent = when (updateState) {
                    is UpdateUiState.NeedsInstallPermission -> Tokens.Warn
                    is UpdateUiState.Error -> Tokens.Record
                    is UpdateUiState.UpToDate -> Tokens.Good
                    else -> Tokens.Accent
                },
                icon = { ProUpdateIcon(it, size = 16.dp) },
                expanded = secUpdates,
                onToggle = { secUpdates = !secUpdates },
                useInsetWrapper = false,
            ) {
                AppUpdateCardContent(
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
            SettingsCategoryCard(
                title = "Video",
                subtitle = "${uiState.quality?.label ?: "Auto"} · ${vCfg.fps?.let { "$it fps" } ?: "Auto fps"} · ${colorProfile.label}",
                accent = Color(0xFF47B5FF),
                icon = { ProVideoIcon(it, size = 16.dp) },
                expanded = secVideo,
                onToggle = { secVideo = !secVideo },
            ) {
                PickerRow("Resolution", uiState.quality?.label ?: "Auto", expandedRow == "res") { toggle("res") }
                OptionTray(expandedRow == "res") {
                    uiState.qualities.forEach { q ->
                        ChoiceChip(q.label, q == uiState.quality, enabled = !uiState.busy) {
                            onSetQuality(q)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                PickerRow("Frame rate", vCfg.fps?.let { "$it fps" } ?: "Auto", expandedRow == "fps", enabled = supportedFps.isNotEmpty()) {
                    toggle("fps")
                }
                OptionTray(expandedRow == "fps") {
                    ChoiceChip("Auto", vCfg.fps == null, !uiState.busy) {
                        controller.updateVideoConfig(vCfg.copy(fps = null))
                        expandedRow = null
                    }
                    supportedFps.forEach { fps ->
                        ChoiceChip("$fps fps", vCfg.fps == fps, !uiState.busy) {
                            controller.updateVideoConfig(vCfg.copy(fps = fps))
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                val codecSummary = codecs.firstOrNull { it.codec == VideoCodec.HEVC && it.supported }?.let { "HEVC (Auto)" } ?: "Auto"
                PickerRow("Codec info", codecSummary, expandedRow == "codec") { toggle("codec") }
                InfoTray(expandedRow == "codec") {
                    codecs.forEach { c ->
                        Text(
                            "${c.codec.label}: ${if (c.supported) "Supported" else "Unavailable"}${if (c.supports10Bit) " · 10-bit" else ""}${c.note?.let { " — $it" } ?: ""}",
                            color = if (c.supported) Color(0xFFD0D3D6) else Tokens.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
                InsetDivider()

                PickerRow("Bitrate preset", vCfg.bitratePreset.label, expandedRow == "bitrate") { toggle("bitrate") }
                OptionTray(expandedRow == "bitrate") {
                    VideoBitratePreset.entries.forEach { preset ->
                        ChoiceChip(preset.label, vCfg.bitratePreset == preset, !uiState.busy) {
                            controller.updateVideoConfig(vCfg.copy(bitratePreset = preset))
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                SettingsSwitchRow(
                    label = "Stabilization",
                    subtitle = if (hasStab) "Electronic / optical video stabilization" else "Unavailable on this lens",
                    checked = hasStab && vCfg.stabilization != StabilizationMode.OFF,
                    enabled = hasStab && !uiState.busy,
                ) { on ->
                    controller.updateVideoConfig(
                        vCfg.copy(stabilization = if (on) StabilizationMode.STANDARD else StabilizationMode.OFF)
                    )
                }
                InsetDivider()

                PickerRow(
                    "Color profile",
                    when (colorProfile) {
                        ColorProfile.SDR_STANDARD -> "SDR"
                        ColorProfile.HDR_HLG10 -> "HLG10"
                        ColorProfile.FLAT_TONE_CURVE -> "Flat"
                    },
                    expandedRow == "color",
                    enabled = supportedProfiles.size > 1,
                ) { toggle("color") }
                OptionTray(expandedRow == "color") {
                    supportedProfiles.forEach { p ->
                        ChoiceChip(p.label, colorProfile == p, !uiState.busy) {
                            controller.setColorProfile(p)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                SettingsSwitchRow(
                    label = "Mirror front video",
                    checked = vCfg.mirrorFrontCamera,
                    enabled = !uiState.busy,
                ) { on ->
                    controller.updateVideoConfig(vCfg.copy(mirrorFrontCamera = on))
                }
                InsetDivider()

                InfoRow("Open gate", if (openGate?.supported == true) "${openGate?.openGateVideoSizes?.firstOrNull()}" else "Unsupported")
                InsetDivider()
                InfoRow("Slow motion (Camera2)", if (highSpeed?.supported == true) "${highSpeed?.sizes?.size} sizes" else "Unsupported")

                lastMeta?.let { meta ->
                    InsetDivider()
                    PickerRow(
                        "Last recorded clip",
                        "${meta.width}×${meta.height} · ${meta.fps?.let { "%.0f".format(it) } ?: "?"}fps",
                        expandedRow == "lastclip",
                    ) { toggle("lastclip") }
                    InfoTray(expandedRow == "lastclip") {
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
            SettingsCategoryCard(
                title = "Audio",
                subtitle = "${if (vCfg.audioEnabled) "Audio On" else "Muted"} · ${if (headphones.connected) "Headphones" else "Speaker"}",
                accent = Color(0xFF34C759),
                icon = { ProAudioIcon(it, muted = !vCfg.audioEnabled, size = 16.dp) },
                expanded = secAudio,
                onToggle = { secAudio = !secAudio },
            ) {
                SettingsSwitchRow(
                    label = "Record audio",
                    subtitle = "Include microphone track in videos",
                    checked = vCfg.audioEnabled,
                ) { on ->
                    controller.updateVideoConfig(vCfg.copy(audioEnabled = on))
                }
                InsetDivider()
                SettingsSwitchRow(
                    label = "Level meters (Video)",
                    subtitle = "Show dual audio bars in Video mode",
                    checked = levelMetersEnabled,
                ) { onLevelMeters(it) }
                InsetDivider()
                InfoRow(
                    "Headphones",
                    if (headphones.connected) headphones.outputType.name.replace("_", " ") else "Not connected",
                    valueColor = if (headphones.connected) Tokens.Good else Tokens.Muted,
                )
                InsetDivider()
                PickerRow("Detected microphones", "${routing.availableDevices.size.coerceAtLeast(1)}", expandedRow == "mics") {
                    toggle("mics")
                }
                InfoTray(expandedRow == "mics") {
                    routing.availableDevices.forEach { d ->
                        Text("• ${d.name} (${d.type})", color = Color(0xFFD0D3D6), fontSize = 11.sp)
                    }
                    Text(
                        "CameraX Recorder manages microphone routing, manual gain, and wind noise suppression internally. Live mute/unmute is available while recording.",
                        color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            // ================= MONITORING & COLOR =================
            SettingsCategoryCard(
                title = "Monitoring and color",
                subtitle = activeLutName ?: guide.label,
                accent = Color(0xFFBF5AF2),
                icon = { ProPaletteIcon(it, size = 16.dp) },
                expanded = secMonitoring,
                onToggle = { secMonitoring = !secMonitoring },
            ) {
                PickerRow("Grid & guides", guide.label, expandedRow == "grid") { toggle("grid") }
                OptionTray(expandedRow == "grid") {
                    CompositionGuide.entries.forEach { g ->
                        ChoiceChip(g.label, guide == g) {
                            onGuide(g)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()
                PickerRow(
                    "Zebra threshold",
                    if (monitorConfig.zebraEnabled) "$zebraPct%" else "Off",
                    expandedRow == "zebra",
                ) { toggle("zebra") }
                OptionTray(expandedRow == "zebra") {
                    ChoiceChip("Off", !monitorConfig.zebraEnabled) {
                        onUpdateMonitoring(monitorConfig.copy(zebraEnabled = false))
                    }
                    listOf(85 to 217, 90 to 230, 95 to 242, 100 to 254).forEach { (pct, thresh) ->
                        ChoiceChip("$pct%", monitorConfig.zebraEnabled && monitorConfig.zebraThreshold == thresh) {
                            onUpdateMonitoring(monitorConfig.copy(zebraEnabled = true, zebraThreshold = thresh))
                        }
                    }
                }
                InsetDivider()
                SettingsSwitchRow("Focus peaking", checked = monitorConfig.focusPeakingEnabled) {
                    onUpdateMonitoring(monitorConfig.copy(focusPeakingEnabled = it))
                }
                InsetDivider()
                SettingsSwitchRow("Histogram", checked = monitorConfig.histogramEnabled) {
                    onUpdateMonitoring(monitorConfig.copy(histogramEnabled = it))
                }
                InsetDivider()
                SettingsSwitchRow("Waveform", checked = monitorConfig.waveformEnabled) {
                    onUpdateMonitoring(monitorConfig.copy(waveformEnabled = it))
                }
                InsetDivider()
                SettingsSwitchRow("RGB parade", checked = paradeEnabled) {
                    onScopes(it, vectorscopeEnabled)
                }
                InsetDivider()
                SettingsSwitchRow("Vectorscope", checked = vectorscopeEnabled) {
                    onScopes(paradeEnabled, it)
                }
                InsetDivider()
                SettingsSwitchRow("False color", checked = monitorConfig.falseColorEnabled) {
                    onUpdateMonitoring(monitorConfig.copy(falseColorEnabled = it))
                }
                InsetDivider()
                SettingsSwitchRow("Horizon level", checked = levelEnabled) { onLevel(it) }
                InsetDivider()

                PickerRow("3D LUT library", activeLutName ?: "Off", expandedRow == "lut") { toggle("lut") }
                InfoTray(expandedRow == "lut") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("Import .cube", false) { importLut.launch(arrayOf("*/*")) }
                        ChoiceChip("Off", activeLutFile == null) { controller.setLut(null, null) }
                        if (activeLutFile != null) {
                            ChoiceChip(if (bakeIntoVideo) "Bake: On" else "Preview only", bakeIntoVideo) {
                                val nextBake = !bakeIntoVideo
                                val file = activeLutFile!!
                                val loaded = controller.lutLibrary.loadSaved(file)
                                if (loaded is LutParseResult.Success) {
                                    controller.setLut(loaded.lut.copy(bakeIntoRecording = nextBake), file)
                                }
                            }
                            val entry = lutEntries.firstOrNull { it.fileName == activeLutFile }
                            if (entry != null && !entry.isBuiltIn) {
                                ChoiceChip("Delete", false, accent = Tokens.Record) {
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
                        Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            lutEntries.forEach { entry ->
                                ChoiceChip(entry.title, activeLutFile == entry.fileName) {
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
                    lutStatus?.let { Text(it, color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
                }
            }

            // ================= PHOTO & STORAGE =================
            SettingsCategoryCard(
                title = "Photo and storage",
                subtitle = "${pCfg.aspectRatio.label} · ${pCfg.format.label} · ${photoHdrMode.label}",
                accent = Color(0xFFFF9F0A),
                icon = { ProPhotoIcon(it, size = 16.dp) },
                expanded = secPhoto,
                onToggle = { secPhoto = !secPhoto },
            ) {
                PickerRow("Aspect ratio", pCfg.aspectRatio.label, expandedRow == "aspect") { toggle("aspect") }
                OptionTray(expandedRow == "aspect") {
                    PhotoAspectRatio.entries.forEach { ar ->
                        ChoiceChip(ar.label, pCfg.aspectRatio == ar, !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(aspectRatio = ar))
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                PickerRow("Self-timer", pCfg.timer.label, expandedRow == "timer") { toggle("timer") }
                OptionTray(expandedRow == "timer") {
                    PhotoTimer.entries.forEach { t ->
                        ChoiceChip(t.label, pCfg.timer == t, !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(timer = t))
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                PickerRow("Burst count", "${pCfg.burst.count}x", expandedRow == "burst") { toggle("burst") }
                OptionTray(expandedRow == "burst") {
                    listOf(1, 3, 5, 10).forEach { count ->
                        ChoiceChip("${count}x", pCfg.burst.count == count, !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(burst = pCfg.burst.copy(count = count)))
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                val supportedPhotoHdr = remember(lensCaps) { PhotoHdrMode.supportedModes(lensCaps) }
                PickerRow("Photo HDR", photoHdrMode.label, expandedRow == "photohdr") { toggle("photohdr") }
                InfoTray(expandedRow == "photohdr") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        supportedPhotoHdr.forEach { mode ->
                            ChoiceChip(mode.label, photoHdrMode == mode, !uiState.busy) {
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
                InsetDivider()

                val stackEnabled by controller.multiFrameStackEnabled.collectAsState()
                SettingsSwitchRow(
                    label = "Multi-frame stack (3x)",
                    subtitle = if (pCfg.format == PhotoFormat.JPEG) "Cleaner shadows via 3-shot merge" else "Available in JPEG mode only",
                    checked = stackEnabled && pCfg.format == PhotoFormat.JPEG,
                    enabled = !uiState.busy && pCfg.format == PhotoFormat.JPEG,
                ) { controller.setMultiFrameStackEnabled(it) }
                InsetDivider()

                val supportedFormats = remember(lensCaps) {
                    buildList {
                        add(PhotoFormat.JPEG)
                        if (lensCaps?.raw?.supported == true) add(PhotoFormat.RAW_DNG)
                        if (lensCaps?.raw?.supportsRawPlusJpeg == true) add(PhotoFormat.RAW_PLUS_JPEG)
                    }
                }
                PickerRow("Capture format (RAW)", pCfg.format.label, expandedRow == "raw", enabled = supportedFormats.size > 1) {
                    toggle("raw")
                }
                OptionTray(expandedRow == "raw") {
                    supportedFormats.forEach { fmt ->
                        ChoiceChip(fmt.label, pCfg.format == fmt, enabled = !uiState.busy) {
                            controller.updatePhotoConfig(pCfg.copy(format = fmt))
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                val faceCfg by controller.faceTrackingConfig.collectAsState()
                val hasAnyFace = (lensCaps?.maxFaceCount ?: 0) > 0 &&
                    (lensCaps?.faceDetectModes?.any { it != FaceDetectMode.OFF } == true)
                SettingsSwitchRow(
                    label = "Face & eye tracking",
                    subtitle = if (hasAnyFace) "Auto-tracks eyes & portrait blur" else "Unavailable on this lens",
                    checked = faceCfg.enabled && hasAnyFace,
                    enabled = hasAnyFace,
                ) { on ->
                    controller.setFaceTrackingConfig(faceCfg.copy(enabled = on, eyeAfEnabled = if (on) true else faceCfg.eyeAfEnabled))
                }
                InsetDivider()

                val nrMode by controller.manualControls.noiseReductionMode.collectAsState()
                val edgeMode by controller.manualControls.edgeMode.collectAsState()
                val availableNr = remember(lensCaps) { listOf(NoiseReductionSetting.AUTO) + lensCaps?.noiseReductionModes.orEmpty().sortedBy { it.ordinal } }
                val availableEdge = remember(lensCaps) { listOf(EdgeModeSetting.AUTO) + lensCaps?.edgeModes.orEmpty().sortedBy { it.ordinal } }
                PickerRow("ISP noise reduction", nrMode.label, expandedRow == "nr", enabled = availableNr.size > 1) { toggle("nr") }
                OptionTray(expandedRow == "nr") {
                    availableNr.forEach { m ->
                        ChoiceChip(m.label, nrMode == m) {
                            controller.manualControls.setNoiseReductionMode(m)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()
                PickerRow("ISP sharpening (edge)", edgeMode.label, expandedRow == "edge", enabled = availableEdge.size > 1) { toggle("edge") }
                OptionTray(expandedRow == "edge") {
                    availableEdge.forEach { m ->
                        ChoiceChip(m.label, edgeMode == m) {
                            controller.manualControls.setEdgeMode(m)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()

                val enhancePreset by controller.enhancePreset.collectAsState()
                val enhanceCfg by controller.enhanceConfig.collectAsState()
                PickerRow("Color & enhance", if (enhanceCfg.isActive) enhancePreset.label else "Off", expandedRow == "enhance") {
                    toggle("enhance")
                }
                InfoTray(expandedRow == "enhance") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EnhancePreset.entries.forEach { p ->
                            ChoiceChip(p.label, enhancePreset == p) { controller.setEnhancePreset(p) }
                        }
                    }
                    SliderSetting("Contrast (Live GPU)", enhanceCfg.contrast) { controller.setEnhanceConfig(enhanceCfg.copy(contrast = it)) }
                    SliderSetting("Vibrance (Live GPU)", enhanceCfg.vibrance) { controller.setEnhanceConfig(enhanceCfg.copy(vibrance = it)) }
                    SliderSetting("Denoise", enhanceCfg.denoise) { controller.setEnhanceConfig(enhanceCfg.copy(denoise = it)) }
                    SliderSetting("Sharpen", enhanceCfg.sharpen) { controller.setEnhanceConfig(enhanceCfg.copy(sharpen = it)) }
                    SliderSetting("Clarity", enhanceCfg.clarity) { controller.setEnhanceConfig(enhanceCfg.copy(clarity = it)) }
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("Tone Balance", enhanceCfg.microToneBalance) {
                            controller.setEnhanceConfig(enhanceCfg.copy(microToneBalance = !enhanceCfg.microToneBalance))
                        }
                        ChoiceChip("Face-Aware", enhanceCfg.faceAware) {
                            controller.setEnhanceConfig(enhanceCfg.copy(faceAware = !enhanceCfg.faceAware))
                        }
                    }
                }
                InsetDivider()

                SettingsSwitchRow("Mirror front photo", checked = pCfg.mirrorFrontCamera, enabled = !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(mirrorFrontCamera = it))
                }
                InsetDivider()

                PickerRow(
                    "File naming",
                    if (useSlateNaming) "Slate" else "Date & time",
                    expandedRow == "filename",
                ) { toggle("filename") }
                InfoTray(expandedRow == "filename") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("Date & time", !useSlateNaming) { onUseSlateNaming(false) }
                        ChoiceChip("Slate naming", useSlateNaming) { onUseSlateNaming(true) }
                        ChoiceChip("Take +1", false) { controller.incrementTake() }
                    }
                    Text("Current: ${slate.project}_${slate.reel}_S${slate.scene}_T%03d".format(slate.take), color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }
                InsetDivider()
                InfoRow("Storage free", volumes.firstOrNull()?.freeBytes?.let { "%.1f GB".format(it / 1e9) } ?: "Unknown")
            }

            // ================= WORKFLOW & CONTROLS =================
            SettingsCategoryCard(
                title = "Workflow and controls",
                subtitle = "${if (simpleHud) "Simple" else "Pro"} HUD · Haptics ${if (hapticsEnabled) "On" else "Off"}",
                accent = Color(0xFF64D2FF),
                icon = { ProToolsIcon(it, size = 16.dp) },
                expanded = secWorkflow,
                onToggle = { secWorkflow = !secWorkflow },
            ) {
                SettingsSwitchRow(
                    label = "Simple HUD mode",
                    subtitle = "Hide manual Shutter / ISO / WB & audio meters",
                    checked = simpleHud,
                ) { controller.setSimpleHud(it) }
                InsetDivider()
                SettingsSwitchRow(
                    label = "Haptic feedback",
                    subtitle = "Subtle taps on shutter, toggles & focus lock",
                    checked = hapticsEnabled,
                ) { controller.setHapticsEnabled(it) }
                InsetDivider()
                PickerRow("Orientation lock", oriLock.label, expandedRow == "ori") { toggle("ori") }
                OptionTray(expandedRow == "ori") {
                    OrientationLockMode.entries.forEach { m ->
                        ChoiceChip(m.label, oriLock == m) {
                            controller.setOrientationLock(m)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()
                PickerRow(
                    "Volume buttons",
                    volAction.name.lowercase().replace("_", " ").replaceFirstChar { it.uppercase() },
                    expandedRow == "vol",
                ) { toggle("vol") }
                OptionTray(expandedRow == "vol") {
                    VolumeButtonAction.entries.forEach { a ->
                        ChoiceChip(a.name.lowercase().replace("_", " ").replaceFirstChar { it.uppercase() }, volAction == a) {
                            controller.setVolumeButtonAction(a)
                            expandedRow = null
                        }
                    }
                }
                InsetDivider()
                PickerRow("Timecode", "${tcRate.label} · ${if (tcMode == TimecodeMode.FREE_RUN) "Free" else "Rec"}", expandedRow == "tc") {
                    toggle("tc")
                }
                InfoTray(expandedRow == "tc") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("Record run", tcMode == TimecodeMode.RECORD_RUN) {
                            tcMode = TimecodeMode.RECORD_RUN
                            controller.timecodeGenerator.mode = tcMode
                        }
                        ChoiceChip("Free run", tcMode == TimecodeMode.FREE_RUN) {
                            tcMode = TimecodeMode.FREE_RUN
                            controller.timecodeGenerator.mode = tcMode
                        }
                    }
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TimecodeRate.entries.forEach { rate ->
                            ChoiceChip(rate.label, tcRate == rate) {
                                tcRate = rate
                                controller.timecodeGenerator.rate = rate
                            }
                        }
                    }
                }
                InsetDivider()
                PickerRow("Shooting presets", "${(RecordingPresets.defaults + savedProfiles).size} saved", expandedRow == "presets") {
                    toggle("presets")
                }
                InfoTray(expandedRow == "presets") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecordingPresets.defaults.forEach { p ->
                            ChoiceChip(p.name, false) { controller.applyProfile(p) }
                        }
                    }
                    if (savedProfiles.isNotEmpty()) {
                        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            savedProfiles.forEach { p ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ChoiceChip(p.name, false) { controller.applyProfile(p) }
                                    ChoiceChip("×", false, accent = Tokens.Record) {
                                        controller.profileRepository.delete(p.name)
                                        savedProfiles.removeAll { it.name == p.name }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(top = 8.dp)) {
                        ChoiceChip("Save current as preset", false) {
                            val name = "Custom ${savedProfiles.size + 1}"
                            val profile = CameraProfile(name, uiState.mode, vCfg, pCfg, colorProfile, guide)
                            controller.profileRepository.save(profile)
                            savedProfiles.add(profile)
                        }
                    }
                }
                InsetDivider()
                InfoRow("External HDMI display", if (displays.isEmpty()) "None" else displays.first().name)
                InsetDivider()
                PickerRow("LAN remote control", if (remoteRunning) "On" else "Off", expandedRow == "remote") {
                    toggle("remote")
                }
                InfoTray(expandedRow == "remote") {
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
                            unfocusedBorderColor = SettingsCardBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                    ChoiceChip(if (remoteRunning) "Stop server" else "Start server", remoteRunning) {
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
                    remoteStatus?.let { Text(it, color = Tokens.Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
                }
            }

            // ================= DIAGNOSTICS =================
            SettingsCategoryCard(
                title = "System and diagnostics",
                subtitle = "$thermal · ${battery.percent ?: "?"}%${if (battery.charging) " charging" else ""}",
                accent = Color(0xFF8E8E93),
                icon = { ProDiagIcon(it, size = 16.dp) },
                expanded = secDiagnostics,
                onToggle = { secDiagnostics = !secDiagnostics },
            ) {
                InfoRow(
                    "Thermal / Battery",
                    "$thermal · ${battery.percent ?: "?"}%${if (battery.charging) " +" else ""}",
                    valueColor = if (thermal == ThermalLevel.SEVERE || thermal == ThermalLevel.CRITICAL) Tokens.Record else Tokens.Muted,
                )
                InsetDivider()
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChoiceChip("Copy", false) {
                        diagStatus = if (controller.copyDiagnosticsToClipboard(ctx)) "Copied to clipboard" else "Copy failed"
                    }
                    ChoiceChip("Share", false) {
                        diagStatus = if (controller.shareDiagnostics(ctx)) "Opened share sheet" else "Share failed"
                    }
                    ChoiceChip("Report on GitHub", true) {
                        diagStatus = if (controller.openGitHubDiagnosticIssue(ctx)) "Opened GitHub draft (report copied)" else "Could not open browser"
                    }
                    ChoiceChip(if (showDiagnostics) "Hide log" else "View log", showDiagnostics) {
                        showDiagnostics = !showDiagnostics
                    }
                }
                diagStatus?.let {
                    Text(it, color = Tokens.Good, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp))
                }
                InfoTray(showDiagnostics) {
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

/**
 * Distinct grouped Settings Category Card with circular tinted vector icon badge, bold title,
 * concise live summary subtitle, smoothly rotating chevron, and recessed child inset container.
 */
@Composable
private fun SettingsCategoryCard(
    title: String,
    subtitle: String,
    accent: Color,
    icon: @Composable (Color) -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    useInsetWrapper: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(180),
        label = "settingsChevron",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SettingsCardBg)
            .border(0.9.dp, if (expanded) accent.copy(alpha = 0.42f) else SettingsCardBorder, RoundedCornerShape(16.dp)),
    ) {
        // Distinct Category Header
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .border(0.6.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                icon(accent)
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = Tokens.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (expanded) accent.copy(alpha = 0.16f) else Color(0xFF1A1F27)),
                contentAlignment = Alignment.Center,
            ) {
                ProChevronIcon(
                    color = if (expanded) accent else Color(0xFF9AA1AC),
                    size = 13.dp,
                    modifier = Modifier.graphicsLayer { rotationZ = chevronRot },
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            if (useInsetWrapper) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SettingsInsetBg)
                        .border(0.6.dp, SettingsInsetBorder, RoundedCornerShape(12.dp)),
                    content = content,
                )
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun InsetDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = SettingsDivider,
        modifier = Modifier.padding(horizontal = 12.dp),
    )
}

@Composable
private fun SettingsSwitchRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = if (enabled) Color(0xFFE6EAF0) else Tokens.Muted.copy(alpha = 0.5f), fontSize = 14.sp, fontWeight = FontWeight.Normal)
            if (subtitle != null) {
                Text(subtitle, color = Tokens.Muted, fontSize = 11.sp, lineHeight = 14.sp)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onCheckedChange else null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Tokens.Accent,
                uncheckedThumbColor = Color(0xFFD0D4DA),
                uncheckedTrackColor = Color(0xFF232934),
                uncheckedBorderColor = Color(0xFF343C4A),
            ),
            modifier = Modifier.graphicsLayer { scaleX = 0.88f; scaleY = 0.88f },
        )
    }
}

@Composable
private fun PickerRow(
    label: String,
    value: String,
    expanded: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val rot by animateFloatAsState(if (expanded) 90f else 0f, tween(150), label = "rowArrow")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (enabled) Color(0xFFE6EAF0) else Tokens.Muted.copy(alpha = 0.5f),
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (expanded) Tokens.Accent.copy(alpha = 0.16f) else Color(0xFF151920))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = value,
                color = if (enabled) Tokens.Accent else Tokens.Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (enabled) {
                ProChevronIcon(Tokens.Accent, size = 11.dp, modifier = Modifier.graphicsLayer { rotationZ = rot })
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = Tokens.Muted) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Text(label, color = Color(0xFFBFC5CE), fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 10.dp))
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun OptionTray(visible: Boolean, content: @Composable RowScope.() -> Unit) {
    AnimatedVisibility(visible = visible) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(SettingsTrayBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun InfoTray(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(visible = visible) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(SettingsTrayBg)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            content = content,
        )
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    accent: Color = Tokens.Accent,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = when {
            !enabled -> Tokens.Muted.copy(alpha = 0.4f)
            selected -> Color.Black
            accent == Tokens.Record -> Tokens.Record
            else -> Color.White
        },
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent else Color(0xFF1D222B))
            .border(0.6.dp, if (selected) accent else Color(0xFF2B3240), RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    )
}

@Composable
private fun SliderSetting(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label, color = Color(0xFFD0D4DA), fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text("${(value * 100).roundToInt()}%", color = Tokens.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
    Slider(
        value = value,
        onValueChange = onChange,
        colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent, inactiveTrackColor = Color(0xFF262D38)),
        modifier = Modifier.height(28.dp),
    )
}

@Composable
private fun AppUpdateCardContent(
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
        is UpdateUiState.Downloading -> "${state.progressPercent}%"
        is UpdateUiState.NeedsInstallPermission -> "Allow Installs"
        is UpdateUiState.ReadyToInstall -> "Ready to Install"
        is UpdateUiState.Error -> "Issue"
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SettingsInsetBg)
            .border(0.6.dp, SettingsInsetBorder, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column {
                Text("v${updater.currentVersionName()} (build ${updater.currentVersionCode()})", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(lastCheckedMs?.let { formatRelativeCheck(it) } ?: "Not checked yet", color = Tokens.Muted, fontSize = 11.sp)
            }
            Text(
                badgeText,
                color = badgeColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        when (state) {
            is UpdateUiState.Available -> {
                Text("${state.release.tagName} · ${UpdateCheckRules.formatMb(state.release.sizeBytes)}", color = Tokens.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (state.release.releaseNotes.isNotBlank()) {
                    Text(state.release.releaseNotes, color = Color(0xFFBFC5CC), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
                }
            }
            is UpdateUiState.Downloading -> {
                LinearProgressIndicator(
                    progress = { state.progressPercent / 100f },
                    color = Tokens.Accent,
                    trackColor = SettingsCardBorder,
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                )
                Text("Downloading ${state.release.assetName} (${UpdateCheckRules.formatMb(state.release.sizeBytes)})…", color = Tokens.Muted, fontSize = 11.sp)
            }
            is UpdateUiState.NeedsInstallPermission -> {
                Text(
                    state.hint ?: "Update verified. Turn on 'Allow from this source' in Android Settings — ProCam will detect it automatically when you return.",
                    color = Tokens.Warn, fontSize = 11.sp, lineHeight = 15.sp,
                )
            }
            is UpdateUiState.ReadyToInstall -> {
                Text("Verified ${state.release.tagName} (${state.release.assetName}). Ready to install.", color = Tokens.Good, fontSize = 12.sp)
            }
            is UpdateUiState.UpToDate -> {
                Text("You're on the latest published release.", color = Color(0xFFBFC5CC), fontSize = 12.sp)
            }
            is UpdateUiState.Error -> {
                Text(state.message, color = Tokens.Record, fontSize = 11.sp, lineHeight = 15.sp)
            }
            else -> Unit
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is UpdateUiState.Checking -> UpdateActionButton("Checking…", Tokens.Muted, false, Modifier.weight(1f)) {}
                is UpdateUiState.Downloading -> UpdateActionButton("Cancel Download", Tokens.Record, true, Modifier.weight(1f)) { updater.cancelDownload() }
                is UpdateUiState.Available -> UpdateActionButton("Download ${state.release.tagName}", Tokens.Accent, true, Modifier.weight(1f)) { updater.downloadAndInstall(state.release) }
                is UpdateUiState.NeedsInstallPermission -> UpdateActionButton("Open Install Permission", Tokens.Warn, true, Modifier.weight(1f)) { onRequestPermission() }
                is UpdateUiState.ReadyToInstall -> UpdateActionButton("Install ${state.release.tagName}", Tokens.Good, true, Modifier.weight(1f)) { onLaunchInstaller(state.apkPath) }
                is UpdateUiState.Error -> {
                    val rel = state.retryRelease
                    UpdateActionButton(if (rel != null) "Retry Download" else "Retry Check", Tokens.Accent, true, Modifier.weight(1f)) {
                        if (rel != null) updater.downloadAndInstall(rel) else updater.checkForUpdates()
                    }
                }
                else -> UpdateActionButton("Check for Updates", Tokens.Accent, true, Modifier.weight(1f)) { updater.checkForUpdates() }
            }
            if (state is UpdateUiState.Available || state is UpdateUiState.ReadyToInstall || state is UpdateUiState.NeedsInstallPermission) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1A1F27))
                        .clickable { updater.checkForUpdates() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Recheck", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        InsetDivider()
        SettingsSwitchRow(
            label = "Auto-check on launch",
            checked = autoCheck,
        ) { if (it != autoCheck) onToggleAutoCheck() }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Install permission", color = Tokens.Muted, fontSize = 11.sp)
            Text(
                if (canInstall) "Allowed" else "Not allowed yet",
                color = if (canInstall) Tokens.Good else Tokens.Warn,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            if (showAdvancedRepo) "Hide repository source" else "Source: $repoInput (edit)",
            color = Tokens.Muted,
            fontSize = 11.sp,
            modifier = Modifier.clickable(onClick = onToggleAdvancedRepo).padding(horizontal = 12.dp, vertical = 2.dp),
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
                    unfocusedBorderColor = SettingsCardBorder,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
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
