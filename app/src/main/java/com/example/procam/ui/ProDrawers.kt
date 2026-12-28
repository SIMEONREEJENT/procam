package com.example.procam.ui

import android.content.Intent
import android.net.Uri
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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

private val SheetBg = Color(0xF5111418)
private val SheetCardBg = Color(0xFF181C22)
private val SheetBorder = Color(0xFF282E38)
private val SheetChipBg = Color(0xFF1E232B)
private val SheetDivider = Color(0xFF232831)

/** Uniform compact chip used inside horizontal pickers and transport bar. */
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
            .background(if (selected) accent else SheetChipBg)
            .border(
                width = 0.6.dp,
                color = if (selected) accent else SheetBorder,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> Tokens.Muted.copy(alpha = 0.42f)
                selected -> Color.Black
                else -> Color.White
            },
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** Crisp elevated rounded sheet container for both top-bar and bottom-dock quick menus. */
@Composable
fun BmSubMenu(
    title: String,
    onClose: () -> Unit,
    badge: String? = null,
    badgeColor: Color = Tokens.Accent,
    isTopSheet: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = if (isTopSheet) {
        RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .clip(shape)
            .background(SheetBg)
            .border(0.8.dp, SheetBorder, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!isTopSheet) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(34.dp)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF3A414D)),
            )
        }

        // Clean header: title + optional live badge + Done pill
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (badge != null) {
                    Text(
                        badge,
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.14f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (actionLabel != null && onAction != null) {
                    Text(
                        actionLabel,
                        color = Tokens.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onAction)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(SheetChipBg)
                        .clickable(onClick = onClose)
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Done", color = Tokens.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        content()

        if (isTopSheet) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(34.dp)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF3A414D)),
            )
        }
    }
}

@Composable
private fun DrawerSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = Tokens.Muted,
        fontSize = 10.sp,
        letterSpacing = 0.9.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier,
    )
}

@Composable
private fun DrawerCardGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SheetCardBg)
            .border(0.6.dp, SheetDivider, RoundedCornerShape(12.dp)),
        content = content,
    )
}

@Composable
private fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0C0F13))
            .border(0.6.dp, SheetDivider, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (selected) Tokens.Accent else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(idx) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = when {
                        !enabled -> Tokens.Muted.copy(alpha = 0.4f)
                        selected -> Color.Black
                        else -> Color(0xFFD0D4DA)
                    },
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DrawerSwitchRow(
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
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                label,
                color = if (enabled) Color.White else Tokens.Muted.copy(alpha = 0.5f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Text(subtitle, color = Tokens.Muted, fontSize = 10.sp, lineHeight = 13.sp)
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
                uncheckedTrackColor = Color(0xFF282E38),
                uncheckedBorderColor = Color(0xFF3A414D),
            ),
            modifier = Modifier.graphicsLayer { scaleX = 0.86f; scaleY = 0.86f },
        )
    }
}

@Composable
private fun DrawerToggleTile(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Tokens.Accent.copy(alpha = 0.16f) else SheetCardBg)
            .border(0.7.dp, if (active) Tokens.Accent.copy(alpha = 0.65f) else SheetDivider, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (active) Tokens.Accent else Color(0xFF3E4552)),
        )
        Text(
            label,
            color = if (active) Color.White else Color(0xFFBFC5CE),
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BmSliderRow(
    label: String,
    valueText: String? = null,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    highlighted: Boolean,
    onChange: (Float) -> Unit,
    onFinish: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                color = if (highlighted) Color.White else Color(0xFFD0D4DA),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            if (valueText != null) {
                Text(
                    valueText,
                    color = if (highlighted) Tokens.Accent else Tokens.Muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onFinish,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Tokens.Accent,
                activeTrackColor = Tokens.Accent,
                inactiveTrackColor = Color(0xFF282E38),
            ),
            modifier = Modifier.fillMaxWidth().height(28.dp),
        )
    }
}

/** Dedicated Lens + Focus top sheet. */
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
        title = "Lens & Focus",
        onClose = onClose,
        badge = if (uiState.front) "Front" else activeLensLabel,
        isTopSheet = true,
        actionLabel = "Settings",
        onAction = {
            onClose()
            onOpenSettings()
        },
    ) {
        DrawerSectionLabel("Camera")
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

        HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
        DrawerSectionLabel("Manual Focus & Rack Pull")

        if (!m.focusDistanceDiopters.available || focusRange == null) {
            Text("Manual focus unavailable on this lens.", color = Tokens.Muted, fontSize = 11.sp)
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
                ProChip("Mark A", markA != null) {
                    controller.manualControls.focusPull.setMarkA(dist)
                    markA = dist
                }
                ProChip("Mark B", markB != null) {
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
                label = "Focus distance",
                valueText = "%.2f D".format(dist),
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

/** Dedicated Video-only FPS & Format top sheet. */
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

    BmSubMenu(
        title = "Video Format",
        onClose = onClose,
        badge = "${uiState.quality?.label ?: "Auto"} · ${vCfg.fps ?: "Auto"}",
        isTopSheet = true,
    ) {
        if (supportedFps.isNotEmpty()) {
            DrawerSectionLabel("Frame Rate")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProChip("Auto", vCfg.fps == null, !uiState.busy) {
                    controller.updateVideoConfig(vCfg.copy(fps = null))
                }
                supportedFps.forEach { fps ->
                    ProChip("${fps} fps", vCfg.fps == fps, !uiState.busy) {
                        controller.updateVideoConfig(vCfg.copy(fps = fps))
                    }
                }
            }
        }
        DrawerSectionLabel("Resolution")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            uiState.qualities.forEach { q ->
                ProChip(q.label, q == uiState.quality, !uiState.busy) { onSetQuality(q) }
            }
        }
        DrawerSectionLabel("Bitrate")
        SegmentedControl(
            options = VideoBitratePreset.entries.map { it.label },
            selectedIndex = VideoBitratePreset.entries.indexOf(vCfg.bitratePreset).coerceAtLeast(0),
            enabled = !uiState.busy,
            onSelect = { idx ->
                controller.updateVideoConfig(vCfg.copy(bitratePreset = VideoBitratePreset.entries[idx]))
            },
        )
        if (hasStab) {
            DrawerCardGroup {
                DrawerSwitchRow(
                    label = "Stabilization",
                    checked = vCfg.stabilization != StabilizationMode.OFF,
                    enabled = !uiState.busy,
                ) { on ->
                    controller.updateVideoConfig(
                        vCfg.copy(stabilization = if (on) StabilizationMode.STANDARD else StabilizationMode.OFF)
                    )
                }
            }
        }
        lastMeta?.let { meta ->
            Text(
                "Last clip: ${meta.width}×${meta.height} · ${meta.fps?.let { "%.1f".format(it) } ?: "?"} fps · ${meta.bitrateBps?.let { "%.1f Mbps".format(it / 1e6) } ?: "?"}",
                color = if (lastDiffs.isEmpty()) Tokens.Good else Tokens.Warn,
                fontSize = 11.sp,
            )
        }
    }
}

/** Dedicated Photo-only Ratio / Timer / Burst / Intervalometer top sheet. */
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
    var showInterval by remember { mutableStateOf(intervalRunning) }

    BmSubMenu(
        title = "Photo Timing & Ratio",
        onClose = onClose,
        badge = pCfg.aspectRatio.label,
        isTopSheet = true,
    ) {
        DrawerSectionLabel("Aspect Ratio")
        SegmentedControl(
            options = PhotoAspectRatio.entries.map { it.label },
            selectedIndex = PhotoAspectRatio.entries.indexOf(pCfg.aspectRatio).coerceAtLeast(0),
            enabled = !uiState.busy,
            onSelect = { idx ->
                controller.updatePhotoConfig(pCfg.copy(aspectRatio = PhotoAspectRatio.entries[idx]))
            },
        )
        DrawerSectionLabel("Self-Timer")
        SegmentedControl(
            options = PhotoTimer.entries.map { if (it == PhotoTimer.OFF) "Off" else it.label },
            selectedIndex = PhotoTimer.entries.indexOf(pCfg.timer).coerceAtLeast(0),
            enabled = !uiState.busy,
            onSelect = { idx ->
                controller.updatePhotoConfig(pCfg.copy(timer = PhotoTimer.entries[idx]))
            },
        )
        val burstChoices = listOf(1, 3, 5, 10)
        DrawerSectionLabel("Burst Count")
        SegmentedControl(
            options = burstChoices.map { if (it == 1) "Single" else "${it}x" },
            selectedIndex = burstChoices.indexOf(pCfg.burst.count).coerceAtLeast(0),
            enabled = !uiState.busy,
            onSelect = { idx ->
                controller.updatePhotoConfig(pCfg.copy(burst = pCfg.burst.copy(count = burstChoices[idx])))
            },
        )
        if (stackEnabled || hdrMode == PhotoHdrMode.BRACKET_3) {
            Text(
                "Burst > 1x automatically disables 3-Frame Stack / EV Bracket.",
                color = Tokens.Muted,
                fontSize = 10.sp,
            )
        }
        DrawerCardGroup {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { showInterval = !showInterval }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text("Intervalometer", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (intervalRunning) "Running" else if (showInterval) "Hide" else "${intervalSeconds}s × $intervalCount",
                    color = if (intervalRunning) Tokens.Record else Tokens.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            AnimatedVisibility(visible = showInterval) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        }
    }
}

/** Dedicated Shutter speed & angle top sheet. */
@Composable
fun BmShutterPanel(controller: CameraXController, onClose: () -> Unit) {
    val m by controller.manualControls.state.collectAsState()
    val vCfg by controller.activeVideoConfig.collectAsState()
    val metered by controller.manualControls.lastMeteredShutterNs.collectAsState()
    val fps = (vCfg.fps ?: 30).toFloat()
    val range = m.shutterRangeNs

    BmSubMenu(
        title = "Shutter",
        onClose = onClose,
        badge = if (m.shutterNs.mode == ControlMode.MANUAL) "Manual" else "Auto",
        isTopSheet = true,
    ) {
        if (!m.shutterNs.available || range == null) {
            Text("Manual shutter unavailable on this lens.", color = Tokens.Muted, fontSize = 11.sp)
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
                label = "Shutter speed",
                valueText = ShutterMath.formatShutterSpeed(activeNs),
                value = logVal,
                range = logMin..logMax,
                highlighted = m.shutterNs.mode == ControlMode.MANUAL,
                onChange = {
                    val ns = kotlin.math.exp(it.toDouble()).toLong().coerceIn(range.minNs, range.maxNs)
                    controller.manualControls.setShutterManual(ns)
                },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
            DrawerSectionLabel("Shutter Angle Presets")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShutterAnglePreset.entries.forEach { preset ->
                    ProChip(preset.label, false) { controller.manualControls.setShutterAngle(preset, fps) }
                }
            }
        }
    }
}

/** Dedicated ISO & EV top sheet. */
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

    BmSubMenu(
        title = "ISO & Exposure",
        onClose = onClose,
        badge = if (m.iso.mode == ControlMode.MANUAL) "Manual" else "Auto",
        isTopSheet = true,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProChip("Auto ISO", m.iso.mode == ControlMode.AUTO) { controller.manualControls.setIsoAuto() }
            if (m.supportsAeLock) {
                ProChip("AE Lock", m.aeLocked, enabled = !m.isManualExposureActive) {
                    controller.manualControls.setAeLock(!m.aeLocked)
                }
            }
        }
        if (m.iso.available && range != null) {
            val activeIso = m.iso.value ?: metered ?: range.min
            BmSliderRow(
                label = "Sensitivity",
                valueText = "ISO $activeIso",
                value = activeIso.toFloat(),
                range = range.min.toFloat()..range.max.toFloat(),
                highlighted = m.iso.mode == ControlMode.MANUAL,
                onChange = { controller.manualControls.setIsoManual(it.roundToInt()) },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
        } else {
            Text("Manual ISO unavailable on this lens.", color = Tokens.Muted, fontSize = 11.sp)
        }
        if (!m.isManualExposureActive && uiState.exposureRange.first < uiState.exposureRange.last) {
            BmSliderRow(
                label = "Exposure compensation",
                valueText = "EV ${if (uiState.exposure > 0) "+" else ""}${uiState.exposure}",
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

/** Dedicated White Balance / Kelvin / Tint top sheet. */
@Composable
fun BmWbPanel(controller: CameraXController, onClose: () -> Unit) {
    val m by controller.manualControls.state.collectAsState()
    val kelvin by controller.manualControls.manualKelvin.collectAsState()
    val tint by controller.manualControls.tint.collectAsState()
    val currentWb = m.whiteBalanceMode.value ?: WhiteBalanceMode.AUTO

    BmSubMenu(
        title = "White Balance",
        onClose = onClose,
        badge = if (currentWb == WhiteBalanceMode.MANUAL_KELVIN) "${kelvin}K" else currentWb.name.take(6).lowercase().replaceFirstChar { it.uppercase() },
        isTopSheet = true,
    ) {
        DrawerSectionLabel("Presets")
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
            DrawerSectionLabel("Temperature & Tint")
            BmSliderRow(
                label = "Temperature",
                valueText = "${kelvin}K",
                value = kelvin.toFloat(),
                range = WhiteBalanceKelvinMath.MIN_KELVIN.toFloat()..WhiteBalanceKelvinMath.MAX_KELVIN.toFloat(),
                highlighted = currentWb == WhiteBalanceMode.MANUAL_KELVIN,
                onChange = { controller.manualControls.setWhiteBalanceKelvinAndTint(it.roundToInt(), tint) },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
            BmSliderRow(
                label = "Tint (Green–Magenta)",
                valueText = "${tint.roundToInt()}",
                value = tint,
                range = WhiteBalanceKelvinMath.MIN_TINT..WhiteBalanceKelvinMath.MAX_TINT,
                highlighted = tint != 0f,
                onChange = { controller.manualControls.setWhiteBalanceKelvinAndTint(kelvin, it) },
                onFinish = { controller.manualControls.flushPendingHardwareState() },
            )
        }
    }
}

/**
 * Calm, tabbed Color & Tone drawer (Enhance | Profile | LUTs) so users see only
 * the controls they care about — zero stacked chip clutter!
 */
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
    var tab by remember { mutableIntStateOf(0) } // 0=Tone, 1=Profile, 2=LUTs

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

    val badgeText = when {
        activeLutName != null -> activeLutName!!.take(10)
        enhancePreset != EnhancePreset.OFF -> enhancePreset.label
        activeProfile != ColorProfile.SDR_STANDARD -> activeProfile.label.take(6)
        else -> null
    }

    BmSubMenu("Color & Tone", onClose, badge = badgeText) {
        // Primary tab bar keeps the drawer short and organized
        SegmentedControl(
            options = listOf("Tone", "Profile", "LUTs"),
            selectedIndex = tab,
            onSelect = { tab = it },
        )

        when (tab) {
            0 -> {
                DrawerSectionLabel("Look Preset")
                SegmentedControl(
                    options = EnhancePreset.entries.map { it.label },
                    selectedIndex = EnhancePreset.entries.indexOf(enhancePreset).coerceAtLeast(0),
                    onSelect = { idx -> controller.setEnhancePreset(EnhancePreset.entries[idx]) },
                )
                if (enhanceCfg.isActive) {
                    DrawerSectionLabel("Adjustments")
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SheetCardBg)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BmSliderRow("Contrast (Live)", "${(enhanceCfg.contrast * 100).roundToInt()}%", enhanceCfg.contrast, 0f..1f, enhanceCfg.contrast > 0.01f, {
                            controller.setEnhanceConfig(enhanceCfg.copy(contrast = it))
                        })
                        BmSliderRow("Vibrance (Live)", "${(enhanceCfg.vibrance * 100).roundToInt()}%", enhanceCfg.vibrance, 0f..1f, enhanceCfg.vibrance > 0.01f, {
                            controller.setEnhanceConfig(enhanceCfg.copy(vibrance = it))
                        })
                        BmSliderRow("Denoise", "${(enhanceCfg.denoise * 100).roundToInt()}%", enhanceCfg.denoise, 0f..1f, enhanceCfg.denoise > 0.01f, {
                            controller.setEnhanceConfig(enhanceCfg.copy(denoise = it))
                        })
                        BmSliderRow("Sharpen", "${(enhanceCfg.sharpen * 100).roundToInt()}%", enhanceCfg.sharpen, 0f..1f, enhanceCfg.sharpen > 0.01f, {
                            controller.setEnhanceConfig(enhanceCfg.copy(sharpen = it))
                        })
                    }
                } else {
                    Text(
                        "Pick Natural, Vivid, or Low Light to enable live GPU color grading and photo polish.",
                        color = Tokens.Muted,
                        fontSize = 11.sp,
                    )
                }
            }
            1 -> {
                DrawerSectionLabel("Sensor Color Profile")
                SegmentedControl(
                    options = profiles.map {
                        when (it) {
                            ColorProfile.SDR_STANDARD -> "Standard"
                            ColorProfile.HDR_HLG10 -> "HLG10"
                            ColorProfile.FLAT_TONE_CURVE -> "Flat"
                        }
                    },
                    selectedIndex = profiles.indexOf(activeProfile).coerceAtLeast(0),
                    onSelect = { idx -> controller.setColorProfile(profiles[idx]) },
                )
                Text(
                    when {
                        activeProfile == ColorProfile.FLAT_TONE_CURVE && activeLutFile == null ->
                            "Flat lifts shadows for color grading — switch to Standard for punchy direct color."
                        activeProfile == ColorProfile.HDR_HLG10 ->
                            "10-bit HLG HDR video capture when supported by this lens."
                        activeProfile == ColorProfile.FLAT_TONE_CURVE ->
                            "Flat tone curve paired with your active 3D LUT."
                        else ->
                            "Balanced Rec.709 color profile for ready-to-share photos and video."
                    },
                    color = if (activeProfile == ColorProfile.FLAT_TONE_CURVE && activeLutFile == null) Tokens.Warn else Tokens.Muted,
                    fontSize = 11.sp,
                )
            }
            2 -> {
                DrawerSectionLabel("3D .cube Looks")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Clean 2-column grid of LUTs (Off + built-ins + custom imports)
                    val allChoices = listOf<LutEntry?>(null) + lutEntries
                    allChoices.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { entry ->
                                val selected = if (entry == null) activeLutFile == null else activeLutFile == entry.fileName
                                DrawerToggleTile(
                                    label = entry?.title ?: "LUT Off",
                                    active = selected,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (entry == null) {
                                        controller.setLut(null, null)
                                        statusMsg = null
                                    } else {
                                        when (val res = controller.lutLibrary.loadSaved(entry.fileName)) {
                                            is LutParseResult.Success -> {
                                                controller.setLut(res.lut.copy(bakeIntoRecording = bakeIntoVideo), entry.fileName)
                                                statusMsg = "${if (entry.isBuiltIn) "Starter" else "Custom"}: ${res.lut.title}"
                                            }
                                            is LutParseResult.Error -> statusMsg = res.message
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                DrawerCardGroup {
                    if (activeLutFile != null) {
                        DrawerSwitchRow(
                            label = "Bake into recorded video",
                            subtitle = "Off = preview only",
                            checked = bakeIntoVideo,
                        ) { nextBake ->
                            val file = activeLutFile!!
                            val loaded = controller.lutLibrary.loadSaved(file)
                            if (loaded is LutParseResult.Success) {
                                controller.setLut(loaded.lut.copy(bakeIntoRecording = nextBake), file)
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ProChip("Import .cube", false) { importLauncher.launch(arrayOf("*/*")) }
                        val activeEntry = lutEntries.firstOrNull { it.fileName == activeLutFile }
                        if (activeEntry != null && !activeEntry.isBuiltIn) {
                            ProChip("Delete LUT", false, accent = Tokens.Record) {
                                if (controller.lutLibrary.deleteSaved(activeEntry.fileName)) {
                                    controller.setLut(null, null)
                                    lutEntries = controller.lutLibrary.listEntries()
                                    statusMsg = "Deleted ${activeEntry.title}"
                                }
                            }
                        }
                    }
                }
                statusMsg?.let { Text(it, color = Tokens.Muted, fontSize = 11.sp) }
            }
        }
    }
}

/** Clean Audio drawer with live meter, Record Audio switch, and collapsible limitation note. */
@Composable
fun BmAudioPanel(controller: CameraXController, onClose: () -> Unit) {
    val routing by controller.audioEngine.routing.collectAsState()
    val headphones by controller.audioEngine.headphones.collectAsState()
    val vCfg by controller.activeVideoConfig.collectAsState()
    var showNote by remember { mutableStateOf(false) }

    BmSubMenu(
        title = "Audio",
        onClose = onClose,
        badge = if (vCfg.audioEnabled) "On" else "Muted",
        badgeColor = if (vCfg.audioEnabled) Tokens.Good else Tokens.Record,
    ) {
        AudioMeterPill(controller.audioEngine.level)
        DrawerCardGroup {
            DrawerSwitchRow(
                label = "Record audio",
                subtitle = "Use the live Mute button while recording",
                checked = vCfg.audioEnabled,
            ) { on ->
                controller.updateVideoConfig(vCfg.copy(audioEnabled = on))
            }
            HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text("Headphones", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (headphones.connected) "Connected" else "Not connected",
                    color = if (headphones.connected) Tokens.Good else Tokens.Muted,
                    fontSize = 12.sp,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
            Row(
                Modifier.fillMaxWidth().clickable { showNote = !showNote }.padding(horizontal = 12.dp, vertical = 11.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text("Detected mic", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    routing.activeDevice?.name?.take(18) ?: "Built-in",
                    color = Tokens.Accent,
                    fontSize = 12.sp,
                )
            }
            AnimatedVisibility(visible = showNote) {
                Text(
                    "Android/CameraX Recorder manages microphone routing, manual gain, and wind suppression internally.",
                    color = Tokens.Muted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                )
            }
        }
        routing.lastEvent?.let { Text(it, color = Tokens.Warn, fontSize = 11.sp) }
    }
}

/** Clean Media Browser list opening QuickGalleryViewer. */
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

    BmSubMenu("Recent Media", onClose, badge = "${items.size}") {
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
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val idx = items.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
                                onOpenPreview(items, idx)
                            }
                            .padding(vertical = 7.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)).background(SheetCardBg)) {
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
                                },
                                color = Tokens.Muted,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                        ProChevronIcon(Tokens.Accent, size = 14.dp)
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                }
            }
        }
    }
}

/** Organized Depth & Bokeh drawer: segmented mode bar, aperture presets, clean switches, collapsible fine-tune. */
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
    var showFineTune by remember { mutableStateOf(false) }

    BmSubMenu(
        title = "Depth & Bokeh",
        onClose = onClose,
        badge = if (blur.isActive) blur.fStopLabel() else "Off",
        badgeColor = if (blur.isActive) Tokens.Accent else Tokens.Muted,
    ) {
        DrawerSectionLabel("Mode")
        SegmentedControl(
            options = BlurMode.entries.map { it.label },
            selectedIndex = BlurMode.entries.indexOf(blur.mode).coerceAtLeast(0),
            enabled = !uiState.busy,
            onSelect = { idx ->
                controller.setBlurConfig(blur.copy(mode = BlurMode.entries[idx]))
            },
        )

        if (blur.mode != BlurMode.OFF) {
            DrawerSectionLabel("Aperture")
            SegmentedControl(
                options = DepthBlurConfig.APERTURE_PRESETS.map { it.label },
                selectedIndex = DepthBlurConfig.APERTURE_PRESETS.indexOfFirst {
                    kotlin.math.abs(blur.strength - it.strength) < 0.08f
                },
                onSelect = { idx ->
                    controller.setBlurConfig(blur.copy(strength = DepthBlurConfig.APERTURE_PRESETS[idx].strength))
                },
            )
            BmSliderRow(
                label = "Blur strength",
                valueText = blur.fStopLabel(),
                value = blur.strength,
                range = 0f..1f,
                highlighted = blur.isActive,
                onChange = { controller.setBlurConfig(blur.copy(strength = it)) },
            )

            DrawerCardGroup {
                if (!activeExtBokeh) {
                    DrawerSwitchRow(
                        label = "ML person cutout",
                        subtitle = "Off = smooth elliptical depth zone",
                        checked = blur.useMlSegmentation,
                    ) { on ->
                        controller.setBlurConfig(blur.copy(useMlSegmentation = on))
                    }
                }
                if (blur.mode == BlurMode.CINEMATIC) {
                    if (!activeExtBokeh) HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                    DrawerSwitchRow(
                        label = "Bake into video",
                        subtitle = "Off = live preview only",
                        checked = blur.bakeIntoVideo,
                        enabled = !uiState.busy,
                    ) { on ->
                        controller.setBlurConfig(blur.copy(bakeIntoVideo = on))
                    }
                }
                if (blur.mode == BlurMode.PORTRAIT && hasDeviceBokeh) {
                    HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                    DrawerSwitchRow(
                        label = "Use device bokeh",
                        subtitle = "Hardware CameraX ExtensionMode.BOKEH",
                        checked = blur.preferDeviceBokeh,
                        enabled = !uiState.busy,
                    ) { on ->
                        controller.setBlurConfig(blur.copy(preferDeviceBokeh = on))
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showFineTune = !showFineTune }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Text("Fine-tune zone & highlights", color = Color(0xFFD0D4DA), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(if (showFineTune) "Hide" else "Show", color = Tokens.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                AnimatedVisibility(visible = showFineTune) {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BmSliderRow("Focus zone", "${(blur.focusRadius * 100).roundToInt()}%", blur.focusRadius, 0.10f..0.50f, false, {
                            controller.setBlurConfig(blur.copy(focusRadius = it))
                        })
                        BmSliderRow("Bokeh highlight boost", "${(blur.highlightBoost * 100).roundToInt()}%", blur.highlightBoost, 0f..1f, blur.highlightBoost > 0.01f, {
                            controller.setBlurConfig(blur.copy(highlightBoost = it))
                        })
                    }
                }
            }
        } else {
            Text("Choose Portrait for photos or Cinema for live video bokeh.", color = Tokens.Muted, fontSize = 11.sp)
        }
    }
}

/** Clean Face & Eye Tracking drawer using 3 distinct Switch rows. */
@Composable
fun BmFacePanel(controller: CameraXController, onClose: () -> Unit) {
    val ftCfg by controller.faceTrackingConfig.collectAsState()
    val faces by controller.detectedFaces.collectAsState()
    val lensCaps by controller.currentLensCapabilities.collectAsState()
    val hasFullFace = lensCaps?.faceDetectModes?.contains(FaceDetectMode.FULL) == true
    val hasAnyFace = (lensCaps?.maxFaceCount ?: 0) > 0 &&
        (lensCaps?.faceDetectModes?.any { it != FaceDetectMode.OFF } == true)

    BmSubMenu(
        title = "Face & Eye AF",
        onClose = onClose,
        badge = if (ftCfg.enabled) "${faces.size} detected" else "Off",
        badgeColor = if (faces.isNotEmpty()) Tokens.Good else if (ftCfg.enabled) Tokens.Accent else Tokens.Muted,
    ) {
        if (!hasAnyFace) {
            Text("Hardware face detection unavailable on this lens.", color = Tokens.Muted, fontSize = 12.sp)
        } else {
            DrawerCardGroup {
                DrawerSwitchRow(
                    label = "Face tracking",
                    subtitle = if (hasFullFace) "FULL mode with eye landmarks" else "SIMPLE mode with eye-line target",
                    checked = ftCfg.enabled,
                ) { nextOn ->
                    controller.setFaceTrackingConfig(
                        ftCfg.copy(
                            enabled = nextOn,
                            eyeAfEnabled = if (nextOn) true else ftCfg.eyeAfEnabled,
                        )
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                DrawerSwitchRow(
                    label = "Eye autofocus",
                    subtitle = "Locks focus onto nearest detected eye",
                    checked = ftCfg.eyeAfEnabled,
                    enabled = ftCfg.enabled,
                ) { on ->
                    controller.setFaceTrackingConfig(ftCfg.copy(eyeAfEnabled = on))
                }
                HorizontalDivider(thickness = 0.5.dp, color = SheetDivider)
                DrawerSwitchRow(
                    label = "Lock blur to face",
                    subtitle = "Keeps portrait blur centered on subject",
                    checked = ftCfg.linkBlurToFace,
                    enabled = ftCfg.enabled,
                ) { on ->
                    controller.setFaceTrackingConfig(ftCfg.copy(linkBlurToFace = on))
                }
            }
        }
    }
}

/** Organized HDR & Capture Format drawer with segmented bars + 3-Frame Stack switch. */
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

    val badge = when {
        pCfg.format != PhotoFormat.JPEG -> pCfg.format.label
        hdrMode != PhotoHdrMode.OFF -> hdrMode.label
        stackEnabled -> "Stack 3x"
        else -> "Standard"
    }

    BmSubMenu("HDR & Format", onClose, badge = badge) {
        DrawerSectionLabel("File Format")
        SegmentedControl(
            options = formats.map {
                when (it) {
                    PhotoFormat.JPEG -> "JPEG"
                    PhotoFormat.RAW_DNG -> "RAW (DNG)"
                    PhotoFormat.RAW_PLUS_JPEG -> "RAW + J"
                }
            },
            selectedIndex = formats.indexOf(pCfg.format).coerceAtLeast(0),
            enabled = !uiState.busy,
            onSelect = { idx ->
                controller.updatePhotoConfig(pCfg.copy(format = formats[idx]))
            },
        )

        DrawerSectionLabel("HDR Mode")
        SegmentedControl(
            options = hdrModes.map { if (it == PhotoHdrMode.OFF) "Off" else it.label },
            selectedIndex = hdrModes.indexOf(hdrMode).coerceAtLeast(0),
            enabled = !uiState.busy && pCfg.format == PhotoFormat.JPEG,
            onSelect = { idx ->
                controller.setPhotoHdrMode(hdrModes[idx])
            },
        )

        if (pCfg.format == PhotoFormat.JPEG) {
            DrawerCardGroup {
                DrawerSwitchRow(
                    label = "3-Frame noise stack",
                    subtitle = "Aligns & merges 3 shots for cleaner shadows",
                    checked = stackEnabled,
                    enabled = !uiState.busy,
                ) { on ->
                    controller.setMultiFrameStackEnabled(on)
                }
            }
        } else {
            Text("Unprocessed linear sensor DNG via CameraX 1.5.", color = Tokens.Muted, fontSize = 11.sp)
        }
    }
}

/** Compact Photo-mode Tools drawer using a clean 2-column grid of toggle tiles + guide picker. */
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
        DrawerSectionLabel("Exposure & Focus Aids")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrawerToggleTile("Zebra", monitorConfig.zebraEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
                }
                DrawerToggleTile("Peaking", monitorConfig.focusPeakingEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrawerToggleTile("Histogram", monitorConfig.histogramEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
                }
                DrawerToggleTile("Horizon Level", levelEnabled, Modifier.weight(1f)) {
                    onLevel(!levelEnabled)
                }
            }
        }
        DrawerSectionLabel("Composition Guide")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompositionGuide.entries.forEach { g ->
                ProChip(g.label, guide == g) { onGuide(g) }
            }
        }
    }
}

/** Compact Video-mode Scopes drawer using a clean 2-column grid of toggle tiles + guide picker. */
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
        DrawerSectionLabel("Monitoring Overlays")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrawerToggleTile("Zebra", monitorConfig.zebraEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(zebraEnabled = !monitorConfig.zebraEnabled))
                }
                DrawerToggleTile("Peaking", monitorConfig.focusPeakingEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(focusPeakingEnabled = !monitorConfig.focusPeakingEnabled))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrawerToggleTile("False Color", monitorConfig.falseColorEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(falseColorEnabled = !monitorConfig.falseColorEnabled))
                }
                DrawerToggleTile("Horizon Level", levelEnabled, Modifier.weight(1f)) {
                    onLevel(!levelEnabled)
                }
            }
        }
        DrawerSectionLabel("Live Scopes")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrawerToggleTile("Histogram", monitorConfig.histogramEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(histogramEnabled = !monitorConfig.histogramEnabled))
                }
                DrawerToggleTile("Waveform", monitorConfig.waveformEnabled, Modifier.weight(1f)) {
                    onUpdateMonitoring(monitorConfig.copy(waveformEnabled = !monitorConfig.waveformEnabled))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrawerToggleTile("RGB Parade", paradeEnabled, Modifier.weight(1f)) {
                    onScopes(!paradeEnabled, vectorscopeEnabled)
                }
                DrawerToggleTile("Vectorscope", vectorscopeEnabled, Modifier.weight(1f)) {
                    onScopes(paradeEnabled, !vectorscopeEnabled)
                }
            }
        }
        DrawerSectionLabel("Composition Guide")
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
