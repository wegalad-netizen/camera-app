package com.example.cameraapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.min

/**
 * Camera Sentinel badge for saved copies.
 *
 * The badge is drawn in the bottom-left corner and scales with the photo size.
 * It is never drawn over the original capture: the camera writes the original
 * first and this is applied only to the separate edited/watermarked copy.
 */
object PhotoWatermark {

    private const val TEXT = "CAMERA SENTINEL"
    private const val SUBTITLE = "SEEKER OF TRUTH"
    private const val BRAND_RED = 0xFFE60012.toInt()

    /** Returns a watermarked copy. The source bitmap is not modified. */
    fun apply(source: Bitmap): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Could not create watermark copy")
        draw(Canvas(output), output.width, output.height)
        return output
    }

    fun draw(canvas: Canvas, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val unit = min(width, height).toFloat()
        val margin = (unit * 0.032f).coerceAtLeast(16f)
        val titleSize = (unit * 0.029f).coerceIn(14f, 180f)
        val subSize = titleSize * 0.34f
        val spacing = titleSize * 0.16f
        val padH = titleSize * 0.42f
        val padV = titleSize * 0.38f
        val barWidth = (titleSize * 0.085f).coerceAtLeast(2f)
        val barGap = titleSize * 0.26f
        val radius = titleSize * 0.34f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            textSize = titleSize
            color = Color.WHITE
            setShadowLayer(titleSize * 0.08f, 0f, titleSize * 0.06f, 0x99000000.toInt())
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = subSize
            color = 0xE6FFFFFF.toInt()
        }
        val backdrop = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66000000
        }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (titleSize * 0.018f).coerceAtLeast(1f)
            color = 0x26FFFFFF
        }
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BRAND_RED
            style = Paint.Style.FILL
        }

        val titleWidth = titlePaint.measureText(TEXT)
        val subHeight = subPaint.fontMetrics.let { it.descent - it.ascent }
        val titleHeight = titlePaint.fontMetrics.let { it.descent - it.ascent }
        val contentHeight = subHeight + spacing + titleHeight
        val blockWidth = padH + barWidth + barGap + titleWidth + padH
        val blockHeight = contentHeight + padV * 2
        val left = margin
        val bottom = height - margin
        val top = bottom - blockHeight
        val block = RectF(left, top, left + blockWidth, bottom)

        canvas.drawRoundRect(block, radius, radius, backdrop)
        canvas.drawRoundRect(block, radius, radius, border)

        val barLeft = left + padH
        val barTop = top + padV
        canvas.drawRoundRect(
            RectF(barLeft, barTop, barLeft + barWidth, barTop + contentHeight),
            barWidth * 0.5f,
            barWidth * 0.5f,
            accent
        )

        val textX = barLeft + barWidth + barGap
        val subBase = top + padV - subPaint.fontMetrics.ascent
        val titleTop = top + padV + subHeight + spacing
        val titleBase = titleTop - titlePaint.fontMetrics.ascent
        canvas.drawText(SUBTITLE, textX, subBase, subPaint)
        canvas.drawText(TEXT, textX, titleBase, titlePaint)
    }
}
