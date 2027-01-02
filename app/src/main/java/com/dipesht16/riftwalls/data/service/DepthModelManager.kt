package com.dipesht16.riftwalls.data.service

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Process
import com.dipesht16.riftwalls.data.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Manages on-demand download and one-time ONNX Runtime inference for Depth Anything V2 Small.
 * Generates a cached grayscale depth map (bright = near, dark = far) so live 120Hz rendering
 * has zero ML overhead.
 */
object DepthModelManager {

    private const val MODEL_FILE_NAME = "depth_anything_v2_small_q.onnx"
    private const val MIN_VALID_BYTES = 5_000_000L
    private const val MODEL_INPUT_SIZE = 518
    private const val MODEL_URL =
        "https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/main/onnx/model_quantized.onnx"
    private val downloadMutex = Mutex()
    private val inferenceMutex = Mutex()

    fun isSupportedDevice(context: Context): Boolean {
        if (!Process.is64Bit()) return false
        val settings = AppSettings.load(context)
        if (settings.qualityPreset == "battery_saver") return false
        if (settings.qualityPreset == "auto" && AppSettings.isLowEndDevice(context)) return false
        return true
    }

    fun getModelFile(context: Context): File {
        val dir = File(context.filesDir, "models").apply { mkdirs() }
        return File(dir, MODEL_FILE_NAME)
    }

    fun isModelDownloaded(context: Context): Boolean {
        val f = getModelFile(context)
        return f.exists() && f.length() >= MIN_VALID_BYTES
    }

    suspend fun deleteDownloadedModel(context: Context): Boolean = withContext(Dispatchers.IO) {
        val f = getModelFile(context)
        val tmp = File(f.parentFile, "$MODEL_FILE_NAME.tmp")
        tmp.delete()
        if (f.exists()) f.delete() else true
    }

    suspend fun ensureModelDownloaded(
        context: Context,
        onProgress: (Float) -> Unit = {}
    ): File? = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            val dest = getModelFile(context)
            if (dest.exists() && dest.length() >= MIN_VALID_BYTES) {
                withContext(Dispatchers.Main) { onProgress(1f) }
                return@withLock dest
            }
            if (!NetworkHelper.isOnline(context)) return@withLock null

            val tmp = File(dest.parentFile, "$MODEL_FILE_NAME.tmp")
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                conn.connect()
                if (conn.responseCode !in 200..299) {
                    runCatching { conn.errorStream?.use { it.readBytes() } }
                    return@withLock null
                }

                val total = conn.contentLengthLong.coerceAtLeast(1L)
                var downloaded = 0L
                var lastReported = -1f
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                                if (ctx[kotlinx.coroutines.Job]?.isActive == false) {
                                    throw kotlinx.coroutines.CancellationException("Depth model download cancelled")
                                }
                            }
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val p = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f)
                            if (p - lastReported >= 0.04f) {
                                lastReported = p
                                withContext(Dispatchers.Main) { onProgress(p) }
                            }
                        }
                    }
                }
                if (tmp.length() < MIN_VALID_BYTES) {
                    tmp.delete()
                    return@withLock null
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                withContext(Dispatchers.Main) { onProgress(1f) }
                dest
            } catch (ce: kotlinx.coroutines.CancellationException) {
                tmp.delete()
                throw ce
            } catch (_: Throwable) {
                tmp.delete()
                null
            } finally {
                conn?.disconnect()
            }
        }
    }

    /**
     * Runs one-time monocular depth estimation on [imagePath] and caches the normalized
     * grayscale depth map as a PNG in the app wallpapers directory.
     */
    suspend fun estimateDepthMap(
        context: Context,
        imagePath: String,
        onProgress: (Float) -> Unit = {}
    ): String? = withContext(Dispatchers.IO) {
        if (!isSupportedDevice(context)) return@withContext null
        if (!File(imagePath).exists()) return@withContext null

        val modelFile = ensureModelDownloaded(context, onProgress) ?: return@withContext null

        inferenceMutex.withLock {
        var srcBmp: Bitmap? = null
        var modelBmp: Bitmap? = null
        var depthSmallBmp: Bitmap? = null
        var depthOutBmp: Bitmap? = null
        var session: OrtSession? = null
        var inputTensor: OnnxTensor? = null

        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(imagePath, bounds)
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            if (origW <= 0 || origH <= 0) return@withContext null

            var inSample = 1
            while (max(origW / inSample, origH / inSample) > MODEL_INPUT_SIZE * 2) {
                inSample *= 2
            }
            srcBmp = BitmapFactory.decodeFile(
                imagePath,
                BitmapFactory.Options().apply {
                    inSampleSize = inSample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: return@withContext null

            modelBmp = Bitmap.createScaledBitmap(srcBmp, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true)
            val aspectW: Int
            val aspectH: Int
            if (origH >= origW) {
                aspectH = 960
                aspectW = (960f * origW / origH.toFloat()).roundToInt().coerceAtLeast(128)
            } else {
                aspectW = 960
                aspectH = (960f * origH / origW.toFloat()).roundToInt().coerceAtLeast(128)
            }
            srcBmp.recycle()
            srcBmp = null

            val totalIn = MODEL_INPUT_SIZE * MODEL_INPUT_SIZE
            val pixels = IntArray(totalIn)
            modelBmp.getPixels(pixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
            modelBmp.recycle()
            modelBmp = null

            val inputBuf = ByteBuffer.allocateDirect(3 * totalIn * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
            val meanR = 0.485f
            val meanG = 0.456f
            val meanB = 0.406f
            val stdR = 0.229f
            val stdG = 0.224f
            val stdB = 0.225f

            // NCHW layout: R plane, G plane, B plane
            for (i in 0 until totalIn) {
                val px = pixels[i]
                val r = ((px ushr 16) and 0xFF) / 255f
                inputBuf.put(i, (r - meanR) / stdR)
            }
            for (i in 0 until totalIn) {
                val px = pixels[i]
                val g = ((px ushr 8) and 0xFF) / 255f
                inputBuf.put(totalIn + i, (g - meanG) / stdG)
            }
            for (i in 0 until totalIn) {
                val px = pixels[i]
                val b = (px and 0xFF) / 255f
                inputBuf.put(2 * totalIn + i, (b - meanB) / stdB)
            }
            inputBuf.rewind()

            val env = OrtEnvironment.getEnvironment()
            session = OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(4)
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { opts.addNnapi() }
                }
                env.createSession(modelFile.absolutePath, opts)
            }
            val inputName = session.inputNames.firstOrNull() ?: "pixel_values"
            inputTensor = OnnxTensor.createTensor(
                env,
                inputBuf,
                longArrayOf(1L, 3L, MODEL_INPUT_SIZE.toLong(), MODEL_INPUT_SIZE.toLong())
            )

            var rawDepth = runInferenceAndExtract(session, inputName, inputTensor, totalIn)
            // Sanity-check NNAPI output: if flat/NaN, retry deterministically on XNNPACK CPU
            if (rawDepth == null || !isDepthRangeValid(rawDepth)) {
                inputTensor.close()
                session.close()
                session = OrtSession.SessionOptions().use { cpuOpts ->
                    cpuOpts.setIntraOpNumThreads(4)
                    cpuOpts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    env.createSession(modelFile.absolutePath, cpuOpts)
                }
                inputBuf.rewind()
                inputTensor = OnnxTensor.createTensor(
                    env,
                    inputBuf,
                    longArrayOf(1L, 3L, MODEL_INPUT_SIZE.toLong(), MODEL_INPUT_SIZE.toLong())
                )
                rawDepth = runInferenceAndExtract(session, inputName, inputTensor, totalIn)
            }
            if (rawDepth == null || !isDepthRangeValid(rawDepth)) return@withContext null

            // Normalize to [0..1]
            var minV = Float.POSITIVE_INFINITY
            var maxV = Float.NEGATIVE_INFINITY
            for (v in rawDepth) {
                if (v.isFinite()) {
                    if (v < minV) minV = v
                    if (v > maxV) maxV = v
                }
            }
            val span = (maxV - minV).coerceAtLeast(1e-5f)
            val norm = FloatArray(totalIn) { idx ->
                val v = rawDepth[idx]
                if (v.isFinite()) ((v - minV) / span).coerceIn(0f, 1f) else 0f
            }

            // Fast 3x3 smoothing pass to eliminate 8-bit banding/terracing
            val smoothed = smooth3x3(norm, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
            val grayPx = IntArray(totalIn) { idx ->
                val g = (smoothed[idx] * 255f).roundToInt().coerceIn(0, 255)
                (0xFF shl 24) or (g shl 16) or (g shl 8) or g
            }

            depthSmallBmp = Bitmap.createBitmap(
                MODEL_INPUT_SIZE,
                MODEL_INPUT_SIZE,
                Bitmap.Config.ARGB_8888
            ).apply {
                setPixels(grayPx, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
            }
            depthOutBmp = Bitmap.createScaledBitmap(depthSmallBmp, aspectW, aspectH, true)
            depthSmallBmp.recycle()
            depthSmallBmp = null

            val result = FileManager.saveDepthMapBitmap(context, depthOutBmp)
            result
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            try { inputTensor?.close() } catch (_: Exception) {}
            try { session?.close() } catch (_: Exception) {}
            srcBmp?.recycle()
            modelBmp?.recycle()
            depthSmallBmp?.recycle()
            depthOutBmp?.recycle()
        }
        }
    }

    private fun runInferenceAndExtract(
        session: OrtSession,
        inputName: String,
        inputTensor: OnnxTensor,
        expectedLen: Int
    ): FloatArray? {
        session.run(mapOf(inputName to inputTensor)).use { result ->
            val outTensor = result[0] as? OnnxTensor ?: return null
            val fb = outTensor.floatBuffer ?: return null
            if (fb.remaining() < expectedLen) return null
            val arr = FloatArray(expectedLen)
            fb.get(arr, 0, expectedLen)
            return arr
        }
    }

    private fun isDepthRangeValid(arr: FloatArray): Boolean {
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY
        for (v in arr) {
            if (!v.isFinite()) return false
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }
        return (maxV - minV) > 1e-3f
    }

    private fun smooth3x3(src: FloatArray, w: Int, h: Int): FloatArray {
        val dst = src.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                dst[idx] = (
                    src[idx - w - 1] + src[idx - w] + src[idx - w + 1] +
                        src[idx - 1] + src[idx] * 2f + src[idx + 1] +
                        src[idx + w - 1] + src[idx + w] + src[idx + w + 1]
                    ) / 10f
            }
        }
        return dst
    }
}
