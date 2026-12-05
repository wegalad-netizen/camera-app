package com.example.cameraapp

import android.graphics.ColorMatrix

/**
 * Manual color grading applied on top of an optional preset filter.
 *
 * Values are normalized to -1..1. The originals are never modified; the camera
 * preview and the separate filtered/graded copy use the resulting ColorMatrix.
 */
data class ColorGrading(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f
) {
    val isActive: Boolean
        get() = brightness != 0f || contrast != 0f || saturation != 0f ||
            warmth != 0f || tint != 0f

    /** Combined preset + grading matrix, or null when everything is neutral. */
    fun combinedWith(filter: PhotoFilters.Filter): ColorMatrix? {
        val filterMatrix = filter.matrix()
        val gradeMatrix = matrix()
        return when {
            filterMatrix == null -> gradeMatrix
            gradeMatrix == null -> filterMatrix
            else -> ColorMatrix().apply {
                set(filterMatrix)
                postConcat(gradeMatrix)
            }
        }
    }

    fun matrix(): ColorMatrix? {
        if (!isActive) return null
        val result = ColorMatrix()
        if (brightness != 0f) result.postConcat(brightnessMatrix())
        if (contrast != 0f) result.postConcat(contrastMatrix())
        if (warmth != 0f) result.postConcat(warmthMatrix())
        if (tint != 0f) result.postConcat(tintMatrix())
        if (saturation != 0f) result.postConcat(saturationMatrix())
        return result
    }

    private fun brightnessMatrix(): ColorMatrix {
        val offset = brightness * 100f
        return ColorMatrix(
            floatArrayOf(
                1f, 0f, 0f, 0f, offset,
                0f, 1f, 0f, 0f, offset,
                0f, 0f, 1f, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    private fun contrastMatrix(): ColorMatrix {
        val scale = 1f + contrast * 0.8f
        val offset = 128f * (1f - scale)
        return ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, offset,
                0f, scale, 0f, 0f, offset,
                0f, 0f, scale, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    private fun saturationMatrix(): ColorMatrix =
        ColorMatrix().apply { setSaturation((1f + saturation).coerceIn(0f, 2f)) }

    private fun warmthMatrix(): ColorMatrix {
        val red = 1f + warmth * 0.18f
        val blue = 1f - warmth * 0.18f
        val shift = warmth * 10f
        return ColorMatrix(
            floatArrayOf(
                red, 0f, 0f, 0f, shift,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, blue, 0f, -shift,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    private fun tintMatrix(): ColorMatrix {
        val green = 1f - tint * 0.15f
        val redBlue = 1f + tint * 0.04f
        return ColorMatrix(
            floatArrayOf(
                redBlue, 0f, 0f, 0f, 0f,
                0f, green, 0f, 0f, 0f,
                0f, 0f, redBlue, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }
}
