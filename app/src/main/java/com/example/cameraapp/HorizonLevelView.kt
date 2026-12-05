package com.example.cameraapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.min

/**
 * Real horizon level driven by the device rotation-vector sensor. The moving
 * line follows the world horizon and turns green when the phone is level.
 */
class HorizonLevelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), SensorEventListener {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.7f)
        strokeCap = Paint.Cap.ROUND
        color = AMBER
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        color = AMBER
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = AMBER
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.argb(0, 0, 230, 118)
    }

    private var active = false
    private var attached = false
    private var rollDegrees = 0f
    private var smoothedRoll = 0f
    private var hasReading = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun setActive(active: Boolean) {
        if (this.active == active) return
        this.active = active
        updateSensorRegistration()
    }

    private fun updateSensorRegistration() {
        val manager = sensorManager ?: return
        val sensor = rotationSensor ?: return
        if (active && attached) {
            manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            manager.unregisterListener(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        updateSensorRegistration()
    }

    override fun onDetachedFromWindow() {
        attached = false
        sensorManager?.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR &&
            event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR
        ) {
            return
        }
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.getOrientation(rotationMatrix, orientation)
        val target = Math.toDegrees(orientation[2].toDouble()).toFloat()
        if (!hasReading) {
            smoothedRoll = target
            hasReading = true
        } else {
            // Light low-pass filter removes hand shake while keeping the line responsive.
            smoothedRoll += (target - smoothedRoll) * 0.22f
        }
        rollDegrees = smoothedRoll
        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasReading || width == 0 || height == 0) return

        val cx = width / 2f
        val cy = height * 0.5f
        val halfLength = min(width * 0.30f, dp(124f))
        val gap = dp(13f)
        val roll = rollDegrees.coerceIn(-35f, 35f)
        val levelness = (1f - abs(roll) / 2.6f).coerceIn(0f, 1f)
        val color = ColorUtils.blendARGB(AMBER, LEVEL_GREEN, levelness * levelness)

        linePaint.color = color
        tickPaint.color = color
        dotPaint.color = color

        // Faint fixed reference so the moving line always has a target.
        canvas.drawCircle(cx, cy, dp(2.4f), dotPaint)
        canvas.drawLine(cx, cy - dp(7f), cx, cy + dp(7f), tickPaint)

        canvas.save()
        canvas.rotate(roll, cx, cy)
        canvas.drawLine(cx - halfLength, cy, cx - gap, cy, linePaint)
        canvas.drawLine(cx + gap, cy, cx + halfLength, cy, linePaint)
        canvas.drawLine(
            cx - halfLength, cy - dp(3.5f),
            cx - halfLength, cy + dp(3.5f),
            tickPaint
        )
        canvas.drawLine(
            cx + halfLength, cy - dp(3.5f),
            cx + halfLength, cy + dp(3.5f),
            tickPaint
        )
        canvas.restore()

        if (levelness > 0.05f) {
            haloPaint.color = ColorUtils.setAlphaComponent(
                LEVEL_GREEN,
                (150f * levelness).toInt().coerceIn(0, 255)
            )
            canvas.drawCircle(cx, cy, dp(9f), haloPaint)
        }
    }

    private companion object {
        const val AMBER = 0xFFF5A623.toInt()
        const val LEVEL_GREEN = 0xFF00E676.toInt()
    }
}
