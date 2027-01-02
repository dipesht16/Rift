package com.dipesht16.riftwalls.service

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Hardware-accelerated AGSL Steep Parallax / Relief Mapping renderer (Android 13+).
 * Samples a cached grayscale depth map (bright = near, dark = far) to displace
 * foreground, midground, and background smoothly with gyro/swipe tilt.
 * Falls back cleanly to standard 2D bitmap drawing on software canvases, API < 33,
 * or unsupported GPU drivers.
 */
class DepthParallaxRenderer {

    private var cachedBg: Bitmap? = null
    private var cachedDepth: Bitmap? = null
    private var cachedBlur: Bitmap? = null
    private var bgShader: BitmapShader? = null
    private var depthShader: BitmapShader? = null
    private var blurShader: BitmapShader? = null
    private var midShader: Any? = null
    private var highShader: Any? = null
    private var shaderInitFailed: Boolean = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun drawReliefBackground(
        canvas: Canvas,
        destRect: RectF,
        bgBitmap: Bitmap,
        depthBitmap: Bitmap,
        shiftXNorm: Float,
        shiftYNorm: Float,
        depthScale: Float,
        highQuality: Boolean,
        colorFilter: ColorFilter?,
        alpha: Int,
        blurBitmap: Bitmap? = null,
        dofStrength: Float = 0f,
        depthLightStrength: Float = 0f
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (!canvas.isHardwareAccelerated || shaderInitFailed) return false
        if (bgBitmap.isRecycled || depthBitmap.isRecycled) return false
        if (bgBitmap.config == Bitmap.Config.HARDWARE || depthBitmap.config == Bitmap.Config.HARDWARE) {
            return false
        }
        val safeBlur = blurBitmap?.takeIf { !it.isRecycled && it.config != Bitmap.Config.HARDWARE }
        val w = destRect.width()
        val h = destRect.height()
        if (w <= 1f || h <= 1f) return false

        val effectiveDof = if (safeBlur != null && highQuality) dofStrength.coerceIn(0f, 1f) else 0f
        val effectiveLight = if (highQuality) depthLightStrength.coerceIn(0f, 1f) else 0f
        if (kotlin.math.abs(shiftXNorm) < 1e-4f &&
            kotlin.math.abs(shiftYNorm) < 1e-4f &&
            effectiveDof <= 0.005f &&
            effectiveLight <= 0.005f
        ) {
            paint.shader = null
            paint.colorFilter = colorFilter
            paint.alpha = alpha.coerceIn(0, 255)
            canvas.drawBitmap(bgBitmap, null, destRect, paint)
            paint.colorFilter = null
            paint.alpha = 255
            return true
        }

        return try {
            drawApi33(
                canvas = canvas,
                destRect = destRect,
                bgBitmap = bgBitmap,
                depthBitmap = depthBitmap,
                blurBitmap = safeBlur,
                shiftXNorm = shiftXNorm,
                shiftYNorm = shiftYNorm,
                depthScale = depthScale,
                highQuality = highQuality,
                colorFilter = colorFilter,
                alpha = alpha,
                dofStrength = effectiveDof,
                depthLightStrength = effectiveLight
            )
        } catch (t: Throwable) {
            if (t !is OutOfMemoryError) {
                shaderInitFailed = true
            }
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawApi33(
        canvas: Canvas,
        destRect: RectF,
        bgBitmap: Bitmap,
        depthBitmap: Bitmap,
        blurBitmap: Bitmap?,
        shiftXNorm: Float,
        shiftYNorm: Float,
        depthScale: Float,
        highQuality: Boolean,
        colorFilter: ColorFilter?,
        alpha: Int,
        dofStrength: Float,
        depthLightStrength: Float
    ): Boolean {
        if (cachedBg !== bgBitmap || bgShader == null) {
            cachedBg = bgBitmap
            bgShader = BitmapShader(bgBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        if (cachedDepth !== depthBitmap || depthShader == null) {
            cachedDepth = depthBitmap
            depthShader = BitmapShader(depthBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val effectiveBlurBmp = blurBitmap ?: bgBitmap
        if (cachedBlur !== effectiveBlurBmp || blurShader == null) {
            cachedBlur = effectiveBlurBmp
            blurShader = BitmapShader(effectiveBlurBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }

        val shader = if (highQuality) {
            (highShader as? RuntimeShader) ?: RuntimeShader(buildAgslSource(10)).also { highShader = it }
        } else {
            (midShader as? RuntimeShader) ?: RuntimeShader(buildAgslSource(6)).also { midShader = it }
        }

        shader.setInputShader("uColor", bgShader!!)
        shader.setInputShader("uDepth", depthShader!!)
        shader.setInputShader("uBlur", blurShader!!)
        shader.setFloatUniform("uViewOrigin", destRect.left, destRect.top)
        shader.setFloatUniform("uViewSize", destRect.width(), destRect.height())
        shader.setFloatUniform("uColorSize", bgBitmap.width.toFloat(), bgBitmap.height.toFloat())
        shader.setFloatUniform("uDepthSize", depthBitmap.width.toFloat(), depthBitmap.height.toFloat())
        shader.setFloatUniform("uBlurSize", effectiveBlurBmp.width.toFloat(), effectiveBlurBmp.height.toFloat())
        shader.setFloatUniform("uShift", shiftXNorm, shiftYNorm)
        shader.setFloatUniform("uDepthScale", depthScale.coerceIn(0f, 1.5f))
        shader.setFloatUniform("uDofStrength", dofStrength)
        shader.setFloatUniform("uDepthLightStrength", depthLightStrength)

        paint.shader = shader
        paint.colorFilter = colorFilter
        paint.alpha = alpha.coerceIn(0, 255)
        canvas.drawRect(destRect, paint)
        paint.shader = null
        paint.colorFilter = null
        paint.alpha = 255
        return true
    }

    fun release() {
        cachedBg = null
        cachedDepth = null
        cachedBlur = null
        bgShader = null
        depthShader = null
        blurShader = null
        midShader = null
        highShader = null
    }

    private fun buildAgslSource(steps: Int): String = """
        uniform shader uColor;
        uniform shader uDepth;
        uniform shader uBlur;
        uniform float2 uViewOrigin;
        uniform float2 uViewSize;
        uniform float2 uColorSize;
        uniform float2 uDepthSize;
        uniform float2 uBlurSize;
        uniform float2 uShift;
        uniform float uDepthScale;
        uniform float uDofStrength;
        uniform float uDepthLightStrength;

        half4 main(float2 fragCoord) {
            float2 uv = (fragCoord - uViewOrigin) / uViewSize;
            const int STEPS = $steps;
            float layerStep = 1.0 / float(STEPS);
            float curLayer = 1.0;
            float2 deltaUv = (uShift * uDepthScale) / float(STEPS);
            float2 curUv = uv + uShift * uDepthScale * 0.5;
            float hitDepth = 0.5;

            for (int i = 0; i < STEPS; i++) {
                float2 dCoord = clamp(curUv, 0.002, 0.998) * uDepthSize;
                float d = uDepth.eval(dCoord).r;
                hitDepth = d;
                if (curLayer <= d) {
                    break;
                }
                curUv -= deltaUv;
                curLayer -= layerStep;
            }

            float2 cCoord = clamp(curUv, 0.002, 0.998) * uColorSize;
            half4 color = uColor.eval(cCoord);

            if (uDofStrength > 0.005) {
                float2 bCoord = clamp(curUv, 0.002, 0.998) * uBlurSize;
                half4 blurred = uBlur.eval(bCoord);
                float blurMask = smoothstep(0.62, 0.06, hitDepth) * uDofStrength;
                color = mix(color, blurred, half(blurMask));
            }

            if (uDepthLightStrength > 0.005) {
                float radial = length(uv - float2(0.5, 0.45));
                float vignette = smoothstep(0.25, 0.95, radial) * (1.0 - smoothstep(0.15, 0.75, hitDepth));
                color.rgb *= half(1.0 - vignette * 0.28 * uDepthLightStrength);
                color.rgb *= half(1.0 + smoothstep(0.55, 1.0, hitDepth) * 0.08 * uDepthLightStrength);
            }

            return color;
        }
    """.trimIndent()

    companion object {
        fun createQuarterResBlur(src: Bitmap): Bitmap? {
            if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
            return try {
                val tinyW = (src.width / 8).coerceIn(24, 180)
                val tinyH = (src.height / 8).coerceIn(24, 320)
                val tiny = Bitmap.createScaledBitmap(src, tinyW, tinyH, true)
                val quarterW = (src.width / 4).coerceIn(48, 360)
                val quarterH = (src.height / 4).coerceIn(48, 640)
                val soft = Bitmap.createScaledBitmap(tiny, quarterW, quarterH, true)
                if (tiny !== src && tiny !== soft) tiny.recycle()
                soft
            } catch (_: Throwable) {
                null
            }
        }
    }
}
