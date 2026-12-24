package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MultiFrameStackerTest {
    @Test fun estimatesTranslationShiftAndReducesNoiseWithGhostRejection() {
        val w = 32
        val h = 32
        val ref = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            // High-contrast anchor cross in the center + flat mid-gray background.
            val v = if (x in 14..18 && y in 8..24 || y in 14..18 && x in 8..24) 220 else 100
            0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        // Frame 1 shifted by (+4, 0) with mild background noise (+12).
        val shifted = IntArray(w * h) { i ->
            val x = (i % w - 4).coerceIn(0, w - 1)
            val y = i / w
            val base = ref[y * w + x] and 0xFF
            val noisy = if (base == 100) base + 12 else base
            0xFF000000.toInt() or (noisy shl 16) or (noisy shl 8) or noisy
        }
        val shift = MultiFrameStacker.estimateShift(ref, shifted, w, h, maxShiftPx = 8)
        assertEquals(4, shift.dx)
        assertEquals(0, shift.dy)

        // Ghost frame: same background + moving bright square in top-left corner.
        val ghost = ref.copyOf()
        for (y in 2..6) for (x in 2..6) ghost[y * w + x] = 0xFFFFFFFF.toInt()

        val stacked = MultiFrameStacker.stackFrames(listOf(ref, shifted, ghost), w, h, maxShiftPx = 8, ghostThreshold = 20f)
        // Moving object in top-left should be heavily rejected so pixel stays close to ref (100), not white (255).
        val corner = stacked[4 * w + 4] and 0xFF
        assertTrue("Expected ghost-rejected pixel near 100, got $corner", abs(corner - 100) < 25)
    }

    @Test fun subjectMaskBlurKeepsMaskedSubjectSharpAndBlursBackground() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            // High-frequency checkerboard everywhere.
            if (((x + y) and 1) == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        // Subject mask covers the left edge (x < 10) where an ellipse centered at (0.5, 0.5) would blur it.
        val mask = FloatArray(w * h) { i -> if ((i % w) < 10) 1.0f else 0.0f }
        val cfg = DepthBlurConfig(mode = BlurMode.PORTRAIT, strength = 1.0f, focalX = 0.5f, focalY = 0.5f)
        DepthBlurMath.applyPortraitBokehCpu(pixels, w, h, cfg, subjectMask = mask, maskWidth = w, maskHeight = h)

        val subjectPx = pixels[16 * w + 2] and 0xFF
        val bgPx = pixels[16 * w + 26] and 0xFF
        // Subject stays exact original (0 or 255); background is softened toward gray.
        assertTrue("Expected masked subject pixel sharp (0 or 255), got $subjectPx", subjectPx == 0 || subjectPx == 255)
        assertTrue("Expected background blurred away from pure black/white, got $bgPx", bgPx in 30..225)
    }

    @Test fun settingsPersistRawFormatAndMultiFrameStack() {
        val original = PersistedCameraSettings(
            photoFormat = PhotoFormat.RAW_PLUS_JPEG,
            multiFrameStackEnabled = true,
        )
        val restored = SettingsCodec.fromMap(SettingsCodec.toMap(original))
        assertEquals(PhotoFormat.RAW_PLUS_JPEG, restored.photoFormat)
        assertTrue(restored.multiFrameStackEnabled)
    }
}
