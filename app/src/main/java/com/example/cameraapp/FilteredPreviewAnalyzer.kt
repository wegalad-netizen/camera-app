package com.example.cameraapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Produces a live filtered preview frame for the selected photo filter.
 *
 * Frames come from the existing ImageAnalysis use case, are converted to a
 * bitmap (the same approach as Google's CameraX effects sample), rotated
 * upright, mirrored for the front camera, and recolored through a ColorMatrix.
 * Frames are throttled and never queued so the viewfinder stays responsive.
 */
class FilteredPreviewAnalyzer(
    private val stabilizer: DigitalStabilizer,
    private val onFrame: (Bitmap) -> Unit
) : ImageAnalysis.Analyzer {

    @Volatile
    var filter: PhotoFilters.Filter = PhotoFilters.Filter.NONE

    @Volatile
    var grading: ColorGrading = ColorGrading()

    @Volatile
    var mirror: Boolean = false

    @Volatile
    var live: Boolean = false

    private var processing = false
    private var lastFrameAt = 0L

    override fun analyze(image: ImageProxy) {
        try {
            // Keeps the optional digital stabilizer fed from the same frames.
            stabilizer.process(image)

            val active = filter
            val grade = grading
            if (!live || (active == PhotoFilters.Filter.NONE && !grade.isActive)) return

            val now = SystemClock.elapsedRealtime()
            if (processing || now - lastFrameAt < MIN_FRAME_INTERVAL_MS) return
            processing = true
            lastFrameAt = now

            try {
                val rotation = image.imageInfo.rotationDegrees
                val source = image.toBitmap()
                val transform = Matrix()
                if (rotation != 0) transform.postRotate(rotation.toFloat())
                if (mirror) transform.postScale(-1f, 1f)

                val upright =
                    if (rotation == 0 && !mirror) source
                    else Bitmap.createBitmap(source, 0, 0, source.width, source.height, transform, true)
                if (upright !== source) source.recycle()

                val matrix = grade.combinedWith(active)
                if (matrix == null) {
                    if (!upright.isRecycled) upright.recycle()
                    return
                }

                val output = Bitmap.createBitmap(upright.width, upright.height, Bitmap.Config.ARGB_8888)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(matrix)
                }
                Canvas(output).drawBitmap(upright, 0f, 0f, paint)
                if (!upright.isRecycled) upright.recycle()

                onFrame(output)
            } finally {
                processing = false
            }
        } catch (t: Throwable) {
            // Drop frames that cannot be converted; the camera keeps running.
        } finally {
            image.close()
        }
    }

    private companion object {
        // ~20 fps is enough for a viewfinder while keeping CPU/heap pressure low.
        const val MIN_FRAME_INTERVAL_MS = 50L
    }
}
