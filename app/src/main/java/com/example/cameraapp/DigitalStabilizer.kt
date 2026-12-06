package com.example.cameraapp

import android.os.Handler
import android.os.Looper
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.abs

/**
 * Simple non-AI digital preview stabilizer.
 *
 * Estimates per-frame translation on a small grayscale center crop and applies
 * inverse translation + slight crop (by the caller) to stabilize the preview.
 * Best-effort; does not re-encode/record stabilized video, and does not need ML.
 */
class DigitalStabilizer(
    private val onShift: (dx: Float, dy: Float) -> Unit
) : ImageAnalysis.Analyzer {

    var active: Boolean = false

    private var prev: ByteArray? = null
    private var prevW: Int = 0
    private var prevH: Int = 0
    private val main = Handler(Looper.getMainLooper())

    // Tuning
    private val cropFraction = 0.5f      // use center 50% of frame
    private val search = 8               // +/- pixels to search
    private val downscale = 4            // sample every Nth pixel
    private val smoothing = 0.5f         // smooth shift

    private var smoothDx = 0f
    private var smoothDy = 0f

    private companion object {
        const val COARSE_STEP = 2
    }

    override fun analyze(image: ImageProxy) {
        try {
            process(image)
        } finally {
            image.close()
        }
    }

    /** Processes a frame without closing it, so one analyzer can share the ImageProxy. */
    fun process(image: ImageProxy) {
        try {
            if (!active) return
            val (cur, w, h) = toGrayscaleCenter(image)
            val p = prev
            if (p != null && prevW == w && prevH == h) {
                val (dx, dy) = estimateShift(p, cur, w, h)
                // invert motion; smooth
                smoothDx = smoothing * smoothDx + (1f - smoothing) * (-dx)
                smoothDy = smoothing * smoothDy + (1f - smoothing) * (-dy)
                val outX = smoothDx
                val outY = smoothDy
                main.post { onShift(outX, outY) }
            }
            prev = cur
            prevW = w
            prevH = h
        } catch (t: Throwable) {
            // ignore frames that can't be analyzed
        }
    }

    private fun toGrayscaleCenter(image: ImageProxy): Triple<ByteArray, Int, Int> {
        val srcW = image.width
        val srcH = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        val cropW = (srcW * cropFraction).toInt()
        val cropH = (srcH * cropFraction).toInt()
        val startX = (srcW - cropW) / 2
        val startY = (srcH - cropH) / 2

        val outW = (cropW / downscale).coerceAtLeast(1)
        val outH = (cropH / downscale).coerceAtLeast(1)
        val out = ByteArray(outW * outH)

        var idx = 0
        var oy = 0
        while (oy < outH) {
            val sy = startY + oy * downscale
            var ox = 0
            while (ox < outW) {
                val sx = startX + ox * downscale
                val pos = sy * rowStride + sx * pixelStride
                val v = if (pos in 0 until buffer.capacity()) (buffer.get(pos).toInt() and 0xFF) else 0
                out[idx++] = v.toByte()
                ox++
            }
            oy++
        }
        return Triple(out, outW, outH)
    }

    private fun estimateShift(prev: ByteArray, cur: ByteArray, w: Int, h: Int): Pair<Float, Float> {
        // Coarse-to-fine translation search. This cuts the per-frame work by
        // roughly 3x while still finding the same small hand-shake offsets.
        val margin = search + 1
        if (w <= margin * 2 || h <= margin * 2) return Pair(0f, 0f)

        var bestDx = 0
        var bestDy = 0
        var bestCost = Long.MAX_VALUE

        var dy = -search
        while (dy <= search) {
            var dx = -search
            while (dx <= search) {
                val cost = averageShiftCost(prev, cur, w, h, dx, dy, margin, COARSE_STEP)
                if (cost < bestCost) {
                    bestCost = cost
                    bestDx = dx
                    bestDy = dy
                }
                dx += COARSE_STEP
            }
            dy += COARSE_STEP
        }

        val refineLeft = (bestDx - COARSE_STEP).coerceAtLeast(-search)
        val refineRight = (bestDx + COARSE_STEP).coerceAtMost(search)
        val refineTop = (bestDy - COARSE_STEP).coerceAtLeast(-search)
        val refineBottom = (bestDy + COARSE_STEP).coerceAtMost(search)
        dy = refineTop
        while (dy <= refineBottom) {
            var dx = refineLeft
            while (dx <= refineRight) {
                val cost = averageShiftCost(prev, cur, w, h, dx, dy, margin, 1)
                if (cost < bestCost) {
                    bestCost = cost
                    bestDx = dx
                    bestDy = dy
                }
                dx++
            }
            dy++
        }
        return Pair(bestDx.toFloat(), bestDy.toFloat())
    }

    private fun averageShiftCost(
        prev: ByteArray,
        cur: ByteArray,
        w: Int,
        h: Int,
        dx: Int,
        dy: Int,
        margin: Int,
        step: Int
    ): Long {
        var cost = 0L
        var count = 0
        var y = margin
        while (y < h - margin) {
            var x = margin
            while (x < w - margin) {
                val a = prev[y * w + x].toInt() and 0xFF
                val b = cur[(y + dy) * w + (x + dx)].toInt() and 0xFF
                cost += abs(a - b)
                count++
                x += step
            }
            y += step
        }
        return if (count == 0) Long.MAX_VALUE else (cost * 1024L) / count
    }
}
