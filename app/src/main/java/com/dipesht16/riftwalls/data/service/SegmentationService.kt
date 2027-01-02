package com.dipesht16.riftwalls.data.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object SegmentationService {

    private const val MAX_ML_DIMENSION = 1024
    private const val MAX_OUTPUT_DIMENSION = 2160

    /**
     * Checks whether the Google Play Services ML Kit Subject Segmentation module is installed.
     * If not, triggers a background download and notifies [onDownloading] while installing.
     */
    suspend fun ensureModelDownloaded(
        context: Context,
        onDownloading: (Boolean) -> Unit
    ) = withContext(Dispatchers.IO) {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        var segmenter: SubjectSegmenter? = null
        try {
            segmenter = SubjectSegmentation.getClient(options)
            val moduleInstall = ModuleInstall.getClient(context)
            val availability = moduleInstall.areModulesAvailable(segmenter).await()
            if (availability.areModulesAvailable()) {
                withContext(Dispatchers.Main) { onDownloading(false) }
                return@withContext
            }

            withContext(Dispatchers.Main) { onDownloading(true) }
            suspendCancellableCoroutine<Unit> { cont ->
                lateinit var listener: InstallStatusListener
                listener = InstallStatusListener { update ->
                    when (update.installState) {
                        ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED,
                        ModuleInstallStatusUpdate.InstallState.STATE_CANCELED,
                        ModuleInstallStatusUpdate.InstallState.STATE_FAILED -> {
                            moduleInstall.unregisterListener(listener)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                }
                val request = ModuleInstallRequest.newBuilder()
                    .addApi(segmenter)
                    .setListener(listener)
                    .build()
                moduleInstall.installModules(request)
                    .addOnSuccessListener { response ->
                        if (response.areModulesAlreadyInstalled()) {
                            moduleInstall.unregisterListener(listener)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                    .addOnFailureListener {
                        moduleInstall.unregisterListener(listener)
                        if (cont.isActive) cont.resume(Unit)
                    }
                cont.invokeOnCancellation {
                    moduleInstall.unregisterListener(listener)
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                segmenter?.close()
            } catch (_: Exception) {
            }
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                onDownloading(false)
            }
        }
    }

    /**
     * Processes the image at [imagePath] using Google ML Kit Subject Segmentation.
     * Downscales the ML Kit input to at most [MAX_ML_DIMENSION] px to prevent FloatBuffer OOMs
     * on 30MP+ photos, applies a separable blur + smoothstep alpha ramp, and bilinearly upsamples
     * the mask to the output resolution (capped at [MAX_OUTPUT_DIMENSION] px).
     */
    suspend fun segmentSubject(context: Context, imagePath: String): String? =
        withContext(Dispatchers.IO) {
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()

            var segmenter: SubjectSegmenter? = null
            var mlBitmap: Bitmap? = null
            var sourceBitmap: Bitmap? = null
            var cutout: Bitmap? = null
            try {
                segmenter = SubjectSegmentation.getClient(options)
                // 1. Decode a <= 1024px bitmap for ML Kit so its internal FloatBuffer stays < ~4 MB
                mlBitmap = decodeCappedBitmap(imagePath, MAX_ML_DIMENSION) ?: return@withContext null
                val mlW = mlBitmap.width
                val mlH = mlBitmap.height
                if (mlW <= 0 || mlH <= 0) return@withContext null

                val inputImage = InputImage.fromBitmap(mlBitmap, 0)
                val result = segmenter.process(inputImage).await()
                val maskBuffer = result.foregroundConfidenceMask ?: return@withContext null
                maskBuffer.rewind()

                val mlPixels = mlW * mlH
                if (maskBuffer.remaining() < mlPixels) return@withContext null

                val rawConf = FloatArray(mlPixels)
                var maxConf = 0f
                for (i in 0 until mlPixels) {
                    val v = maskBuffer.get()
                    rawConf[i] = v
                    if (v > maxConf) maxConf = v
                }
                if (maxConf < 0.45f) return@withContext null

                // Free ML bitmap before allocating full-resolution output buffers
                mlBitmap.recycle()
                mlBitmap = null

                // Separable box blur (radius = 3) softens ML Kit blockiness for cleaner hair/edge occlusion
                val smoothed = separableBoxBlur(rawConf, mlW, mlH, radius = 3)

                // 2. Decode output bitmap (capped at 2160px to keep memory bounded)
                sourceBitmap = decodeCappedBitmap(imagePath, MAX_OUTPUT_DIMENSION) ?: return@withContext null
                val outW = sourceBitmap.width
                val outH = sourceBitmap.height
                val totalOutPixels = outW * outH

                val pixels = IntArray(totalOutPixels)
                sourceBitmap.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                sourceBitmap.recycle()
                sourceBitmap = null

                // 3. Bilinear upsample + smoothstep ramp for crisp, feathered edges
                val low = 0.32f
                val high = 0.68f
                val invRange = 1f / (high - low)
                val xRatio = if (outW > 1) (mlW - 1).toFloat() / (outW - 1) else 0f
                val yRatio = if (outH > 1) (mlH - 1).toFloat() / (outH - 1) else 0f

                for (y in 0 until outH) {
                    if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                        throw kotlinx.coroutines.CancellationException("Segmentation cancelled")
                    }
                    val srcY = y * yRatio
                    val y0 = srcY.toInt().coerceIn(0, mlH - 1)
                    val y1 = min(y0 + 1, mlH - 1)
                    val wy = srcY - y0
                    val row0 = y0 * mlW
                    val row1 = y1 * mlW
                    val outRow = y * outW

                    for (x in 0 until outW) {
                        val srcX = x * xRatio
                        val x0 = srcX.toInt().coerceIn(0, mlW - 1)
                        val x1 = min(x0 + 1, mlW - 1)
                        val wx = srcX - x0

                        val c00 = smoothed[row0 + x0]
                        val c10 = smoothed[row0 + x1]
                        val c01 = smoothed[row1 + x0]
                        val c11 = smoothed[row1 + x1]

                        val top = c00 + (c10 - c00) * wx
                        val bottom = c01 + (c11 - c01) * wx
                        val conf = top + (bottom - top) * wy

                        val t = ((conf - low) * invRange).coerceIn(0f, 1f)
                        val smoothAlpha = t * t * (3f - 2f * t)
                        val a = (smoothAlpha * 255f).toInt().coerceIn(0, 255)

                        val idx = outRow + x
                        pixels[idx] = (pixels[idx] and 0x00FFFFFF) or (a shl 24)
                    }
                }

                cutout = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
                    setPixels(pixels, 0, outW, 0, 0, outW, outH)
                }
                FileManager.saveForegroundBitmap(context, cutout)
            } catch (_: Throwable) {
                null
            } finally {
                mlBitmap?.recycle()
                sourceBitmap?.recycle()
                cutout?.recycle()
                try {
                    segmenter?.close()
                } catch (_: Exception) {
                }
            }
        }

    private fun decodeCappedBitmap(imagePath: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imagePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var inSampleSize = 1
        while (max(srcW / inSampleSize, srcH / inSampleSize) > maxDim * 2) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            this.inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(imagePath, decodeOpts) ?: return null
        val curMax = max(decoded.width, decoded.height)
        if (curMax <= maxDim) return decoded

        val scale = maxDim.toFloat() / curMax.toFloat()
        val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /**
     * Fast two-pass O(w * h) separable box blur on a normalized [0f..1f] confidence array.
     */
    private fun separableBoxBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val temp = FloatArray(w * h)
        val dst = FloatArray(w * h)
        val window = (radius * 2 + 1).toFloat()

        // Horizontal pass
        for (y in 0 until h) {
            val rowOffset = y * w
            var sum = 0f
            for (k in -radius..radius) {
                sum += src[rowOffset + k.coerceIn(0, w - 1)]
            }
            temp[rowOffset] = sum / window
            for (x in 1 until w) {
                val addIdx = (x + radius).coerceAtMost(w - 1)
                val remIdx = (x - radius - 1).coerceAtLeast(0)
                sum += src[rowOffset + addIdx] - src[rowOffset + remIdx]
                temp[rowOffset + x] = sum / window
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var sum = 0f
            for (k in -radius..radius) {
                sum += temp[k.coerceIn(0, h - 1) * w + x]
            }
            dst[x] = sum / window
            for (y in 1 until h) {
                val addRow = (y + radius).coerceAtMost(h - 1)
                val remRow = (y - radius - 1).coerceAtLeast(0)
                sum += temp[addRow * w + x] - temp[remRow * w + x]
                dst[y * w + x] = sum / window
            }
        }

        return dst
    }
}
