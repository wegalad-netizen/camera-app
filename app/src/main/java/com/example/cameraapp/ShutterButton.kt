package com.example.cameraapp

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.min

/**
 * Camera shutter with a pressed-in lens animation and a short capture pulse.
 * Drawn natively so it stays crisp at any density and animates without a bitmap.
 */
class ShutterButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        color = 0x33000000
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.2f)
        color = 0xF2FFFFFF.toInt()
    }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val innerEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
        color = 0x1F000000
    }

    private var innerScale = 1f
    private var ringPulse = 1f
    private var innerAnimator: ValueAnimator? = null
    private var ringAnimator: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - dp(7f)
        if (radius <= 0f) return

        val ringRadius = radius * ringPulse
        canvas.drawCircle(cx, cy, ringRadius + dp(1f), shadowPaint)
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)

        val innerRadius = ((radius - dp(7f)) * innerScale).coerceAtLeast(1f)
        innerPaint.shader = RadialGradient(
            cx,
            cy,
            innerRadius,
            intArrayOf(Color.WHITE, 0xFFF1F1F1.toInt()),
            floatArrayOf(0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, innerRadius, innerPaint)
        canvas.drawCircle(cx, cy, innerRadius - dp(0.4f), innerEdgePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                animateInner(0.82f, 90L, DecelerateInterpolator())
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isPressed) return super.onTouchEvent(event)
                isPressed = false
                animateInner(1f, 230L, OvershootInterpolator(1.5f))
                if (event.x >= 0f && event.x <= width && event.y >= 0f && event.y <= height) {
                    performClick()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                animateInner(1f, 180L, DecelerateInterpolator())
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        pulseRing()
        return true
    }

    private fun animateInner(target: Float, duration: Long, interpolator: android.animation.TimeInterpolator) {
        innerAnimator?.cancel()
        innerAnimator = ValueAnimator.ofFloat(innerScale, target).apply {
            this.duration = duration
            this.interpolator = interpolator
            addUpdateListener {
                innerScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun pulseRing() {
        ringAnimator?.cancel()
        ringAnimator = ValueAnimator.ofFloat(1f, 1.075f, 1f).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                ringPulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        innerAnimator?.cancel()
        ringAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
