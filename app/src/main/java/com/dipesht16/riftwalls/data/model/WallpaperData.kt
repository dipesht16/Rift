package com.dipesht16.riftwalls.data.model

data class WallpaperData(
    val originalImagePath: String? = null,
    val sourceImagePath: String? = null,
    val backgroundImagePath: String? = null,
    val foregroundImagePath: String? = null,
    val inpaintedBackgroundPath: String? = null,
    val depthMapPath: String? = null
) {
    fun clear(): WallpaperData = WallpaperData()
}
