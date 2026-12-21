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
}
