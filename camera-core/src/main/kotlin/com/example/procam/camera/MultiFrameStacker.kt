package com.example.procam.camera

import kotlin.math.abs
import kotlin.math.min

data class FrameShift(val dx: Int, val dy: Int, val sad: Long)

/**
 * Pure-Kotlin handheld multi-frame burst aligner & ghost-rejecting temporal stacker.
 * - Estimates integer translation shift (dx, dy) against reference frame 0 via coarse-to-fine
 *   SAD block matching on subsampled luma.
 * - Rejects moving objects / motion ghosting with an inverse-delta Cauchy weight per pixel.
 * - Averages aligned frames in float accumulators to reduce noise (~sqrt(N)) while keeping
 *   sharp edges and highlight detail intact.
 */
object MultiFrameStacker {
    fun estimateShift(
        refArgb: IntArray,
        frameArgb: IntArray,
        width: Int,
        height: Int,
        maxShiftPx: Int = 12,
    ): FrameShift {
        if (width < 16 || height < 16 || refArgb.size < width * height || frameArgb.size < width * height) {
            return FrameShift(0, 0, 0L)
        }
        // Subsample by 4x on each axis for ultra-fast, cool alignment on mobile CPUs.
        val step = 4
        val sw = width / step
        val sh = height / step
        val refLuma = IntArray(sw * sh)
        val curLuma = IntArray(sw * sh)
        for (sy in 0 until sh) {
            val row = (sy * step) * width
            val outRow = sy * sw
            for (sx in 0 until sw) {
                val px = row + sx * step
                val rp = refArgb[px]
                val cp = frameArgb[px]
                refLuma[outRow + sx] = (77 * ((rp shr 16) and 0xFF) + 150 * ((rp shr 8) and 0xFF) + 29 * (rp and 0xFF)) shr 8
                curLuma[outRow + sx] = (77 * ((cp shr 16) and 0xFF) + 150 * ((cp shr 8) and 0xFF) + 29 * (cp and 0xFF)) shr 8
            }
        }

        val sMax = (maxShiftPx / step).coerceIn(1, 8)
        val margin = sMax + 1
        var bestDx = 0
        var bestDy = 0
        var bestSad = Long.MAX_VALUE

        for (dy in -sMax..sMax) {
            for (dx in -sMax..sMax) {
                var sad = 0L
                for (y in margin until sh - margin) {
                    val rRow = y * sw
                    val cRow = (y + dy) * sw
                    for (x in margin until sw - margin) {
                        sad += abs(refLuma[rRow + x] - curLuma[cRow + x + dx])
                    }
                }
                if (sad < bestSad) {
                    bestSad = sad
                    bestDx = dx * step
                    bestDy = dy * step
                }
            }
        }
        return FrameShift(bestDx, bestDy, bestSad)
    }

    /**
     * Aligns and merges 2+ ARGB frames of equal dimensions with ghost rejection.
     * Frame 0 serves as the reference frame so sharpness is always anchored cleanly.
     */
    fun stackFrames(
        frames: List<IntArray>,
        width: Int,
        height: Int,
        maxShiftPx: Int = 12,
        ghostThreshold: Float = 26f,
    ): IntArray {
        require(frames.isNotEmpty()) { "At least one frame required" }
        val count = width * height
        require(frames.all { it.size >= count }) { "Frames must match ${width}x${height}" }
        if (frames.size == 1) return frames[0].copyOf(count)

        val ref = frames[0]
        val shifts = frames.mapIndexed { idx, f ->
            if (idx == 0) FrameShift(0, 0, 0L) else estimateShift(ref, f, width, height, maxShiftPx)
        }

        val out = IntArray(count)
        val invThreshSq = 1f / (ghostThreshold.coerceAtLeast(8f) * ghostThreshold.coerceAtLeast(8f))
        val numFrames = frames.size

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                val rp = ref[idx]
                val rr = (rp shr 16) and 0xFF
                val rg = (rp shr 8) and 0xFF
                val rb = rp and 0xFF
                val refLum = (77 * rr + 150 * rg + 29 * rb) shr 8

                var wSum = 1f
                var rAcc = rr.toFloat()
                var gAcc = rg.toFloat()
                var bAcc = rb.toFloat()

                for (fi in 1 until numFrames) {
                    val shift = shifts[fi]
                    val sx = x + shift.dx
                    val sy = y + shift.dy
                    if (sx !in 0 until width || sy !in 0 until height) continue

                    val p = frames[fi][sy * width + sx]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    val lum = (77 * r + 150 * g + 29 * b) shr 8
                    val diff = (lum - refLum).toFloat()
                    // Cauchy ghost-rejection weight: identical/noisy static pixels merge strongly,
                    // moving subjects drop smoothly toward 0 so there is no double-image ghosting.
                    val w = 1f / (1f + diff * diff * invThreshSq * 3.0f)
                    if (w < 0.08f) continue

                    wSum += w
                    rAcc += r * w
                    gAcc += g * w
                    bAcc += b * w
                }

                val invW = 1f / wSum
                val or = min(255, (rAcc * invW).toInt().coerceAtLeast(0))
                val og = min(255, (gAcc * invW).toInt().coerceAtLeast(0))
                val ob = min(255, (bAcc * invW).toInt().coerceAtLeast(0))
                out[idx] = 0xFF000000.toInt() or (or shl 16) or (og shl 8) or ob
            }
        }
        return out
    }
}
