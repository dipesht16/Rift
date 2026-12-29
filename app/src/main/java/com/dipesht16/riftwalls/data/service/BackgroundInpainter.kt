package com.dipesht16.riftwalls.data.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Generates a disocclusion-filled background bitmap behind a foreground subject cutout so
 * multi-plane parallax and scale shifts never reveal a "double subject" or halo behind the cutout.
 */
object BackgroundInpainter {

    private const val MAX_OUT_DIM = 1440
    private const val WORK_DIM = 220

    suspend fun inpaintFromMask(
        context: Context,
        backgroundPath: String,
        foregroundPath: String
    ): String? = withContext(Dispatchers.IO) {
        if (!File(backgroundPath).exists() || !File(foregroundPath).exists()) return@withContext null

        var bgBmp: Bitmap? = null
        var fgBmp: Bitmap? = null
        var outBmp: Bitmap? = null
        try {
            bgBmp = decodeCapped(backgroundPath, MAX_OUT_DIM) ?: return@withContext null
            val outW = bgBmp.width
            val outH = bgBmp.height
            if (outW <= 0 || outH <= 0) return@withContext null

            val rawFg = decodeExactOrScaled(foregroundPath, outW, outH) ?: return@withContext null
            fgBmp = rawFg

            // Work on a compact ~220px grid for fast isotropic inward diffusion (<20ms)
            val scale = WORK_DIM.toFloat() / max(outW, outH).toFloat()
            val wW = (outW * scale).roundToInt().coerceAtLeast(16)
            val wH = (outH * scale).roundToInt().coerceAtLeast(16)

            val smallBg = Bitmap.createScaledBitmap(bgBmp, wW, wH, true)
            val smallFg = Bitmap.createScaledBitmap(fgBmp, wW, wH, true)

            val totalSmall = wW * wH
            val smallBgPx = IntArray(totalSmall)
            val smallFgPx = IntArray(totalSmall)
            smallBg.getPixels(smallBgPx, 0, wW, 0, 0, wW, wH)
            smallFg.getPixels(smallFgPx, 0, wW, 0, 0, wW, wH)
            if (smallBg !== bgBmp) smallBg.recycle()
            if (smallFg !== fgBmp) smallFg.recycle()

            val rawMask = BooleanArray(totalSmall)
            var maskedCount = 0
            for (i in 0 until totalSmall) {
                val a = (smallFgPx[i] ushr 24) and 0xFF
                if (a > 128) {
                    rawMask[i] = true
                    maskedCount++
                }
            }
            if (maskedCount == 0 || maskedCount >= totalSmall) {
                return@withContext null
            }

            // Dilate mask by 1px for sampling clean background boundary pixels (never used for blending)
            val dilatedMask = dilateMask(rawMask, wW, wH, radius = 1)

            val rBuf = FloatArray(totalSmall)
            val gBuf = FloatArray(totalSmall)
            val bBuf = FloatArray(totalSmall)
            val known = BooleanArray(totalSmall)

            for (i in 0 until totalSmall) {
                if (!dilatedMask[i]) {
                    val px = smallBgPx[i]
                    rBuf[i] = Color.red(px).toFloat()
                    gBuf[i] = Color.green(px).toFloat()
                    bBuf[i] = Color.blue(px).toFloat()
                    known[i] = true
                }
            }

            // Multi-pass inward propagation from boundary pixels
            val nextKnown = BooleanArray(totalSmall)
            val nextR = rBuf.copyOf()
            val nextG = gBuf.copyOf()
            val nextB = bBuf.copyOf()
            val maxPasses = max(wW, wH) / 2 + 8

            for (pass in 0 until maxPasses) {
                var filledAny = false
                System.arraycopy(known, 0, nextKnown, 0, totalSmall)
                for (y in 0 until wH) {
                    val row = y * wW
                    for (x in 0 until wW) {
                        val idx = row + x
                        if (known[idx]) continue

                        var rSum = 0f
                        var gSum = 0f
                        var bSum = 0f
                        var cnt = 0

                        for (dy in -1..1) {
                            val ny = y + dy
                            if (ny !in 0 until wH) continue
                            val nRow = ny * wW
                            for (dx in -1..1) {
                                if (dx == 0 && dy == 0) continue
                                val nx = x + dx
                                if (nx !in 0 until wW) continue
                                val nIdx = nRow + nx
                                if (known[nIdx]) {
                                    rSum += rBuf[nIdx]
                                    gSum += gBuf[nIdx]
                                    bSum += bBuf[nIdx]
                                    cnt++
                                }
                            }
                        }

                        if (cnt > 0) {
                            nextR[idx] = rSum / cnt
                            nextG[idx] = gSum / cnt
                            nextB[idx] = bSum / cnt
                            nextKnown[idx] = true
                            filledAny = true
                        }
                    }
                }
                System.arraycopy(nextR, 0, rBuf, 0, totalSmall)
                System.arraycopy(nextG, 0, gBuf, 0, totalSmall)
                System.arraycopy(nextB, 0, bBuf, 0, totalSmall)
                System.arraycopy(nextKnown, 0, known, 0, totalSmall)
                if (!filledAny) break
            }

            // 3 smoothing passes inside the dilated mask for seamless gradients
            for (s in 0 until 3) {
                for (y in 1 until wH - 1) {
                    val row = y * wW
                    for (x in 1 until wW - 1) {
                        val idx = row + x
                        if (!dilatedMask[idx]) continue
                        nextR[idx] = (rBuf[idx - 1] + rBuf[idx + 1] + rBuf[idx - wW] + rBuf[idx + wW] + rBuf[idx] * 2f) / 6f
                        nextG[idx] = (gBuf[idx - 1] + gBuf[idx + 1] + gBuf[idx - wW] + gBuf[idx + wW] + gBuf[idx] * 2f) / 6f
                        nextB[idx] = (bBuf[idx - 1] + bBuf[idx + 1] + bBuf[idx - wW] + bBuf[idx + wW] + bBuf[idx] * 2f) / 6f
                    }
                }
                System.arraycopy(nextR, 0, rBuf, 0, totalSmall)
                System.arraycopy(nextG, 0, gBuf, 0, totalSmall)
                System.arraycopy(nextB, 0, bBuf, 0, totalSmall)
            }

            val filledSmallPx = IntArray(totalSmall)
            val maskAlphaSmall = FloatArray(totalSmall)
            for (i in 0 until totalSmall) {
                val r = rBuf[i].roundToInt().coerceIn(0, 255)
                val g = gBuf[i].roundToInt().coerceIn(0, 255)
                val b = bBuf[i].roundToInt().coerceIn(0, 255)
                filledSmallPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                maskAlphaSmall[i] = if (rawMask[i]) 1f else 0f
            }

            val filledSmallBmp = Bitmap.createBitmap(wW, wH, Bitmap.Config.ARGB_8888).apply {
                setPixels(filledSmallPx, 0, wW, 0, 0, wW, wH)
            }
            val filledFullBmp = Bitmap.createScaledBitmap(filledSmallBmp, outW, outH, true)
            filledSmallBmp.recycle()

            val totalOut = outW * outH
            val outBgPx = IntArray(totalOut)
            val filledFullPx = IntArray(totalOut)
            bgBmp.getPixels(outBgPx, 0, outW, 0, 0, outW, outH)
            filledFullBmp.getPixels(filledFullPx, 0, outW, 0, 0, outW, outH)
            filledFullBmp.recycle()

            // Blend filled pixels into the background using bilinearly upsampled feathered mask
            val xRatio = if (outW > 1) (wW - 1).toFloat() / (outW - 1) else 0f
            val yRatio = if (outH > 1) (wH - 1).toFloat() / (outH - 1) else 0f

            for (y in 0 until outH) {
                val sy = y * yRatio
                val y0 = sy.toInt().coerceIn(0, wH - 1)
                val y1 = min(y0 + 1, wH - 1)
                val wy = sy - y0
                val r0 = y0 * wW
                val r1 = y1 * wW
                val outRow = y * outW

                for (x in 0 until outW) {
                    val sx = x * xRatio
                    val x0 = sx.toInt().coerceIn(0, wW - 1)
                    val x1 = min(x0 + 1, wW - 1)
                    val wx = sx - x0

                    val m00 = maskAlphaSmall[r0 + x0]
                    val m10 = maskAlphaSmall[r0 + x1]
                    val m01 = maskAlphaSmall[r1 + x0]
                    val m11 = maskAlphaSmall[r1 + x1]
                    val blend = ((m00 + (m10 - m00) * wx) * (1f - wy) +
                        (m01 + (m11 - m01) * wx) * wy).coerceIn(0f, 1f)

                    if (blend > 0.01f) {
                        val idx = outRow + x
                        val orig = outBgPx[idx]
                        val fill = filledFullPx[idx]
                        val inv = 1f - blend
                        val rr = (Color.red(orig) * inv + Color.red(fill) * blend).roundToInt().coerceIn(0, 255)
                        val gg = (Color.green(orig) * inv + Color.green(fill) * blend).roundToInt().coerceIn(0, 255)
                        val bb = (Color.blue(orig) * inv + Color.blue(fill) * blend).roundToInt().coerceIn(0, 255)
                        outBgPx[idx] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                    }
                }
            }

            outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
                setPixels(outBgPx, 0, outW, 0, 0, outW, outH)
            }
            FileManager.saveInpaintedBackgroundBitmap(context, outBmp)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            bgBmp?.recycle()
            fgBmp?.recycle()
            outBmp?.recycle()
        }
    }

    private fun dilateMask(src: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val temp = BooleanArray(w * h)
        val dst = BooleanArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var hit = false
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    if (src[row + nx]) {
                        hit = true
                        break
                    }
                }
                temp[row + x] = hit
            }
        }
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var hit = false
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    if (temp[ny * w + x]) {
                        hit = true
                        break
                    }
                }
                dst[row + x] = hit
            }
        }
        return dst
    }

    private fun decodeCapped(path: String, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val srcW = opts.outWidth
        val srcH = opts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var inSample = 1
        while (max(srcW / inSample, srcH / inSample) > maxDim * 2) {
            inSample *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        val curMax = max(decoded.width, decoded.height)
        if (curMax <= maxDim) return decoded
        val scale = maxDim.toFloat() / curMax.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun decodeExactOrScaled(path: String, targetW: Int, targetH: Int): Bitmap? {
        val decoded = decodeCapped(path, max(targetW, targetH)) ?: return null
        if (decoded.width == targetW && decoded.height == targetH) return decoded
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }
}
