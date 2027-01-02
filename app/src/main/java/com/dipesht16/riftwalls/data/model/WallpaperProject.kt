package com.dipesht16.riftwalls.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class WallpaperProject(
    val id: String,
    val name: String,
    val createdAtMillis: Long,
    val modifiedAtMillis: Long,
    val thumbnailPath: String? = null,
    val isActive: Boolean = false,
    val originalImagePath: String? = null,
    val foregroundImagePath: String? = null,
    val inpaintedBackgroundPath: String? = null,
    val depthMapPath: String? = null,
    val configJson: String = "{}",
    val originalConfigJson: String? = null
) {
    @Transient
    @Volatile
    private var cachedConfig: WallpaperConfig? = null

    @Transient
    @Volatile
    private var cachedOriginalConfig: WallpaperConfig? = null

    @Transient
    @Volatile
    private var originalConfigDecoded: Boolean = false

    val config: WallpaperConfig
        get() {
            cachedConfig?.let { return it }
            val decoded = try {
                projectJson.decodeFromString<WallpaperConfig>(configJson)
            } catch (_: Exception) {
                WallpaperConfig()
            }
            cachedConfig = decoded
            return decoded
        }

    val originalConfig: WallpaperConfig?
        get() {
            if (originalConfigDecoded) return cachedOriginalConfig
            val decoded = originalConfigJson?.let { raw ->
                try {
                    projectJson.decodeFromString<WallpaperConfig>(raw)
                } catch (_: Exception) {
                    null
                }
            }
            cachedOriginalConfig = decoded
            originalConfigDecoded = true
            return decoded
        }

    companion object {
        val projectJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun encodeConfig(config: WallpaperConfig): String {
            return projectJson.encodeToString(config)
        }
    }
}
