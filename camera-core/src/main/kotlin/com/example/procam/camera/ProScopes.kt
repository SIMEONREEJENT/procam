package com.example.procam.camera

/** Reusable buffer container for RGB Parade and Vectorscope analysis (zero per-frame alloc). */
class ColorScopeBuffers(
    val paradeColumns: Int = 64,
    val paradeBins: Int = 64,
    val vectorSize: Int = 64,
) {
    val paradeR: IntArray = IntArray(paradeColumns * paradeBins)
    val paradeG: IntArray = IntArray(paradeColumns * paradeBins)
    val paradeB: IntArray = IntArray(paradeColumns * paradeBins)
    val vectorscope: IntArray = IntArray(vectorSize * vectorSize)
}

data class ScopeTargetPoint(val label: String, val u: Float, val v: Float)

object ColorScopeAnalyzer {
    /** Approximate Rec.709 Cb/Cr target coordinates (normalized 0..1) for vectorscope graticule. */
    val REC709_TARGETS = listOf(
        ScopeTargetPoint("R", 0.400f, 0.935f),
        ScopeTargetPoint("Mg", 0.875f, 0.855f),
        ScopeTargetPoint("B", 0.935f, 0.435f),
        ScopeTargetPoint("Cy", 0.600f, 0.065f),
        ScopeTargetPoint("G", 0.125f, 0.145f),
        ScopeTargetPoint("Yl", 0.065f, 0.565f),
    )

    /** Skin tone reference line angle in degrees (Rec.709 / I-line). */
    const val SKIN_TONE_ANGLE_DEG = 123f

    /**
     * Populates RGB Parade and Vectorscope from downsampled Y, U(Cb), V(Cr) byte planes (0..255).
     * Assumes U/V are already sampled at the same [width] x [height] grid as Y.
     */
    fun analyzeYuv(
        yPlane: ByteArray,
        uPlane: ByteArray,
        vPlane: ByteArray,
        width: Int,
        height: Int,
        buffers: ColorScopeBuffers,
        computeParade: Boolean,
        computeVectorscope: Boolean,
    ) {
        val count = width * height
        require(yPlane.size >= count && uPlane.size >= count && vPlane.size >= count)

        if (computeParade) {
            buffers.paradeR.fill(0)
            buffers.paradeG.fill(0)
            buffers.paradeB.fill(0)
        }
        if (computeVectorscope) {
            buffers.vectorscope.fill(0)
        }

        val cols = buffers.paradeColumns
        val bins = buffers.paradeBins
        val vSize = buffers.vectorSize

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val i = row + x
                val yy = (yPlane[i].toInt() and 0xFF)
                val cb = (uPlane[i].toInt() and 0xFF)
                val cr = (vPlane[i].toInt() and 0xFF)

                if (computeParade) {
                    val c = cb - 128
                    val d = cr - 128
                    val r = (yy + 1.402f * d).toInt().coerceIn(0, 255)
                    val g = (yy - 0.344136f * c - 0.714136f * d).toInt().coerceIn(0, 255)
                    val b = (yy + 1.772f * c).toInt().coerceIn(0, 255)

                    val col = (x * cols) / width
                    buffers.paradeR[col * bins + (r * bins) / 256]++
                    buffers.paradeG[col * bins + (g * bins) / 256]++
                    buffers.paradeB[col * bins + (b * bins) / 256]++
                }
                if (computeVectorscope) {
                    val vx = (cb * vSize) / 256
                    val vy = ((255 - cr) * vSize) / 256
                    buffers.vectorscope[vy * vSize + vx]++
                }
            }
        }
    }
}

data class CleanScreenState(
    val cleanFeedEnabled: Boolean = false,
) {
    fun toggle(): CleanScreenState = copy(cleanFeedEnabled = !cleanFeedEnabled)
}

data class ExternalDisplayInfo(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshRateHz: Float,
    val isPresentation: Boolean,
)
