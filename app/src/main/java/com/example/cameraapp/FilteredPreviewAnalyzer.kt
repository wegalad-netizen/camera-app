package com.example.cameraapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageFormat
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
    private val onFrame: (Bitmap) -> Unit,
    private val onHistogram: ((IntArray) -> Unit)? = null
) : ImageAnalysis.Analyzer {

    @Volatile
    var filter: PhotoFilters.Filter = PhotoFilters.Filter.NONE

    @Volatile
    var grading: ColorGrading = ColorGrading()

    @Volatile
    var mirror: Boolean = false

    @Volatile
    var live: Boolean = false

    @Volatile
    var histogramEnabled: Boolean = false

    private var processing = false
    private var lastFrameAt = 0L
    private var lastHistogramAt = 0L

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var cachedColorFilter: ColorMatrixColorFilter? = null
    private var cachedFilter: PhotoFilters.Filter? = null
    private var cachedGrading: ColorGrading? = null

    override fun analyze(image: ImageProxy) {
        try {
            // Keeps the optional digital stabilizer fed from the same frames.
            stabilizer.process(image)

            val now = SystemClock.elapsedRealtime()
            if (histogramEnabled && now - lastHistogramAt >= HISTOGRAM_INTERVAL_MS) {
                lastHistogramAt = now
                val bins = lumaHistogram(image)
                if (bins != null) onHistogram?.invoke(bins)
            }

            val active = filter
            val grade = grading
            if (!live) return

            // Reuse the colour filter while the look is unchanged.
            val colorFilter = colorFilterFor(active, grade) ?: return
            if (processing || now - lastFrameAt < MIN_FRAME_INTERVAL_MS) return
            processing = true
            lastFrameAt = now

            try {
                val rotation = image.imageInfo.rotationDegrees
                val source = image.toBitmap()
                val upright =
                    if (rotation == 0 && !mirror) {
                        source
                    } else {
                        val transform = Matrix()
                        if (rotation != 0) transform.postRotate(rotation.toFloat())
                        if (mirror) transform.postScale(-1f, 1f)
                        Bitmap.createBitmap(
                            source, 0, 0, source.width, source.height, transform, true
                        )
                    }
                if (upright !== source) source.recycle()

                val output = Bitmap.createBitmap(upright.width, upright.height, Bitmap.Config.ARGB_8888)
                paint.colorFilter = colorFilter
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

    private fun colorFilterFor(
        filter: PhotoFilters.Filter,
        grade: ColorGrading
    ): ColorMatrixColorFilter? {
        if (filter == cachedFilter && grade == cachedGrading) return cachedColorFilter
        cachedFilter = filter
        cachedGrading = grade
        val matrix = grade.combinedWith(filter)
        cachedColorFilter = matrix?.let { ColorMatrixColorFilter(it) }
        return cachedColorFilter
    }

    /**
     * Samples the Y plane of the YUV frame directly. This avoids converting a
     * bitmap just for the histogram and stays cheap at four updates per second.
     */
    private fun lumaHistogram(image: ImageProxy): IntArray? {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.isEmpty()) return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val baseOffset = buffer.position()
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val frameWidth = image.width
            val frameHeight = image.height
            if (rowStride <= 0 || pixelStride <= 0 || frameWidth <= 0 || frameHeight <= 0) {
                return null
            }

            val bins = IntArray(HISTOGRAM_BINS)
            val limit = buffer.limit()
            var sampled = 0
            var y = 0
            while (y < frameHeight) {
                val rowStart = baseOffset + y * rowStride
                if (rowStart >= limit) break

                var x = 0
                while (x < frameWidth) {
                    // Absolute reads keep the buffer position untouched for
                    // CameraX's later YUV-to-bitmap conversion.
                    val position = rowStart + x * pixelStride
                    if (position >= limit) break
                    val luma = buffer.get(position).toInt() and 0xFF
                    bins[(luma * HISTOGRAM_BINS) ushr 8]++
                    sampled++
                    x += HISTOGRAM_SAMPLE_STEP
                }
                y += HISTOGRAM_SAMPLE_STEP
            }
            if (sampled == 0) null else bins
        } catch (t: Throwable) {
            null
        }
    }

    private companion object {
        // ~20 fps is enough for a viewfinder while keeping CPU/heap pressure low.
        const val MIN_FRAME_INTERVAL_MS = 50L

        // A 4 Hz histogram is smooth in the UI without touching every frame.
        const val HISTOGRAM_INTERVAL_MS = 250L
        const val HISTOGRAM_BINS = 64
        const val HISTOGRAM_SAMPLE_STEP = 4
    }
}
