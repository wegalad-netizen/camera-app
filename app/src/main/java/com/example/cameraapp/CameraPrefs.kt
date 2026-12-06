package com.example.cameraapp

import android.content.Context

/** Native camera controls that are safe to persist locally. */
object CameraPrefs {
    private const val FILE = "camera_ui_prefs"
    private const val KEY_VOLUME_SHUTTER = "volume_key_shutter"
    private const val KEY_HORIZON_LEVEL = "horizon_level"
    private const val KEY_HISTOGRAM = "live_histogram"
    private const val KEY_GRID_STYLE = "grid_style"
    private const val KEY_NOISE_REDUCTION = "noise_reduction"
    private const val KEY_HIGH_RES = "high_res_50mp"

    fun volumeShutterEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_VOLUME_SHUTTER, true)

    fun setVolumeShutterEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VOLUME_SHUTTER, enabled)
            .apply()
    }

    fun horizonLevelEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_HORIZON_LEVEL, true)

    fun setHorizonLevelEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HORIZON_LEVEL, enabled)
            .apply()
    }

    fun histogramEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_HISTOGRAM, false)

    fun setHistogramEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HISTOGRAM, enabled)
            .apply()
    }

    fun gridStyle(context: Context): Int =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getInt(KEY_GRID_STYLE, 0)

    fun setGridStyle(context: Context, style: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GRID_STYLE, style)
            .apply()
    }

    fun noiseReductionEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOISE_REDUCTION, true)

    fun setNoiseReductionEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOISE_REDUCTION, enabled)
            .apply()
    }

    /** Uses the main rear sensor's maximum-resolution Camera2 path when the HAL exposes it. */
    fun highResEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIGH_RES, true)

    fun setHighResEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HIGH_RES, enabled)
            .apply()
    }
}
