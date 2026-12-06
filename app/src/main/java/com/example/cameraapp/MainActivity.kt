package com.example.cameraapp

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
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
import androidx.camera.core.CameraFilter
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.cameraapp.databinding.ActivityMainBinding
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import kotlin.math.abs
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService

    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var camera: Camera? = null
    private var cameraSelector: CameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
    private var useFrontCamera = false

    // CameraX Extension mode: NONE / NIGHT / HDR / BOKEH (portrait)
    private var extensionMode: Int = ExtensionMode.NONE

    private var activeRecording: Recording? = null
    private var recording = false
    private var torchOn = false
    private var flashMode: Int = ImageCapture.FLASH_MODE_OFF
    private var timerSeconds = 0
    private var burstCount = 1
    private var stabilizerOn = true
    private var digitalOn = false
    private var noiseReductionOn = true
    private var noiseReductionMode = CameraMetadata.NOISE_REDUCTION_MODE_OFF
    private var highResOn = true
    private var maxResolutionActive = true
    private var mainSensorMegapixels = 0.0
    private var maxExposedStillSize: Size? = null
    private var lastCaptureSize: Size? = null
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
    private val recordingTimeHandler = Handler(Looper.getMainLooper())
    private var recordingStartedAt = 0L
    private var recordingTicker: Runnable? = null
    private var recordingPulse: ObjectAnimator? = null
    private var lastZoomPreset: Float? = null
    private val countdownHandler = Handler(Looper.getMainLooper())
    private var countdownRunnable: Runnable? = null
    private var countdownActive = false
    private var volumeShutterOn = true
    private var horizonOn = true
    private var histogramOn = false
    private var gridStyle = GridOverlay.Style.OFF
    private val hudHandler = Handler(Looper.getMainLooper())
    private var hudHideRunnable: Runnable? = null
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
                updateZoomUi(newRatio)
                showZoomHud(newRatio)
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
        configureWindow()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            applyWindowInsets(insets)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        watermarkOn = WatermarkPrefs.enabled(this)
        volumeShutterOn = CameraPrefs.volumeShutterEnabled(this)
        horizonOn = CameraPrefs.horizonLevelEnabled(this)
        histogramOn = CameraPrefs.histogramEnabled(this)
        gridStyle = GridOverlay.Style.fromKey(CameraPrefs.gridStyle(this))
        noiseReductionOn = CameraPrefs.noiseReductionEnabled(this)
        highResOn = CameraPrefs.highResEnabled(this)
        onBackPressedDispatcher.addCallback(this, settingsBackCallback)

        // Wire controls
        binding.captureButton.setOnClickListener { shutter() }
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
        binding.zoom1x.setOnClickListener { v -> animatePress(v); applyZoomPreset(1f) }
        binding.zoom2x.setOnClickListener { v -> animatePress(v); applyZoomPreset(2f) }
        binding.zoom5x.setOnClickListener { v -> animatePress(v); applyZoomPreset(5f) }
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

    // ---------- Window, insets and motion ----------

    private fun configureWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val params = window.attributes
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = params
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    private fun applyWindowInsets(insets: WindowInsetsCompat) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        binding.topBar.setPadding(dp(12), dp(10) + bars.top, dp(12), dp(4))
        binding.controls.setPadding(dp(16), dp(12), dp(16), dp(16) + bars.bottom)
        binding.settingsHeader.setPadding(dp(22), dp(20) + bars.top, dp(16), dp(14))
        binding.settingsContent.setPadding(dp(16), dp(16), dp(16), dp(28) + bars.bottom)
        binding.filterPreviewContainer.setPadding(
            dp(24), dp(24) + bars.top, dp(24), dp(24) + bars.bottom
        )

        val lockParams =
            binding.lockBanner.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        lockParams.topMargin = dp(58) + bars.top
        binding.lockBanner.layoutParams = lockParams

        val recordParams =
            binding.recordingBadge.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        recordParams.topMargin = dp(102) + bars.top
        binding.recordingBadge.layoutParams = recordParams

        val scrimParams = binding.topScrim.layoutParams
        scrimParams.height = dp(132) + bars.top
        binding.topScrim.layoutParams = scrimParams
    }

    // ---------- UI animations ----------

    private fun animatePress(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        view.animate().cancel()
        view.animate()
            .scaleX(0.90f).scaleY(0.90f)
            .setDuration(80)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .withEndAction {
                view.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(230)
                    .setInterpolator(OvershootInterpolator(1.25f))
                    .start()
            }
            .start()
    }

    private fun animateEntrance() {
        val density = resources.displayMetrics.density
        binding.topBar.alpha = 0f
        binding.topBar.translationY = -16f * density
        binding.controlsScroll.alpha = 0f
        binding.controlsScroll.translationY = 28f * density
        binding.gridOverlay.alpha = 0f
        binding.horizonLevel.alpha = 0f
        binding.histogramView.alpha = 0f
        binding.viewfinderVignette.alpha = 0f
        listOf(binding.previewView, binding.liveFilterView).forEach { view ->
            view.alpha = 0f
            view.scaleX = 1.035f
            view.scaleY = 1.035f
        }
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            listOf(binding.previewView, binding.liveFilterView).forEach { view ->
                view.animate()
                    .alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(680)
                    .setInterpolator(DecelerateInterpolator(1.3f))
                    .start()
            }
            binding.gridOverlay.animate()
                .alpha(1f)
                .setStartDelay(180)
                .setDuration(420)
                .start()
            binding.viewfinderVignette.animate()
                .alpha(1f)
                .setStartDelay(120)
                .setDuration(560)
                .start()
            if (horizonOn) {
                binding.horizonLevel.animate()
                    .alpha(1f)
                    .setStartDelay(260)
                    .setDuration(520)
                    .setInterpolator(DecelerateInterpolator(1.4f))
                    .start()
            }
            if (histogramOn) {
                binding.histogramView.animate()
                    .alpha(1f)
                    .setStartDelay(320)
                    .setDuration(420)
                    .start()
            }
            binding.topBar.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(80)
                .setDuration(340)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            binding.controlsScroll.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(150)
                .setDuration(400)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
        }
    }

    private fun flashCapture() {
        val flash = binding.captureFlash
        flash.animate().cancel()
        flash.alpha = 0f
        flash.animate()
            .alpha(0.24f)
            .setDuration(55)
            .withEndAction {
                flash.animate()
                    .alpha(0f)
                    .setDuration(190)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()

        val vignette = binding.viewfinderVignette
        vignette.animate().cancel()
        vignette.animate()
            .alpha(0.58f)
            .setDuration(60)
            .withEndAction {
                vignette.animate()
                    .alpha(1f)
                    .setDuration(250)
                    .setInterpolator(DecelerateInterpolator(1.2f))
                    .start()
            }
            .start()
        pulseCapturePreview()
    }

    /** Tiny viewfinder dip makes the capture feel physical without moving the UI. */
    private fun pulseCapturePreview() {
        val preview = binding.previewView
        val previewBase = if (digitalOn) 1.08f else 1f
        preview.animate().cancel()
        preview.animate()
            .scaleX(previewBase * 0.993f).scaleY(previewBase * 0.993f)
            .setDuration(70)
            .withEndAction {
                preview.animate()
                    .scaleX(previewBase).scaleY(previewBase)
                    .setDuration(230)
                    .setInterpolator(OvershootInterpolator(0.8f))
                    .start()
            }
            .start()

        val filtered = binding.liveFilterView
        if (filtered.visibility == View.VISIBLE) {
            filtered.animate().cancel()
            filtered.animate()
                .scaleX(0.993f).scaleY(0.993f)
                .setDuration(70)
                .withEndAction {
                    filtered.animate()
                        .scaleX(1f).scaleY(1f)
                        .setDuration(230)
                        .setInterpolator(OvershootInterpolator(0.8f))
                        .start()
                }
                .start()
        }
    }

    private fun prepareInitialLabels() {
        binding.colorToggleButton.text = "Color adjust  \u25b8"
        setRecordButtonState(false, animated = false)
        binding.flashButton.text = "Flash: Off"
        binding.timerButton.text = "Timer"
        binding.torchButton.text = "Torch"
        binding.gridButton.text = gridStyle.label
        binding.burstButton.text = "Burst"
        binding.stabilizerButton.text = if (stabilizerOn) "Stab: On" else "Stabilizer"
        setControlActive(binding.stabilizerButton, stabilizerOn, R.color.text_secondary)
        binding.digitalStabilizerButton.text = "Digital"
        updateZoomUi(1f)
        binding.exposureValue.text = "0.0"
    }

    private fun setControlActive(
        view: Button,
        active: Boolean,
        inactiveColor: Int = R.color.text_primary
    ) {
        val target = ContextCompat.getColor(this, if (active) R.color.amber else inactiveColor)
        if (view.currentTextColor == target) return
        ValueAnimator.ofArgb(view.currentTextColor, target).apply {
            duration = 190L
            addUpdateListener { view.setTextColor(it.animatedValue as Int) }
            start()
        }
    }

    // ---------- Right-side settings page ----------

    private fun setupSettingsPage() {
        binding.watermarkSwitch.isChecked = watermarkOn
        binding.watermarkSwitch.setOnCheckedChangeListener { _, checked ->
            watermarkOn = checked
            WatermarkPrefs.setEnabled(this, checked)
            toast(
                if (checked) "Camera Sentinel watermark on (separate copy)"
                else "Watermark off"
            )
        }
        binding.volumeShutterSwitch.isChecked = volumeShutterOn
        binding.volumeShutterSwitch.setOnCheckedChangeListener { _, checked ->
            volumeShutterOn = checked
            CameraPrefs.setVolumeShutterEnabled(this, checked)
            toast(if (checked) "Volume-key shutter on" else "Volume keys control media volume")
        }
        binding.noiseReductionSwitch.isChecked = noiseReductionOn
        binding.noiseReductionStatus.text = noiseReductionSummary()
        binding.noiseReductionSwitch.setOnCheckedChangeListener { _, checked ->
            noiseReductionOn = checked
            CameraPrefs.setNoiseReductionEnabled(this, checked)
            binding.noiseReductionStatus.text = noiseReductionSummary()
            toast(
                if (checked) "Noise reduction on \u00b7 rebuilding camera pipeline"
                else "Noise reduction off"
            )
            if (!recording) startCamera()
        }
        binding.highResSwitch.isChecked = highResOn
        binding.highResSwitch.setOnCheckedChangeListener { _, checked ->
            highResOn = checked
            CameraPrefs.setHighResEnabled(this, checked)
            maxResolutionActive = true
            updateQualityStatus()
            toast(
                if (checked) "Maximum still resolution on \u00b7 rebuilding camera"
                else "Fast still mode on \u00b7 rebuilding camera"
            )
            if (!recording) startCamera()
        }
        binding.horizonLevelSwitch.isChecked = horizonOn
        binding.horizonLevelSwitch.setOnCheckedChangeListener { _, checked ->
            horizonOn = checked
            CameraPrefs.setHorizonLevelEnabled(this, checked)
            updateHorizonEnabled(animated = true)
        }
        binding.histogramSwitch.isChecked = histogramOn
        binding.histogramSwitch.setOnCheckedChangeListener { _, checked ->
            histogramOn = checked
            CameraPrefs.setHistogramEnabled(this, checked)
            updateHistogramEnabled(animated = true)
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
            "CAMERA SENTINEL $versionName\nCREATED BY SEEKER OF TRUTH\nORIGINAL PHOTOS STAY CLEAN"

        applyGridStyle(gridStyle, animated = false)
        updateHorizonEnabled(animated = false)
        updateHistogramEnabled(animated = false)
        updateQualityStatus()
    }

    private fun openSettingsPage() {
        if (settingsOpen || isFinishing || isDestroyed) return
        cancelCountdown()
        hideCameraHud()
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
            .setDuration(360)
            .setInterpolator(OvershootInterpolator(0.55f))
            .start()
        binding.settingsCloseButton.rotation = -70f
        binding.settingsCloseButton.animate()
            .rotation(0f)
            .setDuration(380)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()

        val cards = listOf(
            binding.settingsUpdatesCard,
            binding.settingsWatermarkCard,
            binding.settingsQualityCard,
            binding.settingsViewfinderCard,
            binding.settingsHardwareCard,
            binding.settingsGeminiCard
        )
        cards.forEachIndexed { index, card ->
            card.animate().cancel()
            card.alpha = 0f
            card.translationY = 18f * resources.displayMetrics.density
            card.scaleX = 0.98f
            card.scaleY = 0.98f
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f).scaleY(1f)
                .setStartDelay((90 + index * 60).toLong())
                .setDuration(300)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        }
        animateCameraBackdrop(open = true)
    }

    private fun animateCameraBackdrop(open: Boolean) {
        val basePreviewScale = if (digitalOn) 1.08f else 1f
        val previewScale = if (open) basePreviewScale * 1.035f else basePreviewScale
        val filterScale = if (open) 1.035f else 1f
        val duration = if (open) 360L else 300L

        binding.previewView.animate().cancel()
        binding.previewView.animate()
            .scaleX(previewScale).scaleY(previewScale)
            .setDuration(duration)
            .setInterpolator(DecelerateInterpolator(1.4f))
            .start()
        binding.liveFilterView.animate().cancel()
        binding.liveFilterView.animate()
            .scaleX(filterScale).scaleY(filterScale)
            .setDuration(duration)
            .setInterpolator(DecelerateInterpolator(1.4f))
            .start()

        binding.gridOverlay.animate().cancel()
        binding.gridOverlay.animate()
            .alpha(if (open) 0.18f else 1f)
            .setDuration(260)
            .start()
        binding.horizonLevel.animate().cancel()
        binding.horizonLevel.animate()
            .alpha(if (open) 0.08f else if (horizonOn) 1f else 0f)
            .setDuration(260)
            .start()
        binding.histogramView.animate().cancel()
        binding.histogramView.animate()
            .alpha(if (open) 0.10f else if (histogramOn) 1f else 0f)
            .setDuration(260)
            .start()
        binding.topBar.animate().cancel()
        binding.topBar.animate()
            .alpha(if (open) 0.10f else 1f)
            .setDuration(240)
            .start()
        binding.controlsScroll.animate().cancel()
        binding.controlsScroll.animate()
            .alpha(if (open) 0.16f else 1f)
            .setDuration(240)
            .start()
    }

    private fun updateHorizonEnabled(animated: Boolean) {
        val view = binding.horizonLevel
        view.animate().cancel()
        if (horizonOn) {
            view.visibility = View.VISIBLE
            view.setActive(!paused)
            val target = if (settingsOpen) 0.08f else 1f
            if (animated) {
                view.alpha = 0f
                view.animate()
                    .alpha(target)
                    .setDuration(300)
                    .setInterpolator(DecelerateInterpolator(1.4f))
                    .start()
            } else {
                view.alpha = target
            }
        } else {
            view.setActive(false)
            if (animated) {
                view.animate()
                    .alpha(0f)
                    .setDuration(200)
                    .withEndAction {
                        if (horizonOn || isFinishing || isDestroyed) return@withEndAction
                        view.visibility = View.GONE
                    }
                    .start()
            } else {
                view.alpha = 0f
                view.visibility = View.GONE
            }
        }
    }

    private fun updateHistogramEnabled(animated: Boolean) {
        filteredPreviewAnalyzer?.histogramEnabled = histogramOn && !recording
        updateHudBottomMargin()
        val view = binding.histogramView
        view.animate().cancel()
        if (histogramOn) {
            view.visibility = View.VISIBLE
            val target = if (settingsOpen) 0.10f else 1f
            if (animated) {
                view.alpha = 0f
                view.animate()
                    .alpha(target)
                    .setDuration(280)
                    .setInterpolator(DecelerateInterpolator(1.4f))
                    .start()
            } else {
                view.alpha = target
            }
        } else {
            if (animated) {
                view.animate()
                    .alpha(0f)
                    .setDuration(180)
                    .withEndAction {
                        if (!histogramOn) {
                            view.visibility = View.GONE
                            view.clear()
                        }
                    }
                    .start()
            } else {
                view.alpha = 0f
                view.visibility = View.GONE
                view.clear()
            }
        }
    }

    private fun showZoomHud(ratio: Float) {
        val text = String.format(
            Locale.US,
            if (ratio < 10f) "%.1f\u00d7" else "%.0f\u00d7",
            ratio
        )
        showCameraHud(text, 850L)
    }

    private fun updateHudBottomMargin() {
        if (!::binding.isInitialized) return
        val params = binding.cameraHud.layoutParams as
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        val margin = ((if (histogramOn) 80 else 10) * resources.displayMetrics.density).toInt()
        if (params.bottomMargin == margin) return
        params.bottomMargin = margin
        binding.cameraHud.layoutParams = params
    }

    private fun showCameraHud(message: String, holdMs: Long) {
        if (settingsOpen || isFinishing || isDestroyed) return
        updateHudBottomMargin()
        val hud = binding.cameraHud
        hudHideRunnable?.let { hudHandler.removeCallbacks(it) }
        hud.animate().cancel()
        if (hud.text.toString() != message) hud.text = message
        if (hud.visibility != View.VISIBLE) {
            hud.visibility = View.VISIBLE
            hud.alpha = 0f
            hud.translationY = 8f * resources.displayMetrics.density
            hud.scaleX = 0.94f
            hud.scaleY = 0.94f
        }
        hud.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f).scaleY(1f)
            .setDuration(180)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()

        val hide = Runnable {
            hud.animate()
                .alpha(0f)
                .translationY(6f * resources.displayMetrics.density)
                .scaleX(0.96f).scaleY(0.96f)
                .setDuration(180)
                .setInterpolator(AccelerateInterpolator())
                .withEndAction {
                    if (hud.alpha <= 0.01f) hud.visibility = View.GONE
                }
                .start()
        }
        hudHideRunnable = hide
        hudHandler.postDelayed(hide, holdMs)
    }

    private fun hideCameraHud() {
        hudHideRunnable?.let { hudHandler.removeCallbacks(it) }
        hudHideRunnable = null
        val hud = binding.cameraHud
        if (hud.visibility != View.VISIBLE) return
        hud.animate().cancel()
        hud.animate()
            .alpha(0f)
            .setDuration(150)
            .withEndAction {
                if (hud.alpha <= 0.01f) hud.visibility = View.GONE
            }
            .start()
    }

    private fun closeSettingsPage() {
        if (!settingsOpen) return
        settingsOpen = false
        settingsBackCallback.isEnabled = false
        hideKeyboard()
        animateCameraBackdrop(open = false)

        val width = if (binding.settingsPage.width > 0) {
            binding.settingsPage.width.toFloat()
        } else {
            resources.displayMetrics.widthPixels.toFloat()
        }
        binding.settingsPage.animate().cancel()
        binding.settingsScrim.animate().cancel()
        binding.settingsCloseButton.animate().cancel()
        binding.settingsCloseButton.animate()
            .rotation(70f)
            .setDuration(220)
            .setInterpolator(AccelerateInterpolator())
            .start()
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

    private fun filterButtons(): Map<PhotoFilters.Filter, Button> = mapOf(
        PhotoFilters.Filter.NONE to binding.filterNone,
        PhotoFilters.Filter.BW to binding.filterBw,
        PhotoFilters.Filter.SEPIA to binding.filterSepia,
        PhotoFilters.Filter.WARM to binding.filterWarm,
        PhotoFilters.Filter.COOL to binding.filterCool,
        PhotoFilters.Filter.VIVID to binding.filterVivid,
        PhotoFilters.Filter.CYBER to binding.filterCyber,
        PhotoFilters.Filter.NEON to binding.filterNeon,
        PhotoFilters.Filter.INFERNO to binding.filterInferno,
        PhotoFilters.Filter.FROST to binding.filterFrost,
        PhotoFilters.Filter.NOIR to binding.filterNoir,
        PhotoFilters.Filter.SENTINEL to binding.filterSentinel
    )

    private fun setupFilters() {
        val buttons = filterButtons()
        buttons.forEach { (filter, button) ->
            button.setOnClickListener { v ->
                animatePress(v)
                selectFilter(filter)
                popChip(v)
            }
        }
        updateFilterSelection()
    }

    private fun updateFilterSelection() {
        val buttons = filterButtons()
        buttons.forEach { (filter, button) ->
            val selected = filter == activeFilter
            val brand = filter == PhotoFilters.Filter.SENTINEL
            button.isSelected = selected
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    when {
                        selected -> R.color.amber
                        brand -> R.color.sentinel_red
                        else -> R.color.text_primary
                    }
                )
            )
            button.animate()
                .alpha(if (selected) 1f else if (brand) 0.92f else 0.76f)
                .setDuration(180)
                .start()
        }
    }

    private fun popChip(view: View) {
        view.animate().cancel()
        view.animate()
            .scaleX(1.07f).scaleY(1.07f)
            .setDuration(110)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                view.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(210)
                    .setInterpolator(OvershootInterpolator(1.6f))
                    .start()
            }
            .start()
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
        pulseLivePreview()
        if (filter == PhotoFilters.Filter.NONE) {
            toast(if (grading.isActive) "Live color grading" else "Filter off")
        } else if (filter == PhotoFilters.Filter.SENTINEL) {
            toast("Sentinel signature look")
        } else {
            toast("Live ${filter.label} preview")
        }
    }

    /** A quick brightness pulse hides the instantaneous colour switch between looks. */
    private fun pulseLivePreview() {
        val view = binding.liveFilterView
        if (view.visibility != View.VISIBLE) return
        view.animate().cancel()
        view.alpha = 0.58f
        view.animate()
            .alpha(1f)
            .setDuration(240)
            .setInterpolator(DecelerateInterpolator(1.2f))
            .start()
    }

    private fun updateLiveFilterState() {
        val active = isLookActive()
        filteredPreviewAnalyzer?.let {
            it.filter = activeFilter
            it.grading = grading
            it.live = active
        }
        filteredPreviewAnalyzer?.live = active && !recording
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
        if (binding.liveFilterView.visibility != View.VISIBLE) {
            binding.liveFilterView.alpha = 0f
            binding.liveFilterView.visibility = View.VISIBLE
            binding.liveFilterView.animate()
                .alpha(1f)
                .setDuration(200)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        }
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
        if (watermark && parts.none { it.equals("Camera Sentinel", ignoreCase = true) }) {
            parts.add("Camera Sentinel")
        }
        return if (parts.isEmpty()) "Original" else parts.joinToString(" + ")
    }

    private fun lookTag(watermark: Boolean): String {
        val parts = mutableListOf<String>()
        if (activeFilter != PhotoFilters.Filter.NONE) parts.add(activeFilter.tag)
        if (grading.isActive) parts.add("graded")
        if (watermark) parts.add("sentinel")
        return if (parts.isEmpty()) "copy" else parts.distinct().joinToString("_")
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

        // The original stays at full resolution. The separate edited/watermarked
        // copy is capped near 16 MP so a 50 MP source cannot exhaust the heap
        // while filter, watermark, and encode copies coexist.
        var sampleSize = 1
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(originalUri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val pixels = bounds.outWidth.toLong() * bounds.outHeight.toLong()
            while (pixels / (sampleSize.toLong() * sampleSize) > 16_000_000L &&
                sampleSize < 8
            ) {
                sampleSize *= 2
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not measure photo for edited copy", e)
        }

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
                if (sampleSize >= 8) throw e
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
                stream.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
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
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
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

    /**
     * Picks the physically largest rear sensor instead of trusting enumeration order.
     * On multi-camera phones this keeps stills, preview, and video on the 50 MP main
     * sensor rather than a depth/macro/ultrawide auxiliary.
     */
    private fun mainBackCameraSelector(): CameraSelector =
        CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .addCameraFilter(object : CameraFilter {
                override fun filter(cameraInfos: List<CameraInfo>): List<CameraInfo> {
                    // CameraX calls retainAll on the returned list, so never return
                    // the unmodifiable input list here.
                    if (cameraInfos.size <= 1) return ArrayList(cameraInfos)
                    val best = cameraInfos.maxByOrNull { sensorRank(it) }
                        ?: return ArrayList(cameraInfos)
                    return if (sensorRank(best) > 0.0) {
                        arrayListOf(best)
                    } else {
                        ArrayList(cameraInfos)
                    }
                }
            })
            .build()

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun sensorRank(info: CameraInfo): Double = try {
        val camera2 = Camera2CameraInfo.from(info)
        val physical = camera2.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
        )
        val physicalArea = physical?.let { it.width.toDouble() * it.height.toDouble() } ?: 0.0
        if (physicalArea > 0.0) {
            physicalArea
        } else {
            val pixels = camera2.getCameraCharacteristic(
                CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE
            )
            pixels?.let { it.width.toDouble() * it.height.toDouble() } ?: 0.0
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not score rear camera", e)
        0.0
    }

    /** Reports the real sensor and HAL still sizes instead of assuming every phone is 50 MP. */
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun updateMainSensorInfo(cameraProvider: ProcessCameraProvider) {
        mainSensorMegapixels = 0.0
        maxExposedStillSize = null
        try {
            val info = cameraSelector.filter(cameraProvider.availableCameraInfos).firstOrNull()
                ?: return
            val camera2 = Camera2CameraInfo.from(info)
            camera2.getCameraCharacteristic(
                CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE
            )?.let { pixels ->
                mainSensorMegapixels =
                    pixels.width.toDouble() * pixels.height.toDouble() / 1_000_000.0
            }
            val map = camera2.getCameraCharacteristic(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            ) ?: return
            val sizes = mutableListOf<Size>()
            map.getOutputSizes(ImageFormat.JPEG)?.let { sizes.addAll(it.toList()) }
            map.getHighResolutionOutputSizes(ImageFormat.JPEG)?.let { sizes.addAll(it.toList()) }
            maxExposedStillSize = sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read still-size capabilities", e)
        }
    }

    private fun updateQualityStatus() {
        if (!::binding.isInitialized) return
        binding.highResSwitch.isChecked = highResOn
        binding.highResStatus.text = qualityStatusText()
    }

    private fun qualityStatusText(): String {
        val sensor = when {
            useFrontCamera && mainSensorMegapixels > 0.0 ->
                String.format(Locale.US, "Front sensor: %.1f MP", mainSensorMegapixels)
            useFrontCamera -> "Front camera selected"
            mainSensorMegapixels > 0.0 ->
                String.format(Locale.US, "Main rear sensor: %.1f MP", mainSensorMegapixels)
            else -> "Main rear camera selected"
        }
        val largest = maxExposedStillSize?.let {
            " \u00b7 largest HAL still: ${formatMegapixels(it)} MP (${it.width}\u00d7${it.height})"
        } ?: ""
        val mode = when {
            highResOn && maxResolutionActive -> "Maximum still resolution requested"
            highResOn -> "Maximum still size unsupported here; using fast sizes"
            else -> "Fast still mode (lower resolution, faster shots)"
        }
        val last = lastCaptureSize?.let {
            "\nLast photo: ${formatMegapixels(it)} MP (${it.width}\u00d7${it.height})"
        } ?: "\nNo photo taken this session"
        return "$sensor$largest\n$mode$last"
    }

    private fun formatMegapixels(size: Size): String =
        String.format(
            Locale.US,
            "%.1f",
            size.width.toDouble() * size.height.toDouble() / 1_000_000.0
        )

    private fun readSavedImageSize(uri: Uri): Size? = try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth > 0 && options.outHeight > 0) {
            Size(options.outWidth, options.outHeight)
        } else {
            null
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not read saved photo size", e)
        null
    }

    private fun bindCamera(cameraProvider: ProcessCameraProvider) {
        cameraSelector = if (useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            mainBackCameraSelector()
        }
        maxResolutionActive = true
        updateMainSensorInfo(cameraProvider)
        updateQualityStatus()

        val preview = Preview.Builder()
            .setResolutionSelector(previewResolution())
            .build().also {
            it.setSurfaceProvider(binding.previewView.surfaceProvider)
        }

        imageCapture = buildImageCapture(cameraProvider, cameraSelector)
        binding.noiseReductionStatus.text = noiseReductionSummary()

        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(Quality.UHD, FallbackStrategy.higherQualityOrLowerThan(Quality.FHD))
            )
            .setTargetVideoEncodingBitRate(VIDEO_BITRATE)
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
            val analyzer = FilteredPreviewAnalyzer(
                digitalStabilizer,
                { bitmap -> queueLiveFilterFrame(bitmap) },
                { bins ->
                    runOnUiThread {
                        if (histogramOn && !paused && !isFinishing && !isDestroyed) {
                            binding.histogramView.submit(bins)
                        }
                    }
                }
            ).apply {
                filter = activeFilter
                grading = this@MainActivity.grading
                live = this@MainActivity.isLookActive()
                mirror = useFrontCamera
                histogramEnabled = this@MainActivity.histogramOn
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
            Log.e(TAG, "Full camera binding failed", e)
            var rebound = false
            if (highResOn && maxResolutionActive) {
                try {
                    maxResolutionActive = false
                    provider.unbindAll()
                    imageCapture = buildImageCapture(provider, selector)
                    val p = Preview.Builder().setResolutionSelector(previewResolution()).build().also {
                        it.setSurfaceProvider(binding.previewView.surfaceProvider)
                    }
                    camera = provider.bindToLifecycle(
                        this, selector, p, imageCapture, videoCapture, imageAnalysis
                    )
                    rebound = true
                    Log.w(TAG, "High-res stills unsupported with this use-case mix; using fast sizes")
                } catch (eFast: Exception) {
                    Log.e(TAG, "Fast-size rebind failed", eFast)
                }
            }
            if (!rebound) {
                try {
                    provider.unbindAll()
                    val p = Preview.Builder().setResolutionSelector(previewResolution()).build().also {
                        it.setSurfaceProvider(binding.previewView.surfaceProvider)
                    }
                    camera = provider.bindToLifecycle(this, fallback, p, imageCapture, imageAnalysis)
                    videoCapture = null
                } catch (e2: Exception) {
                    Log.e(TAG, "Camera binding failed", e2)
                    toast("Failed to start camera")
                }
            }
        }
        updateQualityStatus()
        updateZoomUi(camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f)
        updateExposureControls()
        applyPreviewNoiseReduction()
        applyStabilization(stabilizerOn)
    }

    /** FAST noise reduction is intended for preview/video and keeps the frame rate up. */
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun applyPreviewNoiseReduction() {
        val cam = camera ?: return
        if (!noiseReductionOn || extensionMode != ExtensionMode.NONE) return
        try {
            val modes = Camera2CameraInfo.from(cam.cameraInfo).getCameraCharacteristic(
                CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
            )
            if (modes?.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST) != true) return
            val options = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(
                    CaptureRequest.NOISE_REDUCTION_MODE,
                    CameraMetadata.NOISE_REDUCTION_MODE_FAST
                )
                .build()
            Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(options)
        } catch (e: Exception) {
            Log.w(TAG, "Preview noise reduction unavailable", e)
        }
    }

    private fun switchCamera() {
        useFrontCamera = !useFrontCamera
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
        applyGridStyle(gridStyle.next(), animated = true)
        CameraPrefs.setGridStyle(this, gridStyle.key)
    }

    private fun applyGridStyle(style: GridOverlay.Style, animated: Boolean) {
        gridStyle = style
        binding.gridOverlay.style = style
        binding.gridOverlay.animate().cancel()
        binding.gridButton.text = style.label
        setControlActive(binding.gridButton, style != GridOverlay.Style.OFF, R.color.text_secondary)
        if (!animated) {
            binding.gridOverlay.alpha = 1f
            return
        }
        val targetAlpha = if (settingsOpen) 0.18f else 1f
        binding.gridOverlay.alpha = 0.22f
        binding.gridOverlay.animate()
            .alpha(targetAlpha)
            .setDuration(320)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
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

    /** The display only needs a 1080p preview; leaving the sensor headroom for photos and 4K video. */
    private fun previewResolution(): ResolutionSelector =
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(1920, 1080),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

    /** Full sensor area instead of a cropped 16:9 frame; the largest still wins in 50 MP mode. */
    private fun photoResolution(): ResolutionSelector {
        val wantLargest = highResOn && maxResolutionActive
        val builder = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .setAllowedResolutionMode(
                if (wantLargest) {
                    ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                } else {
                    ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION
                }
            )
        if (wantLargest) {
            // 50 MP sensors often report e.g. 8120x6180, which CameraX's strict
            // 4:3 grouping does not treat as 4:3. Sort by area so the full sensor
            // still is preferred over a smaller 4:3 stream.
            builder.setResolutionFilter { sizes, _ ->
                sizes.sortedByDescending { it.width.toLong() * it.height.toLong() }
            }
        }
        return builder.build()
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun buildImageCapture(
        cameraProvider: ProcessCameraProvider,
        selector: CameraSelector
    ): ImageCapture {
        val builder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setJpegQuality(100)
            .setResolutionSelector(photoResolution())

        // Vendor extensions such as Night/HDR bring their own multi-frame pipeline.
        if (noiseReductionOn && extensionMode == ExtensionMode.NONE) {
            noiseReductionMode = resolveNoiseReductionMode(cameraProvider, selector)
            if (noiseReductionMode != CameraMetadata.NOISE_REDUCTION_MODE_OFF) {
                Camera2Interop.Extender(builder).setCaptureRequestOption(
                    CaptureRequest.NOISE_REDUCTION_MODE,
                    noiseReductionMode
                )
            }
        } else {
            noiseReductionMode = CameraMetadata.NOISE_REDUCTION_MODE_OFF
        }

        return builder.build().apply { flashMode = this@MainActivity.flashMode }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun resolveNoiseReductionMode(
        cameraProvider: ProcessCameraProvider,
        selector: CameraSelector
    ): Int {
        return try {
            val info = selector.filter(cameraProvider.availableCameraInfos).firstOrNull()
                ?: return CameraMetadata.NOISE_REDUCTION_MODE_OFF
            val modes = Camera2CameraInfo.from(info).getCameraCharacteristic(
                CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
            ) ?: return CameraMetadata.NOISE_REDUCTION_MODE_OFF
            when {
                modes.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY) ->
                    CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
                modes.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST) ->
                    CameraMetadata.NOISE_REDUCTION_MODE_FAST
                else -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
            }
        } catch (e: Exception) {
            Log.w(TAG, "Noise reduction capability unavailable", e)
            CameraMetadata.NOISE_REDUCTION_MODE_OFF
        }
    }

    private fun noiseReductionSummary(): String = when {
        !noiseReductionOn -> "Off \u00b7 camera default processing"
        extensionMode != ExtensionMode.NONE -> "Using the selected camera mode's own processing"
        noiseReductionMode == CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY ->
            "Stills: high quality \u00b7 Video: fast hardware mode"
        noiseReductionMode == CameraMetadata.NOISE_REDUCTION_MODE_FAST ->
            "Hardware noise reduction \u00b7 fast mode"
        else -> "Camera default processing \u00b7 mode not exposed"
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun applyStabilization(enabled: Boolean) {
        val cam = camera ?: return
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val videoModes = info.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES
        )
        val opticalModes = info.getCameraCharacteristic(
            CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION
        )
        val videoSupported =
            videoModes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
        val opticalSupported =
            opticalModes?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        if (enabled && !videoSupported && !opticalSupported) {
            Log.w(TAG, "Stabilization not exposed by this camera")
            stabilizerOn = false
            binding.stabilizerButton.text = "Stabilizer"
            setControlActive(binding.stabilizerButton, false, R.color.text_secondary)
            return
        }

        val options = CaptureRequestOptions.Builder()
        if (videoSupported) {
            options.setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (enabled) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            )
        }
        if (opticalSupported) {
            options.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (enabled) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }

        try {
            Camera2CameraControl.from(cam.cameraControl)
                .addCaptureRequestOptions(options.build())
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
        updateZoomUi(newRatio)
        showZoomHud(newRatio)
    }

    private fun applyZoomPreset(ratio: Float) {
        setZoomPreset(ratio)
    }

    private fun setZoomPreset(ratio: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val target = ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        camera?.cameraControl?.setZoomRatio(target)
        updateZoomUi(target)
        showZoomHud(target)
    }

    private fun updateZoomUi(ratio: Float) {
        if (!::binding.isInitialized) return
        val buttons = listOf(
            binding.zoom1x to 1f,
            binding.zoom2x to 2f,
            binding.zoom5x to 5f
        )
        val nearest = buttons.minByOrNull { abs(it.second - ratio) }?.second ?: 1f
        val previous = lastZoomPreset
        if (previous == nearest) return
        lastZoomPreset = nearest
        buttons.forEach { (button, value) ->
            val selected = value == nearest
            button.isSelected = selected
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.amber else R.color.text_secondary
                )
            )
            button.animate().cancel()
            if (selected && previous != null) {
                button.scaleX = 1.12f
                button.scaleY = 1.12f
                button.animate()
                    .alpha(1f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(240)
                    .setInterpolator(OvershootInterpolator(1.45f))
                    .start()
            } else {
                button.animate()
                    .alpha(if (selected) 1f else 0.82f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(170)
                    .start()
            }
        }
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
                        binding.exposureSlider.progress = newIndex - range.lower
                        updateExposureReadout(newIndex)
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
                val index = progress + lower
                camera?.cameraControl?.setExposureCompensationIndex(index)
                updateExposureReadout(index)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun updateExposureControls() {
        val exposure = camera?.cameraInfo?.exposureState ?: return
        val supported = exposure.isExposureCompensationSupported
        binding.exposureSlider.isEnabled = supported
        if (!supported) {
            binding.exposureValue.text = "\u2014"
            return
        }
        val range = exposure.exposureCompensationRange
        binding.exposureSlider.max = (range.upper - range.lower).coerceAtLeast(0)
        binding.exposureSlider.progress = exposure.exposureCompensationIndex - range.lower
        updateExposureReadout(exposure.exposureCompensationIndex)
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun exposureStepEv(): Float {
        return try {
            val info = camera?.cameraInfo ?: return 1f / 3f
            val step = Camera2CameraInfo.from(info)
                .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            step?.let { it.numerator.toFloat() / it.denominator.toFloat() }
                ?.takeIf { it > 0f } ?: (1f / 3f)
        } catch (e: Exception) {
            Log.w(TAG, "Exposure step unavailable", e)
            1f / 3f
        }
    }

    private fun updateExposureReadout(index: Int) {
        if (!::binding.isInitialized) return
        val ev = index * exposureStepEv()
        binding.exposureValue.text = if (abs(ev) < 0.05f) {
            "0.0"
        } else {
            String.format(Locale.US, "%+.1f", ev)
        }
    }

    // ---------- Shutter / photo / burst + timer ----------

    private fun shutter() {
        if (countdownActive) return
        if (timerSeconds <= 0) {
            takePhoto()
            return
        }
        countdownActive = true
        var remaining = timerSeconds
        showCountdownNumber(remaining)
        val tick = object : Runnable {
            override fun run() {
                if (!countdownActive) return
                remaining--
                if (remaining > 0) {
                    showCountdownNumber(remaining)
                    countdownHandler.postDelayed(this, 1000)
                } else {
                    finishCountdownAndCapture()
                }
            }
        }
        countdownRunnable = tick
        countdownHandler.postDelayed(tick, 1000)
    }

    private fun showCountdownNumber(seconds: Int) {
        val overlay = binding.countdownOverlay
        if (overlay.visibility != View.VISIBLE) {
            overlay.visibility = View.VISIBLE
            overlay.alpha = 0f
            overlay.animate()
                .alpha(1f)
                .setDuration(160)
                .start()
        }
        val number = binding.countdownNumber
        number.animate().cancel()
        number.text = seconds.toString()
        number.alpha = 0.15f
        number.scaleX = 1.38f
        number.scaleY = 1.38f
        number.animate()
            .alpha(1f)
            .scaleX(1f).scaleY(1f)
            .setDuration(260)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .start()
    }

    private fun finishCountdownAndCapture() {
        countdownActive = false
        countdownRunnable = null
        hideCountdownOverlay()
        takePhoto()
    }

    private fun cancelCountdown() {
        if (!countdownActive) return
        countdownActive = false
        countdownRunnable?.let { countdownHandler.removeCallbacks(it) }
        countdownRunnable = null
        hideCountdownOverlay()
    }

    private fun hideCountdownOverlay() {
        val overlay = binding.countdownOverlay
        if (overlay.visibility != View.VISIBLE) return
        overlay.animate().cancel()
        overlay.animate()
            .alpha(0f)
            .setDuration(180)
            .withEndAction {
                overlay.visibility = View.GONE
                overlay.alpha = 1f
                binding.countdownNumber.alpha = 1f
                binding.countdownNumber.scaleX = 1f
                binding.countdownNumber.scaleY = 1f
            }
            .start()
    }

    private fun takePhoto() {
        flashCapture()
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
                    val savedSize = output.savedUri?.let { readSavedImageSize(it) }
                    if (savedSize != null) {
                        lastCaptureSize = savedSize
                        updateQualityStatus()
                    }
                    val resolution = savedSize?.let { " \u00b7 ${formatMegapixels(it)} MP" } ?: ""
                    val keepOriginal = if (isLookActive() || watermarkOn) {
                        " \u00b7 ORIGINAL KEPT"
                    } else {
                        ""
                    }
                    showCameraHud("SAVED$resolution$keepOriginal", 1600L)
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

    /** Frees the analysis/filter pipeline while the encoder needs CPU and bandwidth. */
    private fun pauseAnalysisForRecording() {
        filteredPreviewAnalyzer?.live = false
        filteredPreviewAnalyzer?.histogramEnabled = false
        digitalStabilizer.active = false
    }

    private fun resumeAnalysisAfterRecording() {
        filteredPreviewAnalyzer?.live = isLookActive()
        filteredPreviewAnalyzer?.histogramEnabled = histogramOn
        digitalStabilizer.active = digitalOn
    }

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
                    pauseAnalysisForRecording()
                    setRecordButtonState(true, animated = true)
                    beginRecordingIndicator()
                }
                is VideoRecordEvent.Finalize -> {
                    if (event.error != VideoRecordEvent.Finalize.ERROR_NONE) {
                        Log.e(TAG, "Video capture failed: ${event.error}")
                        toast("Video capture failed")
                    } else {
                        showCameraHud("VIDEO SAVED", 1400L)
                    }
                    recording = false
                    activeRecording = null
                    endRecordingIndicator()
                    setRecordButtonState(false, animated = true)
                    resumeAnalysisAfterRecording()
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

    /** Cross-fades the record button between its record and stop states. */
    private fun setRecordButtonState(isRecording: Boolean, animated: Boolean) {
        val apply = {
            binding.recordButton.text =
                getString(if (isRecording) R.string.stop_recording else R.string.record_video)
            binding.recordButton.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isRecording) R.color.recording_red else R.color.text_primary
                )
            )
            binding.recordButton.setCompoundDrawablesWithIntrinsicBounds(
                if (isRecording) R.drawable.ic_stop_square else R.drawable.ic_record_dot,
                0,
                0,
                0
            )
        }
        if (!animated) {
            apply()
            return
        }
        binding.recordButton.animate().cancel()
        binding.recordButton.animate()
            .alpha(0f)
            .scaleX(0.94f).scaleY(0.94f)
            .setDuration(90)
            .withEndAction {
                apply()
                binding.recordButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                binding.recordButton.animate()
                    .alpha(1f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(220)
                    .setInterpolator(OvershootInterpolator(1.12f))
                    .start()
            }
            .start()
    }

    private fun beginRecordingIndicator() {
        recordingStartedAt = SystemClock.elapsedRealtime()
        binding.recordingTime.text = formatRecordingTime(0L)
        val badge = binding.recordingBadge
        badge.animate().cancel()
        badge.visibility = View.VISIBLE
        badge.alpha = 0f
        badge.translationY = -6f * resources.displayMetrics.density
        badge.scaleX = 0.92f
        badge.scaleY = 0.92f
        badge.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f).scaleY(1f)
            .setDuration(260)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
        binding.recordingOverlay.setRecording(true)
        startRecordingTicker()
    }

    private fun startRecordingTicker() {
        stopRecordingTicker()
        recordingTicker = object : Runnable {
            override fun run() {
                if (!recording) return
                updateRecordingClock()
                recordingTimeHandler.postDelayed(this, 500)
            }
        }
        recordingTimeHandler.post(recordingTicker!!)
        recordingPulse = ObjectAnimator.ofFloat(binding.recordingDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 680L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopRecordingTicker() {
        recordingTicker?.let { recordingTimeHandler.removeCallbacks(it) }
        recordingTicker = null
        recordingPulse?.cancel()
        recordingPulse = null
        binding.recordingDot.alpha = 1f
    }

    private fun updateRecordingClock() {
        val elapsed = (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L)
        binding.recordingTime.text = formatRecordingTime(elapsed)
    }

    private fun formatRecordingTime(elapsedMs: Long): String {
        val totalSeconds = elapsedMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun endRecordingIndicator() {
        stopRecordingTicker()
        binding.recordingOverlay.setRecording(false)
        val badge = binding.recordingBadge
        if (badge.visibility != View.VISIBLE) return
        badge.animate().cancel()
        badge.animate()
            .alpha(0f)
            .scaleX(0.94f).scaleY(0.94f)
            .setDuration(180)
            .withEndAction {
                badge.visibility = View.GONE
                badge.alpha = 1f
                badge.scaleX = 1f
                badge.scaleY = 1f
                badge.translationY = 0f
            }
            .start()
    }

    // ---------- Misc ----------

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeShutterOn && !settingsOpen &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if ((event?.repeatCount ?: 0) == 0) {
                when {
                    binding.filterPreviewContainer.visibility == View.VISIBLE -> hideFilterPreview()
                    countdownActive -> Unit
                    recording -> stopRecording()
                    else -> shutter()
                }
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeShutterOn && !settingsOpen &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        paused = true
        cancelCountdown()
        binding.horizonLevel.setActive(false)
        hideCameraHud()
        if (recording) stopRecordingTicker()
        clearPendingLiveFrame()
        hideLiveFilterView()
    }

    override fun onResume() {
        super.onResume()
        paused = false
        binding.horizonLevel.setActive(horizonOn)
        if (recording) {
            binding.recordingBadge.visibility = View.VISIBLE
            startRecordingTicker()
        }
        if (isLookActive() && !recording) {
            binding.liveFilterView.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activeRecording?.stop()
        countdownHandler.removeCallbacksAndMessages(null)
        hudHandler.removeCallbacksAndMessages(null)
        binding.horizonLevel.setActive(false)
        binding.recordingOverlay.setRecording(false)
        stopRecordingTicker()
        binding.recordingBadge.animate().cancel()
        previewHideHandler.removeCallbacksAndMessages(null)
        previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        previewBitmap = null
        liveFrameHandler.removeCallbacksAndMessages(null)
        clearPendingLiveFrame()
        cameraExecutor.shutdown()
    }

    companion object {
        private const val TAG = "CameraApp"

        // High-bitrate video keeps 4K/FHD detail instead of heavy compression.
        private const val VIDEO_BITRATE = 40_000_000
    }
}
