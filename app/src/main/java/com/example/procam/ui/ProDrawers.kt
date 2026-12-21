package com.example.procam.ui

import android.content.Intent
import android.net.Uri
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.procam.camera.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class ActiveDrawer {
    NONE, EXPOSURE, WB, FOCUS, VIDEO, PHOTO, COLOR, MONITOR, AUDIO, SETTINGS, MEDIA
}

@Composable
fun ProChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    accent: Color = Tokens.Accent,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.2f) else Tokens.ChipBg)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) accent else Tokens.BorderSubtle,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> Tokens.Muted.copy(alpha = 0.45f)
                selected -> accent
                else -> Color.White
            },
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontFamily = Tokens.Mono,
            maxLines = 1,
        )
    }
}

@Composable
fun DrawerSurface(
    title: String,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Tokens.PanelBg)
            .border(0.5.dp, Tokens.BorderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(title.uppercase(), color = Tokens.Muted, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Done",
                color = Tokens.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(onClick = onClose).padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        content()
    }
}

@Composable
fun ExposureDrawer(
    uiState: CameraUiState,
    controller: CameraXController,
    onSetExposure: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val m by controller.manualControls.state.collectAsState()
    val vCfg by controller.activeVideoConfig.collectAsState()
    val meteredIso by controller.manualControls.lastMeteredIso.collectAsState()
    val meteredShutter by controller.manualControls.lastMeteredShutterNs.collectAsState()
    val fps = (vCfg.fps ?: 30).toFloat()

    DrawerSurface("Exposure · ISO / Shutter", onClose) {
        // Mode chips
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("AUTO", !m.isManualExposureActive) { controller.manualControls.setExposureAllAuto() }
            if (m.supportsAeLock) {
                ProChip("AE LOCK", m.aeLocked, enabled = !m.isManualExposureActive) {
                    controller.manualControls.setAeLock(!m.aeLocked)
                }
            }
            if (m.isManualExposureActive && m.shutterNs.value != null) {
                val angle = ShutterMath.shutterAngleDegrees(m.shutterNs.value!!, fps)
                if (angle != null) {
                    Text(
                        "${angle.roundToInt()}° @ ${fps.toInt()}fps",
                        color = Tokens.Accent,
                        fontSize = 11.sp,
                        fontFamily = Tokens.Mono,
                        modifier = Modifier.align(Alignment.CenterVertically).padding(start = 4.dp),
                    )
                }
            }
        }

        // EV compensation when in Auto
        if (!m.isManualExposureActive && uiState.exposureRange.first < uiState.exposureRange.last) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("EV ${if (uiState.exposure > 0) "+" else ""}${uiState.exposure}", Modifier.width(64.dp), fontFamily = Tokens.Mono, fontSize = 12.sp)
                Slider(
                    value = uiState.exposure.toFloat(),
                    onValueChange = { val r = it.roundToInt(); if (r != uiState.exposure) onSetExposure(r) },
                    enabled = uiState.status == Status.READY,
                    valueRange = uiState.exposureRange.first.toFloat()..uiState.exposureRange.last.toFloat(),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ISO control
        val isoRange = m.isoRange
        if (m.iso.available && isoRange != null) {
            val activeIso = m.iso.value ?: meteredIso ?: isoRange.min
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ISO $activeIso", Modifier.width(74.dp), fontFamily = Tokens.Mono, fontSize = 12.sp, color = if (m.iso.mode == ControlMode.MANUAL) Tokens.Accent else Color.White)
                Slider(
                    value = activeIso.coerceIn(isoRange.min, isoRange.max).toFloat(),
                    onValueChange = { controller.manualControls.setIsoManual(it.roundToInt()) },
                    valueRange = isoRange.min.toFloat()..isoRange.max.toFloat(),
                    modifier = Modifier.weight(1f),
                )
                ProChip("A", m.iso.mode == ControlMode.AUTO) { controller.manualControls.setIsoAuto() }
            }
        } else {
            Text("Manual ISO unavailable on this lens", color = Tokens.Muted, fontSize = 11.sp)
        }

        // Shutter speed + angle presets
        val shutterRange = m.shutterRangeNs
        if (m.shutterNs.available && shutterRange != null) {
            val activeNs = m.shutterNs.value ?: meteredShutter ?: 16_666_667L
            val logMin = kotlin.math.ln(shutterRange.minNs.coerceAtLeast(1L).toDouble()).toFloat()
            val logMax = kotlin.math.ln(shutterRange.maxNs.coerceAtLeast(2L).toDouble()).toFloat()
            val logVal = kotlin.math.ln(activeNs.coerceIn(shutterRange.minNs, shutterRange.maxNs).toDouble()).toFloat()

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SS ${ShutterMath.formatShutterSpeed(activeNs)}", Modifier.width(74.dp), fontFamily = Tokens.Mono, fontSize = 12.sp, color = if (m.shutterNs.mode == ControlMode.MANUAL) Tokens.Accent else Color.White)
                Slider(
                    value = logVal,
                    onValueChange = {
                        val ns = kotlin.math.exp(it.toDouble()).toLong().coerceIn(shutterRange.minNs, shutterRange.maxNs)
                        controller.manualControls.setShutterManual(ns)
                    },
                    valueRange = logMin..logMax,
                    modifier = Modifier.weight(1f),
                )
                ProChip("A", m.shutterNs.mode == ControlMode.AUTO) { controller.manualControls.setShutterAuto() }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ShutterAnglePreset.entries.forEach { preset ->
                    ProChip(preset.label, false) { controller.manualControls.setShutterAngle(preset, fps) }
                }
            }
        }
    }
}

@Composable
fun WhiteBalanceDrawer(controller: CameraXController, onClose: () -> Unit) {
    val m by controller.manualControls.state.collectAsState()
    val kelvin by controller.manualControls.manualKelvin.collectAsState()
    val tint by controller.manualControls.tint.collectAsState()
    val currentWb = m.whiteBalanceMode.value ?: WhiteBalanceMode.AUTO

    DrawerSurface("White Balance · Kelvin & Tint", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (m.supportsAwbLock) {
                ProChip("AWB LOCK", m.awbLocked, enabled = m.whiteBalanceMode.mode == ControlMode.AUTO) {
                    controller.manualControls.setAwbLock(!m.awbLocked)
                }
            }
            m.supportedWbModes.forEach { mode ->
                val short = when (mode) {
                    WhiteBalanceMode.AUTO -> "AUTO"
                    WhiteBalanceMode.DAYLIGHT -> "DAY"
                    WhiteBalanceMode.CLOUDY_DAYLIGHT -> "CLOUDY"
                    WhiteBalanceMode.INCANDESCENT -> "TUNG"
                    WhiteBalanceMode.FLUORESCENT -> "FLUOR"
                    WhiteBalanceMode.WARM_FLUORESCENT -> "W.FLR"
                    WhiteBalanceMode.SHADE -> "SHADE"
                    WhiteBalanceMode.TWILIGHT -> "TWIL"
                    WhiteBalanceMode.MANUAL_KELVIN -> "MANUAL"
                }
                ProChip(short, currentWb == mode) { controller.manualControls.setWhiteBalanceMode(mode) }
            }
        }
        if (WhiteBalanceMode.MANUAL_KELVIN in m.supportedWbModes) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${kelvin}K", Modifier.width(64.dp), fontFamily = Tokens.Mono, fontSize = 12.sp, color = if (currentWb == WhiteBalanceMode.MANUAL_KELVIN) Tokens.Accent else Color.White)
                Slider(
                    value = kelvin.toFloat(),
                    onValueChange = { controller.manualControls.setWhiteBalanceKelvinAndTint(it.roundToInt(), tint) },
                    valueRange = WhiteBalanceKelvinMath.MIN_KELVIN.toFloat()..WhiteBalanceKelvinMath.MAX_KELVIN.toFloat(),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("T ${tint.roundToInt()}", Modifier.width(64.dp), fontFamily = Tokens.Mono, fontSize = 12.sp)
                Slider(
                    value = tint,
                    onValueChange = { controller.manualControls.setWhiteBalanceKelvinAndTint(kelvin, it) },
                    valueRange = WhiteBalanceKelvinMath.MIN_TINT..WhiteBalanceKelvinMath.MAX_TINT,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun FocusDrawer(controller: CameraXController, onClose: () -> Unit) {
    val m by controller.manualControls.state.collectAsState()
    val afLocked by controller.manualControls.afLocked.collectAsState()
    val range = m.focusRangeDiopters
    var markA by remember { mutableStateOf(controller.manualControls.focusPull.markA) }
    var markB by remember { mutableStateOf(controller.manualControls.focusPull.markB) }
    var currentDist by remember(m.focusDistanceDiopters.value) { mutableStateOf(m.focusDistanceDiopters.value ?: 0f) }

    // Smooth focus pull ticker on Android frame clock only while pulling.
    LaunchedEffect(Unit) {
        while (true) {
            if (controller.manualControls.focusPull.pulling) {
                val d = controller.manualControls.focusPull.sample(android.os.SystemClock.elapsedRealtime())
                currentDist = d
                controller.manualControls.setManualFocus(d)
                kotlinx.coroutines.delay(16)
            } else {
                kotlinx.coroutines.delay(100)
            }
        }
    }

    DrawerSurface("Focus & Pull", onClose) {
        if (!m.focusDistanceDiopters.available || range == null) {
            Text("Manual focus unavailable on this lens", color = Tokens.Muted, fontSize = 12.sp)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProChip("AF", m.focusDistanceDiopters.mode == ControlMode.AUTO && !afLocked) { controller.manualControls.setAutoFocus() }
                ProChip("AF LOCK", afLocked) { controller.manualControls.setAfLock(!afLocked, currentDist) }
                ProChip("SET A", markA != null) {
                    controller.manualControls.focusPull.setMarkA(currentDist)
                    markA = currentDist
                }
                ProChip("SET B", markB != null) {
                    controller.manualControls.focusPull.setMarkB(currentDist)
                    markB = currentDist
                }
                ProChip("PULL", false, enabled = markA != null && markB != null) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val nearA = kotlin.math.abs(currentDist - (markA ?: 0f)) < kotlin.math.abs(currentDist - (markB ?: 0f))
                    if (nearA) controller.manualControls.focusPull.pullAToB(1200L, now)
                    else controller.manualControls.focusPull.pullBToA(1200L, now)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("%.2f D".format(currentDist), Modifier.width(64.dp), fontFamily = Tokens.Mono, fontSize = 12.sp, color = if (m.focusDistanceDiopters.mode == ControlMode.MANUAL) Tokens.Accent else Color.White)
                Slider(
                    value = currentDist.coerceIn(range.start, range.endInclusive),
                    onValueChange = {
                        currentDist = it
                        controller.manualControls.setManualFocus(it)
                    },
                    valueRange = range.start..range.endInclusive,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun VideoConfigDrawer(
    uiState: CameraUiState,
    controller: CameraXController,
    onSetQuality: (VideoQuality) -> Unit,
    onClose: () -> Unit,
) {
    val vCfg by controller.activeVideoConfig.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val lastMeta by controller.lastVideoMetadata.collectAsState()
    val lastDiffs by controller.lastVideoDiffs.collectAsState()
    val openGate by controller.openGateCapability.collectAsState()
    val highSpeed by controller.highSpeedCapability.collectAsState()
    val supportedFps = lensCaps?.supportedVideoFps() ?: emptyList()

    DrawerSurface("Video Format", onClose) {
        Text("Resolution", color = Tokens.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            uiState.qualities.forEach { q ->
                ProChip(q.label, q == uiState.quality, enabled = !uiState.busy) { onSetQuality(q) }
            }
        }
        if (supportedFps.isNotEmpty()) {
            Text("Frame rate", color = Tokens.Muted, fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProChip("AUTO", vCfg.fps == null, enabled = !uiState.busy) {
                    controller.updateVideoConfig(vCfg.copy(fps = null))
                }
                supportedFps.forEach { fps ->
                    ProChip("${fps}", vCfg.fps == fps, enabled = !uiState.busy) {
                        controller.updateVideoConfig(vCfg.copy(fps = fps))
                    }
                }
            }
        }
        Text("Bitrate preset", color = Tokens.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VideoBitratePreset.entries.forEach { preset ->
                ProChip(preset.label, vCfg.bitratePreset == preset, enabled = !uiState.busy) {
                    controller.updateVideoConfig(vCfg.copy(bitratePreset = preset))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val hasStab = lensCaps?.hasOpticalOrElectronicStabilization() == true
            ProChip(
                if (vCfg.stabilization == StabilizationMode.OFF) "STAB OFF" else "STAB ON",
                vCfg.stabilization != StabilizationMode.OFF,
                enabled = hasStab && !uiState.busy,
            ) {
                val next = if (vCfg.stabilization == StabilizationMode.OFF) StabilizationMode.STANDARD else StabilizationMode.OFF
                controller.updateVideoConfig(vCfg.copy(stabilization = next))
            }
            ProChip(
                if (vCfg.mirrorFrontCamera) "MIRROR ON" else "MIRROR OFF",
                vCfg.mirrorFrontCamera,
                enabled = !uiState.busy,
            ) {
                controller.updateVideoConfig(vCfg.copy(mirrorFrontCamera = !vCfg.mirrorFrontCamera))
            }
        }
        openGate?.let { og ->
            Text("Open gate: ${if (og.supported) "${og.openGateVideoSizes.firstOrNull()}" else "unsupported"}", color = Tokens.Muted, fontSize = 10.sp, fontFamily = Tokens.Mono)
        }
        highSpeed?.let { hs ->
            Text("Slow-mo (Camera2): ${if (hs.supported) "${hs.sizes.size} sizes (needs high-speed session)" else "unsupported"}", color = Tokens.Muted, fontSize = 10.sp, fontFamily = Tokens.Mono)
        }
        lastMeta?.let { meta ->
            Text(
                "Last clip: ${meta.width}×${meta.height} · ${meta.fps?.let { "%.2f".format(it) } ?: "?"} fps · ${meta.bitrateBps?.let { "%.1f Mbps".format(it / 1e6) } ?: "?"}${if (meta.isHdr) " · HDR" else " · SDR"}",
                color = if (lastDiffs.isEmpty()) Tokens.Good else Tokens.Warn,
                fontSize = 10.sp,
                fontFamily = Tokens.Mono,
            )
            lastDiffs.forEach { d ->
                Text("  ${d.field}: requested ${d.requested}, actual ${d.actual}", color = Tokens.Warn, fontSize = 10.sp, fontFamily = Tokens.Mono)
            }
        }
    }
}

@Composable
fun PhotoConfigDrawer(uiState: CameraUiState, controller: CameraXController, onClose: () -> Unit) {
    val pCfg by controller.activePhotoConfig.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()

    DrawerSurface("Photo Settings", onClose) {
        Text("Aspect ratio", color = Tokens.Muted, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PhotoAspectRatio.entries.forEach { ar ->
                ProChip(ar.label, pCfg.aspectRatio == ar, enabled = !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(aspectRatio = ar))
                }
            }
        }
        Text("Self-timer", color = Tokens.Muted, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PhotoTimer.entries.forEach { t ->
                ProChip(t.label, pCfg.timer == t, enabled = !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(timer = t))
                }
            }
        }
        Text("Burst", color = Tokens.Muted, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 3, 5, 10).forEach { count ->
                ProChip("${count}x", pCfg.burst.count == count, enabled = !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(burst = pCfg.burst.copy(count = count)))
                }
            }
        }
        lensCaps?.raw?.let { raw ->
            Text("RAW/DNG: ${if (raw.supported) "Ready" else raw.note ?: "Unavailable"}", color = Tokens.Muted, fontSize = 10.sp)
        }
        Text("Extensions (HDR/Night): add camera-extensions dependency to enable.", color = Tokens.Muted, fontSize = 10.sp)
    }
}

@Composable
fun ColorLutDrawer(controller: CameraXController, onClose: () -> Unit) {
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val activeProfile by controller.activeColorProfile.collectAsState()
    val profiles = remember(lensCaps) { lensCaps?.let(ColorEngineRules::supportedProfiles) ?: listOf(ColorProfile.SDR_STANDARD) }
    var savedLuts by remember { mutableStateOf(controller.lutLibrary.listSavedFiles()) }
    var activeLutName by remember { mutableStateOf<String?>(null) }
    var bakeIntoVideo by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            when (val res = controller.lutLibrary.importFromUri(uri)) {
                is LutParseResult.Success -> {
                    savedLuts = controller.lutLibrary.listSavedFiles()
                    activeLutName = res.lut.title
                    controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo))
                    statusMsg = "Imported ${res.lut.title}"
                }
                is LutParseResult.Error -> statusMsg = res.message
            }
        }
    }

    DrawerSurface("Color & .cube LUT", onClose) {
        Text("Profile", color = Tokens.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            profiles.forEach { p ->
                ProChip(p.label, activeProfile == p) { controller.setColorProfile(p) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProChip("Import .cube", false) { importLauncher.launch(arrayOf("*/*")) }
            ProChip("LUT Off", activeLutName == null) {
                activeLutName = null
                controller.setLut(null)
            }
            ProChip(if (bakeIntoVideo) "Bake: ON" else "Preview only", bakeIntoVideo) {
                bakeIntoVideo = !bakeIntoVideo
                activeLutName?.let { name ->
                    val file = savedLuts.firstOrNull { it.contains(SlateInfo.sanitize(name), ignoreCase = true) }
                    file?.let {
                        val loaded = controller.lutLibrary.loadSaved(it)
                        if (loaded is LutParseResult.Success) controller.setLut(loaded.lut.copy(bakeIntoRecording = bakeIntoVideo))
                    }
                }
            }
        }
        if (savedLuts.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                savedLuts.forEach { fileName ->
                    val label = fileName.removeSuffix(".cube")
                    ProChip(label, activeLutName == label) {
                        val res = controller.lutLibrary.loadSaved(fileName)
                        if (res is LutParseResult.Success) {
                            activeLutName = label
                            controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo))
                            statusMsg = "Loaded ${res.lut.title} (${res.lut.size}³)"
                        } else if (res is LutParseResult.Error) {
                            statusMsg = res.message
                        }
                    }
                }
            }
        }
        statusMsg?.let { Text(it, color = Tokens.Muted, fontSize = 10.sp) }
    }
}

@Composable
fun MonitorDrawer(
    config: MonitoringConfig,
    onUpdateConfig: (MonitoringConfig) -> Unit,
    parade: Boolean,
    vectorscope: Boolean,
    onScopes: (Boolean, Boolean) -> Unit,
    guide: CompositionGuide,
    onGuide: (CompositionGuide) -> Unit,
    levelEnabled: Boolean,
    onLevel: (Boolean) -> Unit,
    controller: CameraXController,
    onClose: () -> Unit,
) {
    val snap by controller.monitoring.snapshot.collectAsState()
    DrawerSurface("Scopes & Guides", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProChip("HIST", config.histogramEnabled) { onUpdateConfig(config.copy(histogramEnabled = !config.histogramEnabled)) }
            ProChip("WAVE", config.waveformEnabled) { onUpdateConfig(config.copy(waveformEnabled = !config.waveformEnabled)) }
            ProChip("PARADE", parade) { onScopes(!parade, vectorscope) }
            ProChip("VECTOR", vectorscope) { onScopes(parade, !vectorscope) }
            ProChip("ZEBRA", config.zebraEnabled) { onUpdateConfig(config.copy(zebraEnabled = !config.zebraEnabled)) }
            ProChip("PEAK", config.focusPeakingEnabled) { onUpdateConfig(config.copy(focusPeakingEnabled = !config.focusPeakingEnabled)) }
            ProChip("FALSE C", config.falseColorEnabled) { onUpdateConfig(config.copy(falseColorEnabled = !config.falseColorEnabled)) }
            ProChip("LEVEL", levelEnabled) { onLevel(!levelEnabled) }
        }
        Text("Frame guides", color = Tokens.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompositionGuide.entries.forEach { g ->
                ProChip(g.label, guide == g) { onGuide(g) }
            }
        }
        snap?.let {
            val mode = if (it.usingPreviewFallback) " · preview fallback" else " · YUV"
            Text(
                "Analysis: %.1f fps · %.1f ms · %d dropped%s".format(it.measuredFps, it.avgProcessMs, it.droppedFrames, mode),
                color = Tokens.Muted, fontSize = 10.sp, fontFamily = Tokens.Mono,
            )
        }
    }
}

@Composable
fun AudioDrawer(controller: CameraXController, onClose: () -> Unit) {
    val routing by controller.audioEngine.routing.collectAsState()
    val headphones by controller.audioEngine.headphones.collectAsState()
    val wind by controller.audioEngine.windNoiseReduction.collectAsState()
    val gain by controller.audioEngine.gainConfig.collectAsState()

    DrawerSurface("Audio", onClose) {
        AudioMeterPill(controller.audioEngine.level)
        Text("Input devices", color = Tokens.Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProChip("AUTO", routing.preferredDeviceId == null) { controller.audioEngine.selectInput(null) }
            routing.availableDevices.forEach { dev ->
                ProChip(dev.name.take(16), routing.preferredDeviceId == dev.id) {
                    controller.audioEngine.selectInput(dev.id)
                }
            }
        }
        routing.lastEvent?.let { Text(it, color = Tokens.Warn, fontSize = 10.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Gain ${if (gain.gainDb > 0) "+" else ""}${gain.gainDb.roundToInt()}dB", Modifier.width(84.dp), fontSize = 11.sp, fontFamily = Tokens.Mono)
            Slider(
                value = gain.gainDb,
                onValueChange = { controller.audioEngine.setGainDb(it) },
                valueRange = AudioGainConfig.MIN_DB..AudioGainConfig.MAX_DB,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProChip(
                if (headphones.connected) "HP: ${headphones.outputType.name}" else "NO HP",
                headphones.connected,
                enabled = false,
            ) {}
            ProChip(
                if (wind.enabled) "WIND NR ON" else "WIND NR OFF",
                wind.enabled,
                enabled = wind.available,
            ) { controller.audioEngine.setWindNoiseReduction(!wind.enabled) }
        }
        Text(controller.audioEngine.pipelineCapabilities.customPipelineProposal, color = Tokens.Muted, fontSize = 10.sp)
    }
}

@Composable
fun SettingsAndDiagnosticsSheet(controller: CameraXController, onClose: () -> Unit) {
    val slate by controller.slateInfo.collectAsState()
    val oriLock by controller.orientationLock.collectAsState()
    val volAction by controller.volumeButtonAction.collectAsState()
    val displays by controller.externalDisplayMonitor.displays.collectAsState()
    val thermal by controller.thermalMonitor.status.collectAsState()
    val updateState by controller.updater.state.collectAsState()
    val repoSlug by controller.updater.repoSlug.collectAsState()
    val autoCheck by controller.updater.autoCheck.collectAsState()
    val ctx = LocalContext.current
    var repoInput by remember(repoSlug) { mutableStateOf(repoSlug) }
    val volumes = remember { controller.externalStorage.listVolumes() }
    val battery = remember { controller.batteryMonitor.read() }
    val savedProfiles = remember { mutableStateListOf<CameraProfile>().apply { addAll(controller.profileRepository.loadAll()) } }
    var remoteRunning by remember { mutableStateOf(false) }
    var remoteToken by remember { mutableStateOf("PROCAM1") }
    var remoteStatus by remember { mutableStateOf<String?>(null) }

    DrawerSurface("Workflow & Diagnostics", onClose) {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // App Updates (GitHub Releases)
            Text(
                "App Updates · v${controller.updater.currentVersionName()} (${controller.updater.currentVersionCode()})",
                color = Tokens.Muted,
                fontSize = 11.sp,
            )
            OutlinedTextField(
                value = repoInput,
                onValueChange = {
                    repoInput = it
                    controller.updater.setRepoSlug(it)
                },
                placeholder = { Text("owner/repo or GitHub URL", fontSize = 11.sp, color = Tokens.Muted) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = Color.White),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ProChip("Check updates", updateState is UpdateUiState.Checking, enabled = updateState !is UpdateUiState.Checking && updateState !is UpdateUiState.Downloading) {
                    controller.updater.checkForUpdates()
                }
                ProChip(if (autoCheck) "Auto-check ON" else "Auto-check", autoCheck) {
                    controller.updater.setAutoCheck(!autoCheck)
                }
            }
            when (val st = updateState) {
                is UpdateUiState.Idle -> Unit
                is UpdateUiState.Checking -> Text("Checking GitHub releases…", color = Tokens.Muted, fontSize = 10.sp)
                is UpdateUiState.UpToDate -> Text("Up to date (v${st.currentVersion})", color = Tokens.Good, fontSize = 10.sp)
                is UpdateUiState.Available -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Update ${st.release.tagName} available (${"%.1f MB".format(st.release.sizeBytes / 1_048_576.0)})",
                        color = Tokens.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    )
                    if (st.release.releaseNotes.isNotBlank()) {
                        Text(st.release.releaseNotes.take(160), color = Tokens.Muted, fontSize = 10.sp, maxLines = 3)
                    }
                    ProChip("Download & Install", true) { controller.updater.downloadAndInstall(st.release) }
                }
                is UpdateUiState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Downloading ${st.release.tagName}… ${st.progressPercent}%", color = Tokens.Accent, fontSize = 10.sp)
                    LinearProgressIndicator(
                        progress = { st.progressPercent / 100f },
                        color = Tokens.Accent,
                        trackColor = Tokens.ChipBg,
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                    )
                }
                is UpdateUiState.NeedsInstallPermission -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProChip("Allow installs", true) { controller.updater.openInstallPermissionSettings(ctx) }
                    ProChip("Install now", false) { controller.updater.launchInstaller(ctx, st.apkPath) }
                }
                is UpdateUiState.ReadyToInstall -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProChip("Install ${st.release.tagName}", true) { controller.updater.launchInstaller(ctx, st.apkPath) }
                    Text("Verified", color = Tokens.Good, fontSize = 10.sp)
                }
                is UpdateUiState.Error -> Text(st.message, color = Tokens.Record, fontSize = 10.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProChip("Take +1", false) { controller.incrementTake() }
                ProChip("Reset T01", false) { controller.setSlateInfo(slate.copy(take = 1)) }
                ProChip("Clean", false) { controller.toggleCleanScreen(); onClose() }
            }
            Text("Slate: ${slate.project}_${slate.reel}_S${slate.scene}_T%03d".format(slate.take), fontFamily = Tokens.Mono, fontSize = 12.sp, color = Tokens.Accent)

            // Orientation Lock
            Text("Orientation lock", color = Tokens.Muted, fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OrientationLockMode.entries.forEach { m ->
                    ProChip(m.label, oriLock == m) { controller.setOrientationLock(m) }
                }
            }

            // Volume Button
            Text("Volume buttons", color = Tokens.Muted, fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VolumeButtonAction.entries.forEach { a ->
                    ProChip(a.name.replace("_", " "), volAction == a) { controller.setVolumeButtonAction(a) }
                }
            }

            // Presets
            Text("Presets & Profiles", color = Tokens.Muted, fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (RecordingPresets.defaults + savedProfiles).forEach { p ->
                    ProChip(p.name, false) {
                        controller.setMode(p.mode)
                        controller.updateVideoConfig(p.videoConfig)
                        controller.updatePhotoConfig(p.photoConfig)
                        controller.setColorProfile(p.colorProfile)
                    }
                }
            }

            // System health & volumes
            Text("Health: Thermal=$thermal · Battery=${battery.percent ?: "?"}%${if (battery.charging) " (chg)" else ""}", fontFamily = Tokens.Mono, fontSize = 11.sp)
            volumes.forEach { v ->
                Text("Storage: ${v.label} (${v.freeBytes?.let { "%.1f GB".format(it / 1e9) } ?: "?"} free)${if (v.isRemovable) " [Removable]" else ""}", fontFamily = Tokens.Mono, fontSize = 10.sp, color = Tokens.Muted)
            }
            Text(
                if (displays.isEmpty()) "External HDMI: None detected"
                else "External HDMI: ${displays.joinToString { "${it.name} ${it.width}×${it.height}" }}",
                fontFamily = Tokens.Mono, fontSize = 10.sp, color = Tokens.Muted,
            )

            // Remote LAN
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ProChip(if (remoteRunning) "Stop Remote" else "Start LAN Remote", remoteRunning) {
                    if (remoteRunning) {
                        controller.stopRemoteServer()
                        remoteRunning = false
                        remoteStatus = "Stopped"
                    } else {
                        val res = controller.startRemoteServer(remoteToken)
                        remoteRunning = res.isSuccess
                        remoteStatus = if (res.isSuccess) "Port ${LanRemoteServer.DEFAULT_PORT} · Token $remoteToken" else "Error: ${res.exceptionOrNull()?.message}"
                    }
                }
                remoteStatus?.let { Text(it, fontSize = 10.sp, fontFamily = Tokens.Mono, color = Tokens.Muted) }
            }

            // Diagnostics dump
            Text("Hardware Diagnostics", color = Tokens.Muted, fontSize = 11.sp)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.Black).padding(8.dp)) {
                Text(controller.diagnosticsReport(), fontFamily = Tokens.Mono, fontSize = 9.sp, color = Color(0xFFB8B8B8), lineHeight = 12.sp)
            }
        }
    }
}

@Composable
fun MediaBrowserSheet(controller: CameraXController, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val items by produceState<List<MediaItemMetadata>>(emptyList()) {
        value = withContext(Dispatchers.IO) { controller.mediaBrowser.listRecent(30) }
    }
    var selected by remember { mutableStateOf<MediaItemMetadata?>(null) }

    DrawerSurface("Media Browser (${items.size})", onClose) {
        if (items.isEmpty()) {
            Text("No saved photos or videos in ProCam yet.", color = Tokens.Muted, fontSize = 12.sp)
        } else {
            LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(items, key = { it.uri }) { item ->
                    val sidecar = remember(item.uri) { controller.clipSidecars.get(item.uri) }
                    val thumb by produceState<android.graphics.Bitmap?>(null, item.uri) {
                        value = withContext(Dispatchers.IO) {
                            runCatching { ctx.contentResolver.loadThumbnail(Uri.parse(item.uri), Size(96, 96), null) }.getOrNull()
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected?.uri == item.uri) Tokens.ChipBg else Color.Transparent)
                            .clickable {
                                selected = item
                                runCatching {
                                    val uri = Uri.parse(item.uri)
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(uri, item.mimeType)
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                }
                            }
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1F1F1F))) {
                            thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(item.displayName, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(if (item.isVideo) "VIDEO" else if (item.isRaw) "RAW" else "PHOTO")
                                    item.width?.let { w -> item.height?.let { h -> append(" · ${w}×$h") } }
                                    item.durationMs?.let { append(" · ${formatDuration(it / 1000)}") }
                                    sidecar?.iso?.let { append(" · ISO $it") }
                                    sidecar?.shutterNs?.let { append(" · ${ShutterMath.formatShutterSpeed(it)}") }
                                },
                                color = Tokens.Muted,
                                fontSize = 10.sp,
                                fontFamily = Tokens.Mono,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
