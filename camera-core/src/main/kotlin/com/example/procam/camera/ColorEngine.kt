package com.example.procam.camera

/**
 * Honest color profile definitions:
 * - Never calls a tone curve "Log".
 * - HLG10 requires real 10-bit HLG hardware support.
 */
enum class ColorProfile(val label: String) {
    SDR_STANDARD("Standard (SDR)"),
    HDR_HLG10("HDR (HLG10)"),
    FLAT_TONE_CURVE("Flat (tone curve)"),
}

data class LutConfig(
    val title: String,
    val size: Int,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val data: FloatArray, // RGB triplets, length == size^3 * 3
    val bakeIntoRecording: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LutConfig) return false
        return title == other.title && size == other.size &&
            domainMin.contentEquals(other.domainMin) &&
            domainMax.contentEquals(other.domainMax) &&
            data.contentEquals(other.data) &&
            bakeIntoRecording == other.bakeIntoRecording
    }

    override fun hashCode(): Int {
        var r = title.hashCode()
        r = 31 * r + size
        r = 31 * r + domainMin.contentHashCode()
        r = 31 * r + domainMax.contentHashCode()
        r = 31 * r + data.contentHashCode()
        r = 31 * r + bakeIntoRecording.hashCode()
        return r
    }
}

sealed interface LutParseResult {
    data class Success(val lut: LutConfig) : LutParseResult
    data class Error(val message: String) : LutParseResult
}

object CubeLutParser {
    private const val MIN_SIZE = 2
    private const val MAX_SIZE = 65

    fun parse(content: String, fallbackTitle: String = "Untitled LUT"): LutParseResult {
        var title = fallbackTitle
        var size = -1
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        val values = mutableListOf<Float>()

        val lines = content.lineSequence()
        for ((index, raw) in lines.withIndex()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("TITLE") -> {
                    title = line.removePrefix("TITLE").trim().trim('"').ifEmpty { fallbackTitle }
                }
                line.startsWith("LUT_3D_SIZE") -> {
                    val parsed = line.removePrefix("LUT_3D_SIZE").trim().toIntOrNull()
                        ?: return LutParseResult.Error("Invalid LUT_3D_SIZE at line ${index + 1}")
                    if (parsed !in MIN_SIZE..MAX_SIZE) {
                        return LutParseResult.Error("LUT_3D_SIZE $parsed out of range ($MIN_SIZE..$MAX_SIZE)")
                    }
                    size = parsed
                }
                line.startsWith("LUT_1D_SIZE") -> {
                    return LutParseResult.Error("1D .cube LUTs are not supported; supply a 3D LUT (LUT_3D_SIZE)")
                }
                line.startsWith("DOMAIN_MIN") -> {
                    val parts = parseTriplet(line.removePrefix("DOMAIN_MIN"), index + 1)
                        ?: return LutParseResult.Error("Invalid DOMAIN_MIN at line ${index + 1}")
                    domainMin = parts
                }
                line.startsWith("DOMAIN_MAX") -> {
                    val parts = parseTriplet(line.removePrefix("DOMAIN_MAX"), index + 1)
                        ?: return LutParseResult.Error("Invalid DOMAIN_MAX at line ${index + 1}")
                    domainMax = parts
                }
                else -> {
                    val triplet = parseTriplet(line, index + 1)
                        ?: return LutParseResult.Error("Invalid RGB entry at line ${index + 1}: '$line'")
                    values.add(triplet[0])
                    values.add(triplet[1])
                    values.add(triplet[2])
                }
            }
        }

        if (size <= 0) return LutParseResult.Error("Missing LUT_3D_SIZE header")
        val expected = size * size * size * 3
        if (values.size != expected) {
            return LutParseResult.Error("Expected $expected float values for size $size LUT, found ${values.size}")
        }
        return LutParseResult.Success(
            LutConfig(
                title = title,
                size = size,
                domainMin = domainMin,
                domainMax = domainMax,
                data = values.toFloatArray(),
            )
        )
    }

    private fun parseTriplet(raw: String, lineNum: Int): FloatArray? {
        val tokens = raw.trim().split(Regex("\\s+"))
        if (tokens.size != 3) return null
        val r = tokens[0].toFloatOrNull() ?: return null
        val g = tokens[1].toFloatOrNull() ?: return null
        val b = tokens[2].toFloatOrNull() ?: return null
        if (!r.isFinite() || !g.isFinite() || !b.isFinite()) return null
        return floatArrayOf(r, g, b)
    }
}

object LutTransform {
    /** Trilinear 3D LUT lookup matching Adobe .cube R-fastest ordering. */
    fun apply(lut: LutConfig, rIn: Float, gIn: Float, bIn: Float): FloatArray {
        val n = lut.size
        val maxIdx = n - 1
        val rx = norm(rIn, lut.domainMin[0], lut.domainMax[0]) * maxIdx
        val gx = norm(gIn, lut.domainMin[1], lut.domainMax[1]) * maxIdx
        val bx = norm(bIn, lut.domainMin[2], lut.domainMax[2]) * maxIdx

        val r0 = rx.toInt().coerceIn(0, maxIdx)
        val g0 = gx.toInt().coerceIn(0, maxIdx)
        val b0 = bx.toInt().coerceIn(0, maxIdx)
        val r1 = (r0 + 1).coerceAtMost(maxIdx)
        val g1 = (g0 + 1).coerceAtMost(maxIdx)
        val b1 = (b0 + 1).coerceAtMost(maxIdx)
        val fr = rx - r0
        val fg = gx - g0
        val fb = bx - b0

        fun sample(ri: Int, gi: Int, bi: Int, c: Int): Float {
            val base = ((bi * n + gi) * n + ri) * 3
            return lut.data[base + c]
        }

        val out = FloatArray(3)
        for (c in 0..2) {
            val c000 = sample(r0, g0, b0, c)
            val c100 = sample(r1, g0, b0, c)
            val c010 = sample(r0, g1, b0, c)
            val c110 = sample(r1, g1, b0, c)
            val c001 = sample(r0, g0, b1, c)
            val c101 = sample(r1, g0, b1, c)
            val c011 = sample(r0, g1, b1, c)
            val c111 = sample(r1, g1, b1, c)
            val c00 = c000 + (c100 - c000) * fr
            val c10 = c010 + (c110 - c010) * fr
            val c01 = c001 + (c101 - c001) * fr
            val c11 = c011 + (c111 - c011) * fr
            val c0 = c00 + (c10 - c00) * fg
            val c1 = c01 + (c11 - c01) * fg
            out[c] = c0 + (c1 - c0) * fb
        }
        return out
    }

    private fun norm(v: Float, min: Float, max: Float): Float {
        val span = max - min
        if (span <= 0f) return 0f
        return ((v - min) / span).coerceIn(0f, 1f)
    }
}

object ColorEngineRules {
    /** Canonical flat-contrast tone curve control points (x, y) for Camera2 TONEMAP_MODE_CONTRAST_CURVE. */
    val FLAT_TONE_CURVE_POINTS: FloatArray = floatArrayOf(
        0.00f, 0.04f,
        0.10f, 0.16f,
        0.25f, 0.34f,
        0.50f, 0.54f,
        0.75f, 0.72f,
        0.90f, 0.84f,
        1.00f, 0.94f,
    )

    fun supportedProfiles(lens: LensCapabilities): List<ColorProfile> = buildList {
        add(ColorProfile.SDR_STANDARD)
        if (lens.supportsDynamicRange(DynamicRangeType.HLG10)) {
            add(ColorProfile.HDR_HLG10)
        }
        if (lens.supportsFlatToneCurve) {
            add(ColorProfile.FLAT_TONE_CURVE)
        }
    }

    fun resolveProfile(requested: ColorProfile, lens: LensCapabilities): ColorProfile =
        if (requested in supportedProfiles(lens)) requested else ColorProfile.SDR_STANDARD

    fun dynamicRangeFor(profile: ColorProfile): DynamicRangeType = when (profile) {
        ColorProfile.HDR_HLG10 -> DynamicRangeType.HLG10
        ColorProfile.SDR_STANDARD, ColorProfile.FLAT_TONE_CURVE -> DynamicRangeType.SDR
    }
}
