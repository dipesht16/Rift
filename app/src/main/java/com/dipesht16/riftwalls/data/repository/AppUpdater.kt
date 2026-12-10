package com.dipesht16.riftwalls.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dipesht16.riftwalls.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable
data class AbiApkInfo(
    val url: String,
    val sha256: String? = null
)

@Serializable
data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String = "",
    val sha256: String? = null,
    val apks: Map<String, AbiApkInfo> = emptyMap(),
    val changelog: String = "",
    val forceUpdate: Boolean = false
)

object AppUpdater {
    const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/dipesht16/Depth/main/version.json"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun checkForUpdate(context: Context): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val currentVersionCode = getCurrentVersionCode(context)
        val url = URL("$VERSION_JSON_URL?t=${System.currentTimeMillis()}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            useCaches = false
        }
        try {
            if (conn.responseCode !in 200..299) return@withContext null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val info = json.decodeFromString<AppUpdateInfo>(raw)
            if (info.versionCode > currentVersionCode) info else null
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun selectBestApk(info: AppUpdateInfo): Pair<String, String?> {
        for (abi in Build.SUPPORTED_ABIS) {
            val match = info.apks[abi]
            if (match != null && match.url.isNotBlank()) {
                return match.url to match.sha256
            }
        }
        return info.apkUrl to info.sha256
    }

    fun selectedAbiLabel(info: AppUpdateInfo): String {
        for (abi in Build.SUPPORTED_ABIS) {
            if (info.apks.containsKey(abi)) return abi
        }
        return "universal"
    }

    suspend fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val (apkUrl, expectedSha256) = selectBestApk(info)
        require(apkUrl.startsWith("https://")) {
            "Insecure or missing APK download URL."
        }

        val updatesDir = File(context.cacheDir, "updates").apply {
            if (exists()) listFiles()?.forEach { it.delete() }
            mkdirs()
        }
        val destFile = File(updatesDir, "depth-update-${info.versionCode}.apk")

        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download failed (HTTP ${conn.responseCode})")
            }
            val totalBytes = conn.contentLengthLong.coerceAtLeast(0L)
            var downloadedBytes = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)

            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloadedBytes += read
                        if (totalBytes > 0L) {
                            onProgress((downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }

            if (destFile.length() == 0L) {
                destFile.delete()
                throw IllegalStateException("Downloaded APK is empty.")
            }

            if (!expectedSha256.isNullOrBlank()) {
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualHex.equals(expectedSha256.trim(), ignoreCase = true)) {
                    destFile.delete()
                    throw SecurityException("APK checksum verification failed.")
                }
            }

            onProgress(1f)
            destFile
        } finally {
            conn.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun buildUnknownSourcesIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    @Suppress("DEPRECATION")
    private fun getCurrentVersionCode(context: Context): Int {
        return try {
            val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                pkgInfo.versionCode
            }
        } catch (_: Exception) {
            BuildConfig.VERSION_CODE
        }
    }
}
