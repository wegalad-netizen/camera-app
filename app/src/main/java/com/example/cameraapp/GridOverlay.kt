package com.example.cameraapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Composition grid with three native styles. The golden-ratio and center
 * guides are useful for quick framing without changing the captured photo.
 */
class GridOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Style(val key: Int, val label: String) {
        OFF(0, "Grid"),
        THIRDS(1, "Grid: 3\u00d73"),
        GOLDEN(2, "Grid: Golden"),
        CENTER(3, "Grid: Center");

        fun next(): Style = values()[(ordinal + 1) % values().size]

        companion object {
            fun fromKey(key: Int): Style = values().firstOrNull { it.key == key } ?: OFF
        }
    }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255)
        strokeWidth = dp(0.9f)
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        strokeWidth = dp(1.2f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    var style: Style = Style.OFF
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Backwards-compatible switch used by older call sites. */
    var showGrid: Boolean
        get() = style != Style.OFF
        set(value) {
            style = if (value) Style.THIRDS else Style.OFF
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (style == Style.OFF || width == 0 || height == 0) return

        val w = width.toFloat()
        val h = height.toFloat()
        when (style) {
            Style.THIRDS -> {
                drawGuide(canvas, w / 3f, 0f, w / 3f, h)
                drawGuide(canvas, 2f * w / 3f, 0f, 2f * w / 3f, h)
                drawGuide(canvas, 0f, h / 3f, w, h / 3f)
                drawGuide(canvas, 0f, 2f * h / 3f, w, 2f * h / 3f)
            }

            Style.GOLDEN -> {
                drawGuide(canvas, w * 0.382f, 0f, w * 0.382f, h)
                drawGuide(canvas, w * 0.618f, 0f, w * 0.618f, h)
                drawGuide(canvas, 0f, h * 0.382f, w, h * 0.382f)
                drawGuide(canvas, 0f, h * 0.618f, w, h * 0.618f)
            }

            Style.CENTER -> {
                val cx = w / 2f
                val cy = h / 2f
                val arm = min(w, h) * 0.10f
                val gap = dp(7f)
                drawGuide(canvas, cx - arm, cy, cx - gap, cy)
                drawGuide(canvas, cx + gap, cy, cx + arm, cy)
                drawGuide(canvas, cx, cy - arm, cx, cy - gap)
                drawGuide(canvas, cx, cy + gap, cx, cy + arm)
                canvas.drawCircle(cx, cy, dp(2.2f), centerPaint)
            }

            Style.OFF -> Unit
        }
    }

    private fun drawGuide(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        canvas.drawLine(x1, y1, x2, y2, gridPaint)
    }
}
