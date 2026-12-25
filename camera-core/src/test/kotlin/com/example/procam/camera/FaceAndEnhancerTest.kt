package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FaceAndEnhancerTest {
    @Test fun faceCoordinateMapperRotatesAndMirrorsCorrectly() {
        val back = FaceCoordinateMapper.mapPoint(
            rawX = 500f, rawY = 250f,
            arrayLeft = 0, arrayTop = 0, arrayWidth = 1000, arrayHeight = 1000,
            sensorOrientationDegrees = 90, isFrontMirrored = false,
        )
        assertEquals(0.75f, back.x, 0.001f)
        assertEquals(0.50f, back.y, 0.001f)

        val front = FaceCoordinateMapper.mapPoint(
            rawX = 500f, rawY = 250f,
            arrayLeft = 0, arrayTop = 0, arrayWidth = 1000, arrayHeight = 1000,
            sensorOrientationDegrees = 90, isFrontMirrored = true,
        )
        assertEquals(0.25f, front.x, 0.001f)
        assertEquals(0.50f, front.y, 0.001f)
    }

    @Test fun eyeAfPrefersEyeLandmarksAndAppliesHysteresis() {
        val faceWithEyes = DetectedFace(
            id = 1, score = 95,
            bounds = NormRect(0.3f, 0.2f, 0.7f, 0.7f),
            leftEye = NormPoint(0.42f, 0.38f),
            rightEye = NormPoint(0.58f, 0.38f),
        )
        val target = EyeAfTargetSelector.pickTarget(listOf(faceWithEyes), preferredX = 0.45f, preferredY = 0.40f)
        assertNotNull(target)
        assertEquals(0.42f, target!!.x, 0.001f)
        assertEquals(0.38f, target.y, 0.001f)
        assertFalse(EyeAfTargetSelector.shouldRefocus(target, NormPoint(0.43f, 0.39f)))
        assertTrue(EyeAfTargetSelector.shouldRefocus(target, NormPoint(0.58f, 0.38f)))

        // Simple face without eye landmarks falls back to upper-third eye line.
        val simpleFace = faceWithEyes.copy(leftEye = null, rightEye = null)
        val fallback = EyeAfTargetSelector.pickTarget(listOf(simpleFace))
        assertNotNull(fallback)
        assertEquals(0.38f, fallback!!.y, 0.01f)
    }

    @Test fun imageEnhancerSmoothsChromaNoiseAndSharpensEdges() {
        val w = 24
        val h = 24
        val noisy = IntArray(w * h) { i ->
            val x = i % w
            val v = if (x < 12) 100 else 150
            // Inject alternating red/blue chroma speckle on constant luma region.
            val r = (v + if ((i and 1) == 0) 20 else -20).coerceIn(0, 255)
            val b = (v + if ((i and 1) == 0) -20 else 20).coerceIn(0, 255)
            0xFF000000.toInt() or (r shl 16) or (v shl 8) or b
        }
        val origSpread = abs(((noisy[5 * w + 4] shr 16) and 0xFF) - ((noisy[5 * w + 5] shr 16) and 0xFF))

        ImageEnhancer.enhance(
            noisy, w, h,
            ImageEnhanceConfig(denoise = 0.85f, sharpen = 0f, clarity = 0f, microToneBalance = false),
        )
        val afterSpread = abs(((noisy[5 * w + 4] shr 16) and 0xFF) - ((noisy[5 * w + 5] shr 16) and 0xFF))
        assertTrue("Expected denoise to reduce chroma speckle ($origSpread -> $afterSpread)", afterSpread < origSpread)

        // Sharp edge increases local contrast with sharpen enabled.
        val edge = IntArray(w * h) { i ->
            val v = if (i % w < 12) 80 else 180
            0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        ImageEnhancer.enhance(
            edge, w, h,
            ImageEnhanceConfig(denoise = 0f, sharpen = 0.8f, clarity = 0.3f, microToneBalance = false),
        )
        val rightEdge = edge[12 * w + 12] and 0xFF
        val leftEdge = edge[12 * w + 11] and 0xFF
        assertTrue("Expected sharpened edge contrast ($leftEdge vs $rightEdge)", (rightEdge - leftEdge) > 100)
    }

    @Test fun camera2OverridePolicyLeavesNrAndEdgeUnsetInAuto() {
        val base = ManualControlState()
        val autoPlan = Camera2OverridePolicy.build(base, false, false, false)
        assertEquals(null, autoPlan.overrideNoiseReductionMode)
        assertEquals(null, autoPlan.overrideEdgeMode)
        assertEquals(null, autoPlan.overrideFaceDetectMode)

        val activePlan = Camera2OverridePolicy.build(
            base, false, false, false,
            noiseReductionMode = NoiseReductionSetting.MINIMAL,
            edgeMode = EdgeModeSetting.OFF,
            faceDetectMode = FaceDetectMode.FULL,
        )
        assertEquals(NoiseReductionSetting.MINIMAL, activePlan.overrideNoiseReductionMode)
        assertEquals(EdgeModeSetting.OFF, activePlan.overrideEdgeMode)
        assertEquals(FaceDetectMode.FULL, activePlan.overrideFaceDetectMode)

        val clearedPlan = Camera2OverridePolicy.build(
            base, false, false, false,
            faceDetectMode = FaceDetectMode.OFF,
            previouslyHadFaceDetect = true,
        )
        assertEquals(null, clearedPlan.overrideFaceDetectMode)
        assertTrue(clearedPlan.clearFaceDetectToOff)
    }

    @Test fun fillCenterProjectionAndLandmarkBoundsWork() {
        // 3:4 buffer (0.75) displayed on 9:18 phone view (0.5) crops 1/3 horizontally (1/6 each side).
        val center = FaceCoordinateMapper.projectToFillCenter(NormPoint(0.5f, 0.5f), srcAspect = 0.75f, dstAspect = 0.5f)
        assertEquals(0.5f, center.x, 0.001f)
        assertEquals(0.5f, center.y, 0.001f)
        val leftEdge = FaceCoordinateMapper.projectToFillCenter(NormPoint(1f / 6f, 0.5f), srcAspect = 0.75f, dstAspect = 0.5f)
        assertEquals(0.0f, leftEdge.x, 0.005f)

        assertTrue(FaceCoordinateMapper.isInsideActiveArray(500, 400, 4000, 3000))
        assertFalse(FaceCoordinateMapper.isInsideActiveArray(-1000, -1000, 4000, 3000))
    }

    @Test fun hdrFinishAfterFusionKeepsBlacksDeepAndEnhancesContrast() {
        // Washed-out gray image ranging 45..205 should stretch toward deep blacks & bright highlights.
        val pixels = IntArray(200) { i ->
            val v = 45 + (i * 160) / 199
            0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        HdrImageProcessor.finishAfterFusion(pixels)
        val dark = pixels.first() and 0xFF
        val bright = pixels.last() and 0xFF
        assertTrue("Expected deeper shadow anchor (< 28), got $dark", dark < 28)
        assertTrue("Expected brighter highlight anchor (> 235), got $bright", bright > 235)
    }

    @Test fun imageEnhancerVibranceBoostsMutedColor() {
        // Slightly tinted muted green-blue pixel.
        val pixels = IntArray(16 * 16) { 0xFF608078.toInt() }
        val origSpread = abs(((pixels[0] shr 8) and 0xFF) - ((pixels[0] shr 16) and 0xFF))
        ImageEnhancer.enhance(
            pixels, 16, 16,
            ImageEnhanceConfig(vibrance = 0.7f, contrast = 0f, denoise = 0f, sharpen = 0f, clarity = 0f),
        )
        val afterSpread = abs(((pixels[0] shr 8) and 0xFF) - ((pixels[0] shr 16) and 0xFF))
        assertTrue("Expected vibrance to increase chroma spread ($origSpread -> $afterSpread)", afterSpread > origSpread)
    }
}
