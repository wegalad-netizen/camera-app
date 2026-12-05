package com.example.cameraapp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks GitHub Releases for a newer version and sideloads the update APK. */
object UpdateChecker {

    @Volatile var lastError: String? = null

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String
    )

    // Published by the release workflow; repo is public.
    private const val VERSION_URL =
        "https://github.com/wegalad-netizen/camera-app/releases/latest/download/version.json"

    fun checkForUpdate(context: Context, onResult: (UpdateInfo?) -> Unit) {
        val appContext = context.applicationContext
        Thread {
            val info = try {
                lastError = null
                val text = httpGet(VERSION_URL)
                val json = JSONObject(text)
                val remote = UpdateInfo(
                    versionCode = json.optInt("versionCode", 0),
                    versionName = json.optString("versionName", ""),
                    apkUrl = json.optString("apkUrl", "")
                )
                if (remote.versionCode > currentVersionCode(appContext) && remote.apkUrl.isNotEmpty()) remote
                else {
                    lastError = "No newer version (remote=${remote.versionCode}, installed=${currentVersionCode(appContext)})"
                    null
                }
            } catch (e: Exception) {
                lastError = "Update check failed: ${e.message}"
                android.util.Log.e("UpdateChecker", "checkForUpdate failed", e)
                null
            }
            Handler(Looper.getMainLooper()).post { onResult(info) }
        }.start()
    }

    fun downloadAndInstall(context: Context, info: UpdateInfo) {
        val appContext = context.applicationContext
        toast(appContext, "Downloading update...")
        Thread {
            val apk = try {
                downloadApk(appContext, info.apkUrl)
            } catch (e: Exception) {
                lastError = "Download failed: ${e.message}"
                android.util.Log.e("UpdateChecker", "download failed", e)
                null
            }
            Handler(Looper.getMainLooper()).post {
                if (apk != null) installApk(appContext, apk)
                else toast(appContext, "Update download failed")
            }
        }.start()
    }

    private fun currentVersionCode(context: Context): Int {
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0)).longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0).versionCode
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "CameraApp-Updater")
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw RuntimeException("HTTP ${conn.responseCode}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadApk(context: Context, apkUrl: String): File {
        val outFile = File(context.cacheDir, "update.apk")
        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "CameraApp-Updater")
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw RuntimeException("HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            conn.disconnect()
        }
        return outFile
    }

    private fun installApk(context: Context, apkFile: File) {
        // Android 8.0+: require per-app "install unknown apps".
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            toast(context, "Allow installing unknown apps, then tap update again")
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        }

        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
