package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProCinemaEnginesTest {
    @Test fun autoModeNeverOverridesAeAfAwbOrTonemapSoPhotoFlashWorks() {
        val autoState = ManualControlState(
            iso = ManualControl(available = true, mode = ControlMode.AUTO),
            shutterNs = ManualControl(available = true, mode = ControlMode.AUTO),
            focusDistanceDiopters = ManualControl(available = true, mode = ControlMode.AUTO),
            whiteBalanceMode = ManualControl(available = true, mode = ControlMode.AUTO, value = WhiteBalanceMode.AUTO),
            isoRange = IsoRange(50, 3200),
            shutterRangeNs = ShutterRangeNs(100_000L, 1_000_000_000L),
            focusRangeDiopters = 0f..10f,
            supportsAeLock = true,
            supportsAwbLock = true,
        )
        val plan = Camera2OverridePolicy.build(
            state = autoState,
            supportsFlatToneCurve = true,
            flatToneCurveRequested = false,
            previouslyHadFlatToneCurve = false,
        )
        assertFalse(plan.overrideAeModeOff)
        assertNull(plan.aeLock)
        assertFalse(plan.overrideAfModeOff)
        assertNull(plan.overrideWbMode)
        assertNull(plan.awbLock)
        assertNull(plan.overrideRgbGains)
        assertFalse(plan.overrideFlatToneCurve)
        assertFalse(plan.clearToneCurveToHighQuality)

        // Exiting flat tone curve clears back to HIGH_QUALITY once.
        val clearPlan = Camera2OverridePolicy.build(
            state = autoState,
            supportsFlatToneCurve = true,
            flatToneCurveRequested = false,
            previouslyHadFlatToneCurve = true,
        )
        assertTrue(clearPlan.clearToneCurveToHighQuality)

        // Manual ISO sets AE_MODE_OFF and passes values.
        val manual = ManualControlEngine.setIsoManual(autoState, 400, lastAutoShutterNs = 10_000_000L)
        val manualPlan = Camera2OverridePolicy.build(manual, true, false, false)
        assertTrue(manualPlan.overrideAeModeOff)
        assertEquals(400, manualPlan.iso)
        assertEquals(10_000_000L, manualPlan.shutterNs)
        assertEquals(false, manualPlan.aeLock)
    }

    @Test fun kelvinTintFocusPullZoomAndLensStops() {
        val warm = WhiteBalanceKelvinMath.gainsFor(3200, tint = 0f)
        val daylight = WhiteBalanceKelvinMath.gainsFor(5600, tint = 0f)
        assertTrue(warm.blue > daylight.blue) // tungsten compensation boosts blue

        val ref = RgbGains(red = 2.0f, greenEven = 1.0f, greenOdd = 1.0f, blue = 1.7f)
        val anchored5600 = WhiteBalanceKelvinMath.combineWithReference(5600, tint = 0f, referenceGains = ref)
        assertEquals(2.0f, anchored5600.red, 0.01f)
        assertEquals(1.0f, anchored5600.greenEven, 0.01f)
        assertEquals(1.7f, anchored5600.blue, 0.01f)
        val anchored3200 = WhiteBalanceKelvinMath.combineWithReference(3200, tint = 0f, referenceGains = ref)
        assertTrue(anchored3200.blue > anchored5600.blue)
        assertTrue(anchored3200.red < anchored5600.red)
        // Zero/NaN reference falls back safely to non-zero gains.
        val invalidRef = WhiteBalanceKelvinMath.combineWithReference(5600, 0f, RgbGains(0f, Float.NaN, 1f, 0f))
        assertTrue(WhiteBalanceKelvinMath.isValid(invalidRef))

        val manualWbState = ManualControlState(
            whiteBalanceMode = ManualControl(available = true, mode = ControlMode.MANUAL, value = WhiteBalanceMode.MANUAL_KELVIN),
            supportedWbModes = setOf(WhiteBalanceMode.AUTO, WhiteBalanceMode.MANUAL_KELVIN),
        )
        val manualWbPlan = Camera2OverridePolicy.build(
            state = manualWbState,
            supportsFlatToneCurve = false,
            flatToneCurveRequested = false,
            previouslyHadFlatToneCurve = false,
            manualKelvin = 4500,
            referenceGains = ref,
            supportsManualPostProcessing = true,
        )
        assertNotNull(manualWbPlan.overrideRgbGains)
        assertFalse(manualWbPlan.clearColorCorrectionToAuto)

        val blockedPlan = Camera2OverridePolicy.build(
            state = manualWbState,
            supportsFlatToneCurve = false,
            flatToneCurveRequested = false,
            previouslyHadFlatToneCurve = false,
            manualKelvin = 4500,
            supportsManualPostProcessing = false,
        )
        assertNull(blockedPlan.overrideRgbGains)

        val exitPlan = Camera2OverridePolicy.build(
            state = ManualControlState(whiteBalanceMode = ManualControl(available = true, mode = ControlMode.AUTO, value = WhiteBalanceMode.AUTO)),
            supportsFlatToneCurve = false,
            flatToneCurveRequested = false,
            previouslyHadFlatToneCurve = false,
            previouslyHadManualColorCorrection = true,
        )
        assertTrue(exitPlan.clearColorCorrectionToAuto)

        val pull = FocusPullController()
        pull.setMarkA(0f)
        pull.setMarkB(5f)
        assertTrue(pull.pullAToB(1000L, nowMs = 0L))
        assertEquals(2.5f, pull.sample(500L), 0.05f)
        assertEquals(5.0f, pull.sample(1000L), 0.001f)
        assertFalse(pull.pulling)

        val zoom = SmoothZoomController()
        assertEquals(1f, zoom.startRamp(1f, 99f, minZoom = 0.6f, maxZoom = 5f, durationMs = 500L, nowMs = 0L), 0.01f)
        assertEquals(5f, zoom.sample(500L), 0.001f)

        val stops = LensSelectorEngine.buildStops(
            LensCapabilities(
                cameraId = "0", isFront = false, hardwareLevel = HardwareLevel.FULL,
                videoQualities = listOf(VideoQuality.FHD), videoResolutions = emptyList(),
                photoResolutions = emptyList(), fpsRanges = emptyList(), resolutionFpsCombos = emptyList(),
                stabilizationModes = emptySet(), isoRange = null, shutterRangeNs = null,
                supportsManualExposure = false, focusDistance = FocusDistanceCapability(false, 0f),
                whiteBalanceModes = setOf(WhiteBalanceMode.AUTO), supportsAeLock = false, supportsAwbLock = false,
                supportsFlatToneCurve = false, dynamicRanges = setOf(DynamicRangeType.SDR),
                raw = RawCapability(false, false), hasFlash = true, exposureRange = 0..0, exposureStepEv = 0f,
                minZoom = 0.6f, maxZoom = 10f, physicalLenses = emptyList(), supportsImageAnalysisWithVideo = true,
            )
        )
        assertTrue(stops.any { it.category == LensCategory.ULTRAWIDE })
        assertTrue(stops.any { it.category == LensCategory.WIDE })
        assertTrue(stops.any { it.category == LensCategory.TELE })
    }

    @Test fun openGateTimecodeAndGuideRects() {
        val og = OpenGateDetector.detect(Size2D(4032, 3024), listOf(Size2D(3840, 2160), Size2D(4000, 3000)))
        assertTrue(og.supported)
        assertEquals(listOf(Size2D(4000, 3000)), og.openGateVideoSizes)

        val tc24 = TimecodeGenerator(TimecodeRate.FPS_24, TimecodeMode.RECORD_RUN)
        assertEquals("00:00:01:00", tc24.formatFrames(24))
        assertEquals("01:00:00:00", tc24.formatFrames(24L * 3600L))

        val tcDf = TimecodeGenerator(TimecodeRate.FPS_2997_DF, TimecodeMode.RECORD_RUN)
        // At frame 1800 in 29.97 DF, frames 00 and 01 of minute 01 are dropped -> 00:01:00;02
        assertEquals("00:01:00;02", tcDf.formatFrames(1800))

        val rect = GuideRectCalculator.aspectRect(16f / 9f, 2.39f)
        assertTrue(rect.top > 0.1f && rect.bottom < 0.9f)
        assertEquals(0f, rect.left, 0.001f)

        val safeTitle = GuideRectCalculator.forGuide(CompositionGuide.SAFE_TITLE_80, 9f / 16f)
        assertNotNull(safeTitle)
        assertEquals(0.10f, safeTitle!!.left, 0.001f)
        assertEquals(0.90f, safeTitle.right, 0.001f)
        assertNull(GuideRectCalculator.forGuide(CompositionGuide.RULE_OF_THIRDS, 9f / 16f))
    }

    @Test fun colorScopesAndAudioGain() {
        val w = 4; val h = 4
        val y = ByteArray(w * h) { 128.toByte() }
        val u = ByteArray(w * h) { 200.toByte() }
        val v = ByteArray(w * h) { 100.toByte() }
        val bufs = ColorScopeBuffers(paradeColumns = 4, paradeBins = 8, vectorSize = 8)
        ColorScopeAnalyzer.analyzeYuv(y, u, v, w, h, bufs, computeParade = true, computeVectorscope = true)
        assertEquals(w * h, bufs.paradeR.sum())
        assertEquals(w * h, bufs.vectorscope.sum())

        val gain = AudioGainConfig(gainDb = 6f, softLimiterEnabled = true)
        assertTrue(gain.linearMultiplier > 1.9f && gain.linearMultiplier < 2.1f)
        assertTrue(gain.applySample(1.0f) <= 1.0f) // soft limited
    }

    @Test fun workflowCloudQueueProfilesAndKeys() {
        val slate = SlateInfo(project = "Film 1!", reel = "a001", scene = "12a", take = 3)
        assertEquals("VID_FILM1_A001_S12A_T003_20261222", slate.baseFilename("VID", "20261222"))
        assertEquals(4, slate.nextTake().take)

        val queue = CloudUploadQueue() // unconfigured by default
        assertFalse(queue.isConfigured)
        queue.enqueue("1", "content://v/1", "clip1.mp4")
        assertNull(queue.processNext(isWifiConnected = true))

        val encoded = ProfileCodec.encode(RecordingPresets.defaults)
        val decoded = ProfileCodec.decode(encoded)
        assertEquals(RecordingPresets.defaults.size, decoded.size)
        assertEquals(RecordingPresets.CINEMA_24.name, decoded[0].name)

        assertEquals(HardwareActionResult.TOGGLE_RECORD, HardwareKeyHandler.resolve(HardwareKeyEvent.VOLUME_DOWN, VolumeButtonAction.SHUTTER_OR_RECORD, Mode.VIDEO))
        assertEquals(OrientationResolver.ROTATION_90, OrientationResolver.resolve(0, OrientationLockMode.LANDSCAPE_LEFT))
    }

    @Test fun multiCamProtocolAndSyncEngine() {
        val pkt = RemotePacket("secret123", RemoteCommand.SYNC_START, "123456", 999L)
        val decoded = RemoteProtocol.decode(RemoteProtocol.encode(pkt))
        assertNotNull(decoded)
        assertEquals(pkt, decoded)
        assertTrue(RemoteProtocol.authorize(decoded!!, "secret123"))
        assertFalse(RemoteProtocol.authorize(decoded, "wrong"))

        val sync = MultiCamSyncEngine()
        // Server clock is +50ms ahead of client clock; RTT = 10ms.
        val sample = sync.recordSyncSample(t0 = 1000L, t1 = 1055L, t2 = 1055L, t3 = 1010L)
        assertEquals(10L, sample.roundTripMs)
        assertEquals(50L, sync.estimatedOffsetMs)

        val localStart = sync.scheduleFromMaster(masterStartMs = 2050L, nowLocalMs = 1500L)
        assertEquals(2000L, localStart)
        assertFalse(sync.shouldFireNow(1999L))
        assertTrue(sync.shouldFireNow(2000L))
    }
}
