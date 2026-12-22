package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrAndDiagnosticTest {
    @Test fun singleFrameToneMapLiftsShadowsAndCompressesHighlights() {
        val pixels = intArrayOf(
            0xFF101010.toInt(), // dark shadow (16)
            0xFF808080.toInt(), // mid gray (128)
            0xFFF0F0F0.toInt(), // bright highlight (240)
        )
        val params = HdrToneParams(shadowLift = 0.5f, highlightCompress = 0.5f, whitePoint = 1.4f, saturationBoost = 1.0f)
        HdrImageProcessor.applyToneMap(pixels, params)

        val shadowAfter = pixels[0] and 0xFF
        val highAfter = pixels[2] and 0xFF
        assertTrue("Expected shadow lifted > 16, got $shadowAfter", shadowAfter > 16)
        assertTrue("Expected highlight compressed <= 240, got $highAfter", highAfter <= 240)
    }

    @Test fun exposureFusionPrefersWellExposedPixels() {
        val dark = intArrayOf(0xFF050505.toInt(), 0xFF808080.toInt())   // pixel 0 crushed, pixel 1 ideal
        val bright = intArrayOf(0xFF828282.toInt(), 0xFFFCFCFC.toInt()) // pixel 0 ideal, pixel 1 clipped
        val fused = HdrImageProcessor.fuseExposures(listOf(dark, bright))
        val p0 = fused[0] and 0xFF
        val p1 = fused[1] and 0xFF
        assertTrue("Pixel 0 should favor bright (well-exposed): $p0", p0 in 110..150)
        assertTrue("Pixel 1 should favor dark (well-exposed): $p1", p1 in 110..150)
    }

    @Test fun diagnosticLogIsBoundedAndFormatted() {
        val log = DiagnosticLog(maxEntries = 3)
        log.log("CAM", "one", 1000L)
        log.log("CAM", "two", 2000L)
        log.log("CAM", "three", 3000L)
        log.log("CAM", "four", 4000L)
        val lines = log.dump().lines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("two"))
        assertTrue(lines[2].contains("four"))
    }

    @Test fun photoHdrModesFilterByHardwareAndPersist() {
        val noHw = PhotoHdrMode.supportedModes(null)
        assertEquals(listOf(PhotoHdrMode.OFF, PhotoHdrMode.SINGLE_FRAME, PhotoHdrMode.BRACKET_3), noHw)

        val pixelLens = LensCapabilities(
            cameraId = "0", isFront = false, hardwareLevel = HardwareLevel.LEVEL_3,
            videoQualities = listOf(VideoQuality.UHD), videoResolutions = emptyList(),
            photoResolutions = emptyList(), fpsRanges = emptyList(), resolutionFpsCombos = emptyList(),
            stabilizationModes = emptySet(), isoRange = null, shutterRangeNs = null,
            supportsManualExposure = true, focusDistance = FocusDistanceCapability(false, 0f),
            whiteBalanceModes = setOf(WhiteBalanceMode.AUTO, WhiteBalanceMode.MANUAL_KELVIN),
            supportsAeLock = true, supportsAwbLock = true, supportsFlatToneCurve = false,
            dynamicRanges = setOf(DynamicRangeType.SDR), raw = RawCapability(false, false),
            hasFlash = true, exposureRange = -6..6, exposureStepEv = 0.5f,
            minZoom = 0.6f, maxZoom = 8f, physicalLenses = emptyList(),
            supportsImageAnalysisWithVideo = true,
            supportsManualPostProcessing = true,
            supportsUltraHdr = true,
            supportsExtensionHdr = true,
        )
        val all = PhotoHdrMode.supportedModes(pixelLens)
        assertTrue(PhotoHdrMode.ULTRA_HDR in all)
        assertTrue(PhotoHdrMode.EXTENSION_HDR in all)

        val encoded = SettingsCodec.toMap(PersistedCameraSettings(photoHdrMode = PhotoHdrMode.ULTRA_HDR))
        assertEquals(PhotoHdrMode.ULTRA_HDR, SettingsCodec.fromMap(encoded).photoHdrMode)
    }
}
