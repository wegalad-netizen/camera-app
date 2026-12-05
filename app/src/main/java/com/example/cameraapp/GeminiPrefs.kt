package com.example.cameraapp

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Secure local storage for optional Gemini settings. Nothing is committed. */
object GeminiPrefs {
    private const val FILE = "gemini_secure_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_MODE = "gemini_mode"

    enum class Mode { OFF, SUGGESTIONS, ENHANCED_COPY, SUGGESTIONS_AND_ENHANCED }

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        FILE,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun save(context: Context, apiKey: String, model: String, mode: Mode) {
        prefs(context).edit()
            .putString(KEY_API, apiKey)
            .putString(KEY_MODEL, model)
            .putString(KEY_MODE, mode.name)
            .apply()
    }

    fun apiKey(context: Context): String = prefs(context).getString(KEY_API, "") ?: ""
    fun model(context: Context): String = prefs(context).getString(KEY_MODEL, "") ?: ""
    fun mode(context: Context): Mode =
        runCatching { Mode.valueOf(prefs(context).getString(KEY_MODE, Mode.OFF.name) ?: Mode.OFF.name) }
            .getOrDefault(Mode.OFF)
}
