package com.dipesht16.riftwalls.data.service

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.dipesht16.riftwalls.data.model.WallpaperConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

data class AiSceneAnalysis(
    val subjectTopY: Float = 0.34f,
    val subjectCenterX: Float = 0.48f,
    val isDarkTop: Boolean = true,
    val accentColor: Int = 0xFFFF9A62.toInt(),
    val secondaryAccentColor: Int = 0xFFFF4D8D.toInt(),
    val hasSubject: Boolean = false,
    val hasDepthMap: Boolean = false
)

enum class AiDesignStyle(val id: String, val label: String, val subtitle: String) {
    EDITORIAL("editorial", "Editorial Tall", "Tall font · Date above"),
    GLASS("glass", "Liquid Glass", "Frosted + Shimmer"),
    NEON("neon", "Neon Gradient", "2-color palette"),
    SPLIT("split", "Minimal Split", "Stacked HH/MM")
}

object AutoDesignEngine {

    suspend fun analyzeScene(
        originalPath: String?,
        foregroundPath: String?,
        depthMapPath: String?
    ): AiSceneAnalysis = withContext(Dispatchers.IO) {
        if (originalPath.isNullOrBlank() || !File(originalPath).exists()) {
            return@withContext AiSceneAnalysis()
        }

        var bgBmp: Bitmap? = null
        var fgBmp: Bitmap? = null
        try {
            bgBmp = decodeSample(originalPath, 160)
            var isDarkTop = true
            var accent = 0xFFFF9A62.toInt()
            var secondAccent = 0xFF74EBD5.toInt()

            if (bgBmp != null) {
                val w = bgBmp.width
                val h = bgBmp.height
                val topRows = max(1, (h * 0.35f).roundToInt())
                val bgPixels = IntArray(w * h)
                bgBmp.getPixels(bgPixels, 0, w, 0, 0, w, h)
                var lumaSum = 0.0
                var count = 0
                var bestSat = -1f
                val hsv = FloatArray(3)

                for (y in 0 until h) {
                    val row = y * w
                    val inTop = y < topRows
                    for (x in 0 until w) {
                        val px = bgPixels[row + x]
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        if (inTop) {
                            lumaSum += 0.299 * r + 0.587 * g + 0.114 * b
                            count++
                        }
                        Color.RGBToHSV(r, g, b, hsv)
                        val satScore = hsv[1] * (0.4f + 0.6f * hsv[2])
                        if (satScore > bestSat && hsv[2] > 0.25f) {
                            bestSat = satScore
                            accent = Color.rgb(r, g, b)
                        }
                    }
                }
                if (count > 0) {
                    isDarkTop = (lumaSum / count) < 145.0
                }
                Color.colorToHSV(accent, hsv)
                hsv[0] = (hsv[0] + 42f) % 360f
                hsv[1] = hsv[1].coerceAtLeast(0.65f)
                hsv[2] = hsv[2].coerceAtLeast(0.85f)
                secondAccent = Color.HSVToColor(hsv)
            }

            var subjectTopY = 0.34f
            var subjectCenterX = 0.48f
            var hasSubject = false
            if (!foregroundPath.isNullOrBlank() && File(foregroundPath).exists()) {
                fgBmp = decodeSample(foregroundPath, 160)
                if (fgBmp != null) {
                    val fw = fgBmp.width
                    val fh = fgBmp.height
                    val fgPixels = IntArray(fw * fh)
                    fgBmp.getPixels(fgPixels, 0, fw, 0, 0, fw, fh)
                    var minY = fh
                    var xSum = 0L
                    var xCnt = 0L
                    for (y in 0 until fh) {
                        val row = y * fw
                        for (x in 0 until fw) {
                            val a = (fgPixels[row + x] ushr 24) and 0xFF
                            if (a > 64) {
                                if (y < minY) minY = y
                                xSum += x
                                xCnt++
                            }
                        }
                    }
                    if (xCnt > (fw * fh) / 80) {
                        hasSubject = true
                        subjectTopY = (minY.toFloat() / fh.toFloat()).coerceIn(0.08f, 0.72f)
                        subjectCenterX = (xSum.toFloat() / xCnt.toFloat() / fw.toFloat()).coerceIn(0.25f, 0.75f)
                    }
                }
            }

            val hasDepth = !depthMapPath.isNullOrBlank() && File(depthMapPath).exists()
            AiSceneAnalysis(
                subjectTopY = subjectTopY,
                subjectCenterX = subjectCenterX,
                isDarkTop = isDarkTop,
                accentColor = accent,
                secondaryAccentColor = secondAccent,
                hasSubject = hasSubject,
                hasDepthMap = hasDepth
            )
        } catch (_: Throwable) {
            AiSceneAnalysis()
        } finally {
            bgBmp?.recycle()
            fgBmp?.recycle()
        }
    }

    private val REMIX_TALL_FONTS = listOf("Tall_01", "Tall_06", "Tall_12", "Tall_02", "Tall_18", "Tall_24")
    private val REMIX_CLEAN_FONTS = listOf("Roboto", "Tall_03", "Tall_05", "Tall_15")

    fun recommendedStyle(analysis: AiSceneAnalysis): AiDesignStyle {
        return when {
            analysis.isDarkTop && analysis.hasSubject -> AiDesignStyle.EDITORIAL
            !analysis.isDarkTop -> AiDesignStyle.GLASS
            else -> AiDesignStyle.NEON
        }
    }

    fun generateZeroTypingConfig(
        base: WallpaperConfig,
        analysis: AiSceneAnalysis,
        style: AiDesignStyle,
        showDate: Boolean,
        enableDof: Boolean,
        enableMotion: Boolean,
        lockFont: Boolean,
        remixSeed: Int = 0
    ): WallpaperConfig {
        val contrastColor = if (analysis.isDarkTop) -1 else 0xFF16161C.toInt()
        val tightTop = analysis.hasSubject && analysis.subjectTopY < 0.16f
        val baseVerticalPos = if (analysis.hasSubject) {
            (analysis.subjectTopY - 0.13f).coerceIn(0.08f, 0.34f)
        } else {
            0.20f
        }
        val useLeftMode = analysis.hasSubject && analysis.subjectCenterX > 0.54f
        val tallFont = if (lockFont) base.fontFamily else REMIX_TALL_FONTS[remixSeed % REMIX_TALL_FONTS.size]
        val cleanFont = if (lockFont) base.fontFamily else REMIX_CLEAN_FONTS[remixSeed % REMIX_CLEAN_FONTS.size]
        val gradAngle = if (remixSeed % 2 == 0) 90f else 135f

        val styled = when (style) {
            AiDesignStyle.EDITORIAL -> base.copy(
                fontFamily = tallFont,
                fontSize = if (tightTop) 0.21f else 0.26f,
                verticalPos = baseVerticalPos,
                horizontalPos = 0.48f,
                clockFormat = "HH:MM",
                fontColor = contrastColor,
                clockGradientEnabled = false,
                liquidGlassClockEnabled = false,
                shadowEnabled = true,
                strokeEnabled = false,
                showDate = showDate,
                dateFormat = "EEE, MMM dd",
                dateColor = contrastColor,
                dateVerticalPos = (baseVerticalPos - 0.038f).coerceAtLeast(0.055f),
                depthMode = if (useLeftMode) "Hours Forward" else "Standard"
            )
            AiDesignStyle.GLASS -> base.copy(
                fontFamily = cleanFont,
                fontSize = if (tightTop) 0.20f else 0.24f,
                verticalPos = baseVerticalPos,
                horizontalPos = 0.48f,
                clockFormat = "HH:MM",
                fontColor = -1,
                clockGradientEnabled = false,
                liquidGlassClockEnabled = true,
                glassShimmerEnabled = true,
                edgeStrokeEnabled = true,
                atmosphericDepthEnabled = true,
                shadowEnabled = true,
                showDate = showDate,
                dateFormat = "EEE, MMM dd",
                dateColor = -1,
                dateLiquidGlassEnabled = true,
                dateVerticalPos = (baseVerticalPos - 0.038f).coerceAtLeast(0.055f),
                depthMode = "Standard"
            )
            AiDesignStyle.NEON -> base.copy(
                fontFamily = tallFont,
                fontSize = if (tightTop) 0.21f else 0.25f,
                verticalPos = baseVerticalPos,
                horizontalPos = 0.48f,
                clockFormat = "HH:MM",
                fontColor = analysis.accentColor,
                secondaryColor = analysis.secondaryAccentColor,
                clockGradientEnabled = true,
                clockGradientAngle = gradAngle,
                animatedGradientEnabled = true,
                liquidGlassClockEnabled = false,
                shadowEnabled = true,
                strokeEnabled = false,
                showDate = showDate,
                dateFormat = "EEE, MMM dd",
                dateColor = contrastColor,
                dateVerticalPos = (baseVerticalPos - 0.038f).coerceAtLeast(0.055f),
                depthMode = "Standard"
            )
            AiDesignStyle.SPLIT -> base.copy(
                fontFamily = tallFont,
                fontSize = if (tightTop) 0.18f else 0.22f,
                verticalPos = (baseVerticalPos - 0.02f).coerceAtLeast(0.07f),
                horizontalPos = 0.48f,
                clockFormat = "HH/MM",
                clockLineSpacing = 0.88f,
                fontColor = contrastColor,
                clockGradientEnabled = false,
                liquidGlassClockEnabled = false,
                shadowEnabled = true,
                showDate = showDate,
                dateFormat = "EEE, MMM dd",
                dateColor = contrastColor,
                dateVerticalPos = (baseVerticalPos - 0.05f).coerceAtLeast(0.05f),
                depthMode = if (useLeftMode) "Hours Forward" else "Standard"
            )
        }

        return styled.copy(
            depthEnabled = analysis.hasSubject || base.depthEnabled,
            parallaxEnabled = enableMotion,
            gyroParallaxEnabled = enableMotion,
            parallaxStrength = if (enableMotion) 0.55f else base.parallaxStrength,
            wakeClockStyle = if (enableMotion) "stretch" else "off",
            wakeWallpaperMotion = if (enableMotion) "zoom_out" else "off",
            wakeSubjectMotion = if (enableMotion) "sync" else "off",
            depthOfFieldStrength = if (enableDof && analysis.hasDepthMap) 0.45f else 0f,
            depthLightingEnabled = analysis.hasDepthMap && (style == AiDesignStyle.EDITORIAL || style == AiDesignStyle.NEON)
        )
    }

    fun resolveStyleFromPrompt(prompt: String, fallback: AiDesignStyle): AiDesignStyle {
        val q = prompt.lowercase()
        return when {
            q.contains("glass") || q.contains("frost") || q.contains("shimmer") -> AiDesignStyle.GLASS
            q.contains("neon") || q.contains("grad") || q.contains("glow") || q.contains("color") -> AiDesignStyle.NEON
            q.contains("split") || q.contains("stack") || q.contains("minimal") -> AiDesignStyle.SPLIT
            q.contains("tall") || q.contains("editorial") || q.contains("poster") -> AiDesignStyle.EDITORIAL
            else -> fallback
        }
    }

    fun generateConfig(
        base: WallpaperConfig,
        analysis: AiSceneAnalysis,
        style: AiDesignStyle,
        prompt: String = ""
    ): WallpaperConfig {
        val q = prompt.lowercase()
        val contrastColor = if (analysis.isDarkTop) -1 else 0xFF16161C.toInt()
        val tightTop = analysis.hasSubject && analysis.subjectTopY < 0.16f

        val baseVerticalPos = if (analysis.hasSubject) {
            (analysis.subjectTopY - 0.13f).coerceIn(0.08f, 0.34f)
        } else {
            0.20f
        }
        val sizeBoost = when {
            q.contains("big") || q.contains("large") || q.contains("bold") -> 0.03f
            q.contains("small") || q.contains("minimal") -> -0.03f
            else -> 0f
        }
        val wantsDate = when {
            q.contains("no date") || q.contains("without date") -> false
            q.contains("date") -> true
            else -> style == AiDesignStyle.EDITORIAL || style == AiDesignStyle.GLASS
        }

        val styled = when (style) {
            AiDesignStyle.EDITORIAL -> base.copy(
                fontFamily = "Tall_01",
                fontSize = (if (tightTop) 0.21f else 0.26f) + sizeBoost,
                verticalPos = baseVerticalPos,
                horizontalPos = 0.48f,
                clockFormat = "HH:MM",
                fontColor = contrastColor,
                clockGradientEnabled = false,
                liquidGlassClockEnabled = false,
                shadowEnabled = true,
                strokeEnabled = false,
                showDate = wantsDate,
                dateFormat = "EEE, MMM dd",
                dateColor = contrastColor,
                dateVerticalPos = (baseVerticalPos - 0.038f).coerceAtLeast(0.055f),
                depthMode = "Standard"
            )
            AiDesignStyle.GLASS -> base.copy(
                fontFamily = "Roboto",
                fontSize = (if (tightTop) 0.20f else 0.24f) + sizeBoost,
                verticalPos = baseVerticalPos,
                horizontalPos = 0.48f,
                clockFormat = "HH:MM",
                fontColor = -1,
                clockGradientEnabled = false,
                liquidGlassClockEnabled = true,
                glassShimmerEnabled = true,
                edgeStrokeEnabled = true,
                atmosphericDepthEnabled = true,
                shadowEnabled = true,
                showDate = wantsDate,
                dateFormat = "EEE, MMM dd",
                dateColor = -1,
                dateLiquidGlassEnabled = true,
                dateVerticalPos = (baseVerticalPos - 0.038f).coerceAtLeast(0.055f),
                depthMode = "Standard"
            )
            AiDesignStyle.NEON -> base.copy(
                fontFamily = "Tall_06",
                fontSize = (if (tightTop) 0.21f else 0.25f) + sizeBoost,
                verticalPos = baseVerticalPos,
                horizontalPos = 0.48f,
                clockFormat = "HH:MM",
                fontColor = analysis.accentColor,
                secondaryColor = analysis.secondaryAccentColor,
                clockGradientEnabled = true,
                clockGradientAngle = 90f,
                animatedGradientEnabled = true,
                liquidGlassClockEnabled = false,
                shadowEnabled = true,
                strokeEnabled = false,
                showDate = wantsDate,
                dateFormat = "EEE, MMM dd",
                dateColor = contrastColor,
                dateVerticalPos = (baseVerticalPos - 0.038f).coerceAtLeast(0.055f),
                depthMode = "Standard"
            )
            AiDesignStyle.SPLIT -> base.copy(
                fontFamily = "Tall_12",
                fontSize = (if (tightTop) 0.18f else 0.22f) + sizeBoost,
                verticalPos = (baseVerticalPos - 0.02f).coerceAtLeast(0.07f),
                horizontalPos = 0.48f,
                clockFormat = "HH/MM",
                clockLineSpacing = 0.88f,
                fontColor = contrastColor,
                clockGradientEnabled = false,
                liquidGlassClockEnabled = false,
                shadowEnabled = true,
                showDate = wantsDate,
                dateFormat = "EEE, MMM dd",
                dateColor = contrastColor,
                dateVerticalPos = (baseVerticalPos - 0.05f).coerceAtLeast(0.05f),
                depthMode = if (analysis.subjectCenterX > 0.52f) "Hours Forward" else "Standard"
            )
        }

        return styled.copy(
            depthEnabled = analysis.hasSubject || base.depthEnabled,
            parallaxEnabled = true,
            parallaxStrength = 0.55f,
            depthOfFieldStrength = if (analysis.hasDepthMap && (q.contains("dof") || q.contains("blur") || style == AiDesignStyle.EDITORIAL)) 0.35f else base.depthOfFieldStrength,
            depthLightingEnabled = analysis.hasDepthMap && (style == AiDesignStyle.EDITORIAL || style == AiDesignStyle.NEON || q.contains("light"))
        )
    }

    private fun decodeSample(path: String, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (max(w / sample, h / sample) > maxDim * 2) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        val curMax = max(decoded.width, decoded.height)
        if (curMax <= maxDim) return decoded
        val s = maxDim.toFloat() / curMax.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * s).roundToInt().coerceAtLeast(1),
            (decoded.height * s).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }
}
