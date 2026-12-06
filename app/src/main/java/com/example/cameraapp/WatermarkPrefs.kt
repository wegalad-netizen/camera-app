package com.example.cameraapp

import android.content.Context

/** Small UI preferences that are not sensitive. */
object WatermarkPrefs {
    private const val FILE = "camera_ui_prefs"
    private const val KEY_WATERMARK = "camera_sentinel_watermark"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_WATERMARK, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WATERMARK, enabled)
            .apply()
    }
}
