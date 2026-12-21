package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun sampleLens(
    id: String = "0",
    front: Boolean = false,
    hardwareLevel: HardwareLevel = HardwareLevel.FULL,
    fpsRanges: List<FpsRange> = listOf(FpsRange(24, 24), FpsRange(30, 30), FpsRange(30, 60)),
    hlg10: Boolean = true,
    flatCurve: Boolean = true,
    raw: Boolean = true,
    rawPlusJpeg: Boolean = true,
    isoRange: IsoRange? = IsoRange(50, 3200),
    shutterRange: ShutterRangeNs? = ShutterRangeNs(100_000L, 1_000_000_000L),
    manualExposure: Boolean = true,
    focusDistance: FocusDistanceCapability = FocusDistanceCapability(true, 10f),
    analysisWithVideo: Boolean = true,
) = LensCapabilities(
    cameraId = id,
    isFront = front,
    hardwareLevel = hardwareLevel,
    videoQualities = listOf(VideoQuality.UHD, VideoQuality.FHD, VideoQuality.HD),
    videoResolutions = listOf(Size2D(3840, 2160), Size2D(1920, 1080), Size2D(1280, 720)),
    photoResolutions = listOf(Size2D(4032, 3024), Size2D(3840, 2160)),
    fpsRanges = fpsRanges,
    resolutionFpsCombos = listOf(
        ResolutionFpsCombo(Size2D(3840, 2160), FpsRange(24, 24), VideoQuality.UHD),
        ResolutionFpsCombo(Size2D(3840, 2160), FpsRange(30, 30), VideoQuality.UHD),
        ResolutionFpsCombo(Size2D(1920, 1080), FpsRange(24, 24), VideoQuality.FHD),
        ResolutionFpsCombo(Size2D(1920, 1080), FpsRange(30, 30), VideoQuality.FHD),
        ResolutionFpsCombo(Size2D(1920, 1080), FpsRange(60, 60), VideoQuality.FHD),
    ),
    stabilizationModes = setOf(StabilizationMode.OFF, StabilizationMode.STANDARD, StabilizationMode.OPTICAL),
    isoRange = isoRange,
    shutterRangeNs = shutterRange,
    supportsManualExposure = manualExposure,
    focusDistance = focusDistance,
    whiteBalanceModes = setOf(WhiteBalanceMode.AUTO, WhiteBalanceMode.DAYLIGHT, WhiteBalanceMode.CLOUDY_DAYLIGHT),
    supportsAeLock = true,
    supportsAwbLock = true,
    supportsFlatToneCurve = flatCurve,
    dynamicRanges = if (hlg10) setOf(DynamicRangeType.SDR, DynamicRangeType.HLG10) else setOf(DynamicRangeType.SDR),
    raw = RawCapability(raw, rawPlusJpeg, if (raw) listOf(Size2D(4032, 3024)) else emptyList()),
    hasFlash = !front,
    exposureRange = -6..6,
    exposureStepEv = 1f / 3f,
    minZoom = 0.6f,
    maxZoom = 10f,
    physicalLenses = listOf(PhysicalLensInfo("2", 2.2f, 2.2f, 5.6f to 4.2f, false)),
    supportsImageAnalysisWithVideo = analysisWithVideo,
)

class EngineModulesTest {
    @Test fun capabilitiesAndSettingsCodecRoundTrip() {
        val lens = sampleLens()
        assertEquals(listOf(24, 30), lens.supportedVideoFps()) // only exact fixed ranges [24,24], [30,30]; [30,60] is variable

        val pixel10a = sampleLens(
            fpsRanges = listOf(
                FpsRange(15, 15), FpsRange(15, 24), FpsRange(24, 24),
                FpsRange(15, 30), FpsRange(24, 30), FpsRange(30, 30),
                FpsRange(15, 60), FpsRange(60, 60),
            )
        )
        assertEquals(listOf(24, 30, 60), pixel10a.supportedVideoFps()) // must NOT claim unsupported fixed 25 or 50!
        assertEquals(listOf(24, 30), lens.supportedVideoFps(Size2D(3840, 2160)))
        assertTrue(lens.isComboSupported(Size2D(1920, 1080), 60))
        assertFalse(lens.isComboSupported(Size2D(3840, 2160), 60))

        val diag = DiagnosticsFormatter.format(DeviceCapabilities("Pixel Test", 35, listOf(lens)))
        assertTrue(diag.contains("Hardware level: FULL"))
        assertTrue(diag.contains("RAW/DNG: yes"))

        val s = PersistedCameraSettings(
            mode = Mode.VIDEO,
            front = true,
            quality = VideoQuality.FHD,
            targetFps = 24,
            bitratePreset = VideoBitratePreset.HIGH,
            stabilization = StabilizationMode.STANDARD,
            dynamicRange = DynamicRangeType.HLG10,
            guide = CompositionGuide.ASPECT_239_1,
            activeProfileName = "Cinema 24",
        )
        assertEquals(s, SettingsCodec.fromMap(SettingsCodec.toMap(s)))
    }

    @Test fun videoEngineResolvesUnsupportedAndComparesActualMetadata() {
        val lens = sampleLens(hlg10 = false)
        val req = VideoConfig(
            quality = VideoQuality.UHD,
            resolution = Size2D(3840, 2160),
            fps = 60, // unsupported at 4K in sampleLens
            bitratePreset = VideoBitratePreset.HIGH,
            stabilization = StabilizationMode.PREVIEW, // unsupported
            dynamicRange = DynamicRangeType.HLG10, // unsupported
        )
        val res = VideoEngineRules.resolveConfig(req, lens)
        assertNull(res.effective.fps)
        assertEquals(StabilizationMode.OFF, res.effective.stabilization)
        assertEquals(DynamicRangeType.SDR, res.effective.dynamicRange)
        assertEquals(3, res.warnings.size)

        val actual = RecordedVideoMetadata(
            uri = "content://v/1",
            width = 1920,
            height = 1080,
            fps = 29.97f,
            bitrateBps = 20_000_000L,
            durationMs = 5000L,
            mimeType = "video/mp4",
            rotationDegrees = 90,
            isHdr = false,
            hasAudio = true,
        )
        val diffs = VideoEngineRules.compareWithActual(VideoConfig(resolution = Size2D(1080, 1920), fps = 24), actual)
        assertEquals(listOf("Frame rate"), diffs.map { it.field }) // rotated 1080x1920 matches!

        val pause = VideoPauseController()
        assertFalse(pause.onPaused(Recording.IDLE))
        assertTrue(pause.onPaused(Recording.RECORDING))
        assertEquals(VideoPauseState.PAUSED, pause.pauseState)
        assertTrue(pause.onResumed(Recording.RECORDING))
        assertEquals(VideoPauseState.ACTIVE, pause.pauseState)
    }

    @Test fun manualControlEngineAeInteractionAndReconcile() {
        val back = sampleLens()
        var m = ManualControlEngine.fromCapabilities(back)
        m = ManualControlEngine.setAeLock(m, true)
        assertTrue(m.aeLocked)

        // Setting ISO manual turns off AE lock and populates partner shutter.
        m = ManualControlEngine.setIsoManual(m, 800, lastAutoShutterNs = 20_000_000L)
        assertTrue(m.isManualExposureActive)
        assertFalse(m.aeLocked)
        assertEquals(800, m.iso.value)
        assertEquals(20_000_000L, m.shutterNs.value)
        assertEquals(180f, ShutterMath.shutterAngleDegrees(20_833_333L, 24f)!!, 1f)
        assertEquals("1/50", ShutterMath.formatShutterSpeed(20_000_000L))

        // Switching to a limited front lens clamps/resets unsupported controls.
        val front = sampleLens(id = "1", front = true, manualExposure = false, isoRange = null, shutterRange = null, focusDistance = FocusDistanceCapability(false, 0f))
        val reconciled = ManualControlEngine.reconcileForLens(m, front)
        assertFalse(reconciled.iso.available)
        assertFalse(reconciled.isManualExposureActive)
        assertFalse(reconciled.focusDistanceDiopters.available)

        // Returning both ISO and shutter to auto exits manual AE.
        val backAuto = ManualControlEngine.setExposureAllAuto(m)
        assertFalse(backAuto.isManualExposureActive)
    }

    @Test fun monitoringEngineAnalyzesAndDropsStaleFrames() {
        val dropper = FrameDropper()
        assertTrue(dropper.tryAcquire())
        assertFalse(dropper.tryAcquire())
        assertEquals(1L, dropper.droppedCount)
        dropper.release()
        assertEquals(1L, dropper.processedCount)

        val w = 8; val h = 8
        val luma = ByteArray(w * h) { if (it % w < 4) 252.toByte() else 10.toByte() }
        val buffers = LumaMonitoringBuffers(w, h, waveformColumns = 4, waveformBins = 4)
        val cfg = MonitoringConfig(histogramEnabled = true, waveformEnabled = true, zebraEnabled = true, focusPeakingEnabled = true, falseColorEnabled = true)
        LumaMonitoringAnalyzer.analyze(luma, buffers, cfg)
        assertEquals(32, buffers.clippedHighSamples)
        assertEquals(0, buffers.clippedLowSamples) // 10 > 5
        assertEquals(1.toByte(), buffers.zebraMask[0])
        assertEquals(0.toByte(), buffers.zebraMask[4])
        assertEquals(1.toByte(), buffers.peakingMask[1 * w + 4]) // vertical edge detected
        assertEquals(0xCCE53935.toInt(), buffers.falseColorArgb[0]) // red highlight
        assertEquals(MonitoringSupport.check(Mode.VIDEO, sampleLens(analysisWithVideo = false)).supported, false)
    }

    @Test fun audioEngineRoutingAndLevels() {
        val router = AudioInputRouter()
        val builtin = AudioInputDevice(1, "Built-in Mic", AudioInputType.BUILTIN)
        val usb = AudioInputDevice(2, "USB Mic", AudioInputType.USB)
        router.updateDevices(listOf(builtin, usb))
        assertEquals(builtin, router.state.activeDevice)

        router.selectDevice(2)
        assertEquals(usb, router.state.activeDevice)

        // Disconnect USB mic -> falls back cleanly to built-in with message.
        val after = router.updateDevices(listOf(builtin))
        assertEquals(builtin, after.activeDevice)
        assertNotNull(after.lastEvent)
        assertTrue(after.lastEvent!!.contains("disconnected"))

        val tracker = AudioLevelTracker()
        val quiet = tracker.fromAmplitude(0.1)
        assertFalse(quiet.clipping)
        assertEquals(-20f, quiet.rmsDbfs, 0.5f)
        val loud = tracker.fromAmplitude(0.99)
        assertTrue(loud.clipping)
    }

    @Test fun colorEngineCubeLutParserAndProfiles() {
        val cube = """
            TITLE "Identity 2"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()
        val parsed = CubeLutParser.parse(cube)
        assertTrue(parsed is LutParseResult.Success)
        val lut = (parsed as LutParseResult.Success).lut
        assertEquals("Identity 2", lut.title)
        assertFalse(lut.bakeIntoRecording)
        val out = LutTransform.apply(lut, 0.25f, 0.5f, 0.75f)
        assertEquals(0.25f, out[0], 0.001f)
        assertEquals(0.5f, out[1], 0.001f)
        assertEquals(0.75f, out[2], 0.001f)

        assertTrue(CubeLutParser.parse("LUT_1D_SIZE 4") is LutParseResult.Error)
        assertTrue(ColorEngineRules.supportedProfiles(sampleLens(hlg10 = false, flatCurve = false)) == listOf(ColorProfile.SDR_STANDARD))
        assertFalse(ColorProfile.FLAT_TONE_CURVE.label.contains("Log", ignoreCase = true))
    }

    @Test fun photoEngineRulesAndSequence() {
        val noRaw = sampleLens(raw = false, rawPlusJpeg = false)
        val res = PhotoEngineRules.resolveConfig(
            PhotoConfig(format = PhotoFormat.RAW_PLUS_JPEG, extensionMode = PhotoExtensionMode.HDR),
            noRaw,
            availableExtensions = setOf(PhotoExtensionMode.NONE, PhotoExtensionMode.HDR),
        )
        assertEquals(PhotoFormat.JPEG, res.effective.format)
        assertEquals(PhotoExtensionMode.HDR, res.effective.extensionMode)

        // When RAW is actually active, CameraX Extensions (HDR) must be disabled.
        val rawLens = sampleLens(raw = true, rawPlusJpeg = true)
        val rawRes = PhotoEngineRules.resolveConfig(
            PhotoConfig(format = PhotoFormat.RAW_PLUS_JPEG, extensionMode = PhotoExtensionMode.HDR),
            rawLens,
            availableExtensions = setOf(PhotoExtensionMode.NONE, PhotoExtensionMode.HDR),
        )
        assertEquals(PhotoFormat.RAW_PLUS_JPEG, rawRes.effective.format)
        assertEquals(PhotoExtensionMode.NONE, rawRes.effective.extensionMode)

        val seq = CaptureSequenceCoordinator()
        assertTrue(seq.start(timerSeconds = 2, burstCount = 3))
        assertFalse(seq.tickTimerSecond())
        assertTrue(seq.tickTimerSecond())
        assertTrue(seq.onShotCompleted())
        assertTrue(seq.onShotCompleted())
        assertFalse(seq.onShotCompleted())
        assertFalse(seq.active)
    }

    @Test fun productionToolsHealthAndLevel() {
        val level = LevelIndicatorMath.fromGravity(0f, 9.81f, 0f)
        assertTrue(level.isLevel)
        assertEquals(0f, level.rollDegrees, 0.1f)

        val warnings = SystemHealthRules.evaluate(
            mode = Mode.VIDEO,
            thermal = ThermalLevel.SEVERE,
            battery = BatterySnapshot(10, charging = false),
            freeBytes = 1_000_000_000L,
        )
        assertEquals(3, warnings.size)
        // Must NOT promise exact remaining recording time from free storage alone.
        assertFalse(warnings.any { it.message.contains("minutes left", ignoreCase = true) })
    }
}
