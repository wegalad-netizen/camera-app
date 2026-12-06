# Camera (native Android app)

A native Android camera app written in Kotlin with CameraX. No web views.

Features:
- Edge-to-edge native camera UI with an animated shutter, live recording timer,
  zoom presets (1x / 2x / 5x), EV readout, and a custom launcher icon
- 12 native live looks: B&W, Sepia, Warm, Cool, Vivid, Cyber, Neon, Inferno,
  Frost, Noir, REDMAGIC signature, and None (original)
- Live color grading (brightness, contrast, saturation, warmth, tint)
- Animated recording frame and REC badge, with a morphing record/stop button
- Animated 3s/10s timer countdown overlay
- Real horizon level (rotation-vector sensor) and a live luma histogram
- Three composition grids: 3x3, golden ratio, and center crosshair
- Animated zoom HUD, spring zoom presets, and a capture pulse + saved HUD
- RedMagic watermark on a separate saved copy; the original stays clean
- Right-side Settings page for updates, watermark, quality, viewfinder, Gemini, and shutter
- Photo capture, front/back camera, flash, torch, timer, burst, and grid
- Optional volume-key shutter for photo capture and stopping video
- Haptic, spring-based control motion and a soft viewfinder vignette
- Night, HDR, Portrait, Auto, and Face Retouch extension modes when supported
- Optical/electronic stabilization (on by default) and optional preview stabilizer
- 4K video with FHD fallback, high-bitrate encoding, and no filter work while recording
- Full 4:3 sensor photos at JPEG 100 with hardware noise reduction on by default
- Fast hardware noise reduction for the live preview and video, plus 40 Mbps recording
- 1080p preview and cached filter matrices reduce heat and leave headroom for capture
- Originals and edited copies are saved to `Pictures/CameraApp`

## Image quality on a Nubia V80 Design

The app uses Android's public CameraX/Camera2 pipeline, which still uses the
phone's camera HAL and hardware noise reduction. Nubia's private AI camera
pipeline is only available to the stock Nubia camera app and is not exposed to
third-party apps. When the sensor reports support, the app requests
high-quality multi-frame noise reduction, full-sensor 4:3 stills, and a high
video bitrate. Night/HDR/Portrait extension modes are used when the phone
advertises them.

## Building

This project builds an installable debug APK with Gradle on GitHub Actions
(see `.github/workflows/build-apk.yml`); the workflow uploads the APK as a
build artifact named `camera-app-debug-apk`.

You can also build locally on a machine with Android SDK + JDK 17:

```
gradle assembleDebug      # outputs app/build/outputs/apk/debug/app-debug.apk
```

Requirements: Android SDK Platform 34, JDK 17, Gradle 8.7.

## Installing

Download the APK from the latest release:

https://github.com/wegalad-netizen/camera-app/releases/latest/download/app-debug.apk

You may need to allow installing apps from unknown sources. The in-app updater
uses the same stable signing key, so newer builds install over older ones.
