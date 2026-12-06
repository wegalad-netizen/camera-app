package com.example.cameraapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface

/**
 * Native photo filters. The original capture is never modified: when a filter is
 * selected, a separate filtered copy is written next to the original.
 */
object PhotoFilters {

    enum class Filter(val label: String, val tag: String) {
        NONE("None", "none"),
        BW("B&W", "bw"),
        SEPIA("Sepia", "sepia"),
        WARM("Warm", "warm"),
        COOL("Cool", "cool"),
        VIVID("Vivid", "vivid"),
        CYBER("Cyber", "cyber"),
        NEON("Neon", "neon"),
        INFERNO("Inferno", "inferno"),
        FROST("Frost", "frost"),
        NOIR("Noir", "noir"),
        SENTINEL("Sentinel", "sentinel");

        fun matrix(): ColorMatrix? = when (this) {
            NONE -> null

            BW -> ColorMatrix(
                floatArrayOf(
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            SEPIA -> ColorMatrix(
                floatArrayOf(
                    0.393f, 0.769f, 0.189f, 0f, 0f,
                    0.349f, 0.686f, 0.168f, 0f, 0f,
                    0.272f, 0.534f, 0.131f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            WARM -> ColorMatrix(
                floatArrayOf(
                    1.10f, 0f, 0f, 0f, 10f,
                    0f, 1.03f, 0f, 0f, 3f,
                    0f, 0f, 0.90f, 0f, -6f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            COOL -> ColorMatrix(
                floatArrayOf(
                    0.92f, 0f, 0f, 0f, -4f,
                    0f, 1.00f, 0f, 0f, 2f,
                    0f, 0f, 1.12f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            VIVID -> ColorMatrix().apply {
                setSaturation(1.55f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.06f, 0f, 0f, 0f, -6f,
                            0f, 1.06f, 0f, 0f, -6f,
                            0f, 0f, 1.06f, 0f, -6f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            // Teal-and-red split-tone look inspired by cyberpunk scenes.
            CYBER -> ColorMatrix().apply {
                setSaturation(1.25f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.05f, 0f, 0.06f, 0f, -6f,
                            0f, 1.00f, 0.04f, 0f, 2f,
                            0.05f, 0f, 1.14f, 0f, 8f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            // High-energy saturation and contrast for night scenes and RGB lighting.
            NEON -> ColorMatrix().apply {
                setSaturation(1.85f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.12f, 0f, 0f, 0f, -10f,
                            0f, 1.04f, 0f, 0f, -4f,
                            0f, 0f, 1.18f, 0f, -2f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            // Lava-warm reds with deeper blues for a dramatic gaming look.
            INFERNO -> ColorMatrix().apply {
                setSaturation(1.25f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.22f, 0f, 0f, 0f, -8f,
                            0f, 1.00f, 0f, 0f, -6f,
                            0f, 0f, 0.78f, 0f, -10f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            // Icy highlights with gently reduced saturation.
            FROST -> ColorMatrix().apply {
                setSaturation(0.88f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            0.90f, 0f, 0f, 0f, -2f,
                            0f, 1.02f, 0f, 0f, 4f,
                            0f, 0f, 1.20f, 0f, 12f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            // Punchy high-contrast monochrome.
            NOIR -> ColorMatrix().apply {
                setSaturation(0f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.28f, 0f, 0f, 0f, -36f,
                            0f, 1.28f, 0f, 0f, -36f,
                            0f, 0f, 1.28f, 0f, -36f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            // Camera Sentinel profile: crisp contrast, saturated colour and a red bias.
            SENTINEL -> ColorMatrix().apply {
                setSaturation(1.35f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.16f, 0f, 0f, 0f, -12f,
                            0f, 1.05f, 0f, 0f, -6f,
                            0f, 0f, 0.92f, 0f, -2f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
        }
    }

    /** Reads the EXIF orientation of an encoded image stream. */
    fun readOrientation(input: java.io.InputStream): Int = try {
        ExifInterface(input).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** Applies EXIF rotation/flip so the filtered copy is physically upright. */
    fun orient(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return source
        }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated !== source) source.recycle()
        return rotated
    }

    /** Returns a new filtered bitmap. The source bitmap is not modified. */
    fun apply(source: Bitmap, filter: Filter): Bitmap {
        val matrix = filter.matrix() ?: return source
        return applyMatrix(source, matrix)
    }

    /** Applies any combined color matrix to a copy of the source bitmap. */
    fun applyMatrix(source: Bitmap, matrix: ColorMatrix): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        Canvas(output).drawBitmap(source, 0f, 0f, paint)
        return output
    }
}
