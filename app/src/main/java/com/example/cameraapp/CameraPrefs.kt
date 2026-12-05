package com.example.cameraapp

import android.content.Context

/** Native camera controls that are safe to persist locally. */
object CameraPrefs {
    private const val FILE = "camera_ui_prefs"
    private const val KEY_VOLUME_SHUTTER = "volume_key_shutter"

    fun volumeShutterEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_VOLUME_SHUTTER, true)

    fun setVolumeShutterEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VOLUME_SHUTTER, enabled)
            .apply()
    }
}
