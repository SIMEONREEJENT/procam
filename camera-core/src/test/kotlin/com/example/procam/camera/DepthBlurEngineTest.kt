package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DepthBlurEngineTest {
    @Test fun fStopMappingIsMonotonicAndRoundTrips() {
        val wide = DepthBlurMath.fStopForStrength(1f)
        val mid = DepthBlurMath.fStopForStrength(0.5f)
        val closed = DepthBlurMath.fStopForStrength(0f)
        assertEquals(1.4f, wide, 0.05f)
        assertEquals(16.0f, closed, 0.1f)
        assertTrue(mid in wide..closed)
        assertEquals(0.5f, DepthBlurMath.strengthForFStop(mid), 0.02f)
    }

    @Test fun focalCenterStaysSharpWhileBackgroundBlurs() {
        val cfg = DepthBlurConfig(mode = BlurMode.PORTRAIT, strength = 0.8f, focalX = 0.5f, focalY = 0.5f, focusRadius = 0.2f, edgeSoftness = 0.2f)
        val centerW = DepthBlurMath.computeBlurWeight(0.5f, 0.5f, cfg, aspectRatio = 1f)
        val cornerW = DepthBlurMath.computeBlurWeight(0.0f, 0.0f, cfg, aspectRatio = 1f)
        assertEquals(0f, centerW, 0.001f)
        assertTrue("Expected corner blur weight > 0.7, got $cornerW", cornerW > 0.7f)

        val offCfg = cfg.copy(mode = BlurMode.OFF)
        assertEquals(0f, DepthBlurMath.computeBlurWeight(0f, 0f, offCfg, 1f), 0.001f)
        assertFalse(offCfg.isActive)
        assertFalse(offCfg.isRealTimeGpuActive)
    }

    @Test fun cpuBokehPreservesCenterAndSoftensBackgroundEdge() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h)
        // Checkerboard background + solid bright center marker
        for (y in 0 until h) {
            for (x in 0 until w) {
                val isCenter = x in 14..18 && y in 14..18
                pixels[y * w + x] = when {
                    isCenter -> 0xFFFFFFFF.toInt()
                    ((x + y) and 1) == 0 -> 0xFF000000.toInt()
                    else -> 0xFFFFFFFF.toInt()
                }
            }
        }
        val cfg = DepthBlurConfig(mode = BlurMode.PORTRAIT, strength = 0.9f, focalX = 0.5f, focalY = 0.5f, focusRadius = 0.16f, edgeSoftness = 0.15f)
        DepthBlurMath.applyPortraitBokehCpu(pixels, w, h, cfg)

        // Center pixel stays pure white.
        val center = pixels[16 * w + 16] and 0xFF
        assertEquals(255, center)

        // Corner checkerboard pixel softens toward gray (no longer pure 0 or 255).
        val corner = pixels[0] and 0xFF
        assertTrue("Expected corner blurred away from 0, got $corner", corner > 25)
    }
}
