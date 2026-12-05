package com.example.cameraapp

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Optional Gemini REST client. Requires user-provided key + model. Not verified. */
object GeminiClient {

    fun analyzeImage(
        apiKey: String,
        model: String,
        jpeg: ByteArray,
        onDone: (String?) -> Unit
    ) {
        if (apiKey.isBlank() || model.isBlank()) { onDone(null); return }
        Thread {
            val result = try {
                val base64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
                val body = JSONObject()
                    .put("contents", org.json.JSONArray().put(
                        JSONObject().put("parts", org.json.JSONArray()
                            .put(JSONObject().put("text", "Analyze this photo. Suggest scene, lighting, framing, filters, and quality improvements. Do not invent pixels. Output concise JSON."))
                            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", base64)))
                        )
                    ))
                    .toString()
                post(model, apiKey, body)
            } catch (e: Exception) { null }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onDone(result) }
        }.start()
    }

    private fun post(model: String, apiKey: String, body: String): String? {
        val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30000
            readTimeout = 60000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val candidates = json.optJSONArray("candidates") ?: return null
            val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return null
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                parts.optJSONObject(i)?.optString("text")?.let { sb.append(it) }
            }
            return sb.toString().ifEmpty { null }
        } finally { conn.disconnect() }
    }
}
