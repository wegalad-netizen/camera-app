package com.example.cameraapp

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.example.cameraapp.databinding.ActivityMainBinding
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService

    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var camera: Camera? = null
    private var cameraSelector: CameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

    // CameraX Extension mode: NONE / NIGHT / HDR / BOKEH (portrait)
    private var extensionMode: Int = ExtensionMode.NONE

    private var activeRecording: Recording? = null
    private var recording = false
    private var torchOn = false
    private var flashMode: Int = ImageCapture.FLASH_MODE_OFF
    private var timerSeconds = 0
    private var burstCount = 1
    private var stabilizerOn = false
    private var digitalOn = false
    private var geminiMode: GeminiPrefs.Mode = GeminiPrefs.Mode.OFF
    private var aeAfLocked = false
    private var activeFilter = PhotoFilters.Filter.NONE
    private var grading = ColorGrading()
    private var watermarkOn = true
    private var settingsOpen = false
    private var previewBitmap: Bitmap? = null
    private val previewHideHandler = Handler(Looper.getMainLooper())
    private var filteredPreviewAnalyzer: FilteredPreviewAnalyzer? = null
    private var paused = false
    private val liveFrameHandler = Handler(Looper.getMainLooper())
    private val liveFrameLock = Any()
    private var pendingLiveFrame: Bitmap? = null
    private var liveFramePostScheduled = false
    private val digitalStabilizer = DigitalStabilizer { dx, dy -> applyDigitalShift(dx, dy) }
    private val settingsBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeSettingsPage()
    }

    private val scaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                val newRatio = (state.zoomRatio * detector.scaleFactor)
                    .coerceIn(state.minZoomRatio, state.maxZoomRatio)
                camera?.cameraControl?.setZoomRatio(newRatio)
                return true
            }
        })
    }

    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results[Manifest.permission.CAMERA] == true) startCamera()
            else toast("Camera permission is required")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        watermarkOn = WatermarkPrefs.enabled(this)
        onBackPressedDispatcher.addCallback(this, settingsBackCallback)

        // Wire controls
        binding.captureButton.setOnClickListener { v -> animatePress(v); shutter(); flashCapture() }
        binding.recordButton.setOnClickListener { v -> animatePress(v); toggleRecording() }
        binding.switchButton.setOnClickListener { v -> animatePress(v); switchCamera() }
        binding.flashButton.setOnClickListener { v -> animatePress(v); cycleFlash() }
        binding.torchButton.setOnClickListener { v -> animatePress(v); toggleTorch() }
        binding.timerButton.setOnClickListener { v -> animatePress(v); cycleTimer() }
        binding.gridButton.setOnClickListener { v -> animatePress(v); toggleGrid() }
        binding.burstButton.setOnClickListener { v -> animatePress(v); cycleBurst() }
        binding.stabilizerButton.setOnClickListener { v -> animatePress(v); toggleStabilizer() }
        binding.digitalStabilizerButton.setOnClickListener { v -> animatePress(v); toggleDigitalStabilizer() }
        binding.zoomInButton.setOnClickListener { v -> animatePress(v); zoomBy(1.5f) }
        binding.zoomOutButton.setOnClickListener { v -> animatePress(v); zoomBy(1f / 1.5f) }
        binding.updateButton.setOnClickListener { v -> animatePress(v); checkForUpdate(userInitiated = true) }

        // Gesture shortcuts: tap focus + EV drag, long-press AE/AF lock, pinch zoom.
        binding.previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            handlePreviewGesture(event)
            true
        }
        binding.previewView.setOnLongClickListener { toggleAeAfLock(); true }
        binding.filterPreviewContainer.setOnClickListener { hideFilterPreview() }

        setupFeatureSpinner()
        setupFilters()
        setupColorGrading()
        setupGemini()
        setupSettingsPage()
        setupExposureSlider()
        prepareInitialLabels()
        animateEntrance()

        checkPermissionsAndStart()

        // Auto-check for app updates (does not block camera startup).
        checkForUpdate(userInitiated = false)
    }

    // ---------- UI animations ----------

    private fun animatePress(view: View) {
        view.animate().cancel()
        view.animate()
            .scaleX(0.90f).scaleY(0.90f)
            .setDuration(80)
            .withEndAction { view.animate().scaleX(1f).scaleY(1f).setDuration(140).start() }
            .start()
    }

    private fun animateEntrance() {
        val density = resources.displayMetrics.density
        binding.topBar.alpha = 0f
        binding.topBar.translationY = -16f * density
        binding.controlsScroll.alpha = 0f
        binding.controlsScroll.translationY = 28f * density
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            binding.topBar.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(70)
                .setDuration(320)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            binding.controlsScroll.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(150)
                .setDuration(360)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private fun flashCapture() {
        listOf(binding.previewView, binding.liveFilterView).forEach { view ->
            view.animate().cancel()
            view.alpha = 1f
            view.animate().alpha(0.82f).setDuration(70).withEndAction {
                view.animate().alpha(1f).setDuration(120).start()
            }.start()
        }
    }

    private fun prepareInitialLabels() {
        binding.colorToggleButton.text = "Color adjust  \u25b8"
        binding.recordButton.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_record_dot, 0, 0, 0)
        binding.flashButton.text = "Flash: Off"
        binding.timerButton.text = "Timer"
        binding.torchButton.text = "Torch"
        binding.gridButton.text = "Grid"
        binding.burstButton.text = "Burst"
        binding.stabilizerButton.text = "Stabilizer"
        binding.digitalStabilizerButton.text = "Digital"
    }

    private fun setControlActive(
        view: Button,
        active: Boolean,
        inactiveColor: Int = R.color.text_primary
    ) {
        view.setTextColor(ContextCompat.getColor(this, if (active) R.color.amber else inactiveColor))
    }

    // ---------- Right-side settings page ----------

    private fun setupSettingsPage() {
        binding.watermarkSwitch.isChecked = watermarkOn
        binding.watermarkSwitch.setOnCheckedChangeListener { _, checked ->
            watermarkOn = checked
            WatermarkPrefs.setEnabled(this, checked)
            toast(
                if (checked) "REDMAGIC watermark on (separate copy)"
                else "Watermark off"
            )
        }
        binding.settingsButton.setOnClickListener { v ->
            animatePress(v)
            openSettingsPage()
        }
        binding.settingsCloseButton.setOnClickListener { v ->
            animatePress(v)
            closeSettingsPage()
        }
        binding.settingsScrim.setOnClickListener { closeSettingsPage() }

        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        binding.settingsVersion.text =
            "CAMERA $versionName  \u00b7  ORIGINAL PHOTOS STAY CLEAN"
    }

    private fun openSettingsPage() {
        if (settingsOpen || isFinishing || isDestroyed) return
        settingsOpen = true
        settingsBackCallback.isEnabled = true

        binding.settingsPage.animate().cancel()
        binding.settingsScrim.animate().cancel()
        binding.settingsPage.visibility = View.VISIBLE
        binding.settingsScrim.visibility = View.VISIBLE
        binding.settingsPage.translationX = resources.displayMetrics.widthPixels.toFloat()
        binding.settingsPage.alpha = 1f
        binding.settingsScrim.alpha = 0f

        binding.settingsScrim.animate()
            .alpha(1f)
            .setDuration(220)
            .start()
        binding.settingsPage.animate()
            .translationX(0f)
            .setDuration(320)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .start()

        val cards = listOf(
            binding.settingsUpdatesCard,
            binding.settingsWatermarkCard,
            binding.settingsGeminiCard
        )
        cards.forEachIndexed { index, card ->
            card.animate().cancel()
            card.alpha = 0f
            card.translationY = 18f * resources.displayMetrics.density
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((90 + index * 60).toLong())
                .setDuration(280)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun closeSettingsPage() {
        if (!settingsOpen) return
        settingsOpen = false
        settingsBackCallback.isEnabled = false
        hideKeyboard()

        val width = if (binding.settingsPage.width > 0) {
            binding.settingsPage.width.toFloat()
        } else {
            resources.displayMetrics.widthPixels.toFloat()
        }
        binding.settingsPage.animate().cancel()
        binding.settingsScrim.animate().cancel()
        binding.settingsPage.animate()
            .translationX(width)
            .setDuration(260)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                binding.settingsPage.visibility = View.GONE
                binding.settingsPage.translationX = 0f
                binding.settingsPage.alpha = 1f
            }
            .start()
        binding.settingsScrim.animate()
            .alpha(0f)
            .setDuration(230)
            .withEndAction {
                if (!settingsOpen) binding.settingsScrim.visibility = View.GONE
            }
            .start()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.settingsPage.windowToken, 0)
        binding.geminiKeyInput.clearFocus()
        binding.geminiModelInput.clearFocus()
    }

    // ---------- Native filters (separate copy; original unchanged) ----------

    private fun setupFilters() {
        val buttons = mapOf(
            PhotoFilters.Filter.NONE to binding.filterNone,
            PhotoFilters.Filter.BW to binding.filterBw,
            PhotoFilters.Filter.SEPIA to binding.filterSepia,
            PhotoFilters.Filter.WARM to binding.filterWarm,
            PhotoFilters.Filter.COOL to binding.filterCool,
            PhotoFilters.Filter.VIVID to binding.filterVivid
        )
        buttons.forEach { (filter, button) ->
            button.setOnClickListener { v ->
                animatePress(v)
                selectFilter(filter)
            }
        }
        updateFilterSelection()
    }

    private fun updateFilterSelection() {
        val buttons = mapOf(
            PhotoFilters.Filter.NONE to binding.filterNone,
            PhotoFilters.Filter.BW to binding.filterBw,
            PhotoFilters.Filter.SEPIA to binding.filterSepia,
            PhotoFilters.Filter.WARM to binding.filterWarm,
            PhotoFilters.Filter.COOL to binding.filterCool,
            PhotoFilters.Filter.VIVID to binding.filterVivid
        )
        buttons.forEach { (filter, button) ->
            val selected = filter == activeFilter
            button.isSelected = selected
            button.setTextColor(
                if (selected) ContextCompat.getColor(this, R.color.amber)
                else ContextCompat.getColor(this, R.color.text_primary)
            )
        }
    }

    private fun setupColorGrading() {
        binding.colorToggleButton.setOnClickListener { v ->
            animatePress(v)
            toggleColorPanel()
        }
        bindGradingSlider(binding.colorBrightness, binding.colorBrightnessValue) {
            grading = grading.copy(brightness = it)
        }
        bindGradingSlider(binding.colorContrast, binding.colorContrastValue) {
            grading = grading.copy(contrast = it)
        }
        bindGradingSlider(binding.colorSaturation, binding.colorSaturationValue) {
            grading = grading.copy(saturation = it)
        }
        bindGradingSlider(binding.colorWarmth, binding.colorWarmthValue) {
            grading = grading.copy(warmth = it)
        }
        bindGradingSlider(binding.colorTint, binding.colorTintValue) {
            grading = grading.copy(tint = it)
        }
        binding.colorResetButton.setOnClickListener { v ->
            animatePress(v)
            binding.colorBrightness.progress = 50
            binding.colorContrast.progress = 50
            binding.colorSaturation.progress = 50
            binding.colorWarmth.progress = 50
            binding.colorTint.progress = 50
            grading = ColorGrading()
            updateLiveFilterState()
            toast("Color reset")
        }
        binding.colorToggleButton.text = "Color adjust  \u25b8"
    }

    private fun toggleColorPanel() {
        val show = binding.colorPanel.visibility != View.VISIBLE
        val transition = AutoTransition()
        transition.setDuration(240)
        TransitionManager.beginDelayedTransition(binding.controls, transition)
        binding.colorPanel.visibility = if (show) View.VISIBLE else View.GONE
        binding.colorToggleButton.isSelected = show
        binding.colorToggleButton.text =
            if (show) "Color adjust  \u25be" else "Color adjust  \u25b8"
    }

    private fun bindGradingSlider(
        seekBar: SeekBar,
        valueView: android.widget.TextView,
        onChange: (Float) -> Unit
    ) {
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                valueView.text = String.format(Locale.US, "%+d", progress - 50)
                if (fromUser) {
                    onChange((progress - 50) / 50f)
                    updateLiveFilterState()
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun isLookActive(): Boolean =
        activeFilter != PhotoFilters.Filter.NONE || grading.isActive

    private fun selectFilter(filter: PhotoFilters.Filter) {
        activeFilter = filter
        updateFilterSelection()
        updateLiveFilterState()
        if (filter == PhotoFilters.Filter.NONE) {
            toast(if (grading.isActive) "Live color grading" else "Filter off")
        } else {
            toast("Live ${filter.label} preview")
        }
    }

    private fun updateLiveFilterState() {
        val active = isLookActive()
        filteredPreviewAnalyzer?.let {
            it.filter = activeFilter
            it.grading = grading
            it.live = active
        }
        if (active) {
            if (!recording && !paused) binding.liveFilterView.visibility = View.VISIBLE
        } else {
            hideLiveFilterView()
        }
    }

    private fun showLiveFilterFrame(bitmap: Bitmap) {
        if (!isLookActive() || recording || paused || isFinishing || isDestroyed) {
            bitmap.recycle()
            return
        }
        binding.liveFilterView.setImageBitmap(bitmap)
        binding.liveFilterView.visibility = View.VISIBLE
    }

    private fun queueLiveFilterFrame(bitmap: Bitmap) {
        if (paused || recording || !isLookActive() || isFinishing || isDestroyed) {
            bitmap.recycle()
            return
        }
        synchronized(liveFrameLock) {
            pendingLiveFrame?.let { if (!it.isRecycled) it.recycle() }
            pendingLiveFrame = bitmap
            if (liveFramePostScheduled) return
            liveFramePostScheduled = true
        }
        liveFrameHandler.post {
            val frame: Bitmap?
            synchronized(liveFrameLock) {
                frame = pendingLiveFrame
                pendingLiveFrame = null
                liveFramePostScheduled = false
            }
            frame?.let { showLiveFilterFrame(it) }
        }
    }

    private fun clearPendingLiveFrame() {
        synchronized(liveFrameLock) {
            pendingLiveFrame?.let { if (!it.isRecycled) it.recycle() }
            pendingLiveFrame = null
        }
    }

    private fun hideLiveFilterView() {
        binding.liveFilterView.setImageDrawable(null)
        binding.liveFilterView.visibility = View.GONE
    }

    private fun saveEditedCopy(originalUri: Uri, baseName: String) {
        val filter = activeFilter
        val grade = grading
        val watermark = watermarkOn
        if (!watermark && filter == PhotoFilters.Filter.NONE && !grade.isActive) return
        val label = lookLabel(watermark)
        val tag = lookTag(watermark)
        cameraExecutor.execute {
            var edited: Bitmap? = null
            try {
                val result = decodeEdited(originalUri, filter, grade, watermark)
                edited = result
                saveEditedBitmap(result, baseName, tag)
                val preview = makeFilterPreview(result)
                runOnUiThread {
                    toast("$label copy saved in CameraApp")
                    showFilterPreview(preview, label)
                }
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "Edited copy failed: out of memory", e)
                runOnUiThread { toast("Photo too large to edit") }
            } catch (e: Exception) {
                Log.e(TAG, "Edited copy failed", e)
                runOnUiThread { toast("Edited copy failed") }
            } finally {
                edited?.recycle()
            }
        }
    }

    private fun lookLabel(watermark: Boolean): String {
        val parts = mutableListOf<String>()
        if (activeFilter != PhotoFilters.Filter.NONE) parts.add(activeFilter.label)
        if (grading.isActive) parts.add("Color")
        if (watermark) parts.add("REDMAGIC")
        return if (parts.isEmpty()) "Original" else parts.joinToString(" + ")
    }

    private fun lookTag(watermark: Boolean): String {
        val parts = mutableListOf<String>()
        if (activeFilter != PhotoFilters.Filter.NONE) parts.add(activeFilter.tag)
        if (grading.isActive) parts.add("graded")
        if (watermark) parts.add("redmagic")
        return if (parts.isEmpty()) "copy" else parts.joinToString("_")
    }

    private fun decodeEdited(
        originalUri: Uri,
        filter: PhotoFilters.Filter,
        grade: ColorGrading,
        watermark: Boolean
    ): Bitmap {
        val orientation = contentResolver.openInputStream(originalUri)?.use {
            PhotoFilters.readOrientation(it)
        } ?: android.media.ExifInterface.ORIENTATION_NORMAL

        var sampleSize = 1
        while (true) {
            try {
                val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val decoded = contentResolver.openInputStream(originalUri)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                } ?: throw IllegalStateException("Could not decode photo")
                val oriented = PhotoFilters.orient(decoded, orientation)
                val matrix = grade.combinedWith(filter)
                val adjusted = if (matrix == null) oriented else PhotoFilters.applyMatrix(oriented, matrix)
                if (adjusted !== oriented) oriented.recycle()
                if (!watermark) return adjusted

                return try {
                    PhotoWatermark.apply(adjusted)
                } finally {
                    adjusted.recycle()
                }
            } catch (e: OutOfMemoryError) {
                if (sampleSize >= 4) throw e
                sampleSize *= 2
                System.gc()
            }
        }
    }

    private fun saveEditedBitmap(bitmap: Bitmap, baseName: String, tag: String) {
        val displayName = "IMG_${baseName}_${tag}.jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                // Same album as the original so the edited/watermarked copy is visible.
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CameraApp")
            }
            val target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            try {
                val stream = contentResolver.openOutputStream(target)
                    ?: throw IllegalStateException("Could not open output")
                stream.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            } catch (e: Exception) {
                contentResolver.delete(target, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "CameraApp"
            )
            if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Could not create folder")
            val file = File(dir, displayName)
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
        }
    }

    private fun makeFilterPreview(source: Bitmap): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= 1280) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Could not create preview")
        }
        val scale = 1280f / longest
        return Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun showFilterPreview(bitmap: Bitmap, label: String) {
        previewHideHandler.removeCallbacksAndMessages(null)
        previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        previewBitmap = bitmap
        binding.filterPreview.setImageBitmap(bitmap)
        binding.filterPreviewLabel.text = "$label \u00b7 copy saved in CameraApp"
        val container = binding.filterPreviewContainer
        container.animate().cancel()
        container.alpha = 0f
        container.scaleX = 0.96f
        container.scaleY = 0.96f
        container.visibility = View.VISIBLE
        container.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(220)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
        previewHideHandler.postDelayed({ hideFilterPreview() }, 2800)
    }

    private fun hideFilterPreview() {
        previewHideHandler.removeCallbacksAndMessages(null)
        val container = binding.filterPreviewContainer
        if (container.visibility != View.VISIBLE) {
            binding.filterPreview.setImageDrawable(null)
            previewBitmap?.let { if (!it.isRecycled) it.recycle() }
            previewBitmap = null
            return
        }
        container.animate().cancel()
        container.animate()
            .alpha(0f).scaleX(0.98f).scaleY(0.98f)
            .setDuration(150)
            .withEndAction {
                container.visibility = View.GONE
                container.alpha = 1f
                container.scaleX = 1f
                container.scaleY = 1f
                binding.filterPreview.setImageDrawable(null)
                previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                previewBitmap = null
            }
            .start()
    }

    // ---------- Optional Gemini (original photo unchanged) ----------

    private fun setupGemini() {
        val labels = arrayOf("Off", "Suggestions only", "Enhanced copy", "Suggestions + enhanced copy")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.geminiModeSpinner.adapter = adapter
        binding.geminiModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                geminiMode = when (position) {
                    1 -> GeminiPrefs.Mode.SUGGESTIONS
                    2 -> GeminiPrefs.Mode.ENHANCED_COPY
                    3 -> GeminiPrefs.Mode.SUGGESTIONS_AND_ENHANCED
                    else -> GeminiPrefs.Mode.OFF
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        binding.geminiKeyInput.setText(GeminiPrefs.apiKey(this))
        binding.geminiModelInput.setText(GeminiPrefs.model(this))
        val savedMode = GeminiPrefs.mode(this)
        geminiMode = savedMode
        binding.geminiModeSpinner.setSelection(
            when (savedMode) {
                GeminiPrefs.Mode.SUGGESTIONS -> 1
                GeminiPrefs.Mode.ENHANCED_COPY -> 2
                GeminiPrefs.Mode.SUGGESTIONS_AND_ENHANCED -> 3
                else -> 0
            }
        )
        binding.geminiSaveButton.setOnClickListener { v ->
            animatePress(v)
            saveGemini()
        }
    }

    private fun saveGemini() {
        val key = binding.geminiKeyInput.text.toString().trim()
        val model = binding.geminiModelInput.text.toString().trim()
        GeminiPrefs.save(this, key, model, geminiMode)
        Toast.makeText(this, "Gemini saved securely on device", Toast.LENGTH_SHORT).show()
    }

    private fun applyGemini(originalUri: Uri?) {
        if (originalUri == null || geminiMode == GeminiPrefs.Mode.OFF) return
        val apiKey = GeminiPrefs.apiKey(this)
        val model = GeminiPrefs.model(this)
        if (apiKey.isBlank() || model.isBlank()) {
            toast("Gemini key/model missing"); return
        }
        val jpeg = try {
            contentResolver.openInputStream(originalUri)?.use { it.readBytes() }
        } catch (e: Exception) { null } ?: return

        if (geminiMode == GeminiPrefs.Mode.SUGGESTIONS || geminiMode == GeminiPrefs.Mode.SUGGESTIONS_AND_ENHANCED) {
            GeminiClient.analyzeImage(apiKey, model, jpeg) { text ->
                try {
                    val out = java.io.File(getExternalFilesDir(null), "analysis.json")
                    out.writeText(text ?: "{}")
                } catch (e: Exception) { }
            }
        }
        // Enhanced copy requires an image-capable Gemini model; not verified.
        // Original photo is never overwritten. (Separate copy wiring omitted.)
    }

    // ---------- App updates ----------

    private fun checkForUpdate(userInitiated: Boolean) {
        UpdateChecker.checkForUpdate(this) { info ->
            if (info != null) {
                toast("Update ${info.versionName} available")
                UpdateChecker.downloadAndInstall(this, info)
            } else if (userInitiated) {
                toast(UpdateChecker.lastError ?: "You're up to date")
            }
        }
    }

    // ---------- Permissions ----------

    private fun requiredPermissions(): Array<String> {
        val perms = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return perms.toTypedArray()
    }

    private fun checkPermissionsAndStart() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) startCamera() else requestPermissions.launch(requiredPermissions())
    }

    // ---------- Camera setup ----------

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            bindCamera(cameraProvider)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera(cameraProvider: ProcessCameraProvider) {
        val preview = Preview.Builder()
            .setResolutionSelector(highestResolution())
            .build().also {
            it.setSurfaceProvider(binding.previewView.surfaceProvider)
        }

        imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(highestResolution())
            .build()
            .apply { flashMode = this@MainActivity.flashMode }

        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(Quality.UHD, FallbackStrategy.higherQualityOrLowerThan(Quality.FHD))
            )
            .build()
        videoCapture = VideoCapture.withOutput(recorder)

        val baseSelector = cameraSelector
        val extensionsManagerFuture = ExtensionsManager.getInstanceAsync(this, cameraProvider)
        extensionsManagerFuture.addListener({
            val extensionsManager = try {
                extensionsManagerFuture.get()
            } catch (e: Exception) {
                null
            }
            val selector = resolveSelector(extensionsManager, baseSelector)
            bindToLifecycle(cameraProvider, selector, preview, baseSelector)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun resolveSelector(
        extensionsManager: ExtensionsManager?,
        base: CameraSelector
    ): CameraSelector {
        if (extensionsManager == null || extensionMode == ExtensionMode.NONE) return base
        return if (extensionsManager.isExtensionAvailable(base, extensionMode)) {
            extensionsManager.getExtensionEnabledCameraSelector(base, extensionMode)
        } else {
            base
        }
    }

    private fun bindToLifecycle(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
        preview: Preview,
        fallback: CameraSelector
    ) {
        try {
            provider.unbindAll()
            val analyzer = FilteredPreviewAnalyzer(digitalStabilizer) { bitmap ->
                queueLiveFilterFrame(bitmap)
            }.apply {
                filter = activeFilter
                grading = this@MainActivity.grading
                live = this@MainActivity.isLookActive()
                mirror = cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA
            }
            filteredPreviewAnalyzer = analyzer
            imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()
                )
                .build()
                .apply { setAnalyzer(cameraExecutor, analyzer) }
            camera = provider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture, imageAnalysis)
        } catch (e: Exception) {
            Log.e(TAG, "3-use-case binding failed; falling back to photo only", e)
            try {
                provider.unbindAll()
                val p = Preview.Builder().setResolutionSelector(highestResolution()).build().also {
                    it.setSurfaceProvider(binding.previewView.surfaceProvider)
                }
                camera = provider.bindToLifecycle(this, fallback, p, imageCapture, imageAnalysis)
                videoCapture = null
            } catch (e2: Exception) {
                Log.e(TAG, "Camera binding failed", e2)
                toast("Failed to start camera")
            }
        }
        updateExposureControls()
        applyStabilization(stabilizerOn)
    }

    private fun switchCamera() {
        cameraSelector =
            if (cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA
            else CameraSelector.DEFAULT_BACK_CAMERA
        startCamera()
    }

    // ---------- Feature mode spinner ----------

    private fun setupFeatureSpinner() {
        val labels = arrayOf("Normal", "Night", "HDR", "Portrait", "Auto", "Face retouch")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.featureSpinner.adapter = adapter
        binding.featureSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val newMode = when (position) {
                    1 -> ExtensionMode.NIGHT
                    2 -> ExtensionMode.HDR
                    3 -> ExtensionMode.BOKEH
                    4 -> ExtensionMode.AUTO
                    5 -> ExtensionMode.FACE_RETOUCH
                    else -> ExtensionMode.NONE
                }
                if (newMode != extensionMode) {
                    extensionMode = newMode
                    startCamera()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    // ---------- Flash / torch / timer / burst / grid ----------

    private fun cycleFlash() {
        flashMode = when (flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_OFF
        }
        imageCapture?.flashMode = flashMode
        binding.flashButton.text = when (flashMode) {
            ImageCapture.FLASH_MODE_AUTO -> "Flash: Auto"
            ImageCapture.FLASH_MODE_ON -> "Flash: On"
            else -> "Flash: Off"
        }
        setControlActive(binding.flashButton, flashMode != ImageCapture.FLASH_MODE_OFF)
    }

    private fun toggleTorch() {
        val hasFlash = camera?.cameraInfo?.hasFlashUnit() ?: false
        if (!hasFlash) { toast("No flash on this camera"); return }
        torchOn = !torchOn
        camera?.cameraControl?.enableTorch(torchOn)
        binding.torchButton.text = if (torchOn) "Torch: On" else "Torch"
        setControlActive(binding.torchButton, torchOn)
    }

    private fun cycleTimer() {
        timerSeconds = when (timerSeconds) {
            0 -> 3
            3 -> 10
            else -> 0
        }
        binding.timerButton.text = if (timerSeconds == 0) "Timer" else "Timer: ${timerSeconds}s"
        setControlActive(binding.timerButton, timerSeconds > 0)
    }

    private fun toggleGrid() {
        val show = !binding.gridOverlay.showGrid
        binding.gridOverlay.showGrid = show
        binding.gridButton.text = if (show) "Grid: On" else "Grid"
        setControlActive(binding.gridButton, show, R.color.text_secondary)
    }

    private fun cycleBurst() {
        burstCount = when (burstCount) {
            1 -> 3
            3 -> 5
            else -> 1
        }
        binding.burstButton.text = if (burstCount == 1) "Burst" else "Burst: x$burstCount"
        setControlActive(binding.burstButton, burstCount > 1, R.color.text_secondary)
    }

    // ---------- Stabilization ----------

    private fun toggleDigitalStabilizer() {
        digitalOn = !digitalOn
        digitalStabilizer.active = digitalOn
        binding.digitalStabilizerButton.text = if (digitalOn) "Digital: On" else "Digital"
        setControlActive(binding.digitalStabilizerButton, digitalOn, R.color.text_secondary)
        if (!digitalOn) {
            binding.previewView.scaleX = 1f
            binding.previewView.scaleY = 1f
            binding.previewView.translationX = 0f
            binding.previewView.translationY = 0f
        } else {
            binding.previewView.scaleX = 1.08f
            binding.previewView.scaleY = 1.08f
        }
    }

    private fun applyDigitalShift(dx: Float, dy: Float) {
        if (!digitalOn) return
        val maxShift = 40f
        binding.previewView.translationX = dx.coerceIn(-maxShift, maxShift)
        binding.previewView.translationY = dy.coerceIn(-maxShift, maxShift)
    }


    private fun toggleStabilizer() {
        stabilizerOn = !stabilizerOn
        binding.stabilizerButton.text = if (stabilizerOn) "Stab: On" else "Stabilizer"
        setControlActive(binding.stabilizerButton, stabilizerOn, R.color.text_secondary)
        applyStabilization(stabilizerOn)
    }

    private fun highestResolution(): ResolutionSelector =
        ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun applyStabilization(enabled: Boolean) {
        val cam = camera ?: return
        val videoMode =
            if (enabled) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        val opticalMode =
            if (enabled) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
            else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF

        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, videoMode)
            .setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, opticalMode)
            .build()

        try {
            Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(options)
        } catch (e: Exception) {
            Log.e(TAG, "Stabilization not supported", e)
        }
    }

    private fun toggleAeAfLock() {
        aeAfLocked = !aeAfLocked
        binding.lockBanner.visibility = if (aeAfLocked) android.view.View.VISIBLE else android.view.View.GONE
        // Amber for active manual overrides/locked params
        binding.lockBanner.setTextColor(if (aeAfLocked) android.graphics.Color.parseColor("#F5A623") else android.graphics.Color.WHITE)
        applyAeAfLock(aeAfLocked)
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun applyAeAfLock(locked: Boolean) {
        val cam = camera ?: return
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, locked)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, locked)
            .setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                if (locked) CameraMetadata.CONTROL_AF_MODE_OFF else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            .build()
        try { Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(options) }
        catch (e: Exception) { Log.e(TAG, "AE/AF lock not supported", e) }
    }

    // ---------- Zoom / focus / exposure ----------

    private fun zoomBy(factor: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val newRatio = (state.zoomRatio * factor).coerceIn(state.minZoomRatio, state.maxZoomRatio)
        camera?.cameraControl?.setZoomRatio(newRatio)
    }

    private var downY = 0f
    private var exposureBase = 0

    private fun handlePreviewGesture(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                exposureBase = camera?.cameraInfo?.exposureState?.exposureCompensationIndex ?: 0
                focusAt(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1) {
                    val dy = downY - event.y
                    val step = 30f
                    val exposure = camera?.cameraInfo?.exposureState
                    val range = exposure?.exposureCompensationRange
                    if (exposure?.isExposureCompensationSupported == true && range != null) {
                        val delta = (dy / step).toInt()
                        val newIndex = (exposureBase + delta).coerceIn(range.lower, range.upper)
                        camera?.cameraControl?.setExposureCompensationIndex(newIndex)
                    }
                }
            }
            MotionEvent.ACTION_UP -> { /* no-op */ }
        }
    }

    private fun focusAt(x: Float, y: Float) {
        val point = binding.previewView.meteringPointFactory.createPoint(x, y)
        val builder = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
        if (aeAfLocked) builder.setAutoCancelDuration(0, java.util.concurrent.TimeUnit.MILLISECONDS)
        camera?.cameraControl?.startFocusAndMetering(builder.build())
        showReticle(x, y)
    }

    private fun showReticle(x: Float, y: Float) {
        val r = binding.focusReticle
        r.animate().cancel()
        r.visibility = View.VISIBLE
        r.x = x - r.width / 2f
        r.y = y - r.height / 2f
        r.alpha = 1f
        r.scaleX = 1.35f
        r.scaleY = 1.35f
        r.animate()
            .scaleX(1f).scaleY(1f)
            .setDuration(180)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .withEndAction {
                r.animate()
                    .alpha(0f)
                    .setStartDelay(320)
                    .setDuration(260)
                    .withEndAction {
                        r.visibility = View.GONE
                        r.alpha = 1f
                        r.scaleX = 1f
                        r.scaleY = 1f
                    }
                    .start()
            }
            .start()
    }

    private fun setupExposureSlider() {
        binding.exposureSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val lower = camera?.cameraInfo?.exposureState?.exposureCompensationRange?.lower ?: 0
                camera?.cameraControl?.setExposureCompensationIndex(progress + lower)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun updateExposureControls() {
        val exposure = camera?.cameraInfo?.exposureState ?: return
        val supported = exposure.isExposureCompensationSupported
        binding.exposureSlider.isEnabled = supported
        if (!supported) return
        val range = exposure.exposureCompensationRange
        binding.exposureSlider.max = (range.upper - range.lower).coerceAtLeast(0)
        binding.exposureSlider.progress = exposure.exposureCompensationIndex - range.lower
    }

    // ---------- Shutter / photo / burst + timer ----------

    private fun shutter() {
        if (timerSeconds <= 0) { takePhoto(); return }
        val handler = Handler(Looper.getMainLooper())
        var count = timerSeconds
        toast("$count...")
        val runnable = object : Runnable {
            override fun run() {
                count--
                if (count <= 0) takePhoto()
                else { toast("$count..."); handler.postDelayed(this, 1000) }
            }
        }
        handler.postDelayed(runnable, 1000)
    }

    private fun takePhoto() {
        val n = burstCount.coerceAtLeast(1)
        repeat(n) { takeSinglePhoto() }
    }

    private fun takeSinglePhoto() {
        val imageCapture = imageCapture ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
            .format(System.currentTimeMillis())

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "IMG_$name.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CameraApp")
            }
        }

        val outputOptions = ImageCapture.OutputFileOptions.Builder(
            contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ).build()

        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    if (isLookActive() || watermarkOn) toast("Photo saved (original kept)")
                    else toast("Photo saved")
                    output.savedUri?.let { saveEditedCopy(it, name) }
                    applyGemini(output.savedUri)
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed: ${exception.message}", exception)
                    toast("Photo capture failed")
                }
            }
        )
    }

    // ---------- Video recording ----------

    private fun toggleRecording() {
        if (recording) stopRecording() else startRecording()
    }

    private fun startRecording() {
        val videoCapture = videoCapture ?: run { toast("Video not available"); return }
        if (isLookActive()) {
            hideLiveFilterView()
            toast("Video records without filter/color")
        }
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "VID_$name.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/CameraApp")
            }
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        val audioGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        val pending = videoCapture.output.prepareRecording(this, outputOptions)
        if (audioGranted) pending.withAudioEnabled()

        activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    recording = true
                    binding.recordButton.text = getString(R.string.stop_recording)
                    binding.recordButton.setTextColor(ContextCompat.getColor(this, R.color.recording_red))
                    binding.recordButton.setCompoundDrawablesWithIntrinsicBounds(
                        R.drawable.ic_stop_square, 0, 0, 0
                    )
                }
                is VideoRecordEvent.Finalize -> {
                    if (event.error != VideoRecordEvent.Finalize.ERROR_NONE) {
                        Log.e(TAG, "Video capture failed: ${event.error}")
                        toast("Video capture failed")
                    } else {
                        toast("Video saved")
                    }
                    recording = false
                    activeRecording = null
                    binding.recordButton.text = getString(R.string.record_video)
                    binding.recordButton.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
                    binding.recordButton.setCompoundDrawablesWithIntrinsicBounds(
                        R.drawable.ic_record_dot, 0, 0, 0
                    )
                    if (isLookActive() && !paused) {
                        binding.liveFilterView.visibility = View.VISIBLE
                    }
                }
                else -> {}
            }
        }
    }

    private fun stopRecording() {
        activeRecording?.stop()
    }

    // ---------- Misc ----------

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        super.onPause()
        paused = true
        clearPendingLiveFrame()
        hideLiveFilterView()
    }

    override fun onResume() {
        super.onResume()
        paused = false
        if (isLookActive() && !recording) {
            binding.liveFilterView.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activeRecording?.stop()
        previewHideHandler.removeCallbacksAndMessages(null)
        previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        previewBitmap = null
        liveFrameHandler.removeCallbacksAndMessages(null)
        clearPendingLiveFrame()
        cameraExecutor.shutdown()
    }

    companion object {
        private const val TAG = "CameraApp"
    }
}
