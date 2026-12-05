# Camera (native Android app)

A native Android camera app written in Kotlin with CameraX. No web views.

Features:
- Live camera preview
- Take photo (saved to `Pictures/CameraApp` in your gallery)
- Switch between back and front camera
- Runtime camera permission request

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

Download `app-debug.apk` from the workflow artifact (or `app-debug.apk`
after a local build), copy it to your Android device, and open it. You may
need to allow installing apps from unknown sources.
