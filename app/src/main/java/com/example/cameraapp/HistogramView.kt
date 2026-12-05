package com.example.cameraapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.ln

/**
 * Small live luma histogram. Bin data arrives at a low rate from the camera
 * analyzer and is eased on screen so it never looks like a flickering chart.
 */
class HistogramView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val target = FloatArray(BIN_COUNT)
    private val shown = FloatArray(BIN_COUNT)
    private val path = Path()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.6f)
        color = Color.argb(30, 255, 255, 255)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.3f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(230, 245, 166, 35)
    }

    private var shader: LinearGradient? = null
    private var shaderHeight = 0
    private var animating = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    /** Must be called on the main thread. */
    fun submit(bins: IntArray) {
        if (bins.size != BIN_COUNT) return
        var max = 1
        for (bin in bins) if (bin > max) max = bin
        val scale = ln(1.0 + max).toFloat()
        for (i in 0 until BIN_COUNT) {
            target[i] = (ln(1.0 + bins[i]) / scale).toFloat().coerceIn(0f, 1f)
        }
        if (!animating) {
            animating = true
            postInvalidateOnAnimation()
        }
    }

    fun clear() {
        target.fill(0f)
        shown.fill(0f)
        animating = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        val left = dp(8f)
        val right = width - dp(8f)
        val top = dp(8f)
        val bottom = height - dp(7f)
        val chartWidth = right - left
        val chartHeight = bottom - top
        if (chartWidth <= 0f || chartHeight <= 0f) return

        val gridTop = top + chartHeight / 3f
        val gridBottom = top + chartHeight * 2f / 3f
        canvas.drawLine(left, gridTop, right, gridTop, gridPaint)
        canvas.drawLine(left, gridBottom, right, gridBottom, gridPaint)
        canvas.drawLine(left, bottom, right, bottom, gridPaint)

        var needsFrame = false
        for (i in 0 until BIN_COUNT) {
            val diff = target[i] - shown[i]
            if (abs(diff) > 0.002f) {
                shown[i] += diff * 0.30f
                needsFrame = true
            } else {
                shown[i] = target[i]
            }
        }

        path.reset()
        path.moveTo(left, bottom)
        for (i in 0 until BIN_COUNT) {
            val x = left + chartWidth * i / (BIN_COUNT - 1f)
            val y = bottom - shown[i] * chartHeight
            path.lineTo(x, y)
        }
        path.lineTo(right, bottom)
        path.close()

        if (shader == null || shaderHeight != height) {
            shader = LinearGradient(
                0f,
                top,
                0f,
                bottom,
                Color.argb(125, 245, 166, 35),
                Color.argb(0, 245, 166, 35),
                Shader.TileMode.CLAMP
            )
            shaderHeight = height
        }
        fillPaint.shader = shader
        canvas.drawPath(path, fillPaint)

        path.reset()
        for (i in 0 until BIN_COUNT) {
            val x = left + chartWidth * i / (BIN_COUNT - 1f)
            val y = bottom - shown[i] * chartHeight
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, strokePaint)

        animating = needsFrame
        if (needsFrame) postInvalidateOnAnimation()
    }

    private companion object {
        const val BIN_COUNT = 64
    }
}
