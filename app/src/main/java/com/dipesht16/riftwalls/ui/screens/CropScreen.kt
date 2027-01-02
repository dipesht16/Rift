package com.dipesht16.riftwalls.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dipesht16.riftwalls.R
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.dipesht16.riftwalls.data.model.AppSettings
import com.dipesht16.riftwalls.ui.components.AuroraMeshBackground
import com.dipesht16.riftwalls.ui.components.LiquidGlassIconButton
import com.dipesht16.riftwalls.ui.components.LiquidGlassLoadingCard
import com.dipesht16.riftwalls.ui.components.LiquidGlassPillBar
import com.dipesht16.riftwalls.ui.components.LocalAppBackdrop
import com.dipesht16.riftwalls.ui.components.LocalLiquidGlassEnabled
import com.dipesht16.riftwalls.ui.components.LocalLiquidGlassOpticalLens
import com.dipesht16.riftwalls.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun CropScreen(
    imagePath: String,
    onApplyCrop: suspend (Bitmap) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val appSettings = remember { AppSettings.load(context) }
    val useOpticalLens = appSettings.liquidGlassLens
    val backdrop = rememberLayerBackdrop()

    // Exact device physical screen dimensions for 1:1 wallpaper crop aspect ratio
    val displayMetrics = remember { context.resources.displayMetrics }
    val screenW = displayMetrics.widthPixels.coerceAtLeast(1)
    val screenH = displayMetrics.heightPixels.coerceAtLeast(1)
    val deviceAspect = screenW.toFloat() / screenH.toFloat()

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var decodeFailed by remember(imagePath) { mutableStateOf(false) }
    var isCropping by remember { mutableStateOf(false) }

    var zoomScale by remember(imagePath) { mutableFloatStateOf(1f) }
    var panOffset by remember(imagePath) { mutableStateOf(Offset.Zero) }

    val cropBoxSizeRef = remember { floatArrayOf(1f, 1f) }
    val baseImgSizeRef = remember { floatArrayOf(1f, 1f) }

    androidx.activity.compose.BackHandler(enabled = isCropping) { /* block back while cropping */ }

    LaunchedEffect(imagePath) {
        decodeFailed = false
        val bmp = withContext(Dispatchers.IO) {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(imagePath, opts)
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return@withContext null
                var sample = 1
                while (opts.outWidth / sample > 2160 || opts.outHeight / sample > 2160) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = BitmapFactory.decodeFile(imagePath, decodeOpts) ?: return@withContext null
                val orientation = runCatching {
                    android.media.ExifInterface(imagePath).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    )
                }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
                val rotation = when (orientation) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
                if (rotation != 0f) {
                    val m = android.graphics.Matrix().apply { postRotate(rotation) }
                    val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
                    if (rotated !== decoded) decoded.recycle()
                    rotated
                } else decoded
            } catch (_: Throwable) {
                null
            }
        }
        if (bmp == null) {
            decodeFailed = true
            return@LaunchedEffect
        }
        val prev = sourceBitmap
        sourceBitmap = bmp
        if (prev != null && prev !== bmp && !prev.isRecycled) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                { if (!prev.isRecycled) prev.recycle() },
                500L
            )
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            val bmp = sourceBitmap
            sourceBitmap = null
            if (bmp != null && !bmp.isRecycled) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    { if (!bmp.isRecycled) bmp.recycle() },
                    500L
                )
            }
        }
    }

    Scaffold(containerColor = AppColors.PrimaryBg) { _ ->
        val bmp = sourceBitmap
        if (bmp == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (decodeFailed) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Could not load image",
                            color = AppColors.TextSecondary,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        androidx.compose.material3.TextButton(onClick = onCancel) {
                            Text("Back", color = AppColors.AccentGold)
                        }
                    }
                } else {
                    CircularProgressIndicator(color = AppColors.AccentGold)
                }
            }
            return@Scaffold
        }

        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }

        CompositionLocalProvider(
            LocalAppBackdrop provides backdrop,
            LocalLiquidGlassEnabled provides !appSettings.reduceDynamicBlur,
            LocalLiquidGlassOpticalLens provides useOpticalLens
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(backdrop)
            ) {
                AuroraMeshBackground()
            }
            CompositionLocalProvider(LocalAppBackdrop provides null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(top = 68.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    val maxW = with(density) { maxWidth.toPx() }
                    val maxH = with(density) { maxHeight.toPx() }

                    // Phone-screen-proportioned crop window inside available area
                    var frameW = maxW * 0.86f
                    var frameH = frameW / deviceAspect
                    if (frameH > maxH * 0.92f) {
                        frameH = maxH * 0.92f
                        frameW = frameH * deviceAspect
                    }
                    cropBoxSizeRef[0] = frameW
                    cropBoxSizeRef[1] = frameH

                    // Original photo aspect ratio preserved 100% — sized to cover the crop window at zoom = 1
                    val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
                    val baseW: Float
                    val baseH: Float
                    if (imgAspect > deviceAspect) {
                        baseH = frameH
                        baseW = frameH * imgAspect
                    } else {
                        baseW = frameW
                        baseH = frameW / imgAspect
                    }
                    baseImgSizeRef[0] = baseW
                    baseImgSizeRef[1] = baseH

                    val frameWDp = with(density) { frameW.toDp() }
                    val frameHDp = with(density) { frameH.toDp() }
                    val baseWDp = with(density) { baseW.toDp() }
                    val baseHDp = with(density) { baseH.toDp() }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(baseW, baseH, frameW, frameH) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (zoomScale > 1.05f) {
                                            zoomScale = 1f
                                            panOffset = Offset.Zero
                                        } else {
                                            zoomScale = 2f
                                        }
                                    }
                                )
                            }
                            .pointerInput(baseW, baseH, frameW, frameH) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val newZoom = (zoomScale * zoom).coerceIn(1f, 5f)
                                    zoomScale = newZoom
                                    val scaledW = baseW * newZoom
                                    val scaledH = baseH * newZoom
                                    val maxPanX = max(0f, (scaledW - frameW) / 2f)
                                    val maxPanY = max(0f, (scaledH - frameH) / 2f)
                                    panOffset = Offset(
                                        x = (panOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                        y = (panOffset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        // Layer 1: Full original photo (dimmed outside the phone crop window so user sees whole photo)
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .requiredSize(baseWDp, baseHDp)
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = panOffset.x
                                    translationY = panOffset.y
                                }
                                .alpha(0.30f)
                        )

                        // Layer 2: Exact phone-screen crop window showing bright, un-dimmed framed area
                        Box(
                            modifier = Modifier
                                .size(frameWDp, frameHDp)
                                .clip(RoundedCornerShape(24.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = "Crop preview",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier
                                    .requiredSize(baseWDp, baseHDp)
                                    .graphicsLayer {
                                        scaleX = zoomScale
                                        scaleY = zoomScale
                                        translationX = panOffset.x
                                        translationY = panOffset.y
                                    }
                            )

                            // 3x3 Rule-of-Thirds crop grid
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val gridColor = Color.White.copy(alpha = 0.30f)
                                val w = size.width
                                val h = size.height
                                drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1f)
                                drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1f)
                                drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1f)
                                drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1f)
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .border(
                                        1.5.dp,
                                        if (AppColors.IsLight) AppColors.TextPrimary.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.85f),
                                        RoundedCornerShape(24.dp)
                                    )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.crop_hint, screenW, screenH),
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp
                )
                }
            }

            // Consistent Liquid Glass Top Header
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LiquidGlassIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    backdrop = backdrop,
                    useOpticalLens = useOpticalLens,
                    onClick = { if (!isCropping) onCancel() }
                )

                Text(
                    text = stringResource(R.string.crop_title),
                    color = AppColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                LiquidGlassPillBar(
                    backdrop = backdrop,
                    useOpticalLens = useOpticalLens
                ) {
                    IconButton(
                        enabled = !isCropping,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            zoomScale = 1f
                            panOffset = Offset.Zero
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "Reset Crop",
                            tint = AppColors.TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        enabled = !isCropping,
                        onClick = {
                            isCropping = true
                            scope.launch {
                                var cropped: Bitmap? = null
                                var handedOff = false
                                try {
                                    cropped = performBitmapCrop(
                                        source = bmp,
                                        baseW = baseImgSizeRef[0],
                                        baseH = baseImgSizeRef[1],
                                        frameW = cropBoxSizeRef[0],
                                        frameH = cropBoxSizeRef[1],
                                        zoom = zoomScale,
                                        pan = panOffset,
                                        targetScreenW = screenW,
                                        targetScreenH = screenH
                                    )
                                    onApplyCrop(cropped)
                                    handedOff = true
                                } finally {
                                    if (!handedOff && cropped != null && !cropped.isRecycled) {
                                        cropped.recycle()
                                    }
                                    isCropping = false
                                }
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = "Apply Crop",
                            tint = AppColors.AccentGold,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            if (isCropping) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassLoadingCard(
                        message = stringResource(R.string.crop_loading),
                        backdrop = backdrop,
                        useOpticalLens = useOpticalLens
                    )
                }
            }
        }
        }
    }
}

private suspend fun performBitmapCrop(
    source: Bitmap,
    baseW: Float,
    baseH: Float,
    frameW: Float,
    frameH: Float,
    zoom: Float,
    pan: Offset,
    targetScreenW: Int,
    targetScreenH: Int
): Bitmap = withContext(Dispatchers.Default) {
    val scaledW = baseW * zoom
    val scaledH = baseH * zoom

    val cropLeftPx = (scaledW - frameW) / 2f - pan.x
    val cropTopPx = (scaledH - frameH) / 2f - pan.y

    val scaleToSrcX = source.width.toFloat() / scaledW
    val scaleToSrcY = source.height.toFloat() / scaledH

    val srcLeft = (cropLeftPx * scaleToSrcX).roundToInt().coerceIn(0, source.width - 1)
    val srcTop = (cropTopPx * scaleToSrcY).roundToInt().coerceIn(0, source.height - 1)
    val srcW = (frameW * scaleToSrcX).roundToInt().coerceIn(1, source.width - srcLeft)
    val srcH = (frameH * scaleToSrcY).roundToInt().coerceIn(1, source.height - srcTop)

    // Output matches user's exact screen aspect ratio, capped at 1440px width
    val outW = targetScreenW.coerceAtMost(1440)
    val outH = (outW * (targetScreenH.toFloat() / targetScreenW.toFloat())).roundToInt().coerceAtLeast(1)

    val outBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(outBitmap)
    canvas.drawBitmap(
        source,
        Rect(srcLeft, srcTop, srcLeft + srcW, srcTop + srcH),
        Rect(0, 0, outW, outH),
        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    )
    outBitmap
}
