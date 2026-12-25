package com.example.procam.camera

import kotlin.math.abs
import kotlin.math.hypot

enum class FaceDetectMode(val label: String) {
    OFF("Off"),
    SIMPLE("Simple"),
    FULL("Full (Eyes)"),
}

data class NormPoint(val x: Float, val y: Float)

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val area: Float get() = width * height
}

data class DetectedFace(
    val id: Int,
    val score: Int,
    val bounds: NormRect,
    val leftEye: NormPoint? = null,
    val rightEye: NormPoint? = null,
    val mouth: NormPoint? = null,
)

data class FaceTrackingConfig(
    val enabled: Boolean = false,
    val eyeAfEnabled: Boolean = true,
    val linkBlurToFace: Boolean = true,
)

/**
 * Pure coordinate mapper from Camera2 sensor active-array coordinates into normalized
 * portrait viewfinder coordinates (0..1, origin top-left), accounting for sensor rotation,
 * front-camera mirroring, and PreviewView FILL_CENTER aspect-ratio cropping.
 */
object FaceCoordinateMapper {
    fun isInsideActiveArray(rawX: Int, rawY: Int, arrayWidth: Int, arrayHeight: Int): Boolean {
        if (arrayWidth <= 0 || arrayHeight <= 0) return false
        return rawX in 0..arrayWidth && rawY in 0..arrayHeight
    }

    fun mapPoint(
        rawX: Float,
        rawY: Float,
        arrayLeft: Int,
        arrayTop: Int,
        arrayWidth: Int,
        arrayHeight: Int,
        sensorOrientationDegrees: Int,
        isFrontMirrored: Boolean,
    ): NormPoint {
        val w = arrayWidth.coerceAtLeast(1).toFloat()
        val h = arrayHeight.coerceAtLeast(1).toFloat()
        val u = ((rawX - arrayLeft) / w).coerceIn(0f, 1f)
        val v = ((rawY - arrayTop) / h).coerceIn(0f, 1f)

        val normRot = ((sensorOrientationDegrees % 360) + 360) % 360
        var rx: Float
        var ry: Float
        when (normRot) {
            90 -> {
                rx = 1f - v
                ry = u
            }
            180 -> {
                rx = 1f - u
                ry = 1f - v
            }
            270 -> {
                rx = v
                ry = 1f - u
            }
            else -> {
                rx = u
                ry = v
            }
        }
        if (isFrontMirrored) {
            rx = 1f - rx
        }
        return NormPoint(rx.coerceIn(0f, 1f), ry.coerceIn(0f, 1f))
    }

    fun mapRect(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        arrayLeft: Int,
        arrayTop: Int,
        arrayWidth: Int,
        arrayHeight: Int,
        sensorOrientationDegrees: Int,
        isFrontMirrored: Boolean,
    ): NormRect {
        val p1 = mapPoint(left.toFloat(), top.toFloat(), arrayLeft, arrayTop, arrayWidth, arrayHeight, sensorOrientationDegrees, isFrontMirrored)
        val p2 = mapPoint(right.toFloat(), bottom.toFloat(), arrayLeft, arrayTop, arrayWidth, arrayHeight, sensorOrientationDegrees, isFrontMirrored)
        return NormRect(
            left = minOf(p1.x, p2.x),
            top = minOf(p1.y, p2.y),
            right = maxOf(p1.x, p2.x),
            bottom = maxOf(p1.y, p2.y),
        )
    }

    /**
     * Projects a normalized point from the rotated camera buffer aspect ratio (e.g. 3:4)
     * into a PreviewView using FILL_CENTER scaling (e.g. 9:19.5), compensating for cropped margins.
     */
    fun projectToFillCenter(
        pt: NormPoint,
        srcAspect: Float,
        dstAspect: Float,
    ): NormPoint {
        if (srcAspect <= 0.01f || dstAspect <= 0.01f) return pt
        return if (srcAspect > dstAspect) {
            // Buffer is wider than view -> left/right edges are cropped symmetrically.
            val visibleW = dstAspect / srcAspect
            val cropX = (1f - visibleW) * 0.5f
            NormPoint((pt.x - cropX) / visibleW, pt.y)
        } else {
            // Buffer is taller than view -> top/bottom edges are cropped symmetrically.
            val visibleH = srcAspect / dstAspect
            val cropY = (1f - visibleH) * 0.5f
            NormPoint(pt.x, (pt.y - cropY) / visibleH)
        }
    }

    fun projectRectToFillCenter(
        rect: NormRect,
        srcAspect: Float,
        dstAspect: Float,
    ): NormRect {
        val tl = projectToFillCenter(NormPoint(rect.left, rect.top), srcAspect, dstAspect)
        val br = projectToFillCenter(NormPoint(rect.right, rect.bottom), srcAspect, dstAspect)
        return NormRect(
            left = minOf(tl.x, br.x),
            top = minOf(tl.y, br.y),
            right = maxOf(tl.x, br.x),
            bottom = maxOf(tl.y, br.y),
        )
    }
}

/** Selects the best Eye-AF / portrait-blur focus target with simple hysteresis to prevent focus hunting. */
object EyeAfTargetSelector {
    fun pickBestFace(faces: List<DetectedFace>, preferredX: Float = 0.5f, preferredY: Float = 0.42f): DetectedFace? {
        if (faces.isEmpty()) return null
        return faces.maxByOrNull { f ->
            val d = hypot(f.bounds.centerX - preferredX, f.bounds.centerY - preferredY)
            f.bounds.area * 2.5f - d * 0.25f + (f.score / 250f)
        }
    }

    fun pickTarget(faces: List<DetectedFace>, preferredX: Float = 0.5f, preferredY: Float = 0.42f): NormPoint? {
        val bestFace = pickBestFace(faces, preferredX, preferredY) ?: return null
        val eyes = listOfNotNull(bestFace.leftEye, bestFace.rightEye)
        if (eyes.isNotEmpty()) {
            return eyes.minByOrNull { e -> hypot(e.x - preferredX, e.y - preferredY) }
        }
        // Fallback when hardware reports SIMPLE face boxes without eye landmarks: upper-third eye line.
        val eyeY = (bestFace.bounds.top + bestFace.bounds.height * 0.36f).coerceIn(0.05f, 0.95f)
        return NormPoint(bestFace.bounds.centerX.coerceIn(0.05f, 0.95f), eyeY)
    }

    fun shouldRefocus(previous: NormPoint?, candidate: NormPoint, minDelta: Float = 0.04f): Boolean {
        if (previous == null) return true
        return abs(candidate.x - previous.x) > minDelta || abs(candidate.y - previous.y) > minDelta
    }
}
