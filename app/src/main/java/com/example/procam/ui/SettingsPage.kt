package com.example.procam.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import com.example.procam.camera.*
import kotlin.math.roundToInt

private val DividerColor = Color(0xFF1F2226)
private val ExpandedBg = Color(0xFF0C0E11)

/**
 * Full-screen Blackmagic-style Settings page matching the uploaded reference layout:
 * - Pure black canvas, bold "Settings" title, cyan-blue "Done" action
 * - Muted section headers, clean white row labels, cyan-blue values & chevrons
 * - Every feasible engine option accessible in one scrollable page with zero Apple glass/pills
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
    var expandedRow by remember { mutableStateOf<String?>(null) }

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
    val wind by controller.audioEngine.windNoiseReduction.collectAsState()
    val gain by controller.audioEngine.gainConfig.collectAsState()

    val slate by controller.slateInfo.collectAsState()
    val oriLock by controller.orientationLock.collectAsState()
    val volAction by controller.volumeButtonAction.collectAsState()
    val displays by controller.externalDisplayMonitor.displays.collectAsState()
    val thermal by controller.thermalMonitor.status.collectAsState()
    val volumes = remember { controller.externalStorage.listVolumes() }
    val battery = remember { controller.batteryMonitor.read() }
    val savedProfiles = remember { mutableStateListOf<CameraProfile>().apply { addAll(controller.profileRepository.loadAll()) } }

    var savedLuts by remember { mutableStateOf(controller.lutLibrary.listSavedFiles()) }
    var activeLutName by remember { mutableStateOf<String?>(null) }
    var bakeIntoVideo by remember { mutableStateOf(false) }
    var lutStatus by remember { mutableStateOf<String?>(null) }

    val importLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            when (val res = controller.lutLibrary.importFromUri(uri)) {
                is LutParseResult.Success -> {
                    savedLuts = controller.lutLibrary.listSavedFiles()
                    activeLutName = res.lut.title
                    controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo))
                    lutStatus = "Loaded ${res.lut.title} (${res.lut.size}³)"
                }
                is LutParseResult.Error -> lutStatus = res.message
            }
        }
    }

    val updateState by controller.updater.state.collectAsState()
    val repoSlug by controller.updater.repoSlug.collectAsState()
    val autoCheck by controller.updater.autoCheck.collectAsState()
    var repoInput by remember(repoSlug) { mutableStateOf(repoSlug.ifBlank { "SIMEONREEJENT/procam" }) }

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
        // Header: bold Settings + cyan Done
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Text(
                "Settings",
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Done",
                color = Tokens.Accent,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onClose)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            // ================= VIDEO =================
            SettingsSection("Video")

            SettingsRow(
                label = "Resolution",
                value = uiState.quality?.label ?: "Auto",
                hasChevron = true,
                onClick = { toggle("res") },
            )
            ExpandedChoices(expandedRow == "res") {
                uiState.qualities.forEach { q ->
                    ChoiceText(q.label, q == uiState.quality, enabled = !uiState.busy) {
                        onSetQuality(q)
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "Frame rate",
                value = vCfg.fps?.toString() ?: "Auto",
                hasChevron = supportedFps.isNotEmpty(),
                onClick = { if (supportedFps.isNotEmpty()) toggle("fps") },
            )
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
            SettingsRow(
                label = "Codec",
                value = codecSummary,
                hasChevron = true,
                onClick = { toggle("codec") },
            )
            ExpandedInfo(expandedRow == "codec") {
                codecs.forEach { c ->
                    Text(
                        "${c.codec.label}: ${if (c.supported) "Supported" else "Unavailable"}${if (c.supports10Bit) " · 10-bit" else ""}${c.note?.let { " — $it" } ?: ""}",
                        color = if (c.supported) Color(0xFFD0D3D6) else Tokens.Muted,
                        fontSize = 11.sp,
                    )
                }
            }

            SettingsRow(
                label = "Bitrate preset",
                value = vCfg.bitratePreset.label,
                hasChevron = true,
                onClick = { toggle("bitrate") },
            )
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
                onClick = {
                    if (hasStab && !uiState.busy) {
                        val next = if (vCfg.stabilization == StabilizationMode.OFF) StabilizationMode.STANDARD else StabilizationMode.OFF
                        controller.updateVideoConfig(vCfg.copy(stabilization = next))
                    }
                },
            )

            SettingsRow(
                label = "Color profile",
                value = when (colorProfile) {
                    ColorProfile.SDR_STANDARD -> "SDR"
                    ColorProfile.HDR_HLG10 -> "HLG10"
                    ColorProfile.FLAT_TONE_CURVE -> "Flat"
                },
                hasChevron = supportedProfiles.size > 1,
                onClick = { toggle("color") },
            )
            ExpandedChoices(expandedRow == "color") {
                supportedProfiles.forEach { p ->
                    ChoiceText(p.label, colorProfile == p, !uiState.busy) {
                        controller.setColorProfile(p)
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "Mirror front video",
                value = if (vCfg.mirrorFrontCamera) "On" else "Off",
                onClick = {
                    if (!uiState.busy) controller.updateVideoConfig(vCfg.copy(mirrorFrontCamera = !vCfg.mirrorFrontCamera))
                },
            )

            SettingsRow(
                label = "Open gate",
                value = if (openGate?.supported == true) "${openGate?.openGateVideoSizes?.firstOrNull()}" else "Unsupported",
                valueColor = if (openGate?.supported == true) Tokens.Accent else Tokens.Muted,
                onClick = { toggle("opengate") },
            )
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
                onClick = { toggle("hs") },
            )
            ExpandedInfo(expandedRow == "hs") {
                Text(highSpeed?.note ?: "High-speed sizes detected.", color = Tokens.Muted, fontSize = 11.sp)
            }

            lastMeta?.let { meta ->
                SettingsRow(
                    label = "Last recorded clip",
                    value = "${meta.width}×${meta.height} · ${meta.fps?.let { "%.0f".format(it) } ?: "?"}fps",
                    valueColor = if (lastDiffs.isEmpty()) Tokens.Good else Tokens.Warn,
                    hasChevron = true,
                    onClick = { toggle("lastclip") },
                )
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

            // ================= AUDIO =================
            SettingsSection("Audio")

            SettingsRow(
                label = "Microphone",
                value = routing.activeDevice?.name?.take(16) ?: "Built-in",
                hasChevron = true,
                onClick = { toggle("mic") },
            )
            ExpandedChoices(expandedRow == "mic") {
                ChoiceText("Auto", routing.preferredDeviceId == null) {
                    controller.audioEngine.selectInput(null)
                    expandedRow = null
                }
                routing.availableDevices.forEach { dev ->
                    ChoiceText(dev.name.take(20), routing.preferredDeviceId == dev.id) {
                        controller.audioEngine.selectInput(dev.id)
                        expandedRow = null
                    }
                }
            }
            routing.lastEvent?.let {
                Text(it, color = Tokens.Warn, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
            }

            SettingsRow(
                label = "Level meters",
                value = if (levelMetersEnabled) "On" else "Off",
                onClick = { onLevelMeters(!levelMetersEnabled) },
            )

            SettingsRow(
                label = "Input gain",
                value = "${if (gain.gainDb > 0) "+" else ""}${gain.gainDb.roundToInt()} dB",
                hasChevron = true,
                onClick = { toggle("gain") },
            )
            ExpandedInfo(expandedRow == "gain") {
                Slider(
                    value = gain.gainDb,
                    onValueChange = { controller.audioEngine.setGainDb(it) },
                    valueRange = AudioGainConfig.MIN_DB..AudioGainConfig.MAX_DB,
                    colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
                )
                Text(controller.audioEngine.pipelineCapabilities.customPipelineProposal, color = Tokens.Muted, fontSize = 11.sp)
            }

            SettingsRow(
                label = "Headphones",
                value = if (headphones.connected) headphones.outputType.name.replace("_", " ") else "Not connected",
                valueColor = if (headphones.connected) Tokens.Accent else Tokens.Muted,
                onClick = {},
            )

            SettingsRow(
                label = "Wind noise reduction",
                value = when {
                    !wind.available -> "Unavailable"
                    wind.enabled -> "On"
                    else -> "Off"
                },
                valueColor = if (wind.available) Tokens.Accent else Tokens.Muted,
                onClick = { if (wind.available) controller.audioEngine.setWindNoiseReduction(!wind.enabled) },
            )

            // ================= MONITORING =================
            SettingsSection("Monitoring")

            SettingsRow(
                label = "Grid",
                value = guide.label,
                hasChevron = true,
                onClick = { toggle("grid") },
            )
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
                onClick = { toggle("zebra") },
            )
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

            SettingsRow(
                label = "LUT preview",
                value = activeLutName ?: "Off",
                hasChevron = true,
                onClick = { toggle("lut") },
            )
            ExpandedInfo(expandedRow == "lut") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceText("Import .cube", false) { importLut.launch(arrayOf("*/*")) }
                    ChoiceText("Off", activeLutName == null) {
                        activeLutName = null
                        controller.setLut(null)
                    }
                    ChoiceText(if (bakeIntoVideo) "Bake: On" else "Preview only", bakeIntoVideo) {
                        bakeIntoVideo = !bakeIntoVideo
                        activeLutName?.let { name ->
                            val file = savedLuts.firstOrNull { it.contains(SlateInfo.sanitize(name), ignoreCase = true) }
                            file?.let {
                                val loaded = controller.lutLibrary.loadSaved(it)
                                if (loaded is LutParseResult.Success) {
                                    controller.setLut(loaded.lut.copy(bakeIntoRecording = bakeIntoVideo))
                                }
                            }
                        }
                    }
                }
                if (savedLuts.isNotEmpty()) {
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        savedLuts.forEach { fileName ->
                            val label = fileName.removeSuffix(".cube")
                            ChoiceText(label, activeLutName == label) {
                                when (val res = controller.lutLibrary.loadSaved(fileName)) {
                                    is LutParseResult.Success -> {
                                        activeLutName = label
                                        controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo))
                                        lutStatus = "Loaded ${res.lut.title}"
                                    }
                                    is LutParseResult.Error -> lutStatus = res.message
                                }
                            }
                        }
                    }
                }
                lutStatus?.let { Text(it, color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
            }

            // ================= PHOTO AND STORAGE =================
            SettingsSection("Photo and storage")

            SettingsRow(
                label = "Aspect ratio",
                value = pCfg.aspectRatio.label,
                hasChevron = true,
                onClick = { toggle("aspect") },
            )
            ExpandedChoices(expandedRow == "aspect") {
                PhotoAspectRatio.entries.forEach { ar ->
                    ChoiceText(ar.label, pCfg.aspectRatio == ar, !uiState.busy) {
                        controller.updatePhotoConfig(pCfg.copy(aspectRatio = ar))
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "Self-timer",
                value = pCfg.timer.label,
                hasChevron = true,
                onClick = { toggle("timer") },
            )
            ExpandedChoices(expandedRow == "timer") {
                PhotoTimer.entries.forEach { t ->
                    ChoiceText(t.label, pCfg.timer == t, !uiState.busy) {
                        controller.updatePhotoConfig(pCfg.copy(timer = t))
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "Burst count",
                value = "${pCfg.burst.count}x",
                hasChevron = true,
                onClick = { toggle("burst") },
            )
            ExpandedChoices(expandedRow == "burst") {
                listOf(1, 3, 5, 10).forEach { count ->
                    ChoiceText("${count}x", pCfg.burst.count == count, !uiState.busy) {
                        controller.updatePhotoConfig(pCfg.copy(burst = pCfg.burst.copy(count = count)))
                        expandedRow = null
                    }
                }
            }

            val supportedPhotoHdr = remember(lensCaps) { PhotoHdrMode.supportedModes(lensCaps) }
            SettingsRow(
                label = "Photo HDR",
                value = photoHdrMode.label,
                hasChevron = true,
                onClick = { toggle("photohdr") },
            )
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
                    buildString {
                        append("Ultra HDR: ${if (lensCaps?.supportsUltraHdr == true) "Supported" else "Unavailable"}")
                        append(" · Device HDR: ${if (lensCaps?.supportsExtensionHdr == true) "Supported" else "Unavailable"}")
                        append(" · Device Bokeh: ${if (lensCaps?.supportsExtensionBokeh == true) "Supported" else "Synthetic GPU/CPU"}")
                    },
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp),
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
                onClick = { if (hasAnyFace) toggle("face") },
            )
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
                Text(
                    if (hasFullFace) "Hardware FULL face detect: bounding boxes + eye landmarks."
                    else "Hardware SIMPLE face detect: eye AF targets upper-third eye line.",
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            SettingsRow(
                label = "ISP noise reduction",
                value = nrMode.label,
                hasChevron = availableNr.size > 1,
                onClick = { if (availableNr.size > 1) toggle("nr") },
            )
            ExpandedChoices(expandedRow == "nr") {
                availableNr.forEach { m ->
                    ChoiceText(m.label, nrMode == m) {
                        controller.manualControls.setNoiseReductionMode(m)
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "ISP sharpening (edge)",
                value = edgeMode.label,
                hasChevron = availableEdge.size > 1,
                onClick = { if (availableEdge.size > 1) toggle("edge") },
            )
            ExpandedChoices(expandedRow == "edge") {
                availableEdge.forEach { m ->
                    ChoiceText(m.label, edgeMode == m) {
                        controller.manualControls.setEdgeMode(m)
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "After-capture enhance",
                value = if (enhanceCfg.isActive) enhancePreset.label else "Off",
                hasChevron = true,
                onClick = { toggle("enhance") },
            )
            ExpandedInfo(expandedRow == "enhance") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EnhancePreset.entries.forEach { p ->
                        ChoiceText(p.label, enhancePreset == p) {
                            controller.setEnhancePreset(p)
                        }
                    }
                }
                Text("Denoise ${(enhanceCfg.denoise * 100).roundToInt()}%", color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                Slider(
                    value = enhanceCfg.denoise,
                    onValueChange = { controller.setEnhanceConfig(enhanceCfg.copy(denoise = it)) },
                    colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
                )
                Text("Sharpen ${(enhanceCfg.sharpen * 100).roundToInt()}%", color = Tokens.Muted, fontSize = 11.sp)
                Slider(
                    value = enhanceCfg.sharpen,
                    onValueChange = { controller.setEnhanceConfig(enhanceCfg.copy(sharpen = it)) },
                    colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
                )
                Text("Clarity ${(enhanceCfg.clarity * 100).roundToInt()}%", color = Tokens.Muted, fontSize = 11.sp)
                Slider(
                    value = enhanceCfg.clarity,
                    onValueChange = { controller.setEnhanceConfig(enhanceCfg.copy(clarity = it)) },
                    colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
                )
                Text("Contrast ${(enhanceCfg.contrast * 100).roundToInt()}%", color = Tokens.Muted, fontSize = 11.sp)
                Slider(
                    value = enhanceCfg.contrast,
                    onValueChange = { controller.setEnhanceConfig(enhanceCfg.copy(contrast = it)) },
                    colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
                )
                Text("Vibrance ${(enhanceCfg.vibrance * 100).roundToInt()}%", color = Tokens.Muted, fontSize = 11.sp)
                Slider(
                    value = enhanceCfg.vibrance,
                    onValueChange = { controller.setEnhanceConfig(enhanceCfg.copy(vibrance = it)) },
                    colors = SliderDefaults.colors(thumbColor = Tokens.Accent, activeTrackColor = Tokens.Accent),
                )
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
                onClick = {
                    if (!uiState.busy && pCfg.format == PhotoFormat.JPEG) {
                        controller.setMultiFrameStackEnabled(!stackEnabled)
                    }
                },
            )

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
                onClick = { toggle("raw") },
            )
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
                Text(
                    lensCaps?.raw?.note ?: "CameraX 1.5 RAW/DNG requires sensor RAW capability.",
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            SettingsRow(
                label = "Mirror front photo",
                value = if (pCfg.mirrorFrontCamera) "On" else "Off",
                onClick = {
                    if (!uiState.busy) controller.updatePhotoConfig(pCfg.copy(mirrorFrontCamera = !pCfg.mirrorFrontCamera))
                },
            )

            SettingsRow(
                label = "File name",
                value = if (useSlateNaming) "Slate (${slate.reel}_S${slate.scene}_T%02d)".format(slate.take) else "Date and time",
                hasChevron = true,
                onClick = { toggle("filename") },
            )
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
                onClick = { toggle("storage") },
            )
            ExpandedInfo(expandedRow == "storage") {
                volumes.forEach { v ->
                    Text(
                        "${v.label}: ${v.freeBytes?.let { "%.1f GB free".format(it / 1e9) } ?: "?"}${if (v.isRemovable) " (Removable)" else ""}",
                        color = Color(0xFFD0D3D6), fontSize = 11.sp,
                    )
                }
            }

            // ================= WORKFLOW =================
            SettingsSection("Workflow and controls")

            SettingsRow(
                label = "Orientation lock",
                value = oriLock.label,
                hasChevron = true,
                onClick = { toggle("ori") },
            )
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
                onClick = { toggle("vol") },
            )
            ExpandedChoices(expandedRow == "vol") {
                VolumeButtonAction.entries.forEach { a ->
                    ChoiceText(a.name.lowercase().replace("_", " ").replaceFirstChar { it.uppercase() }, volAction == a) {
                        controller.setVolumeButtonAction(a)
                        expandedRow = null
                    }
                }
            }

            SettingsRow(
                label = "Timecode",
                value = "${tcRate.label} · ${if (tcMode == TimecodeMode.FREE_RUN) "Free" else "Rec"}",
                hasChevron = true,
                onClick = { toggle("tc") },
            )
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

            SettingsRow(
                label = "Shooting presets",
                value = "${(RecordingPresets.defaults + savedProfiles).size} saved",
                hasChevron = true,
                onClick = { toggle("presets") },
            )
            ExpandedInfo(expandedRow == "presets") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (RecordingPresets.defaults + savedProfiles).forEach { p ->
                        ChoiceText(p.name, false) {
                            controller.setMode(p.mode)
                            controller.updateVideoConfig(p.videoConfig)
                            controller.updatePhotoConfig(p.photoConfig)
                            controller.setColorProfile(p.colorProfile)
                            onGuide(p.guide)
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
                onClick = { toggle("remote") },
            )
            ExpandedInfo(expandedRow == "remote") {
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
                            remoteStatus = if (res.isSuccess) "Port ${LanRemoteServer.DEFAULT_PORT} · Token $remoteToken" else res.exceptionOrNull()?.message
                        }
                    }
                }
                remoteStatus?.let { Text(it, color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
            }

            // ================= APP UPDATES =================
            SettingsSection("App updates")

            SettingsRow(
                label = "Installed version",
                value = "v${controller.updater.currentVersionName()} (${controller.updater.currentVersionCode()})",
                valueColor = Tokens.Muted,
                onClick = {},
            )

            OutlinedTextField(
                value = repoInput,
                onValueChange = {
                    repoInput = it
                    controller.updater.setRepoSlug(it)
                },
                label = { Text("GitHub repo", fontSize = 11.sp, color = Tokens.Muted) },
                placeholder = { Text("SIMEONREEJENT/procam", fontSize = 12.sp, color = Tokens.Muted) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = Color.White),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Tokens.Accent,
                    unfocusedBorderColor = DividerColor,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                ),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )

            SettingsRow(
                label = "Auto-check on launch",
                value = if (autoCheck) "On" else "Off",
                onClick = { controller.updater.setAutoCheck(!autoCheck) },
            )

            SettingsRow(
                label = "Check for updates",
                value = when (updateState) {
                    is UpdateUiState.Checking -> "Checking…"
                    is UpdateUiState.Downloading -> "${(updateState as UpdateUiState.Downloading).progressPercent}%"
                    is UpdateUiState.Available -> "Update ${(updateState as UpdateUiState.Available).release.tagName}"
                    is UpdateUiState.UpToDate -> "Up to date"
                    is UpdateUiState.ReadyToInstall -> "Tap to install"
                    is UpdateUiState.NeedsInstallPermission -> "Allow installs"
                    is UpdateUiState.Error -> "Retry"
                    UpdateUiState.Idle -> "Check now"
                },
                valueColor = when (updateState) {
                    is UpdateUiState.Error -> Tokens.Record
                    is UpdateUiState.UpToDate -> Tokens.Good
                    else -> Tokens.Accent
                },
                hasChevron = true,
                onClick = {
                    if (controller.updater.repoSlug.value.isBlank()) {
                        controller.updater.setRepoSlug(repoInput)
                    }
                    when (val st = updateState) {
                        is UpdateUiState.Available -> controller.updater.downloadAndInstall(st.release)
                        is UpdateUiState.NeedsInstallPermission -> controller.updater.openInstallPermissionSettings(ctx)
                        is UpdateUiState.ReadyToInstall -> controller.updater.launchInstaller(ctx, st.apkPath)
                        is UpdateUiState.Checking, is UpdateUiState.Downloading -> Unit
                        else -> controller.updater.checkForUpdates()
                    }
                },
            )
            when (val st = updateState) {
                is UpdateUiState.Downloading -> LinearProgressIndicator(
                    progress = { st.progressPercent / 100f },
                    color = Tokens.Accent,
                    trackColor = DividerColor,
                    modifier = Modifier.fillMaxWidth().height(3.dp).padding(vertical = 2.dp),
                )
                is UpdateUiState.Error -> Text(st.message, color = Tokens.Record, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                is UpdateUiState.Available -> Text(
                    "Release ${st.release.tagName} (${"%.1f MB".format(st.release.sizeBytes / 1_048_576.0)}) — tap above to download & install.",
                    color = Tokens.Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
                )
                is UpdateUiState.NeedsInstallPermission -> Text(
                    "Allow 'Install unknown apps' for ProCam, then tap here again.",
                    color = Tokens.Warn, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
                )
                else -> Unit
            }

            // ================= DIAGNOSTICS =================
            SettingsSection("System and diagnostics")

            SettingsRow(
                label = "Thermal / Battery",
                value = "$thermal · ${battery.percent ?: "?"}%${if (battery.charging) " +" else ""}",
                valueColor = if (thermal == ThermalLevel.SEVERE || thermal == ThermalLevel.CRITICAL) Tokens.Record else Tokens.Muted,
                onClick = {},
            )

            SettingsRow(
                label = "Hardware diagnostics",
                value = if (showDiagnostics) "Hide" else "Show",
                hasChevron = true,
                onClick = { showDiagnostics = !showDiagnostics },
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChoiceText("Copy", false) {
                    diagStatus = if (controller.copyDiagnosticsToClipboard(ctx)) "Copied to clipboard" else "Copy failed"
                }
                ChoiceText("Share", false) {
                    diagStatus = if (controller.shareDiagnostics(ctx)) "Opened share sheet" else "Share failed"
                }
                ChoiceText("Report on GitHub", true) {
                    diagStatus = if (controller.openGitHubDiagnosticIssue(ctx)) "Opened GitHub draft (full report copied)" else "Could not open browser"
                }
            }
            diagStatus?.let { Text(it, color = Tokens.Good, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp)) }
            ExpandedInfo(showDiagnostics) {
                Text(
                    controller.buildFullDiagnosticBundle(),
                    color = Color(0xFFB8BCC2),
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(
        text = title,
        color = Tokens.Muted,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
    )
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
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = value,
                    color = valueColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                if (hasChevron) {
                    Text("›", color = valueColor, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = DividerColor)
    }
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
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = when {
            !enabled -> Tokens.Muted.copy(alpha = 0.4f)
            selected -> Color.Black
            else -> Color.White
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Tokens.Accent else Color(0xFF1C1F23))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    )
}
