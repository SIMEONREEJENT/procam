package com.example.procam.ui

import android.content.Intent
import android.net.Uri
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
    NONE, LENS, FPS, SHUTTER, ISO, WB, LUT, BLUR, FACE, HDR, TOOLS, SCOPES, AUDIO, MEDIA
}

private val SubPanelBg = Color(0xFF0A0B0D)
private val SubChipBg = Color(0xFF1A1D21)
private val SubDivider = Color(0xFF1F2226)

/** Uniform flat Blackmagic-style chip used across every sub-menu. */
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
            .clip(RoundedCornerShape(4.dp))
            .background(if (selected) accent else SubChipBg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> Tokens.Muted.copy(alpha = 0.4f)
                selected -> Color.Black
                else -> Color.White
            },
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** Shared flat Blackmagic sub-menu container with hairline dividers & cyan Done action. */
@Composable
fun BmSubMenu(
    title: String,
    onClose: () -> Unit,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(SubPanelBg),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = SubDivider)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(
                    title.uppercase(),
                    color = Tokens.Muted,
                    fontSize = 11.sp,
                    letterSpacing = 1.1.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (actionLabel != null && onAction != null) {
                        Text(
                            actionLabel,
                            color = Tokens.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable(onClick = onAction).padding(vertical = 2.dp),
                        )
                    }
                    Text(
                        "Done",
                        color = Tokens.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onClose).padding(vertical = 2.dp),
                    )
                }
            }
            content()
        }
        HorizontalDivider(thickness = 0.5.dp, color = SubDivider)
    }
}

@Composable
private fun BmSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    highlighted: Boolean,
    onChange: (Float) -> Unit,
    onFinish: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            label,
            color = if (highlighted) Tokens.Accent else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(68.dp),
            maxLines = 1,
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onFinish,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Tokens.Accent,
                activeTrackColor = Tokens.Accent,
                inactiveTrackColor = SubChipBg,
            ),
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** Dedicated uniform Lens + Focus sub-menu opened when tapping "Lens". */
@Composable
fun BmLensPanel(
    uiState: CameraUiState,
    controller: CameraXController,
    activeLensLabel: String,
    onSelectLensLabel: (String) -> Unit,
    onSwitchCamera: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val stops by controller.lensStops.collectAsState()
    val m by controller.manualControls.state.collectAsState()
    val afLocked by controller.manualControls.afLocked.collectAsState()
    val focusRange = m.focusRangeDiopters
    var markA by remember { mutableStateOf(controller.manualControls.focusPull.markA) }
    var markB by remember { mutableStateOf(controller.manualControls.focusPull.markB) }
    var isPulling by remember { mutableStateOf(controller.manualControls.focusPull.pulling) }
    var dist by remember(m.focusDistanceDiopters.value) { mutableStateOf(m.focusDistanceDiopters.value ?: 0f) }

    // Runs ONLY while an A/B focus pull is actively moving; zero idle CPU burn.
    LaunchedEffect(isPulling) {
        if (!isPulling) return@LaunchedEffect
        while (controller.manualControls.focusPull.pulling) {
            val d = controller.manualControls.focusPull.sample(android.os.SystemClock.elapsedRealtime())
            dist = d
            controller.manualControls.setManualFocus(d)
            kotlinx.coroutines.delay(24)
        }
        controller.manualControls.flushPendingHardwareState()
        isPulling = false
    }

    BmSubMenu(
        title = "Lens",
        onClose = onClose,
        actionLabel = "Settings ›",
        onAction = {
            onClose()
            onOpenSettings()
        },
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (stops.isNotEmpty()) {
                stops.forEach { stop ->
                    ProChip(stop.label, !uiState.front && activeLensLabel == stop.label) {
                        if (uiState.front && uiState.canSwitch && !uiState.busy) onSwitchCamera()
                        onSelectLensLabel(stop.label)
                        controller.selectLensStop(stop)
                    }
                }
            } else {
                ProChip("Wide", !uiState.front) {
                    if (uiState.front && uiState.canSwitch && !uiState.busy) onSwitchCamera()
                }
            }
            if (uiState.canSwitch) {
                ProChip("Front", uiState.front, enabled = !uiState.busy) {
                    if (!uiState.front) onSwitchCamera()
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = SubDivider)

        if (!m.focusDistanceDiopters.available || focusRange == null) {
            Text("Manual focus unavailable on this lens", color = Tokens.Muted, fontSize = 11.sp)
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProChip("AF", m.focusDistanceDiopters.mode == ControlMode.AUTO && !afLocked) {
                    controller.manualControls.setAutoFocus()
                }
                ProChip("AF Lock", afLocked) {
                    controller.manualControls.setAfLock(!afLocked, dist)
                }
                ProChip("A", markA != null) {
                    controller.manualControls.focusPull.setMarkA(dist)
                    markA = dist
                }
                ProChip("B", markB != null) {
                    controller.manualControls.focusPull.setMarkB(dist)
                    markB = dist
                }
                ProChip("Pull", isPulling, enabled = markA != null && markB != null) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val nearA = kotlin.math.abs(dist - (markA ?: 0f)) < kotlin.math.abs(dist - (markB ?: 0f))
                    val started = if (nearA) controller.manualControls.focusPull.pullAToB(1200L, now)
                    else controller.manualControls.focusPull.pullBToA(1200L, now)
                    if (started) isPulling = true
                }
            }
            BmSliderRow(
                label = "%.2f D".format(dist),
                value = dist,
                range = focusRange.start..focusRange.endInclusive,
                highlighted = m.focusDistanceDiopters.mode == ControlMode.MANUAL,
                onChange = {
                    dist = it
                    controller.manualControls.setManualFocus(it)
                },
            )
        }
    }
}

/** Dedicated uniform FPS / Video Format sub-menu opened when tapping "FPS". */
@Composable
fun BmFpsPanel(
    uiState: CameraUiState,
    controller: CameraXController,
    onSetQuality: (VideoQuality) -> Unit,
    onClose: () -> Unit,
) {
    val vCfg by controller.activeVideoConfig.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val lastMeta by controller.lastVideoMetadata.collectAsState()
    val lastDiffs by controller.lastVideoDiffs.collectAsState()
    val supportedFps = lensCaps?.supportedVideoFps().orEmpty()
    val hasStab = lensCaps?.hasOpticalOrElectronicStabilization() == true

    BmSubMenu("Frame Rate & Format", onClose) {
        if (supportedFps.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProChip("Auto", vCfg.fps == null, !uiState.busy) {
                    controller.updateVideoConfig(vCfg.copy(fps = null))
                }
                supportedFps.forEach { fps ->
                    ProChip("$fps", vCfg.fps == fps, !uiState.busy) {
                        controller.updateVideoConfig(vCfg.copy(fps = fps))
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            uiState.qualities.forEach { q ->
                ProChip(q.label, q == uiState.quality, !uiState.busy) { onSetQuality(q) }
            }
            if (hasStab) {
                ProChip(
                    if (vCfg.stabilization == StabilizationMode.OFF) "Stab Off" else "Stab On",
                    vCfg.stabilization != StabilizationMode.OFF,
                    !uiState.busy,
                ) {
                    val next = if (vCfg.stabilization == StabilizationMode.OFF) StabilizationMode.STANDARD else StabilizationMode.OFF
                    controller.updateVideoConfig(vCfg.copy(stabilization = next))
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VideoBitratePreset.entries.forEach { preset ->
                ProChip(preset.label, vCfg.bitratePreset == preset, !uiState.busy) {
                    controller.updateVideoConfig(vCfg.copy(bitratePreset = preset))
                }
            }
        }
        lastMeta?.let { meta ->
            Text(
                "Last clip: ${meta.width}×${meta.height} · ${meta.fps?.let { "%.2f".format(it) } ?: "?"} fps · ${meta.bitrateBps?.let { "%.1f Mbps".format(it / 1e6) } ?: "?"}",
                color = if (lastDiffs.isEmpty()) Tokens.Good else Tokens.Warn,
                fontSize = 11.sp,
            )
        }
    }
}

/** Dedicated uniform Photo Ratio / Timer / Burst / Intervalometer sub-menu opened when tapping "Ratio". */
@Composable
fun BmPhotoPanel(
    uiState: CameraUiState,
    controller: CameraXController,
    intervalRunning: Boolean,
    intervalSeconds: Int,
    intervalCount: Int,
    onIntervalSeconds: (Int) -> Unit,
    onIntervalCount: (Int) -> Unit,
    onToggleIntervalometer: () -> Unit,
    onClose: () -> Unit,
) {
    val pCfg by controller.activePhotoConfig.collectAsState()
    val hdrMode by controller.photoHdrMode.collectAsState()
    val stackEnabled by controller.multiFrameStackEnabled.collectAsState()

    BmSubMenu("Photo Format & Timing", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PhotoAspectRatio.entries.forEach { ar ->
                ProChip(ar.label, pCfg.aspectRatio == ar, !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(aspectRatio = ar))
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PhotoTimer.entries.forEach { t ->
                ProChip(if (t == PhotoTimer.OFF) "Timer Off" else t.label, pCfg.timer == t, !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(timer = t))
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 5, 10).forEach { count ->
                ProChip("Burst ${count}x", pCfg.burst.count == count, !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(burst = pCfg.burst.copy(count = count)))
                }
            }
        }
        if (stackEnabled || hdrMode == PhotoHdrMode.BRACKET_3) {
            Text(
                "Selecting Burst > 1x disables 3-Frame Stack / EV Bracket so captures never collide.",
                color = Tokens.Muted,
                fontSize = 11.sp,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = SubDivider)
        Text("INTERVALOMETER", color = Tokens.Muted, fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2, 5, 10, 30).forEach { sec ->
                ProChip("${sec}s", intervalSeconds == sec, !intervalRunning) { onIntervalSeconds(sec) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 10, 30, 60).forEach { cnt ->
                ProChip("$cnt shots", intervalCount == cnt, !intervalRunning) { onIntervalCount(cnt) }
            }
            ProChip(
                label = if (intervalRunning) "Stop" else "Start",
                selected = intervalRunning,
                accent = if (intervalRunning) Tokens.Record else Tokens.Accent,
            ) { onToggleIntervalometer() }
        }
    }
}

/** Dedicated uniform Shutter speed & shutter angle sub-menu opened when tapping "Shutter". */
@Composable
fun BmShutterPanel(controller: CameraXController, onClose: () -> Unit) {
    val m by controller.manualControls.state.collectAsState()
    val vCfg by controller.activeVideoConfig.collectAsState()
    val metered by controller.manualControls.lastMeteredShutterNs.collectAsState()
    val fps = (vCfg.fps ?: 30).toFloat()
    val range = m.shutterRangeNs

    BmSubMenu("Shutter", onClose) {
        if (!m.shutterNs.available || range == null) {
            Text("Manual shutter unavailable on this lens", color = Tokens.Muted, fontSize = 11.sp)
        } else {
            val activeNs = m.shutterNs.value ?: metered ?: 16_666_667L
            val angle = ShutterMath.shutterAngleDegrees(activeNs, fps)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ProChip("Auto", m.shutterNs.mode == ControlMode.AUTO) { controller.manualControls.setShutterAuto() }
                if (m.supportsAeLock) {
                    ProChip("AE Lock", m.aeLocked, enabled = !m.isManualExposureActive) {
                        controller.manualControls.setAeLock(!m.aeLocked)
                    }
                }
                if (angle != null) {
                    Text("${angle.roundToInt()}° @ ${fps.toInt()}fps", color = Tokens.Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            val logMin = kotlin.math.ln(range.minNs.coerceAtLeast(1L).toDouble()).toFloat()
            val logMax = kotlin.math.ln(range.maxNs.coerceAtLeast(2L).toDouble()).toFloat()
            val logVal = kotlin.math.ln(activeNs.coerceIn(range.minNs, range.maxNs).toDouble()).toFloat()
            BmSliderRow(
                label = ShutterMath.formatShutterSpeed(activeNs),
                value = logVal,
                range = logMin..logMax,
                highlighted = m.shutterNs.mode == ControlMode.MANUAL,
                onChange = {
                    val ns = kotlin.math.exp(it.toDouble()).toLong().coerceIn(range.minNs, range.maxNs)
                    controller.manualControls.setShutterManual(ns)
                },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShutterAnglePreset.entries.forEach { preset ->
                    ProChip(preset.label, false) { controller.manualControls.setShutterAngle(preset, fps) }
                }
            }
        }
    }
}

/** Dedicated uniform ISO & EV sub-menu opened when tapping "ISO". */
@Composable
fun BmIsoPanel(
    uiState: CameraUiState,
    controller: CameraXController,
    onSetExposure: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val m by controller.manualControls.state.collectAsState()
    val metered by controller.manualControls.lastMeteredIso.collectAsState()
    val range = m.isoRange

    BmSubMenu("ISO", onClose) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("Auto", m.iso.mode == ControlMode.AUTO) { controller.manualControls.setIsoAuto() }
            if (m.supportsAeLock) {
                ProChip("AE Lock", m.aeLocked, enabled = !m.isManualExposureActive) {
                    controller.manualControls.setAeLock(!m.aeLocked)
                }
            }
        }
        if (m.iso.available && range != null) {
            val activeIso = m.iso.value ?: metered ?: range.min
            BmSliderRow(
                label = "ISO $activeIso",
                value = activeIso.toFloat(),
                range = range.min.toFloat()..range.max.toFloat(),
                highlighted = m.iso.mode == ControlMode.MANUAL,
                onChange = { controller.manualControls.setIsoManual(it.roundToInt()) },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
        } else {
            Text("Manual ISO unavailable on this lens", color = Tokens.Muted, fontSize = 11.sp)
        }
        if (!m.isManualExposureActive && uiState.exposureRange.first < uiState.exposureRange.last) {
            BmSliderRow(
                label = "EV ${if (uiState.exposure > 0) "+" else ""}${uiState.exposure}",
                value = uiState.exposure.toFloat(),
                range = uiState.exposureRange.first.toFloat()..uiState.exposureRange.last.toFloat(),
                highlighted = uiState.exposure != 0,
                onChange = {
                    val r = it.roundToInt()
                    if (r != uiState.exposure) onSetExposure(r)
                },
            )
        }
    }
}

/** Dedicated uniform White Balance / Kelvin / Tint sub-menu opened when tapping "WB". */
@Composable
fun BmWbPanel(controller: CameraXController, onClose: () -> Unit) {
    val m by controller.manualControls.state.collectAsState()
    val kelvin by controller.manualControls.manualKelvin.collectAsState()
    val tint by controller.manualControls.tint.collectAsState()
    val currentWb = m.whiteBalanceMode.value ?: WhiteBalanceMode.AUTO

    BmSubMenu("White Balance", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (m.supportsAwbLock) {
                ProChip("AWB Lock", m.awbLocked, enabled = m.whiteBalanceMode.mode == ControlMode.AUTO) {
                    controller.manualControls.setAwbLock(!m.awbLocked)
                }
            }
            m.supportedWbModes.forEach { mode ->
                val short = when (mode) {
                    WhiteBalanceMode.AUTO -> "Auto"
                    WhiteBalanceMode.DAYLIGHT -> "Day"
                    WhiteBalanceMode.CLOUDY_DAYLIGHT -> "Cloudy"
                    WhiteBalanceMode.INCANDESCENT -> "Tung"
                    WhiteBalanceMode.FLUORESCENT -> "Fluor"
                    WhiteBalanceMode.WARM_FLUORESCENT -> "W.Flr"
                    WhiteBalanceMode.SHADE -> "Shade"
                    WhiteBalanceMode.TWILIGHT -> "Twil"
                    WhiteBalanceMode.MANUAL_KELVIN -> "Kelvin"
                }
                ProChip(short, currentWb == mode) { controller.manualControls.setWhiteBalanceMode(mode) }
            }
        }
        if (WhiteBalanceMode.MANUAL_KELVIN in m.supportedWbModes) {
            BmSliderRow(
                label = "${kelvin}K",
                value = kelvin.toFloat(),
                range = WhiteBalanceKelvinMath.MIN_KELVIN.toFloat()..WhiteBalanceKelvinMath.MAX_KELVIN.toFloat(),
                highlighted = currentWb == WhiteBalanceMode.MANUAL_KELVIN,
                onChange = { controller.manualControls.setWhiteBalanceKelvinAndTint(it.roundToInt(), tint) },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
            BmSliderRow(
                label = "Tint ${tint.roundToInt()}",
                value = tint,
                range = WhiteBalanceKelvinMath.MIN_TINT..WhiteBalanceKelvinMath.MAX_TINT,
                highlighted = tint != 0f,
                onChange = { controller.manualControls.setWhiteBalanceKelvinAndTint(kelvin, it) },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
        }
    }
}

/** Unified Color, Image Enhancer (Contrast/Vibrance/Denoise/Sharpen), and .cube 3D LUT panel. */
@Composable
fun BmLutPanel(controller: CameraXController, onClose: () -> Unit) {
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val activeProfile by controller.activeColorProfile.collectAsState()
    val activeLutFile by controller.activeLutFile.collectAsState()
    val activeLutName by controller.activeLutName.collectAsState()
    val bakeIntoVideo by controller.activeLutBake.collectAsState()
    val enhancePreset by controller.enhancePreset.collectAsState()
    val enhanceCfg by controller.enhanceConfig.collectAsState()
    val profiles = remember(lensCaps) { lensCaps?.let(ColorEngineRules::supportedProfiles) ?: listOf(ColorProfile.SDR_STANDARD) }
    var lutEntries by remember { mutableStateOf(controller.lutLibrary.listEntries()) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val (res, fileName) = controller.lutLibrary.importFromUri(uri)
            when (res) {
                is LutParseResult.Success -> {
                    lutEntries = controller.lutLibrary.listEntries()
                    controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo), fileName)
                    statusMsg = "Imported ${res.lut.title} (${res.lut.size}³)"
                }
                is LutParseResult.Error -> statusMsg = res.message
            }
        }
    }

    BmSubMenu("Color & Enhance", onClose) {
        // 1. Live GPU Contrast/Vibrance + after-capture detail presets
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EnhancePreset.entries.forEach { preset ->
                ProChip(preset.label, enhancePreset == preset) {
                    controller.setEnhancePreset(preset)
                }
            }
        }
        if (enhanceCfg.isActive) {
            BmSliderRow(
                label = "Contrast",
                value = enhanceCfg.contrast,
                range = 0f..1f,
                highlighted = enhanceCfg.contrast > 0.01f,
                onChange = { controller.setEnhanceConfig(enhanceCfg.copy(contrast = it)) },
            )
            BmSliderRow(
                label = "Vibrance",
                value = enhanceCfg.vibrance,
                range = 0f..1f,
                highlighted = enhanceCfg.vibrance > 0.01f,
                onChange = { controller.setEnhanceConfig(enhanceCfg.copy(vibrance = it)) },
            )
            BmSliderRow(
                label = "Denoise",
                value = enhanceCfg.denoise,
                range = 0f..1f,
                highlighted = enhanceCfg.denoise > 0.01f,
                onChange = { controller.setEnhanceConfig(enhanceCfg.copy(denoise = it)) },
            )
            BmSliderRow(
                label = "Sharpen",
                value = enhanceCfg.sharpen,
                range = 0f..1f,
                highlighted = enhanceCfg.sharpen > 0.01f,
                onChange = { controller.setEnhanceConfig(enhanceCfg.copy(sharpen = it)) },
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = SubDivider)

        // 2. Camera color profile
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            profiles.forEach { p ->
                val short = when (p) {
                    ColorProfile.SDR_STANDARD -> "Standard"
                    ColorProfile.HDR_HLG10 -> "HLG10"
                    ColorProfile.FLAT_TONE_CURVE -> "Flat (LUT)"
                }
                ProChip(short, activeProfile == p) { controller.setColorProfile(p) }
            }
        }
        if (activeProfile == ColorProfile.FLAT_TONE_CURVE && activeLutFile == null) {
            Text(
                "Flat curve lifts blacks for color grading — switch to Standard for punchy direct colors.",
                color = Tokens.Warn,
                fontSize = 11.sp,
            )
        }

        // 3. 3D .cube LUT controls (built-in starter pack + user imports)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("Import .cube", false) { importLauncher.launch(arrayOf("*/*")) }
            ProChip("LUT Off", activeLutFile == null) {
                controller.setLut(null, null)
            }
            if (activeLutFile != null) {
                ProChip(if (bakeIntoVideo) "Bake On" else "Preview Only", bakeIntoVideo) {
                    val nextBake = !bakeIntoVideo
                    val file = activeLutFile!!
                    val loaded = controller.lutLibrary.loadSaved(file)
                    if (loaded is LutParseResult.Success) {
                        controller.setLut(loaded.lut.copy(bakeIntoRecording = nextBake), file)
                    }
                }
                val activeEntry = lutEntries.firstOrNull { it.fileName == activeLutFile }
                if (activeEntry != null && !activeEntry.isBuiltIn) {
                    ProChip("Delete", false, accent = Tokens.Record) {
                        if (controller.lutLibrary.deleteSaved(activeEntry.fileName)) {
                            controller.setLut(null, null)
                            lutEntries = controller.lutLibrary.listEntries()
                            statusMsg = "Deleted ${activeEntry.title}"
                        }
                    }
                }
            }
        }
        if (lutEntries.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lutEntries.forEach { entry ->
                    val selected = activeLutFile == entry.fileName
                    ProChip(entry.title, selected) {
                        when (val res = controller.lutLibrary.loadSaved(entry.fileName)) {
                            is LutParseResult.Success -> {
                                controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo), entry.fileName)
                                statusMsg = "${if (entry.isBuiltIn) "Built-in" else "Custom"}: ${res.lut.title}"
                            }
                            is LutParseResult.Error -> statusMsg = res.message
                        }
                    }
                }
            }
        }
        (statusMsg ?: activeLutName?.let { "Active LUT: $it" })?.let {
            Text(it, color = Tokens.Muted, fontSize = 11.sp)
        }
    }
}

/** Dedicated uniform Audio sub-menu opened when tapping Audio or the dual white audio bars. */
@Composable
fun BmAudioPanel(controller: CameraXController, onClose: () -> Unit) {
    val routing by controller.audioEngine.routing.collectAsState()
    val headphones by controller.audioEngine.headphones.collectAsState()
    val vCfg by controller.activeVideoConfig.collectAsState()

    BmSubMenu("Audio", onClose) {
        AudioMeterPill(controller.audioEngine.level)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip(
                label = if (vCfg.audioEnabled) "Record Audio On" else "Record Audio Off",
                selected = vCfg.audioEnabled,
            ) {
                controller.updateVideoConfig(vCfg.copy(audioEnabled = !vCfg.audioEnabled))
            }
            ProChip(if (headphones.connected) "HP Connected" else "No HP", headphones.connected, enabled = false) {}
        }
        Text(
            "Detected inputs: ${routing.availableDevices.joinToString { it.name.take(18) }.ifEmpty { "Built-in" }}",
            color = Color(0xFFD0D3D6),
            fontSize = 11.sp,
        )
        Text(
            "Mic routing, manual gain, and wind NR are managed internally by Android/CameraX Recorder. Use the live Mute button while recording to silence audio mid-take.",
            color = Tokens.Muted,
            fontSize = 11.sp,
        )
        routing.lastEvent?.let { Text(it, color = Tokens.Warn, fontSize = 11.sp) }
    }
}

/** Dedicated uniform Media Browser panel opened when tapping the thumbnail. */
@Composable
fun MediaBrowserSheet(
    controller: CameraXController,
    onOpenPreview: (items: List<MediaItemMetadata>, startIndex: Int) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val items by produceState<List<MediaItemMetadata>>(emptyList()) {
        value = withContext(Dispatchers.IO) { controller.mediaBrowser.listRecent(30) }
    }

    BmSubMenu("Clips (${items.size})", onClose) {
        if (items.isEmpty()) {
            Text("No saved photos or videos yet.", color = Tokens.Muted, fontSize = 12.sp)
        } else {
            LazyColumn(Modifier.heightIn(max = 260.dp)) {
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
                            .clickable {
                                val idx = items.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
                                onOpenPreview(items, idx)
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(4.dp)).background(SubChipBg)) {
                            thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(item.displayName, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(if (item.isVideo) "Video" else if (item.isRaw) "RAW" else "Photo")
                                    item.width?.let { w -> item.height?.let { h -> append(" · ${w}×$h") } }
                                    item.durationMs?.let { append(" · ${formatDuration(it / 1000)}") }
                                    sidecar?.iso?.let { append(" · ISO $it") }
                                    sidecar?.shutterNs?.let { append(" · ${ShutterMath.formatShutterSpeed(it)}") }
                                },
                                color = Tokens.Muted,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                        Text("›", color = Tokens.Accent, fontSize = 16.sp)
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = SubDivider)
                }
            }
        }
    }
}

/** Dedicated Portrait Blur (Photo) & Cinematic Blur (Video) sub-menu with manual aperture controls. */
@Composable
fun BmBlurPanel(
    uiState: CameraUiState,
    controller: CameraXController,
    onClose: () -> Unit,
) {
    val blur by controller.blurConfig.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val hasDeviceBokeh = lensCaps?.supportsExtensionBokeh == true
    val activeExtBokeh by controller.activeExtensionBokeh.collectAsState()

    BmSubMenu("Depth & Bokeh (${blur.fStopLabel()})", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BlurMode.entries.forEach { mode ->
                ProChip(mode.label, blur.mode == mode, enabled = !uiState.busy) {
                    controller.setBlurConfig(blur.copy(mode = mode))
                }
            }
            if (blur.mode == BlurMode.CINEMATIC) {
                ProChip(if (blur.bakeIntoVideo) "Bake On" else "Preview Only", blur.bakeIntoVideo, !uiState.busy) {
                    controller.setBlurConfig(blur.copy(bakeIntoVideo = !blur.bakeIntoVideo))
                }
            }
            if (blur.mode == BlurMode.PORTRAIT && hasDeviceBokeh) {
                ProChip(if (blur.preferDeviceBokeh) "Device Bokeh" else "Manual Blur", blur.preferDeviceBokeh, !uiState.busy) {
                    controller.setBlurConfig(blur.copy(preferDeviceBokeh = !blur.preferDeviceBokeh))
                }
            }
            if (blur.mode != BlurMode.OFF && !activeExtBokeh) {
                ProChip(if (blur.useMlSegmentation) "ML Cutout" else "Ellipse", blur.useMlSegmentation) {
                    controller.setBlurConfig(blur.copy(useMlSegmentation = !blur.useMlSegmentation))
                }
            }
        }
        if (blur.mode != BlurMode.OFF) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DepthBlurConfig.APERTURE_PRESETS.forEach { preset ->
                    val isNear = kotlin.math.abs(blur.strength - preset.strength) < 0.08f
                    ProChip(preset.label, isNear) {
                        controller.setBlurConfig(blur.copy(strength = preset.strength))
                    }
                }
            }
            BmSliderRow(
                label = blur.fStopLabel(),
                value = blur.strength,
                range = 0.0f..1.0f,
                highlighted = blur.isActive,
                onChange = { controller.setBlurConfig(blur.copy(strength = it)) },
            )
            BmSliderRow(
                label = "Zone ${(blur.focusRadius * 100).roundToInt()}%",
                value = blur.focusRadius,
                range = 0.10f..0.50f,
                highlighted = false,
                onChange = { controller.setBlurConfig(blur.copy(focusRadius = it)) },
            )
            BmSliderRow(
                label = "Bokeh ${(blur.highlightBoost * 100).roundToInt()}%",
                value = blur.highlightBoost,
                range = 0.0f..1.0f,
                highlighted = blur.highlightBoost > 0.01f,
                onChange = { controller.setBlurConfig(blur.copy(highlightBoost = it)) },
            )
        }
        val engineNote = when {
            blur.mode == BlurMode.OFF -> "Tap viewfinder to focus subject when blur is enabled."
            activeExtBokeh -> "Using hardware CameraX ExtensionMode.BOKEH."
            blur.mode == BlurMode.CINEMATIC && blur.useMlSegmentation ->
                "ML person cutout + GPU Vogel-disk anamorphic bokeh (auto-falls back to ellipse)."
            blur.mode == BlurMode.CINEMATIC ->
                "GPU Vogel-disk anamorphic bokeh (single-pass GLES2, early-out sharp zone)."
            blur.useMlSegmentation ->
                "ML person cutout live preview + single-pass CPU bokeh on capture (ellipse fallback)."
            else ->
                "GPU live preview + single-pass CPU elliptical portrait bokeh on capture."
        }
        Text(engineNote, color = Tokens.Muted, fontSize = 11.sp)
    }
}

/** Dedicated 1-tap Face & Eye AF tracking drawer. */
@Composable
fun BmFacePanel(controller: CameraXController, onClose: () -> Unit) {
    val ftCfg by controller.faceTrackingConfig.collectAsState()
    val faces by controller.detectedFaces.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val hasFullFace = lensCaps?.faceDetectModes?.contains(FaceDetectMode.FULL) == true
    val hasAnyFace = (lensCaps?.maxFaceCount ?: 0) > 0 &&
        (lensCaps?.faceDetectModes?.any { it != FaceDetectMode.OFF } == true)

    BmSubMenu("Face & Eye Tracking", onClose) {
        if (!hasAnyFace) {
            Text("Hardware face detection unavailable on this lens.", color = Tokens.Muted, fontSize = 11.sp)
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProChip(if (ftCfg.enabled) "Tracking On" else "Tracking Off", ftCfg.enabled) {
                    val nextOn = !ftCfg.enabled
                    controller.setFaceTrackingConfig(
                        ftCfg.copy(
                            enabled = nextOn,
                            eyeAfEnabled = if (nextOn) true else ftCfg.eyeAfEnabled,
                        )
                    )
                }
                ProChip("Eye AF", ftCfg.eyeAfEnabled, enabled = ftCfg.enabled) {
                    controller.setFaceTrackingConfig(ftCfg.copy(eyeAfEnabled = !ftCfg.eyeAfEnabled))
                }
                ProChip("Blur Lock", ftCfg.linkBlurToFace, enabled = ftCfg.enabled) {
                    controller.setFaceTrackingConfig(ftCfg.copy(linkBlurToFace = !ftCfg.linkBlurToFace))
                }
            }
            val modeText = if (hasFullFace) "FULL (eye landmarks)" else "SIMPLE (eye-line fallback)"
            val status = if (ftCfg.enabled) "${faces.size} face(s) detected · $modeText" else "Tap Tracking On to lock onto faces & eyes."
            Text(status, color = if (faces.isNotEmpty()) Tokens.Accent else Tokens.Muted, fontSize = 11.sp)
        }
    }
}

/** Dedicated 1-tap HDR / RAW / Multi-frame stack drawer. */
@Composable
fun BmHdrPanel(uiState: CameraUiState, controller: CameraXController, onClose: () -> Unit) {
    val hdrMode by controller.photoHdrMode.collectAsState()
    val pCfg by controller.activePhotoConfig.collectAsState()
    val stackEnabled by controller.multiFrameStackEnabled.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val hdrModes = remember(lensCaps) { PhotoHdrMode.supportedModes(lensCaps) }
    val formats = remember(lensCaps) {
        buildList {
            add(PhotoFormat.JPEG)
            if (lensCaps?.raw?.supported == true) add(PhotoFormat.RAW_DNG)
            if (lensCaps?.raw?.supportsRawPlusJpeg == true) add(PhotoFormat.RAW_PLUS_JPEG)
        }
    }

    BmSubMenu("HDR & Capture Quality", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            hdrModes.forEach { mode ->
                ProChip(
                    label = if (mode == PhotoHdrMode.OFF) "HDR Off" else mode.label,
                    selected = hdrMode == mode,
                    enabled = !uiState.busy && pCfg.format == PhotoFormat.JPEG,
                ) {
                    controller.setPhotoHdrMode(mode)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pCfg.format == PhotoFormat.JPEG) {
                ProChip(
                    label = if (stackEnabled) "Stack 3x On" else "Stack 3x",
                    selected = stackEnabled,
                    enabled = !uiState.busy,
                ) {
                    controller.setMultiFrameStackEnabled(!stackEnabled)
                }
            }
            formats.forEach { fmt ->
                ProChip(fmt.label, pCfg.format == fmt, enabled = !uiState.busy) {
                    controller.updatePhotoConfig(pCfg.copy(format = fmt))
                }
            }
        }
        val note = when {
            pCfg.format != PhotoFormat.JPEG -> "Unprocessed linear sensor DNG via CameraX 1.5."
            hdrMode == PhotoHdrMode.ULTRA_HDR -> "Hardware Ultra HDR gainmap (richest highlights & natural color)."
            hdrMode == PhotoHdrMode.EXTENSION_HDR -> "Vendor multi-frame HDR extension."
            hdrMode == PhotoHdrMode.BRACKET_3 -> "3-frame EV bracket fusion with anchored blacks & S-curve contrast."
            hdrMode == PhotoHdrMode.SINGLE_FRAME -> "Single-frame anchored HDR tone map + contrast/vibrance preservation."
            stackEnabled -> "3-frame handheld burst stack for cleaner shadows & less noise."
            else -> "MAXIMIZE_QUALITY capture pipeline active."
        }
        Text(note, color = Tokens.Muted, fontSize = 11.sp)
    }
}

/** Compact Photo-mode Tools drawer grouping Zebra / Peaking / Histogram / Grid / Level. */
@Composable
fun BmToolsPanel(
    monitorConfig: MonitoringConfig,
    onUpdateMonitoring: (MonitoringConfig) -> Unit,
    guide: CompositionGuide,
    onGuide: (CompositionGuide) -> Unit,
    levelEnabled: Boolean,
    onLevel: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    BmSubMenu("Tools & Guides", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("Zebra", monitorConfig.zebraEnabled) {
                onUpdateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
            }
            ProChip("Peaking", monitorConfig.focusPeakingEnabled) {
                onUpdateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
            }
            ProChip("Histogram", monitorConfig.histogramEnabled) {
                onUpdateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
            }
            ProChip("Level", levelEnabled) { onLevel(!levelEnabled) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompositionGuide.entries.forEach { g ->
                ProChip(g.label, guide == g) { onGuide(g) }
            }
        }
    }
}

/** Compact Video-mode Scopes drawer grouping Zebra / Peaking / Histogram / Waveform / Parade / Vectorscope / False Color / Grid / Level. */
@Composable
fun BmScopesPanel(
    monitorConfig: MonitoringConfig,
    onUpdateMonitoring: (MonitoringConfig) -> Unit,
    paradeEnabled: Boolean,
    vectorscopeEnabled: Boolean,
    onScopes: (Boolean, Boolean) -> Unit,
    guide: CompositionGuide,
    onGuide: (CompositionGuide) -> Unit,
    levelEnabled: Boolean,
    onLevel: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    BmSubMenu("Scopes & Guides", onClose) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("Zebra", monitorConfig.zebraEnabled) {
                onUpdateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
            }
            ProChip("Peaking", monitorConfig.focusPeakingEnabled) {
                onUpdateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
            }
            ProChip("False Color", monitorConfig.falseColorEnabled) {
                onUpdateMonitoring(monitorConfig.copy(falseColorEnabled = !monitorConfig.falseColorEnabled))
            }
            ProChip("Level", levelEnabled) { onLevel(!levelEnabled) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("Histogram", monitorConfig.histogramEnabled) {
                onUpdateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
            }
            ProChip("Waveform", monitorConfig.waveformEnabled) {
                onUpdateMonitoring(monitorConfig.copy(waveformEnabled = !monitorConfig.waveformEnabled))
            }
            ProChip("Parade", paradeEnabled) { onScopes(!paradeEnabled, vectorscopeEnabled) }
            ProChip("Vector", vectorscopeEnabled) { onScopes(paradeEnabled, !vectorscopeEnabled) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompositionGuide.entries.forEach { g ->
                ProChip(g.label, guide == g) { onGuide(g) }
            }
        }
    }
}

/**
 * Full-screen in-app Quick Gallery Preview: swipeable pager, pinch-to-zoom, real PhotoExifReader
 * metadata overlay, Share button, external Open action, and Delete confirmation dialog.
 */
@Composable
fun QuickGalleryViewer(
    initialItems: List<MediaItemMetadata>,
    initialIndex: Int,
    controller: CameraXController,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val items = remember(initialItems) { mutableStateListOf<MediaItemMetadata>().apply { addAll(initialItems) } }
    if (items.isEmpty()) {
        onClose()
        return
    }
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, items.lastIndex),
        pageCount = { items.size },
    )
    var showExif by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<MediaItemMetadata?>(null) }

    val currentItem = items.getOrNull(pagerState.currentPage)
    val exif by produceState<PhotoExifMetadata?>(null, currentItem?.uri) {
        value = if (currentItem != null && !currentItem.isVideo) {
            withContext(Dispatchers.IO) { controller.photoExifReader.read(currentItem.uri) }
        } else null
    }
    val sidecar = remember(currentItem?.uri) { currentItem?.let { controller.clipSidecars.get(it.uri) } }

    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            var scale by remember(item.uri) { mutableFloatStateOf(1f) }
            var offset by remember(item.uri) { mutableStateOf(Offset.Zero) }
            val bitmap by produceState<android.graphics.Bitmap?>(null, item.uri) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val uri = Uri.parse(item.uri)
                        if (item.isVideo) {
                            ctx.contentResolver.loadThumbnail(uri, Size(1024, 1024), null)
                        } else {
                            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
                            var sample = 1
                            while (maxOf(opts.outWidth / sample, opts.outHeight / sample) > 1600) sample *= 2
                            val decOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                            ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, decOpts) }
                                ?: ctx.contentResolver.loadThumbnail(uri, Size(1024, 1024), null)
                        }
                    }.getOrNull()
                }
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(item.uri) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            offset = if (nextScale > 1.02f) offset + pan else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                    )
                } else {
                    Text(if (item.isRaw) "RAW preview unavailable" else "Loading…", color = Tokens.Muted, fontSize = 13.sp)
                }
                if (item.isVideo) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .clickable {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(Uri.parse(item.uri), item.mimeType)
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text("Play Video", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Top bar
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.62f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(currentItem?.displayName ?: "", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${pagerState.currentPage + 1} / ${items.size}", color = Tokens.Muted, fontSize = 11.sp)
            }
            Text(
                "Close",
                color = Tokens.Accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onClose).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        // Bottom info + actions bar
        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showExif && currentItem != null) {
                Text(
                    buildString {
                        append(if (currentItem.isVideo) "Video" else if (currentItem.isRaw) "RAW DNG" else "Photo")
                        currentItem.width?.let { w -> currentItem.height?.let { h -> append(" · ${w}×$h") } }
                        currentItem.sizeBytes?.let { append(" · %.1f MB".format(it / 1_048_576.0)) }
                        exif?.let { e ->
                            e.iso?.let { append("\nISO $it") }
                            e.exposureTimeSeconds?.let { append(" · ${it}s") }
                            e.fNumber?.let { append(" · f/%.1f".format(it)) }
                            e.focalLengthMm?.let { append(" · %.1fmm".format(it)) }
                            e.whiteBalanceAuto?.let { append(" · WB ${if (it) "Auto" else "Manual"}") }
                        }
                        sidecar?.let { sc ->
                            append("\nProfile ${sc.colorProfile.label}")
                            sc.lutTitle?.let { append(" · LUT $it") }
                            sc.kelvin?.let { append(" · ${it}K") }
                        }
                    },
                    color = Color(0xFFD0D3D6),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ProChip(if (showExif) "Hide Info" else "EXIF", showExif) { showExif = !showExif }
                ProChip("Open", false) {
                    currentItem?.let { item ->
                        runCatching {
                            ctx.startActivity(
                                Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(Uri.parse(item.uri), item.mimeType)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            )
                        }
                    }
                }
                ProChip("Share", false) {
                    currentItem?.let { item ->
                        runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = item.mimeType
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            ctx.startActivity(Intent.createChooser(send, "Share media"))
                        }
                    }
                }
                ProChip("Delete", false, accent = Tokens.Record) {
                    pendingDelete = currentItem
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Color(0xFF16191D),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFD0D3D6),
            title = { Text("Delete media?") },
            text = { Text("Permanently remove ${target.displayName} from this device?") },
            confirmButton = {
                TextButton(onClick = {
                    val ok = controller.mediaBrowser.delete(target.uri)
                    pendingDelete = null
                    if (ok) {
                        items.removeAll { it.uri == target.uri }
                        if (items.isEmpty()) onClose()
                    }
                }) {
                    Text("Delete", color = Tokens.Record, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = Tokens.Accent)
                }
            },
        )
    }
}
