# Camera (native Android app)

A native Android camera app written in Kotlin with CameraX. No web views.

Features:
- Edge-to-edge native camera UI with an animated shutter, live recording timer,
  zoom presets (1x / 2x / 5x), EV readout, and a custom launcher icon
- Live camera preview with native B&W, Sepia, Warm, Cool, and Vivid filters
- Live color grading (brightness, contrast, saturation, warmth, tint)
- RedMagic watermark on a separate saved copy; the original stays clean
- Right-side Settings page for updates, watermark, and optional Gemini
- Photo capture, front/back camera, flash, torch, timer, burst, and grid
- Haptic, spring-based control motion and a soft viewfinder vignette
- Night, HDR, Portrait, Auto, and Face Retouch extension modes when supported
- Optical/electronic stabilization and optional preview stabilizer
- 4K video with FHD fallback (video is unfiltered)
- Originals and edited copies are saved to `Pictures/CameraApp`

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
