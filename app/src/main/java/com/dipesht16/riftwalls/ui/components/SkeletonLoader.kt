package com.dipesht16.riftwalls.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun WallpaperSkeletonBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp)
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shimmerProgress = if (isResumed) {
        val transition = rememberInfiniteTransition(label = "wallpaperSkeleton")
        transition.animateFloat(
            initialValue = -0.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmerProgress"
        )
    } else {
        remember { mutableFloatStateOf(0.5f) }
    }
    val baseColor = remember { Color(0xFF14151A) }
    val shimmerColors = remember {
        listOf(
            Color(0xFF14151A),
            Color(0xFF1D1F27),
            Color(0xFF2B2E3A),
            Color(0xFF1D1F27),
            Color(0xFF14151A)
        )
    }
    val borderBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.22f),
                Color.White.copy(alpha = 0.06f),
                Color.White.copy(alpha = 0.14f)
            )
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val span = w * 0.9f
                val brush = Brush.linearGradient(
                    colors = shimmerColors,
                    start = Offset(-span * 0.5f, -h * 0.25f),
                    end = Offset(span * 0.5f, h * 0.25f)
                )
                onDrawBehind {
                    drawRect(baseColor)
                    val p = shimmerProgress.value
                    val dx = p * w
                    translate(left = dx) {
                        drawRect(
                            brush = brush,
                            topLeft = Offset(-dx, 0f),
                            size = size
                        )
                    }
                }
            }
            .border(
                width = 1.dp,
                brush = borderBrush,
                shape = shape
            )
    )
}

@Composable
fun WallpaperSkeletonCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp)
) {
    val context = LocalContext.current
    val screenRatio = remember(context) { getRealScreenAspectRatio(context) }
    WallpaperSkeletonBox(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(screenRatio),
        shape = shape
    )
}
