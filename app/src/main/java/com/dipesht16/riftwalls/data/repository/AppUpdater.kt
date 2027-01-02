package com.dipesht16.riftwalls.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.dipesht16.riftwalls.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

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

sealed class UpdateCheckResult {
    data class Available(val info: AppUpdateInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data object Error : UpdateCheckResult()
}

object AppUpdater {
    const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/dipesht16/Rift/main/version.json"
    private const val PREFS_NAME = "rift_updater_cache"
    private const val KEY_LAST_ETAG = "last_etag"
    private const val KEY_CACHED_VERSION_JSON = "cached_version_json"
    private const val KEY_LAST_CHECKED_MS = "last_checked_ms"
    private const val AUTO_CHECK_COOLDOWN_MS = 6L * 60L * 60L * 1000L

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun checkForUpdate(
        context: Context,
        forceRefresh: Boolean = false
    ): AppUpdateInfo? =
        (checkForUpdateResult(context, forceRefresh) as? UpdateCheckResult.Available)?.info

    suspend fun checkForUpdateResult(
        context: Context,
        forceRefresh: Boolean = false
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersionCode = getCurrentVersionCode(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedJson = prefs.getString(KEY_CACHED_VERSION_JSON, null)
        val lastCheckedMs = prefs.getLong(KEY_LAST_CHECKED_MS, 0L)
        val now = System.currentTimeMillis()

        if (!forceRefresh && !cachedJson.isNullOrBlank() && (now - lastCheckedMs) in 0 until AUTO_CHECK_COOLDOWN_MS) {
            return@withContext runCatching {
                evaluateUpdateInfo(
                    context = context,
                    info = json.decodeFromString<AppUpdateInfo>(cachedJson),
                    currentVersionCode = currentVersionCode,
                    allowNetworkNotes = false
                )
            }.getOrDefault(UpdateCheckResult.Error)
        }

        if (!com.dipesht16.riftwalls.data.service.NetworkHelper.isOnline(context)) {
            return@withContext UpdateCheckResult.Error
        }

        val savedEtag = if (!forceRefresh && !cachedJson.isNullOrBlank()) {
            prefs.getString(KEY_LAST_ETAG, null)
        } else {
            null
        }
        val url = URL(VERSION_JSON_URL)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "RiftWalls-Android/${BuildConfig.VERSION_NAME}")
            if (!savedEtag.isNullOrBlank()) {
                setRequestProperty("If-None-Match", savedEtag)
            }
        }
        try {
            when (conn.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    if (cachedJson.isNullOrBlank()) return@withContext UpdateCheckResult.Error
                    prefs.edit().putLong(KEY_LAST_CHECKED_MS, now).apply()
                    val info = json.decodeFromString<AppUpdateInfo>(cachedJson)
                    evaluateUpdateInfo(context, info, currentVersionCode, allowNetworkNotes = false)
                }
                in 200..299 -> {
                    val raw = conn.inputStream.bufferedReader().use { it.readText() }
                    val etag = conn.getHeaderField("ETag")?.trim()
                    val info = json.decodeFromString<AppUpdateInfo>(raw)
                    val editor = prefs.edit()
                        .putString(KEY_CACHED_VERSION_JSON, raw)
                        .putLong(KEY_LAST_CHECKED_MS, now)
                    if (!etag.isNullOrBlank()) {
                        editor.putString(KEY_LAST_ETAG, etag)
                    } else {
                        editor.remove(KEY_LAST_ETAG)
                    }
                    editor.apply()
                    evaluateUpdateInfo(context, info, currentVersionCode, allowNetworkNotes = true)
                }
                else -> {
                    runCatching { conn.errorStream?.use { it.readBytes() } }
                    UpdateCheckResult.Error
                }
            }
        } catch (_: Exception) {
            UpdateCheckResult.Error
        } finally {
            conn.disconnect()
        }
    }

    private fun evaluateUpdateInfo(
        context: Context,
        info: AppUpdateInfo,
        currentVersionCode: Int,
        allowNetworkNotes: Boolean
    ): UpdateCheckResult {
        return if (info.versionCode > currentVersionCode) {
            val tag = if (info.versionName.startsWith("v", ignoreCase = true)) {
                info.versionName
            } else {
                "v${info.versionName}"
            }
            val hasInlineChangelog = info.changelog.isNotBlank() &&
                !info.changelog.equals("Release $tag", ignoreCase = true) &&
                !info.changelog.equals("Release ${info.versionName}", ignoreCase = true)
            val resolved = if (hasInlineChangelog) {
                info
            } else {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val notesKey = "cached_notes_${info.versionName}"
                val cachedNotes = prefs.getString(notesKey, null)
                val releaseNotes = if (!cachedNotes.isNullOrBlank()) {
                    cachedNotes
                } else if (allowNetworkNotes) {
                    fetchGithubReleaseNotes(info.versionName)?.also {
                        prefs.edit().putString(notesKey, it).apply()
                    }
                } else null
                if (!releaseNotes.isNullOrBlank()) {
                    info.copy(changelog = releaseNotes)
                } else {
                    info
                }
            }
            UpdateCheckResult.Available(resolved)
        } else {
            UpdateCheckResult.UpToDate
        }
    }

    private fun fetchGithubReleaseNotes(versionName: String): String? {
        val tag = if (versionName.startsWith("v", ignoreCase = true)) versionName else "v$versionName"
        val url = URL("https://api.github.com/repos/dipesht16/Rift/releases/tags/$tag")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "RiftWalls-Android/${BuildConfig.VERSION_NAME}")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                runCatching { conn.errorStream?.use { it.readBytes() } }
                return null
            }
            val bodyJson = conn.inputStream.bufferedReader().use { it.readText() }
            val rawBody = org.json.JSONObject(bodyJson).optString("body", "").trim()
            if (rawBody.isBlank()) null else cleanMarkdownForUi(rawBody)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun cleanMarkdownForUi(markdown: String): String {
        return markdown
            .lines()
            .map { line ->
                line.trim()
                    .removePrefix("> ")
                    .removePrefix(">")
                    .replace(Regex("^#{1,6}\\s*"), "")
                    .replace(Regex("^[-*]\\s+"), "\u2022 ")
                    .replace("**", "")
                    .replace("`", "")
                    .trim()
            }
            .filter { it.isNotBlank() }
            .joinToString("\n")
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

    fun openUpdateInBrowser(context: Context, info: AppUpdateInfo) {
        val directUrl = selectBestApk(info).first
        val tag = if (info.versionName.startsWith("v", ignoreCase = true)) {
            info.versionName
        } else {
            "v${info.versionName}"
        }
        val targetUrl = if (directUrl.startsWith("https://")) {
            directUrl
        } else {
            "https://github.com/dipesht16/Rift/releases/tag/$tag"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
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
