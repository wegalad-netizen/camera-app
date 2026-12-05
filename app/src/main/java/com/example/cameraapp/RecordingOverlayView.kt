package com.example.cameraapp

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.min

/**
 * Animated recording frame: the edge and corner brackets expand on start,
 * breathe while recording, and retract on stop. It never blocks camera input.
 */
class RecordingOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(10f)
        color = Color.rgb(255, 59, 48)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        color = Color.rgb(255, 59, 48)
    }
    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(255, 74, 64)
    }
    private val frame = RectF()

    private var targetRecording = false
    private var progress = 0f
    private var pulse = 0f
    private var enterAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun setRecording(recording: Boolean) {
        if (recording == targetRecording) return
        targetRecording = recording
        enterAnimator?.cancel()
        pulseAnimator?.cancel()
        pulseAnimator = null

        if (recording) {
            pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1150L
                startDelay = 300L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        val end = if (recording) 1f else 0f
        enterAnimator = ValueAnimator.ofFloat(progress, end).apply {
            duration = if (recording) 360L else 220L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!targetRecording) {
                        progress = 0f
                        pulse = 0f
                        invalidate()
                    }
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (progress <= 0f || width == 0 || height == 0) return

        val inset = dp(12f)
        frame.set(inset, inset, width - inset, height - inset)
        val radius = dp(24f)

        glowPaint.alpha = (((14f + 22f * pulse) * progress).toInt()).coerceIn(0, 255)
        canvas.drawRoundRect(frame, radius, radius, glowPaint)

        borderPaint.alpha = (((92f + 62f * pulse) * progress).toInt()).coerceIn(0, 255)
        canvas.drawRoundRect(frame, radius, radius, borderPaint)

        bracketPaint.alpha = (220f * progress).toInt().coerceIn(0, 255)
        val left = inset + dp(4f)
        val top = inset + dp(4f)
        val right = width - inset - dp(4f)
        val bottom = height - inset - dp(4f)
        val arm = dp(22f) * progress + dp(2f)
        val shortSide = min(width, height).toFloat()
        val cappedArm = arm.coerceAtMost(shortSide * 0.08f)

        // Top-left
        canvas.drawLine(left, top + cappedArm, left, top, bracketPaint)
        canvas.drawLine(left, top, left + cappedArm, top, bracketPaint)
        // Top-right
        canvas.drawLine(right - cappedArm, top, right, top, bracketPaint)
        canvas.drawLine(right, top, right, top + cappedArm, bracketPaint)
        // Bottom-left
        canvas.drawLine(left, bottom - cappedArm, left, bottom, bracketPaint)
        canvas.drawLine(left, bottom, left + cappedArm, bottom, bracketPaint)
        // Bottom-right
        canvas.drawLine(right - cappedArm, bottom, right, bottom, bracketPaint)
        canvas.drawLine(right, bottom - cappedArm, right, bottom, bracketPaint)
    }

    override fun onDetachedFromWindow() {
        enterAnimator?.cancel()
        pulseAnimator?.cancel()
        enterAnimator = null
        pulseAnimator = null
        super.onDetachedFromWindow()
    }
}
